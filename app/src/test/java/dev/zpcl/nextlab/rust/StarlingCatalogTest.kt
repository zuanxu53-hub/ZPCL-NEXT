package dev.zpcl.nextlab

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@org.robolectric.annotation.Config(sdk = [35])
@RunWith(RobolectricTestRunner::class)
class StarlingCatalogTest {
    @Test fun onlyLinuxAndSharedArtifacts() {
        val files = JSONObject("""{"libraries":[
            {"rules":[{"action":"allow","os":{"name":"windows"}}],"downloads":{"artifact":{}}},
            {"rules":[{"action":"allow","os":{"name":"linux"}}],
             "downloads":{"artifact":{"path":"linux.jar","size":1,"url":"https://libraries.minecraft.net/linux.jar","sha1":"abc"}}},
            {"downloads":{"artifact":{"path":"common.jar","size":1,"url":"https://libraries.minecraft.net/common.jar","sha1":"abc"}}}
        ]}""")
        assertEquals(listOf("linux.jar","common.jar"),RustGame.libraries(files,File("root")).map { it.target.name })
    }

    @Test fun offlineLaunchRejectsMissingTexturesWithoutRepair() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val valid = kotlinx.coroutines.runBlocking { RustGame.verifyControls(context, repair = false) }
        assertEquals(false, valid)
    }

    @Test fun preparationStaysInLauncherTaskWithoutSecondaryDisplay() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val callback = android.os.Messenger(android.os.Handler(android.os.Looper.getMainLooper()))
        val intent = RustPreparation.workerIntent(context, callback)
        assertEquals(android.content.Intent.FLAG_ACTIVITY_NO_ANIMATION, intent.flags)
        assertEquals(RustPrepareActivity::class.java.name, intent.component!!.className)
        val worker = context.packageManager.getActivityInfo(intent.component!!, 0)
        assertEquals(false, worker.exported)
        assertEquals(context.applicationInfo.taskAffinity, worker.taskAffinity)
        assertEquals(context.packageName + ":rustprepare", worker.processName)
        val theme = context.resources.newTheme().apply { applyStyle(worker.theme, true) }
        val flags = theme.obtainStyledAttributes(intArrayOf(android.R.attr.windowIsTranslucent,
            android.R.attr.windowDisablePreview, android.R.attr.backgroundDimEnabled))
        try {
            assertEquals(true, flags.getBoolean(0, false))
            assertEquals(true, flags.getBoolean(1, false))
            assertEquals(false, flags.getBoolean(2, true))
        } finally { flags.recycle() }
    }
}
