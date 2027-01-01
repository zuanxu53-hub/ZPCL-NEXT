/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 下载页的链接与目录页面；在线目录使用本项目自写的只读客户端。
 */

package dev.zpcl.nextlab

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import dev.zpcl.nextlab.pcltheme.PclTextStyle
import dev.zpcl.nextlab.pcltheme.pclHairline
import dev.zpcl.nextlab.pcltheme.pclPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

internal sealed interface DownloadDetail {
    data class Vanilla(val version: OnlineVersion) : DownloadDetail
    data class Resource(val project: CatalogProject, val query: CatalogQuery) : DownloadDetail
}

/** 目录列表只负责打开详情；二级页不嵌在列表的滚动容器内。 */
@Composable
internal fun PclDownloadContent(
    section: Int,
    state: DeskState,
    refreshToken: Int,
    modifier: Modifier = Modifier,
    onOpen: (DownloadDetail) -> Unit,
    rustTarget: Boolean = false,
) {
    key(section) {
        PclPageScroll(modifier, topInset = 10.dp, gap = 0.dp, enterToken = section) {
            when (section) {
                0 -> PclGameVersions(refreshToken) { onOpen(DownloadDetail.Vanilla(it)) }
                1 -> PclStarlingDownload(refreshToken)
                in 2..6 -> {
                    val category = downloadCategories[section - 2]
                    PclCommunityDownload(category, refreshToken, if (rustTarget) RustGame.VERSION else state.activeProfile?.version?.takeUnless { it == RustGame.VERSION }) { project, query ->
                        onOpen(DownloadDetail.Resource(project, query))
                    }
                }
                else -> Unit
            }
        }
    }
}

private val downloadCategories = listOf(CatalogCategory.MOD, CatalogCategory.MODPACK, CatalogCategory.WORLD,
    CatalogCategory.RESOURCE_PACK, CatalogCategory.SHADER)

/** PclSectionPages.PclMcVersionListView：版本号搜索、最新版本、四组折叠卡片。 */
@Composable
private fun PclGameVersions(refreshToken: Int, starling: Boolean = false, onVersion: (OnlineVersion) -> Unit) {
    var keyword by rememberSaveable { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    val result = rememberCatalogLoad(refreshToken, refresh) { if (starling) RustGame.versions else OnlineCatalog.versions() }
    val query = keyword.trim()
    when (result) {
        CatalogLoad.Loading -> CatalogWaitCard("正在获取版本列表…")
        is CatalogLoad.Failed -> PclCard(title = "最新版本", modifier = Modifier.fillMaxWidth()) {
            PclText("版本列表获取失败：${result.message}", color = pclPalette.redDark)
            Spacer(Modifier.height(10.dp))
            PclButton("重试", onClick = { refresh++ })
        }
        is CatalogLoad.Ready -> {
            val manifest = result.value
            val grouped = remember(manifest) { manifest.versions.groupBy { it.displayKind() } }
            val pinned = remember(manifest) {
                listOf(manifest.release to "最新正式版，", manifest.snapshot to "最新预览版，")
                    .distinctBy { it.first }.mapNotNull { (id, prefix) -> manifest.versions.find { it.id == id }?.let { it to prefix } }
            }
            PclDownloadSearchBox(keyword, Modifier.fillMaxWidth().padding(bottom = 15.dp), if (starling) "搜索 Starling 版本号，例如 26.3" else "搜索版本号，例如 1.20.1") {
                keyword = it.take(80)
            }
            if (query.isNotEmpty()) {
                val matches = remember(query, manifest) {
                    (pinned.map { it.first } + manifest.versions).distinctBy { it.id }.filter { it.id.contains(query, ignoreCase = true) }
                }
                PclCard(title = "搜索结果 (${matches.size})", modifier = Modifier.fillMaxWidth().padding(bottom = 15.dp),
                    contentPadding = versionStackPadding) {
                    if (matches.isEmpty()) PclText("没有版本号包含「$query」的版本。", color = pclPalette.gray2)
                    key(query) { PclVersionRows(matches, onVersion) }
                }
            } else {
                PclCard(title = "最新版本", modifier = Modifier.fillMaxWidth().padding(top = 15.dp, bottom = 15.dp),
                    contentPadding = versionStackPadding) {
                    pinned.forEach { (version, prefix) -> PclMcVersionRow(version, prefix) { onVersion(version) } }
                }
                for ((kind, title) in versionSections.filter { !starling || it.first in grouped }) key(kind) {
                    val versions = grouped[kind].orEmpty()
                    val collapsed = remember { mutableStateOf(true) }
                    var rendered by remember(versions) { mutableIntStateOf(minOf(20, versions.size)) }
                    LaunchedEffect(versions, collapsed.value) {
                        if (!collapsed.value) {
                            delay(310)
                            while (rendered < versions.size) {
                                withFrameNanos { }
                                rendered = minOf(rendered + 20, versions.size)
                            }
                        }
                    }
                    PclCard(title = "$title (${versions.size})", modifier = Modifier.fillMaxWidth().padding(bottom = 15.dp),
                        collapsible = true, initiallyCollapsed = true, swapLogoRight = true, contentPadding = versionStackPadding,
                        collapsedState = collapsed, onToggle = { if (!it) rendered = minOf(20, versions.size) }) {
                        val painter = painterResource(versionLogo(kind))
                        for (i in 0 until rendered) {
                            val version = versions[i]
                            key(version.id) { PclMcVersionRow(version, logo = painter) { onVersion(version) } }
                        }
                    }
                }
            }
        }
    }
}

private val versionStackPadding = PaddingValues(start = 20.dp, top = 40.dp, end = 18.dp, bottom = 18.dp)
private val versionSections = listOf(VersionKind.RELEASE to "正式版", VersionKind.SNAPSHOT to "预览版",
    VersionKind.LEGACY to "远古版", VersionKind.APRIL_FOOLS to "愚人节版")
private val versionDateFormat = DateTimeFormatter.ofPattern("yyyy/M/d HH:mm", Locale.SIMPLIFIED_CHINESE)

private fun OnlineVersion.displayKind(): VersionKind = when {
    kind == VersionKind.OTHER -> VersionKind.LEGACY
    kind == VersionKind.SNAPSHOT && id.startsWith("1.") && listOf("combat", "rc", "experimental", "pre")
        .none { id.contains(it, ignoreCase = true) } -> VersionKind.RELEASE
    else -> kind
}

private fun pclReleaseText(version: OnlineVersion): String {
    val local = runCatching { OffsetDateTime.parse(version.releaseTime).atZoneSameInstant(ZoneId.systemDefault()).format(versionDateFormat) }
        .getOrElse { version.releaseTime.substringBefore('T') }
    return "发布于$local"
}

@Composable
private fun PclVersionRows(versions: List<OnlineVersion>, onPick: (OnlineVersion) -> Unit) {
    // Keep very large version groups cheap to expand in the existing vertically scrolling page.
    var rendered by remember(versions) { mutableIntStateOf(36) }
    versions.take(rendered).forEach { version -> key(version.id) { PclMcVersionRow(version) { onPick(version) } } }
    if (versions.size > rendered) PclButton("显示更多版本", onClick = { rendered += 36 })
}

/** Classic 42dp McDownloadListItem: 38dp art column, original 31×32dp bitmap area. */
@Composable
private fun PclMcVersionRow(version: OnlineVersion, prefix: String = "", logo: Painter? = null, onPick: () -> Unit) {
    val p = pclPalette
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.pclHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val fill by animateColorAsState(when {
        pressed -> p.color6
        hovered -> p.color7.copy(alpha = 190f / 255f)
        else -> p.color7.copy(alpha = 0f)
    }, tween(120), label = "versionRowFill")
    val shape = RoundedCornerShape(3.dp)
    val painter = logo ?: painterResource(versionLogo(version.displayKind()))
    Row(Modifier.fillMaxWidth().heightIn(min = 42.dp).clip(shape).background(fill)
        .border(pclHairline(), if (hovered || pressed) p.color6 else Color.Transparent, shape)
        .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onPick)
        .padding(start = 4.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(38.dp, 42.dp).padding(start = 4.dp, top = 5.dp, end = 3.dp, bottom = 5.dp)) {
            Image(painter, contentDescription = null, modifier = Modifier.size(31.dp, 32.dp), contentScale = ContentScale.FillBounds)
        }
        Column(Modifier.weight(1f).padding(start = 4.dp, bottom = 2.dp)) {
            Text(version.id, style = PclTextStyle.listTitle(p), maxLines = 1, overflow = TextOverflow.Ellipsis)
            val info = remember(version, prefix) { prefix + pclReleaseText(version) }
            Text(info, Modifier.padding(top = 1.dp), style = PclTextStyle.listInfo(p), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun versionLogo(kind: VersionKind): Int = when (kind) {
    VersionKind.RELEASE -> R.drawable.pcl_block_grass
    VersionKind.SNAPSHOT -> R.drawable.pcl_block_command_block
    VersionKind.APRIL_FOOLS -> R.drawable.pcl_block_gold_block
    else -> R.drawable.pcl_block_cobblestone
}

/** Classic loading card; downloads and engine feedback share the same pickaxe animation. */
@Composable
private fun CatalogWaitCard(text: String) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 50.dp), contentAlignment = Alignment.Center) {
        PclCard(contentPadding = PaddingValues(0.dp)) {
            Column(Modifier.padding(start = 20.dp, top = 20.dp, end = 20.dp, bottom = 17.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                PclLoadingPickaxe()
                Spacer(Modifier.height(10.dp))
                PclText(text, fontSize = 16, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
    }
}

private sealed interface CatalogLoad<out T> {
    data object Loading : CatalogLoad<Nothing>
    data class Ready<T>(val value: T) : CatalogLoad<T>
    data class Failed(val message: String) : CatalogLoad<Nothing>
}

@Composable
private fun <T> rememberCatalogLoad(vararg keys: Any?, load: suspend () -> T): CatalogLoad<T> {
    val result = remember(*keys) { mutableStateOf<CatalogLoad<T>>(CatalogLoad.Loading) }
    LaunchedEffect(result) {
        result.value = try {
            CatalogLoad.Ready(load())
        } catch (e: CancellationException) {
            throw e
        } catch (e: OnlineCatalogException) {
            CatalogLoad.Failed(e.message ?: "读取目录失败。")
        }
    }
    return result.value
}

/** 保留经典搜索和成对筛选布局；切换目录时不会把上一分类的响应写进当前页面。 */
@Composable
private fun PclCommunityDownload(category: CatalogCategory, refreshToken: Int, activeVersion: String?,
    onProject: (CatalogProject, CatalogQuery) -> Unit) {
    // 「来源」与 ZPCL 一致：全部 / Modrinth / CurseForge；全部 = 各平台各搜一页再合并。
    // Modrinth 没有存档分类，所以存档页只剩「全部」与 CurseForge。
    val context = LocalContext.current
    val sysSetup = SystemSetup.ensureLoaded(context)
    val platforms = remember(category) {
        if (category == CatalogCategory.WORLD) listOf(ResourcePlatform.CURSEFORGE) else ResourcePlatform.entries
    }
    val defaultPlatform = sysSetup.searchPlatformFor(category)
    val defaultMirror = sysSetup.assetPlatformSource.toResourceMirror()
    var platform by rememberSaveable(category, defaultPlatform) { mutableStateOf<ResourcePlatform?>(defaultPlatform) }
    var mirror by rememberSaveable(defaultMirror) { mutableStateOf(defaultMirror) }
    var keyword by rememberSaveable { mutableStateOf("") }
    var submittedKeyword by rememberSaveable { mutableStateOf("") }
    var version by rememberSaveable(category) { mutableStateOf(if (activeVersion == RustGame.VERSION) RustResources.VERSION else "") }
    var versionInput by rememberSaveable { mutableStateOf(false) }
    var sort by rememberSaveable { mutableStateOf(CatalogSort.RELEVANCE) }
    var loader by rememberSaveable { mutableStateOf<CatalogLoader?>(null) }
    /** 标签按显示名保存（各平台的分类编号不同），发请求时再换成该平台自己的编号。 */
    var tag by rememberSaveable { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    val effectiveKeyword = remember(submittedKeyword, category) {
        if (submittedKeyword.isNotBlank() && McModCatalog.containsChinese(submittedKeyword) &&
            (category == CatalogCategory.MOD || category == CatalogCategory.MODPACK)
        ) {
            McModCatalog.indexFor(context, category).searchEnglishKeywords(submittedKeyword, limit = 1)
                .firstOrNull() ?: submittedKeyword
        } else {
            submittedKeyword
        }
    }
    val supportsRust = category == CatalogCategory.MOD || category == CatalogCategory.SHADER
    val rust = supportsRust && version == RustResources.VERSION
    val loaderRelevant = category == CatalogCategory.MOD || category == CatalogCategory.MODPACK
    val targets = platform?.let { listOf(it) } ?: platforms
    val queries = remember(category, targets, mirror, effectiveKeyword, submittedKeyword, version, sort, loader, tag) {
        if (rust) listOf(CatalogQuery(category, CatalogSource.MODRINTH, submittedKeyword, version, sort) to true)
        else targets.mapNotNull { target ->
            val cf = target == ResourcePlatform.CURSEFORGE
            val tagId = if (tag.isEmpty()) "" else catalogTags(category, cf).entries.firstOrNull { it.value == tag }?.key
                ?: return@mapNotNull null          // 该平台没有这个标签：「全部」时跳过它
            val source = when {
                cf -> CatalogSource.CURSEFORGE_MIRROR   // 官方 CurseForge 需要 API Key，本版本没有内置
                mirror == ResourceMirror.MCIM -> CatalogSource.MODRINTH_MIRROR
                else -> CatalogSource.MODRINTH
            }
            // CurseForge 按加载器筛选必须带游戏版本，未选版本时这一路不按加载器过滤
            val ld = loader.takeIf { loaderRelevant && !(cf && version.isBlank()) }
            CatalogQuery(category, source, effectiveKeyword, version, sort, ld, tagId) to
                (source == CatalogSource.MODRINTH && mirror == ResourceMirror.AUTO)
        }
    }
    var offsets by rememberSaveable(queries.map { it.first }) { mutableStateOf(listOf(0)) }
    val offset = offsets.last()
    val result = rememberCatalogLoad(queries, offset, refreshToken, refresh) {
        if (rust && category == CatalogCategory.MOD) RustResources.mods(queries.first().first, offset)
        else if (rust) OnlineCatalog.searchMany(listOf(queries.first().first.copy(gameVersion = "") to true), offset)
        else if (queries.isEmpty()) CatalogPage(emptyList(), 0, null) else OnlineCatalog.searchMany(queries, offset)
    }
    val focus = LocalFocusManager.current
    val submit: () -> Unit = {
        focus.clearFocus()
        submittedKeyword = keyword.trim()
        offsets = listOf(0)
        refresh++
    }
    val tags = remember(category, targets) {
        (listOf("") + targets.flatMap { catalogTags(category, it == ResourcePlatform.CURSEFORGE).values.drop(1) }).distinct()
    }
    val versions = remember(activeVersion, version, supportsRust) {
        (listOf("") + listOfNotNull(RustResources.VERSION.takeIf { supportsRust }) + listOfNotNull(activeVersion?.takeIf(plainGameVersion::matches)) + commonGameVersions +
            listOf(version, CUSTOM_VERSION)).distinct()
    }
    PclCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(start = 20.dp, top = 16.dp, end = 20.dp, bottom = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PclDownloadSearchBox(keyword, Modifier.weight(1f), "搜索${category.label}", onSearch = submit) { keyword = it.take(80) }
            Spacer(Modifier.width(12.dp))
            PclButton("搜索", colorState = PclColorState.Highlight, onClick = submit)
            Spacer(Modifier.width(8.dp))
            PclDownloadRefreshIcon("刷新${category.label}列表") { refresh++ }
        }
        Spacer(Modifier.height(12.dp))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val sideBySide = maxWidth >= 268.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!rust) CatalogFilterPair(sideBySide,
                    { area -> CatalogChoice("来源", platform, listOf<ResourcePlatform?>(null) + platforms, { it?.label ?: "全部" }, area) {
                        platform = it; if (tag !in tags) tag = ""
                    } },
                    { area -> CatalogChoice("标签", tag, tags, { it.ifEmpty { "全部" } }, area) { tag = it } })
                CatalogFilterPair(sideBySide,
                    { area -> CatalogChoice("排序方式", sort, CatalogSort.entries, {
                        if (it == CatalogSort.RELEVANCE) "默认" else it.label
                    }, area) { sort = it } },
                    { area -> CatalogChoice("版本", version, versions, { it.ifEmpty { "任意" } }, area) {
                        if (it == CUSTOM_VERSION) versionInput = true else version = it
                    } })
                if (rust) PclText(if (category == CatalogCategory.MOD)
                    "Sunrise 模组目录 · 内容模组可直接安装，原生模组下载后还需编译。"
                    else "Modrinth 光影 ZIP · 下载至 Rust 版，部分光影可能不兼容。",
                    color = pclPalette.gray2, fontSize = 12)
                else CatalogFilterPair(sideBySide,
                    { area -> CatalogChoice("加载器", loader.takeIf { loaderRelevant },
                        if (loaderRelevant) listOf(null) + CatalogLoader.entries else listOf(null),
                        { it?.label ?: "任意" }, area) { loader = it } },
                    { area -> CatalogChoice("镜像源", mirror, ResourceMirror.entries, { it.displayLabel() }, area) {
                        mirror = it; refresh++
                    } })
                val hasCf = !rust && ResourcePlatform.CURSEFORGE in targets
                if (hasCf && loaderRelevant && loader != null && version.isBlank()) {
                    PclText("CurseForge 需要先选择游戏版本才能按加载器筛选，当前 CurseForge 结果未按加载器过滤。",
                        color = pclPalette.gray2, fontSize = 12)
                }
                if (hasCf && mirror == ResourceMirror.OFFICIAL) {
                    PclHint("官方 CurseForge 需要 API Key，本版本没有内置；CurseForge 结果仍通过 MCIM 镜像获取。",
                        theme = PclHintTheme.Yellow)
                }
            }
        }
    }
    Spacer(Modifier.height(15.dp))
    when (result) {
        CatalogLoad.Loading -> CatalogWaitCard("正在获取${category.label}列表…")
        is CatalogLoad.Failed -> PclCard(modifier = Modifier.fillMaxWidth()) {
            PclText(result.message, color = pclPalette.redDark)
            Spacer(Modifier.height(10.dp))
            PclButton("重试", onClick = { refresh++ })
        }
        is CatalogLoad.Ready -> {
            val page = result.value
            PclCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(12.dp)) {
                if (page.projects.isEmpty()) PclText("没有找到匹配的项目。", color = pclPalette.gray2)
                if (page.projects.isEmpty() && queries.isEmpty()) PclText("所选标签在当前来源中不存在。", color = pclPalette.gray2)
                page.projects.forEach { project -> key(project.source, project.id) {
                    val q = queries.firstOrNull { it.first.source == project.source }?.first
                        ?: queries.firstOrNull()?.first?.copy(source = project.source)
                        ?: CatalogQuery(category, project.source, effectiveKeyword, version, sort, null, "")
                    PclCatalogProjectRow(project, category = category) {
                        val mod = page.rustMods[project.id]
                        if (mod == null) onProject(project, q)
                        else PclMsgBox.Builder(context).setTitle(mod.file.displayName ?: project.title)
                            .setMessage(if (mod.native) "下载到 Rust 版？此原生模组只提供源码包，需另行编译，当前版本可能不兼容。"
                                else "下载内容模组并在 Rust 版中启用？")
                            .setNegativeButton("取消", null).setPositiveButton("下载") { _, _ ->
                                runCatching {
                                    val home = RustGame.home(context)
                                    check(RustGame.readyMarker(home).isFile) { "请先下载 Minecraft 26.3 · Rust。" }
                                    FileDownloads.start(context, mod.file, category, home, RustGame.DISPLAY_NAME, mod)
                                }.onFailure {
                                    PclMsgBox.Builder(context).setTitle("无法下载").setMessage(it.message.orEmpty())
                                        .setPositiveButton("确定", null).show()
                                }
                            }.show()
                    }
                } }
                page.notice?.let { PclText(it, Modifier.padding(top = 8.dp), color = pclPalette.gray2, fontSize = 12) }
            }
            if (offsets.size > 1 || page.nextOffset != null) {
                Spacer(Modifier.height(15.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically) {
                    PclButton("上一页", enabled = offsets.size > 1, onClick = { offsets = offsets.dropLast(1) })
                    PclText("第 ${offsets.size} 页")
                    PclButton("下一页", enabled = page.nextOffset != null, onClick = {
                        page.nextOffset?.let { offsets = offsets + it }
                    })
                }
            }
        }
    }
    Spacer(Modifier.height(15.dp))
    if (versionInput) CatalogVersionDialog(version, onDismiss = { versionInput = false }) {
        version = it
        versionInput = false
    }
}

internal enum class ResourcePlatform(val label: String) { MODRINTH("Modrinth"), CURSEFORGE("CurseForge") }

/** 镜像源下拉（短标签与 ZPCL 搜索卡片一致）：自动 / 官方 / MCIM 镜像。 */
internal enum class ResourceMirror { AUTO, OFFICIAL, MCIM;
    fun displayLabel(): String = when (this) {
        AUTO -> "自动"
        OFFICIAL -> "官方"
        MCIM -> "MCIM 镜像"
    }
}
private const val CUSTOM_VERSION = "自定义版本…"
private val commonGameVersions = listOf("26.1", "1.21.11", "1.21.8", "1.21.4", "1.21.1", "1.20.1",
    "1.19.2", "1.18.2", "1.16.5", "1.12.2", "1.7.10")
private val plainGameVersion = Regex("""^(\d+(\.\d+)+|\d{2}w\d{2}[a-z]|\d+(\.\d+)+-(pre|rc)\d+)$""")
private val customVersionPattern = Regex("[A-Za-z0-9_. ∞-]{1,64}")

@Composable
private fun CatalogVersionDialog(initial: String, onDismiss: () -> Unit, onApply: (String) -> Unit) {
    var draft by rememberSaveable { mutableStateOf(initial) }
    val version = draft.trim()
    val valid = version.isEmpty() || customVersionPattern.matches(version)
    val apply = { if (valid) onApply(version) }
    val density = LocalDensity.current
    Dialog(onDismissRequest = onDismiss) {
        CompositionLocalProvider(LocalDensity provides density) {
        PclCard(title = "自定义版本", modifier = Modifier.fillMaxWidth()) {
            PclDownloadSearchBox(draft, Modifier.fillMaxWidth(), "游戏版本号（例如 1.21.1）", onSearch = apply) {
                draft = it.take(64)
            }
            if (!valid) PclText("请输入有效的游戏版本号。", color = pclPalette.redDark)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PclButton("确定", enabled = valid, colorState = PclColorState.Highlight, onClick = apply)
                PclButton("取消", onClick = onDismiss)
            }
        }
        }
    }
}

private fun catalogTags(category: CatalogCategory, curseForge: Boolean): Map<String, String> {
    val tags = if (curseForge) when (category) {
        CatalogCategory.MOD -> listOf("406" to "世界生成", "412" to "科技", "422" to "冒险", "6814" to "优化", "436" to "食物")
        CatalogCategory.MODPACK -> listOf("4483" to "战斗", "4478" to "任务", "4484" to "多人")
        CatalogCategory.WORLD -> listOf("248" to "生存", "253" to "冒险", "249" to "创造作品",
            "250" to "小游戏", "4464" to "模组世界", "251" to "跑酷", "252" to "解谜")
        CatalogCategory.RESOURCE_PACK -> listOf("393" to "16x")
        CatalogCategory.SHADER -> listOf("6554" to "幻想", "6553" to "写实", "6555" to "类原版")
    } else when (category) {
        CatalogCategory.MOD -> listOf("adventure" to "冒险", "technology" to "科技", "optimization" to "优化", "worldgen" to "世界生成")
        CatalogCategory.MODPACK -> listOf("adventure" to "冒险", "technology" to "科技", "optimization" to "优化")
        CatalogCategory.RESOURCE_PACK -> listOf("16x" to "16x", "32x" to "32x", "utility" to "实用")
        CatalogCategory.SHADER -> listOf("fantasy" to "幻想", "realistic" to "写实", "vanilla-like" to "类原版")
        CatalogCategory.WORLD -> emptyList()
    }
    return (listOf("" to "全部") + tags).toMap()
}

@Composable
private fun CatalogFilterPair(sideBySide: Boolean, first: @Composable (Modifier) -> Unit, second: @Composable (Modifier) -> Unit) {
    if (sideBySide) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            first(Modifier.weight(1f)); second(Modifier.weight(1f))
        }
    } else {
        first(Modifier.fillMaxWidth()); second(Modifier.fillMaxWidth())
    }
}

@Composable
private fun <T> CatalogChoice(label: String, value: T, options: List<T>, title: (T) -> String,
    modifier: Modifier, select: (T) -> Unit) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        PclText(label, Modifier.width(56.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)))
        PclDownloadComboBox(value, options, title, Modifier.weight(1f).semantics { contentDescription = label },
            onSelect = select)
    }
}



@Composable
private fun PclStarlingDownload(refreshToken: Int) {
    val context = LocalContext.current
    PclGameVersions(refreshToken, starling = true) {
        if (RustInstallSession.active != null) {
            PclToastHost.push("任务正在进行，请点击右下角的下载按钮查看进度。", PclToastTheme.Blue)
        } else RustInstallSession.start(context)
    }
}
