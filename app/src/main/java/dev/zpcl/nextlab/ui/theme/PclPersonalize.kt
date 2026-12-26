/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 设置 → 个性化：主题色、背景图片、标题栏。
 * 状态是进程级 Compose state，持久化到 SharedPreferences「personalize」；图片复制到 filesDir/personalize/。
 */
package dev.zpcl.nextlab

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import dev.zpcl.nextlab.pcltheme.PclColorMath
import dev.zpcl.nextlab.pcltheme.PclPalette
import dev.zpcl.nextlab.pcltheme.PclPalettes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** 背景图片的填充方式（PCL `UiBackgroundSuit`）。 */
internal enum class PclBgFill(val label: String) { SMART("智能"), CENTER("居中"), FIT("适应"), STRETCH("拉伸"), TILE("平铺") }

/** 标题栏左侧 Logo 位置显示什么（PCL `UiLogoType`）。 */
internal enum class PclTitleMode(val label: String) { NONE("无"), DEFAULT("默认"), TEXT("文本"), IMAGE("图片") }

/** 主页类型（PCL `UiCustomType`）。 */
internal enum class PclHomeType(val label: String) { DEFAULT("默认"), EMPTY("空白"), PRESET("预设"), LOCAL("读取本地文件"), ONLINE("联网更新") }

/** 「功能隐藏」的键（与 PCL `UiHidden*` 对应）。 */
internal object PclHiddenKeys {
    const val DOWNLOAD = "download"
    const val LINK = "link"
    const val SETUP = "setup"
    const val OTHER = "other"
    /** 设置子页面：按左栏下标 0..3（启动 / 联机 / 个性化 / 其他）。 */
    fun setup(index: Int) = "setup_$index"
    /** 更多子页面：按左栏下标 0..4（帮助 / 关于与鸣谢 / 百宝箱 / 反馈 / 社区）。 */
    fun other(index: Int) = "other_$index"
    fun of(tab: Tab): String? = when (tab) {
        Tab.DOWNLOAD -> DOWNLOAD
        Tab.SERVERS -> LINK
        Tab.ENGINE -> SETUP
        Tab.MORE -> OTHER
        else -> null
    }
    const val PEEK_TAP_COUNT = 10
    const val PEEK_DURATION_MS = 30_000L
}

internal object PclPersonalize {
    private const val PREFS = "personalize"
    /** 主题下标：0..11 为 PCL2 内置主题，-1 为自定义色相。 */
    var themeIndex by mutableIntStateOf(0); private set
    var customHue by mutableIntStateOf(210); private set

    var bgVersion by mutableIntStateOf(0); private set
    var bgFill by mutableStateOf(PclBgFill.SMART); private set
    var bgOpacity by mutableFloatStateOf(100f); private set
    var bgBlur by mutableFloatStateOf(0f); private set
    var bgTint by mutableStateOf(true); private set

    var titleMode by mutableStateOf(PclTitleMode.DEFAULT); private set
    var titleText by mutableStateOf(""); private set
    var titleImageVersion by mutableIntStateOf(0); private set
    var titleLeft by mutableStateOf(false); private set

    /** 自定义主题的饱和度 / 亮度 / 色调渐变（PCL `UiCustomSat` / `UiCustomLight` / `UiCustomDelta`）。 */
    var customSat by mutableIntStateOf(80); private set
    var customLight by mutableIntStateOf(0); private set
    var customDelta by mutableIntStateOf(0); private set

    /** 背景音乐（PCL `UiMusicVolume` / `UiMusicRandom` / `UiMusicAuto` / `UiMusicStop` / `UiMusicStart`）。 */
    var musicVolume by mutableIntStateOf(50); private set
    var musicRandom by mutableStateOf(true); private set
    var musicAuto by mutableStateOf(false); private set
    /** 游戏启动后自动暂停，退出后自动开始。 */
    var musicStop by mutableStateOf(false); private set
    /** 游戏启动后自动开始，退出后自动暂停。 */
    var musicStart by mutableStateOf(false); private set

    /** 主页（PCL `UiCustomType`）。 */
    var homeType by mutableStateOf(PclHomeType.DEFAULT); private set
    var homeNet by mutableStateOf(""); private set
    var homeVersion by mutableIntStateOf(0); private set

    /** 功能隐藏：被隐藏入口的键集合；[peekUntil] 之前临时全部显示。 */
    var hidden by mutableStateOf(emptySet<String>()); private set
    var peekUntil by mutableLongStateOf(0L)

    private var appContext: Context? = null
    private var loaded = false

    val palette: PclPalette
        get() = if (themeIndex < 0) customPalette(customHue, customSat, customLight, customDelta)
        else PclPalettes.builtInThemes.getOrNull(themeIndex)?.palette ?: PclPalettes.blue

    private val customCache = HashMap<Long, PclPalette>()
    private fun customPalette(hue: Int, sat: Int, light: Int, delta: Int): PclPalette {
        val key = (hue.toLong() shl 30) or ((sat + 512L) shl 20) or ((light + 512L) shl 10) or (delta + 512L)
        if (customCache.size > 64) customCache.clear()
        return customCache.getOrPut(key) { PclColorMath.generate(hue, sat, light, delta) }
    }

    fun dir(ctx: Context) = File(ctx.filesDir, "personalize")
    fun bgFile(ctx: Context) = File(dir(ctx), "background")
    fun titleImageFile(ctx: Context) = File(dir(ctx), "title")

    fun load(ctx: Context) {
        appContext = ctx.applicationContext
        if (loaded) return
        loaded = true
        val sp = prefs(ctx)
        themeIndex = sp.getInt("theme", 0).coerceIn(-1, PclPalettes.builtInThemes.lastIndex)
        customHue = sp.getInt("custom_hue", 210).coerceIn(0, 359)
        bgFill = runCatching { PclBgFill.valueOf(sp.getString("bg_fill", null)!!) }.getOrDefault(PclBgFill.SMART)
        bgOpacity = sp.getFloat("bg_opacity", 100f).coerceIn(0f, 100f)
        bgBlur = sp.getFloat("bg_blur", 0f).coerceIn(0f, 40f)
        bgTint = sp.getBoolean("bg_tint", true)
        titleMode = runCatching { PclTitleMode.valueOf(sp.getString("title_mode", null)!!) }.getOrDefault(PclTitleMode.DEFAULT)
        titleText = sp.getString("title_text", "").orEmpty()
        titleLeft = sp.getBoolean("title_left", false)
        customSat = sp.getInt("custom_sat", 80).coerceIn(0, 100)
        customLight = sp.getInt("custom_light", 0).coerceIn(-20, 20)
        customDelta = sp.getInt("custom_delta", 0).coerceIn(-90, 90)
        bgOpacity = bgOpacity.coerceAtLeast(20f)
        musicVolume = sp.getInt("music_volume", 50).coerceIn(0, 100)
        musicRandom = sp.getBoolean("music_random", true)
        musicAuto = sp.getBoolean("music_auto", false)
        musicStop = sp.getBoolean("music_stop", false)
        musicStart = sp.getBoolean("music_start", false)
        homeType = runCatching { PclHomeType.valueOf(sp.getString("home_type", null)!!) }.getOrDefault(PclHomeType.DEFAULT)
        homeNet = sp.getString("home_net", "").orEmpty()
        hidden = sp.getStringSet("hidden", emptySet()).orEmpty().toSet()
    }

    fun setCustom(hue: Int, sat: Int, light: Int, delta: Int) {
        customHue = hue; customSat = sat; customLight = light; customDelta = delta; themeIndex = -1
        edit { putInt("custom_hue", hue); putInt("custom_sat", sat); putInt("custom_light", light); putInt("custom_delta", delta); putInt("theme", -1) }
    }

    fun applyMusicVolume(v: Int) { musicVolume = v; edit { putInt("music_volume", v) }; PclMusic.syncVolume() }
    fun applyMusicRandom(v: Boolean) { musicRandom = v; edit { putBoolean("music_random", v) } }
    fun applyMusicAuto(v: Boolean) { musicAuto = v; edit { putBoolean("music_auto", v) } }
    fun applyMusicStop(v: Boolean) { musicStop = v; if (v) musicStart = false; edit { putBoolean("music_stop", v); putBoolean("music_start", musicStart) } }
    fun applyMusicStart(v: Boolean) { musicStart = v; if (v) musicStop = false; edit { putBoolean("music_start", v); putBoolean("music_stop", musicStop) } }

    fun applyHomeType(t: PclHomeType) { homeType = t; homeVersion++; edit { putString("home_type", t.name) } }
    fun applyHomeNet(url: String) { homeNet = url; edit { putString("home_net", url) } }
    fun homeChanged() { homeVersion++ }
    fun homeFile(ctx: Context) = File(dir(ctx), "home.html")

    val peeking: Boolean get() = peekUntil > System.currentTimeMillis()
    /** 入口当前是否隐藏（临时显示期间一律显示）。 */
    fun isHidden(key: String): Boolean = key in hidden && !peeking
    fun setHidden(key: String, value: Boolean) {
        hidden = if (value) hidden + key else hidden - key
        edit { putStringSet("hidden", hidden) }
    }

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun edit(block: android.content.SharedPreferences.Editor.() -> Unit) {
        appContext?.let { prefs(it).edit().apply(block).apply() }
    }

    fun setTheme(index: Int) { themeIndex = index; edit { putInt("theme", index) } }
    fun setHue(hue: Int) { customHue = hue; themeIndex = -1; edit { putInt("custom_hue", hue); putInt("theme", -1) } }
    fun setFill(fill: PclBgFill) { bgFill = fill; edit { putString("bg_fill", fill.name) } }
    fun setOpacity(v: Float) { bgOpacity = v; edit { putFloat("bg_opacity", v) } }
    fun setBlur(v: Float) { bgBlur = v; edit { putFloat("bg_blur", v) } }
    fun setTint(v: Boolean) { bgTint = v; edit { putBoolean("bg_tint", v) } }
    fun applyTitleMode(m: PclTitleMode) { titleMode = m; edit { putString("title_mode", m.name) } }
    fun applyTitleText(t: String) { titleText = t; edit { putString("title_text", t) } }
    fun applyTitleLeft(v: Boolean) { titleLeft = v; edit { putBoolean("title_left", v) } }

    /** 复制所选图片到私有目录；会做 IO，在后台线程调。成功返回 null，失败返回原因。 */
    fun importImage(ctx: Context, uri: Uri, target: File): String? = runCatching {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".tmp")
        ctx.contentResolver.openInputStream(uri)?.use { input -> tmp.outputStream().use { input.copyTo(it) } }
            ?: return "无法打开所选文件"
        // 先校验是图片再替换，坏文件不会覆盖旧背景
        val probe = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(tmp.absolutePath, probe)
        if (probe.outWidth <= 0 || probe.outHeight <= 0) { tmp.delete(); return "所选文件不是可识别的图片" }
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) { tmp.copyTo(target, true); tmp.delete() }
        null
    }.getOrElse { it.message ?: it.javaClass.simpleName }

    fun backgroundChanged() { bgVersion++ }
    fun titleImageChanged() { titleImageVersion++ }
    fun clearTitleImage(ctx: Context) { titleImageFile(ctx).delete(); titleImageVersion++ }

    fun clearBackground(ctx: Context) { bgFile(ctx).delete(); bgVersion++ }
}

/** 按最长边不超过 [maxSide] 解码，避免大图把主进程内存撑爆。 */
internal fun decodeBounded(file: File, maxSide: Int): Bitmap? {
    if (!file.isFile) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
    return BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
}

@Composable
internal fun rememberPersonalImage(file: File, version: Int, maxSide: Int): ImageBitmap? {
    val image by produceState<ImageBitmap?>(null, file.absolutePath, version) {
        value = withContext(Dispatchers.IO) { runCatching { decodeBounded(file, maxSide)?.asImageBitmap() }.getOrNull() }
    }
    return image
}

/**
 * 背景图片层（PCL 的 `ImgBack`）：铺在主题渐变之上、页面内容之下。
 * 模糊在 Android 12+ 用 RenderEffect；更低版本缩小后再放大近似。
 */
@Composable
internal fun PclBackgroundImage(modifier: Modifier = Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val file = remember(context) { PclPersonalize.bgFile(context) }
    // 不叠加彩色背景：PCL 的 #F5F5F5 纯色底盖住主题渐变（有没有背景图都一样）
    if (!PclPersonalize.bgTint) Box(modifier.fillMaxSize().background(Color(0xFFF5F5F5)))
    val full = rememberPersonalImage(file, PclPersonalize.bgVersion, 2048) ?: return
    val blur = PclPersonalize.bgBlur
    val legacyBlur = Build.VERSION.SDK_INT < 31 && blur > 0f
    val image = remember(full, legacyBlur, blur.toInt()) {
        if (!legacyBlur) full else {
            val factor = (1f + blur / 3f)
            val bmp = full.asAndroidBitmap()
            Bitmap.createScaledBitmap(bmp, (bmp.width / factor).toInt().coerceAtLeast(8),
                (bmp.height / factor).toInt().coerceAtLeast(8), true).asImageBitmap()
        }
    }
    val alpha = PclPersonalize.bgOpacity / 100f
    var m = modifier.fillMaxSize().alpha(alpha)
    if (!legacyBlur && blur > 0f) m = m.blur(blur.dp)
    when (val fill = PclPersonalize.bgFill) {
        PclBgFill.TILE -> {
            val brush = remember(image) { ShaderBrush(ImageShader(image, TileMode.Repeated, TileMode.Repeated)) }
            Box(m.drawBehind { drawRect(brush) })
        }
        else -> Image(
            bitmap = image, contentDescription = null, modifier = m,
            alignment = Alignment.Center,
            filterQuality = if (legacyBlur) FilterQuality.High else FilterQuality.Medium,
            contentScale = when (fill) {
                PclBgFill.CENTER -> ContentScale.None
                PclBgFill.FIT -> ContentScale.Fit
                PclBgFill.STRETCH -> ContentScale.FillBounds
                else -> ContentScale.Crop
            },
        )
    }
}

/** 背景图存在时显示 —— 给设置页判断「清除背景」是否可点。 */
@Composable
internal fun rememberBackgroundExists(): Boolean {
    val context = androidx.compose.ui.platform.LocalContext.current
    var exists by remember { mutableStateOf(false) }
    LaunchedEffect(PclPersonalize.bgVersion) {
        exists = withContext(Dispatchers.IO) { PclPersonalize.bgFile(context).isFile }
    }
    return exists
}
