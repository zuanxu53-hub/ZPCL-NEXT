package dev.zpcl.nextlab

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import dev.zpcl.nextlab.pcltheme.PclTextStyle
import dev.zpcl.nextlab.pcltheme.pclPalette

@Composable
internal fun ModpackInstallDialog(defaultName: String, displayName: String?, onDismiss: () -> Unit, onInstall: (String) -> Unit) {
    var name by remember(defaultName) { mutableStateOf(defaultName) }
    val valid = GameLayout.validName(name)
    Dialog(onDismissRequest = onDismiss) {
        PclCard(title = "安装整合包", modifier = Modifier.fillMaxWidth(), hasMouseAnimation = false,
            contentPadding = PaddingValues(18.dp)) {
            PclText(displayName ?: "整合包", color = pclPalette.gray2, fontSize = 12)
            Spacer(Modifier.height(10.dp))
            PclText("新实例 ID", bold = true)
            Spacer(Modifier.height(5.dp))
            BasicTextField(value = name, onValueChange = { name = it.take(64) }, singleLine = true,
                textStyle = PclTextStyle.base(pclPalette).copy(fontSize = 14.sp), cursorBrush = SolidColor(pclPalette.color3),
                modifier = Modifier.fillMaxWidth())
            if (!valid) PclText("只能包含英文字母、数字和 . _ + -，且不能以点结尾。", color = pclPalette.redDark, fontSize = 12)
            Spacer(Modifier.height(8.dp))
            PclText("将自动安装 Minecraft、整合包声明的支持加载器和文件。", color = pclPalette.gray2, fontSize = 12)
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                PclButton("取消", onClick = onDismiss)
                Spacer(Modifier.height(1.dp).weight(0.4f))
                PclButton("开始安装", enabled = valid, colorState = PclColorState.Highlight, onClick = { onInstall(name) })
            }
        }
    }
}
