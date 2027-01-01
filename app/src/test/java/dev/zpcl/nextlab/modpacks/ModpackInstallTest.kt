package dev.zpcl.nextlab

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ModpackInstallTest {
    @Test fun vanillaAssetStepCountsFilesAndKeepsOverallProgress() {
        val assets = ModpackStage.Running(ModpackStep.Game, "下载原版资源文件", 200, 5217, 4, 8)
        assertEquals(5017, assets.remaining)
        assertTrue(assets.overall() > ModpackStage.Running(ModpackStep.Overrides, "", 1, 1).overall())
        assertTrue(assets.copy(done = 3000).overall() > assets.overall())
        val next = assets.copy(substep = 5, done = 0, total = 1)
        assertEquals(assets.copy(done = 5217).overall(), next.overall(), 0.00001f)
        assertTrue(next.copy(done = 1).overall() > next.overall())
        val urls = DownloadMirror.candidates("https://resources.download.minecraft.net/ab/abc", DownloadSource.Auto)
        val sources = PackDownloadSources()
        sources.record(urls.first(), 0, 0, false)
        assertEquals("https://resources.download.minecraft.net/ab/abc", sources.order(urls).first())
    }

    private val sha = "a".repeat(40)
    private val game = """"game":"minecraft","dependencies":{"minecraft":"1.20.1"}"""
    private fun pack(vararg files: Pair<String, String>, test: (File, File) -> Unit) {
        val dir = java.nio.file.Files.createTempDirectory("pack-test").toFile()
        try {
            val file = File(dir, "pack.zip")
            ZipOutputStream(file.outputStream()).use { out ->
                files.forEach { (name, text) ->
                    out.putNextEntry(ZipEntry(name))
                    out.write(text.toByteArray())
                    out.closeEntry()
                }
            }
            test(dir, file)
        } finally { dir.deleteRecursively() }
    }

    @Test fun reuseVerifiesContentAndKeepsInstancesIndependent() {
        pack("unused" to "test") { root, _ ->
            val local = File(root, "versions/old/mods/demo.jar.disabled")
            local.parentFile!!.mkdirs()
            local.writeText("original")
            val target = File(root, "staging/mods/demo.jar")
            val hash = GameDownloader.sha1(local)
            val file = PackFile("mods/demo.jar", listOf("https://cdn.modrinth.com/demo.jar"), hash, local.length())
            val matches = ModpackInstaller.localFiles(root, listOf(file)).getValue(file.path)
            val task = DownloadTask(target, file.downloads.first(), hash, file.size)
            assertTrue(ModpackInstaller.reuse(task, matches))
            local.writeText("modified")
            assertEquals("original", target.readText())
            target.delete()
            assertFalse(ModpackInstaller.reuse(task, matches))
            assertFalse(target.exists())
        }
    }

    @Test fun autoSourcePrefersFastSuccessfulHostAndRetainsFallback() {
        val urls = DownloadMirror.candidates("https://cdn.modrinth.com/data/demo.jar", DownloadSource.Auto)
        val sources = PackDownloadSources()
        sources.record(urls[0], 1048576, 3500, true)
        sources.record(urls[1], 1048576, 300, true)
        assertEquals(urls.reversed(), sources.order(urls))
        sources.record(urls[1], 0, 0, false)
        assertEquals(urls, sources.order(urls))
    }

    @Test fun downloadSpacesSurviveCatalogMirrorsAndRedirects() {
        val raw = "https://cdn.modrinth.com/data/ch7UHY2J/versions/PPhWUGkB/2.4.7 SERVER.mrpack"
        val encoded = raw.replace(" SERVER", "%20SERVER")
        val json = com.google.gson.JsonParser.parseString("""[{"game_versions":["1.20.1"],"loaders":[],"files":[{"filename":"2.4.7 SERVER.mrpack","url":"$raw"}]}]""")
        assertEquals(encoded, OnlineCatalogApi.files(json, CatalogSource.MODRINTH).single().url)
        val mirror = encoded.replace("cdn.modrinth.com", "mod.mcimirror.top")
        assertEquals(listOf(mirror, encoded), DownloadMirror.candidates(raw, DownloadSource.Auto))
        assertEquals(encoded, DownloadMirror.resolveRedirect(mirror, raw))
        assertEquals(encoded, DownloadMirror.resolveRedirect(encoded, "2.4.7 SERVER.mrpack"))
        val signed = "$encoded?token=a+b%2Fc"
        assertEquals(signed, DownloadMirror.resolveRedirect(mirror, signed))
        assertFalse(DownloadMirror.allowedHop(DownloadMirror.resolveRedirect(mirror, "https://invalid.example/a b"), false))
    }

    @Test fun wrappedManifestsKeepTheirOwnOverrides() {
        val manifest = """{$game,"files":[]}"""
        pack("./包/Modrinth.Index.json" to manifest, "./包/overrides/config/a" to "base",
            "包\\client-overrides\\config\\a" to "client", "overrides/config/a" to "unrelated") { dir, file ->
            val parsed = ModpackArchive.parse(file)
            ZipFile(file).use { zip ->
                val entries = ModpackArchive.overrides(zip, parsed.overrides)
                runBlocking { ModpackInstaller.extract(zip, entries, dir) {} }
                assertEquals("client", File(dir, "config/a").readText())
            }
        }
        val cf = """{"manifestType":"minecraftModpack","minecraft":{"version":"1.20.1"},"files":[]}"""
        pack("wrapper/pack/MANIFEST.JSON" to cf, "wrapper/pack/Overrides/options.txt" to "ok") { _, file ->
            val parsed = ModpackArchive.parse(file)
            ZipFile(file).use { assertEquals(setOf("options.txt"), ModpackArchive.overrides(it, parsed.overrides).keys) }
        }
        pack("one/manifest.json" to cf, "two/manifest.json" to cf) { _, file ->
            assertThrows(IllegalArgumentException::class.java) { ModpackArchive.parse(file) }
        }
        val url = "https://cdn.modrinth.com/data/[Fabric] mod%20v1.jar?sig=a[b]"
        assertEquals("https://cdn.modrinth.com/data/%5BFabric%5D%20mod%20v1.jar?sig=a[b]", DownloadMirror.encodeSpaces(url))
    }

    @Test fun clientFilesAndOverridePrecedence() {
        val manifest = """{$game,"files":[{"env":{"client":"unsupported"}},{"path":"mods/[中文] a.jar","hashes":{"sha1":"$sha"},
            "downloads":["http://invalid","https://cdn.modrinth.com/a file.jar","https://cdn.modrinth.com/b"]}]}"""
        pack("modrinth.index.json" to manifest, "overrides/config/中文.txt" to "base",
            "client-overrides/config/中文.txt" to "client", "server-overrides/x" to "ignore") { dir, file ->
            val parsed = ModpackArchive.parse(file)
            assertEquals(2, parsed.files.single().downloads.size)
            ZipFile(file).use { zip ->
                val entries = ModpackArchive.overrides(zip, parsed.overrides)
                assertEquals(1, entries.size)
                runBlocking { ModpackInstaller.extract(zip, entries, dir) {} }
                assertEquals("client", File(dir, "config/中文.txt").readText())
            }
        }
    }

    @Test fun curseMetadataAndCustomOverrides() {
        val manifest = """{"manifestType":"minecraftModpack","minecraft":{"version":"1.20.1","modLoaders":[{"id":"fabric-loader-0.15.11"}]},
            "files":[{"projectID":11,"fileID":12345}],"overrides":"custom/"}"""
        pack("manifest.json" to manifest, "modlist.html" to "", "custom/options.txt" to "ok") { _, file ->
            val parsed = ModpackArchive.parse(file)
            assertEquals("0.15.11", parsed.loaderVersion)
            assertEquals(listOf("custom"), parsed.overrides)
            val ref = parsed.files.single().curse!!
            assertEquals(CurseRef(11, 12345), ref)
            val response = """{"data":{"modId":11,"id":12345,"fileName":"real mod.jar","downloadUrl":null,"hashes":[{"algo":1,"value":"$sha"}]}}"""
            val resolved = ModpackInstaller.curseFile(ref, response)
            assertEquals("mods/real mod.jar", resolved.path)
            assertTrue(resolved.downloads.single().endsWith("/12/345/real%20mod.jar"))
            assertThrows(IllegalArgumentException::class.java) { ModpackInstaller.curseFile(ref.copy(file = 3), response) }
        }
    }

    @Test fun refusesConflictsAndUnsafePaths() {
        for (paths in listOf(listOf("demo.json"), listOf("config", "config/x"), listOf("mods/X", "mods/x"),
            listOf("mods/x.part"), listOf("../outside"))) {
            assertThrows(IllegalArgumentException::class.java) { ModpackInstaller.checkPaths(paths, "demo") }
        }
        pack("modrinth.index.json" to """{$game,"files":[]}""", "overrides/../bad" to "bad") { _, file ->
            assertThrows(IllegalArgumentException::class.java) { ModpackArchive.parse(file) }
        }
    }

    @Test fun checksStrongHashAndSuggestsUnusedId() {
        pack("x" to "") { root, _ ->
            File(root, "versions/modpack").mkdirs()
            assertEquals("modpack-3", ModpackInstaller.suggestName(root, "原版", setOf("modpack-2")))
            val target = File(root, "test").apply { writeText("abc") }
            val task = DownloadTask(target, "https://cdn.modrinth.com/a", null, 3L, sha512 = "0".repeat(128))
            assertFalse(GameDownloader.satisfied(task))
            assertTrue(GameDownloader.satisfied(task.copy(sha512 = "ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a2192992a274fc1a836ba3c23a3feebbd454d4423643ce80e2a9ac94fa54ca49f")))
        }
    }
}
