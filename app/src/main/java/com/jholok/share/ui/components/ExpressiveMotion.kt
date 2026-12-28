package com.jholok.share.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.jholok.share.ui.icons.JholokIcons

fun Modifier.expressivePress(enabled: Boolean = true): Modifier = composed {
    if (!enabled) return@composed this

    var isPressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.96f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "expressivePressScale"
    )

    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .pointerInput(enabled) {
            while (true) {
                awaitPointerEventScope {
                    awaitFirstDown(requireUnconsumed = false)
                    isPressed = true
                    waitForUpOrCancellation()
                    isPressed = false
                }
            }
        }
}

@Composable
fun LiveSpeedSparkline(
    samples: List<Long>,
    lineColor: Color,
    fillColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val width = size.width
        val height = size.height
        if (width <= 0f || height <= 0f) return@Canvas

        val padTop = 6.dp.toPx()
        val padBottom = 4.dp.toPx()
        val usableHeight = (height - padTop - padBottom).coerceAtLeast(1f)

        val safeSamples = when {
            samples.isEmpty() -> listOf(0L, 0L)
            samples.size == 1 -> listOf(samples.first(), samples.first())
            else -> samples
        }

        val maxVal = safeSamples.maxOrNull()?.coerceAtLeast(1L)?.toFloat() ?: 1f
        val stepX = width / (safeSamples.size - 1).coerceAtLeast(1)

        val points = safeSamples.mapIndexed { index, value ->
            val x = index * stepX
            val normalized = (value.coerceAtLeast(0L).toFloat() / maxVal).coerceIn(0f, 1f)
            val y = padTop + (1f - normalized) * usableHeight
            Offset(x, y)
        }

        val linePath = Path().apply {
            moveTo(points.first().x, points.first().y)
            for (i in 0 until points.lastIndex) {
                val p0 = points[i]
                val p1 = points[i + 1]
                val controlX = (p0.x + p1.x) / 2f
                cubicTo(controlX, p0.y, controlX, p1.y, p1.x, p1.y)
            }
        }

        val areaPath = Path().apply {
            addPath(linePath)
            lineTo(points.last().x, height)
            lineTo(points.first().x, height)
            close()
        }

        drawPath(
            path = areaPath,
            brush = Brush.verticalGradient(
                colors = listOf(fillColor.copy(alpha = 0.40f), fillColor.copy(alpha = 0.02f)),
                startY = padTop,
                endY = height
            )
        )

        drawPath(
            path = linePath,
            color = lineColor,
            style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        val lastPoint = points.last()
        drawCircle(color = lineColor.copy(alpha = 0.22f), radius = 7.dp.toPx(), center = lastPoint)
        drawCircle(color = lineColor, radius = 3.5.dp.toPx(), center = lastPoint)
    }
}

@Composable
fun RadarPulseRings(
    color: Color,
    isScanning: Boolean = true,
    isConnecting: Boolean = false,
    peerCount: Int = 0,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "radarPulse")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isConnecting) 1250 else 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "radarCycle"
    )
    val sweepAngle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isConnecting) 1600 else 3200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "radarSweep"
    )

    Canvas(modifier = modifier) {
        if (size.minDimension <= 0f) return@Canvas
        val center = Offset(size.width / 2f, size.height / 2f)
        val maxRadius = size.minDimension / 2f

        // Static subtle guide rings for spatial depth
        drawCircle(
            color = color.copy(alpha = 0.08f),
            radius = maxRadius * 0.96f,
            center = center,
            style = Stroke(width = 1.dp.toPx())
        )
        drawCircle(
            color = color.copy(alpha = 0.11f),
            radius = maxRadius * 0.64f,
            center = center,
            style = Stroke(width = 1.dp.toPx())
        )

        // Smooth rotating sweep cone when Wi-Fi / Radar is active
        if (isScanning || isConnecting) {
            val sweepRadius = maxRadius * 0.95f
            val arcTopLeft = Offset(center.x - sweepRadius, center.y - sweepRadius)
            val arcSize = androidx.compose.ui.geometry.Size(sweepRadius * 2f, sweepRadius * 2f)
            drawArc(
                brush = Brush.sweepGradient(
                    0.0f to Color.Transparent,
                    0.72f to Color.Transparent,
                    0.95f to color.copy(alpha = if (isConnecting) 0.24f else 0.16f),
                    1.0f to color.copy(alpha = if (isConnecting) 0.34f else 0.22f),
                    center = center
                ),
                startAngle = sweepAngle - 90f,
                sweepAngle = 72f,
                useCenter = true,
                topLeft = arcTopLeft,
                size = arcSize
            )
        }

        // Expanding concentric pulse rings
        val ringCount = 3
        if (isScanning || isConnecting) {
            repeat(ringCount) { index ->
                val phase = (progress + index.toFloat() / ringCount) % 1f
                val eased = FastOutSlowInEasing.transform(phase)
                val radius = maxRadius * (0.20f + 0.78f * eased)
                val alpha = (1f - eased).coerceIn(0f, 1f) * if (isConnecting) 0.55f else 0.42f
                drawCircle(
                    color = color.copy(alpha = alpha),
                    radius = radius,
                    center = center,
                    style = Stroke(width = 2.dp.toPx())
                )
            }
        }

        // Live orbiting peer blip dots on the radar rings
        val blipCount = peerCount.coerceIn(0, 6)
        if (blipCount > 0 && isScanning) {
            val angles = floatArrayOf(35f, 145f, 225f, 305f, 90f, 270f)
            val radii = floatArrayOf(0.58f, 0.72f, 0.54f, 0.78f, 0.65f, 0.68f)
            for (i in 0 until blipCount) {
                val rad = Math.toRadians((angles[i] + sweepAngle * 0.08f).toDouble())
                val dist = maxRadius * radii[i]
                val bx = center.x + (kotlin.math.cos(rad) * dist).toFloat()
                val by = center.y + (kotlin.math.sin(rad) * dist).toFloat()
                val pulse = 0.65f + 0.35f * kotlin.math.sin((progress * 2f * Math.PI + i * 1.1).toDouble()).toFloat()
                drawCircle(color = color.copy(alpha = 0.22f * pulse), radius = 9.dp.toPx(), center = Offset(bx, by))
                drawCircle(color = color, radius = 4.2.dp.toPx(), center = Offset(bx, by))
            }
        }

        // Core center beacon dot
        drawCircle(color = color.copy(alpha = 0.16f), radius = maxRadius * 0.21f, center = center)
        drawCircle(color = color.copy(alpha = 0.28f), radius = maxRadius * 0.14f, center = center)
        drawCircle(color = color, radius = maxRadius * 0.09f, center = center)
    }
}

@Composable
fun AnimatedTransferBadge(
    isSending: Boolean,
    color: Color,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "transferBadge")
    val bobOffsetY by transition.animateFloat(
        initialValue = if (isSending) 2.2f else -2.2f,
        targetValue = if (isSending) -2.2f else 2.2f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 650, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "badgeBob"
    )

    Box(
        modifier = modifier
            .size(40.dp)
            .background(color = color.copy(alpha = 0.14f), shape = CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = if (isSending) JholokIcons.ArrowUp else JholokIcons.ArrowDown,
            contentDescription = if (isSending) "পাঠানো হচ্ছে" else "রিসিভ হচ্ছে",
            tint = color,
            modifier = Modifier
                .size(20.dp)
                .graphicsLayer { translationY = bobOffsetY.dp.toPx() }
        )
    }
}
