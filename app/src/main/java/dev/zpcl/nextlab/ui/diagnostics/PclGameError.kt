/* SPDX-License-Identifier: GPL-3.0-or-later */
package dev.zpcl.nextlab

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import androidx.compose.ui.unit.dp
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal data class GameErrorReport(
    val detail: String, val output: String, val fullOutput: FullGameOutput? = null
) {
    fun export(stream: OutputStream) = ZipOutputStream(stream).use { zip ->
        for ((name, text) in listOf("错误分析.txt" to detail, "游戏崩溃前的输出.txt" to output)) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(text.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
    }
}

/** Fabric 的诊断块出自加载器。保留实际建议、排除后续堆栈和重复的日志前缀。 */
internal fun describeGameError(title: String, detail: String, output: String): String {
    val lines = (output + "\n" + detail).lines().map { line ->
        if (line.startsWith('[') && !line.startsWith("[Launcher]")) line.substringAfter("]: ", line) else line
    }
    if ("assembler_aarch64.hpp" in output && "Field too big for insn" in output) {
        val report = Regex("""hs_err_pid[0-9]+\.log""").find(output)?.value ?: "hs_err_pid*.log"
        return "Java 虚拟机在生成 ARM64 指令时崩溃。请检查自定义 JVM 参数中是否启用了 -XX:+UseBlockZeroing。若仍然崩溃，请同时提供游戏目录中的 $report。"
    }
    val start = lines.indexOfFirst {
        "Incompatible mods found!" in it || "你所安装的 Mod 不兼容" in it || "您所安装的 Mod 不兼容" in it ||
            "Some of your mods are incompatible with the game or each other!" in it
    }
    if (start >= 0) {
        val advice = lines.drop(start + 1).take(24).takeWhile { line ->
            val text = line.trimStart()
            !text.startsWith("at ") && !text.startsWith("Caused by:") &&
                !text.startsWith("更多信息：") && !text.startsWith("More details:") && !text.startsWith("[Launcher]")
        }.filterNot { "Some of your mods are incompatible with the game or each other!" in it }
            .dropLastWhile { it.isBlank() }.joinToString("\n").trimStart('\n')
        if (advice.isNotEmpty()) return "你所安装的 Mod 不兼容：\n$advice\n\n请根据上述信息进行对应处理，如果看不懂英文可以使用翻译软件。"
        return "你所安装的 Mod 不兼容，Mod 加载器可能已经提供了错误信息，请根据错误报告中的日志信息进行对应处理，如果看不懂英文可以使用翻译软件。"
    }
    return detail.trim().ifEmpty { title }.take(1800) + "\n\n你可以查看输出或导出错误报告了解详情。"
}

@Composable
internal fun PclGameErrorDialog(
    report: GameErrorReport,
    viewingOutput: Boolean,
    close: () -> Unit,
    viewOutput: () -> Unit,
    closeOutput: () -> Unit,
    export: () -> Unit,
    upload: suspend (GameErrorReport) -> String = { Fylog.upload(it) },
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val facts = remember(report) { KiloCrashAnalysis.diagnosticFacts(report) }
    val localAdvice = remember(facts) { facts?.let(KiloCrashAnalysis::localAdvice) }
    var aiProgress by remember(report) { mutableStateOf("") }
    var aiOpen by remember(report) { mutableStateOf(false) }
    var aiAttempt by remember(report) { mutableIntStateOf(0) }
    var aiAnswer by remember(report) { mutableStateOf<String?>(null) }
    var aiError by remember(report) { mutableStateOf<String?>(null) }
    LaunchedEffect(report, aiOpen, aiAttempt) {
        if (!aiOpen || aiAttempt == 0 || aiAnswer != null) return@LaunchedEffect
        try {
            aiAnswer = KiloCrashAnalysis.analyze(facts ?: return@LaunchedEffect, AiSetup.ensureLoaded(context)) { label, text ->
                aiProgress = if (text.isEmpty()) "正在请求 $label……" else "$label · 正在生成\n\n$text"
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: java.io.IOException) {
            aiError = e.message ?: "AI 分析暂不可用。"
        }
    }
    var sharing by remember(report) { mutableStateOf(false) }
    var link by remember(report) { mutableStateOf<String?>(null) }
    var failure by remember(report) { mutableStateOf<String?>(null) }
    var rejected by remember(report) { mutableStateOf(false) }
    var excerpt by remember(report) { mutableStateOf<String?>(null) }
    var preview by remember(report) { mutableStateOf(false) }
    if (sharing) {
        val url = link
        if (url == null && failure == null && !preview) LaunchedEffect(report, excerpt) {
            try {
                rejected = false
                link = upload(excerpt?.let { GameErrorReport("", it) } ?: report)
            }
            catch (e: CancellationException) { throw e }
            catch (e: Fylog.Rejected) {
                if (excerpt == null) {
                    excerpt = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                        Fylog.excerpt(report.output).takeIf { it.isNotBlank() }
                    }
                    preview = excerpt != null
                }
                rejected = true
                failure = e.message
            }
            catch (e: java.io.IOException) { failure = e.message ?: "上传失败，请重试。" }
            catch (_: Exception) { failure = "上传日志失败，请重试。" }
        }
        PclMsgDialog(title = "分享游戏日志", onDismiss = {
            sharing = false
            failure = null
            preview = false
            if (link == null) excerpt = null
        },
            maxWidth = 460.dp, buttons = { msg ->
                PclMsgButton(if (url == null && failure == null) "取消" else "返回") { msg.close() }
                if (preview) {
                    PclMsgButton("上传摘要", PclColorState.Highlight) {
                        preview = false
                        failure = null
                    }
                }
                if (failure != null && !rejected) {
                    PclMsgButton("重试", PclColorState.Highlight) { failure = null }
                }
                if (url != null) {
                    PclMsgButton("打开链接") {
                        OpenConfirmation.link(context, "分享游戏日志", url) {
                            Toast.makeText(context, "无法打开浏览器，请复制链接。", Toast.LENGTH_SHORT).show()
                        }
                    }
                    PclMsgButton("复制链接", PclColorState.Highlight) {
                        val copied = runCatching {
                            checkNotNull(context.getSystemService(ClipboardManager::class.java))
                                .setPrimaryClip(ClipData.newPlainText("游戏日志", url))
                        }.isSuccess
                        Toast.makeText(context, if (copied) "链接已复制" else "复制失败，请长按链接复制。", Toast.LENGTH_SHORT).show()
                    }
                }
            }) {
            if (excerpt == null && report.fullOutput?.sharePreview == true) {
                PclMsgText("日志超过 20 MiB，仅分享开头的启动信息和末尾的崩溃输出。")
            }
            if (url != null) {
                PclMsgText(if (excerpt == null) "日志已上传到枫迹日志。请只将链接发给信任的人。"
                    else "已分享崩溃摘要。请只将链接发给信任的人。")
                SelectionContainer { PclMsgText(url, color = dev.zpcl.nextlab.pcltheme.pclPalette.color2) }
            } else {
                PclMsgText(Fylog.FILE_NAME)
                PclMsgText(failure ?: if (excerpt == null) "正在上传脱敏后的游戏日志……" else "正在上传崩溃摘要……")
                if (preview) {
                    PclMsgText("可以只分享以下错误和堆栈。请先检查内容，再点「上传摘要」。")
                    SelectionContainer { PclMsgText(excerpt.orEmpty(), fontSize = 12) }
                }
            }
        }
    } else if (aiOpen) {
        fun back() { aiOpen = false; aiAttempt = 0; aiError = null; aiProgress = "" }
        PclMsgDialog(title = "AI 分析", onDismiss = ::back, buttons = { msg ->
            PclMsgButton("返回") { msg.close() }
            if (facts != null && aiAnswer == null && (aiAttempt == 0 || aiError != null)) {
                PclMsgButton(if (aiAttempt == 0) "同意并分析" else "重试", PclColorState.Highlight) {
                    aiError = null
                    aiProgress = ""
                    aiAttempt++
                }
            }
        }) {
            if (aiAnswer == null && localAdvice != null) PclMsgText("本地初步诊断 · $localAdvice")
            when {
                aiAnswer != null -> SelectionContainer { PclMsgText(aiAnswer.orEmpty()) }
                aiError != null -> PclMsgText(aiError.orEmpty())
                aiAttempt != 0 -> PclMsgText(aiProgress.ifEmpty { "正在分析错误……" })
                facts == null -> PclMsgText("这份报告里没有可分析的日志内容。请先点「查看输出」确认有游戏输出，或导出错误报告。")
                else -> {
                    val plan = AiSetup.ensureLoaded(context).plan()
                    val names = plan.joinToString(" → ") { it.label }
                    val notice = if (plan.size > 1) "失败时会依次转发给下一通道。" else ""
                    PclMsgText("确认后将脱敏日志（约 ${facts.length} 字）发送至 $names。$notice" +
                        "账号令牌、Bearer 凭据等已替换成占位符；服务商可能记录请求和回复。")
                    PclMsgText(facts.take(1200) + if (facts.length > 1200) "\n…（其余 ${facts.length - 1200} 字将一并发送）" else "")
                }
            }
        }
    } else if (viewingOutput) {
        PclMsgDialog(title = "查看输出", onDismiss = closeOutput, buttons = { msg ->
            PclMsgButton("返回") { msg.close() }
        }) {
            SelectionContainer { PclMsgText(GameLogFormat.displayOutput(report.output).ifBlank { "没有可查看的游戏输出。" }) }
        }
    } else {
        PclMsgDialog(title = "Minecraft 出现错误", onDismiss = close, classicTextLayout = true,
            maxWidth = 504.dp, buttons = { msg ->
            PclButton("确定", colorState = PclColorState.Highlight, height = 30.dp,
                contentPadding = PaddingValues(horizontal = 10.dp)) { msg.close() }
            PclButton("查看输出", height = 30.dp, contentPadding = PaddingValues(horizontal = 10.dp), onClick = viewOutput)
            PclButton("导出错误报告", height = 30.dp, contentPadding = PaddingValues(horizontal = 10.dp), onClick = export)
        }) {
            PclMsgText(report.detail)
            PluginActions(PluginScene(PluginSlot.CRASH, crash = report.detail))
            PclMsgText("点击「分享链接」将把脱敏后的游戏崩溃前输出以 ${Fylog.FILE_NAME} 上传至枫迹日志。持有链接的人均可查看，请先检查私人信息。",
                last = true, color = dev.zpcl.nextlab.pcltheme.pclPalette.gray2, fontSize = 13)
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, androidx.compose.ui.Alignment.End)) {
                PclButton("分享链接", height = 30.dp, contentPadding = PaddingValues(horizontal = 10.dp)) { sharing = true }
                PclButton("AI 分析", height = 30.dp, contentPadding = PaddingValues(horizontal = 10.dp)) { aiOpen = true }
            }
        }
    }
}
