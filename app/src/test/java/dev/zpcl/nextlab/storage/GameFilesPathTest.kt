package dev.zpcl.nextlab

import android.provider.DocumentsContract
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.FileNotFoundException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GameFilesPathTest {
    @Test fun grantsOnlyTheVersionTreeTemporarily() {
        val result = versionDirectoryGrant()
        val uri = requireNotNull(result.data)
        assertEquals("com.zpcl.next.files", uri.authority)
        assertEquals("zpcl/.minecraft/versions", DocumentsContract.getTreeDocumentId(uri))
        assertEquals(0, result.flags and android.content.Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        assertTrue(result.flags and android.content.Intent.FLAG_GRANT_PREFIX_URI_PERMISSION != 0)
        assertTrue(result.flags and android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0)
        assertTrue(result.flags and android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }

    @Test fun rejectsUnidentifiedCaller() {
        val activity = Robolectric.buildActivity(VersionDirectoryActivity::class.java).create().get()
        assertTrue(activity.isFinishing)
        assertNull(org.robolectric.Shadows.shadowOf(activity).resultIntent)
    }

    @Test fun resolvesInitialUriAndRestrictsSubtrees() {
        val info = checkNotNull(org.robolectric.RuntimeEnvironment.getApplication().packageManager
            .resolveContentProvider("com.zpcl.next.files", 0))
        val provider = Robolectric.buildContentProvider(GameFilesProvider::class.java).create(info).get()
        val id = DocumentsContract.getDocumentId(
            DocumentsContract.buildDocumentUri("com.zpcl.next.files", "zpcl"))
        val root = provider.findDocumentPath(null, id)
        assertEquals("zpcl", root.rootId)
        assertEquals(listOf("zpcl"), root.path)
        val base = GameDirs.externalFiles(provider.context!!)!!
        base.resolve(".minecraft/versions").mkdirs()
        base.resolve("logs").mkdirs()
        assertFalse(provider.isChildDocument("zpcl/.minecraft/versions", "zpcl/.minecraft/versions/../../logs"))
        assertTrue(provider.isChildDocument("zpcl/.minecraft/versions", "zpcl/.minecraft/versions/26.3"))
        val sub = provider.findDocumentPath("zpcl/.minecraft", "zpcl/.minecraft/versions")
        assertNull(sub.rootId)
        assertEquals(listOf("zpcl/.minecraft", "zpcl/.minecraft/versions"), sub.path)
        assertThrows(FileNotFoundException::class.java) {
            provider.findDocumentPath("zpcl/.minecraft", "zpcl/logs")
        }
    }
}