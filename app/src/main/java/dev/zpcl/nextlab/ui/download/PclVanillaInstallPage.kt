/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 「下载 → 安装」页：版本名称直接在标题里编辑，下方为加载器选择。
 */
package dev.zpcl.nextlab

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.zpcl.nextlab.pcltheme.PclMotion
import dev.zpcl.nextlab.pcltheme.PclTextStyle
import dev.zpcl.nextlab.pcltheme.pclPalette
import dev.zpcl.nextlab.pcltheme.rememberPclPageEnter
import java.io.File
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 本页拥有纵向滚动；请挂载在外层页面滚动容器之外。 */
@Composable
internal fun PclVanillaInstallPage(version: OnlineVersion, onBack: () -> Unit) {
    val context = LocalContext.current
    val defaultSource = SystemSetup.ensureLoaded(context).gameDownloadSource.toVanillaLoaderSource()
    var source by rememberSaveable(version.id, defaultSource) { mutableStateOf(defaultSource) }
    var pickedLoader by rememberSaveable(version.id) { mutableStateOf<String?>(null) }
    var pickedVersion by rememberSaveable(version.id) { mutableStateOf<String?>(null) }
    var pickedOptiFine by rememberSaveable(version.id) { mutableStateOf<String?>(null) }
    var customName by rememberSaveable(version.id) { mutableStateOf<String?>(null) }
    // 选了 Fabric 自动勾上 Fabric API（PCL 同款行为），可手动取消或在列表里切换版本。
    var withFabricApi by rememberSaveable(version.id) { mutableStateOf(false) }
    var pickedFabricApiName by rememberSaveable(version.id) { mutableStateOf<String?>(null) }
    var pickedFabricApiFile by remember(version.id) { mutableStateOf<CatalogFile?>(null) }
    var pickHint by remember { mutableStateOf<String?>(null) }
    val selectedLoader = pickedLoader?.let { n -> VanillaLoader.entries.firstOrNull { it.name == n } }
    val name = customName ?: defaultInstallName(version.id, selectedLoader, pickedVersion, pickedOptiFine)
    val scroll = key(version.id) { rememberScrollState() }
    val enter = rememberPclPageEnter(version.id)
    BackHandler(onBack = onBack)
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize()
                .graphicsLayer {
                    alpha = enter.fade.value
                    translationY = PclMotion.pageEnterOffsetY.toPx() * (1f - enter.move.value)
                }
                .verticalScroll(scroll)
                .padding(start = 10.dp, top = 15.dp, end = 20.dp, bottom = 80.dp),
        ) {
            val defaultName = defaultInstallName(version.id, selectedLoader, pickedVersion, pickedOptiFine)
            VanillaInstallHeader(version, name, onBack) { customName = it.takeIf { v -> v != defaultName } }
            Spacer(Modifier.height(15.dp))
            VanillaInstallWarning()
            Spacer(Modifier.height(12.dp))
            for (loader in VanillaLoader.entries) key(loader, version.id, source) {
                Spacer(Modifier.height(12.dp))
                val conflict = loaderConflict(loader, selectedLoader, pickedOptiFine != null)
                VanillaLoaderCard(loader, version.id, source,
                    picked = if (loader == VanillaLoader.OptiFine) pickedOptiFine else pickedVersion.takeIf { selectedLoader == loader },
                    incompatibleWith = conflict?.label) { picked ->
                    pickHint = null
                    when {
                        conflict != null -> pickHint = "${loader.label} 与 ${conflict.label} 不兼容，请先取消选择 ${conflict.label}。"
                        loader == VanillaLoader.OptiFine ->
                            pickedOptiFine = picked.takeIf { it != pickedOptiFine }
                        loader !in installableLoaders ->
                            pickHint = "${loader.label} 的自动安装暂未接入，目前可安装 Forge / NeoForge / Fabric / Quilt / OptiFine。"
                        selectedLoader == loader && pickedVersion == picked -> {
                            pickedLoader = null; pickedVersion = null
                            withFabricApi = false; pickedFabricApiName = null; pickedFabricApiFile = null
                        }
                        else -> {
                            if (selectedLoader != loader) {
                                withFabricApi = loader == VanillaLoader.Fabric
                                pickedFabricApiName = null; pickedFabricApiFile = null
                            }
                            pickedLoader = loader.name; pickedVersion = picked
                        }
                    }
                }
                if (loader == VanillaLoader.Fabric) {
                    Spacer(Modifier.height(12.dp))
                    FabricApiCard(
                        game = version.id,
                        fabricPicked = selectedLoader == VanillaLoader.Fabric,
                        autoSelect = withFabricApi,
                        pickedName = pickedFabricApiName,
                        pickedFile = pickedFabricApiFile,
                        onPick = { file ->
                            pickHint = null
                            if (file == null) {
                                withFabricApi = false; pickedFabricApiName = null; pickedFabricApiFile = null
                            } else {
                                withFabricApi = true; pickedFabricApiName = file.name; pickedFabricApiFile = file
                            }
                        },
                    )
                }
            }
            if (selectedLoader == VanillaLoader.Fabric && !withFabricApi) {
                Spacer(Modifier.height(12.dp))
                PclHint("你尚未选择安装 Fabric API，这会导致大多数 Mod 无法使用！", theme = PclHintTheme.Red)
            }
            pickHint?.let { PclText(it, Modifier.padding(top = 8.dp), color = pclPalette.color2, fontSize = 12) }
            Spacer(Modifier.height(12.dp))
            VanillaInstallSourceCard(source) { source = it }
            Spacer(Modifier.height(10.dp))
            PclText(
                "点选加载器版本后按「开始下载」。Forge / NeoForge / Fabric / Quilt 只能选一个；OptiFine 可单独安装或与 Forge 同装；Cleanroom 暂不支持自动安装。",
                color = pclPalette.gray2,
                fontSize = 12,
            )
        }
        PclFooterAction("开始下载", PclIcons.navDownload, GameLayout.validName(name),
            Modifier.align(Alignment.BottomCenter).padding(bottom = 22.dp)) {
            if (InstallSession.running) {
                pickHint = "已有安装任务正在进行，请等它完成后再开始新的下载（右下角下载按钮可查看进度）。"
                return@PclFooterAction
            }
            InstallSession.dismiss()
            val apiMods = if (selectedLoader == VanillaLoader.Fabric && withFabricApi) {
                val options = VersionSettings.read(context, name).applyTo(LaunchSettings.read(context))
                File(GameLaunch.gameDirectory(GameLayout.root(context), name, options), "mods")
            } else null
            InstallSession.start(context, InstallRequest(version, name, selectedLoader, pickedVersion, when (source) {
                VanillaLoaderSource.Auto -> DownloadSource.Auto
                VanillaLoaderSource.Official -> DownloadSource.Official
                VanillaLoaderSource.Mirror -> DownloadSource.Mirror
            }, optifine = pickedOptiFine, fabricApiMods = apiMods, fabricApiFile = pickedFabricApiFile.takeIf { apiMods != null }))
            onBack()
        }
        PclScrollBar(
            state = scroll,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .fillMaxHeight()
                .padding(1.dp)
                .graphicsLayer {
                    translationX = PclMotion.scrollBarEnterOffsetX.toPx() * (1f - enter.bar.value)
                },
        )
    }
}

@Composable
private fun VanillaInstallHeader(version: OnlineVersion, name: String, onBack: () -> Unit, onNameChange: (String) -> Unit) {
    val p = pclPalette
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.pclHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    PclCard(modifier = Modifier.fillMaxWidth(), hasMouseAnimation = false, contentPadding = PaddingValues(0.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 62.dp).padding(start = 5.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(42.dp).semantics { contentDescription = "返回版本列表" }
                    .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                PclFittedIcon(PclIcons.back, if (hovered || pressed) p.color2 else p.gray2.copy(alpha = 0.6f), 14f)
            }
            Spacer(Modifier.width(5.dp))
            val logo = when (version.kind) {
                VersionKind.RELEASE -> R.drawable.pcl_block_grass
                VersionKind.SNAPSHOT -> R.drawable.pcl_block_command_block
                VersionKind.APRIL_FOOLS -> R.drawable.pcl_block_gold_block
                VersionKind.LEGACY, VersionKind.OTHER -> R.drawable.pcl_block_cobblestone
            }
            Image(painterResource(logo), contentDescription = null, modifier = Modifier.size(32.dp))
            Spacer(Modifier.width(9.dp))
            val valid = GameLayout.validName(name)
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                BasicTextField(
                    value = name,
                    onValueChange = { onNameChange(it.take(64)) },
                    singleLine = true,
                    textStyle = PclTextStyle.base(p).copy(fontSize = 15.sp),
                    cursorBrush = SolidColor(p.color3),
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "版本名称"; heading() },
                )
                if (!valid) PclText("名称只能包含英文字母、数字和 . _ + -，不超过 64 个字符。",
                    Modifier.padding(top = 6.dp), color = p.redDark, fontSize = 12)
            }
        }
    }
}

@Composable
private fun VanillaInstallWarning() {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(2.dp)).background(Color(0xFFFFEBD7))
            .drawBehind { drawRect(Color(0xFFF57A00), size = Size(3.dp.toPx(), size.height)) }
            .padding(start = 15.dp, top = 9.dp, end = 12.dp, bottom = 9.dp),
    ) {
        Text(
            "OptiFine 与一部分 Mod 的兼容性不佳，请谨慎安装。",
            style = PclTextStyle.hint(pclPalette).copy(color = Color(0xFFD86C00)),
        )
    }
}

private sealed interface VanillaLoaderStatus {
    data object Loading : VanillaLoaderStatus
    data object Unsupported : VanillaLoaderStatus
    data object UnavailableSource : VanillaLoaderStatus
    data object NotConnected : VanillaLoaderStatus
    data class Ready(val versions: List<String>) : VanillaLoaderStatus
    data class Failed(val message: String) : VanillaLoaderStatus
}

@Composable
private fun VanillaLoaderCard(loader: VanillaLoader, game: String, source: VanillaLoaderSource,
                              picked: String?, incompatibleWith: String? = null, onPick: (String) -> Unit) {
    val p = pclPalette
    val endpoint = remember { VanillaLoaderCatalog.endpoint(loader, game, source) }
    val initial = when {
        loader == VanillaLoader.Cleanroom && game != "1.12.2" -> VanillaLoaderStatus.Unsupported
        loader == VanillaLoader.NeoForge && !VanillaLoaderCatalog.supportsNeoForge(game) -> VanillaLoaderStatus.Unsupported
        loader == VanillaLoader.Cleanroom -> VanillaLoaderStatus.NotConnected
        endpoint == null -> VanillaLoaderStatus.UnavailableSource
        else -> VanillaLoaderStatus.Loading
    }
    var retry by remember { mutableIntStateOf(0) }
    var status by remember(retry) { mutableStateOf<VanillaLoaderStatus>(initial) }
    val collapsed = remember(retry) { mutableStateOf(true) }
    LaunchedEffect(endpoint, retry) {
        if (endpoint != null) {
            status = try {
                VanillaLoaderStatus.Ready(VanillaLoaderCatalog.read(endpoint, source))
            } catch (e: IOException) {
                VanillaLoaderStatus.Failed(e.message ?: "未能读取版本列表。")
            }
        }
    }
    val versions = (status as? VanillaLoaderStatus.Ready)?.versions.orEmpty()
    var shown by remember(versions) { mutableIntStateOf(minOf(20, versions.size)) }
    LaunchedEffect(versions, collapsed.value) {
        if (!collapsed.value && shown < versions.size) {
            delay((PclMotion.CARD_SWAP_DURATION + 60).toLong())
            while (shown < versions.size) {
                withFrameNanos { }
                shown = minOf(shown + 20, versions.size)
            }
        }
    }
    val failure = status as? VanillaLoaderStatus.Failed
    // 与已选加载器冲突：收起并显示「与 X 不兼容」（PCL 的 LabForgeInfo 等）。
    LaunchedEffect(incompatibleWith) { if (incompatibleWith != null) collapsed.value = true }
    val summary = if (incompatibleWith != null) "与 $incompatibleWith 不兼容" else when (val state = status) {
        VanillaLoaderStatus.Loading -> "正在获取版本列表…"
        VanillaLoaderStatus.Unsupported -> "没有可用的版本"
        VanillaLoaderStatus.UnavailableSource -> "当前查询源未接入"
        VanillaLoaderStatus.NotConnected -> "版本列表未接入"
        is VanillaLoaderStatus.Ready -> when {
            picked != null -> "已选择 $picked"
            state.versions.isNotEmpty() -> "可以添加"
            loader == VanillaLoader.Forge && source != VanillaLoaderSource.Mirror -> "暂无官方推荐或最新版本"
            else -> "没有可用的版本"
        }
        is VanillaLoaderStatus.Failed -> "获取失败，可重试"
    }
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val painter = painterResource(when (loader) {
        VanillaLoader.Forge -> R.drawable.pcl_block_anvil
        VanillaLoader.NeoForge -> R.drawable.pcl_block_neoforge
        VanillaLoader.Fabric -> R.drawable.pcl_block_fabric
        VanillaLoader.Quilt -> R.drawable.pcl_block_redstone
        VanillaLoader.OptiFine -> R.drawable.pcl_block_grass_path
        VanillaLoader.Cleanroom -> R.drawable.pcl_block_redstone_lamp
    })
    // 选中某个版本后自动收起（PCL 的 LoaderCard 选中即折叠），摘要行显示「图标 版本号 ×」。
    LaunchedEffect(picked) { if (picked != null) collapsed.value = true }
    PclCard(
        title = loader.label,
        modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp * fontScale),
        collapsible = incompatibleWith == null && (versions.isNotEmpty() || failure != null),
        initiallyCollapsed = true,
        collapsedState = collapsed,
        onToggle = { if (!it) shown = minOf(20, versions.size) },
        swapLogoRight = true,
        collapsedContent = {
            if (picked != null && incompatibleWith == null) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 40.dp * fontScale).padding(start = 132.dp * fontScale, end = 34.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Image(painter, contentDescription = null, modifier = Modifier.size(16.dp), contentScale = ContentScale.FillBounds)
                    Spacer(Modifier.width(6.dp))
                    Text(picked, Modifier.weight(1f), style = PclTextStyle.base(p).copy(color = p.gray1),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Box(
                        Modifier.size(28.dp).clip(RoundedCornerShape(3.dp))
                            .clickable(role = Role.Button) { onPick(picked) }
                            .semantics { contentDescription = "取消选择 ${loader.label}" },
                        contentAlignment = Alignment.Center,
                    ) { PclFittedIcon(PclIcons.close, p.gray1, 10f) }
                }
            } else Text(
                summary,
                Modifier.padding(start = 132.dp * fontScale, top = 11.dp * fontScale, end = 32.dp),
                // 收起时的摘要一律灰字；获取失败的详细原因展开后再用红字显示。
                style = PclTextStyle.base(p).copy(color = p.gray2),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        contentPadding = PaddingValues(start = 20.dp, top = 40.dp * fontScale, end = 18.dp, bottom = 15.dp),
    ) {
        if (failure != null) {
            PclText(failure.message, color = p.redDark)
            Spacer(Modifier.height(6.dp))
            PclButton("重试", onClick = { retry++ })
        } else if (versions.isNotEmpty()) {
            for (i in 0 until shown) {
                val name = versions[i]
                val info = when {
                    loader == VanillaLoader.NeoForge -> VanillaLoaderCatalog.neoForgeVersionInfo(name)
                    loader == VanillaLoader.Forge && source != VanillaLoaderSource.Mirror -> "官方推荐或最新版本"
                    loader == VanillaLoader.OptiFine && name.startsWith("pre", ignoreCase = true) -> "预览版"
                    else -> null
                }
                key(name) {
                    val chosen = name == picked
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 42.dp).clip(RoundedCornerShape(3.dp))
                            .background(if (chosen) p.color7 else Color.Transparent)
                            .clickable(role = Role.Button) { onPick(name) }
                            .padding(start = 7.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Image(painter, contentDescription = null, modifier = Modifier.size(31.dp, 32.dp),
                            contentScale = ContentScale.FillBounds)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f).padding(bottom = 2.dp)) {
                            Text(name, style = PclTextStyle.listTitle(p), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (info != null) Text(info, style = PclTextStyle.listInfo(p),
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (chosen) Text("已选择", style = PclTextStyle.listInfo(p).copy(color = p.color2))
                    }
                }
            }
        }
    }
}

private sealed interface FabricApiStatus {
    data object Loading : FabricApiStatus
    data class Ready(val files: List<CatalogFile>) : FabricApiStatus
    data class Failed(val message: String) : FabricApiStatus
}

private fun fabricApiLabel(file: CatalogFile): String =
    file.displayName?.takeIf { it.isNotBlank() } ?: file.name.removeSuffix(".jar")

@Composable
private fun FabricApiCard(
    game: String,
    fabricPicked: Boolean,
    autoSelect: Boolean,
    pickedName: String?,
    pickedFile: CatalogFile?,
    onPick: (CatalogFile?) -> Unit,
) {
    val p = pclPalette
    var retry by remember(game) { mutableIntStateOf(0) }
    var status by remember(game, retry) { mutableStateOf<FabricApiStatus>(FabricApiStatus.Loading) }
    val collapsed = remember(game, retry) { mutableStateOf(true) }
    LaunchedEffect(game, retry) {
        status = try {
            FabricApiStatus.Ready(GameInstaller.fabricApiFiles(game))
        } catch (e: IOException) {
            FabricApiStatus.Failed(e.message ?: "未能读取 Fabric API 版本列表。")
        }
    }
    val files = (status as? FabricApiStatus.Ready)?.files.orEmpty()
    val failure = status as? FabricApiStatus.Failed
    // 选了 Fabric 且开启自动选择时，列表就绪后自动选中最新版（或按已保存文件名回填）。
    LaunchedEffect(fabricPicked, autoSelect, pickedName, files) {
        if (!fabricPicked || !autoSelect || files.isEmpty()) return@LaunchedEffect
        val target = pickedName?.let { n -> files.firstOrNull { it.name == n } } ?: files.first()
        if (pickedFile?.name != target.name) onPick(target)
    }
    var shown by remember(files) { mutableIntStateOf(minOf(20, files.size)) }
    LaunchedEffect(files, collapsed.value) {
        if (!collapsed.value && shown < files.size) {
            delay((PclMotion.CARD_SWAP_DURATION + 60).toLong())
            while (shown < files.size) {
                withFrameNanos { }
                shown = minOf(shown + 20, files.size)
            }
        }
    }
    LaunchedEffect(fabricPicked) { if (!fabricPicked) collapsed.value = true }
    val activeFile = if (fabricPicked && autoSelect) pickedFile ?: pickedName?.let { n -> files.firstOrNull { it.name == n } } else null
    LaunchedEffect(activeFile?.name) { if (activeFile != null) collapsed.value = true }
    val summary = if (!fabricPicked) "需要先安装 Fabric" else when (status) {
        FabricApiStatus.Loading -> if (autoSelect) "自动安装最新版（正在获取列表…）" else "正在获取版本列表…"
        is FabricApiStatus.Ready -> if (files.isNotEmpty()) "可以添加" else "没有可用的版本"
        is FabricApiStatus.Failed -> "获取失败，可重试"
    }
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val painter = painterResource(R.drawable.pcl_block_fabric)
    PclCard(
        title = "Fabric API",
        modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp * fontScale),
        collapsible = fabricPicked && (files.isNotEmpty() || failure != null),
        initiallyCollapsed = true,
        collapsedState = collapsed,
        onToggle = { if (!it) shown = minOf(20, files.size) },
        swapLogoRight = true,
        collapsedContent = {
            if (activeFile != null) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 40.dp * fontScale).padding(start = 132.dp * fontScale, end = 34.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Image(painter, contentDescription = null, modifier = Modifier.size(16.dp), contentScale = ContentScale.FillBounds)
                    Spacer(Modifier.width(6.dp))
                    Text(fabricApiLabel(activeFile), Modifier.weight(1f), style = PclTextStyle.base(p).copy(color = p.gray1),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Box(
                        Modifier.size(28.dp).clip(RoundedCornerShape(3.dp))
                            .clickable(role = Role.Button) { onPick(null) }
                            .semantics { contentDescription = "取消选择 Fabric API" },
                        contentAlignment = Alignment.Center,
                    ) { PclFittedIcon(PclIcons.close, p.gray1, 10f) }
                }
            } else Text(
                summary,
                Modifier.padding(start = 132.dp * fontScale, top = 11.dp * fontScale, end = 32.dp),
                style = PclTextStyle.base(p).copy(color = p.gray2),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        contentPadding = PaddingValues(start = 20.dp, top = 40.dp * fontScale, end = 18.dp, bottom = 15.dp),
    ) {
        if (failure != null) {
            PclText(failure.message, color = p.redDark)
            Spacer(Modifier.height(6.dp))
            PclButton("重试", onClick = { retry++ })
        } else if (files.isNotEmpty()) {
            for (i in 0 until shown) {
                val file = files[i]
                val title = fabricApiLabel(file)
                val info = file.publishedAt?.take(10)
                key(file.name) {
                    val chosen = activeFile?.name == file.name
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 42.dp).clip(RoundedCornerShape(3.dp))
                            .background(if (chosen) p.color7 else Color.Transparent)
                            .clickable(role = Role.Button) { onPick(if (chosen) null else file) }
                            .padding(start = 7.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Image(painter, contentDescription = null, modifier = Modifier.size(31.dp, 32.dp),
                            contentScale = ContentScale.FillBounds)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f).padding(bottom = 2.dp)) {
                            Text(title, style = PclTextStyle.listTitle(p), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (info != null) Text(info, style = PclTextStyle.listInfo(p),
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (chosen) Text("已选择", style = PclTextStyle.listInfo(p).copy(color = p.color2))
                    }
                }
            }
        }
    }
}

@Composable
private fun VanillaInstallSourceCard(source: VanillaLoaderSource, onSelect: (VanillaLoaderSource) -> Unit) {
    val p = pclPalette
    val scope = rememberCoroutineScope()
    var probing by remember { mutableStateOf(false) }
    var probeSummary by remember { mutableStateOf<String?>(null) }
    PclCard(
        title = "下载源",
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = 20.dp, top = 40.dp, end = 18.dp, bottom = 15.dp),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val inline = maxWidth >= 210.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            val combo: @Composable (Modifier) -> Unit = { modifier ->
                PclDownloadComboBox(source, VanillaLoaderSource.entries, { it.label },
                    modifier.semantics { contentDescription = "版本列表查询源" }, onSelect = onSelect)
            }
            val probe: @Composable () -> Unit = {
                PclButton(
                    text = if (probing) "测速中…" else "测速选最快",
                    enabled = !probing,
                    onClick = {
                        if (probing) return@PclButton
                        probing = true
                        probeSummary = null
                        scope.launch {
                            val result = VanillaLoaderCatalog.probeFastestSource()
                            probing = false
                            val offText = result.officialMs?.let { "${it}ms" } ?: "超时"
                            val mirText = result.mirrorMs?.let { "${it}ms" } ?: "超时"
                            probeSummary = "官方 $offText · BMCLAPI $mirText → 已选「${result.recommended.label}」"
                            onSelect(result.recommended)
                        }
                    },
                )
            }
            if (inline) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    combo(Modifier.weight(1f))
                    probe()
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    combo(Modifier.fillMaxWidth())
                    probe()
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        val description = when (source) {
            VanillaLoaderSource.Auto -> "自动：优先查官方；Forge / NeoForge / Fabric 官方失败自动回退 BMCLAPI，OptiFine 使用 BMCLAPI。"
            VanillaLoaderSource.Official -> "官方：只查询已接入的官方版本列表。"
            VanillaLoaderSource.Mirror -> "镜像：只查询已接入的 BMCLAPI 镜像版本列表。"
        }
        PclText(description, color = p.gray2, fontSize = 12)
        probeSummary?.let { summary ->
            PclText(summary, Modifier.padding(top = 6.dp), color = p.color2, fontSize = 12)
        }
    }
}

private val installableLoaders = setOf(VanillaLoader.Forge, VanillaLoader.NeoForge, VanillaLoader.Fabric, VanillaLoader.Quilt, VanillaLoader.OptiFine)

/**
 * 与当前选择冲突的加载器：Forge / NeoForge / Fabric / Quilt 互斥；OptiFine 只能与 Forge 同装；
 * Cleanroom 与其他全部互斥。返回 null 表示可以选。
 */
internal fun loaderConflict(loader: VanillaLoader, main: VanillaLoader?, optiFine: Boolean): VanillaLoader? = when (loader) {
    VanillaLoader.OptiFine -> main?.takeIf { it != VanillaLoader.Forge }
    VanillaLoader.Cleanroom -> main ?: VanillaLoader.OptiFine.takeIf { optiFine }
    VanillaLoader.Forge -> main?.takeIf { it != loader }
    else -> main?.takeIf { it != loader } ?: VanillaLoader.OptiFine.takeIf { optiFine }
}

internal fun defaultInstallName(game: String, loader: VanillaLoader?, loaderVersion: String?, optiFine: String? = null): String {
    var raw = if (loader == null || loaderVersion == null) game else "$game-${loader.name}-${loaderVersion.removePrefix("$game-")}"
    if (optiFine != null) raw += "-OptiFine_" + optiFine.trim().replace(' ', '_')
    return raw.map { if (it.isLetterOrDigit() && it.code < 128 || it in "._+-") it else '_' }.joinToString("").take(64)
}

/** 下载与整合包导出页共用的底部操作按钮。 */
@Composable
internal fun PclFooterAction(label: String, icon: ImageVector, enabled: Boolean, modifier: Modifier, onStart: () -> Unit) {
    val p = pclPalette

    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val base = if (enabled) p.color3 else p.gray4
    Row(
        modifier.height(36.dp).shadow(if (enabled) 3.dp else 0.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp))
            .background(if (pressed) p.color2 else base)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onStart)
            .semantics { contentDescription = label }
            .padding(horizontal = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PclFittedIcon(icon, Color.White, 15f)
        Spacer(Modifier.width(10.dp))
        PclText(label, color = Color.White, fontSize = 14)
    }
}
