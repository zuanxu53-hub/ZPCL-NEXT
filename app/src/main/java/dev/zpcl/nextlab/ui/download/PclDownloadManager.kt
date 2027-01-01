package dev.zpcl.nextlab

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import dev.zpcl.nextlab.pcltheme.PclTextStyle
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.zpcl.nextlab.pcltheme.pclPalette

internal fun kibText(bytesPerSecond: Long): String = when {
    bytesPerSecond >= 1L shl 20 -> "%.2f MiB/s".format(bytesPerSecond / (1L shl 20).toDouble())
    else -> "%.2f KiB/s".format(bytesPerSecond / 1024.0)
}

/** 下载圆钮是否该显示：有安装任务或资源文件任务。全部完成后由 MainActivity 清掉任务，圆钮随之消失。 */
internal fun downloadTaskCount(): Int =
    (if (InstallSession.running) 1 else 0) + (if (ModpackSession.running) 1 else 0) +
        (if (RustInstallSession.active != null) 1 else 0) + FileDownloads.activeCount + ComponentExtractSession.activeCount

internal fun downloadBallVisible() = downloadTaskCount() > 0


/** 有下载任务时浮在右下角的圆形下载按钮；角标是尚未完成的步骤数 + 进行中的文件数。 */
@Composable
internal fun PclDownloadBall(modifier: Modifier = Modifier, onOpen: () -> Unit) {
    if (!downloadBallVisible()) return
    val stage = InstallSession.stage
    val p = pclPalette
    val remaining = downloadTaskCount()
    val allDone = remaining == 0
    val tint = p.color3
    Box(modifier.size(48.dp)) {
        Box(
            Modifier.align(Alignment.Center).size(42.dp).shadow(4.dp, CircleShape).clip(CircleShape).background(tint)
                .clickable(role = Role.Button, onClick = onOpen).semantics { contentDescription = "下载管理" },
            contentAlignment = Alignment.Center,
        ) { PclFittedIcon(if (allDone) PclIcons.check else PclIcons.navDownload, Color.White, 18f) }
        if (remaining > 0) Box(
            Modifier.align(Alignment.TopEnd).offset(x = (-2).dp, y = 2.dp).size(16.dp).clip(CircleShape).background(Color(0xFF404040)),
            contentAlignment = Alignment.Center,
        ) { PclText("$remaining", color = Color.White, fontSize = 10) }
    }
}

/** 「下载管理」页：左栏总进度 / 下载速度 / 剩余文件，右侧任务卡逐步列出安装步骤。 */
@Composable
internal fun PclDownloadManagerPage(modifier: Modifier = Modifier) {
    val p = pclPalette
    val stage = InstallSession.stage
    val rust = RustInstallSession.active
    val req = InstallSession.request
    val packStage = ModpackSession.stage
    val packReq = ModpackSession.request
    val packRevision = ModpackSession.revision
    Row(modifier.fillMaxSize()) {
        Column(
            Modifier.width(145.dp).fillMaxHeight().background(p.sidebarBackground),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val running = stage as? InstallStage.Running
            val files = FileDownloads.jobs
            val activeFiles = files.filter { it.state == FileJobState.Running }
            val packProgress = (packStage as? ModpackStage.Running)?.overall()
            val extractJobs = ComponentExtractSession.jobs.filter { it.state == ComponentExtractState.Running }
            val extractProgress = extractJobs.map { job ->
                if (job.steps.isEmpty()) 0f else job.currentStep.toFloat() / job.steps.size
            }
            val parts = (if (InstallSession.running) listOf(InstallSession.overall()) else emptyList()) +
                (if (ModpackSession.running) listOf(packProgress ?: 0f) else emptyList()) +
                activeFiles.map { item -> if (item.total > 0) (item.done.toFloat() / item.total).coerceIn(0f, 1f) else 0f } +
                extractProgress + listOfNotNull(rust?.fileFraction)
            // PageSpeedLeft 的行比例：1* | 块 | 0.6* | 块 | 0.6* | 块 | 1*
            Spacer(Modifier.weight(1f))
            val conversion = rust?.conversion
            if (conversion != null && parts.size == 1) {
                ManagerStat("安装阶段", "资源转换")
                Spacer(Modifier.weight(0.6f))
                ManagerStat("已用时间", "%d:%02d".format(conversion.seconds / 60, conversion.seconds % 60))
                Spacer(Modifier.weight(0.6f))
                val textures = rust.prefetched
                if (textures != null) ManagerStat("触控贴图", "${textures.done} / ${textures.total}")
                else ManagerStat("转换进程", "运行中")
            } else {
            ManagerStat(if (rust?.controls != null) "触控资源进度" else "总进度", when {
                rust?.controls != null -> "${rust.controls.percent} %"
                rust?.stage != null -> "处理中"
                parts.isEmpty() -> "100 %"
                else -> "%.2f %%".format(parts.average() * 100)
            })
            Spacer(Modifier.weight(0.6f))
            ManagerStat("下载速度", kibText((rust?.speed ?: 0L) + (if (running != null) InstallSession.speed else 0L) +
                (if (packStage is ModpackStage.Running) ModpackSession.speed else 0L)))
            Spacer(Modifier.weight(0.6f))
            ManagerStat("剩余文件", "${(running?.let { (it.total - it.done).coerceAtLeast(0) } ?: 0) + (packStage as? ModpackStage.Running)?.remaining.orZero() + (rust?.remaining ?: 0) + files.count { it.state == FileJobState.Running } + extractJobs.sumOf { (it.steps.size - it.currentStep).coerceAtLeast(0) }}")
            }
            Spacer(Modifier.weight(1f))
        }
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(start = 25.dp, top = 25.dp, end = 25.dp, bottom = 10.dp)) {
            if (!downloadBallVisible()) {
                PclText("当前没有下载任务。", color = p.gray2)
                return@Column
            }
            if (rust != null) RustTaskCard(rust)
            for (item in ComponentExtractSession.jobs.toList()) ComponentExtractTaskCard(item)
            for (item in FileDownloads.jobs.toList()) FileJobCard(item)
            if (InstallSession.running && stage is InstallStage.Running && req != null) {
            PclCard(title = "任务 #${InstallSession.taskId} · 安装 ${req.name}", modifier = Modifier.fillMaxWidth().padding(bottom = 15.dp), hasMouseAnimation = false,
                contentPadding = PaddingValues(start = 14.dp, top = 40.dp, end = 15.dp, bottom = 10.dp),
                titleAccessory = {
                    val label = "取消安装"
                    val id = InstallSession.taskId
                    Box(Modifier.size(28.dp).clip(RoundedCornerShape(3.dp))
                        .clickable(role = Role.Button) { InstallSession.cancel(id) }
                        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
                        PclFittedIcon(PclIcons.close, p.color3, 11f)
                    }
                }) {
                for (step in InstallSession.steps) StepRow(step, req, stage)
                if (stage.detail.isNotBlank()) {
                    PclText(stage.detail, Modifier.padding(top = 8.dp), color = p.gray2, fontSize = 12)
                }
            }
            }
            if (ModpackSession.running && packStage != null && packReq != null) ModpackTaskCard(packReq, packStage, ModpackSession.history, ModpackSession.failedAt)
        }
    }
}

@Composable
private fun ModpackTaskCard(req: ModpackRequest, stage: ModpackStage, history: List<ModpackStage>, failedAt: ModpackStep?) {
    val p = pclPalette
    PclCard(title = "任务 #${ModpackSession.taskId} · 安装整合包 ${req.displayName ?: req.name}".trim(), modifier = Modifier.fillMaxWidth().padding(bottom = 15.dp), hasMouseAnimation = false,
        contentPadding = PaddingValues(start = 14.dp, top = 40.dp, end = 15.dp, bottom = 10.dp),
        titleAccessory = {
            val id = ModpackSession.taskId
            Box(Modifier.size(20.dp).clickable(role = Role.Button) { ModpackSession.cancel(id) }
                .semantics { contentDescription = "取消安装" }, contentAlignment = Alignment.Center) {
                PclFittedIcon(PclIcons.close, p.color3, 11f)
            }
        }) {
        val activeStep = (stage as? ModpackStage.Running)?.step ?: (stage as? ModpackStage.AwaitingName)?.let { ModpackStep.Name }
        val rows = history
        rows.forEach { row ->
            val step = when (row) {
                is ModpackStage.Running -> row.step
                is ModpackStage.AwaitingName -> ModpackStep.Name
                else -> null
            } ?: return@forEach
            val isActive = step == activeStep
            val isFailed = stage is ModpackStage.Failed && failedAt == step
            val activeIndex = rows.indexOfLast { it is ModpackStage.Running || it is ModpackStage.AwaitingName }
            val complete = stage is ModpackStage.Finished || (!isActive && rows.indexOf(row) < activeIndex)
            val label = when (row) {
                is ModpackStage.AwaitingName -> "等待用户输入版本名称"
                is ModpackStage.Running -> {
                    val name = modpackStepLabel(step, row.detail)
                    if (isActive && stage is ModpackStage.Running && stage.total > 0 && step == ModpackStep.Game)
                        "$name  ${stage.done} / ${stage.total}" else name
                }
                else -> ""
            }
            SpeedRow(label, waiting = !isActive && !complete) {
                when {
                    isFailed -> SpeedCross()
                    complete -> SpeedCheck()
                    isActive && stage is ModpackStage.Running && stage.total > 0 ->
                        SpeedPercent(((stage.done * 100L) / stage.total).coerceIn(0, 100))
                    else -> LoadingDots()
                }
            }
        }
        when (stage) {
            is ModpackStage.Failed -> PclText("安装失败：${stage.message}", Modifier.padding(top = 8.dp), color = p.redDark, fontSize = 12)
            is ModpackStage.Finished -> PclText("「${stage.versionName}」安装完成，已加入版本列表并设为当前版本。", Modifier.padding(top = 8.dp), color = p.color2, fontSize = 12)
            else -> Unit
        }
    }
}

private fun modpackStepLabel(step: ModpackStep, detail: String): String = when (step) {
    ModpackStep.Package -> "下载整合包"
    ModpackStep.Parse -> "解析整合包清单"
    ModpackStep.Name -> "等待用户输入版本名称"
    ModpackStep.Game -> detail.ifBlank { "安装 Minecraft 和加载器" }
    ModpackStep.Dependencies -> detail
    ModpackStep.Overrides -> if (detail.startsWith("安装整合包配置文件")) "安装整合包配置文件" else "安装配置文件：$detail"
    ModpackStep.Finish -> "完成"
}

private fun Int?.orZero(): Int = this ?: 0

@Composable
private fun ComponentExtractTaskCard(item: ComponentExtractJob) {
    val p = pclPalette
    val running = item.state == ComponentExtractState.Running
    val progress = if (item.steps.isEmpty()) 0f else
        (item.currentStep.toFloat() / item.steps.size).coerceIn(0f, 1f)
    PclCard(
        title = "任务 #${item.id} · ${item.title}",
        modifier = Modifier.fillMaxWidth().padding(bottom = 15.dp),
        hasMouseAnimation = false,
        contentPadding = PaddingValues(start = 14.dp, top = 40.dp, end = 15.dp, bottom = 10.dp),
        titleAccessory = {
            if (running) Box(
                Modifier.size(28.dp).clip(RoundedCornerShape(3.dp))
                    .clickable(role = Role.Button) { ComponentExtractSession.cancel(item) }
                    .semantics { contentDescription = "取消解压" },
                contentAlignment = Alignment.Center,
            ) { PclFittedIcon(PclIcons.close, p.color3, 11f) }
        },
    ) {
        SpeedRow(if (running) "正在解压：${item.currentLabel}" else "组件解压步骤", waiting = false) {
            when (val state = item.state) {
                ComponentExtractState.Running -> if (item.steps.isNotEmpty()) SpeedPercent((progress * 100).toLong()) else LoadingDots()
                ComponentExtractState.Finished -> SpeedCheck()
                is ComponentExtractState.Failed -> SpeedCross()
            }
        }
        val state = item.state
        when (state) {
            ComponentExtractState.Running -> PclText("步骤 ${item.currentStep + 1}/${item.steps.size}：${item.currentLabel}", Modifier.padding(top = 8.dp), color = p.gray2, fontSize = 12)
            ComponentExtractState.Finished -> PclText("${item.steps.size} 项组件已解压。", Modifier.padding(top = 8.dp), color = p.color2, fontSize = 12)
            is ComponentExtractState.Failed -> PclText(if (state.cancelled) "解压已取消，可重新打开启动器继续。" else "解压失败：${state.message}", Modifier.padding(top = 8.dp), color = p.redDark, fontSize = 12)
        }
    }
}

/** 资源文件下载卡：标题「文件名 → 版本」，进度百分比 / 结果，右上角取消或移除。 */
@Composable
private fun FileJobCard(item: FileJob) {
    val p = pclPalette
    val state = item.state
    PclCard(title = "任务 #${item.id} · ${item.title} → ${item.versionName}", modifier = Modifier.fillMaxWidth().padding(bottom = 15.dp), hasMouseAnimation = false,
        contentPadding = PaddingValues(start = 14.dp, top = 40.dp, end = 15.dp, bottom = 10.dp),
        titleAccessory = {
            val label = "取消下载"
            Box(Modifier.size(28.dp).clip(RoundedCornerShape(3.dp))
                .clickable(role = Role.Button) { FileDownloads.cancel(item) }
                .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
                PclFittedIcon(PclIcons.close, p.color3, 11f)
            }
        }) {
        SpeedRow("下载到 ${item.folder}", waiting = false) {
            when {
                state is FileJobState.Finished -> SpeedCheck()
                state is FileJobState.Failed -> SpeedCross()
                item.total > 0 -> SpeedPercent((item.done * 100L / item.total).coerceIn(0, 100))
                else -> LoadingDots()
            }
        }
        when (state) {
            is FileJobState.Failed -> PclText(state.message, Modifier.padding(top = 8.dp), color = p.redDark, fontSize = 12)
            is FileJobState.Finished -> PclText("已保存：${state.path.substringAfterLast('/')}", Modifier.padding(top = 8.dp), color = p.color2, fontSize = 12)
            FileJobState.Running -> Unit
        }
    }
}

/** 左栏一块：14 号 color3 标题 + 2dp 渐变线（左右缩进 25、上下 7）+ 20 号数值。 */
@Composable
private fun ManagerStat(label: String, value: String) {
    val p = pclPalette
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        PclText(label, color = p.color3, fontSize = 14, textAlign = TextAlign.Center)
        Box(Modifier.padding(horizontal = 25.dp, vertical = 7.dp).fillMaxWidth().height(2.dp).background(
            Brush.horizontalGradient(0f to p.color3.copy(alpha = 0f), 0.02f to p.color3, 0.98f to p.color3, 1f to p.color3.copy(alpha = 0f))))
        PclText(value, color = p.color1, fontSize = 20, textAlign = TextAlign.Center)
    }
}

/** 一行分任务：行高 26，左侧 50 宽的状态列（居中），文字 13 号、上边距 3。 */
@Composable
private fun SpeedRow(label: String, waiting: Boolean, status: @Composable () -> Unit) {
    val p = pclPalette
    Row(Modifier.fillMaxWidth().heightIn(min = 26.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.width(50.dp).height(26.dp), contentAlignment = Alignment.TopCenter) { status() }
        Text(label, Modifier.weight(1f).padding(top = 3.dp),
            style = PclTextStyle.base(p).copy(fontSize = 13.sp, color = if (waiting) p.gray2 else p.color1),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SpeedCheck() = Box(Modifier.padding(top = 3.dp).size(15.dp, 16.dp), contentAlignment = Alignment.Center) {
    PclFittedIcon(PclIcons.check, pclPalette.color3, 15f)
}

@Composable
private fun SpeedCross() = Box(Modifier.padding(top = 1.dp).size(15.dp), contentAlignment = Alignment.Center) {
    PclFittedIcon(PclIcons.close, pclPalette.redLight, 11f)
}

@Composable
private fun SpeedPercent(value: Long) = Text("$value%", Modifier.padding(top = 3.dp),
    style = PclTextStyle.base(pclPalette).copy(fontSize = 13.sp, color = pclPalette.color3), textAlign = TextAlign.Center)

@Composable
private fun StepRow(step: InstallStep, req: InstallRequest, stage: InstallStage) {
    val p = pclPalette
    val steps = InstallSession.steps
    val index = steps.indexOf(step)
    val current = when (stage) {
        is InstallStage.Running -> steps.indexOf(stage.step)
        is InstallStage.Failed -> steps.indexOf(InstallSession.failedAt)
        is InstallStage.Finished -> steps.size
    }
    SpeedRow(step.label(req), waiting = index > current) {
        when {
            index < current -> SpeedCheck()
            index == current && stage is InstallStage.Failed -> SpeedCross()
                index == current && stage is InstallStage.Running && stage.total > 0 ->
                SpeedPercent((stage.done * 100L / stage.total).coerceIn(0, 100))
            else -> LoadingDots()
        }
    }
}

/** 等待中的三点：18×6、上边距 7，静止。 */
@Composable
private fun LoadingDots() {
    val c = pclPalette.color3.copy(alpha = 0.7f)
    Canvas(Modifier.padding(top = 7.dp).size(18.dp, 6.dp)) {
        val r = size.height / 2f
        for (f in floatArrayOf(0.14f, 0.5f, 0.86f)) drawCircle(c, r, Offset(size.width * f, r))
    }
}

@Composable
private fun RustTaskCard(task: RustTransfer) {
    PclCard(title = "任务 #${task.id} · Minecraft 26.3 · Rust",
        modifier = Modifier.fillMaxWidth().padding(bottom = 15.dp), hasMouseAnimation = false,
        contentPadding = PaddingValues(start = 14.dp, top = 40.dp, end = 15.dp, bottom = 10.dp),
        titleAccessory = {
            PclIconButton(PclIcons.close, "取消安装") { RustInstallSession.cancel(task.id) }
        }) {
        SpeedRow("检查版本和资源索引", false) {
            if (task.total == 0 && task.stage == null) LoadingDots() else SpeedCheck()
        }
        SpeedRow("复用本地文件并下载缺失资源", task.total == 0 && task.stage == null) {
            if (task.stage != null) SpeedCheck()
            else if (task.total > 0) SpeedPercent((task.fileFraction * 100).toLong())
        }
        val controls = task.controls
        SpeedRow(task.stage ?: "转换并校验游戏资源", task.stage == null) {
            if (controls != null) SpeedPercent(controls.percent.toLong())
            else if (task.stage != null) LoadingDots()
        }
        val converting = task.conversion
        if (converting != null) {
            val output = converting.written?.takeIf { it > 0 }?.let {
                "  ·  转换进程已写入 %.1f MiB".format(it / 1048576.0)
            }.orEmpty()
            PclText("本地转换中  ·  已用时 ${converting.seconds} 秒$output",
                Modifier.padding(top = 8.dp), color = pclPalette.gray2, fontSize = 12)
            task.prefetched?.let {
                PclText("${it.label}  ·  已就绪 ${it.done} / ${it.total}",
                    Modifier.padding(top = 4.dp), color = pclPalette.gray2, fontSize = 12)
            }
        } else if (controls != null) {
            PclText("触控资源已就绪 ${controls.done} / ${controls.total}  ·  剩余 ${controls.remaining} 个  ·  已用时 ${task.elapsed} 秒",
                Modifier.padding(top = 8.dp), color = pclPalette.gray2, fontSize = 12)
        } else if (task.total > 0 && task.stage == null) {
            PclText("已完成 ${task.done} / ${task.total} 个文件，已下载 ${task.bytes / 1048576} MB",
                Modifier.padding(top = 8.dp), color = pclPalette.gray2, fontSize = 12)
        }
    }
}
