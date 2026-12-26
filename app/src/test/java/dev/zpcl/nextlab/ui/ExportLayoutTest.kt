package dev.zpcl.nextlab

import com.google.gson.JsonParser
import java.io.File
import java.util.zip.ZipFile
import kotlin.io.path.createTempDirectory
import org.junit.Assert.*
import org.junit.Test

class ExportLayoutTest {
    @Test fun onlyLoadersUnlockModManagement() {
        fun detect(vararg names: String): InstalledInfo {
            val libs = names.joinToString(",") { """{"name":"$it"}""" }
            val (label, version) = InstalledInfo.detect(JsonParser.parseString("""{"libraries":[$libs]}""").asJsonObject)
            return InstalledInfo("test", true, "1.20.1", label, version)
        }
        assertFalse(detect().moddable)
        assertFalse(detect("optifine:OptiFine:HD_U_I6").moddable)
        assertFalse(detect("net.fabricmc.fabric-api:fabric-api:0.92").moddable)
        assertEquals("Forge", detect("optifine:OptiFine:HD_U_I6", "net.minecraftforge:forge:1.20.1-47.2.0").loader)
        for (lib in listOf("net.fabricmc:fabric-loader:0.15", "net.neoforged:neoforge:21.0",
            "org.quiltmc:quilt-loader:0.22", "com.cleanroommc:cleanroom:0.3", "com.mumfrey:liteloader:1.12"))
            assertTrue(lib, detect(lib).moddable)
    }

    private val form = ModpackExportOptions(ModpackExportFormat.MODRINTH, "测试整合包", "2.0",
        includeMods = false, includeSettings = true, includeShaders = true, includeHotbar = true, includeSaves = true)

    @Test fun configurationNeverOptsIntoWorldsOrHotbar() {
        val json = ModpackExporter.encodeConfig(form)
        val restored = ModpackExporter.decodeConfig(json.replace("false", "true"))
        assertFalse(restored.includeSaves)
        assertFalse(restored.includeHotbar)
        assertEquals(form.copy(includeHotbar = false, includeSaves = false), ModpackExporter.decodeConfig(json))
        assertThrows(IllegalArgumentException::class.java) { ModpackExporter.decodeConfig("{}") }
    }

    @Test fun selectedGameFilesOnlyAndBothFormatsImport() {
        val dir = createTempDirectory("next-export").toFile()
        try {
            for (path in listOf("saves/我的世界/level.dat","options.txt","hotbar.nbt","command_history.txt","accounts.json","mods/test.jar")) {
                File(dir, path).apply { parentFile.mkdirs(); writeText("test") }
            }
            val out = File(dir,"test.zip")
            for (format in ModpackExportFormat.entries) for (selected in listOf(true, false)) {
                ModpackExporter.export(dir, "1.20.1", null, null, form.copy(format = format, includeSettings = selected,
                    includeHotbar = selected, includeSaves = selected), out.outputStream())
                assertEquals("1.20.1", ModpackArchive.parse(out).gameVersion)
                ZipFile(out).use { zip ->
                    for (path in listOf("saves/我的世界/level.dat","options.txt","hotbar.nbt"))
                        assertEquals(selected, zip.getEntry("overrides/$path") != null)
                    for (path in listOf("command_history.txt","accounts.json","mods/test.jar"))
                        assertNull(zip.getEntry("overrides/$path"))
                }
            }
        } finally { dir.deleteRecursively() }
    }
}
