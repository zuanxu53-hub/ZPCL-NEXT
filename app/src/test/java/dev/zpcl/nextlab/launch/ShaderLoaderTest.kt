package dev.zpcl.nextlab

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class ShaderLoaderTest {
    private val root = createTempDirectory("shader-check").toFile()
    private val mods = File(root, "mods").apply { mkdir() }
    @After fun cleanup() { root.deleteRecursively() }

    private fun has(loader: String?) =
        ShaderLoader.installed(root, InstalledInfo("game", true, "1.20.1", loader, null), mods)

    private fun jar(entry: String, data: String, name: String = "renamed.jar") {
        ZipOutputStream(File(mods, name).outputStream()).use {
            it.putNextEntry(ZipEntry(entry))
            it.write(data.toByteArray())
        }
    }

    @Test fun vanillaAndStandalone() {
        assertFalse(has(null))
        assertTrue(has("OptiFine"))
        assertFalse(has("Forge"))
    }

    @Test fun checkMetadataAndIgnoreDisabledOrBrokenFiles() {
        jar("fabric.mod.json", """{"id":"iris"}""", "iris.jar.disabled")
        jar("fabric.mod.json", """{"id":"iris_addon","depends":{"iris":"*"}}""", "iris-addon.jar")
        File(mods, "iris.jar").writeText("broken")
        assertFalse(has("Fabric"))
        jar("fabric.mod.json", """{"id":"iris"}""")
        assertTrue(has("Fabric"))
        assertTrue(has("Quilt"))
        assertFalse(has(null))
        assertFalse(has("Forge"))
    }

    @Test fun forgeModsAndDependencies() {
        jar("META-INF/mods.toml", "[[mods]]\nmodId='other'\n[[dependencies.other]]\nmodId='oculus'")
        assertFalse(has("Forge"))
        jar("META-INF/mods.toml", "[[mods]]\nmodId = \"oculus\"")
        assertTrue(has("Forge"))
        jar("META-INF/neoforge.mods.toml", "[[mods]]\nmodId=\"iris\"")
        assertTrue(has("NeoForge"))
        jar("optifine/OptiFineTransformationService.class", "")
        assertTrue(has("Forge"))
    }
}
