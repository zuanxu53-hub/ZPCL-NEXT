package dev.zpcl.nextlab

import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BundledComponentsTest {
    private fun sha(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }

    @Test fun jnaNativeManifestMatchesMinecraftVersionAndAndroidShaPin() {
        val lock = requireNotNull(javaClass.getResourceAsStream("/jna-5.19.1.lock.json"))
            .bufferedReader().use { it.readText() }
        val component = BundledComponents.jnaAssetForTest()
        assertTrue(lock.contains(JnaRuntime.revision))
        assertTrue(lock.contains(JnaRuntime.SHA256))
        assertEquals("jna/5.19.1-mojang/arm64-v8a/libjnidispatch.so", component.assetPath)
        assertEquals(JnaRuntime.SHA256, component.sha256)
    }

    @Test fun lwjglSpvManifestContainsExactlyFiftyFiveRequiredExports() {
        val symbols = requireNotNull(javaClass.getResourceAsStream("/lwjgl341-spv-symbols.txt"))
            .bufferedReader().useLines { it.filter(String::isNotBlank).toList() }
        assertEquals(55, symbols.size)
        assertEquals(55, symbols.toSet().size)
        assertTrue("spvTargetEnvDescription" in symbols)
        assertTrue("spvFuzzerOptionsCreate" in symbols)
        assertTrue("spvReducerOptionsCreate" in symbols)
    }

    @Test fun installOneWritesVerifiedAssetAtomically() = withTempDir { dir ->
        val data = "bundled test component".toByteArray()
        val target = File(dir, "nested/component.jar")
        BundledComponents.installOne(target, sha(data), "component.jar") { ByteArrayInputStream(data) }
        assertTrue(target.isFile)
        assertEquals(sha(data), BundledComponents.sha256(target))
        assertFalse(File(target.parentFile, target.name + ".part").exists())
    }

    @Test fun installOneRejectsBadHashAndPreservesPreviousFile() = withTempDir { dir ->
        val target = File(dir, "component.jar")
        target.writeText("previous valid version")
        val previousHash = BundledComponents.sha256(target)
        val bad = "tampered asset".toByteArray()
        val failure = runCatching {
            BundledComponents.installOne(target, "0".repeat(64), "component.jar") { ByteArrayInputStream(bad) }
        }.exceptionOrNull()
        assertTrue(failure is java.io.IOException)
        assertEquals(previousHash, BundledComponents.sha256(target))
        assertFalse(File(dir, "component.jar.part").exists())
    }

    @Test fun firstRunExtractsEveryJavaVersionCompatibleWithTheDevice() {
        assertEquals(BundledJava.entries, JavaRuntimes.selectFirstRunJava(BundledJava.entries))
        assertEquals(listOf(BundledJava.JAVA_8), JavaRuntimes.selectFirstRunJava(listOf(BundledJava.JAVA_8)))
    }

    @Test fun bundledCoreManifestPointsAtRuntimePathsAndHasSha256Pins() {
        val assets = BundledComponents.coreAssetsForTest()
        assertEquals(setOf("lwjgl3/lwjgl-glfw-classes.jar", "authlib/authlib-injector.jar"),
            assets.map { it.assetPath }.toSet())
        assertTrue(assets.all { it.sha256.matches(Regex("[0-9a-f]{64}")) })
        assertTrue(BundledComponents.LWJGL34_REVISION.contains("lwjgl-3.4.3/sdl-3.4.14"))
        assertTrue(Lwjgl34.revision.contains("shaderc-spirv-55api-2"))
    }

    private inline fun <T> withTempDir(block: (File) -> T): T {
        val dir = Files.createTempDirectory("bundled-component-test").toFile()
        try { return block(dir) } finally { dir.deleteRecursively() }
    }
}
