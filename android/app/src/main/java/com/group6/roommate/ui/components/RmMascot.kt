package com.group6.roommate.ui.components

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

enum class RumMood(val contentLabel: String) {
    Hello("Rum đang vẫy chào"),
    Chore("Rum cầm chổi: có việc nhà cần làm"),
    Bill("Rum cầm hóa đơn: có bill cần chia"),
    Scan("Rum soi hóa đơn: đang đọc hóa đơn"),
    Late("Rum lo lắng: việc đã trễ hạn"),
    Debt("Rum ngại ngùng: nhắc thanh toán"),
    Settled("Rum ăn mừng: đã tất toán xong"),
    Done("Rum tự hào: đã hoàn thành việc"),
    Empty("Rum ngủ: chưa có gì ở đây"),
    Offline("Rum choáng: mất kết nối"),
}

private enum class RumAnim { Float, Hop, Wobble, Breathe }

private val RumRoofBlue = Color(0xFF0071E3)
private val RumBodyFill = Color(0xFFE8F1FF)
private val RumBodyStroke = Color(0xFFC9DDF7)
private val RumInk = Color(0xFF1D1D1F)
private val RumBlush = Color(0xFFFF8FA3)
private val RumTongue = Color(0xFFFF7A8A)
private val RumGold = Color(0xFFFFB800)
private val RumRed = Color(0xFFD70015)
private val RumGreen = Color(0xFF248A3D)
private val RumSweat = Color(0xFF5AC8FA)

private fun parseSvg(data: String): Path = PathParser().parsePathString(data).toPath()

private fun circleSvg(x: Float, y: Float, r: Float): String =
    "M${x - r} ${y}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 ${-2 * r} 0"

private fun sparkleSvg(x: Float, y: Float, s: Float): String =
    "M$x ${y - s}Q$x $y ${x + s} ${y}Q$x $y $x ${y + s}Q$x $y ${x - s} ${y}Q$x $y $x ${y - s}Z"

private val OpenEyesSvg = circleSvg(47f, 72f, 4.6f) + circleSvg(73f, 72f, 4.6f)
private val OpenHlSvg = circleSvg(48.6f, 70.2f, 1.5f) + circleSvg(74.6f, 70.2f, 1.5f)
private val LeftEyesSvg = circleSvg(44.5f, 73.5f, 4.6f) + circleSvg(70.5f, 73.5f, 4.6f)
private val LeftHlSvg = circleSvg(46f, 71.8f, 1.5f) + circleSvg(72f, 71.8f, 1.5f)
private const val HappyEyesSvg = "M42 74q5-6.5 10 0M68 74q5-6.5 10 0"
private const val ClosedEyesSvg = "M42 72q5 4.5 10 0M68 72q5 4.5 10 0"
private const val DizzyEyesSvg = "M43 68l8 8M51 68l-8 8M69 68l8 8M77 68l-8 8"
private const val BigMouthSvg = "M49.5 81h21q-1 12-10.5 12t-10.5-12z"
private const val TongueSvg = "M54.5 89q5.5-4.5 11 0q-2 4-5.5 4t-5.5-4z"
private const val WavyMouthSvg = "M49 87q2.75-3 5.5 0t5.5 0t5.5 0t5.5 0"

private class RumPaths(
    val roof: Path,
    val brows: Path?,
    val eyesFill: Path?,
    val eyeColor: Color,
    val highlights: Path?,
    val eyesStroke: Path?,
    val mouthFill: Path?,
    val tongue: Path?,
    val mouthStroke: Path?,
    val blushAlpha: Float,
    val broom: Boolean = false,
    val receipt: Boolean = false,
    val mag: Boolean = false,
    val clock: Boolean = false,
    val sweat: Boolean = false,
    val sparkles: Boolean = false,
    val confetti: Boolean = false,
    val coin: Boolean = false,
    val zzz: Boolean = false,
    val cloud: Boolean = false,
    val check: Boolean = false,
    val question: Boolean = false,
    val anim: RumAnim = RumAnim.Float,
    val propPaths: PropPaths,
)

private class PropPaths(
    val broomStick: Path,
    val broomHead: Path,
    val broomLines: Path,
    val receiptBody: Path,
    val receiptLines: Path,
    val magHandle: Path,
    val clockHands: Path,
    val sweatDrop: Path,
    val sp1: Path,
    val sp2: Path,
    val sp3: Path,
    val cloudBody: Path,
    val cloudSlash: Path,
    val checkMark: Path,
)

private fun buildPropPaths() = PropPaths(
    broomStick = parseSvg("M109 30L97 96"),
    broomHead = parseSvg("M87 95h19l5 19H82z"),
    broomLines = parseSvg("M86 101h21M90 106l-1 7M96.5 106v8M103 106l1 7"),
    receiptBody = parseSvg("M-4 54h25v38l-4.2-3-4.2 3-4.2-3-4.2 3-4.2-3-4 3z"),
    receiptLines = parseSvg("M1 62h15M1 68h15M1 74h10M1 81h15"),
    magHandle = parseSvg("M22 77l8 8"),
    clockHands = parseSvg("M108 12.5v8l5.5 3"),
    sweatDrop = parseSvg("M102 48q6 8 0 12q-6-4 0-12z"),
    sp1 = parseSvg(sparkleSvg(2f, 26f, 7f)),
    sp2 = parseSvg(sparkleSvg(114f, 16f, 8f)),
    sp3 = parseSvg(sparkleSvg(118f, 46f, 4.5f)),
    cloudBody = parseSvg("M96 34h22a8 8 0 0 0 0-16a11 11 0 0 0-21-2.5a9 9 0 0 0-1 18.5z"),
    cloudSlash = parseSvg("M94 8l29 30"),
    checkMark = parseSvg("M101.5 20.5l4.5 4.5 8.5-9"),
)

private fun buildRumPaths(mood: RumMood, props: PropPaths): RumPaths {
    val roof = parseSvg("M13 54L60 16l47 38")
    return when (mood) {
        RumMood.Hello -> RumPaths(
            roof = roof, brows = null, eyesFill = null, eyeColor = RumInk, highlights = null,
            eyesStroke = parseSvg(HappyEyesSvg), mouthFill = parseSvg(BigMouthSvg), tongue = parseSvg(TongueSvg),
            mouthStroke = null, blushAlpha = 0.75f, sparkles = true, anim = RumAnim.Float, propPaths = props,
        )
        RumMood.Chore -> RumPaths(
            roof = roof, brows = parseSvg("M41 62.5l10 3.5M79 62.5l-10 3.5"),
            eyesFill = parseSvg(OpenEyesSvg), eyeColor = RumInk, highlights = parseSvg(OpenHlSvg),
            eyesStroke = null, mouthFill = null, tongue = null, mouthStroke = parseSvg("M52 82q8 6.5 16 0"),
            blushAlpha = 0.55f, broom = true, anim = RumAnim.Float, propPaths = props,
        )
        RumMood.Bill -> RumPaths(
            roof = roof, brows = parseSvg("M41 63.5q4.5-3 9.5-1M70 62.5q4.5-2 9.5 1"),
            eyesFill = parseSvg(LeftEyesSvg), eyeColor = RumInk, highlights = parseSvg(LeftHlSvg),
            eyesStroke = null, mouthFill = null, tongue = null, mouthStroke = parseSvg("M54 86q6-3.5 12 0"),
            blushAlpha = 0.4f, receipt = true, question = true, anim = RumAnim.Float, propPaths = props,
        )
        RumMood.Scan -> RumPaths(
            roof = roof, brows = null, eyesFill = parseSvg(LeftEyesSvg), eyeColor = RumInk,
            highlights = parseSvg(LeftHlSvg), eyesStroke = null, mouthFill = parseSvg(circleSvg(60f, 86.5f, 3.6f)),
            tongue = null, mouthStroke = null, blushAlpha = 0.4f, receipt = true, mag = true,
            anim = RumAnim.Float, propPaths = props,
        )
        RumMood.Late -> RumPaths(
            roof = roof, brows = parseSvg("M41 66l10-4M79 66l-10-4"),
            eyesFill = parseSvg(OpenEyesSvg), eyeColor = RumInk, highlights = parseSvg(OpenHlSvg),
            eyesStroke = null, mouthFill = null, tongue = null, mouthStroke = parseSvg(WavyMouthSvg),
            blushAlpha = 0f, clock = true, sweat = true, anim = RumAnim.Wobble, propPaths = props,
        )
        RumMood.Debt -> RumPaths(
            roof = roof, brows = parseSvg("M42 65l9-2.5M78 65l-9-2.5"),
            eyesFill = parseSvg(OpenEyesSvg), eyeColor = RumInk, highlights = parseSvg(OpenHlSvg),
            eyesStroke = null, mouthFill = null, tongue = null, mouthStroke = parseSvg("M53 85.5q4.5 2.5 9.5-.5"),
            blushAlpha = 0.7f, sweat = true, coin = true, anim = RumAnim.Float, propPaths = props,
        )
        RumMood.Settled -> RumPaths(
            roof = roof, brows = null,
            eyesFill = parseSvg(sparkleSvg(47f, 72f, 7f) + sparkleSvg(73f, 72f, 7f)),
            eyeColor = RumGold, highlights = null, eyesStroke = null,
            mouthFill = parseSvg(BigMouthSvg), tongue = parseSvg(TongueSvg), mouthStroke = null,
            blushAlpha = 0.8f, sparkles = true, confetti = true, anim = RumAnim.Hop, propPaths = props,
        )
        RumMood.Done -> RumPaths(
            roof = roof, brows = null, eyesFill = null, eyeColor = RumInk, highlights = null,
            eyesStroke = parseSvg(HappyEyesSvg), mouthFill = null, tongue = null,
            mouthStroke = parseSvg("M51 82q9 8 18 0"), blushAlpha = 0.7f, check = true,
            anim = RumAnim.Float, propPaths = props,
        )
        RumMood.Empty -> RumPaths(
            roof = roof, brows = null, eyesFill = null, eyeColor = RumInk, highlights = null,
            eyesStroke = parseSvg(ClosedEyesSvg), mouthFill = null, tongue = null,
            mouthStroke = parseSvg("M56 86.5q4 2.5 8 0"), blushAlpha = 0.4f, zzz = true,
            anim = RumAnim.Breathe, propPaths = props,
        )
        RumMood.Offline -> RumPaths(
            roof = roof, brows = null, eyesFill = null, eyeColor = RumInk, highlights = null,
            eyesStroke = parseSvg(DizzyEyesSvg), mouthFill = null, tongue = null,
            mouthStroke = parseSvg(WavyMouthSvg), blushAlpha = 0f, cloud = true,
            anim = RumAnim.Wobble, propPaths = props,
        )
    }
}

/**
 * The RumMate mascot "Rum" — a small blue-roofed house with expressive roommate eyes and props,
 * translated directly from the SVG specification in RumMate UI Design.
 */
@Composable
fun RmMascot(
    mood: RumMood,
    modifier: Modifier = Modifier,
    size: Dp = 80.dp,
    animate: Boolean = true,
) {
    val props = remember { buildPropPaths() }
    val rum = remember(mood) { buildRumPaths(mood, props) }
    val animModifier = if (animate) rumAnimModifier(rum.anim) else Modifier

    Canvas(
        modifier = modifier
            .size(size)
            .then(animModifier)
            .semantics {
                role = Role.Image
                contentDescription = mood.contentLabel
            },
    ) {
        val scaleFactor = this.size.minDimension / 140f
        scale(scaleX = scaleFactor, scaleY = scaleFactor, pivot = Offset.Zero) {
            translate(left = 10f, top = 10f) {
                drawMascot(rum)
            }
        }
    }
}

@Composable
private fun rumAnimModifier(anim: RumAnim): Modifier {
    val transition = rememberInfiniteTransition(label = "rumMascot")
    return when (anim) {
        RumAnim.Float -> {
            val dy by transition.animateFloat(
                initialValue = 0f,
                targetValue = -0.05f,
                animationSpec = infiniteRepeatable(
                    animation = tween(1600, easing = CubicBezierEasing(0.45f, 0f, 0.55f, 1f)),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "rumFloat",
            )
            Modifier.graphicsLayer { translationY = size.height * dy }
        }
        RumAnim.Hop -> {
            val dy by transition.animateFloat(
                initialValue = 0f,
                targetValue = 0f,
                animationSpec = infiniteRepeatable(
                    animation = keyframes {
                        durationMillis = 1600
                        0f at 0
                        -0.09f at 480 using CubicBezierEasing(0.3f, 0.7f, 0.4f, 1f)
                        0f at 880
                        0f at 1600
                    },
                ),
                label = "rumHopY",
            )
            val sx by transition.animateFloat(
                initialValue = 1f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = keyframes {
                        durationMillis = 1600
                        1f at 0
                        0.97f at 480
                        1.04f at 880
                        1f at 1120
                        1f at 1600
                    },
                ),
                label = "rumHopX",
            )
            val sy by transition.animateFloat(
                initialValue = 1f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = keyframes {
                        durationMillis = 1600
                        1f at 0
                        1.03f at 480
                        0.96f at 880
                        1f at 1120
                        1f at 1600
                    },
                ),
                label = "rumHopSY",
            )
            Modifier.graphicsLayer {
                transformOrigin = TransformOrigin(0.5f, 0.9f)
                translationY = size.height * dy
                scaleX = sx
                scaleY = sy
            }
        }
        RumAnim.Wobble -> {
            val angle by transition.animateFloat(
                initialValue = 0f,
                targetValue = 0f,
                animationSpec = infiniteRepeatable(
                    animation = keyframes {
                        durationMillis = 1800
                        0f at 0
                        -4f at 360 using FastOutSlowInEasing
                        3f at 720 using FastOutSlowInEasing
                        -2f at 1080 using FastOutSlowInEasing
                        1f at 1440 using FastOutSlowInEasing
                        0f at 1800
                    },
                ),
                label = "rumWobble",
            )
            Modifier.graphicsLayer {
                transformOrigin = TransformOrigin(0.5f, 0.85f)
                rotationZ = angle
            }
        }
        RumAnim.Breathe -> {
            val progress by transition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(1800, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "rumBreathe",
            )
            Modifier.graphicsLayer {
                transformOrigin = TransformOrigin(0.5f, 0.9f)
                scaleX = 1f + 0.02f * progress
                scaleY = 1f - 0.02f * progress
                translationY = size.height * 0.01f * progress
            }
        }
    }
}

private fun DrawScope.drawMascot(rum: RumPaths) {
    // Ground shadow
    drawOval(
        color = Color.Black.copy(alpha = 0.08f),
        topLeft = Offset(26f, 106.5f),
        size = Size(68f, 9f),
    )
    // Chimney
    drawRoundRect(
        color = RumRoofBlue,
        topLeft = Offset(80f, 20f),
        size = Size(11f, 22f),
        cornerRadius = CornerRadius(3f, 3f),
    )
    // Body
    drawRoundRect(
        color = RumBodyFill,
        topLeft = Offset(22f, 44f),
        size = Size(76f, 62f),
        cornerRadius = CornerRadius(18f, 18f),
    )
    drawRoundRect(
        color = RumBodyStroke,
        topLeft = Offset(22f, 44f),
        size = Size(76f, 62f),
        cornerRadius = CornerRadius(18f, 18f),
        style = Stroke(width = 1.5f),
    )
    // Roof
    drawPath(
        path = rum.roof,
        color = RumRoofBlue,
        style = Stroke(width = 12f, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
    // Blush cheeks
    if (rum.blushAlpha > 0f) {
        val blush = RumBlush.copy(alpha = rum.blushAlpha)
        drawOval(blush, topLeft = Offset(31f, 79.5f), size = Size(12f, 7f))
        drawOval(blush, topLeft = Offset(77f, 79.5f), size = Size(12f, 7f))
    }
    // Face features
    rum.brows?.let {
        drawPath(it, RumInk, style = Stroke(width = 3f, cap = StrokeCap.Round))
    }
    rum.eyesFill?.let { drawPath(it, rum.eyeColor) }
    rum.highlights?.let { drawPath(it, Color.White) }
    rum.eyesStroke?.let {
        drawPath(it, RumInk, style = Stroke(width = 3.2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
    rum.mouthFill?.let { drawPath(it, RumInk) }
    rum.tongue?.let { drawPath(it, RumTongue) }
    rum.mouthStroke?.let {
        drawPath(it, RumInk, style = Stroke(width = 3f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }

    val p = rum.propPaths
    if (rum.broom) {
        drawPath(p.broomStick, Color(0xFFA0703A), style = Stroke(width = 4.5f, cap = StrokeCap.Round))
        drawPath(p.broomHead, Color(0xFFF5B83D))
        drawPath(p.broomHead, Color(0xFFD99A1E), style = Stroke(width = 1.5f, join = StrokeJoin.Round))
        drawPath(p.broomLines, Color(0xFFD99A1E), style = Stroke(width = 1.6f, cap = StrokeCap.Round))
    }
    if (rum.receipt) {
        rotate(degrees = -8f, pivot = Offset(8f, 74f)) {
            drawPath(p.receiptBody, Color.White)
            drawPath(p.receiptBody, Color(0xFFC7C7CC), style = Stroke(width = 1.5f, join = StrokeJoin.Round))
            drawPath(p.receiptLines, Color(0xFFAEAEB2), style = Stroke(width = 2f, cap = StrokeCap.Round))
        }
    }
    if (rum.mag) {
        drawCircle(Color.White.copy(alpha = 0.55f), radius = 10f, center = Offset(15f, 70f))
        drawCircle(RumInk, radius = 10f, center = Offset(15f, 70f), style = Stroke(width = 3f))
        drawPath(p.magHandle, RumInk, style = Stroke(width = 4f, cap = StrokeCap.Round))
    }
    if (rum.clock) {
        drawCircle(Color.White, radius = 13f, center = Offset(108f, 20f))
        drawCircle(RumRed, radius = 13f, center = Offset(108f, 20f), style = Stroke(width = 3f))
        drawPath(p.clockHands, RumRed, style = Stroke(width = 2.6f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
    if (rum.sweat) {
        drawPath(p.sweatDrop, RumSweat)
    }
    if (rum.sparkles) {
        drawPath(p.sp1, RumGold)
        drawPath(p.sp2, RumRoofBlue)
        drawPath(p.sp3, RumGold)
    }
    if (rum.confetti) {
        rotate(30f, Offset(-2f, 38f)) {
            drawRoundRect(Color(0xFFFF453A), Offset(-6f, 36f), Size(8f, 3.5f), CornerRadius(1.5f, 1.5f))
        }
        rotate(-25f, Offset(112f, 64f)) {
            drawRoundRect(Color(0xFF30D158), Offset(108f, 62f), Size(8f, 3.5f), CornerRadius(1.5f, 1.5f))
        }
        rotate(-40f, Offset(23f, 2f)) {
            drawRoundRect(Color(0xFF5E5CE6), Offset(20f, 0f), Size(7f, 3.5f), CornerRadius(1.5f, 1.5f))
        }
        drawCircle(Color(0xFFFF9F0A), radius = 2.6f, center = Offset(96f, 2f))
        drawCircle(RumRoofBlue, radius = 2.4f, center = Offset(-2f, 62f))
    }
    if (rum.coin) {
        drawCircle(Color(0xFFFFCC00), radius = 12f, center = Offset(6f, 82f))
        drawCircle(Color(0xFFE0A800), radius = 12f, center = Offset(6f, 82f), style = Stroke(width = 2.5f))
        drawVectorText("đ", x = 6f, y = 87f, size = 14f, color = 0xFF8A5A00.toInt(), center = true)
    }
    if (rum.zzz) {
        drawVectorText("z", x = 99f, y = 36f, size = 13f, color = 0xFF8E8E93.toInt())
        drawVectorText("z", x = 108f, y = 23f, size = 17f, color = 0xFF8E8E93.toInt())
        drawVectorText("Z", x = 118f, y = 7f, size = 21f, color = 0xFF8E8E93.toInt())
    }
    if (rum.cloud) {
        drawPath(p.cloudBody, Color(0xFFE5E5EA))
        drawPath(p.cloudBody, Color(0xFFAEAEB2), style = Stroke(width = 1.5f, join = StrokeJoin.Round))
        drawPath(p.cloudSlash, RumRed, style = Stroke(width = 3.2f, cap = StrokeCap.Round))
    }
    if (rum.check) {
        drawCircle(RumGreen, radius = 14f, center = Offset(108f, 20f))
        drawPath(p.checkMark, Color.White, style = Stroke(width = 3.2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
    if (rum.question) {
        drawVectorText("?", x = 110f, y = 32f, size = 28f, color = 0xFF0071E3.toInt(), center = true)
    }
}

private fun DrawScope.drawVectorText(
    text: String,
    x: Float,
    y: Float,
    size: Float,
    color: Int,
    center: Boolean = false,
) {
    drawIntoCanvas { canvas ->
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            textSize = size
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = if (center) Paint.Align.CENTER else Paint.Align.LEFT
        }
        canvas.nativeCanvas.drawText(text, x, y, paint)
    }
}
