package dev.zpcl.nextlab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ModpackArchiveTest {
    @Test fun acceptsModrinthManifestAndLoader() {
        val zip = tempZip(mapOf("modrinth.index.json" to """{"game":"minecraft","dependencies":{"minecraft":"1.20.1","fabric-loader":"0.15.11"},"files":[{"path":"mods/example.jar","downloads":["https://cdn.modrinth.com/data/a.jar"],"fileSize":12,"hashes":{"sha1":"0123456789012345678901234567890123456789"}}]}"""))
        try {
            val pack = ModpackArchive.parse(zip)
            assertEquals("1.20.1", pack.gameVersion)
            assertEquals(VanillaLoader.Fabric, pack.loader)
            assertEquals("mods/example.jar", pack.files.single().path)
        } finally { zip.delete() }
    }

    @Test fun rejectsTraversalAndAbsolutePaths() {
        assertThrows(IllegalArgumentException::class.java) { ModpackArchive.safeRelative("../../outside") }
        assertThrows(IllegalArgumentException::class.java) { ModpackArchive.safeRelative("C:/outside") }
        assertThrows(IllegalArgumentException::class.java) { ModpackArchive.safeRelative("mods\\..\\outside.jar") }
    }

    @Test fun rejectsUnsupportedModrinthFileLocations() {
        val zip = tempZip(mapOf("modrinth.index.json" to """{"game":"minecraft","dependencies":{"minecraft":"1.20.1"},"files":[{"path":"saves/world/level.dat","downloads":["https://cdn.modrinth.com/a"]}]}"""))
        try { assertThrows(IllegalArgumentException::class.java) { ModpackArchive.parse(zip) } }
        finally { zip.delete() }
    }

    private fun tempZip(entries: Map<String, String>): File {
        val file = File.createTempFile("pack-test", ".zip")
        ZipOutputStream(file.outputStream()).use { out -> entries.forEach { (name, value) -> out.putNextEntry(ZipEntry(name)); out.write(value.toByteArray()); out.closeEntry() } }
        return file
    }
}
