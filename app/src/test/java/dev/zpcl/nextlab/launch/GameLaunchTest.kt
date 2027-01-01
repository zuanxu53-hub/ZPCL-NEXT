package dev.zpcl.nextlab

import com.google.gson.JsonParser
import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GameLaunchTest {
    @Test fun androidJnaOnlyForVerifiedNativeAbi() {
        assertTrue(JnaRuntime.supports("5.17.0"))
        assertTrue(JnaRuntime.supports("5.19.1-mojang"))
        assertFalse(JnaRuntime.supports(null))
        assertFalse(JnaRuntime.supports("5.12.1"))
    }

    private val d = "${'$'}"

    private fun profile() = VersionProfile.parse(JsonParser.parseString("""{"id":"1.20.1","type":"release",
        "mainClass":"net.minecraft.client.main.Main","javaVersion":{"majorVersion":17},
        "downloads":{"client":{"url":"https://x/c.jar"}},"assetIndex":{"id":"5"},
        "arguments":{"game":["--username","$d{auth_player_name}","--uuid","$d{auth_uuid}","--assetIndex","$d{assets_index_name}",
          "--quickPlayPath","$d{quickPlayPath}","--accessToken","$d{auth_access_token}"],
          "jvm":["-Djava.library.path=$d{natives_directory}","-Djna.tmpdir=$d{natives_directory}","-Djna.boot.library.path=/bad","-Djna.nosys=false","-javaagent:/x.jar",
            "-Dminecraft.launcher.brand=$d{launcher_name}","-cp","$d{classpath}"]},
        "libraries":[{"name":"org.ow2.asm:asm:9.6"},{"name":"org.lwjgl:lwjgl:3.3.1"},{"name":"org.lwjgl.lwjgl:lwjgl:2.9.4"}]}""").asJsonObject)

    private fun dirs(): LaunchDirs {
        val root = Files.createTempDirectory("game").toFile()
        listOf("libraries/org/ow2/asm/asm/9.6/asm-9.6.jar", "versions/1.20.1/1.20.1.jar", "lwjgl.jar").forEach {
            File(root, it).apply { parentFile.mkdirs(); writeText("x") }
        }
        return LaunchDirs(root, File("/apk/lib"), File(root, "cache"), File(root, "lwjgl.jar"))
    }

    @Test fun quickPlayUsesOneFolderArgumentInTheSelectedInstanceOnly() {
        val dirs = dirs()
        val version = profile()
        val options = LaunchOptions(gamePath = "instances/Custom", gameArgs =
            "--server play.example.org --port 25565 --quickPlayMultiplayer=example.org --quickPlayRealms 1 --quickPlaySingleplayer old --demo")
        val world = "Doğa evi"
        val spec = LaunchSpec(version.id, 2048, "Alex", 640, 480, world = world)
        fun launch(s: LaunchSpec) = GameLaunch.arguments(version, dirs, s, "lab", 4, "14", options)
        File(dirs.gameRoot, "saves/$world/level.dat").apply { parentFile!!.mkdirs(); writeText("other") }
        assertThrows(IllegalArgumentException::class.java) { launch(spec) }
        File(dirs.gameRoot, "instances/Custom/saves/$world/level.dat").apply { parentFile!!.mkdirs(); writeText("world") }
        val args = launch(spec)
        assertEquals(listOf("--demo", "--quickPlaySingleplayer", world), args.takeLast(3))
        assertEquals(1, args.count { it.startsWith("--quickPlay") })
        assertFalse(args.contains("--server") || args.contains("--port"))
        val normal = launch(spec.copy(world = null))
        assertTrue("--server" in normal && world !in normal)
        assertTrue(WorldQuickPlay.legacyVersion("1.19.4-Forge"))
        assertFalse(WorldQuickPlay.legacyVersion("1.20.1"))
        assertFalse(WorldQuickPlay.legacyVersion("26.3-Fabric"))
    }

    @Test fun quickPlayRejectsPathsAndCommandLines() {
        for (name in listOf("../other", "a/b", "a\\b", "..", "", "--server", "first\n--server")) {
            assertThrows(IllegalArgumentException::class.java) { WorldQuickPlay.checkName(name) }
        }
    }

    @Test fun forgeSdlClasspathReplacesLwjglCoreWithSinglePatchedOrgLwjglJar() {
        val root = Files.createTempDirectory("forge-sdl").toFile()
        val original = File(root, "libraries/org/lwjgl/lwjgl/3.4.3/lwjgl-3.4.3.jar")
        original.parentFile.mkdirs(); original.writeText("original-sha-checked-jar")
        val other = File(root, "libraries/org/lwjgl/lwjgl-sdl/3.4.3/lwjgl-sdl-3.4.3.jar")
        other.parentFile.mkdirs(); other.writeText("sdl")
        val patched = File(root, "private/lwjgl-3.4.3-patched.jar").apply { parentFile.mkdirs(); writeText("patched-org-lwjgl-module") }
        val client = File(root, "versions/26.3/26.3.jar").apply { parentFile.mkdirs(); writeText("client") }
        val profile = VersionProfile(
            id = "26.3-Forge-test", type = "release", mainClass = "net.minecraftforge.bootstrap.ForgeBootstrap",
            libraries = listOf(
                MavenCoord.parse("org.lwjgl:lwjgl:3.4.3") to RemoteFile("libraries/org/lwjgl/lwjgl/3.4.3/lwjgl-3.4.3.jar", null, null, null),
                MavenCoord.parse("org.lwjgl:lwjgl-sdl:3.4.3") to RemoteFile("libraries/org/lwjgl/lwjgl-sdl/3.4.3/lwjgl-sdl-3.4.3.jar", null, null, null),
            ), client = RemoteFile("versions/26.3/26.3.jar", null, null, null), assetIndex = null,
            javaMajor = 25, gameArgs = emptyList(), jvmArgs = emptyList(),
        )
        val cp = profile.classpath(root, File(root, "pojav.jar"), patched)
        assertEquals(1, cp.count { it.name == patched.name })
        assertFalse(original in cp)
        assertTrue(other in cp)
        assertEquals(client, cp.last())
        // The metadata target remains untouched for JSON SHA-1 checks/download repair.
        assertEquals("original-sha-checked-jar", original.readText())
        root.deleteRecursively()
    }

    @Test fun glfw34UsesMatchedBindingsWithoutSdl() {
        val dirs = dirs()
        val runtime = File(dirs.gameRoot, "lwjgl34").apply { mkdirs() }
        val jar = File(runtime, "lwjgl-glfw34.jar").apply { writeText("android") }
        val profile = profile().copy(libraries = listOf("lwjgl", "lwjgl-glfw").map {
            MavenCoord.parse("org.lwjgl:$it:3.4.1") to RemoteFile("$it-3.4.1.jar", null, null, null)
        })
        assertTrue(profile.usesGlfw34)
        assertFalse(profile.usesSdl)
        val args = GameLaunch.arguments(profile, dirs.copy(lwjgl34 = runtime),
            LaunchSpec("1.20.1", 2048, "Steve", 2400, 1080), "test", 8, "14")
        val cp = args[args.indexOf("-cp") + 1]
        assertTrue(cp.startsWith(jar.path + ":"))
        assertFalse(cp.contains(dirs.lwjglJar.path) || cp.contains("3.4.1.jar"))
        assertTrue("-Dorg.lwjgl.librarypath=$runtime" in args)
        dirs.gameRoot.deleteRecursively()
    }

    @Test fun buildsPojavStyleArguments() {
        val dirs = dirs()
        val args = GameLaunch.arguments(profile(), dirs, LaunchSpec("1.20.1", 2048, "Steve", 2400, 1080), "0.14", 8, "14")
        val main = args.indexOf("net.minecraft.client.main.Main")
        assertTrue(main > 0)
        val jvm = args.subList(0, main)
        val game = args.subList(main + 1, args.size)
        assertTrue("-Xmx2048M" in jvm)
        assertTrue("-Djava.library.path=/apk/lib" in jvm.map { it.replace('\\', '/') })
        assertEquals(1, jvm.count { it.startsWith("-Djava.library.path=") })
        assertEquals(1, jvm.count { it.startsWith("-Djna.tmpdir=") })
        assertFalse(jvm.any { it.startsWith("-Djna.boot.library.path=") })
        assertFalse(jvm.any { it.startsWith("-Djna.nosys=") })
        assertFalse(jvm.any { it.startsWith("-javaagent:") })
        assertTrue(jvm.any { it.replace('\\', '/') == "-Dorg.lwjgl.opengl.libname=/apk/lib/libgl4es_114.so" })
        assertTrue("-Dminecraft.launcher.brand=${GameLaunch.LAUNCHER_NAME}" in jvm)
        assertTrue(jvm.any { it == "-Dminecraft.client.jar=${File(dirs.gameRoot, "versions/1.20.1/1.20.1.jar").path}" })
        assertTrue(jvm.any { it.startsWith("-DignoreList=") && "1.20.1.jar" in it })
        val profileValues = profile().let { p -> p.expand(listOf("-Dprimary=${'$'}{primary_jar}", "-Dname=${'$'}{primary_jar_name}"), mapOf(
            "primary_jar" to File(dirs.gameRoot, "versions/1.20.1/1.20.1.jar").path,
            "primary_jar_name" to "1.20.1.jar")) }
        assertTrue(profileValues.first().replace('\\', '/').endsWith("versions/1.20.1/1.20.1.jar"))
        assertEquals("-Dname=1.20.1.jar", profileValues.last())
        val cp = jvm[jvm.indexOf("-cp") + 1].replace('\\', '/')
        // Pojav LWJGL 最前，LWJGL3 与 LWJGL2 桌面 JAR 都被去掉，客户端 JAR 最后（Windows 盘符含冒号，按位置判断）。
        val order = listOf("/lwjgl.jar", "/asm-9.6.jar", "/1.20.1.jar").map(cp::indexOf)
        assertTrue(order.all { it >= 0 } && order == order.sorted() && cp.endsWith("/1.20.1.jar"))
        assertFalse("lwjgl-3.3.1" in cp || "lwjgl-2.9.4" in cp)
        val uuid = GameLaunch.offlineUuid("Steve").toString().replace("-", "")
        assertEquals(listOf("--username", "Steve", "--uuid", uuid, "--assetIndex", "5", "--accessToken", "0"), game)
    }

    @Test fun forgeClientIgnoreListIsAppendedAfterVersionJvmArgs() {
        val dirs = dirs()
        val base = profile()
        val forge = base.copy(id = "1.20.1-Forge-47.4.29", mainClass = "net.minecraftforge.bootstrap.ForgeBootstrap",
            jvmArgs = listOf("-DignoreList=bootstraplauncher,securejarhandler,1.20.1-Forge-47.4.29.jar"))
        val args = GameLaunch.arguments(forge, dirs, LaunchSpec(forge.id, 2048, "Steve", 1, 1), "0.19", 8, "14")
        val main = args.indexOf(forge.mainClass)
        val jvm = args.subList(0, main)
        val ignore = jvm.filter { it.startsWith("-DignoreList=") }.last()
        assertTrue("bootstraplauncher" in ignore)
        assertTrue("1.20.1-Forge-47.4.29.jar" in ignore)
        assertTrue("1.20.1.jar" in ignore)
        assertTrue(jvm.lastIndexOf(ignore) > jvm.indexOf("-DignoreList=bootstraplauncher,securejarhandler,1.20.1-Forge-47.4.29.jar"))
    }

    @Test fun resolvesMinecraft264JnaVersionFromLibraryCoordinate() {
        val json = JsonParser.parseString("""{"id":"26.4","type":"release","mainClass":"net.minecraft.client.main.Main","libraries":[{"name":"net.java.dev.jna:jna:5.19.1-mojang"}]}""").asJsonObject
        assertEquals("5.19.1-mojang", VersionProfile.parse(json).jnaVersion())
    }

    @Test fun usesVersionMatchedAndroidJnaNativeDirectory() {
        val base = dirs()
        val jna = File(base.cacheDir, "jna/5.19.1-mojang")
        val dirs = base.copy(jnaDir = jna)
        val args = GameLaunch.arguments(profile(), dirs, LaunchSpec("1.20.1", 1024, "Steve", 1, 1), "0.15", 8, "14")
        val main = args.indexOf("net.minecraft.client.main.Main")
        val jvm = args.subList(0, main)
        assertEquals(listOf("-Djna.boot.library.path=${jna.path}"), jvm.filter { it.startsWith("-Djna.boot.library.path=") })
        assertFalse(jvm.any { it.startsWith("-Djna.nosys=") })
    }

    @Test fun missingFilesAreReported() {
        val dirs = dirs()
        File(dirs.gameRoot, "versions/1.20.1/1.20.1.jar").delete()
        val e = assertThrows(IOException::class.java) {
            GameLaunch.arguments(profile(), dirs, LaunchSpec("1.20.1", 1024, "Steve", 1, 1), "0.14", 8, "14")
        }
        assertTrue(e.message!!.contains("1.20.1.jar"))
    }

    @Test fun thirdPartySessionOverridesOfflineIdentityInArguments() {
        val dirs = dirs()
        val account = ThirdPartyAccount(
            id = "id", server = "https://littleskin.cn/api/yggdrasil", serverName = "LittleSkin",
            email = "u@x.com", password = "pw",
            accessToken = "ygg-token", clientToken = "ct",
            name = "外置角色", uuid = "0123456789abcdef0123456789abcdef",
        )
        val args = GameLaunch.arguments(profile(), dirs, LaunchSpec("1.20.1", 1024, "Steve", 1, 1),
            "0.15", 8, "14", LaunchOptions(), emptyList(), null, account)
        // 角色名与 UUID 必须来自第三方账号，而不是离线 Steve。
        assertTrue(args.contains("外置角色"))
        assertTrue(args.contains("0123456789abcdef0123456789abcdef"))
        assertFalse(args.contains("Steve"))
        // 关键：真令牌要进 --accessToken，否则服务器会当成离线。
        val tokenIndex = args.indexOf("--accessToken")
        assertTrue(tokenIndex >= 0)
        assertEquals("ygg-token", args[tokenIndex + 1])
    }

    @Test fun withoutAccountOrThirdPartyItStaysOffline() {
        val args = GameLaunch.arguments(profile(), dirs(), LaunchSpec("1.20.1", 1024, "Steve", 1, 1), "0.15", 8, "14")
        assertEquals("0", args[args.indexOf("--accessToken") + 1])
    }

    @Test fun bundledArm64JvmAvoidsBlockZeroing() {
        for (java in BundledJava.entries) {
            assertEquals(listOf("-XX:-UseBlockZeroing"), EmbeddedJvm.runtimeFlags(File("runtime", java.generation)))
        }
        assertTrue(EmbeddedJvm.runtimeFlags(File("imported/jdk")).isEmpty())
    }

    @Test fun arm64AssemblerFailurePrecedesSecondaryAbort() {
        val result = describeGameError("游戏异常退出", "SIGABRT",
            "Internal Error (assembler_aarch64.hpp:237)\nField too big for insn\n/versions/1.13.2/hs_err_pid32117.log\nfdsan: attempted to close")
        assertTrue("ARM64" in result && "hs_err_pid32117.log" in result)
    }

    @Test fun offlineUuidMatchesVanillaConvention() {
        // 与 Java 版离线模式一致：UUID v3 of "OfflinePlayer:<name>"。
        assertEquals(3, GameLaunch.offlineUuid("Steve").version())
        assertEquals("Player", GameActivity.playerName("   "))
        assertEquals("本地_玩家", GameActivity.playerName(" 本地 玩家 "))
    }

    @Test fun launchOptionsShapeArguments() {
        val dirs = dirs()
        val o = LaunchOptions(renderer = Renderer.MOBILEGLUES, customInfo = "Lab", jvmArgs = "-Xmx9G -XX:+UseG1GC \"-Dx=a b\"",
            gameArgs = "--demo")
        val args = GameLaunch.arguments(profile(), dirs, LaunchSpec("1.20.1", 2048, "Steve", 1, 1), "0.15", 8, "14", o)
        val main = args.indexOf("net.minecraft.client.main.Main")
        val jvm = args.subList(0, main)
        assertTrue(jvm.any { it.replace('\\', '/') == "-Dorg.lwjgl.opengl.libname=/apk/lib/libmobileglues.so" })
        assertTrue("-XX:+UseG1GC" in jvm && "-Dx=a b" in jvm)
        assertEquals(listOf("-Xmx2048M"), jvm.filter { it.startsWith("-Xmx") })
        assertEquals("--demo", args.last())
        File(dirs.gameRoot, "versions/1.20.1/1.20.1.jar").delete()
        GameLaunch.arguments(profile(), dirs, LaunchSpec("1.20.1", 1, "S", 1, 1), "0.15", 8, "14", o.copy(skipCheck = true))
    }

    @Test fun launchSettingsHelpers() {
        assertEquals(listOf("a", "b c", ""), LaunchSettings.splitArgs("  a \"b c\" \"\" "))
        val ram = LaunchSettings.Ram(totalMiB = 8192, usedMiB = 4096)
        assertEquals(7168, LaunchSettings.maxMemory(ram))
        assertEquals(2432, LaunchSettings.autoMemory(ram))
        assertEquals(1024, LaunchSettings.autoMemory(LaunchSettings.Ram(2048, 2000)))
        assertEquals(0.5f, LaunchOptions(resolutionPercent = 50).scale)
        assertEquals(1f, LaunchOptions(resolutionPercent = 50, resolutionRule = ResolutionRule.NATIVE).scale)
        assertEquals(Renderer.GL4ES, Renderer.byName("nope"))
        assertEquals(8, Renderer.entries.size)
        val root = File("r")
        assertEquals(File(root, "versions/x"), GameLaunch.gameDirectory(root, "x", LaunchOptions()))
        assertEquals(root, GameLaunch.gameDirectory(root, "x", LaunchOptions(isolation = false)))
    }

    @Test fun unbundledRendererIsUnavailable() {
        val dir = Files.createTempDirectory("lib").toFile()
        File(dir, "libmobileglues.so").writeText("x")
        assertEquals(null, Renderer.MOBILEGLUES.unavailableReason(dir))
        assertTrue(Renderer.KRYPTON.unavailableReason(dir)!!.contains("没有随包"))
        for (renderer in listOf(Renderer.KOPPER_ZINK, Renderer.VIRGL, Renderer.FREEDRENO, Renderer.PANFROST)) {
            for (name in renderer.libraries) {
                assertTrue(renderer.unavailableReason(dir)!!.contains(name))
                File(dir, name).writeText("test")
            }
            assertTrue(renderer.bundled(dir))
        }
        val kopper = Renderer.KOPPER_ZINK.mesaEnvironment(dir, dir)
        assertEquals("zink", kopper["GALLIUM_DRIVER"])
        assertEquals(File(dir, "libEGL_mesa.so").path, kopper["POJAVEXEC_EGL"])
        assertFalse(kopper.containsKey("ZPCL_OSMESA"))
        assertEquals("virpipe", Renderer.VIRGL.mesaEnvironment(dir, dir)["ZPCL_OSMESA"])
        assertEquals("kgsl", Renderer.FREEDRENO.mesaEnvironment(dir, dir)["MESA_LOADER_DRIVER_OVERRIDE"])
        assertEquals("panfrost", Renderer.PANFROST.mesaEnvironment(dir, dir)["ZPCL_OSMESA"])
        assertTrue(Renderer.GL4ES.mesaEnvironment(dir, dir).isEmpty())
    }
}
