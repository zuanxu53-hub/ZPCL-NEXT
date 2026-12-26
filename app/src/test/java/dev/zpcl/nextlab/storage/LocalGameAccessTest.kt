package dev.zpcl.nextlab

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 只含测试自造文本；不使用厂商客户端、真实账号、网络或 Android Context。 */
class LocalGameAccessTest {
    @get:Rule val temp = TemporaryFolder()
    private fun hash(text: String, algorithm: String = "SHA-1") = MessageDigest.getInstance(algorithm)
        .digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    private val meta = "versions/1.20.1/1.20.1.json"
    private val client = "versions/1.20.1/1.20.1.jar"
    private val index = "assets/indexes/5.json"
    private val library = "libraries/example/neutral/1/neutral-1.jar"
    private val desktop = "libraries/example/desktop/1/desktop-1.jar"
    private val log = "assets/log_configs/client-1.12.xml"
    private val asset = "assets/objects/${hash("asset").take(2)}/${hash("asset")}"
    private val objectRecord get() = """{"hash":"${hash("asset")}","size":5}"""
    private val defaultIndex get() = """{"objects":{"sounds/a.ogg":$objectRecord,"sounds/b.ogg":$objectRecord}}"""
    private fun fields(text: String) = "\"size\":${text.toByteArray().size},\"sha1\":\"${hash(text)}\""

    private data class Sample(val release: VanillaRelease, val contents: Map<String, String>)
    private fun sample(indexText: String = defaultIndex, total: Long = 10L): Sample {
        val metadata = """{
          "id":"1.20.1","type":"release","mainClass":"net.minecraft.client.main.Main","assets":"5","javaVersion":{"majorVersion":17},
          "downloads":{"client":{${fields("local client")}}},"assetIndex":{"id":"5",${fields(indexText)},"totalSize":$total},
          "libraries":[{"name":"example:neutral:1","downloads":{"artifact":{"path":"${library.removePrefix("libraries/")}",${fields("library")}}}},
          {"name":"example:desktop:1","rules":[{"action":"allow","os":{"name":"osx"}}],"downloads":{"artifact":{"path":"${desktop.removePrefix("libraries/")}",${fields("desktop")}}}}],
          "logging":{"client":{"file":{"id":"client-1.12.xml",${fields("log file")}}}}}
        """.trimIndent()
        return Sample(VanillaRelease("1.20.1", 17, "5", hash(metadata, "SHA-256")),
            linkedMapOf(meta to metadata, client to "local client", index to indexText, library to "library", asset to "asset"))
    }

    private fun zip(files: Map<String, String>, prefix: String = ""): ByteArray = ByteArrayOutputStream().use { out ->
        ZipOutputStream(out).use { z -> for ((path, text) in files) {
            z.putNextEntry(ZipEntry(prefix + path)); z.write(text.toByteArray()); z.closeEntry()
        } }; out.toByteArray()
    }

    private fun base() = temp.newFolder().canonicalFile
    private fun install(base: File, s: Sample, input: ByteArray): PreparedGame = input.inputStream().use {
        GameInstall.install(base, s.release, it)
    }
    private fun rejected(s: Sample, input: ByteArray) {
        val base = base()
        assertThrows(Exception::class.java) { install(base, s, input) }
        assertFalse(GameInstall.gameRoot(base, s.release).exists())
        assertFalse(File(base, "games/.incoming-${s.release.id}").exists())
    }

    @Test fun installsFlatOrMinecraftWrappedArchivesAndRechecksFromDisk() {
        val s = sample()
        for (prefix in listOf("", ".minecraft/")) {
            val files = s.contents + mapOf(desktop to "desktop", log to "log file", "assets/" to "", "libraries/" to "") +
                (if (prefix.isEmpty()) emptyMap() else mapOf("" to ""))
            val base = base(); val game = install(base, s, zip(files, prefix))
            assertEquals(GameInstall.gameRoot(base, s.release), game.root)
            assertEquals(listOf(library, client), game.classpath.map { it.relativeTo(game.root).invariantSeparatorsPath })
            assertEquals(1, game.libraryCount); assertEquals(1, game.assetObjectCount)
            assertEquals(17, game.javaMajor); assertEquals("5", game.assetIndexId)
            assertEquals(s.contents.keys, game.root.walkTopDown().filter(File::isFile).map { it.relativeTo(game.root).invariantSeparatorsPath }.toSet())
            val fresh = GameInstall.inspect(base, s.release)
            assertEquals(game.classpath, fresh.classpath)
            assertTrue(LocalGameAccess.describe(fresh).contains("没有登录或启动游戏"))
        }
    }

    @Test fun unsupportedOrChangedMetadataCannotAuthorizeItsOwnFiles() {
        val s = sample()
        assertThrows(IllegalArgumentException::class.java) { VanillaRelease.official("../1.20.1") }
        assertThrows(IllegalArgumentException::class.java) { VanillaRelease.official("latest-release") }
        rejected(s.copy(release = VanillaRelease.official(s.release.id)), zip(s.contents))
        rejected(s, zip(s.contents + (meta to s.contents.getValue(meta).replace("1.20.1", "1.20.9"))))
        rejected(s, zip(s.contents + (meta to "x".repeat(128 * 1024 + 1))))
    }

    @Test fun rejectsMissingAndSameLengthChangedClientLibraryIndexAndObjects() {
        val s = sample()
        for (path in listOf(meta, client, library, index, asset)) {
            rejected(s, zip(s.contents - path))
            rejected(s, zip(s.contents + (path to "x".repeat(s.contents.getValue(path).length))))
        }
        rejected(s, zip(s.contents + (asset to "asset too long")))
    }

    @Test fun recognizesLogicalAliasesWithoutAcceptingConflictingSizesPathsOrTotals() {
        val badIndexes = listOf(defaultIndex.replace("sounds/a.ogg", "../outside") to 10L,
            defaultIndex.replaceFirst("\"size\":5", "\"size\":4") to 9L,
            defaultIndex to 5L,
            defaultIndex.replace(hash("asset"), "not-a-hash") to 10L)
        for ((indexText, total) in badIndexes) {
            val s = sample(indexText, total); rejected(s, zip(s.contents))
        }
    }

    @Test fun rejectsUnknownFilesDirectoriesAndMixedRoots() {
        val s = sample()
        for (extra in listOf("saves/level.dat", "launcher_accounts.json", "mods/test.jar", "extra/", "$meta/", "../outside", "a\\b", "/abs", "C:/abs", ".minecraft/$meta"))
            rejected(s, zip(s.contents + (extra to if (extra.endsWith('/')) "" else "x")))
        val mixed = s.contents.mapKeys { ".minecraft/${it.key}" } + (library to "library")
        rejected(s, zip(mixed))
    }

    @Test fun rejectsInvalidCentralDirectoryFramingCountsAndLinks() {
        val s = sample(); val good = zip(s.contents); val end = good.size - 22
        fun change(f: (ByteBuffer, Int) -> Unit) = good.clone().also { bytes ->
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN); f(b, b.getInt(end + 16))
        }
        for (bytes in listOf(good.copyOf(good.size - 10), good + byteArrayOf(0),
            change { b, _ -> b.putShort(end + 8, 9000); b.putShort(end + 10, 9000) },
            change { b, _ -> b.putShort(end + 8, 1); b.putShort(end + 10, 1) },
            change { b, start -> b.putShort(start + 28, 1000) },
            change { b, start -> b.putInt(start + 38, 0xa000 shl 16) },
            change { b, start -> b.putInt(start + 24, (MAX_GAME_FILE + 1).toInt()) },
            change { b, start -> b.putShort(start + 8, (b.getShort(start + 8).toInt() or 1).toShort()) })) rejected(s, bytes)
    }

    @Test fun rejectsDuplicateMemberNames() {
        val s = sample()
        val from = "versions/1.20.1/1.20.1.abc".toByteArray(); val to = client.toByteArray()
        val archive = zip(s.contents + (String(from) to "extra"))
        for (i in 0..archive.size - from.size) if (from.indices.all { archive[i + it] == from[it] }) to.copyInto(archive, i)
        rejected(s, archive)
    }

    @Test fun failureCannotOverwriteUserDataAndDiskChecksNeverTrustAnOldResult() {
        val s = sample(); val bytes = zip(s.contents); val base = base()
        val game = install(base, s, bytes)
        val save = File(game.root, "saves/world/level.dat"); save.parentFile!!.mkdirs(); save.writeText("my world")
        val untouched = File(game.root, "options.txt").apply { writeText("settings") }
        GameInstall.inspect(base, s.release)
        val existingClient = File(game.root, client); existingClient.writeText("local clienX")
        assertThrows(Exception::class.java) { GameInstall.inspect(base, s.release) }
        assertThrows(Exception::class.java) { install(base, s, bytes) }
        assertEquals("local clienX", existingClient.readText()); assertEquals("my world", save.readText()); assertEquals("settings", untouched.readText())
        existingClient.delete(); assertThrows(Exception::class.java) { GameInstall.inspect(base, s.release) }
    }

    @Test fun interruptedImportScratchIsRecoverableAndNeverReplacesAnExistingDirectory() {
        val s = sample(); val base = base()
        val leftovers = File(base, "games/.incoming-${s.release.id}/files/assets").apply { mkdirs() }
        File(leftovers, "unfinished").writeText("partial")
        val bytes = zip(s.contents); val done = install(base, s, bytes)
        assertFalse(leftovers.exists()); assertTrue(File(done.root, meta).isFile)
        val other = base(); val root = GameInstall.gameRoot(other, s.release).apply { mkdirs() }
        val setting = File(root, "options.txt").apply { writeText("keep") }
        assertThrows(Exception::class.java) { install(other, s, bytes) }
        assertEquals("keep", setting.readText()); assertFalse(File(root, meta).exists())
    }

    @Test fun diskAndScratchLinksAreNeverFollowed() {
        val s = sample(); val base = base(); val games = File(base, "games").apply { mkdir() }
        val outside = temp.newFolder().canonicalFile
        val guard = File(outside, "guard").apply { writeText("outside") }
        val link = File(games, ".incoming-${s.release.id}").toPath()
        try { Files.createSymbolicLink(link, outside.toPath()) } catch (_: IOException) {
            assumeTrue("本机不允许普通进程创建符号链接", false)
        } catch (_: UnsupportedOperationException) { assumeTrue("文件系统不支持符号链接", false) }
        val game = install(base, s, zip(s.contents))
        assertEquals("outside", guard.readText())
        val local = File(game.root, client).toPath(); Files.delete(local)
        val matchingFile = File(outside, "same-bytes").apply { writeText(s.contents.getValue(client)) }
        Files.createSymbolicLink(local, matchingFile.toPath())
        assertThrows(Exception::class.java) { GameInstall.inspect(base, s.release) }
    }

    @Test fun streamsHaveAHardLimitAndZeroProgressIsNotAnEndMarker() {
        val data = "123456789".toByteArray()
        fun copy(stream: InputStream, limit: Long) = transferGameBytes(stream, null, limit, ByteArray(3))
        assertEquals(9L, copy(data.inputStream(), 9)); assertEquals(0L, copy(byteArrayOf().inputStream(), 0))
        assertThrows(IllegalArgumentException::class.java) { copy(data.inputStream(), 8) }
        val stalled = object : InputStream() { override fun read() = 0; override fun read(b: ByteArray, off: Int, len: Int) = 0 }
        assertThrows(IllegalArgumentException::class.java) { copy(stalled, 42) }
    }
}
