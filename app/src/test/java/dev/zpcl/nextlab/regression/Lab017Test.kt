package dev.zpcl.nextlab

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class Lab017Test {
    @Test fun loaderConflictRules() {
        // 四大加载器互斥
        assertEquals(VanillaLoader.Forge, loaderConflict(VanillaLoader.Fabric, VanillaLoader.Forge, false))
        assertNull(loaderConflict(VanillaLoader.Fabric, VanillaLoader.Fabric, false))
        // OptiFine 只能与 Forge 同装
        assertNull(loaderConflict(VanillaLoader.OptiFine, VanillaLoader.Forge, false))
        assertNull(loaderConflict(VanillaLoader.OptiFine, null, false))
        assertEquals(VanillaLoader.Fabric, loaderConflict(VanillaLoader.OptiFine, VanillaLoader.Fabric, false))
        assertNull(loaderConflict(VanillaLoader.Forge, null, true))
        assertEquals(VanillaLoader.OptiFine, loaderConflict(VanillaLoader.Quilt, null, true))
        // Cleanroom 与全部互斥
        assertEquals(VanillaLoader.OptiFine, loaderConflict(VanillaLoader.Cleanroom, null, true))
        assertEquals(VanillaLoader.Forge, loaderConflict(VanillaLoader.Cleanroom, VanillaLoader.Forge, false))
        assertEquals("1.20.1-OptiFine_HD_U_I6", defaultInstallName("1.20.1", null, null, "HD U I6"))
    }

    @Test fun offlineSkinLegacyPackCleanup() {
        val dir = Files.createTempDirectory("opt").toFile()
        val f = File(dir, "options.txt")
        File(dir, "resourcepacks/ZPCL-Offline-Skin/pack.mcmeta").apply { parentFile!!.mkdirs(); writeText("{}") }
        f.writeText("lang:zh_cn\nresourcePacks:[\"vanilla\",\"file/ZPCL-Offline-Skin\"]\nincompatibleResourcePacks:[\"file/ZPCL-Offline-Skin\"]\n")
        OfflineSkin.cleanupLegacy(dir)
        val lines = f.readLines()
        assertTrue(lines.contains("resourcePacks:[\"vanilla\"]"))
        assertTrue(lines.contains("incompatibleResourcePacks:[]"))
        assertTrue(lines.contains("lang:zh_cn"))
        assertFalse(File(dir, "resourcepacks/ZPCL-Offline-Skin").exists())
        dir.deleteRecursively()
    }

    private fun zip(file: File, vararg entries: String) = ZipOutputStream(file.outputStream()).use { z ->
        for (e in entries) { z.putNextEntry(ZipEntry(e)); if (!e.endsWith("/")) z.write(byteArrayOf(1, 2)); z.closeEntry() }
    }

    @Test fun extractWorldFindsLevelDat() {
        val dir = Files.createTempDirectory("w").toFile()
        val z = File(dir, "pack.zip"); zip(z, "outer/My World/level.dat", "outer/My World/region/r.0.0.mca", "readme.txt")
        val saves = File(dir, "saves").also { it.mkdirs() }
        val world = FileDownloads.extractWorld(z, saves)
        assertEquals("My World", world.name)
        assertTrue(File(world, "level.dat").isFile && File(world, "region/r.0.0.mca").isFile)
        assertFalse(File(saves, "readme.txt").exists())
        assertEquals("My World-1", FileDownloads.extractWorld(z, saves).name)
        dir.deleteRecursively()
    }

    @Test fun extractWorldRejectsTraversal() {
        val dir = Files.createTempDirectory("w").toFile()
        val z = File(dir, "bad.zip"); zip(z, "w/level.dat", "w/../../evil.txt")
        assertThrows(IOException::class.java) { FileDownloads.extractWorld(z, File(dir, "saves").also { it.mkdirs() }) }
        assertFalse(File(dir, "evil.txt").exists())
        dir.deleteRecursively()
    }

    @Test fun unsafeFileNames() {
        assertTrue(FileDownloads.validFileName("sodium-0.5.jar"))
        listOf("../a.jar", "a/b.jar", ".hidden", "..", "", "a\\b").forEach { assertFalse(it, FileDownloads.validFileName(it)) }
    }

    @Test fun toastDuration() {
        assertEquals(800L + 5 * 180L, pclToastDurationMs("ok"))
        assertEquals(800L + 23 * 180L, pclToastDurationMs("x".repeat(100)))
    }
}
