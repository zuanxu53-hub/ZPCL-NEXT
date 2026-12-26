package dev.zpcl.nextlab

import com.google.gson.JsonParser
import java.io.File
import java.nio.file.Files
import java.util.jar.Attributes
import java.util.jar.JarFile
import java.util.jar.JarOutputStream
import java.util.jar.Manifest
import java.lang.module.ModuleFinder
import java.util.zip.ZipEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LwjglModulePatchTest {
    @Test fun forgeSdlClasspathUsesOneOrgLwjglModuleAndPreservesOriginalJarHash() {
        val root = Files.createTempDirectory("forge-lwjgl-module").toFile()!!
        try {
            val original = File(root, "libraries/org/lwjgl/lwjgl/3.4.3/lwjgl-3.4.3.jar")
            original.parentFile.mkdirs()
            JarOutputStream(original.outputStream(), Manifest().apply {
                mainAttributes[Attributes.Name.MANIFEST_VERSION] = "1.0"
                mainAttributes.putValue("Multi-Release", "true")
                // Match the actual LWJGL 3.4.3 artifact: its automatic module name is derived from the filename.
            }).use { jar ->
                put(jar, "org/lwjgl/system/Library.class", "original-library")
                put(jar, "META-INF/versions/25/org/lwjgl/system/Library.class", "versioned-old-library")
                put(jar, "org/lwjgl/system/Other.class", "other-class")
            }
            val originalSha = GameDownloader.sha1(original)
            val overlay = File(root, "overlay.jar")
            JarOutputStream(overlay.outputStream()).use { jar -> put(jar, "org/lwjgl/system/Library.class", "patched-library") }
            val patched = File(root, "private/lwjgl-3.4.3.jar").apply { parentFile.mkdirs() }
            LwjglModulePatch.mergeOverlayForTest(original, overlay, patched)
            LwjglModulePatch.validateModuleForTest(patched)
            assertEquals("org.lwjgl", ModuleFinder.of(patched.toPath()).findAll().single().descriptor().name())
            JarFile(patched).use { jar ->
                assertEquals("patched-library", jar.getInputStream(jar.getJarEntry("org/lwjgl/system/Library.class")).bufferedReader().readText())
                assertNull(jar.getEntry("META-INF/versions/25/org/lwjgl/system/Library.class"))
                assertEquals("true", jar.manifest.mainAttributes.getValue("Multi-Release"))
                assertEquals("org.lwjgl", jar.manifest.mainAttributes.getValue("Automatic-Module-Name"))
                assertNull(jar.manifest.entries["org/lwjgl/system/Library.class"])
            }
            assertEquals("original-library", JarFile(original).use { jar ->
                jar.getInputStream(jar.getJarEntry("org/lwjgl/system/Library.class")).bufferedReader().readText()
            })
            assertEquals(originalSha, GameDownloader.sha1(original))

            val other = File(root, "libraries/org/lwjgl/lwjgl-sdl/3.4.3/lwjgl-sdl-3.4.3.jar").apply {
                parentFile.mkdirs(); writeText("sdl")
            }
            val client = File(root, "versions/26.3-Forge-test/26.3-Forge-test.jar").apply { parentFile.mkdirs(); writeText("client") }
            val profileJson = JsonParser.parseString("""{"id":"26.3-Forge-test","type":"release","mainClass":"net.minecraftforge.bootstrap.ForgeBootstrap","javaVersion":{"majorVersion":25},"libraries":[{"name":"org.lwjgl:lwjgl:3.4.3","downloads":{"artifact":{"path":"org/lwjgl/lwjgl/3.4.3/lwjgl-3.4.3.jar"}}},{"name":"org.lwjgl:lwjgl-sdl:3.4.3","downloads":{"artifact":{"path":"org/lwjgl/lwjgl-sdl/3.4.3/lwjgl-sdl-3.4.3.jar"}}}],"downloads":{"client":{"url":"https://example.invalid/client.jar"}}}""").asJsonObject
            val profile = VersionProfile.parse(profileJson)
            val cp = profile.classpath(root, File(root, "pojav.jar"), patched)
            assertEquals(1, cp.count { it == patched })
            assertFalse(original in cp)
            assertTrue("profile libs=${profile.libraries.map { it.first.path }} cp=${cp.map { it.path }}", other in cp)
            assertEquals(client, cp.last())
        } finally { root.deleteRecursively() }
    }

    private fun put(jar: JarOutputStream, name: String, value: String) {
        jar.putNextEntry(ZipEntry(name)); jar.write(value.toByteArray()); jar.closeEntry()
    }
}
