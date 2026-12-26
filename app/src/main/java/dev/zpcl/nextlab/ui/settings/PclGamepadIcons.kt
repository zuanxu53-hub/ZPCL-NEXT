/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * 「设置 → 手柄设置」按键矢量图标：白底蓝字，跟随 ZPCL 经典色板。
 */
package dev.zpcl.nextlab

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.zpcl.nextlab.pcltheme.PclTextStyle
import dev.zpcl.nextlab.pcltheme.pclPalette
import kotlin.math.min

/**
 * 16 枚手柄按键的 ZPCL 白底蓝字风格矢量图标。
 * 白底 + 主题蓝描边与字形，禁用态自动切灰阶。
 */
@Composable
internal fun GamepadButtonIcon(
    button: GamepadButton,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val p = pclPalette
    val fill = if (enabled) p.white else p.gray8
    val stroke = if (enabled) p.color3 else p.gray5
    val accent = if (enabled) p.color2 else p.gray3
    val softFill = if (enabled) p.color7 else p.gray7
    val ringTint = if (enabled) p.color6 else p.gray6

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val s = min(size.width, size.height)
            val cx = size.width / 2f
            val cy = size.height / 2f
            val strokeW = (s * 0.068f).coerceAtLeast(1.3.dp.toPx())

            when (button) {
                GamepadButton.BUTTON_A,
                GamepadButton.BUTTON_B,
                GamepadButton.BUTTON_X,
                GamepadButton.BUTTON_Y -> drawCircleButton(cx, cy, s, strokeW, fill, stroke, ringTint)

                GamepadButton.BUTTON_START -> {
                    drawCircleButton(cx, cy, s, strokeW, fill, stroke, ringTint)
                    val r = s * 0.43f
                    val barW = r * 0.96f
                    val barH = (s * 0.078f).coerceAtLeast(1.6.dp.toPx())
                    val gap = r * 0.34f
                    val cr = CornerRadius(barH / 2f, barH / 2f)
                    for (dy in listOf(-gap, 0f, gap)) {
                        drawRoundRect(
                            color = accent,
                            topLeft = Offset(cx - barW / 2f, cy + dy - barH / 2f),
                            size = Size(barW, barH),
                            cornerRadius = cr,
                        )
                    }
                }

                GamepadButton.BUTTON_SELECT -> {
                    drawCircleButton(cx, cy, s, strokeW, fill, stroke, ringTint)
                    val r = s * 0.43f
                    val rw = r * 0.74f
                    val rh = r * 0.54f
                    val sw = (s * 0.058f).coerceAtLeast(1.2.dp.toPx())
                    val cr = CornerRadius(s * 0.04f, s * 0.04f)
                    val backTopLeft = Offset(cx - r * 0.48f, cy - r * 0.40f)
                    val frontTopLeft = Offset(cx - r * 0.24f, cy - r * 0.14f)
                    drawRoundRect(
                        color = accent,
                        topLeft = backTopLeft,
                        size = Size(rw, rh),
                        cornerRadius = cr,
                        style = Stroke(width = sw, join = StrokeJoin.Round),
                    )
                    drawRoundRect(
                        color = fill,
                        topLeft = frontTopLeft,
                        size = Size(rw, rh),
                        cornerRadius = cr,
                    )
                    drawRoundRect(
                        color = accent,
                        topLeft = frontTopLeft,
                        size = Size(rw, rh),
                        cornerRadius = cr,
                        style = Stroke(width = sw, join = StrokeJoin.Round),
                    )
                }

                GamepadButton.BUTTON_LB -> drawBumper(cx, cy, s, strokeW, mirror = false, fill = fill, stroke = stroke)
                GamepadButton.BUTTON_RB -> drawBumper(cx, cy, s, strokeW, mirror = true, fill = fill, stroke = stroke)
                GamepadButton.BUTTON_LT -> drawTrigger(cx, cy, s, strokeW, mirror = false, fill = fill, stroke = stroke)
                GamepadButton.BUTTON_RT -> drawTrigger(cx, cy, s, strokeW, mirror = true, fill = fill, stroke = stroke)

                GamepadButton.DPAD_UP -> drawDpad(cx, cy, s, strokeW, DpadDirection.UP, fill, softFill, stroke, accent)
                GamepadButton.DPAD_LEFT -> drawDpad(cx, cy, s, strokeW, DpadDirection.LEFT, fill, softFill, stroke, accent)
                GamepadButton.DPAD_DOWN -> drawDpad(cx, cy, s, strokeW, DpadDirection.DOWN, fill, softFill, stroke, accent)
                GamepadButton.DPAD_RIGHT -> drawDpad(cx, cy, s, strokeW, DpadDirection.RIGHT, fill, softFill, stroke, accent)

                GamepadButton.STICK_LEFT_CLICK,
                GamepadButton.STICK_RIGHT_CLICK -> drawStickClick(cx, cy, s, strokeW, fill, stroke, ringTint, accent)
            }
        }

        val label = when (button) {
            GamepadButton.BUTTON_A -> "A"
            GamepadButton.BUTTON_B -> "B"
            GamepadButton.BUTTON_X -> "X"
            GamepadButton.BUTTON_Y -> "Y"
            GamepadButton.BUTTON_LB -> "LB"
            GamepadButton.BUTTON_RB -> "RB"
            GamepadButton.BUTTON_LT -> "LT"
            GamepadButton.BUTTON_RT -> "RT"
            GamepadButton.STICK_LEFT_CLICK -> "L"
            GamepadButton.STICK_RIGHT_CLICK -> "R"
            else -> null
        }
        if (label != null) {
            val fontSize = when (button) {
                GamepadButton.BUTTON_A,
                GamepadButton.BUTTON_B,
                GamepadButton.BUTTON_X,
                GamepadButton.BUTTON_Y -> 13.5.sp
                GamepadButton.STICK_LEFT_CLICK,
                GamepadButton.STICK_RIGHT_CLICK -> 11.sp
                else -> 9.5.sp
            }
            val yOffset = when (button) {
                GamepadButton.BUTTON_LT, GamepadButton.BUTTON_RT -> (-1.5).dp
                GamepadButton.STICK_LEFT_CLICK, GamepadButton.STICK_RIGHT_CLICK -> (-3).dp
                GamepadButton.BUTTON_LB, GamepadButton.BUTTON_RB -> 0.5.dp
                else -> 0.dp
            }
            BasicText(
                text = label,
                modifier = Modifier.offset(y = yOffset),
                style = TextStyle(
                    fontFamily = PclTextStyle.fontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = fontSize,
                    letterSpacing = if (label.length > 1) (-0.3).sp else 0.sp,
                    color = accent,
                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                ),
            )
        }
    }
}

private fun DrawScope.drawCircleButton(
    cx: Float,
    cy: Float,
    s: Float,
    strokeW: Float,
    fill: Color,
    stroke: Color,
    ringTint: Color,
) {
    val r = s * 0.43f
    drawCircle(color = fill, radius = r, center = Offset(cx, cy))
    drawCircle(
        color = ringTint,
        radius = r - strokeW * 1.15f,
        center = Offset(cx, cy),
        style = Stroke(width = (s * 0.03f).coerceAtLeast(0.8.dp.toPx())),
    )
    drawCircle(
        color = stroke,
        radius = r,
        center = Offset(cx, cy),
        style = Stroke(width = strokeW),
    )
}

/** 肩键（LB / RB）轮廓：顶部圆弧隆起，底边微斜贴合手柄肩部造型。 */
private fun DrawScope.drawBumper(
    cx: Float,
    cy: Float,
    s: Float,
    strokeW: Float,
    mirror: Boolean,
    fill: Color,
    stroke: Color,
) {
    val dir = if (mirror) -1f else 1f
    fun pt(nx: Float, ny: Float) = Offset(cx + nx * dir * s, cy + ny * s)

    val path = Path().apply {
        val start = pt(-0.41f, 0.20f)
        moveTo(start.x, start.y)
        val p1 = pt(-0.42f, -0.02f)
        val c1 = pt(-0.42f, -0.24f)
        val p2 = pt(-0.14f, -0.28f)
        lineTo(p1.x, p1.y)
        quadraticTo(c1.x, c1.y, p2.x, p2.y)
        val p3 = pt(0.26f, -0.27f)
        val c2 = pt(0.42f, -0.25f)
        val p4 = pt(0.42f, -0.08f)
        lineTo(p3.x, p3.y)
        quadraticTo(c2.x, c2.y, p4.x, p4.y)
        val p5 = pt(0.42f, 0.16f)
        val c3 = pt(0.42f, 0.27f)
        val p6 = pt(0.28f, 0.27f)
        lineTo(p5.x, p5.y)
        quadraticTo(c3.x, c3.y, p6.x, p6.y)
        val p7 = pt(-0.29f, 0.24f)
        val c4 = pt(-0.41f, 0.24f)
        lineTo(p7.x, p7.y)
        quadraticTo(c4.x, c4.y, start.x, start.y)
        close()
    }
    drawPath(path, color = fill)
    drawPath(path, color = stroke, style = Stroke(width = strokeW, join = StrokeJoin.Round, cap = StrokeCap.Round))
}

/** 扳机键（LT / RT）轮廓：顶部略斜、底部收窄的盾形扳机。 */
private fun DrawScope.drawTrigger(
    cx: Float,
    cy: Float,
    s: Float,
    strokeW: Float,
    mirror: Boolean,
    fill: Color,
    stroke: Color,
) {
    val dir = if (mirror) -1f else 1f
    fun pt(nx: Float, ny: Float) = Offset(cx + nx * dir * s, cy + ny * s)

    val path = Path().apply {
        val start = pt(-0.34f, -0.26f)
        moveTo(start.x, start.y)
        val cTopLeft = pt(-0.34f, -0.38f)
        val pTopStart = pt(-0.20f, -0.38f)
        val pTopEnd = pt(0.22f, -0.35f)
        val cTopRight = pt(0.35f, -0.34f)
        val pRightTop = pt(0.35f, -0.20f)
        quadraticTo(cTopLeft.x, cTopLeft.y, pTopStart.x, pTopStart.y)
        lineTo(pTopEnd.x, pTopEnd.y)
        quadraticTo(cTopRight.x, cTopRight.y, pRightTop.x, pRightTop.y)
        val pRightMid = pt(0.33f, 0.04f)
        val cBottomRight = pt(0.28f, 0.36f)
        val pBottom = pt(0.0f, 0.40f)
        val cBottomLeft = pt(-0.28f, 0.36f)
        val pLeftMid = pt(-0.34f, 0.04f)
        lineTo(pRightMid.x, pRightMid.y)
        quadraticTo(cBottomRight.x, cBottomRight.y, pBottom.x, pBottom.y)
        quadraticTo(cBottomLeft.x, cBottomLeft.y, pLeftMid.x, pLeftMid.y)
        lineTo(start.x, start.y)
        close()
    }
    drawPath(path, color = fill)
    drawPath(path, color = stroke, style = Stroke(width = strokeW, join = StrokeJoin.Round, cap = StrokeCap.Round))
}

/** 十字方向键：白底蓝框一体化十字，激活方向加浅蓝高亮与深蓝方向三角。 */
private fun DrawScope.drawDpad(
    cx: Float,
    cy: Float,
    s: Float,
    strokeW: Float,
    active: DpadDirection,
    fill: Color,
    softFill: Color,
    stroke: Color,
    accent: Color,
) {
    val arm = s * 0.145f
    val reach = s * 0.43f
    val r = s * 0.055f

    val cross = Path().apply {
        moveTo(cx - arm, cy - reach + r)
        quadraticTo(cx - arm, cy - reach, cx - arm + r, cy - reach)
        lineTo(cx + arm - r, cy - reach)
        quadraticTo(cx + arm, cy - reach, cx + arm, cy - reach + r)
        lineTo(cx + arm, cy - arm)

        lineTo(cx + reach - r, cy - arm)
        quadraticTo(cx + reach, cy - arm, cx + reach, cy - arm + r)
        lineTo(cx + reach, cy + arm - r)
        quadraticTo(cx + reach, cy + arm, cx + reach - r, cy + arm)
        lineTo(cx + arm, cy + arm)

        lineTo(cx + arm, cy + reach - r)
        quadraticTo(cx + arm, cy + reach, cx + arm - r, cy + reach)
        lineTo(cx - arm + r, cy + reach)
        quadraticTo(cx - arm, cy + reach, cx - arm, cy + reach - r)
        lineTo(cx - arm, cy + arm)

        lineTo(cx - reach + r, cy + arm)
        quadraticTo(cx - reach, cy + arm, cx - reach, cy + arm - r)
        lineTo(cx - reach, cy - arm + r)
        quadraticTo(cx - reach, cy - arm, cx - reach + r, cy - arm)
        lineTo(cx - arm, cy - arm)
        close()
    }
    drawPath(cross, color = fill)

    val armLen = reach - arm
    val pad = strokeW * 0.35f
    val hlCorner = CornerRadius(r * 0.7f, r * 0.7f)
    when (active) {
        DpadDirection.UP -> drawRoundRect(
            color = softFill,
            topLeft = Offset(cx - arm + pad, cy - reach + pad),
            size = Size(arm * 2 - pad * 2, armLen - pad),
            cornerRadius = hlCorner,
        )
        DpadDirection.DOWN -> drawRoundRect(
            color = softFill,
            topLeft = Offset(cx - arm + pad, cy + arm),
            size = Size(arm * 2 - pad * 2, armLen - pad),
            cornerRadius = hlCorner,
        )
        DpadDirection.LEFT -> drawRoundRect(
            color = softFill,
            topLeft = Offset(cx - reach + pad, cy - arm + pad),
            size = Size(armLen - pad, arm * 2 - pad * 2),
            cornerRadius = hlCorner,
        )
        DpadDirection.RIGHT -> drawRoundRect(
            color = softFill,
            topLeft = Offset(cx + arm, cy - arm + pad),
            size = Size(armLen - pad, arm * 2 - pad * 2),
            cornerRadius = hlCorner,
        )
    }

    drawPath(cross, color = stroke, style = Stroke(width = strokeW, join = StrokeJoin.Round))

    val tip = reach - s * 0.065f
    val base = arm + s * 0.06f
    val halfBase = arm * 0.56f
    val tri = Path().apply {
        when (active) {
            DpadDirection.UP -> {
                moveTo(cx, cy - tip)
                lineTo(cx - halfBase, cy - base)
                lineTo(cx + halfBase, cy - base)
            }
            DpadDirection.DOWN -> {
                moveTo(cx, cy + tip)
                lineTo(cx - halfBase, cy + base)
                lineTo(cx + halfBase, cy + base)
            }
            DpadDirection.LEFT -> {
                moveTo(cx - tip, cy)
                lineTo(cx - base, cy - halfBase)
                lineTo(cx - base, cy + halfBase)
            }
            DpadDirection.RIGHT -> {
                moveTo(cx + tip, cy)
                lineTo(cx + base, cy - halfBase)
                lineTo(cx + base, cy + halfBase)
            }
        }
        close()
    }
    drawPath(tri, color = accent)
}

/** 摇杆按下（L / R）：白底蓝圈双环摇杆帽 + 底部向上按压箭头。 */
private fun DrawScope.drawStickClick(
    cx: Float,
    cy: Float,
    s: Float,
    strokeW: Float,
    fill: Color,
    stroke: Color,
    ringTint: Color,
    accent: Color,
) {
    val r = s * 0.42f
    drawCircle(color = fill, radius = r, center = Offset(cx, cy))
    drawCircle(
        color = ringTint,
        radius = r * 0.76f,
        center = Offset(cx, cy),
        style = Stroke(width = (s * 0.036f).coerceAtLeast(0.9.dp.toPx())),
    )
    drawCircle(
        color = stroke,
        radius = r,
        center = Offset(cx, cy),
        style = Stroke(width = strokeW),
    )

    val tipY = cy + s * 0.09f
    val headBottomY = cy + s * 0.25f
    val stemBottomY = cy + s * 0.44f
    val headHalfW = s * 0.17f
    val stemHalfW = s * 0.075f
    val arrow = Path().apply {
        moveTo(cx, tipY)
        lineTo(cx + headHalfW, headBottomY)
        lineTo(cx + stemHalfW, headBottomY)
        lineTo(cx + stemHalfW, stemBottomY)
        lineTo(cx - stemHalfW, stemBottomY)
        lineTo(cx - stemHalfW, headBottomY)
        lineTo(cx - headHalfW, headBottomY)
        close()
    }
    drawPath(
        path = arrow,
        color = fill,
        style = Stroke(width = strokeW * 1.35f, join = StrokeJoin.Round),
    )
    drawPath(path = arrow, color = accent)
}
