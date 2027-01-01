/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 资源列表项。
 */

/*
 * PCL2 经典界面
 * `MyResourceItem` 的 Compose 实现（PCL 社区资源列表里的每一项）。
 *
 * 几何完全照抄 `Pages/PageDownload/Resource/MyResourceItem.xaml`：
 *   Grid Height=64
 *   列：7 / 50 / 8 / Auto / 1*
 *   行：1*(约6.2) / 17 / 18 / 16 / 1.1*(约6.8)
 *   · Logo：50×50、圆角 6、十字居中于中间三行（高 51）
 *   · 标题：FontSize 14、ColorBrush1，行 1 底对齐
 *   · 副标题：FontSize 12、ColorBrushGray1、Opacity 0.4，紧跟标题（LabTitleRaw）
 *   · 类别标签：底 #11000000、Padding 3,1、圆角 3、右边距 3，文字 11 号 #868686
 *   · 描述：FontSize 12、ColorBrushGray3，行 2 底对齐（比标签低 0.5）
 *   · 底栏：版本(ColorBrushGray3) / 下载量 / 更新时间 / 来源(后三者 ColorBrushGray4)，
 *          图标高 11 / 10.5 / 11.5 / 11.5，文字 12 号
 * 指向底色来自 `RefreshColor`：空闲 ColorBrush7（Opacity 0）→ 指向 ColorBrushBg1
 * （= ColorBrush7 @ alpha 190）→ 按下 ColorBrush6；圆角 3、边框 1px ColorBrush6。
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package dev.zpcl.nextlab

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.zpcl.nextlab.pcltheme.PclTextStyle
import dev.zpcl.nextlab.pcltheme.pclHairline
import dev.zpcl.nextlab.pcltheme.pclPalette
import java.io.IOException
import java.net.URI
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import java.util.Locale
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

@Composable
internal fun PclCatalogProjectRow(project: CatalogProject, onClick: () -> Unit) {
    PclCatalogProjectRow(project, CatalogCategory.MOD, onClick)
}

@Composable
internal fun PclCatalogProjectRow(project: CatalogProject, category: CatalogCategory, onClick: (() -> Unit)? = null) {
    val context = LocalContext.current
    val mcmod = remember(project.slug, project.source, category) {
        McModCatalog.lookup(context, category, project)
    }
    val displayTitle = remember(project.title, mcmod) {
        mcmod?.displayTitle?.takeIf { it.isNotBlank() } ?: project.title.take(160)
    }
    val displaySubtitle = remember(project.title, mcmod) {
        mcmod?.let { project.title.take(120).takeIf { raw -> !it.displayTitle.contains(raw, ignoreCase = true) } }
    }
    val versionLabel = remember(project.gameVersions, project.loaders) {
        val versions = project.gameVersions.take(2).joinToString("、") + if (project.gameVersions.size > 2) "…" else ""
        listOf(project.loaders.joinToString(" / "), versions).filter(String::isNotBlank).joinToString(" · ")
    }
    val updateLabel = remember(project.updatedAt) { resourceUpdateLabel(project.updatedAt) }
    val downloadLabel = remember(project.downloads) {
        when {
            project.downloads > 100_000_000 -> String.format(Locale.ROOT, "%.2f 亿", project.downloads / 100_000_000.0)
            project.downloads > 100_000 -> "${project.downloads / 10_000} 万"
            else -> project.downloads.toString()
        }
    }
    PclResourceItem(
        title = displayTitle.take(160),
        subtitle = displaySubtitle,
        description = project.summary.take(240).replace('\r', ' ').replace('\n', ' '),
        tags = project.tags,
        iconUrl = project.iconUrl,
        rustMod = project.takeIf { category == CatalogCategory.MOD && RustResources.VERSION in it.gameVersions },
        iconFallback = when (category) {
            CatalogCategory.MOD -> PclIcons.instanceMod
            CatalogCategory.MODPACK -> PclIcons.instanceExport
            CatalogCategory.WORLD -> PclIcons.dlGame
            CatalogCategory.RESOURCE_PACK -> PclIcons.dlResourcePack
            CatalogCategory.SHADER -> PclIcons.dlShader
        },
        versionText = versionLabel,
        downloadText = downloadLabel,
        updateText = updateLabel,
        sourceText = if (RustResources.VERSION in project.gameVersions) "Sunrise" else if (project.source == CatalogSource.CURSEFORGE_MIRROR) "CurseForge" else "Modrinth",
        onClick = onClick,
    )
}

private fun resourceUpdateLabel(value: String?): String? {
    if (value == null) return null
    val date = try { OffsetDateTime.parse(value) } catch (_: DateTimeParseException) { return null }
    val age = Duration.between(date.toInstant(), Instant.now())
    return when {
        age.isNegative -> date.toLocalDate().toString()
        age.toMinutes() < 1 -> "刚刚"
        age.toHours() < 1 -> "${age.toMinutes()} 分钟前"
        age.toDays() < 1 -> "${age.toHours()} 小时前"
        age.toDays() < 30 -> "${age.toDays()} 天前"
        age.toDays() < 365 -> "${age.toDays() / 30} 个月前"
        else -> "${age.toDays() / 365} 年前"
    }
}

/** PCL 社区资源列表项，保留原版三行布局和底栏。 */
@Composable
private fun PclResourceItem(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    description: String = "",
    tags: List<String> = emptyList(),
    iconUrl: String? = null,
    rustMod: CatalogProject?,
    iconFallback: ImageVector,
    versionText: String? = null,
    downloadText: String? = null,
    updateText: String? = null,
    sourceText: String? = null,
    maxTags: Int = 3,
    onClick: (() -> Unit)? = null,
) {
    val p = pclPalette
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.pclHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()

    // MyResourceItem.RefreshColor：指向时换成 ColorBrushBg1，按下换成 ColorBrush6。
    val active = hovered || pressed
    val background by animateColorAsState(
        targetValue = when {
            pressed -> p.color6
            active -> p.color7.copy(alpha = 190f / 255f)
            else -> p.color7.copy(alpha = 0f)
        },
        animationSpec = tween(120),
        label = "pclResourceItemBg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (active) p.color6 else p.color6.copy(alpha = 0f),
        animationSpec = tween(120),
        label = "pclResourceItemBorder",
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(3.dp))
            .background(background)
            .border(pclHairline(), borderColor, RoundedCornerShape(3.dp))
            .then(
                if (onClick != null) {
                    Modifier.clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
                } else {
                    Modifier
                },
            ),
    ) {
        // PCL 的行高是 64；系统字号调大时让内容自然长高，不裁掉底栏。
        Row(modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.width(7.dp))

            // 图标列：宽 50，Logo 50×50 圆角 6，垂直居中。
            PclResourceIcon(iconUrl, iconFallback, rustMod)

            Spacer(Modifier.width(8.dp))

            // 行 1/2/3：上下各留出 1* 与 1.1* 的空行（约 6.2 / 6.8）。
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(top = 7.dp, bottom = 8.dp, end = 3.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    // 合并 LabTitle 与 LabTitleRaw，使省略号自然作用在整行。
                    text = if (subtitle.isNullOrBlank()) {
                        AnnotatedString(title)
                    } else {
                        buildAnnotatedString {
                            append(title)
                            withStyle(SpanStyle(fontSize = 12.sp, color = p.gray1.copy(alpha = 0.4f))) {
                                append("  |  ")
                                append(subtitle)
                            }
                        }
                    },
                    style = PclTextStyle.base(p).copy(fontSize = 14.sp, lineHeight = PclTextStyle.lineHeight(14), color = p.color1),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )

                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
                    val compact = maxWidth < 260.dp * fontScale
                    val tagCount = when {
                        maxWidth < 125.dp * fontScale -> 1
                        compact -> 2
                        else -> maxTags
                    }.coerceAtMost(maxTags)
                    val infoGap = if (compact) 4.dp else 10.dp
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            tags.take(tagCount).forEach { tag -> PclResourceTag(tag) }
                            Text(
                                text = description,
                                style = PclTextStyle.base(p).copy(fontSize = 12.sp, lineHeight = PclTextStyle.lineHeight(12), color = p.gray3),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val infoWidth = if (compact) Modifier.weight(1f) else Modifier
                            if (!versionText.isNullOrBlank()) {
                                PclResourceInfo(
                                    icon = PclResourceIcons.resourceVersion,
                                    iconHeight = 11.dp,
                                    text = versionText,
                                    color = p.gray3,
                                    modifier = Modifier.weight(if (compact) 1.35f else 1f),
                                )
                            } else if (!compact) {
                                Spacer(Modifier.weight(1f))
                            }
                            if (!downloadText.isNullOrBlank()) {
                                Spacer(Modifier.width(infoGap))
                                PclResourceInfo(
                                    icon = PclResourceIcons.resourceDownload,
                                    iconHeight = 10.5.dp,
                                    text = downloadText,
                                    color = p.gray4,
                                    modifier = infoWidth,
                                )
                            }
                            if (!updateText.isNullOrBlank()) {
                                Spacer(Modifier.width(infoGap))
                                PclResourceInfo(
                                    icon = PclResourceIcons.resourceTime,
                                    iconHeight = 11.5.dp,
                                    text = updateText,
                                    color = p.gray4,
                                    modifier = infoWidth,
                                )
                            }
                            if (!sourceText.isNullOrBlank()) {
                                Spacer(Modifier.width(infoGap))
                                PclResourceInfo(
                                    icon = PclResourceIcons.resourceSource,
                                    iconHeight = 11.5.dp,
                                    text = sourceText,
                                    color = p.gray4,
                                    modifier = infoWidth,
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.width(4.dp))
        }
    }
}

/** 50×50、圆角 6 的项目图标；没有可用图片时退回经典图标。 */
@Composable
internal fun PclResourceIcon(iconUrl: String?, iconFallback: ImageVector, rustMod: CatalogProject?, archive: java.io.File? = null, side: Dp = 50.dp) {
    val image = remember(iconUrl, rustMod, archive) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(iconUrl, rustMod, archive) {
        if (archive != null) image.value = CatalogThumbnails.local(archive)
        if (image.value != null) return@LaunchedEffect
        val original = iconUrl?.let { CatalogThumbnails.load(it) }
        image.value = original ?: rustMod?.let { RustModCovers.lookup(it) }?.let { CatalogThumbnails.load(it) }
    }
    Box(
        modifier = Modifier.size(side).clip(RoundedCornerShape(6.dp)),
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = image.value
        if (bitmap != null) {
            Image(bitmap, contentDescription = null, modifier = Modifier.matchParentSize(), contentScale = ContentScale.Fit)
        } else {
            Icon(
                imageVector = iconFallback,
                contentDescription = null,
                tint = pclPalette.gray2,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

/** 类别标签：底 #11000000、Padding 3,1、圆角 3、右边距 3、文字 11 号 #868686。 */
@Composable
private fun PclResourceTag(text: String) {
    Box(
        modifier = Modifier
            .padding(end = 3.dp)
            .widthIn(max = 60.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(Color(0x11000000))
            .padding(horizontal = 3.dp, vertical = 1.dp),
    ) {
        Text(
            text = text,
            style = PclTextStyle.base(pclPalette).copy(fontSize = 11.sp, lineHeight = PclTextStyle.lineHeight(11), color = Color(0xFF868686)),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 底栏的一项：小图标 + 12 号文字（图标与文字间距 4/5）。 */
@Composable
private fun PclResourceInfo(
    icon: ImageVector,
    iconHeight: Dp,
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = color,
            modifier = Modifier.height(iconHeight).width(iconHeight),
        )
        Text(
            text = text,
            style = PclTextStyle.base(pclPalette).copy(fontSize = 12.sp, lineHeight = PclTextStyle.lineHeight(12), color = color),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 5.dp),
        )
    }
}

internal object CatalogThumbnails {
    private const val maxResponseBytes = 256 * 1024
    private const val maxOriginalSide = 2048
    private const val maxDecodedSide = 160
    private const val socketTimeoutMs = 4_000
    private const val bodyTimeoutNanos = 8_000_000_000L
    private val io = Dispatchers.IO.limitedParallelism(3)
    private val rasterTypes = setOf("image/png", "image/jpeg", "image/webp", "image/gif")
    private val cache = object : LruCache<String, Bitmap>(2 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    suspend fun world(directory: java.io.File): ImageBitmap? = runInterruptible(io) {
        val file = java.io.File(directory, "icon.png")
        try {
            val length = file.length()
            if (!file.isFile || length !in 1L..2_097_152L) return@runInterruptible null
            val bytes = ByteArray(length.toInt())
            java.io.DataInputStream(file.inputStream()).use { it.readFully(bytes) }
            decode(bytes, bytes.size)?.asImageBitmap()
        } catch (_: java.io.IOException) { null }
        catch (_: SecurityException) { null }
    }

    private fun readPackIcon(stream: java.io.InputStream, length: Long): ImageBitmap? {
        if (length !in 1L..2_097_152L) return null
        val bytes = ByteArray(length.toInt())
        java.io.DataInputStream(stream).readFully(bytes)
        return decode(bytes, bytes.size)?.asImageBitmap()
    }

    suspend fun local(file: java.io.File): ImageBitmap? = runInterruptible(io) {
        try {
            if (file.parentFile?.name == "resourcepacks") {
                if (file.isDirectory) {
                    val icon = java.io.File(file, "pack.png")
                    if (!icon.isFile || java.nio.file.Files.isSymbolicLink(icon.toPath())) return@runInterruptible null
                    return@runInterruptible icon.inputStream().use { stream -> readPackIcon(stream, icon.length()) }
                }
                return@runInterruptible java.util.zip.ZipFile(file).use { zip ->
                    val icon = zip.getEntry("pack.png") ?: return@runInterruptible null
                    zip.getInputStream(icon).use { stream -> readPackIcon(stream, icon.size) }
                }
            }
            java.util.zip.ZipFile(file).use { zip ->
                fun readEntry(path: String): ByteArray? {
                    val entry = zip.getEntry(path) ?: return null
                    if (entry.size !in 1L..maxResponseBytes.toLong()) return null
                    val bytes = ByteArray(entry.size.toInt())
                    java.io.DataInputStream(zip.getInputStream(entry)).use { it.readFully(bytes) }
                    return bytes
                }
                val fabric = readEntry("fabric.mod.json")?.let { org.json.JSONObject(String(it, Charsets.UTF_8)).opt("icon") }
                val logo = when (fabric) {
                    is String -> fabric
                    is org.json.JSONObject -> fabric.optString(fabric.keys().asSequence().minByOrNull {
                        kotlin.math.abs((it.toIntOrNull() ?: 0).toLong() - 96)
                    } ?: "")
                    else -> listOf("META-INF/neoforge.mods.toml", "META-INF/mods.toml", "sunrise-mod.toml")
                        .firstNotNullOfOrNull { readEntry(it) }?.let {
                            Regex("""(?m)^\s*(?:logoFile|icon)\s*=\s*["']([^"']+)""").find(String(it, Charsets.UTF_8))?.groupValues?.get(1)
                        }
                }
                listOfNotNull(logo, "icon.png", "logo.png", "pack.png").firstNotNullOfOrNull { path ->
                    readEntry(path)?.let { decode(it, it.size)?.asImageBitmap() }
                }
            }
        } catch (_: IOException) { null }
        catch (_: org.json.JSONException) { null }
        catch (_: IllegalArgumentException) { null }
    }

    suspend fun load(raw: String): ImageBitmap? {
        val uri = catalogIconUri(raw) ?: RustResources.iconUri(raw) ?: return null
        return runInterruptible(io) {
            val key = uri.toASCIIString()
            val bitmap = cache.get(key)
                ?: fetchWithMcimFallback(uri)?.also { cache.put(key, it) }
            bitmap?.asImageBitmap()
        }
    }

    private fun fetchWithMcimFallback(uri: URI): Bitmap? {
        fetch(uri)?.let { return it }
        val mirrored = mcimMirrorIconUri(uri) ?: return null
        return fetch(mirrored)
    }

    private fun mcimMirrorIconUri(uri: URI): URI? {
        if (uri.host != "cdn.modrinth.com" && uri.host != "edge.forgecdn.net") return null
        val path = uri.rawPath ?: return null
        return catalogIconUri("https://mod.mcimirror.top$path")
    }

    private fun fetch(uri: URI): Bitmap? = try {
        read(uri)
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun read(uri: URI): Bitmap? {
        val connection = uri.toURL().openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = socketTimeoutMs
            connection.readTimeout = socketTimeoutMs
            connection.setRequestProperty("Accept", rasterTypes.joinToString(", "))
            connection.setRequestProperty("Accept-Encoding", "identity")
            if (connection.responseCode != 200 || connection.contentLengthLong > maxResponseBytes) return null
            if (connection.contentType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT) !in rasterTypes) return null
            if (connection.contentEncoding?.equals("identity", ignoreCase = true) == false) return null

            // 多留一个字节区分恰好达到上限与超限；不信任 Content-Length。
            val bytes = ByteArray(maxResponseBytes + 1)
            var size = 0
            val started = System.nanoTime()
            connection.inputStream.use { input ->
                while (size < bytes.size) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    if (System.nanoTime() - started >= bodyTimeoutNanos) return null
                    val count = input.read(bytes, size, bytes.size - size)
                    if (count == -1) break
                    if (count == 0) return null
                    size += count
                }
            }
            if (size !in 1..maxResponseBytes) return null
            return decode(bytes, size)
        } finally {
            connection.disconnect()
        }
    }

    private fun decode(bytes: ByteArray, size: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, size, bounds)
        if (bounds.outMimeType !in rasterTypes || bounds.outWidth !in 1..maxOriginalSide || bounds.outHeight !in 1..maxOriginalSide) {
            return null
        }
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (longest > maxDecodedSide * sample) sample *= 2
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, size, options) ?: return null
        return if (bitmap.width <= maxDecodedSide && bitmap.height <= maxDecodedSide) bitmap else {
            bitmap.recycle()
            null
        }
    }
}
