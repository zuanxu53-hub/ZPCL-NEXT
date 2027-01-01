/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 资源详情页。
 */

package dev.zpcl.nextlab

import android.content.ClipData
import android.content.ClipboardManager
import java.time.OffsetDateTime
import java.io.IOException
import java.util.Locale
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.zpcl.nextlab.pcltheme.PclDimens
import dev.zpcl.nextlab.pcltheme.PclMotion
import dev.zpcl.nextlab.pcltheme.PclTextStyle
import dev.zpcl.nextlab.pcltheme.pclPalette
import dev.zpcl.nextlab.pcltheme.rememberPclPageEnter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 五类社区资源共用这一页。外壳负责标题和返回，详情页独立滚动。 */
@Composable
internal fun PclResourceDetailPage(project: CatalogProject, query: CatalogQuery, state: DeskState? = null) {
    key(project.source, project.id, query) {
        val context = LocalContext.current
        val rust = query.category == CatalogCategory.SHADER && query.gameVersion == RustResources.VERSION
        // 点文件 → 选择要下载到的版本 → 进入下载管理。
        var pendingFile by remember { mutableStateOf<CatalogFile?>(null) }
        pendingFile?.let { file ->
            if (query.category != CatalogCategory.MODPACK) PclDownloadTargetDialog(file, query.category, state, onDismiss = { pendingFile = null }) { profile ->
                pendingFile = null
                val desk = state ?: return@PclDownloadTargetDialog
                val message = runCatching {
                    FileDownloads.start(context, file, query.category, versionGameDir(context, desk, profile), profile.name)
                }.exceptionOrNull()?.message
                if (message != null) PclMsgBox.Builder(context).setTitle("无法下载")
                    .setMessage(message).setPositiveButton("确定", null).show()
            }
        }
        val onFile: (CatalogFile) -> Unit = { file ->
            when {
                FileDownloads.folderOf(query.category) == null && query.category != CatalogCategory.MODPACK -> PclMsgBox.Builder(context).setTitle("无法安装")
                    .setMessage("此资源类型暂不支持安装。").setPositiveButton("确定", null).show()
                file.url == null -> PclMsgBox.Builder(context).setTitle("无法下载")
                    .setMessage("平台没有为这个文件提供下载地址（作者可能关闭了第三方下载）。").setPositiveButton("确定", null).show()
                rust -> runCatching {
                    val home = RustGame.home(context)
                    check(RustGame.readyMarker(home).isFile) { "请先下载 Minecraft 26.3 · Rust。" }
                    FileDownloads.start(context, file, query.category, home, RustGame.DISPLAY_NAME)
                }.onFailure {
                    PclMsgBox.Builder(context).setTitle("无法下载").setMessage(it.message.orEmpty()).setPositiveButton("确定", null).show()
                }
                else -> {
                    if (query.category == CatalogCategory.MODPACK) {
                        val result = runCatching {
                            if (ModpackSession.running || InstallSession.running) throw IOException("已有安装任务正在进行。")
                            ModpackSession.start(context, ModpackRequest(file, source = SystemSetup.ensureLoaded(context).gameDownloadSource.toDownloadSource(), displayName = file.displayName ?: file.name))
                        }.exceptionOrNull()?.message
                        if (result != null) PclMsgBox.Builder(context).setTitle("无法安装整合包").setMessage(result).setPositiveButton("确定", null).show()
                    } else pendingFile = file
                }
            }
        }
        var retry by remember { mutableIntStateOf(0) }
        var selectedVersion by rememberSaveable { mutableStateOf<String?>(null) }
        var selectedLoader by rememberSaveable { mutableStateOf(query.loader?.label) }
        val isMod = query.category == CatalogCategory.MOD
        val currentGameVersion = if (rust) "26.3" else state?.activeProfile?.let { state.info(it).gameVersion }
        val dependencyScope = rememberCoroutineScope()
        val dependencyResolver = remember(dependencyScope, project) {
            OnlineCatalog.dependencyResolver(project, dependencyScope)
        }
        var result by remember(retry) { mutableStateOf<ResourceDetailLoad>(ResourceDetailLoad.Loading) }
        LaunchedEffect(retry) {
            result = try {
                // 搜索时选的加载器只作详情页的默认选项，不限制这里可切换的加载器。
                val files = if (rust) OnlineCatalog.files(project, query.copy(gameVersion = "")).filter {
                    it.name.endsWith(".zip", true) && it.url != null && it.requiredDependencies.isEmpty() &&
                        (it.sizeBytes ?: Long.MAX_VALUE) in 1L..268435456L
                } else OnlineCatalog.files(project, if (isMod) query.copy(loader = null) else query)
                withContext(Dispatchers.Default) {
                    val loaders = if (isMod) files.flatMap { it.loaders }.distinct() else emptyList()
                    ResourceDetailLoad.Ready(files.size, groupResourceFiles(files), loaders)
                }
            } catch (e: OnlineCatalogException) {
                ResourceDetailLoad.Failed(e.message ?: "无法读取在线目录，请稍后重试。")
            }
        }

        val ready = result as? ResourceDetailLoad.Ready
        val versions = remember(ready) { ready?.let { resourceVersionChoices(it.groups.flatMap(ResourceFileGroup::files)) }.orEmpty() }
        val loaderChoices = remember(ready, query.loader) {
            (ready?.loaders.orEmpty() + listOfNotNull(query.loader?.label).filter { isMod }).distinct()
        }
        val version = selectedVersion?.takeIf { it in versions }
        val loader = selectedLoader.takeIf { isMod }
        val visibleGroups = remember(ready, version, loader, currentGameVersion) {
            ready?.let { groupResourceFiles(it.groups.flatMap(ResourceFileGroup::files), version) }.orEmpty()
                .mapNotNull { group ->
                val files = catalogFilesForLoader(group.files, loader)
                if (files.isEmpty()) null else group.copy(files = files)
            }.sortedByDescending { group ->
                currentGameVersion != null && group.files.any { currentGameVersion in it.versions }
            }
        }
        val showLoaderTabs = loaderChoices.size >= 2 || (loader != null && loader !in ready?.loaders.orEmpty())

        val enter = rememberPclPageEnter(project.source to project.id)
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = enter.fade.value
                    translationY = PclMotion.pageEnterOffsetY.toPx() * (1f - enter.move.value)
                },
            contentPadding = PaddingValues(
                start = PclDimens.contentSide,
                top = PclDimens.contentTop,
                end = PclDimens.contentSide,
                bottom = PclDimens.contentBottom,
            ),
            verticalArrangement = Arrangement.spacedBy(PclDimens.cardGap),
        ) {
                item(key = "intro") {
                    PclResourceDetailIntro(project, query.category)
                    if (rust) PclText("下载到 Minecraft 26.3 · Rust 的 shaderpacks 目录。请在游戏内选择光影，优先使用标注 26.3 的文件。",
                        Modifier.padding(top = 8.dp), color = pclPalette.gray2, fontSize = 12)
                }
                when (val load = result) {
                    ResourceDetailLoad.Loading -> item(key = "loading") { PclResourceDetailLoading() }
                    is ResourceDetailLoad.Failed -> item(key = "failure") {
                        PclCard(modifier = Modifier.fillMaxWidth()) {
                            PclText("获取文件列表失败：${load.message}", color = pclPalette.redDark)
                            Spacer(Modifier.height(10.dp))
                            PclButton("重试", onClick = { retry++ })
                        }
                    }
                    is ResourceDetailLoad.Ready -> {
                        if (load.groups.isNotEmpty() && (versions.size >= 2 || showLoaderTabs)) {
                            item(key = "filters") {
                                PclCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(10.dp)) {
                                    if (versions.size >= 2) {
                                        PclResourceFilterTabs(versions, version) { selectedVersion = it }
                                    }
                                    if (showLoaderTabs) {
                                        if (versions.size >= 2) Spacer(Modifier.height(6.dp))
                                        PclResourceFilterTabs(loaderChoices, loader) { selectedLoader = it }
                                    }
                                }
                            }
                        }
                        if (project.source == CatalogSource.CURSEFORGE_MIRROR && load.fileCount == 50) {
                            item(key = "first-batch") {
                                PclCard(modifier = Modifier.fillMaxWidth()) {
                                    PclText("CurseForge 仅显示首批 50 个文件。", color = pclPalette.gray2)
                                }
                            }
                        }
                        if (visibleGroups.isEmpty()) {
                            item(key = "empty") {
                                PclCard(modifier = Modifier.fillMaxWidth()) {
                                    PclText("没有找到匹配的文件。", color = pclPalette.gray2)
                                }
                            }
                        }
                        itemsIndexed(visibleGroups, key = { _, group -> "group:${group.version.orEmpty()}" }) { index, group ->
                            key(version, loader) {
                                PclResourceFileGroup(group, initiallyExpanded = index == 0 ||
                                (currentGameVersion != null && group.files.any { currentGameVersion in it.versions }),
                                dependencyResolver = dependencyResolver, onFile = onFile)
                            }
                        }
                    }
                }
        }
    }
}

@Composable
private fun PclResourceDetailIntro(project: CatalogProject, category: CatalogCategory) {
    val context = LocalContext.current
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    val platform = if (project.source == CatalogSource.CURSEFORGE_MIRROR) "CurseForge" else "Modrinth"
    val mcmod = remember(project.slug, project.source, category) {
        McModCatalog.lookup(context, category, project)
    }
    val mcmodUrl = remember(mcmod, category) { mcmod?.pageUrl(category) }
    val site = remember(project.webUrl) { project.webUrl.takeIf { raw ->
        val uri = runCatching { java.net.URI(raw) }.getOrNull()
        uri != null && uri.scheme == "https" && uri.rawAuthority == uri.host &&
            uri.host in setOf("modrinth.com", "curseforge.com", "www.curseforge.com") &&
            uri.rawQuery == null && uri.rawFragment == null && uri.rawPath.orEmpty().length > 1
    } }
    var noBrowser by remember { mutableStateOf(false) }
    val openExternal: (String) -> Unit = { url ->
        noBrowser = false
        OpenConfirmation.link(context, "资源详情", url) { noBrowser = true }
    }
    PclCard(
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
        contentPadding = PaddingValues(start = 22.dp, top = 18.dp, end = 22.dp, bottom = 19.dp),
    ) {
        PclCatalogProjectRow(project, category)
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PclButton("转到 $platform", enabled = site != null, height = 35.dp,
                colorState = PclColorState.Highlight, onClick = { site?.let(openExternal) })
            PclButton("转到 MC 百科", enabled = mcmodUrl != null, height = 35.dp,
                onClick = { mcmodUrl?.let(openExternal) })
            PclButton("复制名称", enabled = clipboard != null, height = 35.dp, onClick = {
                clipboard?.setPrimaryClip(ClipData.newPlainText("资源名称", mcmod?.displayTitle ?: project.title))
            })
            PclButton("复制链接", enabled = site != null && clipboard != null, height = 35.dp, onClick = {
                site?.let { clipboard?.setPrimaryClip(ClipData.newPlainText("资源链接", it)) }
            })
            val favored = remember(project, ResourceFavorites.token) { ResourceFavorites.contains(context, project) }
            PclButton(if (favored) "取消收藏" else "加入收藏", height = 35.dp, onClick = {
                ResourceFavorites.toggle(context, project, category)
            })
        }
        Spacer(Modifier.height(6.dp))
        if (noBrowser) PclText("没有可打开项目网页的应用。", color = pclPalette.redDark, fontSize = 12)
        val statusNote = when {
            category == CatalogCategory.MODPACK -> "点击整合包文件可创建新实例并自动安装 Minecraft、支持的加载器与整合包文件。"
            mcmod != null -> "已匹配 MC 百科条目（#${mcmod.mcmodId}）。点击下方文件即可选择版本并下载。"
            else -> "点击下方文件即可选择版本并下载。"
        }
        PclText(statusNote, color = pclPalette.gray2, fontSize = 12)
    }
}

@Composable
private fun PclResourceDetailLoading() {
    PclCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            PclLoadingPickaxe()
            Spacer(Modifier.height(10.dp))
            PclText("正在读取文件列表…", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
    }
}

@Composable
private fun PclResourceFilterTabs(choices: List<String>, selected: String?, onSelect: (String?) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup()) {
        PclPillButton("全部", checked = selected == null, highlight = true, textEnd = 10.dp) { onSelect(null) }
        for (choice in choices) {
            PclPillButton(choice, checked = selected == choice, highlight = true, textEnd = 10.dp,
                modifier = Modifier.padding(horizontal = 2.dp)) { onSelect(choice) }
        }
    }
}

@Composable
private fun PclResourceFileGroup(
    group: ResourceFileGroup,
    initiallyExpanded: Boolean,
    dependencyResolver: CatalogDependencyResolver,
    onFile: (CatalogFile) -> Unit,
) {
    val collapsed = rememberSaveable { mutableStateOf(!initiallyExpanded) }
    var shown by rememberSaveable { mutableIntStateOf(20) }
    PclCard(
        title = "${group.version ?: "未知版本"} (${group.files.size})",
        modifier = Modifier.fillMaxWidth().semantics {
            stateDescription = if (collapsed.value) "已折叠" else "已展开"
        },
        collapsible = true,
        swapLogoRight = true,
        collapsedState = collapsed,
        contentPadding = PaddingValues(start = 20.dp, top = PclDimens.cardContentTop, end = 18.dp, bottom = 18.dp),
    ) {
        if (!collapsed.value) {
            val dependencies = remember(group.files) { catalogGroupDependencies(group.files) }
            if (dependencies.isNotEmpty()) PclRequiredResources(dependencies, dependencyResolver)
        }
        group.files.take(shown).forEach { file -> PclResourceFileDetailRow(file) { onFile(file) } }
        if (shown < group.files.size) {
            Spacer(Modifier.height(6.dp))
            PclButton("显示更多文件", onClick = { shown += 20 })
        }
    }
}

@Composable
private fun PclRequiredResources(dependencies: List<CatalogRequiredDependency>, resolver: CatalogDependencyResolver) {
    var projects by remember(dependencies, resolver) { mutableStateOf<List<CatalogProject>?>(null) }
    LaunchedEffect(dependencies, resolver) { projects = resolver.resolve(dependencies) }
    val loaded = projects
    if (loaded == null) {
        PclText("正在读取必要前置资源…", Modifier.padding(start = 8.dp, bottom = 6.dp),
            color = pclPalette.gray2, fontSize = 12)
    } else if (loaded.isNotEmpty()) {
        Column(Modifier.fillMaxWidth().padding(start = 8.dp, top = 4.dp, bottom = 6.dp)) {
            PclText("必要前置资源（${loaded.size}）", bold = true)
            Spacer(Modifier.height(4.dp))
            loaded.forEach { project ->
                key(project.id) { PclCatalogProjectRow(project, CatalogCategory.MOD) }
            }
        }
    }
}

@Composable
private fun PclResourceFileDetailRow(file: CatalogFile, onClick: () -> Unit) {
    val p = pclPalette
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 42.dp).clip(RoundedCornerShape(3.dp))
            .clickable(role = Role.Button, onClickLabel = "下载", onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(file.displayName ?: file.name, style = PclTextStyle.listTitle(p), maxLines = 1, overflow = TextOverflow.Ellipsis)
            val info = remember(file) {
                val date = file.publishedAt?.let { runCatching { OffsetDateTime.parse(it).toLocalDate().toString() }.getOrNull() }
                val size = file.sizeBytes?.let {
                    when {
                        it >= 1_048_576 -> String.format(Locale.ROOT, "%.2f MB", it / 1_048_576.0)
                        it >= 1024 -> String.format(Locale.ROOT, "%.1f KB", it / 1024.0)
                        else -> "$it B"
                    }
                }
                listOfNotNull(file.loaders.takeIf { it.isNotEmpty() }?.joinToString(" / "), size, date, file.name)
                    .joinToString(" · ")
            }
            Text(info, style = PclTextStyle.listInfo(p), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(PclResourceIcons.resourceDownload, contentDescription = null,
            tint = if (file.url != null) p.color3 else p.gray4, modifier = Modifier.size(16.dp))
    }
}

/**
 * 「选择要下载到的版本」：列出已安装的版本，与文件兼容的排在前面并标注；Mod 还会核对加载器。
 */
@Composable
private fun PclDownloadTargetDialog(file: CatalogFile, category: CatalogCategory, state: DeskState?,
                                    onDismiss: () -> Unit, onPick: (UiProfile) -> Unit) {
    val rows = remember(state, file, category) {
        val active = state?.activeId
        val desk = state
        desk?.profiles.orEmpty().map { profile -> profile to checkNotNull(desk).info(profile) }
            .filter { it.second.installed && (category != CatalogCategory.MOD || it.first.version != RustGame.VERSION) }
            .map { (profile, info) ->
                val game = info.gameVersion ?: info.id
                val versionOk = file.versions.isEmpty() || game in file.versions
                val loaderOk = category != CatalogCategory.MOD || file.loaders.isEmpty() ||
                    file.loaders.any { it.equals(info.loader, ignoreCase = true) }
                Triple(profile, info, versionOk && loaderOk)
            }
            .sortedWith(compareByDescending<Triple<UiProfile, InstalledInfo, Boolean>> { it.third }
                .thenByDescending { it.first.id == active })
    }
    PclMsgDialog(
        title = "选择要下载到的版本",
        onDismiss = onDismiss,
        classicTextLayout = true,
        buttons = { msg -> PclMsgButton("取消") { msg.close() } },
        content = { msg ->
        PclMsgText(file.displayName ?: file.name, last = rows.isEmpty())
        if (rows.isEmpty()) {
            PclMsgText("还没有已安装的游戏版本，请先在「下载」里安装一个版本。", last = true)
        } else {
            Column(Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(rememberScrollState()).padding(start = 7.dp, end = 15.dp)) {
                for ((profile, info, ok) in rows) key(profile.id) {
                    PclListItem(
                        title = profile.name,
                        info = info.summary + if (ok) "" else "（可能不兼容）",
                        height = 44.dp,
                        logoContent = { PclVersionIcon(VersionIcon.AUTO, info, Modifier.fillMaxSize()) },
                        onClick = { msg.close { onPick(profile) } },
                    )
                }
            }
        }
        },
    )
}

private sealed interface ResourceDetailLoad {
    data object Loading : ResourceDetailLoad
    data class Failed(val message: String) : ResourceDetailLoad
    data class Ready(val fileCount: Int, val groups: List<ResourceFileGroup>, val loaders: List<String>) : ResourceDetailLoad
}


private fun unusedGroupResourceFilesLegacy(files: List<CatalogFile>): List<ResourceFileGroup> { // obsolete

    val groups = linkedMapOf<String?, MutableList<CatalogFile>>()
    for (file in files) {
        val versions = file.versions.asSequence().map(String::trim).filter(String::isNotEmpty).distinct().toList()
        if (versions.isEmpty()) groups.getOrPut(null, ::mutableListOf).add(file)
        for (version in versions) groups.getOrPut(version, ::mutableListOf).add(file)
    }
    val ordered = groups.keys.filterNotNull().map(::unusedResourceVersionOrder).sortedWith(unusedResourceVersionDescending)
    return ordered.map { ResourceFileGroup(it.label, groups.getValue(it.label)) } +
        listOfNotNull(groups[null]?.let { ResourceFileGroup(null, it) })
}

private val dottedResourceVersion = Regex("""^(\d+(?:\.\d+)+)(?:-?(snapshot|pre|rc)-?(\d+))?$""", RegexOption.IGNORE_CASE)
private val weekResourceVersion = Regex("""^(\d{2})w(\d{2})([a-z].*)$""", RegexOption.IGNORE_CASE)

private data class LegacyResourceVersionOrder(val label: String, val kind: Int, val parts: List<Int>, val stage: Int, val build: Int)

private fun unusedResourceVersionOrder(version: String): LegacyResourceVersionOrder {
    val dotted = dottedResourceVersion.matchEntire(version)
    if (dotted != null) {
        val (base, suffix, number) = dotted.destructured
        val stage = when (suffix.lowercase()) {
            "snapshot" -> 0
            "pre" -> 1
            "rc" -> 2
            else -> 3
        }
        return LegacyResourceVersionOrder(version, 2, base.split('.').map { it.toIntOrNull() ?: 0 }, stage, number.toIntOrNull() ?: 0)
    }
    val week = weekResourceVersion.matchEntire(version)
    if (week != null) {
        val (year, number) = week.destructured
        return LegacyResourceVersionOrder(version, 1, listOf(year.toInt(), number.toInt()), 0, 0)
    }
    return LegacyResourceVersionOrder(version, 0, emptyList(), 0, 0)
}

private val unusedResourceVersionDescending = Comparator<LegacyResourceVersionOrder> { a, b ->
    b.kind.compareTo(a.kind).takeIf { it != 0 }?.let { return@Comparator it }
    for (index in 0 until maxOf(a.parts.size, b.parts.size)) {
        val order = b.parts.getOrElse(index) { 0 }.compareTo(a.parts.getOrElse(index) { 0 })
        if (order != 0) return@Comparator order
    }
    b.stage.compareTo(a.stage).takeIf { it != 0 }?.let { return@Comparator it }
    b.build.compareTo(a.build).takeIf { it != 0 }?.let { return@Comparator it }
    b.label.compareTo(a.label)
}
