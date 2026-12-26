/* SPDX-License-Identifier: GPL-3.0-or-later
 * 布局及图标取自 ZPCL 自有的 PclMicrosoftAccountPanel / PageLoginMsSkin。
 */
package dev.zpcl.nextlab

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import dev.zpcl.nextlab.pcltheme.pclPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import dev.zpcl.nextlab.pcltheme.PclTextStyle

@Composable
internal fun PclMicrosoftAccountPanel(account: MicrosoftAccountSummary, actions: DeskActions, onSwitch: () -> Unit) {
    val p = pclPalette
    val context = LocalContext.current
    var refresh by remember(account.id) { mutableIntStateOf(0) }
    var menu by remember(account.id) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    var pending by remember(account.id) { mutableStateOf<MicrosoftSkin.Import?>(null) }
    var busy by remember(account.id) { mutableStateOf(false) }
    var downloadRefresh by remember(account.id) { mutableStateOf(false) }
    var capeChoices by remember(account.id) { mutableStateOf<List<MicrosoftCapes.Cape>?>(null) }

    fun loadCapes(showChooser: Boolean) {
        if (busy) return
        busy = true
        val progress = if (showChooser) "正在获取披风列表，请稍候……" else "正在刷新披风列表……"
        PclToastHost.push(progress, PclToastTheme.Blue)
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { MicrosoftCapes.load(context, account.id) } }
            busy = false
            result.onSuccess {
                if (showChooser) capeChoices = it
                else PclToastHost.push("已刷新披风列表！", PclToastTheme.Green)
            }.onFailure { actions.notice(if (showChooser) "获取披风列表失败" else "刷新披风列表失败", capeErrorText(it)) }
        }
    }
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null && !busy) scope.launch {
            busy = true
            val result = withContext(Dispatchers.IO) { runCatching { MicrosoftSkin.readImport(context, uri) } }
            busy = false
            result.onSuccess { pending = it }
                .onFailure { actions.notice("无法使用该皮肤", it.message ?: "无法读取图片，请重新选择。") }
        }
    }
    val savePicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("image/png")
    ) { uri ->
        if (uri != null && !busy) scope.launch {
            busy = true
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val skin = MicrosoftSkin.bitmap(context, account.id) ?: error("无法读取当前皮肤。")
                    val written = context.contentResolver.openOutputStream(uri)?.use {
                        skin.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                    }
                    check(written == true)
                }
            }
            busy = false
            if (result.isSuccess) PclToastHost.push("皮肤已保存", PclToastTheme.Green)
            else actions.notice("保存皮肤失败", "无法保存当前皮肤，请重试。")
        }
    }
    val pixels = with(LocalDensity.current) { 56.dp.roundToPx() }.coerceAtLeast(1)
    val head by produceState<android.graphics.Bitmap?>(null, account.id, refresh, pixels) {
        val result = withContext(Dispatchers.IO) {
            runCatching { MicrosoftSkin.bitmap(context, account.id, downloadRefresh)?.let { cropSkinHead(it, pixels) } }
        }
        result.getOrNull()?.let { value = it }
        if (refresh > 0 && downloadRefresh) {
            if (result.isFailure) actions.notice("皮肤刷新失败", MicrosoftAuth.explain(result.exceptionOrNull()!!))
            else PclToastHost.push("已刷新正版皮肤", PclToastTheme.Green)
        }
    }
    // ZPCL：头像占 75dp、名字最少 30dp、按钮高 30dp、间隔 13dp。
    Column(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 5.dp).background(p.semiTransparent),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(64.dp).shadow(10.dp, RoundedCornerShape(0.dp),
            ambientColor = p.color2.copy(alpha = 0.2f), spotColor = p.color2.copy(alpha = 0.2f))
            .background(p.semiTransparent)
            .clickable(enabled = !busy, role = Role.Button, onClickLabel = "打开皮肤与披风菜单") { menu = "skin" }
            .semantics { contentDescription = "正版账号头像" }, contentAlignment = Alignment.Center) {
            if (head != null) Image(head!!.asImageBitmap(), null, Modifier.size(56.dp), filterQuality = FilterQuality.None)
            else PclFittedIcon(PclIcons.personFill, p.color2.copy(alpha = 0.7f), 40f)
        }
        Spacer(Modifier.height(11.dp))
        Text(account.name, fontSize = 17.sp, color = p.color1, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp))
        Text("正版验证", fontSize = 12.sp, color = p.gray3)
        Spacer(Modifier.height(13.dp))
        Row(Modifier.clip(RoundedCornerShape(5.dp)).background(p.color8)
            .padding(start = 10.dp, top = 3.dp, end = 9.dp, bottom = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
            Box {
                AccountIcon(PclIcons.loginMsSkin, "皮肤与披风", 1.08f) { if (!busy) menu = "skin" }
                if (menu == "skin") AccountContextMenu(onDismiss = { menu = null }) {
                    AccountMenuItem("修改皮肤") {
                        menu = null
                        picker.launch(arrayOf("image/png", "image/jpeg", "image/webp"))
                    }
                    AccountMenuItem("刷新皮肤") { menu = null; downloadRefresh = true; refresh++ }
                    AccountMenuItem("保存皮肤") { menu = null; savePicker.launch("${account.name}.png") }
                    Spacer(Modifier.fillMaxWidth().padding(horizontal = 5.dp).height(1.dp).background(p.gray5))
                    AccountMenuItem("修改披风") {
                        menu = null
                        loadCapes(showChooser = true)
                    }
                    AccountMenuItem("刷新") {
                        menu = null
                        loadCapes(showChooser = false)
                    }
                }
            }
            Box {
                AccountIcon(PclIcons.loginMsEdit, "修改信息", 1.1f) { if (!busy) menu = "edit" }
                if (menu == "edit") AccountContextMenu(onDismiss = { menu = null }) {
                    AccountMenuItem("修改密码") { menu = null; actions.openUrl("https://account.live.com/password/Change") }
                    AccountMenuItem("修改玩家名") { menu = null; actions.openUrl("https://www.minecraft.net/zh-hans/msaprofile/mygames/editprofile") }
                }
            }
            AccountIcon(PclIcons.loginMsSwitch, "切换账号", 1.15f) { if (!busy) onSwitch() }
        }
        Spacer(Modifier.height(19.dp))
    }
    capeChoices?.let { capes ->
        var selectedId by remember(capes) { mutableStateOf(capes.firstOrNull { it.active }?.id) }
        PclMsgDialog(title = "选择披风", onDismiss = { capeChoices = null }, classicTextLayout = true, buttons = { msg ->
            PclWardrobeDialogButton("确定", PclColorState.Highlight) {
                val capeId = selectedId
                msg.close {
                    busy = true
                    PclToastHost.push("正在更换披风……", PclToastTheme.Blue)
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching { MicrosoftCapes.apply(context, account.id, capeId) }
                        }
                        busy = false
                        result.onSuccess { PclToastHost.push("披风更换成功！", PclToastTheme.Green) }
                            .onFailure { actions.notice("更换披风失败", capeErrorText(it)) }
                    }
                }
            }
            PclWardrobeDialogButton("取消") { msg.close() }
        }) {
            Column(Modifier.fillMaxWidth().padding(start = 7.dp, end = 15.dp, bottom = 8.dp)
                .selectableGroup()) {
                PclRadioBox("无披风", selectedId == null, Modifier.fillMaxWidth()) { selectedId = null }
                for (cape in capes) {
                    PclRadioBox(cape.name, selectedId == cape.id, Modifier.fillMaxWidth()) { selectedId = cape.id }
                }
            }
        }
    }
    pending?.let { skin ->
        fun upload(slim: Boolean) {
            busy = true
            PclToastHost.push("正在修改皮肤……", PclToastTheme.Blue)
            scope.launch {
                val result = withContext(Dispatchers.IO) { runCatching { MicrosoftSkin.upload(context, account.id, skin, slim) } }
                busy = false
                result.onSuccess {
                    downloadRefresh = false
                    refresh++
                    PclToastHost.push("皮肤已更换", PclToastTheme.Green)
                }.onFailure {
                    val detail = if (it is MicrosoftHttpException) when (it.code) {
                        400 -> "服务器拒绝该皮肤，请检查图片格式与尺寸。"
                        401 -> "登录凭据已失效，请重新登录。"
                        429 -> "操作过于频繁，请稍后重试。"
                        else -> "服务器返回 HTTP ${it.code}，请稍后重试。"
                    } else MicrosoftAuth.explain(it)
                    actions.notice("皮肤上传失败", detail)
                }
            }
        }
        PclMsgDialog(title = "选择皮肤种类", onDismiss = { pending = null }, classicTextLayout = true, buttons = { msg ->
            PclWardrobeDialogButton("Steve 模型", PclColorState.Highlight) { msg.close { upload(false) } }
            PclWardrobeDialogButton("Alex 模型") {
                msg.close {
                    if (skin.legacy) actions.notice("无法使用 Alex 模型", "64×32 的旧版皮肤请使用 Steve 模型。")
                    else upload(true)
                }
            }
            PclWardrobeDialogButton("我不知道") {
                msg.close { PclToastHost.push("请在皮肤下载页面确认皮肤种类后再使用此皮肤！", PclToastTheme.Blue) }
            }
        }) {
            Text("此皮肤为 Steve 模型（粗手臂）还是 Alex 模型（细手臂）？",
                modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, bottom = 8.dp),
                style = PclTextStyle.base(p).copy(fontSize = 15.sp, lineHeight = 18.sp),
                color = androidx.compose.ui.graphics.Color(0xFF5C5C5C))
        }
    }
}

private fun capeErrorText(error: Throwable): String = when (error) {
    is MicrosoftHttpException -> when (error.code) {
        400 -> "Minecraft 服务拒绝了请求，请刷新披风列表后重试。"
        401 -> "登录凭据已失效，请重新登录。"
        403 -> "当前账号无权执行此操作，请重新登录后重试。"
        429 -> "操作过于频繁，请稍后重试。"
        else -> "Minecraft 服务返回 HTTP ${error.code}，请稍后重试。"
    }
    else -> MicrosoftAuth.explain(error)
}

/** MyMsgText / MyMsgSelect 的按钮，合并外层 5 与文字 7 的内边距。 */
@Composable
internal fun PclWardrobeDialogButton(label: String, color: PclColorState = PclColorState.Normal, onClick: () -> Unit) {
    PclButton(label, colorState = color, height = 0.dp,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp), onClick = onClick)
}

/** PageLoginMsSkin 的 ContextMenu，锚定在图标下方。 */
@Composable
private fun AccountContextMenu(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val p = pclPalette
    val density = LocalDensity.current
    val horizontalOffset = with(density) { 10.dp.roundToPx() }
    val position = remember(horizontalOffset) {
        object : androidx.compose.ui.window.PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: androidx.compose.ui.unit.IntRect,
                windowSize: androidx.compose.ui.unit.IntSize,
                layoutDirection: androidx.compose.ui.unit.LayoutDirection,
                popupContentSize: androidx.compose.ui.unit.IntSize,
            ): IntOffset {
                val x = anchorBounds.left + horizontalOffset
                val y = if (anchorBounds.bottom + popupContentSize.height <= windowSize.height) {
                    anchorBounds.bottom
                } else {
                    anchorBounds.top - popupContentSize.height
                }
                return IntOffset(
                    x.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
                    y.coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)),
                )
            }
        }
    }
    Popup(position, onDismiss, PopupProperties(focusable = true)) {
        CompositionLocalProvider(LocalDensity provides density) {
            val shape = RoundedCornerShape(3.dp)
            Column(Modifier.width(132.dp).shadow(4.dp, shape).clip(shape).background(p.white)
                .border(1.dp, p.color1, shape).padding(1.dp), content = content)
        }
    }
}

@Composable
private fun AccountMenuItem(label: String, onClick: () -> Unit) {
    val p = pclPalette
    val interactions = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val hovered by interactions.pclHoveredAsState()
    val pressed by interactions.collectIsPressedAsState()
    Box(Modifier.fillMaxWidth().height(26.dp)
        .background(if (hovered || pressed) p.color7 else androidx.compose.ui.graphics.Color.Transparent)
        .clickable(interactionSource = interactions, indication = null, role = Role.Button, onClick = onClick)
        .padding(start = 31.dp, end = 8.dp), contentAlignment = Alignment.CenterStart) {
        Text(label, style = PclTextStyle.base(p), color = p.color1, fontSize = 13.sp)
    }
}

@Composable
internal fun AccountIcon(icon: ImageVector, label: String, scale: Float, onClick: () -> Unit) {
    Box(Modifier.size(24.dp).clip(RoundedCornerShape(3.dp)).clickable(role = Role.Button, onClick = onClick)
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        PclFittedIcon(icon, pclPalette.color3, 14f * scale)
    }
}
