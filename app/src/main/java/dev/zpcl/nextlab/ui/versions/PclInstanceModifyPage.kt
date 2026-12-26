/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 「版本设置 → 修改」进入的「修改实例」页：实例卡 → 版本组合卡 → 底部「开始重置」。
 * 版式移植自 ZPCL（GPL-3.0）的 PclInstanceModifyPage；安装走本仓库的 GameInstaller（overwrite 模式）。
 */
package dev.zpcl.nextlab

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import dev.zpcl.nextlab.pcltheme.pclPalette
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 当前正在「修改」的实例（配置 id）；离开页面时清空。 */
internal object PclModifyTarget {
    var id by mutableStateOf<String?>(null)
}

/** 加载器版本匹配：Forge 记录的是 47.2.0，列表里是 1.20.1-47.2.0；Fabric API 有时带 +mc 后缀。 */
internal fun modifyVersionMatches(candidate: String, current: String): Boolean =
    candidate == current || candidate.endsWith("-$current") || candidate.substringBefore('+') == current

internal fun loaderOf(label: String?): VanillaLoader? = when (label) {
    "Forge" -> VanillaLoader.Forge; "NeoForge" -> VanillaLoader.NeoForge; "Fabric" -> VanillaLoader.Fabric
    "Quilt" -> VanillaLoader.Quilt; "OptiFine" -> VanillaLoader.OptiFine; else -> null
}

private fun loaderLogo(loader: VanillaLoader?): Int = when (loader) {
    VanillaLoader.Forge -> R.drawable.pcl_block_anvil
    VanillaLoader.NeoForge -> R.drawable.pcl_block_neoforge
    VanillaLoader.Fabric -> R.drawable.pcl_block_fabric
    VanillaLoader.Quilt -> R.drawable.pcl_block_redstone
    VanillaLoader.OptiFine -> R.drawable.pcl_block_grass_path
    VanillaLoader.Cleanroom -> R.drawable.pcl_block_redstone_lamp
    null -> R.drawable.pcl_block_grass
}

private sealed interface SlotList {
    data object Loading : SlotList
    data class Unavailable(val why: String) : SlotList
    data class Ready(val versions: List<String>) : SlotList
    data class Failed(val message: String) : SlotList
}

@Composable
internal fun PclInstanceModifyPage(profile: UiProfile, state: DeskState, actions: DeskActions, modifier: Modifier) {
    val p = pclPalette
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    DisposableEffect(profile.id) { onDispose { PclModifyTarget.id = null } }
    BackHandler { PclModifyTarget.id = null }
    val info = state.info(profile)
    val original = remember(profile.version, state.versionToken) { info }
    var mcId by remember(profile.version) { mutableStateOf(original.gameVersion ?: "") }
    var main by remember(profile.version) {
        mutableStateOf(loaderOf(original.loader)?.takeIf { it != VanillaLoader.OptiFine })
    }
    var mainVersion by remember(profile.version) { mutableStateOf(original.loaderVersion.takeIf { main != null }) }
    var optiFine by remember(profile.version) {
        mutableStateOf(original.loaderVersion.takeIf { original.loader == "OptiFine" })
    }
    val lists = remember(mcId) { mutableStateMapOf<VanillaLoader, SlotList>() }
    var manifest by remember { mutableStateOf<OnlineVersions?>(null) }
    var manifestError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        runCatching { OnlineCatalog.versions() }.onSuccess { manifest = it }.onFailure { manifestError = it.message ?: "未能读取版本列表" }
    }
    LaunchedEffect(mcId) {
        if (mcId.isBlank()) return@LaunchedEffect
        val loaderSource = SystemSetup.ensureLoaded(context).gameDownloadSource.toVanillaLoaderSource()
        for (loader in VanillaLoader.entries) launch {
            val endpoint = VanillaLoaderCatalog.endpoint(loader, mcId, loaderSource)
            lists[loader] = when {
                loader == VanillaLoader.Cleanroom -> SlotList.Unavailable(if (mcId == "1.12.2") "暂不支持自动安装" else "没有可用版本")
                loader == VanillaLoader.NeoForge && !VanillaLoaderCatalog.supportsNeoForge(mcId) -> SlotList.Unavailable("没有可用版本")
                endpoint == null -> SlotList.Unavailable("没有可用版本")
                else -> { lists[loader] = SlotList.Loading
                    try { SlotList.Ready(VanillaLoaderCatalog.read(endpoint, loaderSource)) }
                    catch (e: IOException) { SlotList.Failed(e.message ?: "未能读取版本列表") } }
            }
            // 预选值换成列表里的完整写法（Forge 的 1.20.1-47.2.0）
            val ready = lists[loader] as? SlotList.Ready ?: return@launch
            if (loader == main) mainVersion?.let { cur -> ready.versions.firstOrNull { modifyVersionMatches(it, cur) }?.let { mainVersion = it } }
            if (loader == VanillaLoader.OptiFine) optiFine?.let { cur -> ready.versions.firstOrNull { modifyVersionMatches(it, cur) }?.let { optiFine = it } }
        }
    }
    val fabricApi = remember(profile.version, state.versionToken) {
        runCatching { File(versionGameDir(context, state, profile), "mods").listFiles().orEmpty()
            .any { it.name.lowercase().startsWith("fabric-api") } }.getOrDefault(false)
    }
    // 重置时顺带从 Modrinth 装 / 更新 Fabric API（只在选了 Fabric 时生效），默认勾选
    var withApi by remember(profile.version) { mutableStateOf(true) }
    fun selected(loader: VanillaLoader): String? = if (loader == VanillaLoader.OptiFine) optiFine else mainVersion.takeIf { main == loader }
    fun conflict(loader: VanillaLoader): VanillaLoader? =
        if (selected(loader) != null) null else loaderConflict(loader, main, optiFine != null)
    fun choose(loader: VanillaLoader, version: String) {
        if (loader == VanillaLoader.OptiFine) optiFine = version else {
            if (loader == VanillaLoader.Fabric && main != VanillaLoader.Fabric) withApi = true
            main = loader; mainVersion = version
        }
        PclToastHost.push("已选择 ${loader.label} $version。确认无误后点下方「开始重置」。", PclToastTheme.Green)
    }
    fun clear(loader: VanillaLoader) {
        if (loader == VanillaLoader.OptiFine) optiFine = null else if (main == loader) { main = null; mainVersion = null }
    }
    fun openPicker(loader: VanillaLoader) {
        when (val l = lists[loader]) {
            null, SlotList.Loading -> PclToastHost.push("正在获取 ${loader.label} 的版本列表…", PclToastTheme.Blue)
            is SlotList.Unavailable -> actions.notice(loader.label, "${loader.label}：${l.why}。")
            is SlotList.Failed -> actions.notice("获取失败", "${loader.label} 的版本列表获取失败：${l.message}")
            is SlotList.Ready -> if (l.versions.isEmpty()) actions.notice(loader.label, "没有适用于 $mcId 的 ${loader.label} 版本。")
            else PclMsgBox.Builder(context).setTitle("选择 ${loader.label} 版本")
                .setItems(l.versions.toTypedArray()) { _, i -> choose(loader, l.versions[i]) }
                .setNegativeButton("取消", null).show()
        }
    }
    fun onRow(loader: VanillaLoader) {
        val c = conflict(loader) ?: return openPicker(loader)
        actions.confirm("换成 ${loader.label}", "当前实例已选择 ${c.label}，与 ${loader.label} 不兼容。\n继续将清除 ${c.label}，然后再选择 ${loader.label} 的版本。", "清除并选择") {
            if (c == VanillaLoader.OptiFine) optiFine = null else { main = null; mainVersion = null }
            loaderConflict(loader, main, optiFine != null)?.let { clear(it) }
            openPicker(loader)
        }
    }
    fun pickMinecraft() {
        val list = manifest?.versions?.filter { it.kind == VersionKind.RELEASE }?.map { it.id }
        if (list == null) { actions.notice("Minecraft 版本", manifestError?.let { "版本列表获取失败：$it" } ?: "正在获取版本列表，请稍候再试。"); return }
        PclMsgBox.Builder(context).setTitle("修改 Minecraft 版本")
            .setItems(list.toTypedArray()) { _, i ->
                if (list[i] != mcId) { mcId = list[i]; main = null; mainVersion = null; optiFine = null
                    PclToastHost.push("已切换到 Minecraft ${list[i]}，模组加载器需要重新选择。", PclToastTheme.Blue) }
            }.setNegativeButton("取消", null).show()
    }
    fun startReset() {
        if (InstallSession.running) { PclToastHost.push("已有安装任务正在进行，可在右下角下载按钮查看进度。", PclToastTheme.Blue); return }
        val game = manifest?.versions?.firstOrNull { it.id == mcId }
            ?: return actions.notice("无法重置", manifestError?.let { "版本列表获取失败：$it" } ?: "版本列表里找不到 Minecraft $mcId，请稍后重试。")
        val apiMods = if (main == VanillaLoader.Fabric && withApi) File(versionGameDir(context, state, profile), "mods") else null
        val gameSource = SystemSetup.ensureLoaded(context).gameDownloadSource.toDownloadSource()
        val req = InstallRequest(game, profile.version, main, mainVersion, gameSource, optiFine, overwrite = true, fabricApiMods = apiMods)
        val problem = runCatching { GameInstaller.checkReset(File(state.gameDir), req) }.exceptionOrNull()
        if (problem != null) return actions.notice("无法重置", problem.message ?: "未知错误")
        actions.confirm("重置此实例", "你正在重置当前实例。\nZPCL Next 将会重新联网下载该实例所需的文件，并重新安装模组加载器（如有）。\n此操作不会丢失你的存档、模组、资源包等。" +
            (if (apiMods != null) "\n同时会从 Modrinth 下载适用于 $mcId 的最新 Fabric API 到 mods 文件夹。" else ""), "继续") {
            InstallSession.dismiss()
            InstallSession.start(context, req)
            PclToastHost.push("正在重置「${profile.name}」，可在右下角下载按钮查看进度。", PclToastTheme.Blue)
            scope.launch { PclModifyTarget.id = null }
        }
    }
    val summary = listOfNotNull(main?.let { "${it.label} ${mainVersion.orEmpty()}" }, optiFine?.let { "OptiFine $it" })
        .joinToString(" | ").ifEmpty { "未安装模组加载器" }
    ModifyBody(profile, mcId, summary, loaderLogo(main ?: VanillaLoader.OptiFine.takeIf { optiFine != null }),
        showApiHint = main == VanillaLoader.Fabric && !fabricApi && !withApi,
        apiInfo = when {
            withApi && fabricApi -> "已安装，重置时更新为最新版"
            withApi -> "重置时自动安装最新版（Modrinth）"
            fabricApi -> "已安装（保持不变）"
            else -> "不安装"
        }, withApi = withApi, modifier = modifier,
        rows = VanillaLoader.entries.map { l ->
            val sel = selected(l); val c = conflict(l)
            ModifyRow(l, sel, when {
                sel != null -> sel
                c != null -> "与 ${c.label} 不兼容"
                else -> when (val s = lists[l]) { null, SlotList.Loading -> "获取中……"; is SlotList.Unavailable -> s.why
                    is SlotList.Failed -> "获取失败：${s.message}"; is SlotList.Ready -> if (s.versions.isEmpty()) "没有可用版本" else "未安装" }
            }, c != null)
        },
        onMinecraft = ::pickMinecraft, onRow = ::onRow, onClear = ::clear,
        onFabricApi = {
            withApi = !withApi
            PclToastHost.push(if (withApi) "重置时会自动安装 Fabric API。" else "重置时不安装 Fabric API。", PclToastTheme.Blue)
        },
        resetEnabled = mcId.isNotBlank(), onReset = ::startReset)
}

internal data class ModifyRow(val loader: VanillaLoader, val selected: String?, val info: String, val blocked: Boolean)

@Composable
private fun ModifyBody(
    profile: UiProfile, mcId: String, summary: String, logo: Int, showApiHint: Boolean, apiInfo: String, withApi: Boolean,
    modifier: Modifier, rows: List<ModifyRow>, onMinecraft: () -> Unit, onRow: (VanillaLoader) -> Unit,
    onClear: (VanillaLoader) -> Unit, onFabricApi: () -> Unit, resetEnabled: Boolean, onReset: () -> Unit,
) {
    val p = pclPalette
    Box(modifier.fillMaxSize()) {
        PclPageScroll(Modifier.fillMaxSize()) {
            PclCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 15.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(painterResource(logo), null, Modifier.size(32.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        PclText(profile.name, fontSize = 15, bold = true)
                        Spacer(Modifier.height(2.dp))
                        PclText("${mcId.ifBlank { "未知" }} | $summary", color = p.gray2, fontSize = 12)
                    }
                }
            }
            if (showApiHint) PclHint("你尚未选择安装 Fabric API，这会导致大多数 Mod 无法使用！", theme = PclHintTheme.Red)
            if (mcId.isBlank()) PclHint("读不到这个实例的 Minecraft 版本号，请点右侧铅笔重新选择一个版本。", theme = PclHintTheme.Red)
            if (InstallSession.running) PclHint("正在安装，可在右下角下载按钮查看进度。", theme = PclHintTheme.Blue)
            PclCard(title = "版本组合", modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(start = 10.dp, top = 38.dp, end = 10.dp, bottom = 10.dp)) {
                PclListItem(title = "Minecraft", info = mcId.ifBlank { "未知" }, logo = PclIcons.dlGame, height = 44.dp,
                    buttons = listOf(PclListItemButton(PclIcons.edit, "修改 Minecraft 版本", onMinecraft)), onClick = onMinecraft)
                for (row in rows) {
                    Spacer(Modifier.height(2.dp))
                    LoaderRow(row.loader.label, row.info, loaderLogoRes(row.loader), row.blocked,
                        buttons = buildList {
                            if (row.selected != null) add(PclListItemButton(PclIcons.close, "清除 ${row.loader.label}") { onClear(row.loader) })
                            add(PclListItemButton(PclIcons.arrowRight, "选择 ${row.loader.label} 版本") { onRow(row.loader) })
                        }) { onRow(row.loader) }
                    if (row.loader == VanillaLoader.Fabric && row.selected != null) {
                        Spacer(Modifier.height(2.dp))
                        LoaderRow("Fabric API", apiInfo, R.drawable.pcl_block_fabric, false,
                            buttons = listOf(if (withApi) PclListItemButton(PclIcons.close, "不安装 Fabric API", onFabricApi)
                                else PclListItemButton(PclIcons.arrowRight, "安装 Fabric API", onFabricApi)), onClick = onFabricApi)
                    }
                }
            }
            PclText("重置只会重新下载该实例所需的文件并重装加载器，存档、Mod、资源包和版本设置都会保留。", color = p.gray2, fontSize = 12)
            Spacer(Modifier.height(70.dp))
        }
        PclExtraTextButton(if (InstallSession.running) "正在安装…" else "开始重置", PclIcons.restartAlt,
            Modifier.align(Alignment.BottomCenter).padding(bottom = 20.dp), logoScale = 0.95f,
            enabled = resetEnabled, onClick = onReset)
    }
}

private fun loaderLogoRes(loader: VanillaLoader): Int = loaderLogo(loader)

/** 互斥行显示为禁用态，但仍可点：点了会问「要不要换成它」（ZPCL 的做法，避免「点了没反应」）。 */
@Composable
private fun LoaderRow(title: String, info: String, logo: Int, blocked: Boolean, buttons: List<PclListItemButton>, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth()) {
        PclListItem(title = title, info = info, height = 44.dp, enabled = !blocked, buttons = buttons, onClick = onClick,
            logoContent = { Image(painterResource(logo), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) })
        if (blocked) {
            val interaction = remember { MutableInteractionSource() }
            Box(Modifier.matchParentSize().clickable(interactionSource = interaction, indication = null, onClick = onClick))
        }
    }
}
