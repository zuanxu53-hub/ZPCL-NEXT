package dev.zpcl.nextlab

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RuntimeProvisionTest {
    @get:Rule val temp = TemporaryFolder()
    private val normal = mapOf("release" to "JAVA_VERSION=17", "legal/COPYING" to "license text")
    private fun members(files: Map<String, String>) = files.mapValues { (_, value) ->
        val bytes = value.toByteArray(); RuntimeArchive.Member(bytes.size.toLong(), RuntimeArchive.sha(bytes))
    }
    private fun bundle(files: Map<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((path, data) in files) {
                zip.putNextEntry(ZipEntry(path)); zip.write(data.toByteArray()); zip.closeEntry()
            }
        }
        return out.toByteArray()
    }
    private fun dir(): Path = temp.newFolder().toPath()
    private fun denied(action: () -> Unit) { assertThrows(IOException::class.java, action) }

    @Test fun canInstallAndRequiresCommitMarkerAndCoreFiles() {
        val root = dir(); val index = members(normal)
        RuntimeArchive.extract(root, bundle(normal).inputStream(), index)
        assertEquals(normal.getValue("release"), String(Files.readAllBytes(root.resolve("release"))))
        assertFalse(RuntimeArchive.ready(root, "pinned", index, normal.keys.toList()))
        RuntimeArchive.mark(root, "pinned")
        assertTrue(RuntimeArchive.ready(root, "pinned", index, normal.keys.toList()))
        assertFalse(RuntimeArchive.ready(root, "other!", index, normal.keys.toList()))
        Files.delete(root.resolve("legal/COPYING"))
        assertFalse(RuntimeArchive.ready(root, "pinned", index, normal.keys.toList()))
    }

    @Test fun rejectsUnknownTraversalAbsoluteBackslashAndDuplicatesInIndex() {
        for (path in listOf("../escape", "a/../../escape", "/root", "C:/root", "a\\b", "a//b", "./a", ".input.zip")) {
            val data = "${"0".repeat(64)}\t1\t$path\n".toByteArray()
            denied { RuntimeArchive.index(data.inputStream(), RuntimeArchive.sha(data)) }
        }
        val line = "${"1".repeat(64)}\t0\ta\n"
        val repeated = (line + line).toByteArray()
        denied { RuntimeArchive.index(repeated.inputStream(), RuntimeArchive.sha(repeated)) }
        val root = dir()
        denied { RuntimeArchive.extract(root, bundle(mapOf("../escape" to "x")).inputStream(), members(mapOf("release" to "x"))) }
        assertFalse(Files.exists(root.parent.resolve("escape")))
    }

    @Test fun rejectsIndexTamperingAndImpossibleSizes() {
        val bytes = "${"0".repeat(64)}\t2\ta\n".toByteArray()
        denied { RuntimeArchive.index(bytes.inputStream(), "0".repeat(64)) }
        for (size in listOf("-1", "9223372036854775808", "160000000")) {
            val data = "${"0".repeat(64)}\t$size\ta\n".toByteArray()
            denied { RuntimeArchive.index(data.inputStream(), RuntimeArchive.sha(data)) }
        }
        val data = ("${"0".repeat(64)}\t123000000\ta\n${"0".repeat(64)}\t123000000\tb\n").toByteArray()
        denied { RuntimeArchive.index(data.inputStream(), RuntimeArchive.sha(data)) }
    }

    @Test fun rejectsExtraAbsentCorruptAndTruncatedFiles() {
        val locked = members(normal)
        val good = bundle(normal)
        val bad = listOf(bundle(normal + ("lib/unknown.so" to "x")), bundle(mapOf("release" to normal.getValue("release"))),
            bundle(normal + ("legal/COPYING" to "LICENSE TEXT")), bundle(normal + ("legal/COPYING" to "too big by several bytes")),
            good.copyOf(good.size - 9), good + byteArrayOf(0))
        for (bytes in bad) {
            val root = dir()
            denied { RuntimeArchive.extract(root, bytes.inputStream(), locked) }
            assertFalse(Files.exists(root.resolve(".runtime-installed")))
            assertFalse(Files.exists(root.resolve(".input.zip")))
        }
    }

    @Test fun rejectsRepeatedLocalEntryNamesAndUnsafeExistingDestination() {
        val data = bundle(mapOf("fileA" to "A", "fileB" to "B"))
        val from = "fileB".toByteArray()
        for (offset in 0..data.size - from.size) if (from.indices.all { data[offset + it] == from[it] }) data[offset + 4] = 'A'.code.toByte()
        denied { RuntimeArchive.extract(dir(), data.inputStream(), members(mapOf("fileA" to "A", "fileB" to "B"))) }
        val root = dir()
        Files.write(root.resolve("user-file"), byteArrayOf(7))
        denied { RuntimeArchive.extract(root, bundle(normal).inputStream(), members(normal)) }
        assertArrayEquals(byteArrayOf(7), Files.readAllBytes(root.resolve("user-file")))
    }

    @Test fun rejectsWrongCompressionFramingAndStalledOrOversizedStreams() {
        denied { RuntimeArchive.extract(dir(), byteArrayOf(0xfd.toByte(), 55, 122, 88, 90, 0).inputStream(), members(normal)) }
        val stalled = object : InputStream() {
            override fun read() = 0
            override fun read(b: ByteArray, off: Int, len: Int) = 0
        }
        denied { RuntimeArchive.boundedCopy(stalled, ByteArrayOutputStream(), 8) }
        denied { RuntimeArchive.boundedCopy(ByteArrayInputStream(ByteArray(9)), ByteArrayOutputStream(), 8) }
        assertEquals(8L, RuntimeArchive.boundedCopy(ByteArrayInputStream(ByteArray(8)), ByteArrayOutputStream(), 8))
    }

    // 资产由 native/runtime/prepare_bundled.py 从锁定的 tar.xz 生成；这里解出全部四套并核对 ELF 与布局，但不执行。
    @Test fun installsAllBundledJavaWithoutExecutingThem() {
        val override = System.getProperty("nextlab.runtime.assets")?.let { java.io.File(it) }
        val assetDir = listOfNotNull(override, java.io.File("src/main/assets/runtime"), java.io.File("app/src/main/assets/runtime"))
            .firstOrNull { java.io.File(it, BundledJava.JAVA_17.indexName).isFile }
        assertNotNull("找不到随源码的固定运行时清单", assetDir)
        val dir = assetDir!!
        for (jre in BundledJava.entries) {
            val index = java.io.File(dir, jre.indexName).inputStream().use { RuntimeArchive.index(it, jre.indexSha) }
            assertFalse(index.keys.any { it.startsWith("man/") || ' ' in it })
            val archive = java.io.File(dir, jre.packageName)
            assumeTrue("当前检出未 vendor JRE；逐文件索引仍已核验", archive.isFile)
            val root = dir()
            archive.inputStream().use { RuntimeArchive.extract(root, it, index) }
            RuntimeArchive.mark(root, jre.indexSha)
            assertTrue("Java ${jre.major} 关键文件", RuntimeArchive.ready(root, jre.indexSha, index, jre.critical))
            for (name in jre.critical.filter { it.endsWith(".so") }) {
                val h = ByteArray(20); java.io.DataInputStream(Files.newInputStream(root.resolve(name))).use { it.readFully(h) }
                assertArrayEquals(byteArrayOf(0x7f, 0x45, 0x4c, 0x46, 2, 1), h.copyOfRange(0, 6))
                assertEquals("$name 必须是 AArch64", 183, h[18].toInt() and 255)
            }
            assertTrue(String(Files.readAllBytes(root.resolve("release"))).contains("OS_ARCH=\"aarch64\""))
            if (jre.major > 8) {
                assertArrayEquals(Files.readAllBytes(root.resolve("legal/java.base/LICENSE")), Files.readAllBytes(root.resolve("legal/java.xml/LICENSE")))
                assertFalse(Files.isSymbolicLink(root.resolve("legal/java.xml/LICENSE")))
            } else assertTrue(Files.isRegularFile(root.resolve("ASSEMBLY_EXCEPTION")))
        }
    }

    @Test fun picksSmallestBundledJavaThatSatisfiesVersionJson() {
        fun need(major: Int?) = com.google.gson.JsonObject().apply {
            if (major != null) add("javaVersion", com.google.gson.JsonObject().apply { addProperty("majorVersion", major) })
        }
        assertEquals(8, BundledJava.requiredMajor(need(null)))
        assertEquals(BundledJava.JAVA_8, BundledJava.forMajor(8))
        assertEquals(BundledJava.JAVA_17, BundledJava.forMajor(16))
        assertEquals(BundledJava.JAVA_17, BundledJava.forMajor(BundledJava.requiredMajor(need(17))))
        assertEquals(BundledJava.JAVA_21, BundledJava.forMajor(21))
        assertEquals(BundledJava.JAVA_25, BundledJava.forMajor(25))
        try { BundledJava.forMajor(26); org.junit.Assert.fail() } catch (_: java.io.IOException) {}
    }
}
