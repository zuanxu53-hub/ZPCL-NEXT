package dev.zpcl.nextlab

import org.junit.Assert.*
import org.junit.Test

class RustModCoversTest {
    private val url = "https://cdn.modrinth.com/data/demo/icon.png"
    private val mod = CatalogProject("mcwtrpdoors", "Macaw’s Trapdoors", "", 0, "", CatalogSource.MODRINTH)
    private val hit = mod.copy(id = "demo", title = "Macaw's Trapdoors", iconUrl = url)

    @Test fun acceptsPunctuationButRejectsLookalikes() {
        val addon = hit.copy(title = "Macaw's Trapdoors Plus")
        assertEquals(url, RustModCovers.match(mod, listOf(addon, hit)))
        assertNull(RustModCovers.match(mod, listOf(addon)))
        assertNull(RustModCovers.match(mod, listOf(hit, hit.copy(id = "other"))))
        assertNull(RustModCovers.match(mod, listOf(hit.copy(iconUrl = "https://example.org/i.png"))))
    }

    @Test fun sunriseArtworkIsRestrictedToCatalogPages() {
        val base = "https://sunrise-org.github.io/sunrise-mods/v2/pages/"
        assertNotNull(RustResources.iconUri(base + "mcwtrpdoors/icon.png"))
        assertNull(RustResources.iconUri(base + "../data.png"))
        assertNull(RustResources.iconUri(base + "%2e%2e/data.png"))
        assertNull(RustResources.iconUri(base.replace(".io/", ".io.example/") + "icon.png"))
    }
}
