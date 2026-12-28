package com.jholok.share.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.jholok.share.ui.icons.JholokIcons
import kotlinx.coroutines.launch

/**
 * Zero-recomposition, Modifier.Node-backed tactile press scale.
 * Runs strictly in PointerInput + GraphicsLayer draw phase (zero `composed {}` overhead).
 */
fun Modifier.expressivePress(enabled: Boolean = true): Modifier =
    if (enabled) this then ExpressivePressElement else this

private object ExpressivePressElement : ModifierNodeElement<ExpressivePressNode>() {
    override fun create(): ExpressivePressNode = ExpressivePressNode()
    override fun update(node: ExpressivePressNode) = Unit
    override fun InspectorInfo.inspectableProperties() {
        name = "expressivePress"
    }
    override fun equals(other: Any?): Boolean = other === this
    override fun hashCode(): Int = 104729
}

private class ExpressivePressNode : Modifier.Node(), PointerInputModifierNode, LayoutModifierNode {
    private val scaleAnim = Animatable(1f)
    private var pressed = false

    override fun onPointerEvent(
        pointerEvent: PointerEvent,
        pass: PointerEventPass,
        bounds: IntSize
    ) {
        if (pass != PointerEventPass.Main || !isAttached) return
        when (pointerEvent.type) {
            PointerEventType.Press -> {
                if (!pressed) {
                    pressed = true
                    coroutineScope.launch {
                        scaleAnim.animateTo(
                            targetValue = 0.965f,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessHigh
                            )
                        )
                    }
                }
            }
            PointerEventType.Release, PointerEventType.Exit -> {
                if (pressed) {
                    pressed = false
                    coroutineScope.launch {
                        scaleAnim.animateTo(
                            targetValue = 1f,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                stiffness = Spring.StiffnessMedium
                            )
                        )
                    }
                }
            }
        }
    }

    override fun onCancelPointerInput() {
        if (pressed) {
            pressed = false
            if (isAttached) {
                coroutineScope.launch {
                    scaleAnim.animateTo(
                        targetValue = 1f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMedium
                        )
                    )
                }
            }
        }
    }

    override fun onDetach() {
        pressed = false
        super.onDetach()
    }

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints
    ): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0) {
                val s = scaleAnim.value
                scaleX = s
                scaleY = s
            }
        }
    }
}

/**
 * Draw-cached sparkline: caches Paths and vertical gradient Brush across frames so
 * redraws allocate zero heap objects.
 */
@Composable
fun LiveSpeedSparkline(
    samples: List<Long>,
    lineColor: Color,
    fillColor: Color,
    modifier: Modifier = Modifier
) {
    Spacer(
        modifier = modifier.drawWithCache {
            val width = size.width
            val height = size.height
            if (width <= 0f || height <= 0f) {
                return@drawWithCache onDrawBehind {}
            }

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

            val points = Array(safeSamples.size) { index ->
                val x = index * stepX
                val normalized = (safeSamples[index].coerceAtLeast(0L).toFloat() / maxVal).coerceIn(0f, 1f)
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

            val fillBrush = Brush.verticalGradient(
                colors = listOf(fillColor.copy(alpha = 0.40f), fillColor.copy(alpha = 0.02f)),
                startY = padTop,
                endY = height
            )
            val stroke = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            val lastPoint = points.last()
            val haloColor = lineColor.copy(alpha = 0.22f)
            val haloRadius = 7.dp.toPx()
            val dotRadius = 3.5.dp.toPx()

            onDrawBehind {
                drawPath(path = areaPath, brush = fillBrush)
                drawPath(path = linePath, color = lineColor, style = stroke)
                drawCircle(color = haloColor, radius = haloRadius, center = lastPoint)
                drawCircle(color = lineColor, radius = dotRadius, center = lastPoint)
            }
        }
    )
}

/**
 * Ultra-smooth 120fps Radar Pulse Rings:
 *  - Halts infinite transition completely when Wi-Fi is off (0% GPU/CPU when idle).
 *  - Caches SweepGradient & Strokes inside `drawWithCache` (zero per-frame shader allocations!).
 *  - Reads animation states strictly inside `onDrawBehind` (zero recompositions per frame!).
 */
@Composable
fun RadarPulseRings(
    color: Color,
    isScanning: Boolean = true,
    isConnecting: Boolean = false,
    peerCount: Int = 0,
    modifier: Modifier = Modifier
) {
    val active = isScanning || isConnecting
    val progressState: State<Float>
    val sweepAngleState: State<Float>

    if (active) {
        val transition = rememberInfiniteTransition(label = "radarPulse")
        progressState = transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = if (isConnecting) 1250 else 2200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "radarCycle"
        )
        sweepAngleState = transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = if (isConnecting) 1600 else 3200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "radarSweep"
        )
    } else {
        progressState = remember { mutableFloatStateOf(0f) }
        sweepAngleState = remember { mutableFloatStateOf(0f) }
    }

    val blipCount = peerCount.coerceIn(0, 6)

    Spacer(
        modifier = modifier.drawWithCache {
            if (size.minDimension <= 0f) {
                return@drawWithCache onDrawBehind {}
            }
            val center = Offset(size.width / 2f, size.height / 2f)
            val maxRadius = size.minDimension / 2f
            val sweepRadius = maxRadius * 0.95f
            val guideStroke = Stroke(width = 1.dp.toPx())
            val ringStroke = Stroke(width = 2.dp.toPx())
            val outerGuideColor = color.copy(alpha = 0.08f)
            val innerGuideColor = color.copy(alpha = 0.11f)
            val coreHaloOuter = color.copy(alpha = 0.16f)
            val coreHaloInner = color.copy(alpha = 0.28f)
            val blipHaloRadius = 8.5.dp.toPx()
            val blipDotRadius = 4.dp.toPx()
            val ringPeakAlpha = if (isConnecting) 0.55f else 0.42f

            // Allocated ONCE per size/color change and rotated cheaply on the GPU!
            val sweepBrush = Brush.sweepGradient(
                0.0f to Color.Transparent,
                0.76f to Color.Transparent,
                0.96f to color.copy(alpha = if (isConnecting) 0.24f else 0.16f),
                1.0f to color.copy(alpha = if (isConnecting) 0.34f else 0.22f),
                center = center
            )

            onDrawBehind {
                // Static guide rings
                drawCircle(color = outerGuideColor, radius = maxRadius * 0.96f, center = center, style = guideStroke)
                drawCircle(color = innerGuideColor, radius = maxRadius * 0.64f, center = center, style = guideStroke)

                if (active) {
                    val sweepAngle = sweepAngleState.value
                    val progress = progressState.value

                    // Cached sweep cone rotated purely via Canvas matrix (zero allocation!)
                    rotate(degrees = sweepAngle, pivot = center) {
                        drawCircle(brush = sweepBrush, radius = sweepRadius, center = center)
                    }

                    // 3 expanding pulse rings
                    for (index in 0 until 3) {
                        val phase = (progress + index / 3f) % 1f
                        val eased = FastOutSlowInEasing.transform(phase)
                        val radius = maxRadius * (0.20f + 0.78f * eased)
                        val alpha = (1f - eased).coerceIn(0f, 1f) * ringPeakAlpha
                        drawCircle(
                            color = color.copy(alpha = alpha),
                            radius = radius,
                            center = center,
                            style = ringStroke
                        )
                    }

                    // Live orbiting peer blip dots
                    if (blipCount > 0 && isScanning) {
                        for (i in 0 until blipCount) {
                            val rad = Math.toRadians((BLIP_ANGLES[i] + sweepAngle * 0.08f).toDouble())
                            val dist = maxRadius * BLIP_RADII[i]
                            val bx = center.x + (kotlin.math.cos(rad) * dist).toFloat()
                            val by = center.y + (kotlin.math.sin(rad) * dist).toFloat()
                            val pulse = 0.65f + 0.35f * kotlin.math.sin((progress * 2.0 * Math.PI + i * 1.1)).toFloat()
                            val pos = Offset(bx, by)
                            drawCircle(color = color.copy(alpha = 0.22f * pulse), radius = blipHaloRadius, center = pos)
                            drawCircle(color = color, radius = blipDotRadius, center = pos)
                        }
                    }
                }

                // Core center beacon dot
                drawCircle(color = coreHaloOuter, radius = maxRadius * 0.21f, center = center)
                drawCircle(color = coreHaloInner, radius = maxRadius * 0.14f, center = center)
                drawCircle(color = color, radius = maxRadius * 0.09f, center = center)
            }
        }
    )
}

private val BLIP_ANGLES = floatArrayOf(35f, 145f, 225f, 305f, 90f, 270f)
private val BLIP_RADII = floatArrayOf(0.58f, 0.72f, 0.54f, 0.78f, 0.65f, 0.68f)

@Composable
fun AnimatedTransferBadge(
    isSending: Boolean,
    color: Color,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "transferBadge")
    val bobOffsetYState = transition.animateFloat(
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
                .graphicsLayer { translationY = bobOffsetYState.value.dp.toPx() }
        )
    }
}
