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
import androidx.compose.material3.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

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
    footer: @Composable () -> Unit = {},
    hotbarBounds: ((HotbarSettings, Int, Int) -> android.graphics.Rect)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val context = LocalContext.current
    val colors = remember(context) {
        if (android.os.Build.VERSION.SDK_INT >= 31) dynamicLightColorScheme(context)
        else lightColorScheme()
    }
    MaterialTheme(colorScheme = colors) {
        HotbarPreviewHost(page, hotbarBounds) {
            GameMenuPanels(edition, sections, page, select, slide, dismiss, edit, footer, content)
        }
    }
}

@Composable
private fun GameMenuPanels(
    edition: String, sections: List<SideEntry>, page: Int, select: (Int) -> Unit,
    slide: () -> Float, dismiss: () -> Unit, edit: () -> Unit,
    footer: @Composable () -> Unit, content: @Composable ColumnScope.() -> Unit
) {
    val p = MaterialTheme.colorScheme
    val safe = WindowInsets.safeDrawing
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val side = maxOf(safe.getLeft(density, direction), safe.getRight(density, direction))
    val balanced = WindowInsets(left = side, right = side, top = safe.getTop(density), bottom = safe.getBottom(density))
    BoxWithConstraints(Modifier.fillMaxSize().background(p.scrim.copy(alpha = .28f))
        .windowInsetsPadding(balanced)) {
        val compact = maxHeight < 420.dp
        val gap = if (compact || maxWidth < 600.dp) 8.dp else 16.dp
        val available = maxWidth - gap * 2
        val rail = available < 455.dp
        val left = if (rail) 64.dp else (available * .21f).coerceIn(168.dp, 224.dp)
        val right = (available * .40f).coerceIn(320.dp, 428.dp)
            .coerceAtMost((available - left - gap).coerceAtLeast(1.dp))
        val header = if (compact) 42.dp else 50.dp
        val height = (maxHeight - gap * 2).coerceIn(1.dp, 530.dp)
        val shape = RoundedCornerShape(24.dp)
        Row(Modifier.fillMaxSize().padding(gap), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.width(left).height(height).graphicsLayer {
                translationX = -(size.width + gap.toPx() + side) * (1f - slide())
            }.clip(shape).background(p.surfaceContainer)) {
                Box(Modifier.fillMaxWidth().height(header).padding(horizontal = 16.dp),
                    contentAlignment = if (rail) Alignment.Center else Alignment.CenterStart) {
                    if (rail) Icon(PclIcons.instanceOverview, "游戏菜单", Modifier.size(22.dp))
                    else Text("游戏菜单", style = MaterialTheme.typography.titleMedium, color = p.onSurfaceVariant)
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    @Composable fun item(entry: SideEntry, selected: Boolean, click: () -> Unit) {
                        Surface(onClick = click, shape = MaterialTheme.shapes.extraLarge,
                            color = if (selected) p.secondaryContainer else Color.Transparent,
                            contentColor = if (selected) p.onSecondaryContainer else p.onSurfaceVariant) {
                            Row(Modifier.fillMaxWidth().height(if (compact) 44.dp else 48.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.width(44.dp), contentAlignment = Alignment.Center) {
                                    entry.icon?.let { Icon(it, if (rail) entry.title else null, Modifier.size(20.dp)) }
                                }
                                if (!rail) Text(entry.title, style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    sections.forEachIndexed { index, entry -> item(entry, page == index) { select(index) } }
                    HorizontalDivider(Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                    item(SideEntry("编辑 ZPCL 键位", PclIcons.edit), false, edit)
                }
                FilledTonalButton(onClick = dismiss, modifier = Modifier.padding(8.dp).fillMaxWidth(),
                    contentPadding = PaddingValues(0.dp)) {
                    Icon(PclIcons.back, if (rail) "返回游戏" else null, Modifier.size(18.dp))
                    if (!rail) Text("返回游戏", Modifier.padding(start = 8.dp))
                }
            }
            Spacer(Modifier.weight(1f).fillMaxHeight().clickable(onClick = dismiss))
            Column(Modifier.width(right).height(height).graphicsLayer {
                translationX = (size.width + gap.toPx() + side) * (1f - slide())
            }.clip(shape).background(p.surfaceContainer)) {
                Row(Modifier.fillMaxWidth().height(header).padding(start = 20.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(sections[page].title, Modifier.weight(1f), color = p.onSurface,
                        style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(edition, color = p.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                    IconButton(onClick = dismiss) { Icon(PclIcons.close, "关闭菜单", Modifier.size(18.dp)) }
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
    val p = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = p.surfaceContainerLowest) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)) {
            if (title != null) Text(title, Modifier.padding(vertical = 6.dp), p.primary,
                style = MaterialTheme.typography.titleSmall)
            content()
        }
    }
}

@Composable
internal fun MenuAction(title: String, icon: ImageVector, danger: Boolean = false, click: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(MaterialTheme.shapes.medium)
        .clickable(role = Role.Button, onClick = click).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(20.dp), tint = if (danger) colors.error else colors.primary)
        Text(title, Modifier.weight(1f).padding(horizontal = 12.dp),
            color = if (danger) colors.error else colors.onSurface, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
internal fun MenuToggle(title: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Switch, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f).padding(end = 8.dp), style = MaterialTheme.typography.bodyMedium)
        Switch(checked, onCheckedChange = null)
    }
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
        Text("悬浮球不透明度", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text("$value%", color = MaterialTheme.colorScheme.primary)
    }
    Slider(value.toFloat(), { update(it.roundToInt()) },
        Modifier.semantics { contentDescription = "悬浮球不透明度" },
        valueRange = SystemSetup.MIN_BALL_OPACITY.toFloat()..SystemSetup.MAX_BALL_OPACITY.toFloat())
}

internal val gameLinkEntry by lazy { SideEntry("陶瓦联机", PclIcons.navLink) }

internal val javaMenuSections by lazy {
    listOf(SideEntry("游戏概览", PclIcons.navHome), gameLinkEntry, SideEntry("控制与输入", PclIcons.setupGamepad),
        SideEntry("显示与性能", PclIcons.setupUi))
}

@Composable
internal fun JavaOverview(
    version: InstalledInfo, icon: VersionIcon, memory: Int, imeShown: Boolean,
    log: () -> Unit, copy: () -> Unit, keyboard: () -> Unit, quit: () -> Unit
) {
    val p = MaterialTheme.colorScheme
    MenuGroup {
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            PclVersionIcon(icon, version, Modifier.size(34.dp))
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(version.id, style = MaterialTheme.typography.titleMedium)
                Text("分配内存  $memory MiB", color = p.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    MenuLogs(log, copy)
    MenuGroup {
        MenuAction(if (imeShown) "收起输入法" else "呼出输入法", PclIcons.setupControl, click = keyboard)
        MenuAction("强制退出", PclIcons.loginExit, danger = true, click = quit)
    }
}
