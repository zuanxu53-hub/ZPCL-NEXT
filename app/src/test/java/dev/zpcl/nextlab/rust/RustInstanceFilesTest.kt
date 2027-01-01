package dev.zpcl.nextlab

import java.io.*
import java.util.zip.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RustInstanceFilesTest {
    @get:Rule val temp = TemporaryFolder()

    private fun archive(vararg entries: String): InputStream {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for (file in entries) {
                zip.putNextEntry(ZipEntry(file))
                zip.write("id = \"demo\"\n".toByteArray())
                zip.closeEntry()
            }
        }
        return bytes.toByteArray().inputStream()
    }

    @Test fun importUsesManifestAndSeparatesNativeSources() {
        val dir = temp.newFolder()
        val list = File(dir,"sunrise-mods.txt")
        list.writeText("mod.other:true\n")
        RustInstanceFiles.importMod(dir,archive("sunrise-mod.toml"))
        assertTrue(RustInstanceFiles.mods(dir).single().enabled)
        RustInstanceFiles.enable(dir,"demo",false)
        assertFalse(RustInstanceFiles.mods(dir).single().enabled)
        assertEquals("mod.other:true",list.readText().trim())
        RustInstanceFiles.importMod(dir,archive("sunrise-mod.toml","Cargo.toml"))
        assertTrue(RustInstanceFiles.mods(dir).single { it.native }.file.name=="demo.hnmod")
        assertThrows(IllegalStateException::class.java) { RustInstanceFiles.importMod(dir,archive("fabric.mod.json")) }
    }

    @Test fun toggleNativeAndJavaWithoutOverwritingFiles() {
        val dir = temp.newFolder()
        RustInstanceFiles.importMod(dir,archive("sunrise-mod.toml","Cargo.toml"))
        val source = RustInstanceFiles.mods(dir).single()
        assertTrue(source.enabled)
        RustInstanceFiles.setActive(dir,source.file,source,false)
        val off = RustInstanceFiles.mods(dir).single()
        assertFalse(off.enabled)
        assertEquals("demo",off.id)
        assertThrows(IllegalStateException::class.java) {
            RustInstanceFiles.importMod(dir,archive("sunrise-mod.toml","Cargo.toml"))
        }
        RustInstanceFiles.setActive(dir,off.file,off,true)
        assertTrue(source.file.exists())
        val jar = File(dir,"sample.jar").apply { writeText("test") }
        RustInstanceFiles.setActive(dir,jar,null,false)
        val disabled = File(dir,"sample.jar.disabled")
        jar.writeText("other")
        assertThrows(IllegalStateException::class.java) { RustInstanceFiles.setActive(dir,disabled,null,true) }
        assertEquals("other",jar.readText())
        jar.delete()
        RustInstanceFiles.setActive(dir,disabled,null,true)
        assertEquals("test",jar.readText())
    }

    @Test fun exportRespectsSelectionAndSkipsPrivateData() {
        val dir = temp.newFolder()
        for (name in listOf("session.json","logs/latest.log","saves/demo/level.dat","shaderpacks/a.zip","shaderpacks/tmp.part"))
            File(dir,name).apply { parentFile!!.mkdirs(); writeText("test") }
        val bytes = ByteArrayOutputStream()
        assertEquals(1,RustInstanceFiles.export(dir,setOf("shaderpacks"),bytes))
        ZipInputStream(bytes.toByteArray().inputStream()).use {
            assertEquals("shaderpacks/a.zip",it.nextEntry.name)
            assertNull(it.nextEntry)
        }
        assertThrows(IllegalArgumentException::class.java) { RustInstanceFiles.export(dir,setOf(".."),bytes) }
    }

    @Test fun quickPlayOverridesServerAndIsClearedOnTheNextLaunch() {
        val home = temp.newFolder()
        val args = File(home, "sunrise-args.txt")
        args.writeText("# keep\n")
        RustGameInput.configure(home, true, "example.org")
        repeat(2) { RustGameInput.configure(home, true, "example.org", "Doğa evi") }
        val lines = args.readLines()
        assertFalse("--server" in lines)
        assertEquals(1, lines.count { it == "--quickPlaySingleplayer" })
        assertEquals("Doğa evi", lines[lines.indexOf("--quickPlaySingleplayer") + 1])
        assertTrue("--control-socket" in lines)
        RustGameInput.configure(home, true)
        assertFalse(args.readText().contains("--quickPlaySingleplayer"))
        assertTrue("# keep" in args.readLines())
        for (invalid in listOf("# skip", "NAME=bad", "bad\n--extra")) {
            assertThrows(IllegalArgumentException::class.java) { RustGameInput.configure(home, true, world = invalid) }
        }
    }

    @Test fun directJoinOnlyAffectsRequestedLaunch() {
        val dir = temp.newFolder()
        val args = File(dir,"sunrise-args.txt")
        args.writeText("# keep\n")
        RustGameInput.configure(dir,true,"example.org:25565")
        assertTrue(args.readText().contains("--server\nexample.org:25565"))
        RustGameInput.configure(dir,true)
        assertFalse(args.readText().contains("--server"))
        assertTrue(args.readText().contains("# keep"))
        assertThrows(IllegalArgumentException::class.java) { RustGameInput.configure(dir,true,"example.org\n--extra") }
    }
}
