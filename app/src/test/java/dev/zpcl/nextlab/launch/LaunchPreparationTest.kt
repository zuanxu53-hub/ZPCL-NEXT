package dev.zpcl.nextlab

import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LaunchPreparationTest {
    @Test fun progressPrefersBytesThenFilesThenSteps() {
        assertEquals(0.5f, LaunchProgress(totalSteps = 1, bytes = 50, totalBytes = 100).fraction, 0.001f)
        assertEquals(0.25f, LaunchProgress(totalSteps = 1, doneFiles = 1, totalFiles = 4).fraction, 0.001f)
        assertEquals(0.5f, LaunchProgress(step = 2, totalSteps = 4).fraction, 0.001f)
        assertEquals(0.5f, LaunchProgress(step = 1, totalSteps = 3, doneFiles = 1, totalFiles = 2).fraction, 0.001f)
        assertEquals("50.00 %", LaunchProgress(totalSteps = 1, bytes = 1, totalBytes = 2).percentText)
    }

    @Test fun progressNeverExceedsBounds() {
        assertEquals(1f, LaunchProgress(totalSteps = 1, bytes = 500, totalBytes = 100).fraction, 0.001f)
        assertEquals(0f, LaunchProgress(doneFiles = 0, totalFiles = 9).fraction, 0.001f)
    }

    @Test fun assetIndexDeduplicatesByHashAndIgnoresObjectNamesAsPaths() = tempGame { root ->
        val hash = "0123456789012345678901234567890123456789"
        val index = root.put("index.json", """{"objects":{
            "../untrusted":{"hash":"$hash","size":123},
            "minecraft/sounds/a.ogg":{"hash":"$hash","size":123}
        }}""")
        val entry = AssetIndexReader.objects(index).single()
        assertEquals("assets/objects/01/$hash", entry.path)
        assertEquals("https://resources.download.minecraft.net/01/$hash", entry.url)
        assertEquals(123L, entry.size)
    }

    @Test fun malformedObjectsFailRatherThanSilentlySkippingAssets() = tempGame { root ->
        val hash = "0123456789012345678901234567890123456789"
        val index = root.put("index.json", """{"objects":{}}""")
        assertTrue(AssetIndexReader.objects(index).isEmpty())
        for (body in listOf("not json", """{"objects":[]}""", """{"objects":{"x":{"hash":"../../a","size":1}}}""",
            """{"objects":{"x":{"hash":"$hash","size":"1"}}}""",
            """{"objects":{"x":{"hash":"$hash","size":1.1}}}""",
            """{"objects":{"x":{"hash":"$hash","size":1},"y":{"hash":"$hash","size":2}}}""")) {
            index.writeText(body)
            assertTrue(body, runCatching { AssetIndexReader.objects(index) }.exceptionOrNull() is IOException)
        }
    }

    @Test fun missingOrCorruptIndexIsRepairedBeforeObjectsAndClient() = tempGame { root ->
        val sound = "sound"
        val hash = root.hash(sound)
        val index = """{"objects":{"key":{"hash":"$hash","size":${sound.length}}}}"""
        val client = "client"
        root.version("vanilla", """"mainClass":"game.Main",
            "downloads":{"client":{"url":"https://piston-data.mojang.com/client.jar","size":${client.length},"sha1":"${root.hash(client)}"}},
            "assetIndex":{"id":"game-index","url":"https://piston-meta.mojang.com/index.json","size":${index.length},"sha1":"${root.hash(index)}"},
            "libraries":[{"name":"org.lwjgl:lwjgl:1"},{"name":"example:local:1","downloads":{"artifact":{"url":""}}}]""")
        root.put("libraries/example/local/1/local-1.jar", "locally generated")
        val stages = mutableListOf<String>()
        val updates = mutableListOf<LaunchProgress>()
        val soundPath = "assets/objects/${hash.take(2)}/$hash"
        repeat(2) { attempt ->
            if (attempt == 1) {
                root.put("assets/indexes/game-index.json", "x".repeat(index.length))
                root.put(soundPath, "x".repeat(sound.length))
            }
            runBlocking {
                LaunchPreparation.checkAndRepair(root, "vanilla", updates::add, officialVersion = { error("unexpected manifest lookup") },
                    fetchOne = { task, _ ->
                        assertEquals("game-index.json", task.target.name)
                        stages += "index $attempt"
                        task.target.parentFile.mkdirs()
                        task.target.writeText(index)
                    }, fetchAll = { tasks, _ ->
                        assertEquals(index, File(root, "assets/indexes/game-index.json").readText())
                        stages += "objects $attempt"
                        val data = if (attempt == 0) mapOf(hash to sound, "vanilla.jar" to client) else mapOf(hash to sound)
                        assertEquals(data.keys, tasks.map { it.target.name }.toSet())
                        for (task in tasks) {
                            task.target.parentFile.mkdirs()
                            task.target.writeText(data.getValue(task.target.name))
                        }
                    })
            }
        }
        assertEquals(listOf("index 0", "objects 0", "index 1", "objects 1"), stages)
        assertEquals(sound, File(root, soundPath).readText())
        assertTrue(updates.all { it.phase == LaunchPhase.FILES })
        assertEquals(2, updates.last().repairFiles)
        assertEquals(updates.last().totalFiles, updates.last().doneFiles)
    }

    @Test fun missingOfficialParentIsRecoveredAndSdlUsesMojangLwjgl() = tempGame { root ->
        root.version("custom", """"inheritsFrom":"base"""")
        val parent = """{"id":"base","mainClass":"game.Main","libraries":[{"name":"org.lwjgl:lwjgl-sdl:1"}]}"""
        val parentHash = root.hash(parent)
        val seen = mutableListOf<String>()
        runBlocking {
            LaunchPreparation.checkAndRepair(root, "custom", {}, officialVersion = { id ->
                assertEquals("base", id)
                OnlineVersion(id, VersionKind.RELEASE, "", "https://piston-meta.mojang.com/base.json", parentHash)
            }, fetchOne = { task, _ ->
                assertEquals(parentHash, task.sha1)
                seen += task.target.name
                task.target.parentFile.mkdirs()
                task.target.writeText(parent)
            }, fetchAll = { tasks, _ ->
                val task = tasks.single()
                seen += task.target.name
                task.target.parentFile.mkdirs()
                task.target.writeText("jar")
            })
        }
        assertEquals(listOf("base.json", "lwjgl-sdl-1.jar"), seen)
    }

    @Test fun unsafeManifestPathsAreRejectedBeforeTransfer() = tempGame { root ->
        for (path in listOf("../escape.jar", "/bad.jar", "C:/bad.jar", "bad//file.jar", "x\\\\..\\\\bad.jar")) {
            root.version("custom", """"mainClass":"game.Main","libraries":[{"name":"example:x:1",
                "downloads":{"artifact":{"path":"$path","url":"https://libraries.minecraft.net/x.jar"}}}]""")
            assertTrue(path, repairError(root) is IOException)
        }
        root.version("custom", """"mainClass":"game.Main","assetIndex":{"id":"../bad","url":"https://piston-meta.mojang.com/index.json"}""")
        assertTrue(repairError(root) is IOException)
        root.version("custom", """"inheritsFrom":"../escape"""")
        assertTrue(repairError(root) is IOException)
        root.version("custom", """"inheritsFrom":"custom"""")
        assertTrue(repairError(root) is IOException)
    }

    @Test fun repairVerifiesDownloadBeforePassingLaunchGate() = tempGame { root ->
        val expected = "correct"
        root.version("custom", """"mainClass":"game.Main","downloads":{"client":{
            "url":"https://piston-data.mojang.com/client.jar","size":${expected.length},"sha1":"${root.hash(expected)}"}}""")
        val updates = mutableListOf<LaunchProgress>()
        val failure = runCatching {
            runBlocking {
                LaunchPreparation.checkAndRepair(root, "custom", updates::add, officialVersion = { error("unexpected lookup") },
                    fetchOne = { _, _ -> error("unexpected single download") },
                    fetchAll = { tasks, _ -> tasks.single().target.writeText("x".repeat(expected.length)) })
            }
        }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertFalse(updates.any { it.detail.startsWith("文件完整") })
    }

    @Test fun cancellationDoesNotPublishACompletedSnapshot() = tempGame { root ->
        root.version("custom", """"mainClass":"game.Main","downloads":{"client":{"url":"https://piston-data.mojang.com/client.jar"}}""")
        val transferStarted = CompletableDeferred<Unit>()
        val updates = mutableListOf<LaunchProgress>()
        runBlocking {
            val preparing = launch {
                LaunchPreparation.checkAndRepair(root, "custom", updates::add, officialVersion = { error("unexpected lookup") },
                    fetchOne = { _, _ -> error("unexpected single download") }, fetchAll = { _, _ ->
                        transferStarted.complete(Unit)
                        awaitCancellation()
                    })
            }
            transferStarted.await()
            preparing.cancelAndJoin()
            assertTrue(preparing.isCancelled)
        }
        assertFalse(updates.any { it.detail.startsWith("文件完整") })
    }

    @Test fun speedTextMatchesPclFormat() {
        assertEquals("0 B/s", formatLaunchSpeed(0))
        assertEquals("512 B/s", formatLaunchSpeed(512))
        assertEquals("1.0 KB/s", formatLaunchSpeed(1024))
        assertEquals("1.5 MB/s", formatLaunchSpeed(1536L * 1024))
    }

    private fun repairError(root: File): Throwable? = runCatching {
        runBlocking {
            LaunchPreparation.checkAndRepair(root, "custom", {}, officialVersion = { error("unexpected manifest lookup") },
                fetchOne = { _, _ -> error("unexpected metadata download") }, fetchAll = { _, _ -> error("unexpected file download") })
        }
    }.exceptionOrNull()

    private fun tempGame(block: (File) -> Unit) {
        val root = Files.createTempDirectory("launch-repair").toFile()
        try { block(root) } finally { root.deleteRecursively() }
    }

    private fun File.put(path: String, body: String) = File(this, path).apply {
        parentFile.mkdirs()
        writeText(body)
    }

    private fun File.hash(body: String): String = GameDownloader.sha1(put("fixture", body))

    private fun File.version(id: String, fields: String) = put("versions/$id/$id.json", """{"id":"$id",$fields}""")
}
