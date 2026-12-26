package dev.zpcl.nextlab

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.DocumentsContract
import java.io.File

private fun android.content.pm.PackageManager.matchesSigner(pkg: String, fingerprint: String): Boolean =
    runCatching {
        val digest = fingerprint.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        androidx.core.content.pm.PackageInfoCompat.hasSignatures(
            this, pkg, mapOf(digest to android.content.pm.PackageManager.CERT_INPUT_SHA256), true
        )
    }.getOrDefault(false)

// 只返回本次 Activity 任务可用的版本目录，不接收外部路径或包名。
class VersionDirectoryActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            val caller = callingPackage ?: return
            val signer = when (caller) {
                "com.zpcl.launcher" -> "2c215292c6de2c3f168c640e78afb7c50f4b1aa63cfeefb4a266d2e76e19f7a3"
                "com.zpcl.launcher.debug" -> if (BuildConfig.DEBUG) "2c215292c6de2c3f168c640e78afb7c50f4b1aa63cfeefb4a266d2e76e19f7a3" else return
                else -> return
            }
            if (!packageManager.matchesSigner(caller, signer)) return
            val base = GameDirs.externalFiles(this)?.canonicalFile ?: return
            val dir = File(base, ".minecraft/versions")
            if (dir.canonicalFile != dir || (!dir.isDirectory && !dir.mkdirs())) return
            setResult(RESULT_OK, versionDirectoryGrant())
        } catch (_: java.io.IOException) {
            setResult(RESULT_CANCELED)
        } finally {
            finish()
        }
    }
}

internal fun versionDirectoryGrant(): Intent = Intent()
    .setData(DocumentsContract.buildTreeDocumentUri(BuildConfig.APPLICATION_ID + ".files", "zpcl/.minecraft/versions"))
    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
        Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
