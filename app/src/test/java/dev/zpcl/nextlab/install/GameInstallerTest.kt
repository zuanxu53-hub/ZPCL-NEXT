package dev.zpcl.nextlab

import com.google.gson.JsonParser
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GameInstallerTest {
    private fun obj(s: String) = JsonParser.parseString(s).asJsonObject

    @Test fun mavenPath() {
        assertEquals("net/fabricmc/intermediary/1.20.1/intermediary-1.20.1.jar", MavenCoord.parse("net.fabricmc:intermediary:1.20.1").path)
        assertEquals("a/b/c/1/c-1-client.zip", MavenCoord.parse("a.b:c:1:client@zip").path)
    }

    @Test fun rulesEvaluateAsLinuxArm64() {
        val rules = JsonParser.parseString("""[{"action":"allow"},{"action":"disallow","os":{"name":"osx"}}]""").asJsonArray
        assertTrue(VersionProfile.allowed(rules))
        val osxOnly = JsonParser.parseString("""[{"action":"allow","os":{"name":"osx"}}]""").asJsonArray
        assertFalse(VersionProfile.allowed(osxOnly))
        val demo = JsonParser.parseString("""[{"action":"allow","features":{"is_demo_user":true}}]""").asJsonArray
        assertFalse(VersionProfile.allowed(demo))
    }

    @Test fun mergeLoaderOverVanilla() {
        val vanilla = VersionProfile.parse(obj("""{"id":"1.20.1","type":"release","mainClass":"net.minecraft.client.main.Main",
            "javaVersion":{"majorVersion":17},
            "downloads":{"client":{"url":"https://piston-data.mojang.com/c.jar","sha1":"${"a".repeat(40)}","size":1}},
            "assetIndex":{"id":"5","url":"https://piston-meta.mojang.com/i.json","sha1":"${"b".repeat(40)}","size":1},
            "arguments":{"game":["--username","${'$'}{auth_player_name}",{"rules":[{"action":"allow","features":{"has_custom_resolution":true}}],"value":["--width","1"]}],"jvm":["-cp","${'$'}{classpath}"]},
            "libraries":[{"name":"org.ow2.asm:asm:9.3"},{"name":"org.lwjgl:lwjgl:3.3.1"},
              {"name":"org.lwjgl:lwjgl:3.3.1:natives-linux"}]}"""))
        val fabric = VersionProfile.parse(obj("""{"id":"fab","inheritsFrom":"1.20.1","mainClass":"net.fabricmc.loader.impl.launch.knot.KnotClient",
            "arguments":{"game":[],"jvm":["-DFabricMcEmu= net.minecraft.client.main.Main "]},
            "libraries":[{"name":"org.ow2.asm:asm:9.6","url":"https://maven.fabricmc.net/"}]}"""))
        val merged = VersionProfile.merge(fabric, vanilla)
        assertEquals("net.fabricmc.loader.impl.launch.knot.KnotClient", merged.mainClass)
        assertEquals(17, merged.javaMajor)
        assertEquals(listOf("org.ow2.asm:asm" to "9.6", "org.lwjgl:lwjgl" to "3.3.1"),
            merged.libraries.map { it.first.let { c -> "${c.group}:${c.artifact}" to c.version } })
        assertEquals("https://maven.fabricmc.net/org/ow2/asm/asm/9.6/asm-9.6.jar", merged.libraries[0].second.url)
        assertEquals(listOf("--username", "Steve"), merged.expand(merged.gameArgs, mapOf("auth_player_name" to "Steve")))
        val cp = merged.classpath(File("/r"), File("/apk/lwjgl.jar")).map { it.path.replace('\\', '/') }
        assertEquals(listOf("/apk/lwjgl.jar", "/r/libraries/org/ow2/asm/asm/9.6/asm-9.6.jar", "/r/versions/1.20.1/1.20.1.jar"), cp)
    }

    @Test fun mirrorMapping() {
        assertEquals("https://bmclapi2.bangbang93.com/maven/net/x.jar", DownloadMirror.mirror("https://libraries.minecraft.net/net/x.jar"))
        assertEquals("https://bmclapi2.bangbang93.com/assets/ab/abc", DownloadMirror.mirror("https://resources.download.minecraft.net/ab/abc"))
        assertEquals(listOf("https://bmclapi2.bangbang93.com/fabric-meta/v2/x", "https://meta.fabricmc.net/v2/x"),
            DownloadMirror.candidates("https://meta.fabricmc.net/v2/x", DownloadSource.Auto))
        assertTrue(DownloadMirror.candidates("https://evil.example/x", DownloadSource.Auto).isEmpty())
        // 官方与镜像互为兜底：资源文件在任一源无法解析时都还能换另一个源。
        val asset = "https://resources.download.minecraft.net/ab/abc"
        val mirrored = "https://bmclapi2.bangbang93.com/assets/ab/abc"
        assertEquals(listOf(asset, mirrored), DownloadMirror.candidates(asset, DownloadSource.Official))
        assertEquals(listOf(mirrored, asset), DownloadMirror.candidates(asset, DownloadSource.Mirror))
        assertEquals(listOf(mirrored, asset), DownloadMirror.candidates(asset, DownloadSource.Auto))
        assertTrue(DownloadMirror.candidates("http://libraries.minecraft.net/x", DownloadSource.Official).isEmpty())
        assertNull(DownloadMirror.mirror("https://meta.quiltmc.org/v3/x"))
    }

    @Test fun installerUrlsAndNames() {
        assertEquals("https://maven.minecraftforge.net/net/minecraftforge/forge/1.20.1-47.2.0/forge-1.20.1-47.2.0-installer.jar",
            ForgeInstaller.installerUrl(VanillaLoader.Forge, "1.20.1", "47.2.0"))
        assertEquals("https://maven.neoforged.net/releases/net/neoforged/neoforge/21.1.77/neoforge-21.1.77-installer.jar",
            ForgeInstaller.installerUrl(VanillaLoader.NeoForge, "1.21.1", "21.1.77"))
        assertEquals("1.20.1-NeoForge-47.1.106", defaultInstallName("1.20.1", VanillaLoader.NeoForge, "1.20.1-47.1.106"))
        assertEquals("1.21.1", defaultInstallName("1.21.1", null, null))
        assertTrue(GameLayout.validName("1.20.1-Fabric-0.15.11"))
        assertFalse(GameLayout.validName("../x"))
        assertFalse(GameLayout.validName("a b"))
    }
}
