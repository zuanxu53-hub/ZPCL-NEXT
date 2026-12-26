package dev.zpcl.nextlab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Lab0193Test {
    @Test fun bmclRedirectMayReachOpenBmclapiNode() {
        val node = "https://bmclapi23.sakura.sld.tw:443/download/2279?name=OptiFine_1.20.1_HD_U_I6.jar&s=x&e=y"
        assertFalse(DownloadMirror.allowedHop(node, viaBmcl = false))
        assertTrue(DownloadMirror.allowedHop(node, viaBmcl = true))
        assertTrue(DownloadMirror.allowedHop("https://node.example:4000/download/a", viaBmcl = true))
        assertFalse(DownloadMirror.allowedHop("http://node.example/download/a", viaBmcl = true))
        assertFalse(DownloadMirror.allowedHop("https://u:p@node.example/download/a", viaBmcl = true))
        assertTrue(DownloadMirror.isBmcl("https://bmclapi2.bangbang93.com/optifine/1.20.1/HD_U/I6"))
        assertFalse(DownloadMirror.isBmcl("https://bmclapi2.bangbang93.com.evil.example/x"))
    }

    @Test fun previewLabelSplitsLikeBmclapiFields() {
        // BMCLAPI 列表：type=HD_U_K3, patch=pre1 → 下载路径 /optifine/26.3/HD_U_K3/pre1
        assertEquals("HD_U_K3" to "pre1", OptiFineInstaller.split("HD_U_K3 pre1"))
        assertEquals("HD_U" to "I6", OptiFineInstaller.split("HD_U I6"))
    }
}
