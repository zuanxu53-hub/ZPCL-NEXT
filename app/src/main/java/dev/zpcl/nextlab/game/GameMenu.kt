// SPDX-License-Identifier: GPL-3.0-or-later
package dev.zpcl.nextlab

import android.graphics.drawable.GradientDrawable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.zpcl.nextlab.pcltheme.pclPalette
import kotlin.math.roundToInt

internal fun gameBallBackground(density: Float) = GradientDrawable().apply {
    cornerRadius = 22 * density
    setColor(0xF9FFFFFF.toInt())
    setStroke(density.roundToInt().coerceAtLeast(1), 0x55368AE2)
}

@Composable
internal fun GameMenu(
    edition: String, sections: List<SideEntry>, page: Int, select: (Int) -> Unit,
    slide: () -> Float, dismiss: () -> Unit, edit: () -> Unit,
    footer: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit
) {
    val p = pclPalette
    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0x38102030))
        .windowInsetsPadding(WindowInsets.safeDrawing)) {
        val compact = maxHeight < 420.dp
        val gap = if (compact || maxWidth < 600.dp) 8.dp else 16.dp
        val available = maxWidth - gap * 2
        val rail = available < 455.dp
        val left = if (rail) 56.dp else (available * .21f).coerceIn(150.dp, 208.dp)
        val right = (available * .40f).coerceIn(320.dp, 428.dp)
            .coerceAtMost((available - left - gap).coerceAtLeast(1.dp))
        val header = if (compact) 42.dp else 50.dp
        val height = (maxHeight - gap * 2).coerceIn(1.dp, 530.dp)
        val shape = RoundedCornerShape(7.dp)
        Row(Modifier.fillMaxSize().padding(gap), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.width(left).height(height).graphicsLayer {
                translationX = -(size.width + gap.toPx()) * (1f - slide())
            }.clip(shape).background(Color.White)) {
                Row(Modifier.fillMaxWidth().height(header).background(Brush.horizontalGradient(p.titleBarGradient))
                    .padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = if (rail) Arrangement.Center else Arrangement.Start) {
                    PclFittedIcon(PclIcons.instanceOverview, Color.White, maxWidth = 19f)
                    if (!rail) PclText("游戏菜单", Modifier.padding(start = 10.dp), Color.White, 15, true)
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 6.dp)) {
                    @Composable fun item(entry: SideEntry, selected: Boolean, click: () -> Unit) {
                        val tint = if (selected) p.color2 else p.color1
                        Row(Modifier.fillMaxWidth().height(if (compact) 38.dp else 44.dp)
                            .background(if (selected) p.color2.copy(alpha = .09f) else Color.Transparent)
                            .semantics { if (rail) contentDescription = entry.title }
                            .clickable(role = Role.Button, onClick = click),
                            verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.width(3.dp).height(22.dp).background(
                                if (selected) p.color2 else Color.Transparent, RoundedCornerShape(2.dp)))
                            Box(Modifier.width(if (rail) 50.dp else 44.dp), contentAlignment = Alignment.Center) {
                                entry.icon?.let { PclFittedIcon(it, tint, maxWidth = 17f) }
                            }
                            if (!rail) PclText(entry.title, color = tint, bold = selected)
                        }
                    }
                    sections.forEachIndexed { index, entry -> item(entry, page == index) { select(index) } }
                    Box(Modifier.padding(horizontal = 14.dp, vertical = 5.dp).fillMaxWidth().height(1.dp).background(p.gray6))
                    item(SideEntry("编辑 ZPCL 键位", PclIcons.edit), false, edit)
                }
                Row(Modifier.padding(8.dp).fillMaxWidth().height(38.dp).clip(RoundedCornerShape(5.dp))
                    .background(p.color2).semantics { contentDescription = "返回游戏" }.clickable(onClick = dismiss),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    PclFittedIcon(PclIcons.back, Color.White, maxWidth = 16f)
                    if (!rail) PclText("返回游戏", Modifier.padding(start = 8.dp), Color.White, bold = true)
                }
            }
            Spacer(Modifier.weight(1f).fillMaxHeight().clickable(onClick = dismiss))
            Column(Modifier.width(right).height(height).graphicsLayer {
                translationX = (size.width + gap.toPx()) * (1f - slide())
            }.clip(shape).background(Color(0xFFF0F4F8))) {
                Row(Modifier.fillMaxWidth().height(header).background(Color.White).padding(start = 16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    PclText(sections[page].title, Modifier.weight(1f), p.color1, 16, true)
                    PclText(edition, Modifier.background(p.color2.copy(alpha = .08f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp), p.color2, 12)
                    Box(Modifier.size(42.dp).semantics { contentDescription = "关闭菜单" }.clickable(onClick = dismiss),
                        contentAlignment = Alignment.Center) { PclFittedIcon(PclIcons.close, p.gray2, maxWidth = 13f) }
                }
                key(page) {
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
                }
                footer()
            }
        }
    }
}

@Composable
internal fun MenuGroup(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    val p = pclPalette
    Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(6.dp))
        .padding(horizontal = 14.dp, vertical = 6.dp)) {
        if (title != null) PclText(title, Modifier.padding(vertical = 6.dp), p.color2, bold = true)
        content()
    }
}

@Composable
internal fun MenuAction(title: String, icon: ImageVector, danger: Boolean = false, click: () -> Unit) {
    val p = pclPalette
    val tint = if (danger) p.redDark else p.color2
    Row(Modifier.fillMaxWidth().heightIn(min = 42.dp).clickable(onClick = click),
        verticalAlignment = Alignment.CenterVertically) {
        PclFittedIcon(icon, tint, maxWidth = 17f)
        PclText(title, Modifier.weight(1f).padding(horizontal = 10.dp), if (danger) tint else p.color1)
        PclFittedIcon(PclIcons.arrowRight, p.gray3, maxWidth = 10f)
    }
}

@Composable
internal fun MenuToggle(title: String, checked: Boolean, change: (Boolean) -> Unit) {
    PclCheckBox(title, checked, Modifier.fillMaxWidth().padding(vertical = 8.dp), onCheckedChange = change)
}

@Composable
internal fun MenuLogs(show: () -> Unit, copy: () -> Unit) {
    MenuGroup {
        MenuAction("显示日志", PclIcons.otherFeedback, click = show)
        MenuAction("复制日志", PclIcons.fileCopy, click = copy)
    }
}

@Composable
internal fun MenuOpacity(value: Int, update: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        PclText("悬浮球不透明度", Modifier.weight(1f))
        PclText("$value%", color = pclPalette.color2, bold = true)
    }
    PclSlider(value.toFloat(), SystemSetup.MIN_BALL_OPACITY.toFloat()..SystemSetup.MAX_BALL_OPACITY.toFloat(),
        1f, "悬浮球不透明度", Modifier.padding(vertical = 6.dp)) { update(it.roundToInt()) }
}

internal val javaMenuSections by lazy {
    listOf(SideEntry("游戏概览", PclIcons.navHome), SideEntry("控制与输入", PclIcons.setupGamepad),
        SideEntry("显示与性能", PclIcons.setupUi))
}

@Composable
internal fun JavaOverview(
    version: InstalledInfo, icon: VersionIcon, memory: Int, imeShown: Boolean,
    log: () -> Unit, copy: () -> Unit, keyboard: () -> Unit, quit: () -> Unit
) {
    val p = pclPalette
    MenuGroup {
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            PclVersionIcon(icon, version, Modifier.size(34.dp))
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                PclText(version.id, fontSize = 15, bold = true)
                PclText("分配内存  $memory MiB", color = p.gray2, fontSize = 12)
            }
        }
    }
    MenuLogs(log, copy)
    MenuGroup {
        MenuAction(if (imeShown) "收起输入法" else "呼出输入法", PclIcons.setupControl, click = keyboard)
        MenuAction("强制退出", PclIcons.loginExit, danger = true, click = quit)
    }
}
