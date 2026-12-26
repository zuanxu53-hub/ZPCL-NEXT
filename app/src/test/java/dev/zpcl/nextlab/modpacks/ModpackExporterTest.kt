package dev.zpcl.nextlab

import com.google.gson.JsonParser
import java.io.File
import kotlin.io.path.createTempDirectory
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModpackExporterTest {
    @Test fun exportsModrinthManifestAndSelectedOverridesAcceptedByImporter() {
        val root = createTempDirectory("pack-export").toFile()
        try {
            File(root, "mods/jei.jar").apply { parentFile.mkdirs(); writeBytes(byteArrayOf(1, 2, 3)) }
            File(root, "config/jei.toml").apply { parentFile.mkdirs(); writeText("test") }
            val output = File(root.parentFile, "${root.name}.mrpack")
            ModpackExporter.export(root, "1.20.1", "Fabric", "0.15.11",
                ModpackExportOptions(ModpackExportFormat.MODRINTH, "Example Pack", "1.0.0", includeMods = true, includeConfig = false),
                output.outputStream())
            ZipFile(output).use { zip ->
                val manifest = JsonParser.parseReader(zip.getInputStream(zip.getEntry("modrinth.index.json")).reader()).asJsonObject
                assertEquals("minecraft", manifest.get("game").asString)
                assertEquals("0.15.11", manifest.getAsJsonObject("dependencies").get("fabric-loader").asString)
                assertEquals("mods/jei.jar", zip.getEntry("overrides/mods/jei.jar").name.removePrefix("overrides/"))
                assertTrue(zip.getEntry("overrides/config/jei.toml") == null)
            }
            assertEquals(ParsedModpack.Format.MODRINTH, ModpackArchive.parse(output).format)
            output.delete()
        } finally { root.deleteRecursively() }
    }

    @Test fun exportsCurseForgeManifestAndOverridePrefix() {
        val root = createTempDirectory("pack-export-cf").toFile()
        try {
            File(root, "mods/example.jar").apply { parentFile.mkdirs(); writeText("mod") }
            val output = File(root.parentFile, "${root.name}.zip")
            ModpackExporter.export(root, "1.20.1", "Forge", "47.2.0",
                ModpackExportOptions(ModpackExportFormat.CURSEFORGE, "CF Pack", "2.0.0"), output.outputStream())
            ZipFile(output).use { zip ->
                val manifest = JsonParser.parseReader(zip.getInputStream(zip.getEntry("manifest.json")).reader()).asJsonObject
                assertEquals("minecraftModpack", manifest.get("manifestType").asString)
                assertEquals("overrides", manifest.get("overrides").asString)
                assertEquals("forge-47.2.0", manifest.getAsJsonObject("minecraft").getAsJsonArray("modLoaders")[0].asJsonObject.get("id").asString)
                assertTrue(zip.getEntry("overrides/mods/example.jar") != null)
            }
            assertEquals(ParsedModpack.Format.CURSEFORGE, ModpackArchive.parse(output).format)
            output.delete()
        } finally { root.deleteRecursively() }
    }
}
