package dev.zpcl.nextlab

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class JavaRefreshSettingTest {
    @Test fun legacySettingsFollowSystemAndRefreshChoiceSurvivesOtherToggles() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        SystemSetup.file(ctx).writeText("""{"showFps":false}""")
        val old = SystemSetup.read(ctx)
        assertFalse(old.javaHighRefresh)
        SystemSetup.write(ctx, old.copy(javaHighRefresh = true))
        val enabled = SystemSetup.read(ctx)
        assertTrue(enabled.javaHighRefresh)
        assertFalse(enabled.showFps)
        SystemSetup.write(ctx, enabled.copy(showFps = true))
        assertTrue(SystemSetup.read(ctx).javaHighRefresh)
        SystemSetup.write(ctx, old)
        assertFalse(SystemSetup.read(ctx).javaHighRefresh)
    }
}
