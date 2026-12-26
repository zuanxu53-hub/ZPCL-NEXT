package dev.zpcl.nextlab

import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@org.robolectric.annotation.Config(sdk = [35])
@RunWith(RobolectricTestRunner::class)
class RustLocalFilesTest {
    @get:Rule val temp = TemporaryFolder()

    private fun file(root: File, path: String, text: String) =
        File(root, path).apply { parentFile!!.mkdirs(); writeText(text) }

    @Test fun copiesOnlyVerifiedFilesAndLeavesOriginalsIntact() = runBlocking {
        val java = temp.newFolder()
        val rust = temp.newFolder()
        val local = RustLocalFiles(rust, listOf(java))
        val original = file(java, "versions/25.3/25.3.jar", "good")
        val hash = GameDownloader.sha1(original)
        fun task(path: String) = DownloadTask(File(rust, path), "https://invalid.invalid", hash, 4L)
        val client = task("versions/26.3/26.3.jar")
        val shared = task("assets/objects/00/abc")
        val bad = task("libraries/old.jar")
        file(java,"assets/objects/00/abc","good")
        file(java,"libraries/old.jar","fake")
        val progress = DownloadProgress()
        assertEquals(listOf(bad), local.collect(listOf(client, shared, bad), progress))
        assertEquals(2, progress.doneFiles.get())
        assertEquals("good", client.target.readText())
        assertEquals("good", shared.target.readText())
        assertFalse(bad.target.exists())
        client.target.delete()
        assertEquals("good", original.readText())
        original.writeText("fake")
        file(java, "versions/26.3/26.3.jar", "good")
        assertTrue(RustLocalFiles(rust, listOf(java)).reuse(client))
        assertEquals("good", client.target.readText())
    }

    @Test fun controlFromVanillaJarOrVerifiedMirror() = runBlocking {
        val bytes = "test".toByteArray()
        val entry = RustControl(JSONObject().put("path","ui/button.png").put("size",4)
            .put("source","ui/button.png").put("sha256",RuntimeArchive.sha(bytes)))
        val java = temp.newFolder()
        val jar = file(java, "versions/25.3/25.3.jar","")
        ZipOutputStream(jar.outputStream()).use {
            it.putNextEntry(ZipEntry("assets/minecraft/textures/gui/bedrock/ui/button.png"))
            it.write(bytes)
            it.closeEntry()
        }
        val root = temp.newFolder()
        val local = RustLocalFiles(root,listOf(java)).controls(listOf(entry))
        assertArrayEquals(bytes, local[entry.path])
        val hosts = mutableListOf<String>()
        val recovered = entry.download("test") {
            hosts += it.host
            when (hosts.size) {
                1 -> "fake".toByteArray()
                2 -> throw IOException("offline")
                else -> bytes
            }
        }
        assertEquals(3,hosts.distinct().size)
        entry.install(root,recovered)
        assertTrue(entry.valid(File(root,entry.path)))
    }

    @Test fun lateControlFailureCanBeRepairedSeparately() {
        val file = temp.newFile()
        val log = RustStartupLog(file)
        file.writeText("Sunrise: the game files were not prepared: Control textures: timeout\n")
        log.poll()
        assertTrue(log.controlsFailed)
        assertFalse(log.resourcesDone)
    }

    private fun control(name: String, bytes: ByteArray) = RustControl(JSONObject()
        .put("path", name).put("size", bytes.size).put("source", name)
        .put("sha256", RuntimeArchive.sha(bytes)))

    @Test fun controlRedirectsPreserveIntegrityAndFallback() = runBlocking {
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        val data = "data".toByteArray()
        val entry = control("button.png", data)
        val root = "http://127.0.0.1:${server.address.port}"
        server.createContext("/") { exchange ->
            exchange.use {
                when (it.requestURI.path) {
                    "/start" -> {
                        it.responseHeaders.add("Location", "moved")
                        it.sendResponseHeaders(301, -1)
                    }
                    "/moved" -> {
                        it.responseHeaders.add("Location", "$root/final?asset=1")
                        it.sendResponseHeaders(308, -1)
                    }
                    "/missing" -> it.sendResponseHeaders(301, -1)
                    "/bad" -> {
                        it.responseHeaders.add("Location", "/corrupt")
                        it.sendResponseHeaders(301, -1)
                    }
                    else -> {
                        val body = if (it.requestURI.toString() == "/final?asset=1") data else "oops".toByteArray()
                        it.sendResponseHeaders(200, body.size.toLong())
                        it.responseBody.write(body)
                    }
                }
            }
        }
        server.start()
        try {
            suspend fun fetch(path: String) = entry.request(java.net.URL(root + path))
            assertArrayEquals(data, fetch("/start"))
            assertNull(fetch("/bad"))
            val error = runCatching { fetch("/missing") }.exceptionOrNull()
            assertTrue(error is IOException && error.message.orEmpty().contains("301"))
            val result = entry.download("test") {
                fetch(if (it.host == "raw.githubusercontent.com") "/missing" else "/start")
            }
            assertArrayEquals(data, result)
        } finally {
            server.stop(0)
        }
    }

    @Test fun resetFallsBackButNextFileStartsWithOfficial() = runBlocking {
        val data = "data".toByteArray()
        val entry = control("test.png", data)
        val sources = RustControlSources()
        val hosts = mutableListOf<String>()
        entry.download("test", sources) {
            hosts += it.host
            if (hosts.size == 1) throw javax.net.ssl.SSLHandshakeException("Connection reset by peer")
            data
        }
        entry.download("test", sources) { hosts += it.host; data }
        assertEquals(3, hosts.size)
        assertNotEquals(hosts[0], hosts[1])
        assertEquals("raw.githubusercontent.com", hosts[0])
        assertEquals(hosts[0], hosts[2])
    }

    @Test fun proxyUsesFullRawUrlAndInvalidContentFallsBack() = runBlocking {
        val bytes = "data".toByteArray()
        val urls = mutableListOf<String>()
        val result = control("ui/jump.png", bytes).download("revision") {
            urls += it.toExternalForm()
            when (it.host) {
                "raw.githubusercontent.com" -> throw IOException("reset")
                "gh-proxy.com" -> "oops".toByteArray()
                else -> bytes
            }
        }
        assertEquals("https://gh-proxy.com/" + urls.first(), urls[1])
        assertEquals("cdn.jsdelivr.net", java.net.URL(urls[2]).host)
        assertArrayEquals(bytes, result)
    }

    @Test fun retryOnlyMissingAndPreserveLocalFiles() = runBlocking {
        val dir = temp.newFolder()
        val data = "data".toByteArray()
        val files = listOf("local", "good", "reset").map { control(it, data) }
        val calls = java.util.concurrent.ConcurrentLinkedQueue<String>()
        RustControlSources().repair(dir, files, mapOf("local" to data), {}, 0) {
            assertTrue(File(dir, "local").isFile)
            calls.add(it.path)
            if (it.path == "reset" && calls.count { it == "reset" } == 1)
                throw javax.net.ssl.SSLHandshakeException("reset")
            data
        }
        assertEquals(listOf("good", "reset", "reset"), calls.sorted())
        assertTrue(files.all { it.valid(File(dir, it.path)) })
    }

    @Test fun allSourcesDownKeepsCompletedFilesWithoutFalseSuccess() = runBlocking {
        val dir = temp.newFolder()
        val data = "data".toByteArray()
        val files = listOf("local", "missing").map { control(it, data) }
        val result = runCatching {
            RustControlSources().repair(dir, files, mapOf("local" to data), {}, 0) {
                throw IOException("reset")
            }
        }
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("还缺 1"))
        assertTrue(files.first().valid(File(dir, "local")))
        assertFalse(File(dir, "missing").exists())
    }

    @Test fun slowSourceIsCancelledAfterVerifiedBackupWins() = runBlocking {
        val bytes = "data".toByteArray()
        val entry = control("test.png", bytes)
        var cancelled = false
        val result = kotlinx.coroutines.withTimeout(4000) {
            entry.download("test") {
                if (it.host == "raw.githubusercontent.com") {
                    try { kotlinx.coroutines.awaitCancellation() } finally { cancelled = true }
                }
                bytes
            }
        }
        assertArrayEquals(bytes, result)
        assertTrue(cancelled)
    }

    @Test fun progressCountsAlreadyInstalledAndLocalBeforeNetwork() = runBlocking {
        val bytes = "data".toByteArray()
        val files = listOf(control("local", bytes), control("download", bytes))
        val events = mutableListOf<RustControlProgress>()
        RustControlSources().repair(temp.newFolder(), files, mapOf("local" to bytes),
            { events.add(it) }, total = 60) {
            assertEquals(59, events.first().done)
            assertEquals(1, RustTransfer(1, 5217, 5217, controls = events.first()).remaining)
            bytes
        }
        assertEquals(100, events.last().percent)
        assertEquals(0, events.last().remaining)
        assertEquals(4L, events.last().downloaded)
    }
}
