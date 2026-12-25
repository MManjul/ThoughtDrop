package com.thoughtdrop.app.ui.screens

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.*

private data class Vec3(val x: Float, val y: Float, val z: Float)
private data class ProjectedNode(val x: Float, val y: Float, val depth: Float)

/**
 * JARVIS Geodesic Synapse Neural Orb (1:1 with HTML Mockup)
 * - 3D Fibonacci sphere lattice of 64 neural nodes with harmonic voice-ripple deformation
 * - Crisp synaptic edges connecting nearby front-facing nodes + gold lightning arcs when thinking
 * - 3 counter-rotating dashed orbital telemetry rings
 * - Volumetric white-hot -> cyan plasma core
 */
@Composable
fun GlowingEmberOrb(
    modifier: Modifier = Modifier,
    size: Dp = 125.dp,
    amplitude: Float = 0f,
    isThinking: Boolean = false,
    primaryAccent: Color = Color(0xFF38BDF8),
    secondaryAccent: Color = Color(0xFFF59E0B)
) {
    val infiniteTransition = rememberInfiniteTransition(label = "jarvisSynapseOrb")

    val phase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 2f * PI.toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = if (isThinking) 3600 else 7200,
                easing = LinearEasing
            ),
            repeatMode = RepeatMode.Restart
        ),
        label = "phase"
    )

    val breatheScale by infiniteTransition.animateFloat(
        initialValue = 0.97f,
        targetValue = 1.03f,
        animationSpec = infiniteRepeatable(
            animation = tween(2600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breathe"
    )

    val sphereNodes = remember {
        val count = 64
        val goldenAngle = PI.toFloat() * (3f - sqrt(5f))
        List(count) { i ->
            val y = 1f - (i.toFloat() / (count - 1)) * 2f
            val r = sqrt((1f - y * y).coerceAtLeast(0f))
            val theta = goldenAngle * i
            Vec3(cos(theta) * r, y, sin(theta) * r)
        }
    }

    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val minDim = min(w, h)
        val cx = w / 2f
        val cy = h / 2f
        val center = Offset(cx, cy)

        val clampedAmp = amplitude.coerceIn(0f, 1f)
        val baseR = minDim * 0.255f * breatheScale * (1f + clampedAmp * 0.14f)

        // 1. Three Counter-Rotating Orbital Telemetry Rings (crisp thin strokes)
        val phaseDeg = (phase * 180f / PI.toFloat())
        for (rIdx in 0..2) {
            val dir = if (rIdx % 2 == 0) 1f else -1.35f
            val ringR = baseR * 1.24f + rIdx * (minDim * 0.045f)
            val squash = 0.86f + 0.10f * sin(phase + rIdx)
            val ringW = ringR * 2f
            val ringH = ringR * 2f * squash
            val dashArr = if (rIdx == 0) floatArrayOf(6f, 11f) else floatArrayOf(22f, 14f, 4f, 12f)
            val ringColor = if (rIdx == 1 && isThinking) {
                secondaryAccent.copy(alpha = 0.48f)
            } else {
                primaryAccent.copy(alpha = 0.26f)
            }

            rotate(degrees = phaseDeg * dir + rIdx * 40f, pivot = center) {
                drawOval(
                    color = ringColor,
                    topLeft = Offset(cx - ringW / 2f, cy - ringH / 2f),
                    size = Size(ringW, ringH),
                    style = Stroke(
                        width = if (rIdx == 0) 0.75.dp.toPx() else 1.05.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(dashArr, 0f)
                    )
                )
            }
        }

        // 2. Inner Volumetric Plasma Glow (tight white center -> cyan halo, never washing out wireframe)
        val coreGlowColor = if (isThinking) secondaryAccent else primaryAccent
        drawCircle(
            brush = Brush.radialGradient(
                0.0f to Color.White.copy(alpha = 0.62f),
                0.18f to coreGlowColor.copy(alpha = 0.34f),
                0.55f to coreGlowColor.copy(alpha = 0.10f),
                1.0f to Color.Transparent,
                center = center,
                radius = baseR * 1.15f
            ),
            radius = baseR * 1.15f,
            center = center
        )

        // 3. Project 3D Fibonacci Nodes
        val rotYAngle = phase * (if (isThinking) 1.45f else 0.9f)
        val rotXAngle = phase * 0.50f
        val cosY = cos(rotYAngle)
        val sinY = sin(rotYAngle)
        val cosX = cos(rotXAngle)
        val sinX = sin(rotXAngle)

        val projected = ArrayList<ProjectedNode>(sphereNodes.size)
        for (idx in sphereNodes.indices) {
            val n = sphereNodes[idx]
            val ripple = 1f + clampedAmp * 0.22f * sin(phase * 4f + idx * 0.7f)

            val rx = n.x * cosY + n.z * sinY
            val rz1 = -n.x * sinY + n.z * cosY
            val ry = n.y * cosX - rz1 * sinX
            val rz = n.y * sinX + rz1 * cosX

            val depth = ((rz + 1f) * 0.5f).coerceIn(0f, 1f)
            projected.add(
                ProjectedNode(
                    x = cx + rx * baseR * ripple,
                    y = cy + ry * baseR * ripple,
                    depth = depth
                )
            )
        }

        // 4. Synaptic Edges & Firing Gold Arcs
        val maxEdgeDist = baseR * 0.64f
        val fireTick = (phase * 7f).toInt()
        for (i in projected.indices) {
            val a = projected[i]
            if (a.depth < 0.22f) continue
            for (j in (i + 1) until projected.size) {
                val b = projected[j]
                if (b.depth < 0.22f) continue
                val dist = hypot(a.x - b.x, a.y - b.y)
                if (dist < maxEdgeDist) {
                    val proximity = 1f - (dist / maxEdgeDist)
                    val baseAlpha = proximity * min(a.depth, b.depth) * (if (isThinking) 0.88f else 0.68f)
                    val isFiring = (isThinking || clampedAmp > 0.12f) && ((i + j + fireTick) % 13 == 0)

                    if (isFiring) {
                        val mx = (a.x + b.x) / 2f + sin(phase * 18f + i) * (minDim * 0.024f)
                        val my = (a.y + b.y) / 2f + cos(phase * 18f + j) * (minDim * 0.024f)
                        val arcPath = Path().apply {
                            moveTo(a.x, a.y)
                            quadraticBezierTo(mx, my, b.x, b.y)
                        }
                        drawPath(
                            path = arcPath,
                            color = secondaryAccent.copy(alpha = (baseAlpha * 1.6f).coerceIn(0f, 0.98f)),
                            style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
                        )
                    } else {
                        drawLine(
                            color = primaryAccent.copy(alpha = baseAlpha.coerceIn(0f, 0.85f)),
                            start = Offset(a.x, a.y),
                            end = Offset(b.x, b.y),
                            strokeWidth = 0.95.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                    }
                }
            }
        }

        // 5. Crisp Pinpoint Neural Nodes (no oversized dots)
        for (p in projected) {
            if (p.depth < 0.18f) continue
            val nodeColor = if (p.depth > 0.78f) {
                Color.White.copy(alpha = p.depth)
            } else {
                Color(0xFF7DD3FC).copy(alpha = (p.depth * 0.9f).coerceIn(0.18f, 0.92f))
            }
            drawCircle(
                color = nodeColor,
                radius = (0.9f + p.depth * 1.35f).dp.toPx(),
                center = Offset(p.x, p.y)
            )
        }
    }
}
