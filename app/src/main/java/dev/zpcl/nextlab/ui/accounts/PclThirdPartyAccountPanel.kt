/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 第三方（Yggdrasil）账号登录后的面板，对齐 PCL2 的 `PageLoginAuthSkin`。
 *
 * 原版结构（`PageLoginAuthSkin.xaml:11-63`）：
 *   上方是皮肤立绘（MySkin），下方一块半透明面板 `PanData`：
 *     左列 34 宽 = 「更换角色」图标（14 高）
 *     中列 = 角色名（14 号）+ 邮箱（12 号、Gray3、上边距 4）
 *     右列 34 宽 = 「退出登录」图标（14 高）
 *   面板高 = 19 + 至少 30 + 19，整体 Margin 0,56,0,0。
 *
 * 本启动器没有立绘区，所以头像放在名字上方；其余比例与图标沿用原版。
 * 头像来自服务器 sessionserver 的皮肤贴图；取不到就退回默认人像。
 */
package dev.zpcl.nextlab

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.zpcl.nextlab.pcltheme.PclTextStyle
import dev.zpcl.nextlab.pcltheme.pclPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun PclThirdPartyAccountPanel(
    account: ThirdPartySummary,
    onSwitch: () -> Unit,
    onLogout: () -> Unit,
) {
    val p = pclPalette
    val context = LocalContext.current
    var refresh by remember(account.id) { mutableIntStateOf(0) }
    val pixels = with(LocalDensity.current) { 56.dp.roundToPx() }.coerceAtLeast(1)

    val head by produceState<android.graphics.Bitmap?>(null, account.id, refresh, pixels) {
        val result = withContext(Dispatchers.IO) {
            runCatching { ThirdPartySkin.head(context, account.server, account.uuid, force = refresh > 0) }
        }
        result.getOrNull()?.let { value = it }
    }

    Column(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        // 头像：点击刷新（第三方皮肤由服务器管理，启动器只能重新拉取）。
        Box(Modifier.size(64.dp).shadow(10.dp, RoundedCornerShape(0.dp),
            ambientColor = p.color2.copy(alpha = 0.2f), spotColor = p.color2.copy(alpha = 0.2f))
            .background(p.semiTransparent)
            .clickable(role = Role.Button, onClickLabel = "刷新头像") { refresh++ }
            .semantics { contentDescription = "第三方账号头像" }, contentAlignment = Alignment.Center) {
            if (head != null) Image(head!!.asImageBitmap(), null, Modifier.size(56.dp), filterQuality = FilterQuality.None)
            else PclFittedIcon(PclIcons.personFill, p.color2.copy(alpha = 0.7f), 40f)
        }
        Spacer(Modifier.height(11.dp))

        // PanData：左图标（更换角色）· 名字 + 邮箱 · 右图标（退出登录）。
        Row(Modifier.fillMaxWidth().background(p.semiTransparent).heightIn(min = 68.dp),
            verticalAlignment = Alignment.CenterVertically) {
            // 左列 34 宽：更换角色（PCL2 的 BtnEdit，铅笔图标）。
            Box(Modifier.width(34.dp), contentAlignment = Alignment.Center) {
                AccountIcon(PclIcons.loginEditRole, "更换角色", 1.0f, onSwitch)
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(account.name, fontSize = 14.sp, color = p.color1, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp))
                // 邮箱：12 号灰字，上边距 4，与原版一致。
                if (account.email.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(account.email, fontSize = 12.sp, color = p.gray3, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp))
                }
            }
            // 右列 34 宽：退出登录（PCL2 的 BtnExit，出口箭头图标）。
            Box(Modifier.width(34.dp), contentAlignment = Alignment.Center) {
                AccountIcon(PclIcons.loginExit, "退出登录", 1.0f, onLogout)
            }
        }
        Spacer(Modifier.height(6.dp))
        // 服务器名单独一行：原版没有，但第三方必须让用户知道连的是哪个服。
        Text(account.serverName, fontSize = 11.sp, color = p.gray3, maxLines = 1,
            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}
