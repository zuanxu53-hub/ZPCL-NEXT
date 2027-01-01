package dev.zpcl.nextlab

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35])
class LauncherUpdateTest {
    @Test fun installerOnlySeesUpdateDirectory() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val authority = app.packageName + ".updates"
        val provider = requireNotNull(app.packageManager.resolveContentProvider(authority,
            android.content.pm.PackageManager.GET_META_DATA))
        assertFalse(provider.exported)
        assertTrue(provider.grantUriPermissions)
        val xml = provider.metaData.getInt("android.support.FILE_PROVIDER_PATHS")
        assertEquals(R.xml.update_paths, xml)
        val paths = mutableListOf<Pair<String, String?>>()
        app.resources.getXml(xml).use { parser ->
            while (parser.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == org.xmlpull.v1.XmlPullParser.START_TAG && parser.depth > 1)
                    paths += parser.name to parser.getAttributeValue(null, "path")
            }
        }
        assertEquals(listOf("cache-path" to "launcher-updates/"), paths)
        // AndroidX uses "/" in its canonical-path containment check. On Windows
        // Robolectric uses real drive-letter paths, so exercise URI creation on Unix.
        if (java.io.File.separatorChar != '/') return
        fun uri(path: String) = androidx.core.content.FileProvider.getUriForFile(app, authority, java.io.File(app.cacheDir, path))
        assertEquals("content", uri("launcher-updates/ZPCL-Next.apk").scheme)
        assertTrue(runCatching { uri("unrelated.apk") }.isFailure)
    }

    private fun asset(name: String) = JSONObject().put("name", name).put("size", 300000000)
        .put("browser_download_url", "${LauncherUpdate.page}/download/v1.10.0/$name")
        .put("digest", "sha256:" + "ab".repeat(32))
    private fun release(vararg assets: JSONObject) = JSONObject().put("tag_name", "v1.10.0")
        .put("assets", JSONArray(assets.toList()))

    @Test fun numericVersions() {
        assertTrue(LauncherUpdate.newer("v0.1.1", "0.1.1-test"))
        assertFalse(LauncherUpdate.newer("v0.1", "0.1.1-test"))
        assertTrue(LauncherUpdate.newer("v1.10.0","1.9.9"))
        assertFalse(LauncherUpdate.newer("1.2.3","1.2.3"))
        assertTrue(LauncherUpdate.newer("0.19.63","0.19.63-lab"))
        assertFalse(LauncherUpdate.newer("0.19.62","0.19.63-lab"))
    }
    @Test fun stableOnly() {
        assertNull(LauncherUpdate.parse(release().put("prerelease", true),"1.0.0"))
        assertNull(LauncherUpdate.parse(release().put("draft", true),"1.0.0"))
        assertNull(LauncherUpdate.parse(release(),"2.0.0"))
    }
    @Test fun choosesArm64() {
        val data = release(asset("source.zip"),asset("debug.apk"),asset("app-x86.apk"),
            asset("full.apk"),asset("next-arm64-v8a.apk"))
        assertTrue(LauncherUpdate.parse(data,"1.0.0")!!.url.endsWith("/next-arm64-v8a.apk"))
    }
    @Test fun refusesUnsafeAssets() {
        for (bad in listOf(asset("debug.apk"), asset("next.apk").put("size", -1),
            asset("next.apk").put("digest", ""), asset("next.apk").put("browser_download_url","https://example.org/a.apk"))) {
            assertTrue(runCatching { LauncherUpdate.parse(release(bad),"1.0.0") }.isFailure)
        }
    }
}
