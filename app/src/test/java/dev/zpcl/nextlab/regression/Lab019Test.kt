package dev.zpcl.nextlab

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

class Lab019Test {
    private val cf = "https://edge.forgecdn.net/files/7217/946/world.zip"
    private val mr = "https://cdn.modrinth.com/data/AANobbMI/versions/x/sodium.jar"

    @Test fun resourceCdnsAreAllowedAndMirrored() {
        assertTrue(DownloadMirror.allowed(cf))
        assertTrue(DownloadMirror.allowed(mr))
        assertEquals("https://mod.mcimirror.top/files/7217/946/world.zip", DownloadMirror.mirror(cf))
        assertEquals("https://mod.mcimirror.top/data/AANobbMI/versions/x/sodium.jar", DownloadMirror.mirror(mr))
        assertEquals(listOf(DownloadMirror.mirror(cf), cf), DownloadMirror.candidates(cf, DownloadSource.Auto))
        assertEquals(listOf(cf, DownloadMirror.mirror(cf)), DownloadMirror.candidates(cf, DownloadSource.Official))
    }

    @Test fun allowListStillRejectsUnsafeUrls() {
        assertFalse(DownloadMirror.allowed("http://edge.forgecdn.net/a.zip"))
        assertFalse(DownloadMirror.allowed("https://evil.example/a.zip"))
        assertFalse(DownloadMirror.allowed("https://u:p@cdn.modrinth.com/a.jar"))
        assertFalse(DownloadMirror.allowed("https://cdn.modrinth.com:8443/a.jar"))
        assertNull(DownloadMirror.mirror("https://edge.forgecdn.net.evil.example/a.zip"))
    }

    @Test fun skinHeadGeometryMatchesZpcl() {
        val g = skinHeadGeometry(64, 147)
        assertEquals(8, g.faceInset)
        assertEquals(139, g.faceEnd)
        assertEquals(8, g.srcUnit)
        assertEquals(40, g.hatSrcX)
        val hd = skinHeadGeometry(128, 147)
        assertEquals(16, hd.srcUnit)
        assertEquals(80, hd.hatSrcX)
        assertEquals(56f / 64f, SKIN_FACE_RATIO, 1e-6f)
    }

    @Test fun modifyVersionMatching() {
        assertTrue(modifyVersionMatches("1.20.1-47.2.0", "47.2.0"))
        assertTrue(modifyVersionMatches("0.92.2+1.20.1", "0.92.2"))
        assertTrue(modifyVersionMatches("0.16.9", "0.16.9"))
        assertFalse(modifyVersionMatches("0.16.10", "0.16.9"))
        assertEquals(VanillaLoader.Fabric, loaderOf("Fabric"))
        assertEquals(VanillaLoader.NeoForge, loaderOf("NeoForge"))
        assertNull(loaderOf(null))
        assertNull(loaderOf("原版"))
    }

    @Test fun gamePathValidation() {
        assertTrue(VersionOptions.validGamePath(""))
        assertTrue(VersionOptions.validGamePath("instances/survival"))
        assertTrue(VersionOptions.validGamePath("my world/"))
        assertFalse(VersionOptions.validGamePath("/sdcard/mc"))
        assertFalse(VersionOptions.validGamePath("../escape"))
        assertFalse(VersionOptions.validGamePath("a/./b"))
        assertFalse(VersionOptions.validGamePath("a//b"))
        assertFalse(VersionOptions.validGamePath("中文"))
    }

    @Test fun versionOverridesApply() {
        val global = LaunchOptions()
        val other = Renderer.entries.first { it != global.renderer }
        val o = VersionOptions(renderer = other.name, vulkanDriver = "NOPE", gamePath = "sub/dir").applyTo(global)
        assertEquals(other, o.renderer)
        assertEquals(global.vulkanDriver, o.vulkanDriver)
        assertEquals(global.graphicsApi, o.graphicsApi)
        assertEquals("sub/dir", o.gamePath)
        assertEquals("", VersionOptions(gamePath = "../x").applyTo(global).gamePath)
        assertEquals(global.renderer, VersionOptions().applyTo(global).renderer)
    }

    @Test fun resourceImportHelpers() {
        assertEquals(listOf(".jar"), ResourceImport.extensions("mods"))
        assertEquals(listOf(".zip"), ResourceImport.extensions("shaderpacks"))
        assertTrue(".litematic" in ResourceImport.extensions("schematics"))
        assertTrue(ResourceImport.extensions("saves").isEmpty())
        assertEquals("evil.jar", ResourceImport.safeName("../../evil.jar"))
        assertEquals("a_b.zip", ResourceImport.safeName("C:\\x\\a:b.zip"))
        assertEquals("imported", ResourceImport.safeName("..."))
        assertEquals("World/", ResourceImport.worldRoot(listOf("World/region/r.0.0.mca", "World/level.dat", "World/DIM1/level.dat")))
        assertEquals("", ResourceImport.worldRoot(listOf("level.dat", "region/r.0.0.mca")))
        assertNull(ResourceImport.worldRoot(listOf("readme.txt")))
    }

    @Test fun folderSpecsAndProjectionMods() {
        assertEquals("还没有存档", folderSpec("saves").emptyTitle)
        assertEquals(3, folderSpec("saves").downloadIndex)
        assertEquals("导入存档", folderSpec("saves").importText)
        assertNull(folderSpec("screenshots").importText)
        assertEquals(1, folderSpec("mods").downloadIndex)
        assertNull(folderSpec("schematics").downloadText)
        val mods = Files.createTempDirectory("mods").toFile()
        try {
            assertFalse(hasProjectionMod(mods))
            File(mods, "sodium-0.5.jar").writeText("")
            assertFalse(hasProjectionMod(mods))
            File(mods, "Litematica-0.17.jar.disabled").writeText("")
            assertTrue(hasProjectionMod(mods))
        } finally { mods.deleteRecursively() }
    }

    private fun version(root: File, id: String, inherits: String? = null) {
        val dir = File(root, "versions/$id").apply { mkdirs() }
        File(dir, "$id.json").writeText(if (inherits == null) """{"id":"$id"}""" else """{"id":"$id","inheritsFrom":"$inherits"}""")
    }

    private fun req(name: String, loader: VanillaLoader? = null) = InstallRequest(
        OnlineVersion("1.20.1", VersionKind.RELEASE, ""), name, loader, if (loader != null) "0.16.9" else null, overwrite = true)

    @Test fun resetChecks() {
        val root = Files.createTempDirectory("reset").toFile()
        try {
            version(root, "1.20.1")
            version(root, "Fabric", "1.20.1")
            version(root, "Child", "Fabric")
            assertEquals(listOf("Fabric"), GameInstaller.dependents(root, "1.20.1"))
            assertEquals(listOf("Child"), GameInstaller.dependents(root, "Fabric"))
            assertThrows(IOException::class.java) { GameInstaller.checkReset(root, req("Missing")) }
            assertThrows(IOException::class.java) { GameInstaller.checkReset(root, req("1.20.1", VanillaLoader.Fabric)) }
            assertThrows(IOException::class.java) { GameInstaller.checkReset(root, req("Fabric", VanillaLoader.Fabric)) }
            GameInstaller.checkReset(root, req("1.20.1"))
            GameInstaller.checkReset(root, req("Child", VanillaLoader.Fabric))
        } finally { root.deleteRecursively() }
    }

    @Test fun mobileGluesListedOnce() {
        assertEquals(1, Renderer.entries.count { it.library == "libmobileglues.so" })
        assertEquals(Renderer.MOBILEGLUES, Renderer.byName(Renderer.LEGACY_MG_GL40))
        assertFalse(LaunchOptions().mobileGluesGl40)
    }

    @Test fun processorJavaFromClassHeader() {
        val h = byteArrayOf(0xCA.toByte(), 0xFE.toByte(), 0xBA.toByte(), 0xBE.toByte(), 0, 0, 0, 52)
        assertEquals(8, ForgeInstaller.classFileJavaMajor(h))
        assertEquals(25, ForgeInstaller.classFileJavaMajor(h.copyOf().also { it[7] = 69 }))
        assertNull(ForgeInstaller.classFileJavaMajor(byteArrayOf(1, 2, 3, 4, 0, 0, 0, 52)))
        assertNull(ForgeInstaller.classFileJavaMajor(h.copyOf(5)))
        assertEquals(17, BundledJava.forMajor(maxOf(17, 8)).major)
    }

    @Test fun processorFailureIsDescribed() {
        val dir = Files.createTempDirectory("out").toFile()
        try {
            val missing = File(dir, "forge-client.jar")
            assertEquals("安装步骤产物校验失败：未生成 forge-client.jar", ForgeInstaller.describeOutputs(mapOf(missing to "5204a74b2c71"), false))
            missing.writeText("x")
            val msg = ForgeInstaller.describeOutputs(mapOf(missing to "5204a74b2c71"), true)
            assertTrue(msg.startsWith("安装步骤的 Java 进程意外结束"))
            assertTrue(msg.contains("期望 5204a74b") && msg.contains("实际 " + GameDownloader.sha1(missing).take(8)))
            assertEquals("c / d", JvmTask.tail("a\n\n b \nc\n  \nd\n", 2))
        } finally { dir.deleteRecursively() }
    }
}
