/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 认识登录页的第三方账号面板（对照 PCL2 的 `PageLoginAuth`）。
 *
 * PCL2 的关键口径（`ModLaunch.vb:463-493` 的 `McLoginInput`）：
 * 登录信息不是由页面上的按钮提交，而是**点「启动游戏」时由启动流程从页面控件读取**。
 * 所以这里没有「登录」按钮，只提供邮箱、密码、记住密码与注册账号；
 * 账号由 [onInputChanged] 上报给首页，交给启动流程去登录。
 *
 * 布局同 `PageLoginAuth.xaml`：左标签 + 右侧控件，两行输入 + 一行复选框与链接。
 */
package dev.zpcl.nextlab

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.zpcl.nextlab.pcltheme.PclTextStyle
import dev.zpcl.nextlab.pcltheme.pclHairline
import dev.zpcl.nextlab.pcltheme.pclPalette

/** 登录页要显示的第三方状态。 */
internal data class ThirdPartyUiState(
    val accounts: List<ThirdPartySummary> = emptyList(),
    val activeId: String? = null,
    val loggingIn: Boolean = false,
) {
    val active: ThirdPartySummary? get() = accounts.firstOrNull { it.id == activeId }
}

/** 面板里当前的输入；启动流程据此发起登录。 */
internal data class ThirdPartyInput(
    val server: String = "",
    val email: String = "",
    val password: String = "",
    val remember: Boolean = true,
) {
    val complete: Boolean get() = server.isNotBlank() && email.isNotBlank() && password.isNotEmpty()
}

@Composable
internal fun PclThirdPartyLoginPanel(
    state: ThirdPartyUiState,
    serverName: String,
    defaultServer: String,
    registerUrl: String,
    /** 输入变化时上报，首页据此在点「启动游戏」时自动登录。 */
    onInputChanged: (ThirdPartyInput) -> Unit,
    onSelect: (String) -> Unit,
    onRemove: (String) -> Unit,
    onOpenRegister: (String) -> Unit,
) {
    val p = pclPalette
    // PCL2 的 PageLoginAuth.Reload：默认选中第一个历史账号，勾了「记住密码」时连密码一起带出来。
    val first = state.accounts.firstOrNull()
    var email by remember(state.activeId) { mutableStateOf(first?.email.orEmpty()) }
    var password by remember(state.activeId) { mutableStateOf(first?.password.orEmpty()) }
    var remember by remember { mutableStateOf(true) }
    val server = YggdrasilAuth.normalize(defaultServer).orEmpty()

    // 输入变化就上报：启动流程读的是这里的最新值。
    fun report() = onInputChanged(ThirdPartyInput(server, email.trim(), password, remember))
    androidx.compose.runtime.LaunchedEffect(server, email, password, remember) { report() }

    if (state.loggingIn) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("正在登录 ${serverName.ifEmpty { "第三方服务器" }}……",
                style = PclTextStyle.base(p).copy(fontSize = 13.5.sp), color = p.color1, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text("正在向认证服务器验证账号，请稍候。",
                style = PclTextStyle.base(p).copy(fontSize = 11.sp), color = p.gray3, textAlign = TextAlign.Center)
        }
        return
    }

    // PCL2 的 PageLoginAuth 只有两行输入 + 一行复选框，
    // 标题由页面顶部的 PanTypeOne 胶囊承担，这里不再重复。
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (server.isNotEmpty()) {
            // 邮箱：可点开历史账号（与 PCL 的 ComboName 一致）。
            FieldRow("邮箱") {
                PclEditableCombo(email, "邮箱", state.accounts.map { it.email }, Modifier.fillMaxWidth(),
                    onChange = { email = it.take(120) }, onCommit = { email = it.take(120) })
            }
            Spacer(Modifier.height(10.dp))
            FieldRow("密码") {
                val shape = RoundedCornerShape(3.dp)
                Box(Modifier.fillMaxWidth().heightIn(min = 28.dp).clip(shape).background(p.halfWhite)
                    .border(pclHairline(), p.color3, shape).padding(horizontal = 7.dp, vertical = 5.dp),
                    contentAlignment = Alignment.CenterStart) {
                    BasicTextField(
                        value = password,
                        onValueChange = { password = it.take(200) },
                        singleLine = true,
                        textStyle = PclTextStyle.base(p).copy(fontSize = 13.sp, color = p.gray1),
                        cursorBrush = SolidColor(p.color3),
                        visualTransformation = PasswordVisualTransformation(),
                        decorationBox = { inner ->
                            Box {
                                if (password.isEmpty()) Text("密码", color = p.gray4, fontSize = 13.sp)
                                inner()
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                PclCheckBox("记住密码", remember) { remember = it }
                Spacer(Modifier.weight(1f))
                // PCL2：邮箱为空时链接是「注册账号」，填了就是「找回密码」；
                // 注册地址无效时整个链接隐藏。
                if (registerUrl.isNotBlank()) {
                    PclTextAction(if (email.isBlank()) "注册账号" else "找回密码") {
                        onOpenRegister(
                            if (email.isBlank()) registerUrl
                            else registerUrl.replace("/auth/register", "/auth/forgot")
                        )
                    }
                }
            }
            if (state.accounts.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    for (account in state.accounts) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 26.dp), verticalAlignment = Alignment.CenterVertically) {
                            PclTextAction(
                                "${account.name}（${account.email}）",
                                Modifier.weight(1f),
                            ) {
                                // PCL2：选中历史邮箱时，若勾了「记住密码」就把对应密码带出来。
                                email = account.email
                                if (remember) password = account.password
                                onSelect(account.id)
                            }
                            PclTextAction("移除") { onRemove(account.id) }
                        }
                    }
                }
            }
        } else {
            PclHint("这个版本还没有设置认证服务器。请到「版本设置 → 服务器」填写 Yggdrasil 地址，" +
                "或点下面的按钮使用 LittleSkin。", theme = PclHintTheme.Red)
        }

        // 当前账号提示（与正版面板一致的口径）。
        state.active?.let { account ->
            Spacer(Modifier.height(8.dp))
            Text("当前账号：${account.name} · ${account.serverName}",
                style = PclTextStyle.base(p).copy(fontSize = 11.sp), color = p.gray3, textAlign = TextAlign.Center,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
        }
    }
}

/** PCL 的左标签 + 右控件行。 */
@Composable
private fun FieldRow(label: String, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(46.dp),
            style = PclTextStyle.base(pclPalette).copy(fontSize = 13.sp), color = pclPalette.color1)
        Box(Modifier.weight(1f)) { content() }
    }
}

internal fun ThirdPartyUiState.forServer(server: String?): ThirdPartyUiState {
    val matching = accounts.filter { server != null && YggdrasilAuth.normalize(it.server) == server }
    return copy(accounts = matching, activeId = activeId?.takeIf { id -> matching.any { it.id == id } })
}
