/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 首页启动面板。
 */
package dev.zpcl.nextlab

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.zpcl.nextlab.pcltheme.PclDimens
import dev.zpcl.nextlab.pcltheme.PclMotion
import dev.zpcl.nextlab.pcltheme.PclTextStyle
import dev.zpcl.nextlab.pcltheme.pclPalette

/** PCL2 PanLaunching 样式的启动进度面板，用真实自检状态填充。 */
/**
 * `PanLaunching`（`PageLaunchLeft.xaml:73-155`）一比一复刻的启动进度页。
 *
 * 原版结构自上而下：
 *   MyLoading（高 50、上 10 下 5）
 *   标题 FontSize=20、Margin="15,10,15,0"，SkewTransform AngleX=-3
 *   版本名 FontSize=13.5、Margin="40,5,40,0"，同样斜切
 *   进度条 Height=4、Margin="30,12,30,27"，完成段 color4→color3 渐变、未完成段 color6@0.6
 *   PanLaunchingInfo 四行：下载支持 / 登录方式 / 启动进度 / 下载速度
 *   PanLaunchingHint「你知道吗」宽 260，上边框正中留缺口
 *   取消按钮 Height=35、Margin="20,0,20,20"
 */
@Composable
internal fun PclLaunchingPage(
    progress: LaunchProgress,
    versionName: String,
    accountLabel: String,
    hint: String,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = pclPalette
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    // 原版：PanLaunching 由 0.8 放大到 1（500ms EaseOutBack-Weak），透明度 150ms 淡入、延后 100ms。
    val launchScale by animateFloatAsState(
        targetValue = if (shown) 1f else 0.8f,
        animationSpec = tween(500, delayMillis = 100, easing = dev.zpcl.nextlab.pcltheme.PclEase.outBackWeak),
        label = "pclLaunchScale",
    )
    val launchAlpha by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = tween(150, delayMillis = 100, easing = PclMotion.easeOutFluent),
        label = "pclLaunchAlpha",
    )
    // 原版每 0.1s 刷新一次进度，宽 130ms 的 EaseOutFluent 动画补齐中间帧。
    val launchBar by animateFloatAsState(
        targetValue = progress.fraction.coerceIn(0f, 1f),
        animationSpec = tween(130, easing = PclMotion.easeOutFluent),
        label = "pclLaunchProgress",
    )
    // 只有真的在下载时才显示「下载速度」行（原版按 HasLaunchDownloader 显隐）。
    val downloading = progress.downloading

    Box(modifier.fillMaxSize().graphicsLayer {
        scaleX = launchScale; scaleY = launchScale; alpha = launchAlpha
    }) {
        Column(Modifier.fillMaxSize().padding(bottom = 55.dp)
            .wrapContentHeight(androidx.compose.ui.BiasAlignment.Vertical(0.2f))
            .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 5.dp).height(50.dp), contentAlignment = Alignment.Center) {
                PclLoadingPickaxe()
            }
            Text("正在启动游戏", style = PclTextStyle.base(p).copy(fontSize = 20.sp,
                textGeometricTransform = androidx.compose.ui.text.style.TextGeometricTransform(skewX = -0.0524f)),
                color = p.color3, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(start = 15.dp, end = 15.dp, top = 10.dp))
            Text(versionName, style = PclTextStyle.base(p).copy(fontSize = 13.5.sp,
                textGeometricTransform = androidx.compose.ui.text.style.TextGeometricTransform(skewX = -0.0524f)),
                color = p.color3, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(start = 40.dp, end = 40.dp, top = 5.dp))
            androidx.compose.foundation.Canvas(Modifier.fillMaxWidth()
                .padding(start = 30.dp, end = 30.dp, top = 12.dp, bottom = 27.dp).height(4.dp)
                .semantics { progressBarRangeInfo = ProgressBarRangeInfo(progress.fraction, 0f..1f) }) {
                drawRect(p.color6.copy(alpha = 0.6f))
                val width = size.width * launchBar
                if (width > 0f) drawRect(Brush.horizontalGradient(0f to p.color4, 0.6f to p.color3, 1f to p.color3, endX = width),
                    size = androidx.compose.ui.geometry.Size(width, size.height))
            }
            val rows = buildList {
                add("当前步骤" to progress.stageText)
                add("验证方式" to accountLabel)
                add("启动进度" to progress.percentText)
                if (downloading) add("下载速度" to formatLaunchSpeed(progress.speed))
            }
            val infoStyle = PclTextStyle.base(p).copy(fontSize = 12.5.sp, lineHeight = 15.sp)
            Row(Modifier.widthIn(max = 260.dp).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(15.dp)) {
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    rows.forEach { (label, _) -> Text(label, style = infoStyle, color = p.color1.copy(alpha = 0.5f), maxLines = 1) }
                }
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    rows.forEach { (_, value) -> Text(value, style = infoStyle, color = p.color1, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
            if (hint.isNotBlank()) {
                Spacer(Modifier.height(16.dp))
                PclLaunchingHint(hint)
            }
        }
        PclButton("取消", Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            .padding(start = 15.dp, end = 15.dp, bottom = 14.dp), height = 35.dp, onClick = onCancel)
    }
}

/** `PanLaunchingHint`：宽 260，上边框在正中留 72 宽缺口，「你知道吗」压在缺口上。 */
@Composable
private fun PclLaunchingHint(hint: String) {
    val p = pclPalette
    Box(Modifier.width(260.dp).padding(bottom = 2.dp), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.fillMaxWidth().padding(top = 8.dp).drawWithCache {
            val stroke = 1.dp.toPx()
            val notch = 72.dp.toPx()
            val left = (size.width - notch) / 2
            val line = p.gray5.copy(alpha = 0.5f)
            onDrawBehind {
                drawLine(line, Offset(0f, stroke / 2), Offset(left, stroke / 2), stroke)
                drawLine(line, Offset(left + notch, stroke / 2), Offset(size.width, stroke / 2), stroke)
                drawLine(line, Offset(stroke / 2, 0f), Offset(stroke / 2, size.height), stroke)
                drawLine(line, Offset(size.width - stroke / 2, 0f), Offset(size.width - stroke / 2, size.height), stroke)
                drawLine(line, Offset(0f, size.height - stroke / 2), Offset(size.width, size.height - stroke / 2), stroke)
            }
        }.padding(start = 11.dp, end = 11.dp, top = 13.dp, bottom = 10.dp)) {
            Text(hint, fontSize = 12.5.sp, color = p.color1, lineHeight = 18.sp,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }
        Text("你知道吗", fontSize = 12.5.sp, color = p.gray5.copy(alpha = 0.5f),
            modifier = Modifier.background(p.sidebarBackground).padding(horizontal = 8.dp))
    }
}

/** 与 PCL2 `StringUtils.FormatByteSize` 同口径的下载速度文字。 */
internal fun formatLaunchSpeed(bytesPerSecond: Long): String {
    if (bytesPerSecond <= 0) return "0 B/s"
    val units = listOf("B", "KB", "MB", "GB")
    var value = bytesPerSecond.toDouble()
    var index = 0
    while (value >= 1024 && index < units.lastIndex) { value /= 1024; index++ }
    val text = if (value >= 100 || index == 0) "%.0f".format(value) else "%.1f".format(value)
    return "$text ${units[index]}/s"
}


@Composable
private fun LaunchInfoRow(label: String, value: String) {
    val p = pclPalette
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Text(label, fontSize = 12.5.sp, color = p.gray3, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(15.dp))
        Text(value, fontSize = 12.5.sp, color = p.color1, modifier = Modifier.weight(1f))
    }
}

/**
 * PCL2 `PanLaunching` 样式的自检进度页（内置引擎用），用真实自检状态填充。
 * 布局与 [PclLaunchingPage] 同一套规格，只是把四行信息换成自检的两行。
 */
@Composable
internal fun PclLaunchFeedback(
    preview: Boolean,
    stage: String,
    verifiedReceipt: Boolean,
    onClose: () -> Unit,
) {
    val p = pclPalette
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val enterScale by animateFloatAsState(
        targetValue = if (shown) 1f else 0.8f,
        animationSpec = tween(400, easing = PclMotion.easeOutBack),
        label = "pclLaunchScale",
    )
    val enterAlpha by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = tween(100, easing = PclMotion.easeOutFluent),
        label = "pclLaunchAlpha",
    )
    // 两个验收条件：收到匹配的回执、确认 JLI 正常返回。预览不显示进度。
    val confirmed = if (verifiedReceipt) 0.5f else 0f
    val progress by animateFloatAsState(
        targetValue = confirmed,
        animationSpec = tween(300, easing = PclMotion.easeOutFluent),
        label = "pclLaunchProgress",
    )
    BoxWithConstraints(Modifier.fillMaxSize().background(p.sidebarBackground), contentAlignment = Alignment.Center) {
        val viewport = maxHeight
        Column(
            modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth()
                .verticalScroll(rememberScrollState()).heightIn(min = viewport)
                .padding(horizontal = 20.dp)
                .graphicsLayer { scaleX = enterScale; scaleY = enterScale; alpha = enterAlpha },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(1f))
            PclLoadingPickaxe()
            Spacer(Modifier.height(8.dp))
            Text(
                text = if (preview) "镐子动画预览" else "正在进行 Java 自检",
                fontSize = 20.sp, fontWeight = FontWeight.Bold, color = p.color3, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (preview) "经典启动反馈" else "Java 17 · 内置引擎",
                fontSize = 13.5.sp, color = p.color3, textAlign = TextAlign.Center,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            )
            Spacer(Modifier.height(14.dp))
            val track = if (preview) Modifier else Modifier.semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(confirmed, 0f..1f)
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 30.dp).height(4.dp).then(track)) {
                if (!preview && progress > 0f) {
                    Box(Modifier.weight(progress).fillMaxHeight().background(Brush.horizontalGradient(listOf(p.color4, p.color3))))
                }
                Box(Modifier.weight(1f - progress).fillMaxHeight().background(p.color6.copy(alpha = 0.6f)))
            }
            Spacer(Modifier.height(22.dp))
            LaunchInfoRow("当前步骤", if (preview) "仅预览，不运行自检" else stage)
            Spacer(Modifier.height(4.dp))
            LaunchInfoRow("登录方式", if (preview) "不适用" else "无需账号")
            Spacer(Modifier.height(18.dp))
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp)
                    .border(1.dp, p.gray5.copy(alpha = 0.5f), RoundedCornerShape(3.dp))
                    .padding(horizontal = 11.dp, vertical = 9.dp),
            ) {
                Text("你知道吗？", color = p.gray2, fontSize = 12.5.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
                Spacer(Modifier.height(5.dp))
                Text(
                    text = if (preview) "镐子会循环敲击，关闭后回到引擎页。"
                    else "这只运行随包的 Java 自检程序，不会启动 Minecraft。返回引擎页不会中止自检。",
                    color = p.color1, fontSize = 12.5.sp, lineHeight = 18.sp,
                )
            }
            Spacer(Modifier.weight(1f))
            PclButton(
                text = if (preview) "关闭预览" else "返回引擎页",
                modifier = Modifier.fillMaxWidth(), height = 35.dp, onClick = onClose,
            )
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
internal fun Modifier.pclBodyWash(): Modifier {
    val stops = pclPalette.bodyGradient
    return drawWithCache {
        // Classic PclShell diagonal wash; cache the shader until constraints or palette change.
        val brush = Brush.linearGradient(0f to stops[0], (0.5f / 1.2f) to stops[1], 1f to stops[2],
            start = Offset(size.width * 0.9f, 0f), end = Offset(size.width * 0.1f, size.height))
        onDrawBehind { drawRect(brush = brush, size = size) }
    }
}

private const val URL_MS_BUY = "https://www.xbox.com/games/store/minecraft-java-bedrock-edition-for-pc/9nxp44l49shj"
private const val URL_MS_SITE = "https://www.minecraft.net"

/** 启动按钮内嵌的版本提示（PCL 的 LabVersion）：「26.2, Fabric - 0.20.1（实例名）」。 */
internal fun launchVersionHint(state: DeskState): String {
    val p = state.activeProfile ?: return "尚未安装任何游戏版本"
    val info = state.info(p)
    if (p.version == RustGame.VERSION) return p.name
    return if (!info.installed) "${p.name}（未安装）" else "${info.summary}（${p.name}）"
}

/**
 * PageLaunchLeft：登录方式胶囊 → 居中的登录面板（正版：人像 + 账号下拉 + 登录；离线：方块头像 + 游戏用户名）
 * → 54dp 启动按钮（内嵌版本提示）→ 版本选择 / 版本设置。排版参照 ZPCL 的 PclHomeInput。
 */
@Composable
internal fun PclLaunchLeftColumn(state: DeskState, actions: DeskActions, modifier: Modifier, viewport: Dp) {
    val p = pclPalette
    val context = LocalContext.current
    val profile = state.activeProfile
    // 版本设置 → 服务器 → 登录方式：限定后只显示对应的那一枚胶囊。
    val loginOptions = remember(profile?.version, state.versionToken) {
        profile?.let { VersionSettings.read(context, it.version) } ?: VersionOptions()
    }
    val rule = loginOptions.login
    val server = if (rule.thirdParty) YggdrasilAuth.normalize(loginOptions.authServer) else null
    val thirdParty = if (profile?.version == RustGame.VERSION && rule.thirdParty)
        state.thirdParty.forServer(server) else state.thirdParty
    val offline = when (rule) {
        LoginRule.MICROSOFT_ONLY -> false
        LoginRule.OFFLINE_ONLY -> true
        else -> state.localMode
    }
    var name by remember(state.displayName) { mutableStateOf(state.displayName) }
    var pickingAccount by remember { mutableStateOf(false) }
    // 第三方登录的当前输入：PCL2 是在点「启动游戏」时才拿页面上的邮箱密码去登录，
    // 所以这里由面板实时上报，启动按钮直接用它。
    var thirdPartyInput by remember(profile?.version, server) { mutableStateOf(ThirdPartyInput()) }
    LaunchedEffect(state.microsoftActiveId, state.loggingIn) {
        if (state.microsoftActiveId != null && !state.loggingIn) pickingAccount = false
    }
    Column(modifier.verticalScroll(rememberScrollState()).heightIn(min = viewport)) {
        // PCL2 的 PageLaunchLeft 结构：
        //   Row0 = PanTypeOne（圆角胶囊，显示当前登录方式；第三方时是服务器名）
        //         / PanType（正版/离线胶囊，仅「正版或离线」模式显示）
        //   Row1 = PanLogin（登录表单，竖直居中）
        //   Row2 = BtnLaunch（启动游戏）
        //   Row3 = BtnVersion / BtnMore（版本选择 / 版本设置）
        if (rule.thirdParty) {
            // 第三方登录：登录方式已被版本设定限定，PanType 不显示，
            // 顶部改成 PanTypeOne 胶囊，内容是服务器名（PageLaunchLeft.xaml.vb:352-363）。
            val options = profile?.let { VersionSettings.read(context, it.version) }
                ?: VersionSettings.read(context, "")
            val serverLabel = options.authName.trim().ifEmpty { "第三方登录" }
            Box(Modifier.fillMaxWidth().padding(top = 22.dp), contentAlignment = Alignment.Center) {
                Row(
                    Modifier.clip(RoundedCornerShape(13.dp))
                        .background(p.semiTransparent)
                        .heightIn(min = 27.dp, max = 27.dp)
                        .padding(start = 12.dp, end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PclFittedIcon(PclIcons.loginCard, p.color3, 16f)
                    Spacer(Modifier.width(15.dp))
                    Text(serverLabel,
                        style = PclTextStyle.base(p).copy(fontSize = 14.sp, color = p.color3))
                }
            }
        } else {
            Spacer(Modifier.height(22.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).selectableGroup(),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                if (rule != LoginRule.OFFLINE_ONLY) PclPillButton(text = "正版", checked = !offline, logo = PclIcons.loginMicrosoft,
                    logoScale = 1f, highlight = true, modifier = Modifier.padding(horizontal = 4.dp),
                    onClick = { actions.setLocalMode(false) })
                if (rule != LoginRule.MICROSOFT_ONLY) PclPillButton(text = "离线", checked = offline, logo = PclIcons.loginOffline,
                    logoScale = 0.85f, highlight = true, modifier = Modifier.padding(horizontal = 4.dp),
                    onClick = { actions.setLocalMode(true) })
            }
            Spacer(Modifier.height(12.dp))
        }

        val center = if (viewport >= 320.dp) Modifier.weight(1f) else Modifier
        Column(center.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            if (rule.thirdParty) {
                // 第三方登录：已登录就显示账号面板（头像 + 角色名 + 切换/退出），
                // 与正版面板同一套结构（PCL2 的 PageLoginAuthSkin）；未登录才显示表单。
                val options = profile?.let { VersionSettings.read(context, it.version) }
                    ?: VersionSettings.read(context, "")
                val active = thirdParty.active
                if (active != null) {
                    androidx.compose.runtime.key(active.id) {
                        PclThirdPartyAccountPanel(
                            account = active,
                            // 铅笔 = 换角色：回到表单，账号仍在列表里可再选。
                            onSwitch = { actions.logoutThirdParty() },
                            // 出口 = 退出登录：也回到表单。账号保留在列表里——
                            // 用户只是想换个号，不该被迫删掉已保存的账号。
                            onLogout = { actions.logoutThirdParty() },
                        )
                    }
                } else {
                    androidx.compose.runtime.key(profile?.version, server) { PclThirdPartyLoginPanel(
                        state = thirdParty,
                        serverName = options.authName.trim().ifEmpty { "第三方" },
                        defaultServer = options.authServer,
                        registerUrl = options.authRegister,
                        onInputChanged = { thirdPartyInput = it },
                        onSelect = actions::selectThirdParty,
                        onRemove = actions::removeThirdParty,
                        onOpenRegister = actions::openUrl,
                    ) }
                }
            } else if (!offline && state.activeAccount != null && !state.loggingIn && !pickingAccount) {
                val account = checkNotNull(state.activeAccount)
                androidx.compose.runtime.key(account.id) {
                    PclMicrosoftAccountPanel(account, actions) { pickingAccount = true }
                }
            } else if (!offline) {
                // PageLoginMs：40dp 人像、25 间距、[账号下拉 + 登录]、30 间距、两条 0.3 透明度的外链。
                PclFittedIcon(PclIcons.personFill, p.color2.copy(alpha = 0.7f), maxWidth = 40f, maxHeight = 40f)
                Spacer(Modifier.height(25.dp))
                PclMicrosoftLoginPanel(state, actions) { pickingAccount = false }
                Spacer(Modifier.height(30.dp))
                Row(Modifier.graphicsLayer { alpha = 0.3f }, horizontalArrangement = Arrangement.spacedBy(30.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    PclTextAction("»  购买正版") { actions.openUrl(URL_MS_BUY) }
                    PclTextAction("»  前往官网") { actions.openUrl(URL_MS_SITE) }
                }
            } else {
                // PageLoginLegacy：方块头像 + 可输入的「游戏用户名」下拉（记住输入过的名字）。
                PclOfflineSkinAvatar(name, actions)
                Spacer(Modifier.height(15.dp))
                PclEditableCombo(name, "游戏用户名", state.offlineNames, Modifier.fillMaxWidth(),
                    onChange = { name = it }, onCommit = { if (it.isNotBlank() && it.trim() != state.displayName) actions.setPlayerName(it) })
            }
        }
        // BtnLaunch：Height=54、Padding="30,0,30,15"，LabVersion 叠在按钮内部下沿（Margin="35,0,35,10"、11 号、Gray3）。
        Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(PclDimens.launchButtonHeight)) {
            PclButton(text = "启动游戏", colorState = PclColorState.Highlight, enabled = profile != null,
                height = PclDimens.launchButtonHeight, contentPadding = PaddingValues(start = 30.dp, end = 30.dp, bottom = 15.dp),
                modifier = Modifier.fillMaxWidth()) {
                when {
                    // 第三方登录：PCL2 把登录放在启动流程里（McLoginLoader），
                    // 点「启动游戏」时才拿页面上的邮箱密码去登录，成功后继续启动。
                    rule.thirdParty && thirdParty.activeId == null && thirdPartyInput.complete -> {
                        actions.launchThirdParty(thirdPartyInput.server, thirdPartyInput.email,
                            thirdPartyInput.password, thirdPartyInput.remember)
                    }
                    rule.thirdParty && thirdParty.activeId == null ->
                        PclToastHost.push("请先填写邮箱和密码", PclToastTheme.Blue)
                    rule.thirdParty && thirdParty.loggingIn ->
                        PclToastHost.push("正在登录，完成后会自动继续启动", PclToastTheme.Blue)
                    rule.thirdParty -> actions.launchEmbedded()
                    // 停在「正版」面板却没登录：先让用户登录，不要静默用离线身份进游戏。
                    !offline && state.activeAccount == null -> actions.loginMicrosoft()
                    // 登录还在进行中：再点一次就是「等它跑完」，给个明确反馈而不是没反应。
                    !offline && state.loggingIn -> PclToastHost.push("正在登录，完成后会自动回到这里", PclToastTheme.Blue)
                    offline -> {
                        if (name.isNotBlank() && name.trim() != state.displayName) actions.setPlayerName(name)
                        actions.launchEmbedded()
                    }
                    else -> actions.launchEmbedded()
                }
            }
            Text(text = launchVersionHint(state),
                style = PclTextStyle.base(p).copy(color = p.gray3, fontSize = 11.sp, lineHeight = PclTextStyle.lineHeight(11)),
                textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 35.dp, end = 35.dp, bottom = 10.dp))
        }
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PclButton("版本选择", Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 5.dp)) { actions.navigate(Tab.INSTANCES) }
            PclButton("版本设置", Modifier.weight(1f), enabled = profile != null, contentPadding = PaddingValues(horizontal = 5.dp)) {
                profile?.let { actions.openVersionSettings(it.id) }
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}

/**
 * 正版登录面板（PCL 的 PageLoginMs）。
 *
 * 三种状态：
 *  - 空闲：账号下拉（已有账号 + 「添加新账号」）+「登录」按钮；
 *  - 进行中：当前步骤文字 + 取消；
 *  - 等待授权：把设备码大字显示出来（可点复制），并说明「浏览器里输入这串码」。
 *
 * 令牌从不经过这里：本组件的入参只有账号名与 id。
 */
@Composable
private fun PclMicrosoftLoginPanel(state: DeskState, actions: DeskActions, onSelected: () -> Unit) {
    val p = pclPalette
    val accounts = state.microsoftAccounts
    var selected by remember(accounts, state.microsoftActiveId) {
        mutableStateOf(state.microsoftActiveId ?: accounts.firstOrNull()?.id ?: NEW_ACCOUNT)
    }
    val step = state.microsoftLogin
    val code = state.microsoftDeviceCode
    val loggingIn = step != null

    if (loggingIn) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                step.label,
                style = PclTextStyle.base(p).copy(color = p.color1, fontSize = 13.5.sp),
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
            )
            if (code != null) {
                Spacer(Modifier.height(10.dp))
                // 设备码是给人抄的：等宽、字号放大、可点复制（点一下就给绿色提示，不然用户以为没反应）。
                Box(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp)
                        .border(1.dp, p.color3, RoundedCornerShape(3.dp)).background(p.halfWhite, RoundedCornerShape(3.dp))
                        .clickable(role = Role.Button) { actions.copyDeviceCode() }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        code,
                        style = PclTextStyle.base(p).copy(color = p.color2, fontSize = 22.sp, fontWeight = FontWeight.Bold),
                        letterSpacing = 2.sp,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "已在浏览器打开授权页：输入上面这串码并登录 Microsoft 账号，完成后会自动继续。点这里的码可复制。",
                    style = PclTextStyle.base(p).copy(color = p.gray3, fontSize = 11.sp, lineHeight = PclTextStyle.lineHeight(11)),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
            PclButton("取消登录", Modifier.width(96.dp), height = 28.dp, contentPadding = PaddingValues(0.dp),
                onClick = actions::cancelMicrosoftLogin)
        }
        return
    }

    if (!MicrosoftAuth.isConfigured) {
        PclHint(
            "此构建没有配置微软客户端 ID，正版登录不可用。请用随正式包发布的版本，或按文档配置 .oauth_client_id.txt 后重新构建。",
            Modifier.fillMaxWidth(), PclHintTheme.Red,
        )
        Spacer(Modifier.height(8.dp))
    }

    val options = accounts.map { it.id } + NEW_ACCOUNT
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        PclDownloadComboBox(
            value = selected,
            options = options,
            label = { id ->
                when {
                    id == NEW_ACCOUNT -> "添加新账号"
                    else -> accounts.firstOrNull { it.id == id }?.let { a ->
                        if (a.expired) "${a.name}（需重新登录）" else a.name
                    } ?: "添加新账号"
                }
            },
            modifier = Modifier.weight(1f),
            enabled = !loggingIn,
            onSelect = { selected = it },
        )
        Spacer(Modifier.width(10.dp))
        PclButton(
            text = if (selected == NEW_ACCOUNT) "登录" else "切换",
            modifier = Modifier.width(60.dp),
            enabled = MicrosoftAuth.isConfigured,
            colorState = PclColorState.Highlight, height = 28.dp, contentPadding = PaddingValues(0.dp),
            onClick = {
                if (selected == NEW_ACCOUNT) actions.loginMicrosoft() else {
                    actions.selectMicrosoftAccount(selected)
                    onSelected()
                }
            },
        )
    }
    if (accounts.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            PclTextAction("»  移除当前账号") { actions.removeMicrosoftAccount(selected) }
        }
    }
    state.activeAccount?.let { account ->
        Spacer(Modifier.height(6.dp))
        Text(
            if (account.expired) "当前账号 ${account.name} 的登录凭据需要刷新，启动游戏时会自动刷新。"
            else "当前账号：${account.name}",
            style = PclTextStyle.base(p).copy(color = p.gray3, fontSize = 11.sp, lineHeight = PclTextStyle.lineHeight(11)),
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** 账号下拉里代表「添加新账号」的那一项；用不可能出现在 UUID 里的串，避免和真实 id 撞。 */
private const val NEW_ACCOUNT = "<new>"

/**
 * 离线头像：从皮肤裁出脸（8,8,8,8）并叠帽子层（40,8,8,8），最近邻放大。默认素材取自 ZPCL 的 Steve / Alex。
 * 点击：打开「离线皮肤」弹窗（选择 / 更换皮肤、手臂模型、恢复默认）。
 */
@Composable
internal fun PclOfflineSkinAvatar(name: String, actions: DeskActions) {
    val context = LocalContext.current
    var token by remember { mutableStateOf(0) }
    val skin by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(null, name, token) {
        value = withContext(Dispatchers.IO) { OfflineSkin.bitmap(context, name) }
    }
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching { OfflineSkin.import(context, uri) }
            .onSuccess { model ->
                token++
                PclToastHost.push("皮肤已保存（${model.label}），下次启动游戏时生效", PclToastTheme.Green)
            }
            .onFailure { actions.notice("无法使用该皮肤", it.message ?: "未知错误") }
    }
    val pick = { picker.launch(arrayOf("image/png")) }
    var dialog by remember { mutableStateOf(false) }
    if (dialog) PclOfflineSkinDialog(name, onPick = pick, onChanged = { token++ }, onDismiss = { dialog = false })
    val p = pclPalette
    val density = androidx.compose.ui.platform.LocalDensity.current
    // ZPCL MySkin：64 外框装 56 的头图；脸内缩 1/18，帽子层铺满 56（最近邻，不做滤波）。
    val pixelSize = with(density) { (64.dp * SKIN_FACE_RATIO).roundToPx() }
    val head = remember(skin, pixelSize) { skin?.let { cropSkinHead(it, pixelSize) } }
    Box(Modifier.size(64.dp)
        .shadow(10.dp, RoundedCornerShape(0.dp),
            ambientColor = p.color2.copy(alpha = 0.2f), spotColor = p.color2.copy(alpha = 0.2f))
        .background(p.semiTransparent)
        .clickable(role = Role.Button, onClickLabel = "设置离线皮肤") { dialog = true }
        .semantics { contentDescription = "离线头像" },
        contentAlignment = Alignment.Center) {
        if (head != null) {
            androidx.compose.foundation.Image(head.asImageBitmap(), contentDescription = null,
                modifier = Modifier.size(64.dp * SKIN_FACE_RATIO),
                filterQuality = androidx.compose.ui.graphics.FilterQuality.None)
        }
    }
}

/** 离线皮肤设置（MyMsgText 版式）：选择 / 更换皮肤、手臂模型、恢复默认。 */
@Composable
private fun PclOfflineSkinDialog(name: String, onPick: () -> Unit, onChanged: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val custom = remember { OfflineSkin.hasCustom(context) }
    var model by remember { mutableStateOf(OfflineSkin.model(context)) }
    PclMsgDialog(title = "离线皮肤", onDismiss = onDismiss, buttons = { msg ->
        PclMsgButton(if (custom) "更换皮肤" else "选择皮肤", PclColorState.Highlight) { msg.close(onPick) }
        if (custom) PclMsgButton("恢复默认", PclColorState.Red) {
            msg.close { OfflineSkin.reset(context); onChanged(); PclToastHost.push("已恢复默认皮肤", PclToastTheme.Blue) }
        }
        PclMsgButton(if (custom) "完成" else "取消") { msg.close() }
    }) {
        if (custom) {
            PclMsgText("正在使用自定义皮肤。启动游戏时会通过本机皮肤服务（authlib-injector）加载，单人游戏和局域网里都能看到。")
            PclMsgText("手臂模型：", fontSize = 14)
            androidx.compose.foundation.layout.Row(Modifier.padding(start = PclDimens.msgBodyStart, bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                for (m in OfflineSkin.Model.entries) {
                    PclRadioBox(m.label, model == m) { if (it) { model = m; OfflineSkin.setModel(context, m) } }
                }
            }
        } else {
            val arm = if (OfflineSkin.defaultSlim(name)) "Alex" else "Steve"
            PclMsgText("当前使用默认皮肤（由用户名决定，现在是 $arm）。\n" +
                "选择一张 64×64 或 64×32 的 PNG 皮肤即可替换，下次启动游戏时生效。", last = true)
        }
    }
}

internal const val SKIN_FACE_RATIO = 56f / 64f

/** 头像几何（像素）：脸层目标区间 [inset, end)，帽子层铺满 [0, size)。 */
internal data class SkinHeadGeometry(val size: Int, val faceInset: Int, val faceEnd: Int, val srcUnit: Int, val hatSrcX: Int)

internal fun skinHeadGeometry(skinWidth: Int, pixelSize: Int): SkinHeadGeometry {
    val inset = Math.round(pixelSize / 18.0).toInt()
    val unit = Math.round(8 * skinWidth / 64.0f)
    return SkinHeadGeometry(pixelSize, inset, pixelSize - inset, unit, Math.round(40 * skinWidth / 64.0f))
}

internal fun cropSkinHead(skin: android.graphics.Bitmap, pixelSize: Int): android.graphics.Bitmap {
    val g = skinHeadGeometry(skin.width, pixelSize)
    val headPaint = android.graphics.Paint().apply { isFilterBitmap = false; isAntiAlias = false }
    val out = android.graphics.Bitmap.createBitmap(pixelSize, pixelSize, android.graphics.Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(out)
    c.drawBitmap(skin, android.graphics.Rect(g.srcUnit, g.srcUnit, g.srcUnit * 2, g.srcUnit * 2),
        android.graphics.RectF(g.faceInset.toFloat(), g.faceInset.toFloat(), g.faceEnd.toFloat(), g.faceEnd.toFloat()), headPaint)
    c.drawBitmap(skin, android.graphics.Rect(g.hatSrcX, g.srcUnit, g.hatSrcX + g.srcUnit, g.srcUnit * 2),
        android.graphics.RectF(0f, 0f, pixelSize.toFloat(), pixelSize.toFloat()), headPaint)
    return out
}

internal fun pickLaunchTip(): String = launchTips.random()

private val launchTips = listOf(
    "版本设置里可以给每个版本单独设置内存、Java 与游戏参数，它们会叠加在全局设置之上。",
    "开启版本隔离后，每个版本的存档、Mod 与设置都放在 versions/<版本名> 里，互不影响。",
    "下载失败时直接重试即可，已下载且校验通过的文件会自动跳过。",
    "在「版本设置 → 设置 → 服务器」里填上地址，启动后会自动进入那个服务器。",
    "版本列表里点 ♡ 可以把常玩的版本放进收藏夹，它会显示在最上面。",
    "离线模式的用户名只在本机生效，不能用来登录正版服务器。",
    "启动日志保存在游戏目录的 zpcl-latest.log，出问题时可以把它发给作者。",
)

/** PageLaunchRight：按「设置 → 个性化 → 主页」分派。 */
@Composable
internal fun PclLaunchRightColumn(state: DeskState, actions: DeskActions, modifier: Modifier) {
    when (PclPersonalize.homeType) {
        PclHomeType.DEFAULT -> PclLaunchDefaultHome(state, actions, modifier)
        PclHomeType.EMPTY -> Box(modifier)
        PclHomeType.PRESET -> {
            val tip = remember(PclPersonalize.homeVersion) { launchTips.random() }
            PclPageScroll(modifier) {
                PclCard(modifier = Modifier.fillMaxWidth(), title = "你知道吗？",
                    contentPadding = PaddingValues(start = 25.dp, top = 40.dp, end = 23.dp, bottom = 15.dp),
                    titleAccessory = { PclTextAction("换一条", Modifier.padding(end = 8.dp, top = 2.dp)) { PclPersonalize.homeChanged() } }) {
                    PclText(tip)
                }
            }
        }
        PclHomeType.LOCAL, PclHomeType.ONLINE -> PclCustomHome(modifier)
    }
}

/** 默认主页：快速进入服务器（读当前版本的 servers.dat）/ 你知道吗 / 启动日志。 */
@Composable
private fun PclLaunchDefaultHome(state: DeskState, actions: DeskActions, modifier: Modifier) {
    val p = pclPalette

    val profile = state.activeProfile
    val contentPad = PaddingValues(start = 20.dp, top = 40.dp, end = 20.dp, bottom = 15.dp)
    val tip = remember { launchTips.random() }
    PclPageScroll(modifier) {
        if (profile?.version == RustGame.VERSION) {
            PclCard(modifier = Modifier.fillMaxWidth(), title = "Minecraft 26.3 · Rust", contentPadding = contentPad) {
                PclText("特殊版本 · ARM64", color = p.gray2)
                PclText("与 Java 版分开管理存档。要加入服务器，请在游戏内连接。", Modifier.padding(vertical = 8.dp))
            }
            return@PclPageScroll
        }
        if (profile == null) {
            PclCard(modifier = Modifier.fillMaxWidth(), title = "快速进入服务器", contentPadding = contentPad) {
                PclHint("还没有选择游戏版本。先在左侧选择版本，再添加服务器。", theme = PclHintTheme.Blue)
            }
        } else PclServerCard(profile, state, actions, home = true)
        PclCard(modifier = Modifier.fillMaxWidth(), title = "你知道吗？",
            contentPadding = PaddingValues(start = 25.dp, top = 40.dp, end = 23.dp, bottom = 15.dp)) {
            PclText(tip)
        }
        PclCard(modifier = Modifier.fillMaxWidth(), title = "启动日志",
            contentPadding = PaddingValues(start = 20.dp, top = 38.dp, end = 20.dp, bottom = 18.dp),
            titleAccessory = if (state.launchLog != null) ({
                PclTextAction("清空", Modifier.padding(end = 8.dp, top = 2.dp), onClick = actions::clearLaunchLog)
            }) else null) {
            val log = state.launchLog
            if (log == null) PclText("暂无日志，启动一次游戏后这里会显示日志内容。", color = p.gray2, fontSize = 12)
            else {
                PclText("上次启动日志（最后 ${log.lines().size} 行）", color = p.gray2, fontSize = 12)
                Spacer(Modifier.height(6.dp))
                Text(log, style = PclTextStyle.base(p).copy(color = p.color1, fontSize = 11.sp, lineHeight = 15.sp,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth().background(p.color7.copy(alpha = 0.5f), RoundedCornerShape(3.dp))
                        .horizontalScroll(rememberScrollState()).padding(8.dp))
            }
        }
    }
}
