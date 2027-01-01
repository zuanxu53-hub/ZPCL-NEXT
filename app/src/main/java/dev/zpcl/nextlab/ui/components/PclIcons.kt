/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 经典界面使用的矢量图标；路径数据取自 Plain Craft Launcher 2 的界面资源。
 */

/*
 * PCL2 经典界面
 * PCL2 的图标全部以内联 SVG Path 数据的形式写在其 XAML 里，本文件把用到的
 * 路径字符串【原样】复制过来，并用 Compose 的 PathParser 还原为 ImageVector，
 * 以保证图形与 PCL2 完全一致（一个控制点都没有改）。
 *
 * 对应来源：FormMain.xaml、Pages 与 Controls 下的各个 xaml。
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

// Next Lab 0.5: only the selected classic vectors, not the old launcher implementation.
// Original path data retained; third-party asset provenance is recorded in NextLab-Component-Sources.txt.
package dev.zpcl.nextlab

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 把 PCL2（WPF）的 Path Data 字符串解析成 [ImageVector]。
 *
 * WPF 的路径微语言允许在开头写填充规则 `F0` / `F1`，SVG 不允许，
 * 因此这里先把它剥离出来再交给 [PathParser]。
 *
 * **视口（viewport）由路径自身的紧密包围盒决定**，这是关键：
 * PCL 的 `MyListItem` 用的是 `Shapes.Path` + `Stretch=Uniform`
 * （`MyListItem.xaml.vb:250-256`），WPF 的 Uniform 是把**几何自身的包围盒**
 * 等比铺满可用区域，路径数据的绝对坐标大小完全不影响最终尺寸。
 * 如果这里给一个固定 viewport（例如把所有图标都塞进 1024×1024），
 * 那么路径只占视口的一部分、渲染出来就会明显偏小，而且每个图标偏小的
 * 幅度还不一样 —— 这正是「按钮大小不一致」的根因。
 *
 * 另外，个别 PCL 路径含负坐标（例如搜索图标 $x \in [-44.85, 1030.7]$），
 * 用包围盒做视口后需要把坐标平移到视口原点，否则会被裁掉。
 */
internal fun pclVector(name: String, data: String): ImageVector {
    var d = data.trim()
    var fillType = PathFillType.NonZero
    if (d.startsWith("F1")) {
        d = d.removePrefix("F1").trim()
    } else if (d.startsWith("F0")) {
        fillType = PathFillType.EvenOdd
        d = d.removePrefix("F0").trim()
    }
    val nodes = PathParser().parsePathString(d).toNodes()
    val bounds = checkNotNull(nodes.tightBounds()) { "Empty classic vector: $name" }
    val viewportWidth = bounds.width.coerceAtLeast(0.01f)
    val viewportHeight = bounds.height.coerceAtLeast(0.01f)

    val builder = ImageVector.Builder(
        name = name,
        defaultWidth = viewportWidth.dp,
        defaultHeight = viewportHeight.dp,
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight,
    )
    val draw: ImageVector.Builder.() -> Unit = {
        addPath(
            pathData = nodes,
            pathFillType = fillType,
            fill = SolidColor(Color.Black),
            fillAlpha = 1f,
        )
    }
    if (bounds.left != 0f || bounds.top != 0f) {
        builder.addGroup(translationX = -bounds.left, translationY = -bounds.top)
        builder.apply(draw)
        builder.clearGroup()
    } else {
        builder.apply(draw)
    }
    return builder.build()
}

/**
 * 计算一组路径节点的紧密包围盒（等价于 WPF `Geometry.Bounds`）。
 *
 * 直线/二次/三次贝塞尔取精确极值（解导数为零的点），
 * 圆弧（`A` / `a`）先按 SVG 规范 F.6.5 转成圆心参数式，再按 5° 步长采样。
 */
private fun List<PathNode>.tightBounds(): Rect? {
    var minX = Float.MAX_VALUE
    var minY = Float.MAX_VALUE
    var maxX = -Float.MAX_VALUE
    var maxY = -Float.MAX_VALUE

    val acc: (Float, Float) -> Unit = { x, y ->
        if (x.isFinite() && y.isFinite()) {
            if (x < minX) minX = x
            if (y < minY) minY = y
            if (x > maxX) maxX = x
            if (y > maxY) maxY = y
        }
    }

    var cx = 0f
    var cy = 0f
    // 上一个三次 / 二次曲线的第二控制点，供 S / T（反射）指令使用；null 表示没有
    var lastCubic: Pair<Float, Float>? = null
    var lastQuad: Pair<Float, Float>? = null

    for (node in this) {
        when (node) {
            is PathNode.MoveTo -> {
                cx = node.x; cy = node.y; acc(cx, cy); lastCubic = null; lastQuad = null
            }

            is PathNode.RelativeMoveTo -> {
                cx += node.dx; cy += node.dy; acc(cx, cy); lastCubic = null; lastQuad = null
            }

            is PathNode.LineTo -> {
                cx = node.x; cy = node.y; acc(cx, cy); lastCubic = null; lastQuad = null
            }

            is PathNode.RelativeLineTo -> {
                cx += node.dx; cy += node.dy; acc(cx, cy); lastCubic = null; lastQuad = null
            }

            is PathNode.HorizontalTo -> {
                cx = node.x; acc(cx, cy); lastCubic = null; lastQuad = null
            }

            is PathNode.RelativeHorizontalTo -> {
                cx += node.dx; acc(cx, cy); lastCubic = null; lastQuad = null
            }

            is PathNode.VerticalTo -> {
                cy = node.y; acc(cx, cy); lastCubic = null; lastQuad = null
            }

            is PathNode.RelativeVerticalTo -> {
                cy += node.dy; acc(cx, cy); lastCubic = null; lastQuad = null
            }

            is PathNode.CurveTo -> {
                accCubic(cx, cy, node.x1, node.y1, node.x2, node.y2, node.x3, node.y3, acc)
                lastCubic = node.x2 to node.y2; lastQuad = null
                cx = node.x3; cy = node.y3
            }

            is PathNode.RelativeCurveTo -> {
                val x1 = cx + node.dx1; val y1 = cy + node.dy1
                val x2 = cx + node.dx2; val y2 = cy + node.dy2
                val x3 = cx + node.dx3; val y3 = cy + node.dy3
                accCubic(cx, cy, x1, y1, x2, y2, x3, y3, acc)
                lastCubic = x2 to y2; lastQuad = null
                cx = x3; cy = y3
            }

            is PathNode.ReflectiveCurveTo -> {
                val x1 = lastCubic?.let { 2f * cx - it.first } ?: cx
                val y1 = lastCubic?.let { 2f * cy - it.second } ?: cy
                accCubic(cx, cy, x1, y1, node.x1, node.y1, node.x2, node.y2, acc)
                lastCubic = node.x1 to node.y1; lastQuad = null
                cx = node.x2; cy = node.y2
            }

            is PathNode.RelativeReflectiveCurveTo -> {
                val x1 = lastCubic?.let { 2f * cx - it.first } ?: cx
                val y1 = lastCubic?.let { 2f * cy - it.second } ?: cy
                val x2 = cx + node.dx1; val y2 = cy + node.dy1
                val x3 = cx + node.dx2; val y3 = cy + node.dy2
                accCubic(cx, cy, x1, y1, x2, y2, x3, y3, acc)
                lastCubic = x2 to y2; lastQuad = null
                cx = x3; cy = y3
            }

            is PathNode.QuadTo -> {
                accQuad(cx, cy, node.x1, node.y1, node.x2, node.y2, acc)
                lastQuad = node.x1 to node.y1; lastCubic = null
                cx = node.x2; cy = node.y2
            }

            is PathNode.RelativeQuadTo -> {
                val x1 = cx + node.dx1; val y1 = cy + node.dy1
                val x2 = cx + node.dx2; val y2 = cy + node.dy2
                accQuad(cx, cy, x1, y1, x2, y2, acc)
                lastQuad = x1 to y1; lastCubic = null
                cx = x2; cy = y2
            }

            is PathNode.ReflectiveQuadTo -> {
                val x1 = lastQuad?.let { 2f * cx - it.first } ?: cx
                val y1 = lastQuad?.let { 2f * cy - it.second } ?: cy
                accQuad(cx, cy, x1, y1, node.x, node.y, acc)
                lastQuad = x1 to y1; lastCubic = null
                cx = node.x; cy = node.y
            }

            is PathNode.RelativeReflectiveQuadTo -> {
                val x1 = lastQuad?.let { 2f * cx - it.first } ?: cx
                val y1 = lastQuad?.let { 2f * cy - it.second } ?: cy
                val x2 = cx + node.dx; val y2 = cy + node.dy
                accQuad(cx, cy, x1, y1, x2, y2, acc)
                lastQuad = x1 to y1; lastCubic = null
                cx = x2; cy = y2
            }

            is PathNode.ArcTo -> {
                accArc(
                    cx, cy,
                    node.horizontalEllipseRadius, node.verticalEllipseRadius, node.theta,
                    node.isMoreThanHalf, node.isPositiveArc,
                    node.arcStartX, node.arcStartY,
                    acc,
                )
                lastCubic = null; lastQuad = null
                cx = node.arcStartX; cy = node.arcStartY
            }

            is PathNode.RelativeArcTo -> {
                val ex = cx + node.arcStartDx
                val ey = cy + node.arcStartDy
                accArc(
                    cx, cy,
                    node.horizontalEllipseRadius, node.verticalEllipseRadius, node.theta,
                    node.isMoreThanHalf, node.isPositiveArc,
                    ex, ey,
                    acc,
                )
                lastCubic = null; lastQuad = null
                cx = ex; cy = ey
            }

            else -> {
                // PathNode.Close：不做任何事（包围盒不因闭合而改变）
            }
        }
    }
    if (minX > maxX || minY > maxY) return null
    return Rect(minX, minY, maxX, maxY)
}

/** 三次贝塞尔：端点 + 两个方向上的解析极值点 + 采样兜底。 */
private fun accCubic(
    x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float,
    acc: (Float, Float) -> Unit,
) {
    acc(x0, y0)
    acc(x3, y3)
    for (t in cubicExtrema(x0, x1, x2, x3)) acc(cubicAt(x0, x1, x2, x3, t), cubicAt(y0, y1, y2, y3, t))
    for (t in cubicExtrema(y0, y1, y2, y3)) acc(cubicAt(x0, x1, x2, x3, t), cubicAt(y0, y1, y2, y3, t))
    for (i in 1 until CURVE_SAMPLES) {
        val t = i.toFloat() / CURVE_SAMPLES
        acc(cubicAt(x0, x1, x2, x3, t), cubicAt(y0, y1, y2, y3, t))
    }
}

/** 二次贝塞尔：端点 + 解析极值点 + 采样兜底。 */
private fun accQuad(
    x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float,
    acc: (Float, Float) -> Unit,
) {
    acc(x0, y0)
    acc(x2, y2)
    for (t in quadExtrema(x0, x1, x2)) acc(quadAt(x0, x1, x2, t), quadAt(y0, y1, y2, t))
    for (t in quadExtrema(y0, y1, y2)) acc(quadAt(x0, x1, x2, t), quadAt(y0, y1, y2, t))
    for (i in 1 until CURVE_SAMPLES) {
        val t = i.toFloat() / CURVE_SAMPLES
        acc(quadAt(x0, x1, x2, t), quadAt(y0, y1, y2, t))
    }
}

/**
 * 圆弧：按 SVG 规范 F.6.5 把「端点参数式」转成「圆心参数式」后采样。
 *
 * @param thetaDeg x 轴旋转角（度）
 */
private fun accArc(
    x0: Float, y0: Float,
    rxIn: Float, ryIn: Float, thetaDeg: Float,
    largeArc: Boolean, sweep: Boolean,
    x1: Float, y1: Float,
    acc: (Float, Float) -> Unit,
) {
    acc(x0, y0)
    acc(x1, y1)
    if (rxIn == 0f || ryIn == 0f) return

    var rx = abs(rxIn).toDouble()
    var ry = abs(ryIn).toDouble()
    val phi = Math.toRadians(thetaDeg.toDouble())
    val cosPhi = cos(phi)
    val sinPhi = sin(phi)

    val dx2 = (x0 - x1) / 2.0
    val dy2 = (y0 - y1) / 2.0
    val x1p = cosPhi * dx2 + sinPhi * dy2
    val y1p = -sinPhi * dx2 + cosPhi * dy2

    var rx2 = rx * rx
    var ry2 = ry * ry
    val lambda = x1p * x1p / rx2 + y1p * y1p / ry2
    if (lambda > 1.0) {
        val s = sqrt(lambda)
        rx *= s
        ry *= s
        rx2 = rx * rx
        ry2 = ry * ry
    }

    val den = rx2 * y1p * y1p + ry2 * x1p * x1p
    var coef = if (den <= 0.0) 0.0 else sqrt(max(0.0, (rx2 * ry2 - rx2 * y1p * y1p - ry2 * x1p * x1p) / den))
    if (largeArc == sweep) coef = -coef

    val cxp = coef * rx * y1p / ry
    val cyp = -coef * ry * x1p / rx
    val cx = cosPhi * cxp - sinPhi * cyp + (x0 + x1) / 2.0
    val cy = sinPhi * cxp + cosPhi * cyp + (y0 + y1) / 2.0

    val ux = (x1p - cxp) / rx
    val uy = (y1p - cyp) / ry
    val vx = (-x1p - cxp) / rx
    val vy = (-y1p - cyp) / ry

    val theta1 = atan2(uy, ux)
    var delta = atan2(ux * vy - uy * vx, ux * vx + uy * vy)
    if (!sweep && delta > 0) delta -= 2 * PI
    if (sweep && delta < 0) delta += 2 * PI

    // 5° 一步，误差远小于 1 个视口单位
    val steps = max(8, ceil(abs(delta) / (PI / 36.0)).toInt())
    for (i in 0..steps) {
        val t = theta1 + delta * i / steps
        val px = cx + rx * cosPhi * cos(t) - ry * sinPhi * sin(t)
        val py = cy + rx * sinPhi * cos(t) + ry * cosPhi * sin(t)
        acc(px.toFloat(), py.toFloat())
    }
}

/**
 * 三次贝塞尔在 (0,1) 内的参数极值点。
 *
 * ⚠️ 这里必须用 Double 计算，而且退化判定必须用**相对**阈值。
 *
 * 对称圆弧（`x0 == x3` 且 `x1 == x2`，圆角图标里到处都是）在数学上 `a == 0`，
 * 用 Float 逐项累加却会残留约 ±1 ULP —— 134.54 这样的量级下就是 1.5e-5，
 * 轻松越过原先 `1e-6` 的**绝对**阈值，于是走进求根公式、除以一个极小的 a，
 * 得到 ±2e7 这种假根，真正的极值点 t = 0.5 反倒被丢掉。
 *
 * 后果是包围盒某一边偏窄：`MySearchBox` 的放大镜实测宽 888.59 而高 1023.18，
 * `Stretch="Uniform"` 会按这个错误长宽比缩放，图标既变形、又被 Compose
 * `Icon` 的 `clipToBounds` 把多出来的那一条边切掉（「放大镜被切了一节」）。
 */
private fun cubicExtrema(p0: Float, p1: Float, p2: Float, p3: Float): List<Float> {
    val x0 = p0.toDouble()
    val x1 = p1.toDouble()
    val x2 = p2.toDouble()
    val x3 = p3.toDouble()
    // 导数 = 3(a·t² + b·t + c)
    val a = -x0 + 3.0 * x1 - 3.0 * x2 + x3
    val b = 2.0 * (x0 - 2.0 * x1 + x2)
    val c = x1 - x0
    val scale = maxOf(abs(a), abs(b), abs(c), 1.0)

    val out = ArrayList<Float>(2)
    if (abs(a) <= 1e-12 * scale) {
        // 退化成一次方程（对称圆弧就是这种情形）
        if (abs(b) > 1e-12 * scale) {
            val t = -c / b
            if (t > 0.0 && t < 1.0) out.add(t.toFloat())
        }
        return out
    }
    val disc = b * b - 4.0 * a * c
    if (disc < 0.0) return out
    val s = sqrt(disc)
    // 数值稳定的两根：先算 q 再取 q/a 与 c/q，绕开 (-b ± s) 的相消
    val q = -0.5 * (b + if (b >= 0.0) s else -s)
    val roots = doubleArrayOf(q / a, if (q == 0.0) Double.NaN else c / q)
    for (t in roots) {
        if (t.isFinite() && t > 0.0 && t < 1.0) out.add(t.toFloat())
    }
    return out
}

/** 二次贝塞尔在 (0,1) 内的参数极值点。同样用 Double + 相对阈值。 */
private fun quadExtrema(p0: Float, p1: Float, p2: Float): List<Float> {
    val x0 = p0.toDouble()
    val x1 = p1.toDouble()
    val x2 = p2.toDouble()
    val den = x0 - 2.0 * x1 + x2
    val scale = maxOf(abs(den), abs(x0 - x1), 1.0)
    if (abs(den) <= 1e-12 * scale) return emptyList()
    val t = (x0 - x1) / den
    return if (t > 0.0 && t < 1.0) listOf(t.toFloat()) else emptyList()
}

/**
 * 曲线采样兜底的点数。
 *
 * 解析极值本身已经算对了，但这条链上任何一次浮点退化都可能再漏掉一个极值点，
 * 而「包围盒偏小」的代价是图标被整体缩放 + 裁边，很难靠截图逐个排查。
 * 采样点都落在曲线上，只会把包围盒撑到更接近真值、永远不会超出真值，所以是安全的保险。
 * 1/32 分段的矢高误差约 r·(1 - cos(1.4°)) ≈ 0.0003r，可以忽略。
 */
private const val CURVE_SAMPLES = 32

private fun cubicAt(p0: Float, p1: Float, p2: Float, p3: Float, t: Float): Float {
    val u = 1f - t
    return u * u * u * p0 + 3f * u * u * t * p1 + 3f * u * t * t * p2 + t * t * t * p3
}

private fun quadAt(p0: Float, p1: Float, p2: Float, t: Float): Float {
    val u = 1f - t
    return u * u * p0 + 2f * u * t * p1 + t * t * p2
}

// 按路径包围盒换算最终描边宽度。
private fun pclStrokeVectorAuto(
    name: String,
    data: String,
    strokeWidth: Float,
    renderHeight: Float,
): ImageVector {
    val nodes = PathParser().parsePathString(data).toNodes()
    val bounds = checkNotNull(nodes.tightBounds()) { "Empty classic vector: $name" }
    val vw = bounds.width.coerceAtLeast(0.01f)
    val vh = bounds.height.coerceAtLeast(0.01f)
    val builder = ImageVector.Builder(
        name = name,
        defaultWidth = (renderHeight * vw / vh).dp,
        defaultHeight = renderHeight.dp,
        viewportWidth = vw,
        viewportHeight = vh,
    )
    builder.addGroup(translationX = -bounds.left, translationY = -bounds.top)
    builder.addPath(
        pathData = nodes,
        stroke = SolidColor(Color.Black),
        strokeLineWidth = strokeWidth * (vh / renderHeight),
        strokeLineCap = StrokeCap.Butt,
        strokeLineJoin = StrokeJoin.Bevel,
    )
    builder.clearGroup()
    return builder.build()
}

private fun pclStrokeVector(
    name: String,
    data: String,
    viewportWidth: Float,
    viewportHeight: Float,
    strokeWidth: Float,
): ImageVector = ImageVector.Builder(
    name = name,
    defaultWidth = viewportWidth.dp,
    defaultHeight = viewportHeight.dp,
    viewportWidth = viewportWidth,
    viewportHeight = viewportHeight,
).apply {
    addPath(
        pathData = PathParser().parsePathString(data).toNodes(),
        stroke = SolidColor(Color.Black),
        strokeLineWidth = strokeWidth,
        strokeLineCap = StrokeCap.Butt,
        strokeLineJoin = StrokeJoin.Bevel,
    )
}.build()

internal object PclIcons {
    private fun v(name: String, d: String) = lazy { pclVector(name, d) }

    /** `FormMain.xaml` → ShapeTitleLogo（PCL 三个字母的描边轮廓）。 */
    val titleLogo by lazy {
        pclStrokeVector(
            "PclTitleLogo",
            "M3,4 H19 L3,26 H19 M26,29 v-25 h6 a7,7 180 0 1 0,14 h-6 M62.5,6.5 a10,11.5 180 1 0 0,18 M71,2.5 v24.5 h13.5",
            viewportWidth = 85f,
            viewportHeight = 29f,
            strokeWidth = 2.2f,
        )
    }

    /** `MyLoading.xaml` → `PathPickaxe`（描边 2、`Height=35`）。 */
    val loadingPickaxe by lazy {
        pclStrokeVectorAuto(
            "PclLoadingPickaxe",
            "M 963.6 858.2 410.816 305.504 " +
                    "C 508.116 213.304 609.204 196.8 711.104 128.6 " +
                    "837.11367 49.573762 879.34045 50.334062 751.5 49.5 " +
                    "611.3 52 471.8 96.2 353.3 182.4 " +
                    "309.8 155.7 252.1 161.2 214.5 198.9 " +
                    "176.9 236.6 171.3 294.2 198 337.7 " +
                    "111.8 456.3 67.6 595.8 65.1 735.9 " +
                    "63.315254 883.82034 65.077966 837.29308 144.2 695.488 " +
                    "212.4 593.588 228.888 492.4 321.088 395.2 " +
                    "L 873.9 948 c 0.60001 0.59999 1.6 0.6 2.2 0 " +
                    "l 87.5 -87.5 c 0.6 -0.7 0.6 -1.6 0 -2.3 z",
            strokeWidth = 2f,
            renderHeight = 35f,
        )
    }

    /** `PageSetupLaunch.xaml` → 「版本独立设置」按钮的右箭头（取自 ZPCL PclIcons，GPL-3.0）。 */
    val arrowRight by v(
        "PclArrowRight",
        "M73 584L920 584 608 896C579 925 579 972 608 1001 637 1030 683 1030 712 1001L1149 565C1164 550 1170 531 1170 511 1170 492 1164 472 1149 457L712 21C683-7 637-7 608 21 579 50 579 97 608 126L920 438 73 438C33 438 0 471 0 511 0 551 33 584 73 584Z",
    )

    /** `PageSelectLeft.xaml` →「导入整合包」（取自 ZPCL PclIcons，GPL-3.0）。 */
    val selectAddModpack by v(
        "PclSelectAddModpack",
        "M512 40.96C249.344 40.96 35.84 252.416 35.84 512s213.504 471.04 476.16 471.04c103.424 0 202.752-33.28 286.72-96.256l1.536-1.536c5.12-5.632 7.68-12.8 7.68-19.968 0-16.896-13.824-30.208-30.72-30.208-7.68 0-15.36 2.56-20.992 7.68h-0.512c-71.68 52.224-155.648 79.36-243.712 79.36-227.328 0-412.16-182.784-412.16-407.552 0-224.768 184.832-407.552 412.16-407.552s412.16 182.784 412.16 407.552c0 68.608-15.872 132.608-46.592 190.464-0.512 1.024-1.024 2.048-1.024 3.072-0.512 2.048-1.536 4.608-1.536 8.192 0 16.896 13.824 30.208 30.72 30.208 12.288 0 23.04-7.168 28.16-18.432 35.84-68.608 53.76-141.312 53.76-216.064 0.512-259.584-212.992-471.04-475.648-471.04z M812.032 483.328c-31.744-20.992-71.68 1.536-78.848 6.144-1.024 0.512-104.448 61.44-128 74.752-8.192 4.608-22.528-0.512-27.136-4.096-31.232-36.352-54.272-70.656-68.608-102.4-13.312-29.184 0.512-41.472 3.072-43.52 7.168-4.608 114.688-68.608 143.36-83.456 24.064-12.288 40.96-25.088 46.08-45.056 3.072-13.312 0-27.136-9.216-39.936-22.016-31.744-172.544-84.992-311.296-3.584-157.184 91.648-152.064 242.688-150.528 292.352v9.216c0 18.944-12.8 37.376-14.848 40.448l-20.992 21.504c-6.144 6.144-9.216 13.824-9.216 22.528 0 8.704 3.584 16.384 9.728 22.528 12.8 12.288 32.768 11.776 45.056-0.512l22.528-23.552 0.512-0.512c3.072-3.584 30.208-38.4 30.208-81.92l-0.512-11.264c-1.536-44.544-5.632-162.816 119.296-235.52 88.064-51.2 173.056-32.256 208.896-19.968-36.864 19.456-143.36 83.456-144.896 84.48-22.016 14.336-55.808 58.88-26.112 122.88 17.408 37.376 43.52 76.8 80.896 120.32 14.336 17.408 62.976 37.376 103.424 15.36 24.576-13.312 125.44-73.216 130.048-75.776 2.048-1.024 4.608-2.56 7.68-3.584 0 2.56-0.512 6.144-1.024 10.752-5.632 35.84-35.328 155.136-191.488 181.76-49.664 8.704-89.6 3.584-121.856-0.512h-0.512c-37.888-4.608-73.216-9.216-101.888 14.336-31.232 26.112-40.96 34.304-35.84 54.272 3.584 14.336 16.384 24.064 30.72 24.064 2.56 0 5.12-0.512 7.68-1.024 6.656-1.536 12.8-5.632 16.896-10.752 2.048-2.048 7.68-6.656 20.992-18.432 6.656-5.632 25.088-3.584 52.736 0 34.816 4.608 81.92 10.24 141.312 0.512 157.184-26.624 228.864-138.752 243.2-234.496 7.68-38.912 0-64.512-21.504-78.336z",
    )

    /** `MyLoading.xaml` → `PathLeft` / `PathRight`（`W=3 H=5`）。 */
    val loadingFragment by v(
        "PclLoadingFragment",
        "M0,0L2,0L1,4",
    )

    /** 标题栏「关闭」，`MyIconButton BtnTitleClose`。 */
    val close by v(
        "PclClose",
        "F1 M2,0 L0,2 8,10 0,18 2,20 10,12 18,20 20,18 12,10 20,2 18,0 10,8 2,0Z",
    )

    /** 标题栏「最小化」，`MyIconButton BtnTitleMin`。 */
    val minimize by v(
        "PclMinimize",
        "F1 M0,0 h15 v2 h-15 v-2 Z",
    )

    /** 内页「返回」，`MyIconButton BtnTitleInner`。 */
    val back by v(
        "PclBack",
        "M1097 584 250 584 562 896C591 925 591 972 562 1001 533 1030 487 1030 458 1001L21 565C6 550-0 531 0 511L0 511 0 511C-0 492 6 472 21 457L458 21C487-7 533-7 562 21 591 50 591 97 562 126L250 438 1097 438C1137 438 1170 471 1170 511 1170 551 1137 584 1097 584L1097 584Z",
    )

    /** `BtnTitleSelect0` 主页。 */
    val navHome by v(
        "PclNavHome",
        "M52.1,164.5c-1.4,0-3.1-0.5-4.2-1.3c-2.6-1.7-4-4.2-4-7V43.8c0-2.9,1.6-5.8,4.1-7c1.2-0.8,2.7-1.2,4.1-1.2c1.5,0,2.9,0.4,4.2,1.2L153.1,93c0,0,0.1,0,0.1,0.1c2.6,1.7,4,4.2,4,7c0,3-1.7,5.8-4.2,7.1l-96.8,56.2C55.1,164,53.5,164.5,52.1,164.5z M60.4,142.1l72.1-42.1L60.4,58.2V142.1z",
    )

    /** `BtnTitleSelect1` 下载。 */
    val navDownload by v(
        "PclNavDownload",
        "M955 610h-59c-15 0-29 13-29 29v196c0 15-13 29-29 29h-649c-15 0-29-13-29-29v-196c0-15-13-29-29-29h-59c-15 0-29 13-29 29V905c0 43 35 78 78 78h787c43 0 78-35 78-78V640c0-15-13-29-29-29zM492 740c11 11 29 11 41 0l265-265c11-11 11-29 0-41l-41-41c-11-11-29-11-41 0l-110 110c-11 11-33 3-33-13V68C571 53 555 39 541 39h-59c-15 0-29 13-29 29v417c0 17-21 25-33 13l-110-110c-11-11-29-11-41 0L226 433c-11 11-11 29 0 41L492 740z",
    )

    /** `BtnTitleSelect2` 联机。 */
    val navLink by v(
        "PclNavLink",
        "M512 817c-48.601 0-88-39.399-88-88s39.399-88 88-88 88 39.399 88 88-39.399 88-88 88zM237.671 565.74C308.335 474.58 397.369 429 504.774 429c118.433 0 214.225 55.421 287.377 166.264l-53.407 30.369c-13.84 7.87-31.362 4.367-41.114-8.219-50.291-64.911-114.577-97.367-192.856-97.367-86.851 0-156.835 40.318-209.95 120.953l-47.995-28.02c-15.263-8.91-20.412-28.507-11.502-43.77a32 32 0 0 1 2.344-3.47zM107.691 419.47C205.24 278.491 337.805 208 505.379 208c178.77 0 317.694 80.224 416.772 240.672l-56.54 31.73c-13.686 7.68-30.922 4.303-40.697-7.975C735.581 360.213 629.07 303.009 505.38 300.815 373.997 298.485 261.637 362.88 168.3 494l-50.116-28.505c-15.362-8.738-20.732-28.275-11.994-43.637a32 32 0 0 1 1.5-2.387z",
    )

    /** `BtnTitleSelect3` 设置。 */
    val navSetup by v(
        "PclNavSetup",
        "M940.4 463.7L773.3 174.2c-17.3-30-49.2-48.4-83.8-48.4H340.2c-34.6 0-66.5 18.5-83.8 48.4L89.2 463.7c-17.3 30-17.3 66.9 0 96.8L256.4 850c17.3 30 49.2 48.4 83.8 48.4h349.2c34.6 0 66.5-18.5 83.8-48.4l167.2-289.5c17.3-29.9 17.3-66.8 0-96.8z m-94.6 96.8L725.9 768.1c-17.3 30-49.2 48.4-83.8 48.4H387.5c-34.6 0-66.5-18.5-83.8-48.4L183.9 560.5c-17.3-30-17.3-66.9 0-96.8l119.8-207.5c17.3-30 49.2-48.4 83.8-48.4h254.6c34.6 0 66.5 18.5 83.8 48.4l119.8 207.5c17.3 30 17.3 66.9 0.1 96.8z M522.3 321.2c-2.5-0.1-5-0.2-7.5-0.2-119.9 0-214 110.3-186.3 235 15.8 70.9 71.5 126.6 142.4 142.4 17.5 3.9 34.7 5.4 51.4 4.7 102.1-3.9 183.6-87.9 183.6-191 0.1-103-81.5-187-183.6-190.9z m68.6 269.1c-18.5 18-43 28.9-68.6 30.7l-6 0.3c-30.2 0.4-58.6-11.4-79.7-33-19.5-20.1-30.7-47-30.9-75-0.3-29.6 11.1-57.4 32-78.3 20.6-20.6 48-32 77.2-32 2.5 0 5 0.1 7.5 0.3 26.7 1.8 51.5 13.2 70.5 32.5 19.6 20 30.8 46.9 31.2 74.9 0.2 30.2-11.5 58.6-33.2 79.6z",
    )

    /** `BtnTitleSelect4` 更多。 */
    val navOther by v(
        "PclNavOther",
        "M364 0h-273C40 0 0 40 0 91v273C0 414 40 455 91 455h273C414 455 455 414 455 364V91C455 40 414 0 364 0zM341 341H113V113h227v227zM933 0h-273C609 0 568 40 568 91v273c0 50 40 91 91 91h273C983 455 1024 414 1024 364V91c0-50-40-91-90-91zM910 341h-227V113h227v227zM364 568h-273C40 568 0 609 0 659v273c0 50 40 91 91 91h273C414 1024 455 983 455 932v-273C455 609 414 568 364 568zM341 910H113v-227h227v227zM933 568h-273c-50 0-91 40-91 91v273c0 50 40 91 91 91h273c50 0 90-40 90-91v-273c0-50-40-90-90-90zM910 910h-227v-227h227v227z",
    )

    /** `PageInstanceLeft.ItemOverall` 概览。 */
    val instanceOverview by v(
        "PclInstanceOverview",
        "M12 0l-11 6v12.131l11 5.869 11-5.869v-12.066l-11-6.065zm-1 21.2l-6.664-3.555 4.201-2.801c1.08-.719-.066-2.359-1.243-1.575l-4.294 2.862v-7.901l8 4.363v8.607zm-6.867-14.63l6.867-3.746v4.426c0 1.323 2 1.324 2 0v-4.415l6.91 3.811-7.905 4.218-7.872-4.294zm8.867 6.03l8-4.269v7.8l-4.263-2.842c-1.181-.785-2.323.855-1.245 1.574l4.172 2.781-6.664 3.556v-8.6z",
    )

    /** `PageInstanceLeft.ItemMod` / `ItemModDisabled` Mod 管理。 */
    val instanceMod by v(
        "PclInstanceMod",
        "M789.504 912.896h-195.072a35.328 35.328 0 0 1-34.816-35.328v-77.312a39.936 39.936 0 0 0-40.448-39.936H481.28a40.448 40.448 0 0 0-40.448 39.936v77.312a34.816 34.816 0 0 1-34.816 35.328H204.8a41.984 41.984 0 0 1-40.448-42.496v-200.192a35.328 35.328 0 0 1 35.328-35.328h72.704a39.936 39.936 0 0 0 39.936-39.936v-37.888a39.936 39.936 0 0 0-39.936-40.448H199.68a35.328 35.328 0 0 1-35.328-35.328V287.744A41.984 41.984 0 0 1 204.8 245.76h176.64v-32.768a102.4 102.4 0 0 1 102.4-102.4h33.792a102.4 102.4 0 0 1 102.4 102.4v32.768h170.496a41.984 41.984 0 0 1 41.984 41.984V460.8h28.672a102.4 102.4 0 0 1 102.4 102.4v33.792a102.4 102.4 0 0 1-102.4 102.4h-28.672V870.4a41.984 41.984 0 0 1-43.008 42.496z m-159.744-70.144h131.584V665.6a34.304 34.304 0 0 1 34.816-34.816h64a31.744 31.744 0 0 0 31.744-31.744V563.2a31.744 31.744 0 0 0-31.744-31.744h-64a34.816 34.816 0 0 1-34.816-35.328V316.416h-177.152a35.328 35.328 0 0 1-35.328-35.328V212.992a31.744 31.744 0 0 0-31.744-31.744h-33.792a31.744 31.744 0 0 0-31.744 31.744v68.096a35.328 35.328 0 0 1-34.816 35.328H234.496v130.048h37.888a110.592 110.592 0 0 1 110.08 110.592v37.888a110.592 110.592 0 0 1-110.08 110.592h-37.888v137.216h136.192v-42.496a110.592 110.592 0 0 1 110.592-110.08h37.888a110.592 110.592 0 0 1 110.592 110.08z",
    )

    /** `PageInstanceLeft.ItemExport` 导出。 */
    val instanceExport by v(
        "PclInstanceExport",
        "M511 995a128 128 0 0 1-57-13L70 791a126 126 0 0 1-70-113V311a126 126 0 0 1 15-60V248c1-2 3-5 5-8a127 127 0 0 1 49-42L454 13a128 128 0 0 1 112 0l383 190a126 126 0 0 1 72 113v360a126 126 0 0 1-70 115L568 984c-17 7-37 11-57 11z m42-470v370l360-178c14-7 23-21 23-38v-335L554 524zM85 330v347a42 42 0 0 0 23 38l360 178V523L85 330zM135 260l375 189 137-65L286 188 135 260z m245-118l363 197 150-71-365-180a42 42 0 0 0-37 0l-111 53z",
    )

    /** `Logo.IconButtonOpen` —— 打开文件夹。 */
    val openFolder by v(
        "PclOpenFolder",
        "M889.018182 418.909091H884.363636V316.509091a93.090909 93.090909 0 0 0-99.607272-89.832727h-302.545455l-93.090909-76.334546A46.545455 46.545455 0 0 0 358.865455 139.636364H146.152727A93.090909 93.090909 0 0 0 46.545455 229.469091V837.818182a46.545455 46.545455 0 0 0 46.545454 46.545454 46.545455 46.545455 0 0 0 16.756364-3.258181 109.381818 109.381818 0 0 0 25.134545 3.258181h586.472727a85.178182 85.178182 0 0 0 87.04-63.301818l163.374546-302.545454a46.545455 46.545455 0 0 0 5.585454-21.876364A82.385455 82.385455 0 0 0 889.018182 418.909091z m-744.727273-186.181818h198.283636l93.09091 76.334545a46.545455 46.545455 0 0 0 29.323636 10.705455h319.301818a12.101818 12.101818 0 0 1 6.516364 0V418.909091H302.545455a85.178182 85.178182 0 0 0-87.04 63.301818L139.636364 622.778182V232.727273a19.549091 19.549091 0 0 1 6.516363 0z m578.094546 552.029091a27.461818 27.461818 0 0 0-2.792728 6.516363H154.530909l147.083636-272.290909a27.461818 27.461818 0 0 0 2.792728-6.981818h565.061818z",
    )

    /** 版本选择页「新建 .minecraft 文件夹」的文件夹图标（PCL `PageSelectLeft.xaml.vb:95` 原样搬运）。 */
    val selectCreateFolder by v(
        "PclSelectCreateFolder",
        "M103.331925 384.978025l25.805736 0L129.137661 161.847132c0-18.313088 14.905478-33.718963 33.718963-33.718963l0.969071 0 253.006318 0c10.82044 0 20.218484 4.797259 26.500561 12.257162l117.579929 126.753869 297.819966 0c18.297738 0 33.736359 15.179724 33.736359 33.977859l0 0.952698 0 82.909292 25.547863 0c18.538215 0 34.187637 15.179724 34.187637 33.977859 0 2.163269-0.469698 3.617387-0.469698 5.539156l-54.437843 432.971086c-1.210571 10.382465-7.007601 19.056008-14.968923 24.352641-6.249331 5.765307-14.680351 9.624195-23.595394 9.624195l-0.969071 0-694.906773 0c-9.155521 0-17.344017-3.858888-23.626094-9.155521-8.67252-5.765307-14.453177-14.939247-15.389502-25.758664L69.597613 423.040922c-2.165316-18.313088 10.868535-35.414581 29.665647-38.062897L103.331925 384.978025 103.331925 384.978025zM196.576609 384.978025 196.576609 384.978025l627.938546 0 0-49.625234L546.461371 335.352791l0 0c-9.400091 0-18.329461-4.117784-25.048489-11.110035L402.363486 196.067514 196.576609 196.067514 196.576609 384.978025 196.576609 384.978025zM879.469767 452.916347 879.469767 452.916347l-20.267603 0-0.469698 0-0.969071 0-694.906773 0-0.984421 0-20.218484 0 45.781696 366.728382 646.218888 0L879.469767 452.916347 879.469767 452.916347z",
    )

    /** 版本选择页「添加已有文件夹」的圆圈加号（`PageSelectLeft.xaml.vb:103`）。 */
    val selectAddExistFolder by v(
        "PclSelectAddExistFolder",
        "M512.277 954.412c-118.89 0-230.659-46.078-314.73-129.73S67.12 629.666 67.12 511.222s46.327-229.744 130.398-313.427 195.82-129.73 314.73-129.73 230.659 46.078 314.72 129.73S957.397 392.81 957.397 511.183 911.078 740.96 826.97 824.642s-195.8 129.77-314.692 129.77z m0-822.784c-101.972 0-197.809 39.494-269.865 111.222s-111.7 166.997-111.7 268.373 39.653 196.695 111.67 268.335S410.246 890.78 512.248 890.78s197.809-39.484 269.865-111.222 111.7-166.998 111.67-268.374c-0.03-101.375-39.654-196.665-111.67-268.303S614.22 131.628 512.277 131.628z m222.585 347.8H544.073V288.64c-0.76-17.561-15.613-31.18-33.173-30.419-16.495 0.714-29.704 13.924-30.419 30.419v190.787H289.703c-17.56 0.761-31.179 15.614-30.419 33.174 0.715 16.494 13.924 29.703 30.42 30.418H480.48v190.788c0.761 17.56 15.614 31.179 33.174 30.419 16.494-0.715 29.703-13.925 30.418-30.42V543.02h190.788c17.56 0.762 32.413-12.857 33.173-30.418 0.762-17.561-12.858-32.414-30.419-33.174a31.683 31.683 0 0 0-2.753 0z",
    )

    /** `PageDownloadLeft.ItemGame` 游戏 / Minecraft。 */
    val dlGame by v(
        "PclDlGame",
        "M445 545c18 0 33 14 33 33v149a182 182 0 1 1-182-182z m282 0a182 182 0 1 1-182 182v-149c0-18 14-33 33-33zM412 611H296a116 116 0 1 0 116 116V611z m315 0H611v116a116 116 0 1 0 116-116zM296 113a182 182 0 0 1 182 182v149a33 33 0 0 1-33 33H296a182 182 0 0 1 0-365z m431 0a182 182 0 0 1 0 365h-149a33 33 0 0 1-33-33V296A182 182 0 0 1 727 113zM296 180a116 116 0 0 0 0 232H412V296c0-62-48-112-109-115z m431 0a116 116 0 0 0-116 116V412h116c62 0 112-48 115-109l0-6a116 116 0 0 0-116-116z",
    )

    /** `PageDownloadLeft` 资源包。 */
    val dlResourcePack by v(
        "PclDlResourcePack",
        "M884.4 130.6H140.6c-41.9 0-76 34.1-76 76v613.3c0 41.9 34.1 76 76 76h743.8c41.9 0 76-34.1 76-76V206.6c0-41.9-34.1-76-76-76z m-743.8 72h743.8c2.2 0 4 1.8 4 4v371.3L796 461.7c-21.7-27.3-54.1-43.7-88.8-45-34.7-1.3-68.1 12.7-91.7 38.3L454 630c-2.8 3-7.2 3.5-10.5 1.3l-103-70.3c-31.5-21.5-72.8-22.5-105.3-2.7l-98.6 60.1V206.6c0-2.2 1.8-4 4-4z m743.8 621.3H140.6c-2.2 0-4-1.8-4-4V702.7l136.1-83c8.4-5.1 19.1-4.8 27.2 0.7l103 70.3c15.9 10.8 35.1 15.6 54.2 13.4 19-2.2 36.7-11.2 49.8-25.3l161.6-175c9.5-10.3 22.3-15.7 36.2-15.1 13.9 0.5 26.3 6.8 35.1 17.8l148.7 187v126.3c-0.1 2.3-1.9 4.1-4.1 4.1z M231.8 400.6a69.6 69.6 0 1 0 98.4-98.4 69.6 69.6 0 1 0-98.4 98.4Z",
    )

    /** `PageDownloadLeft` 光影。 */
    val dlShader by v(
        "PclDlShader",
        "M512 0c25 0 42 17 42 42v85c0 25-17 42-42 42s-42-17-42-42V42c0-25 17-42 42-42zM512 853c25 0 42 17 42 42v85c0 25-17 42-42 42s-42-17-42-42v-85c0-25 17-42 42-42zM209 149c-17-17-42-17-59 0-17 17-17 42 0 59l59 59c17 17 42 17 59 0 17-17 17-42 0-59L209 149zM755 755c17-17 42-17 59 0l59 59c17 17 17 42 0 59s-42 17-59 0l-59-59c-17-17-17-46 0-59zM42 469c-25 0-42 17-42 42s17 42 42 42h85c25 0 42-17 42-42s-17-42-42-42H42zM853 512c0-25 17-42 42-42h85c25 0 42 17 42 42s-17 42-42 42h-85c-25 0-42-17-42-42zM149 814c-17 17-17 42 0 59 17 17 42 17 59 0l59-59c17-17 17-42 0-59-17-17-42-17-59 0l-59 59zM755 268c-17-17-17-42 0-59l59-59c17-17 42-17 59 0s17 42 0 59l-59 59c-17 17-46 17-59 0z M512 213c-166 0-298 132-298 298s132 298 298 298 298-132 298-298-132-298-298-298z m0 512c-119 0-213-93-213-213s93-213 213-213 213 93 213 213-93 213-213 213z",
    )

    /** `PageOtherLeft.ItemHelp` 帮助。 */
    val otherHelp by v(
        "PclOtherHelp",
        "M520.6 620.3c-11.3-0.6-20.1-4-26.9-10.5-6.6-6.3-8.1-11-10.1-20.8-1.9-9.5-1.5-16.7-1-24.9l0.3-5.3c0.5-9.9 3.5-19.6 8.8-28.1 5.7-9 12.5-17.2 20.8-25.1 8.6-8 17.7-15.7 27-22.9 9.4-7.2 18.7-14.8 27.7-22.7 9-7.9 16.2-15.8 22.1-24.3 6.2-9 9.3-18.8 9.3-29.4 1.2-20.3-6.5-37.7-22.8-51.3-16-13.3-37.4-20-63.5-20-13.7 0-26.3 3.3-37.4 10-10.9 6.5-20.2 14.5-27.7 23.8-7.5 9.2-13.5 19-17.9 29.2-4.5 10.6-6.7 19.4-6.7 26.8 0 9.2-3.3 16-10.1 20.8-6.9 4.8-14.6 7.3-22.8 7.3h-1.3c-9-0.3-17-3.3-24.6-9.2-7.3-5.6-11.1-14.6-11.6-27.5-0.6-11.5 1.9-26.1 7.2-43.5 5.4-17.4 14.8-34.4 28.1-50.5 13.4-16.3 31.2-30.4 52.8-41.8 21.6-11.4 49.2-17.2 81.9-17.2 26.4 0 49.6 3.9 69.1 11.7 19.4 7.7 35.4 18.2 47.5 31.1l1.6 1.7c11.8 12.6 20.3 21.7 29.4 44.4 11.6 28.9 7.1 52.1 5.5 58.5-5.8 22.6-12.6 37.7-22.7 50.4-11.7 14.6-24.9 28.2-39.2 40.4-14 11.7-39.2 33.3-39.2 33.3-13.3 11.4-19.4 22.1-18.6 32.9V587c0.5 8.7-2.4 16.1-8.8 22.8-6.2 6.4-14.8 10-26.2 10.5zM519 766.1c-13 0-23.6-4.2-32.2-12.9-8.7-8.7-13-19-13-31.4 0-12.9 4.2-23.5 12.9-32.2 8.7-8.7 19.2-12.9 32.2-12.9 13 0 23.5 4.2 32.2 12.9s12.9 19.2 12.9 32.2c0 12.4-4.2 22.7-12.9 31.4-8.6 8.6-19.2 12.9-32.1 12.9z M515 928.3c-228.1 0-413.7-185.6-413.7-413.7S286.9 100.9 515 100.9s413.7 185.6 413.7 413.7c0.1 228.1-185.5 413.7-413.7 413.7z m0-747.4c-184 0-333.7 149.7-333.7 333.7S331 848.3 515 848.3s333.7-149.7 333.7-333.7S699 180.9 515 180.9z",
    )

    /** `PageOtherLeft.ItemAbout` 关于。 */
    val otherAbout by v(
        "PclOtherAbout",
        "M149.883623 873.911618c47.094581 47.094581 101.765247 83.95121 162.783444 109.75085 63.065787 26.618676 130.226755 40.337532 199.230553 40.337532 69.003799 0 136.164767-13.514097 199.230554-40.337532 61.018196-25.79964 115.688862-62.656269 162.783444-109.75085s83.95121-101.765247 109.75085-162.783444c26.618676-63.065787 40.337532-130.226755 40.337532-199.230554 0-69.003799-13.514097-136.164767-40.337532-199.230553-25.79964-61.018196-62.656269-115.688862-109.75085-162.783444-46.889822-46.889822-101.765247-83.95121-162.783444-109.75085C648.062388 13.514097 580.90142 0 511.89762 0s-136.164767 13.514097-199.230553 40.337532c-61.018196 25.79964-115.688862 62.656269-162.783444 109.75085s-83.95121 101.765247-109.75085 162.783444C13.514097 375.732853 0 442.893821 0 511.89762s13.514097 136.164767 40.337532 199.230554c25.594881 61.018196 62.656269 115.688862 109.546091 162.783444zM97.670066 511.89762c0-228.511098 185.921216-414.227554 414.227554-414.227554 228.511098 0 414.227554 185.921216 414.227555 414.227554S740.408718 926.125175 511.89762 926.125175c-228.511098 0-414.227554-185.716457-414.227554-414.227555z M539.130574 244.277544c-8.190362-4.709458-17.609278-7.371326-27.232954-7.371325-9.623675 0-19.042591 2.457109-27.232953 7.371325-16.790242 9.623675-27.232953 27.847231-27.232953 47.299341 0 30.09958 24.366327 54.465907 54.465906 54.465906 30.09958 0 54.465907-24.366327 54.465907-54.465906 0-19.45211-10.442711-37.470906-27.232953-47.299341zM566.363527 732.218356v-284.615077c0-30.09958-24.366327-54.465907-54.465907-54.465906-30.09958 0-54.465907 24.366327-54.465906 54.465906v284.615077c0 30.09958 24.366327 54.465907 54.465906 54.465907 30.09958 0 54.465907-24.366327 54.465907-54.465907z",
    )

    /** `PageOtherLeft.ItemTest` 工具。 */
    val otherTools by v(
        "PclOtherTools",
        "M511 995a128 128 0 0 1-57-13L70 791a126 126 0 0 1-70-113V311a126 126 0 0 1 15-60V248c1-2 3-5 5-8a127 127 0 0 1 49-42L454 13a128 128 0 0 1 112 0l383 190a126 126 0 0 1 72 113v360a126 126 0 0 1-70 115L568 984c-17 7-37 11-57 11z m42-470v370l360-178c14-7 23-21 23-38v-335L554 524zM85 330v347a42 42 0 0 0 23 38l360 178V523L85 330zM135 260l375 189 137-65L286 188 135 260z m245-118l363 197 150-71-365-180a42 42 0 0 0-37 0l-111 53z",
    )

    /** `PageOtherLeft.ItemFeedback` 反馈。 */
    val otherFeedback by v(
        "PclOtherFeedback",
        "M613.717333 64.426667l3.413334 3.242666 331.861333 331.861334a85.333333 85.333333 0 0 1 3.2 117.269333l-3.2 3.413333L573.162667 896H960a21.333333 21.333333 0 0 1 21.333333 21.333333v42.666667a21.333333 21.333333 0 0 1-21.333333 21.333333H64a21.333333 21.333333 0 0 1-21.333333-21.333333v-42.666667a21.333333 21.333333 0 0 1 21.333333-21.333333h295.338667L74.069333 610.709333a85.333333 85.333333 0 0 1-3.221333-117.269333l3.2-3.413333 422.4-422.357334a85.333333 85.333333 0 0 1 117.269333-3.221333z m-20.629333 99.882666l-21.418667 321.493334a85.333333 85.333333 0 0 1-74.944 79.04l-4.522666 0.426666-321.493334 21.44 295.552 295.530667 422.4-422.378667L593.066667 164.309333z m-86.442667 13.824L184.533333 500.266667l301.994667-20.117334 20.117333-301.994666z",
    )

    /** `PageOtherLeft.ItemVote` 投票。 */
    val otherVote by v(
        "PclOtherVote",
        "M979 1024H45c-24.9 0-45-20.1-45-45s20.1-45 45-45h934c24.9 0 45 20.1 45 45s-20.1 45-45 45zM135 887C60.6 887 0 826.4 0 752V334c0-74.4 60.6-135 135-135s135 60.6 135 135v418c0 74.4-60.6 135-135 135z m0-598c-24.8 0-45 20.2-45 45v418c0 24.8 20.2 45 45 45s45-20.2 45-45V334c0-24.8-20.2-45-45-45zM512 887c-74.4 0-135-60.6-135-135V532c0-74.4 60.6-135 135-135s135 60.6 135 135v220c0 74.4-60.6 135-135 135z m0-400c-24.8 0-45 20.2-45 45v220c0 24.8 20.2 45 45 45s45-20.2 45-45V532c0-24.8-20.2-45-45-45zM889 887c-74.4 0-135-60.6-135-135V135C754 60.6 814.6 0 889 0s135 60.6 135 135v617c0 74.4-60.6 135-135 135z m0-797c-24.8 0-45 20.2-45 45v617c0 24.8 20.2 45 45 45s45-20.2 45-45V135c0-24.8-20.2-45-45-45z",
    )

    /** `PageSetupLeft.ItemLaunch` 游戏。 */
    val setupLaunch by v(
        "PclSetupLaunch",
        "M52.1,164.5c-1.4,0-3.1-0.5-4.2-1.3c-2.6-1.7-4-4.2-4-7V43.8c0-2.9,1.6-5.8,4.1-7c1.2-0.8,2.7-1.2,4.1-1.2c1.5,0,2.9,0.4,4.2,1.2L153.1,93c0,0,0.1,0,0.1,0.1c2.6,1.7,4,4.2,4,7c0,3-1.7,5.8-4.2,7.1l-96.8,56.2C55.1,164,53.5,164.5,52.1,164.5z M60.4,142.1l72.1-42.1L60.4,58.2V142.1z",
    )

    /** `PageSetupLeft.ItemUI` 个性化。 */
    val setupUi by v(
        "PclSetupUi",
        "M764.0 0.0a215.4 215.4 0 0 0-76.2 13.9l-9.0 3.6c-49.1 20.7-88.5 30.5-115.4 30.5-27.0 0-66.4-9.8-116.6-31.0a217.5 217.5 0 0 0-72.1-16.7l-9.1-0.3-3.8-0.0-8.6 0.3-4.2 0.2A160.7 160.7 0 0 0 250.4 45.3l-219.3 212.4a102.3 102.3 0 0 0-11.2 134.2l106.3 144.5 3.3 4.3a102.4 102.4 0 0 0 112.8 31.6l5.6-2.1V883.2a140.7 140.7 0 0 0 140.7 140.7h372.1l5.6-0.1a140.7 140.7 0 0 0 135.1-140.6l-0.0-318.6 1.1 0.7a102.3 102.3 0 0 0 141.9-44.2l70.9-144.3a102.3 102.3 0 0 0-20.6-118.6L875.8 45.3A160.7 160.7 0 0 0 764.0 0.0z m-357.3 111.4C468.4 137.6 520.5 150.6 563.1 150.6c42.4 0 94.5-12.9 156.1-38.9A112.5 112.5 0 0 1 764.0 102.4c15.1 0 29.6 5.8 40.5 16.4L1023.9 331.4l-70.9 144.3-93.0-65.6a38.3 38.3 0 0 0-60.5 31.3V883.2a38.3 38.3 0 0 1-38.3 38.3H388.8a38.3 38.3 0 0 1-38.3-38.3V445.1a38.3 38.3 0 0 0-61.6-30.4l-80.0 61.2L102.3 331.3l219.3-212.4a58.3 58.3 0 0 1 35.5-16.2L362.1 102.4l6.3 0.1a115.1 115.1 0 0 1 38.2 8.8z",
    )

    /** `MySearchBox` 放大镜（含负坐标，由包围盒自动平移）。 */
    val search by lazy {
        pclVector(
            "PclSearch",
            "M675.9168 242.816C556.3008 123.2 362.4448 123.2 242.8288 242.816 123.2128 362.432 123.2128 556.288 242.8288 675.904 362.4448 795.52 556.3008 795.52 675.9168 675.904 795.5328 556.288 795.5328 362.432 675.9168 242.816L675.9168 242.816ZM1000.7168 892.48C1030.6048 922.368 1030.6048 970.816 1000.7168 1000.704 970.8288 1030.656 922.3808 1030.656 892.4288 1000.704L730.0608 838.336C728.1408 836.416 727.4368 833.92 725.7728 831.872 546.3168 960.448 295.7568 945.408 134.5408 784.192-44.8512 604.8-44.8512 313.92 134.5408 134.528 313.9328-44.864 604.8128-44.864 784.2048 134.528 945.4208 295.744 960.4608 546.304 831.8848 725.76 833.9328 727.424 836.4288 728.128 838.3488 730.048L1000.7168 892.48Z",
        )
    }

    /** 正版登录（微软）图标，`PageLaunchLeft.RadioLoginType5`。 */
    val loginMicrosoft by v(
        "PclLoginMicrosoft",
        "M511.488256 95.184408c35.310345 22.516742 95.184408 55.78011 167.34033 84.437781 75.738131 29.681159 148.405797 40.93953 191.392304 45.033483v353.615193c0 73.691154-50.662669 164.781609-136.123938 244.101949C649.65917 901.181409 558.568716 942.12094 512 942.12094c-46.568716 0-137.65917-40.93953-222.096952-119.748126C204.441779 742.54073 153.77911 651.450275 153.77911 577.247376v-353.103448c42.474763-4.093953 116.165917-15.352324 191.904048-45.545227 75.226387-30.192904 133.565217-63.456272 165.805098-83.414293M512 0c-4.093953 0-8.187906 1.535232-11.258371 3.582209l-14.84058 10.234882c-1.023488 0.511744-67.550225 47.592204-170.410794 88.531735-100.813593 39.916042-198.556722 41.963018-199.58021 41.963018l-25.075462 0.511744c-10.746627 0.511744-18.934533 8.187906-18.934533 18.422789v414.000999c0 216.97951 286.064968 446.24088 440.09995 446.24088s440.09995-229.261369 440.09995-445.729136V163.758121c0-10.234883-8.69965-18.422789-18.934533-18.422789l-24.563718-0.511744c-1.023488 0-98.766617-2.046977-199.58021-41.963018-103.372314-40.93953-170.410795-88.01999-170.922538-88.531734L523.258371 3.582209c-3.070465-2.558721-7.164418-3.582209-11.258371-3.582209z M743.308346 410.930535l-260.477761 260.477761c-15.864068 15.864068-41.963018 15.864068-57.827087 0l-144.823588-144.823588c-15.864068-15.864068-15.864068-41.963018 0-57.827087 8.187906-8.187906 18.422789-11.770115 29.169415-11.770115 10.234883 0 20.981509 4.093953 29.169416 11.770115l115.654173 115.654173L685.993003 352.591704c15.864068-15.864068 41.963018-15.864068 57.827087 0 15.352324 16.375812 15.352324 42.474763-0.511744 58.338831z",
    )

    /** 离线登录图标，`PageLaunchLeft.RadioLoginType0`。 */
    val loginOffline by v(
        "PclLoginOffline",
        "M533.293176 788.841412a60.235294 60.235294 0 1 1 85.202824 85.202823l-42.616471 42.586353c-129.355294 129.385412-339.124706 129.385412-468.510117 0-129.385412-129.385412-129.385412-339.124706 0-468.510117l42.586353-42.616471a60.235294 60.235294 0 1 1 85.202823 85.202824l-42.61647 42.586352a210.823529 210.823529 0 1 0 298.164706 298.164706l42.586352-42.61647z m255.548236-255.548236l42.61647-42.586352a210.823529 210.823529 0 1 0-298.164706-298.164706l-42.586352 42.61647a60.235294 60.235294 0 1 1-85.202824-85.202823l42.616471-42.586353c129.355294-129.385412 339.124706-129.385412 468.510117 0 129.385412 129.385412 129.385412 339.1247 0 468.510117l-42.61647 42.61647a60.235294 60.235294 0 1 1-85.202824-85.202823z",
    )

    /** `PageLoginMs.PanEmpty` 的「未登录正版」人像图标（40 宽、ColorBrush2 @ 0.7）。 */
    val loginMsSkin by v(
        "PclLoginMsSkin",
        "M764.0003 0.076794a215.433442 215.433442 0 0 0-76.282279 13.950954l-9.06172 3.686123c-49.148314 20.734445-88.518161 30.53851-115.498538 30.53851-27.031573 0-66.478214-9.855261-116.676049-31.050471a217.583681 217.583681 0 0 0-72.186586-16.766743l-9.138515-0.307177-3.839712-0.051196-8.626553 0.307177-4.223683 0.281579A160.755943 160.755943 0 0 0 250.477214 45.385396l-219.32435 212.438467a102.392321 102.392321 0 0 0-11.263156 134.210734l106.360023 144.552359 3.378947 4.351674a102.469115 102.469115 0 0 0 112.810739 31.690423l5.657176-2.175837V883.210559a140.789441 140.789441 0 0 0 140.789441 140.789441h372.170487l5.657175-0.102392a140.789441 140.789441 0 0 0 135.132266-140.687049l-0.025599-318.6705 1.177512 0.716747a102.392321 102.392321 0 0 0 141.941355-44.233483l70.906682-144.39877a102.392321 102.392321 0 0 0-20.657651-118.647101L875.86391 45.385396A160.730345 160.730345 0 0 0 764.0003 0.076794z m-357.349199 111.454041C468.444867 137.615279 520.562558 150.644702 563.157763 150.644702c42.492813 0 94.584906-12.978227 156.199485-38.985876A112.580356 112.580356 0 0 1 764.0003 102.469115c15.154063 0 29.693773 5.887558 40.598555 16.433967L1023.923206 331.495138l-70.906682 144.39877-93.023423-65.684674a38.39712 38.39712 0 0 0-60.53946 31.383247V883.210559a38.39712 38.39712 0 0 1-38.39712 38.39712H388.886034a38.39712 38.39712 0 0 1-38.397121-38.39712V445.176212a38.39712 38.39712 0 0 0-61.691373-30.487314l-80.070795 61.20501L102.392321 331.341549l219.32435-212.438467a58.363623 58.363623 0 0 1 35.581332-16.229183L362.110442 102.469115l6.322726 0.179186a115.191361 115.191361 0 0 1 38.217933 8.882534z",
    )

    val loginMsEdit by v(
        "PclLoginMsEdit",
        "M462.336 924.891429L73.142857 950.857143l25.965714-389.193143 467.017143-467.017143a73.398857 73.398857 0 0 1 103.789715 0l259.437714 259.437714a73.398857 73.398857 0 0 1 0 103.789715l-467.017143 467.017143z m155.684571-778.349715L202.861714 561.664l259.474286 259.474286L877.458286 405.942857 618.057143 146.541714zM151.003429 873.033143l233.508571-25.965714-207.579429-207.579429-25.965714 233.545143z m544.841142-492.982857l51.894858 51.894857-233.508572 233.508571-51.931428-51.894857 233.545142-233.508571z",
    )

    /**
     * 第三方登录（Authlib-Injector / 统一通行证）的证件卡图标。
     *
     * 原版 `Logo.IconButtonCard`：PCL2 在 `PageLaunchLeft.xaml.vb:350/361` 用它作为
     * 「登录方式」胶囊与登录页标题的图标。徽章里是一个人像 + 三条横线，像一张身份证。
     */
    val loginCard by v(
        "PclLoginCard",
        "M834.5 684.1c-31.2-70.4-98.9-120.9-179.1-127.3 63.5-8.5 112.6-63 112.6-128.8 0-71.8-58.2-130-130-130s-130 58.2-130 130c0 65.9 49 120.3 112.6 128.8-80.2 6.4-148 57-179.1 127.3-8.7 19.7 6 42 27.6 42 12.1 0 22.7-7.5 27.7-18.5 24.3-53.9 78.5-91.5 141.3-91.5s117 37.6 141.3 91.5c5 11.1 15.6 18.5 27.7 18.5 21.4 0 36.1-22.3 27.4-42zM567.9 427.9c0-38.6 31.4-70 70-70s70 31.4 70 70-31.4 70-70 70-70-31.4-70-70zM460.3 347.9H216.9c-16.6 0-30 13.4-30 30s13.4 30 30 30h243.3c16.6 0 30-13.4 30-30 0.1-16.5-13.4-30-29.9-30zM367.4 459.6H216.9c-16.6 0-30 13.4-30 30s13.4 30 30 30h150.4c16.6 0 30-13.4 30-30 0.1-16.6-13.4-30-29.9-30zM297.4 571.2H217c-16.6 0-30 13.4-30 30s13.4 30 30 30h80.4c16.6 0 30-13.4 30-30 0-16.5-13.5-30-30-30zM900 236v552H124V236h776m0-60H124c-33.1 0-60 26.9-60 60v552c0 33.1 26.9 60 60 60h776c33.1 0 60-26.9 60-60V236c0-33.1-26.9-60-60-60z",
    )

    /**
     * 第三方账号面板左侧的「更换角色」图标。
     *
     * 原版 `PageLoginAuthSkin.xaml:50` 的 `BtnEdit`：一支铅笔。
     */
    val loginEditRole by v(
        "PclLoginEditRole",
        "M53.2929,21.2929L54.7071,22.7071C56.4645,24.4645 56.4645,27.3137 54.7071,29.0711L52.2323,31.5459L44.4541,23.7677L46.9289,21.2929C48.6863,19.5355 51.5355,19.5355 53.2929,21.2929Z M31.7262,52.052L23.948,44.2738L43.0399,25.182L50.818,32.9601L31.7262,52.052Z M23.2409,47.1023L28.8977,52.7591L21.0463,54.9537L23.2409,47.1023Z",
    )

    /**
     * 第三方账号面板右侧的「退出登录」图标。
     *
     * 原版 `PageLoginAuthSkin.xaml:61` 的 `BtnExit`：一个门框 + 向右的出口箭头。
     * 之前误用了 `loginMsSwitch`（圆环 + 双箭头），缩小后糊成一个蓝点，辨识不出。
     */
    val loginExit by v(
        "PclLoginExit",
        "M51.0071,19.0027L51.0071,27.0038L48.0067,27.0038L48.0067,22.0031L25.0035,22.0031L25.0035,54.0075L48.0067,54.0075L48.0067,49.0068L51.0071,49.0068L51.0071,57.008L22.1698,57.008L22.0031,19.0027L51.0071,19.0027Z M30.0042,35.0049L45.2563,35.0049L37.005,28.0039L47.0066,28.0039L58.5082,38.0053L47.0066,48.0067L37.005,48.0067L45.2563,41.0057L30.0042,41.0057L30.0042,35.0049Z",
    )

    val loginMsSwitch by v(        "PclLoginMsSwitch",
        "M512 0A512 512 0 1 0 512 512 512 512 0 0 0 512 0z m0 941.407086A429.407086 429.407086 0 1 1 941.407086 512 429.407086 429.407086 0 0 1 512 941.407086z m235.139657-368.64H264.045714a43.505371 43.505371 0 0 0-31.246628 72.060343l159.305143 166.765714a41.281829 41.281829 0 1 0 59.626057-56.788114l-94.997943-99.474286H747.227429a41.311086 41.311086 0 1 0 0-82.622172zM262.670629 450.940343H745.764571a43.505371 43.505371 0 0 0 31.246629-72.352914l-159.305143-166.765715a41.281829 41.281829 0 1 0-59.713828 57.022172l94.968685 99.474285H262.670629a41.281829 41.281829 0 0 0 0 82.563658z",
    )

    val personFill by v(
        "PclPersonFill",
        "M660.338 528.065c63.61-46.825 105.131-121.964 105.131-206.83 0-141.7-115.29-256.987-256.997-256.987-141.706 0-256.998 115.288-256.998 256.987 0 85.901 42.52 161.887 107.456 208.562-152.1 59.92-260.185 207.961-260.185 381.077 0 21.276 17.253 38.53 38.53 38.53 21.278 0 38.53-17.254 38.53-38.53 0-183.426 149.232-332.671 332.667-332.671 1.589 0 3.113-0.207 4.694-0.244 0.8 0.056 1.553 0.244 2.362 0.244 183.434 0 332.664 149.245 332.664 332.671 0 21.276 17.255 38.53 38.533 38.53 21.277 0 38.53-17.254 38.53-38.53 0-174.885-110.354-324.13-264.917-382.809z m-331.803-206.83c0-99.22 80.72-179.927 179.935-179.927s179.937 80.708 179.937 179.927c0 99.203-80.721 179.91-179.937 179.91s-179.935-80.708-179.935-179.91z",
    )

    /** `MyCheckBox.ShapeCheck` 对勾。 */
    val modEnable by v("ModEnable", "F0 M512 0a512 512 0 1 0 512 512A512 512 0 0 0 512 0z m0 921.6a409.6 409.6 0 1 1 409.6-409.6 409.6 409.6 0 0 1-409.6 409.6z M716.8 339.968l-256 253.44L328.192 460.8A51.2 51.2 0 0 0 256 532.992l168.448 168.96a51.2 51.2 0 0 0 72.704 0l289.28-289.792A51.2 51.2 0 0 0 716.8 339.968z")
    val modDisable by v("ModDisable", "F0 M508 990.4c-261.6 0-474.4-212-474.4-474.4S246.4 41.6 508 41.6s474.4 212 474.4 474.4S769.6 990.4 508 990.4zM508 136.8c-209.6 0-379.2 169.6-379.2 379.2 0 209.6 169.6 379.2 379.2 379.2s379.2-169.6 379.2-379.2C887.2 306.4 717.6 136.8 508 136.8zM697.6 563.2 318.4 563.2c-26.4 0-47.2-21.6-47.2-47.2 0-26.4 21.6-47.2 47.2-47.2l379.2 0c26.4 0 47.2 21.6 47.2 47.2C744.8 542.4 724 563.2 697.6 563.2z")

    val check by v(
        "PclCheck",
        "M0,6L1.5,4.5 4.5,7.5 10.5,1.5 12,3 4.5,10.5 0,6z",
    )

    /** `MyCard.MainSwap` 折叠箭头（朝下，展开态旋转 180° 朝上）。 */
    val cardSwap by v(
        "PclCardSwap",
        "M2,4 l-2,2 10,10 10,-10 -2,-2 -8,8 -8,-8 z",
    )

    // Official Material Symbols paths from google/material-design-icons at 10ecc147.
    // SVG paths unchanged; adapted to the tight-fitting Compose sidebar sizing.
    val setupControl by v("PclSetupControl", "M480-80q-117 0-198.5-81.5T200-360v-160h560v160q0 117-81.5 198.5T480-80ZM200-600q0-105 68-183.5T440-877v277H200Zm320 0v-277q104 15 172 93.5T760-600H520Z")
    val setupGamepad by v("PclSetupGamepad", "M182-200q-51 0-79-35.5T82-322l42-300q9-60 53.5-99T282-760h396q60 0 104.5 39t53.5 99l42 300q7 51-21 86.5T778-200q-21 0-39-7.5T706-230l-90-90H344l-90 90q-15 15-33 22.5t-39 7.5Zm16-86 114-114h336l114 114q2 2 16 6 11 0 17.5-6.5T800-304l-44-308q-4-29-26-48.5T678-680H282q-30 0-52 19.5T204-612l-44 308q-2 11 4.5 17.5T182-280q2 0 16-6Zm482-154q17 0 28.5-11.5T720-480q0-17-11.5-28.5T680-520q-17 0-28.5 11.5T640-480q0 17 11.5 28.5T680-440Zm-80-120q17 0 28.5-11.5T640-600q0-17-11.5-28.5T600-640q-17 0-28.5 11.5T560-600q0 17 11.5 28.5T600-560Zm-120 80Zm-170-30v40q0 13 8.5 21.5T340-440q13 0 21.5-8.5T370-470v-40h40q13 0 21.5-8.5T440-540q0-13-8.5-21.5T410-570h-40v-40q0-13-8.5-21.5T340-640q-13 0-21.5 8.5T310-610v40h-40q-13 0-21.5 8.5T240-540q0 13 8.5 21.5T270-510h40Z")
    val setupJava by v("PclSetupJava", "M160-160q-33 0-56.5-23.5T80-240v-480q0-33 23.5-56.5T160-800h640q33 0 56.5 23.5T880-720v480q0 33-23.5 56.5T800-160H160Zm0-80h640v-400H160v400Zm140-40-56-56 103-104-104-104 57-56 160 160-160 160Zm180 0v-80h240v80H480Z")
    /** 运行库列表用的 Java 咖啡杯。 */
    val javaCup by v(
        "PclJavaCup",
        "m10.64,0.07c1.27,2.99 -4.55,4.83 -5.09,7.32 -0.49,2.29 3.45,4.98 3.45,4.98 -0.6,-0.95 -1.04,-1.75 -1.64,-3.22C6.35,6.65 13.56,4.4 10.64,0.07ZM14.48,4.23s-5.09,0.32 -5.34,3.65c-0.12,1.48 1.34,2.26 1.39,3.34 0.04,0.88 -0.88,1.61 -0.88,1.61 0,0 1.64,-0.3 2.15,-1.64 0.57,-1.49 -1.1,-2.51 -0.93,-3.7 0.16,-1.14 3.62,-3.25 3.62,-3.25h0ZM15.72,11.89c-0.53,-0.02 -1.13,0.17 -1.67,0.57 1.05,-0.23 1.95,0.43 1.95,1.19 0,1.7 -2.43,3.31 -2.43,3.31 0,0 3.76,-0.42 3.76,-3.22 0,-1.16 -0.72,-1.8 -1.61,-1.84h0ZM5.74,11.92c-1.31,0.05 -3.93,0.26 -3.93,1.27 0,1.41 6.1,1.52 10.46,0.65 0,0 1.19,-0.83 1.5,-1.13 -2.86,0.59 -9.39,0.69 -9.39,0.17 0,-0.47 2.09,-0.96 2.09,-0.96 0,0 -0.3,-0.01 -0.73,0h0ZM5.34,14.52c-0.72,0 -1.78,0.56 -1.78,1.1 0,1.1 5.4,1.94 9.39,0.34l-1.39,-0.85c-2.7,0.88 -7.7,0.59 -6.22,-0.59h0ZM6.02,16.98c-0.98,0 -1.61,0.62 -1.61,1.07 0,1.4 5.85,1.54 8.17,0.11l-1.47,-0.96c-1.73,0.75 -6.09,0.86 -5.09,-0.23h0ZM2.74,18.25c-1.6,-0.03 -2.63,0.69 -2.63,1.3 0,3.23 16.37,3.08 16.37,-0.23 0,-0.55 -0.65,-0.81 -0.88,-0.93 1.34,3.16 -13.37,2.91 -13.37,1.05 0,-0.42 1.09,-0.85 2.09,-0.65l-0.85,-0.48c-0.24,-0.04 -0.49,-0.05 -0.74,-0.06h0ZM18.21,20.43c-2.49,2.41 -8.78,3.27 -15.13,1.78 6.34,2.65 15.09,1.18 15.13,-1.78h0Z",
    )
    val edit by v(
        "PclEdit",
        "M462.336 924.891429L73.142857 950.857143l25.965714-389.193143 467.017143-467.017143a73.398857 73.398857 0 0 1 103.789715 0l259.437714 259.437714a73.398857 73.398857 0 0 1 0 103.789715l-467.017143 467.017143z m155.684571-778.349715L202.861714 561.664l259.474286 259.474286L877.458286 405.942857 618.057143 146.541714zM151.003429 873.033143l233.508571-25.965714-207.579429-207.579429-25.965714 233.545143z m544.841142-492.982857l51.894858 51.894857-233.508572 233.508571-51.931428-51.894857 233.545142-233.508571z",
    )

    val restartAlt by v(
        "PclRestartAlt",
        "M440,838q-121,-15 -200.5,-105.5T160,520q0,-66 26,-126.5T260,288l57,57q-38,34 -57.5,79T240,520q0,88 56,155.5T440,758v80ZM520,838v-80q87,-16 143.5,-83T720,520q0,-100 -70,-170t-170,-70h-3l44,44 -56,56 -140,-140 140,-140 56,56 -44,44h3q134,0 227,93t93,227q0,121 -79.5,211.5T520,838Z",
    )

    val refresh by v(
        "PclRefresh",
        "M512.0 838.3c-80.2 0-153.4-29.3-210.2-77.4l75.5-75.5c11.5-11.5 25.8-22.0 25.8-37.0a27.2 27.2 0 0 0-27.1-27.1H104.0c-27.1 0-27.1 23.9-27.1 27.1v271.9a27.1 27.1 0 0 0 27.1 27.1c15.0 0 27.8-16.6 42.5-31.2l77.9-77.9c76.6 67.7 177.1 108.9 287.4 108.9 221.7 0 404.5-166.0 431.2-380.6h-109.8c-25.9 154.2-159.7 271.9-321.3 271.9zM919.9 76.6c-15.0 0-27.8 16.6-42.5 31.3L799.5 185.8c-76.5-67.7-177.1-108.9-287.4-108.9-221.8 0-404.5 166.1-431.3 380.6H190.6c25.9-154.2 159.7-271.9 321.4-271.9 80.2 0 153.4 29.3 210.1 77.4l-75.5 75.5c-11.6 11.5-25.8 22.0-25.8 37.1a27.2 27.2 0 0 0 27.1 27.1h271.9c27.1 0 27.1-23.9 27.1-27.1V103.8a27.1 27.1 0 0 0-27.1-27.1z",
    )
    val delete by v(
        "PclDelete",
        "F1 M 26.9166,22.1667L 37.9999,33.25L 49.0832,22.1668L 53.8332,26.9168L 42.7499,38L 53.8332,49.0834L 49.0833,53.8334L 37.9999,42.75L 26.9166,53.8334L 22.1666,49.0833L 33.25,38L 22.1667,26.9167L 26.9166,22.1667 Z",
    )
    // ---- Material Symbols（Apache-2.0）：版本列表与版本独立设置用到的图标 ----
    val favorite by v("PclFavorite", "m480-120-58-52q-101-91-167-157T150-447.5Q111-500 95.5-544T80-634q0-94 63-157t157-63q52 0 99 22t81 62q34-40 81-62t99-22q94 0 157 63t63 157q0 46-15.5 90T810-447.5Q771-395 705-329T538-172l-58 52Zm0-108q96-86 158-147.5t98-107q36-45.5 50-81t14-70.5q0-60-40-100t-100-40q-47 0-87 26.5T518-680h-76q-15-41-55-67.5T300-774q-60 0-100 40t-40 100q0 35 14 70.5t50 81q36 45.5 98 107T480-228Zm0-273Z")
    val favoriteFill by v("PclFavoriteFill", "m480-120-58-52q-101-91-167-157T150-447.5Q111-500 95.5-544T80-634q0-94 63-157t157-63q52 0 99 22t81 62q34-40 81-62t99-22q94 0 157 63t63 157q0 46-15.5 90T810-447.5Q771-395 705-329T538-172l-58 52Z")
    val trash by v("PclTrash", "M280-120q-33 0-56.5-23.5T200-200v-520h-40v-80h200v-40h240v40h200v80h-40v520q0 33-23.5 56.5T680-120H280Zm400-600H280v520h400v-520ZM360-280h80v-360h-80v360Zm160 0h80v-360h-80v360ZM280-720v520-520Z")
    val gear by v("PclGear", "m370-80-16-128q-13-5-24.5-12T307-235l-119 50L78-375l103-78q-1-7-1-13.5v-27q0-6.5 1-13.5L78-585l110-190 119 50q11-8 23-15t24-12l16-128h220l16 128q13 5 24.5 12t22.5 15l119-50 110 190-103 78q1 7 1 13.5v27q0 6.5-2 13.5l103 78-110 190-118-50q-11 8-23 15t-24 12L590-80H370Zm70-80h79l14-106q31-8 57.5-23.5T639-327l99 41 39-68-86-65q5-14 7-29.5t2-31.5q0-16-2-31.5t-7-29.5l86-65-39-68-99 42q-22-23-48.5-38.5T533-694l-13-106h-79l-14 106q-31 8-57.5 23.5T321-633l-99-41-39 68 86 64q-5 15-7 30t-2 32q0 16 2 31t7 30l-86 65 39 68 99-42q22 23 48.5 38.5T427-266l13 106Zm42-180q58 0 99-41t41-99q0-58-41-99t-99-41q-59 0-99.5 41T342-480q0 58 40.5 99t99.5 41Zm-2-140Z")
    val wrench by v("PclWrench", "M686-132 444-376q-20 8-40.5 12t-43.5 4q-100 0-170-70t-70-170q0-36 10-68.5t28-61.5l146 146 72-72-146-146q29-18 61.5-28t68.5-10q100 0 170 70t70 170q0 23-4 43.5T584-516l244 242q12 12 12 29t-12 29l-84 84q-12 12-29 12t-29-12Zm29-85 27-27-256-256q18-20 26-46.5t8-53.5q0-60-38.5-104.5T386-758l74 74q12 12 12 28t-12 28L332-500q-12 12-28 12t-28-12l-74-74q4 57 48.5 95.5T354-440q26 0 52.5-8t47.5-25l261 256ZM472-488Z")
    val globe by v("PclGlobe", "M480-80q-83 0-156-31.5T197-197q-54-54-85.5-127T80-480q0-83 31.5-156T197-763q54-54 127-85.5T480-880q83 0 156 31.5T763-763q54 54 85.5 127T880-480q0 83-31.5 156T763-197q-54 54-127 85.5T480-80Zm-40-82v-78q-33 0-56.5-23.5T360-320v-40L168-552q-3 18-5.5 36t-2.5 36q0 121 79.5 212T440-162Zm276-102q41-45 62.5-100.5T800-480q0-98-54.5-179T600-776v16q0 33-23.5 56.5T520-680h-80v80q0 17-11.5 28.5T400-560h-80v80h240q17 0 28.5 11.5T600-440v120h40q26 0 47 15.5t29 40.5Z")
    val photo by v("PclPhoto", "M200-120q-33 0-56.5-23.5T120-200v-560q0-33 23.5-56.5T200-840h560q33 0 56.5 23.5T840-760v560q0 33-23.5 56.5T760-120H200Zm0-80h560v-560H200v560Zm40-80h480L570-480 450-320l-90-120-120 160Zm-40 80v-560 560Z")
    val server by v("PclServer", "M300-720q-25 0-42.5 17.5T240-660q0 25 17.5 42.5T300-600q25 0 42.5-17.5T360-660q0-25-17.5-42.5T300-720Zm0 400q-25 0-42.5 17.5T240-260q0 25 17.5 42.5T300-200q25 0 42.5-17.5T360-260q0-25-17.5-42.5T300-320ZM160-840h640q17 0 28.5 11.5T840-800v280q0 17-11.5 28.5T800-480H160q-17 0-28.5-11.5T120-520v-280q0-17 11.5-28.5T160-840Zm40 80v200h560v-200H200Zm-40 320h640q17 0 28.5 11.5T840-400v280q0 17-11.5 28.5T800-80H160q-17 0-28.5-11.5T120-120v-280q0-17 11.5-28.5T160-440Zm40 80v200h560v-200H200Zm0-400v200-200Zm0 400v200-200Z")
    val addCircle by v("PclAddCircle", "M440-280h80v-160h160v-80H520v-160h-80v160H280v80h160v160Zm40 200q-83 0-156-31.5T197-197q-54-54-85.5-127T80-480q0-83 31.5-156T197-763q54-54 127-85.5T480-880q83 0 156 31.5T763-763q54 54 85.5 127T880-480q0 83-31.5 156T763-197q-54 54-127 85.5T480-80Zm0-80q134 0 227-93t93-227q0-134-93-227t-227-93q-134 0-227 93t-93 227q0 134 93 227t227 93Zm0-320Z")
    val addBox by v(
        "PclAddBox",
        "M440,680h80v-160h160v-80L520,440v-160h-80v160L280,440v80h160v160ZM200,840q-33,0 -56.5,-23.5T120,760v-560q0,-33 23.5,-56.5T200,120h560q33,0 56.5,23.5T840,200v560q0,33 -23.5,56.5T760,840L200,840ZM200,760h560v-560L200,200v560ZM200,200v560,-560Z",
    )
    val fileCopy by v(
        "PclFileCopy",
        "M160,920q-33,0 -56.5,-23.5T80,840v-560h80v560h440v80L160,920ZM320,760q-33,0 -56.5,-23.5T240,680v-560q0,-33 23.5,-56.5T320,40h280l240,240v400q0,33 -23.5,56.5T760,760L320,760ZM560,320h200L560,120v200Z",
    )
    val setupControlManage by v("PclSetupControlManage", "M520-600v-240h320v240H520ZM120-440v-400h320v400H120Zm400 320v-400h320v400H520Zm-400 0v-240h320v240H120Zm80-400h160v-240H200v240Zm400 320h160v-240H600v240Zm0-480h160v-80H600v80ZM200-200h160v-80H200v80Zm160-320Zm240-160Zm0 240ZM360-280Z")
    val setupPlugin by v(
        "PclSetupPlugin",
        "M20.5,11H19V7c0-1.1-0.9-2-2-2h-4V3.5C13,2.12 11.88,1 10.5,1S8,2.12 8,3.5V5H4C2.9,5 2.01,5.9 2.01,7v3.8H3.5C4.88,10.8 6,11.92 6,13.3s-1.12,2.5-2.5,2.5H2V19c0,1.1 0.9,2 2,2h3.8v-1.5c0-1.38 1.12-2.5 2.5-2.5s2.5,1.12 2.5,2.5V21H17c1.1,0 2-0.9 2-2v-4h1.5c1.38,0 2.5-1.12 2.5-2.5S21.88,11 20.5,11z",
    )

    val dlDataPack get() = dlGame
    val setupLink get() = navLink
    val setupSystem get() = navOther
}

/** Equivalent to the old side row's Uniform fit followed by its 18dp height cap. */
internal fun pclIconFit(width: Float, height: Float, maxWidth: Float, maxHeight: Float): Pair<Float, Float> {
    val scale = minOf(maxWidth / width, maxHeight / height)
    return width * scale to height * scale
}
