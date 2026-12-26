package dev.zpcl.nextlab

import android.content.Context
import android.os.Looper
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

/** 同模块入口。调用方在工作线程打开 SAF 输入并负责关闭；不持久化 URI、不联网、不触碰账号。 */
internal object LocalGameAccess {
    private fun requireWorker() = check(Looper.myLooper() != Looper.getMainLooper()) { "请在后台线程导入或检查游戏文件" }

    fun install(context: Context, input: InputStream, versionId: String): PreparedGame {
        requireWorker()
        return GameInstall.install(context.noBackupFilesDir.canonicalFile, VanillaRelease.official(versionId), input)
    }

    /** 完整重验，不采用缓存、标记或目录存在性作为完整性的证据。失败时抛出具体错误。 */
    fun inspect(context: Context, versionId: String): PreparedGame {
        requireWorker()
        return GameInstall.inspect(context.noBackupFilesDir.canonicalFile, VanillaRelease.official(versionId))
    }

    fun status(context: Context, versionId: String): String {
        requireWorker()
        val release = VanillaRelease.official(versionId)
        val base = context.noBackupFilesDir.canonicalFile
        if (Files.notExists(GameInstall.gameRoot(base, release).toPath(), NOFOLLOW_LINKS)) {
            return "尚未导入原版 $versionId。\n" + zipGuide(release)
        }
        return describe(GameInstall.inspect(base, release))
    }

    /** 仅描述刚才成功返回的结果；需要当前磁盘状态时应调用 status/inspect。 */
    fun describe(game: PreparedGame): String = "原版 ${game.versionId} 的本地文件已逐项校验：客户端、${game.libraryCount} 个跨平台依赖、资源索引 ${game.assetIndexId} 和 ${game.assetObjectCount} 个不重复资源对象。\n" +
        "需要 arm64 Android Java ${game.javaMajor}、可用的游戏图形/输入/音频桥以及经授权的正版会话。此次仅校验文件，没有登录或启动游戏。"

    private fun zipGuide(release: VanillaRelease) = "请选择只含该版本所需文件的普通 ZIP（根目录或 .minecraft/）：${release.metadataPath}、${release.clientPath}、libraries/ 中的匹配依赖、assets/indexes/${release.indexId}.json 和对应的 assets/objects/。不要包含存档、账号、模组、其他版本或整个启动器备份。"
}
