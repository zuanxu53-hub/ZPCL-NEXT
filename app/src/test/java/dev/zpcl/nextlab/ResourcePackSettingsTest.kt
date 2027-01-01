// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.graphics.Bitmap
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ResourcePackSettingsTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun selectionPreservesOrderAndOtherOptions() {
        val home = temp.root
        val folder = temp.newFolder("resourcepacks")
        val packs = listOf(File(folder,"中文, pack.zip").apply { createNewFile() }, File(folder,"PvP").apply { mkdir() })
        val options = File(home, "options.txt")
        val original = "music:0.5\nresourcePacks:[\"vanilla\",\"file/base.zip\"]\n"
        options.writeText(original + "incompatibleResourcePacks:[\"file/PvP\"]\n")
        repeat(2) { ResourcePackSettings.update(home, packs, true, "26.3") }
        assertEquals(listOf("vanilla","base.zip","中文, pack.zip","PvP"), ResourcePackSettings.enabled(home).toList())
        ResourcePackSettings.update(home, packs, false, "26.3")
        assertEquals(original + "incompatibleResourcePacks:[]\n", options.readText())
        assertTrue(packs.all { it.exists() })
    }

    @Test fun legacyAndBrokenSettings() {
        val pack = File(temp.newFolder("resourcepacks"),"Classic").apply { mkdir() }
        ResourcePackSettings.update(temp.root, listOf(pack), true, "1.12.2")
        val options = File(temp.root,"options.txt")
        assertEquals("resourcePacks:[\"Classic\"]", options.readText().trim())
        options.writeText("resourcePacks:[")
        assertThrows(IOException::class.java) { ResourcePackSettings.update(temp.root,listOf(pack),false,"1.12.2") }
        assertEquals("resourcePacks:[", options.readText())
    }

    @Test fun zipAndDirectoryIcons() = runBlocking {
        val folder = temp.newFolder("resourcepacks")
        val dir = File(folder,"folder").apply { mkdir() }
        val icon = File(dir,"pack.png")
        val archive = File(folder,"sample.zip")
        assertNull(CatalogThumbnails.local(dir))
        icon.outputStream().use { Bitmap.createBitmap(64,64,Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG,100,it) }
        ZipOutputStream(archive.outputStream()).use {
            it.putNextEntry(ZipEntry("pack.png"))
            it.write(icon.readBytes())
        }
        assertEquals(64,CatalogThumbnails.local(dir)?.width)
        assertEquals(64,CatalogThumbnails.local(archive)?.height)
        archive.writeText("broken")
        assertNull(CatalogThumbnails.local(archive))
    }
}
