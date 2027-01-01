package dev.zpcl.nextlab

import java.io.File
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35])
class RustResourcesTest {
    private val query = CatalogQuery(CatalogCategory.MOD,CatalogSource.MODRINTH,gameVersion=RustResources.VERSION)

    @Test fun filtersRevokedAndInvalidDownloads() {
        val data = JSONObject("""{"revoked":[],"projects":[{"mod":"sample","kind":"mod","name":"Sample","id":"abcd","releases":[{"version":"1.0.0","file":{"url":"https://github.com/test/a/releases/download/v1/a.smod","size":42,"sha256":"HASH"}}]}]}""".replace("HASH","a".repeat(64)))
        val page = RustResources.page(data,query,0)
        assertEquals("sample.smod",page.rustMods.getValue("sample").file.name)
        assertEquals(0,RustResources.page(data,query.copy(keyword="other"),0).total)
        data.getJSONArray("revoked").put(JSONObject().put("project","abcd"))
        assertEquals(0,RustResources.page(data,query,0).total)
    }

    @Test fun signedRegistryWhenFixtureAvailable() {
        val fixture = File(System.getenv("ZPCL_TEST_REGISTRY") ?: "../.local-tmp/rustcatalog.signed")
        org.junit.Assume.assumeTrue(fixture.isFile)
        val bytes = fixture.readBytes()
        val page = RustResources.page(RustResources.verify(bytes),query,0)
        assertTrue(page.total > 100)
        assertTrue(page.rustMods.values.any { it.native })
        assertTrue(page.rustMods.values.any { !it.native })
        assertEquals(20,page.nextOffset)
        if (System.getenv("ZPCL_TEST_RESOURCE_DOWNLOAD") == "1") {
            val mod = page.rustMods.getValue("jrftl")
            val dir = java.nio.file.Files.createTempDirectory("rust-resource-test").toFile()
            val target = File(dir,"sunrise-mods/jrftl.smod")
            target.parentFile!!.mkdirs()
            val proxy = System.getenv("HTTPS_PROXY")?.let { java.net.URI(it) }
            val oldHost = System.getProperty("https.proxyHost")
            val oldPort = System.getProperty("https.proxyPort")
            try {
                if (proxy != null) {
                    System.setProperty("https.proxyHost",proxy.host)
                    System.setProperty("https.proxyPort",proxy.port.toString())
                }
                RustResources.install(mod,target,DownloadProgress())
            } finally {
                if (oldHost == null) System.clearProperty("https.proxyHost") else System.setProperty("https.proxyHost",oldHost)
                if (oldPort == null) System.clearProperty("https.proxyPort") else System.setProperty("https.proxyPort",oldPort)
            }
            assertEquals(mod.file.sizeBytes, target.length())
            assertEquals("mod.jrftl:true", File(dir,"sunrise-mods.txt").readText().trim())
            target.delete()
            target.parentFile!!.delete()
            File(dir,"sunrise-mods.txt").delete()
            dir.delete()
        }
        bytes[bytes.lastIndex] = 0
        assertThrows(IllegalStateException::class.java) { RustResources.verify(bytes) }
    }
}
