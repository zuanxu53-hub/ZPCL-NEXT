/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 离线皮肤：头像素材取自 ZPCL（GPL-3.0）的 pcl_skin_steve / pcl_skin_alex。
 * 生效方式与 HMCL / ZPCL / FCL 相同：本机 Yggdrasil 服务 + authlib-injector（AGPL-3.0，官方 1.2.8 构建原样随包）。
 */
package dev.zpcl.nextlab

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

/**
 * 有自定义皮肤时，启动前在 :game 进程起一个只监听 127.0.0.1 的 Yggdrasil 服务（[OfflineYggdrasil]），
 * 登记「离线 UUID + 用户名 + 皮肤 + 手臂模型」，再用 `-javaagent:authlib-injector.jar=<服务地址>` 让游戏向它取皮肤。
 * 皮肤对自己和局域网里同样走本服务的玩家可见；手臂粗细由用户选择，不再受用户名影响。
 */
internal object OfflineSkin {
    private const val FILE = "offline_skin.png"
    private const val MODEL_FILE = "offline_skin_model"
    /** 旧版（0.19.52 及以前）用资源包覆盖默认皮肤，启动时顺手清掉。 */
    private const val LEGACY_PACK = "ZPCL-Offline-Skin"

    /** 相对 no_backup 目录；EmbeddedJvm 只放行这一个代理。 */
    const val AGENT_PATH = "authlib/authlib-injector.jar"
    private const val AGENT_ASSET = "authlib/authlib-injector.jar"
    /** authlib-injector 1.2.8（build 56）官方构建的 sha256，与 authlib-injector.yushi.moe 公布的一致。 */
    private const val AGENT_SHA256 = "9c7f4343e6c82034958ffb48c14a2cb0c85928be7283103ce17da00c6d5a7b10"
    val AGENT_OPTION = Regex("http://127\\.0\\.0\\.1:[0-9]{1,5}")

    /**
     * 第三方登录时允许的代理目标：`https://` 或 `http://` + 主机名/IPv4，可选端口，可选路径。
     *
     * 只校验形状，不限制具体主机——主机由用户在「版本设置 → 服务器」里自己填。
     * 明确排除空格、控制字符与引号，避免拼进参数时被拆成别的 JVM 选项。
     */
    val THIRD_PARTY_OPTION = Regex("https?://[A-Za-z0-9.-]{1,253}(:[0-9]{1,5})?(/[A-Za-z0-9._~%/+@-]{1,200})?")

    enum class Model(val label: String) { Wide("粗手臂（Steve）"), Slim("细手臂（Alex）") }

    fun file(context: Context) = File(context.filesDir, FILE)
    fun hasCustom(context: Context) = file(context).isFile

    /** 没有自定义皮肤时游戏按 UUID 选默认模型：hashCode 为奇数时是 Alex（细手臂）。 */
    fun defaultSlim(name: String): Boolean = (GameLaunch.offlineUuid(name.ifBlank { "Player" }).hashCode() and 1) == 1

    fun model(context: Context): Model =
        if (runCatching { File(context.filesDir, MODEL_FILE).readText().trim() }.getOrNull() == "slim") Model.Slim else Model.Wide

    fun setModel(context: Context, model: Model) {
        File(context.filesDir, MODEL_FILE).writeText(if (model == Model.Slim) "slim" else "wide")
    }

    /**
     * 校验并保存皮肤：PNG，宽为 64 的整数倍，高等于宽（新版）或宽的一半（旧版 64×32）。
     * 返回按贴图猜出的手臂模型（细手臂的右臂第 4 列是透明的），并已写入设置。
     */
    fun import(context: Context, uri: Uri): Model {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IOException("无法读取所选文件")
        if (bytes.size > 2 * 1024 * 1024) throw IOException("皮肤文件过大（超过 2 MiB）")
        val isPng = bytes.size > 8 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() && bytes[2] == 'N'.code.toByte()
        if (!isPng) throw IOException("请选择 PNG 格式的皮肤文件")
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw IOException("无法解析该图片")
        val w = bitmap.width; val h = bitmap.height
        if (w < 64 || w % 64 != 0 || (h != w && h * 2 != w)) {
            bitmap.recycle()
            throw IOException("皮肤尺寸应为 64×64 或 64×32（当前 ${w}×${h}）")
        }
        val s = w / 64
        val slim = h == w && (bitmap.getPixel(54 * s, 20 * s) ushr 24) == 0 && (bitmap.getPixel(54 * s, 31 * s) ushr 24) == 0
        bitmap.recycle()
        val tmp = File(context.filesDir, "$FILE.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(file(context))) { file(context).delete(); if (!tmp.renameTo(file(context))) throw IOException("保存皮肤失败") }
        return (if (slim) Model.Slim else Model.Wide).also { setModel(context, it) }
    }

    fun reset(context: Context) { file(context).delete(); File(context.filesDir, MODEL_FILE).delete() }

    /** 头像用的皮肤位图：自定义优先，否则按 UUID 取 ZPCL 的 Steve / Alex 素材。 */
    fun bitmap(context: Context, name: String): Bitmap? = runCatching {
        file(context).takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.path) }
            ?: context.assets.open(if (defaultSlim(name)) "pcl_skin_alex.png" else "pcl_skin_steve.png").use { BitmapFactory.decodeStream(it) }
    }.getOrNull()

    /** [prepare] 的结果：要追加的 JVM 参数、给日志的一句说明，以及需要一直存活到游戏结束的服务。 */
    class Prepared(val jvmArgs: List<String>, val note: String?, val server: OfflineYggdrasil?)

    /**
     * 第三方登录：把 authlib-injector 指向账号所属的认证服务器。
     *
     * 与离线皮肤的关键区别：这里**不**起本机 Yggdrasil 服务，注入的是远程地址，
     * 所以游戏会直接向该服务器验证令牌与取皮肤。地址在版本设置里填过，这里只做形状校验。
     */
    fun thirdPartyAgent(context: Context, server: String): Prepared {
        val normalized = YggdrasilAuth.normalize(server)
            ?: return Prepared(emptyList(), "Invalid auth server URL, using offline mode", null)
        return runCatching {
            val agent = extractAgent(context)
            Prepared(listOf(
                "-javaagent:${agent.path}=$normalized",
                "-Dauthlibinjector.side=client",
            ), "Third-party authentication enabled", null)
        }.getOrElse {
            Prepared(emptyList(), GameLogFormat.failure("Third-party authentication setup", it), null)
        }
    }

    /**
     * 启动前调用（:game 进程）：清理旧资源包；有自定义皮肤时解出 authlib-injector、起本机服务并登记玩家。
     * 失败不影响启动（退回默认皮肤），只在 note 里说明原因。
     */
    fun prepare(context: Context, playerName: String, gameDir: File): Prepared {
        runCatching { cleanupLegacy(gameDir) }
        val skin = file(context)
        if (!skin.isFile) return Prepared(emptyList(), null, null)
        var server: OfflineYggdrasil? = null
        return runCatching {
            val agent = extractAgent(context)
            server = OfflineYggdrasil.start()
            val s = server!!
            val model = model(context)
            val uuid = GameLaunch.offlineUuid(playerName).toString().replace("-", "")
            s.add(OfflineYggdrasil.Player(uuid, playerName, skin.readBytes(), model == Model.Slim))
            val prefetched = android.util.Base64.encodeToString(s.metadata().toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
            Prepared(listOf(
                "-javaagent:${agent.path}=${s.root}",
                "-Dauthlibinjector.side=client",
                "-Dauthlibinjector.noShowServerName",
                "-Dauthlibinjector.yggdrasil.prefetched=$prefetched",
            ), "Offline skin enabled (${model.name})", s)
        }.getOrElse {
            runCatching { server?.close() }
            Prepared(emptyList(), GameLogFormat.failure("Offline skin setup", it) + ", using default skin", null)
        }
    }

    /** 文件和 SHA-256 与首启组件清单一致时直接复用；首启组件流程会将其预先解压到此路径。 */
    private fun extractAgent(context: Context): File {
        val target = File(context.noBackupFilesDir, AGENT_PATH).canonicalFile
        if (target.isFile && sha256(target.readBytes()) == AGENT_SHA256) return target
        target.parentFile?.mkdirs()
        val bytes = context.assets.open(AGENT_ASSET).use { it.readBytes() }
        if (sha256(bytes) != AGENT_SHA256) throw IOException("随包的 authlib-injector 校验失败")
        val tmp = File(target.parentFile, "authlib-injector.jar.tmp")
        FileOutputStream(tmp).use { it.write(bytes) }
        if (!tmp.renameTo(target)) { target.delete(); if (!tmp.renameTo(target)) throw IOException("无法写入 authlib-injector") }
        if (!target.setReadOnly()) throw IOException("无法将 authlib-injector.jar 设为只读")
        return target
    }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** 删除旧资源包目录，并把它从 options.txt 的 resourcePacks / incompatibleResourcePacks 里拿掉。 */
    internal fun cleanupLegacy(gameDir: File) {
        val pack = File(gameDir, "resourcepacks/$LEGACY_PACK")
        if (pack.exists()) pack.deleteRecursively()
        val options = File(gameDir, "options.txt")
        if (!options.isFile) return
        val entry = "\"file/$LEGACY_PACK\""
        val lines = options.readLines()
        var changed = false
        val out = lines.map { line ->
            val key = line.substringBefore(':')
            if ((key == "resourcePacks" || key == "incompatibleResourcePacks") && entry in line) {
                changed = true
                val items = line.substringAfter(':').trim().removePrefix("[").removeSuffix("]")
                    .split(',').map { it.trim() }.filter { it.isNotEmpty() && it != entry }
                "$key:[" + items.joinToString(",") + "]"
            } else line
        }
        if (changed) options.writeText(out.joinToString("\n") + "\n")
    }
}
