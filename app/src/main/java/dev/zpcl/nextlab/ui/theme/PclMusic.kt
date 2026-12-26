/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 设置 → 个性化 → 背景音乐（PCL `ModMusic`）。
 * 音乐导入到 filesDir/personalize/music，主进程内用 MediaPlayer 播放；所有调用都在主线程。
 */
package dev.zpcl.nextlab

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File

internal object PclMusic {
    private val EXTS = setOf("mp3", "ogg", "wav", "m4a", "aac", "flac", "opus")

    var playing by mutableStateOf(false); private set
    var title by mutableStateOf(""); private set
    /** 曲库变化（导入 / 清空）时自增，设置页据此刷新数量。 */
    var libraryVersion by mutableIntStateOf(0); private set

    private var player: MediaPlayer? = null
    private var current: File? = null
    private var autoStarted = false
    private var gameRunning = false
    private var pausedByGame = false
    private var pausedByBackground = false
    private var failStreak = 0

    fun dir(ctx: Context) = File(PclPersonalize.dir(ctx), "music")

    fun files(ctx: Context): List<File> =
        dir(ctx).listFiles()?.filter { it.isFile && it.extension.lowercase() in EXTS }?.sortedBy { it.name.lowercase() }.orEmpty()

    /** 启动器进程第一次打开时：勾了「打开启动器自动开始播放」就开播。 */
    fun onLauncherCreate(ctx: Context) {
        if (autoStarted) return
        autoStarted = true
        if (PclPersonalize.musicAuto) next(ctx)
    }

    /** 开始 / 继续播放；没有正在播的曲目就挑一首。返回是否在播。 */
    fun play(ctx: Context): Boolean {
        val p = player
        if (p != null) {
            runCatching { p.start() }.onSuccess { playing = true; return true }
        }
        return next(ctx)
    }

    fun pause() {
        runCatching { player?.takeIf { it.isPlaying }?.pause() }
        playing = false
    }

    fun toggle(ctx: Context): Boolean = if (playing) { pause(); true } else play(ctx)

    /** 切到下一首（随机播放时随机挑一首不同的）。曲库为空返回 false。 */
    fun next(ctx: Context): Boolean {
        val list = files(ctx)
        if (list.isEmpty()) { stop(); return false }
        val file = if (PclPersonalize.musicRandom) {
            list.filter { it != current }.ifEmpty { list }.random()
        } else {
            list[(list.indexOf(current) + 1).mod(list.size)]
        }
        return start(ctx.applicationContext, file)
    }

    private fun start(app: Context, file: File): Boolean {
        release()
        val mp = MediaPlayer()
        return runCatching {
            mp.setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            mp.setDataSource(file.absolutePath)
            mp.prepare()
            val v = volume()
            mp.setVolume(v, v)
            mp.setOnCompletionListener { failStreak = 0; next(app) }
            mp.setOnErrorListener { _, _, _ -> skipBroken(app); true }
            mp.start()
            player = mp; current = file; title = file.nameWithoutExtension; playing = true; failStreak = 0
            true
        }.getOrElse {
            runCatching { mp.release() }
            current = file
            skipBroken(app)
        }
    }

    /** 坏文件跳过；整库都坏就停下，避免死循环。 */
    private fun skipBroken(app: Context): Boolean {
        release(); playing = false
        failStreak++
        return if (failStreak < files(app).size.coerceAtMost(8)) next(app) else { failStreak = 0; title = ""; false }
    }

    private fun release() {
        player?.let { runCatching { it.stop() }; runCatching { it.release() } }
        player = null
    }

    fun stop() { release(); playing = false; title = ""; current = null }

    private fun volume(): Float = (PclPersonalize.musicVolume / 100f).let { it * it }

    fun syncVolume() { val v = volume(); runCatching { player?.setVolume(v, v) } }

    /** 刷新：重新扫描曲库，正在播就从头换一首。 */
    fun refresh(ctx: Context): Int {
        val wasPlaying = playing
        stop(); libraryVersion++
        if (wasPlaying) next(ctx)
        return files(ctx).size
    }

    /** 清空：删除导入的全部音乐，返回删除数量。 */
    fun clear(ctx: Context): Int {
        stop()
        val n = files(ctx).count { it.delete() }
        dir(ctx).listFiles()?.forEach { it.delete() }
        libraryVersion++
        return n
    }

    /** 导入所选音频（工作线程调）。返回成功复制的可识别音频数量。 */
    fun import(ctx: Context, uris: List<Uri>): Int {
        val target = dir(ctx).apply { mkdirs() }
        var ok = 0
        uris.forEach { uri ->
            runCatching {
                val raw = displayName(ctx, uri) ?: "music_${System.currentTimeMillis()}.mp3"
                val name = raw.replace(Regex("[\\\\/:*?\"<>|]"), "_")
                if (name.substringAfterLast('.', "").lowercase() !in EXTS) return@runCatching
                var out = File(target, name)
                var i = 1
                while (out.exists()) out = File(target, name.substringBeforeLast('.') + " ($i)." + name.substringAfterLast('.')).also { i++ }
                ctx.contentResolver.openInputStream(uri)?.use { input -> out.outputStream().use { input.copyTo(it) } }
                    ?: return@runCatching
                ok++
            }
        }
        return ok
    }

    fun libraryChanged() { libraryVersion++ }

    private fun displayName(ctx: Context, uri: Uri): String? = runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    // ---- 与游戏 / 前后台联动（PCL `UiMusicStop` / `UiMusicStart`）

    fun onGameStart(ctx: Context) {
        gameRunning = true
        pausedByGame = false
        when {
            PclPersonalize.musicStop && playing -> { pause(); pausedByGame = true }
            PclPersonalize.musicStart && !playing -> play(ctx)
        }
    }

    fun onLauncherResume(ctx: Context) {
        if (gameRunning) {
            gameRunning = false
            when {
                PclPersonalize.musicStop && pausedByGame -> play(ctx)
                PclPersonalize.musicStart && playing -> pause()
            }
            pausedByGame = false
        } else if (pausedByBackground) {
            play(ctx)
        }
        pausedByBackground = false
    }

    /** 切到后台（不是去玩游戏）时暂停，回来再继续 —— 手机上没有「窗口还开着」这回事。 */
    fun onLauncherStop() {
        if (!gameRunning && playing) { pause(); pausedByBackground = true }
    }
}
