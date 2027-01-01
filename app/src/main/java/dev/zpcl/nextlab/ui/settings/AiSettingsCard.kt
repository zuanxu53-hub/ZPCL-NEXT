/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 「设置 → 其他 → AI 分析」卡片：选择通道、模型，或填写任意 OpenAI 兼容端点。
 *
 * 全部控件都用启动器已有的 PCL 经典样式（[SettingsPageCard] / [PclDownloadComboBox] /
 * [PclCheckBox] / [PclHint]），不引入 Material 控件，保证与其余设置页一致。
 */
package dev.zpcl.nextlab

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.zpcl.nextlab.pcltheme.PclDimens
import dev.zpcl.nextlab.pcltheme.PclTextStyle
import dev.zpcl.nextlab.pcltheme.pclHairline
import dev.zpcl.nextlab.pcltheme.pclPalette

@Composable
internal fun AiSettingsCard() {
    val context = LocalContext.current
    val p = pclPalette
    // 用局部状态驱动界面：之前直接读伴生对象里的快照，切换通道后不一定触发重组，
    // 表现就是「选自定义点了没反应」——下面的输入框根本没出现。
    var setup by remember { mutableStateOf(AiSetup.ensureLoaded(context)) }
    fun update(f: (AiSetup) -> AiSetup) {
        val next = f(setup)
        setup = next
        AiSetup.write(context, next)
    }

    PclCard(title = "AI 分析", modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            PclText("崩溃时可以点「AI 分析」，把脱敏后的日志交给所选服务诊断，结果用中文给出原因和解决步骤。",
                color = p.gray2)

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                PclText("服务通道", Modifier.width(96.dp))
                PclDownloadComboBox(setup.provider, AiProvider.entries, { it.label }, Modifier.weight(1f),
                    enabled = true) { update { s -> s.copy(provider = it) } }
            }

            when (setup.provider) {
                AiProvider.AUTO -> PclHint(
                    "依次尝试 JarvisClaw、OVHcloud、Pollinations。10 秒内未收到正文会自动切换。开始输出后会继续等待完整回答。",
                    theme = PclHintTheme.Blue,
                )
                AiProvider.JARVISCLAW -> PclHint("使用 auto/free 共享模型，按 IP 限流。", theme = PclHintTheme.Blue)
                AiProvider.OVHCLOUD -> PclHint("使用 gpt-oss-120b，每个 IP 每个模型每分钟最多 2 次。", theme = PclHintTheme.Blue)
                AiProvider.POLLINATIONS -> PclHint(
                    "使用免密钥通道，达到免费额度后需稍后重试。",
                    theme = PclHintTheme.Blue,
                )
                AiProvider.KILO -> PclHint(
                    "免密钥，可用性更稳，但会先生成推理过程，通常 17–30 秒。",
                    theme = PclHintTheme.Blue,
                )
                AiProvider.CUSTOM -> {
                    AiTextRow("端点地址", setup.customUrl, "https://api.example.com/v1/chat/completions") { v ->
                        update { it.copy(customUrl = v) }
                    }
                    AiTextRow("模型名称", setup.customModel, "gpt-4o-mini（留空用端点默认）") { v ->
                        update { it.copy(customModel = v) }
                    }
                    AiTextRow("API 密钥", setup.customKey, "仅保存在本机，不会写进日志", secret = true) { v ->
                        update { it.copy(customKey = v) }
                    }
                    if (!setup.customReady) {
                        PclHint("填好端点地址后才能使用自定义通道。", theme = PclHintTheme.Red)
                    }
                }
            }

            PclCheckBox("启用 AI 分析按钮", setup.enabled) { v -> update { it.copy(enabled = v) } }
            PclHint("日志会先去令牌、Bearer 凭据等敏感内容再发送；服务商可能记录请求与回复。", theme = PclHintTheme.Yellow)
        }
    }
}

/** 一行 PCL 样式输入框：左侧标题、右侧可编辑文本（密钥用圆点遮蔽）。 */
@Composable
private fun AiTextRow(
    label: String,
    value: String,
    hint: String,
    secret: Boolean = false,
    onChange: (String) -> Unit,
) {
    val p = pclPalette
    val shape = RoundedCornerShape(3.dp)
    var shown by remember { mutableStateOf(!secret) }
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        PclText(label, Modifier.width(96.dp))
        Box(
            Modifier.weight(1f).heightIn(min = 28.dp).clip(shape).background(p.halfWhite)
                .border(pclHairline(), p.color3, shape).padding(horizontal = 7.dp, vertical = 4.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicTextField(
                value = value,
                onValueChange = { onChange(it.take(200)) },
                singleLine = true,
                textStyle = PclTextStyle.base(p).copy(fontSize = 13.sp, color = p.gray1),
                cursorBrush = SolidColor(p.color3),
                visualTransformation = if (secret && !shown) PasswordVisualTransformation() else VisualTransformation.None,
                decorationBox = { inner ->
                    Box {
                        if (value.isEmpty()) {
                            PclText(hint, color = p.gray4, fontSize = 12)
                        }
                        inner()
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (secret) {
            PclButton(if (shown) "隐藏" else "显示", Modifier.padding(start = 6.dp).width(52.dp),
                height = 28.dp, contentPadding = PaddingValues(horizontal = 4.dp)) { shown = !shown }
        }
    }
}
