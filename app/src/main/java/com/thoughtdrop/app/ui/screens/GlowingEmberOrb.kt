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
 * JARVIS Geodesic Synapse Neural Orb
 * - 3D Fibonacci sphere lattice of 48 neural nodes with harmonic voice-ripple deformation
 * - Synaptic edges connecting nearby front-facing nodes + gold lightning arcs when thinking
 * - 3 counter-rotating dashed orbital telemetry rings
 * - Volumetric plasma core reactive to voice amplitude & AI reasoning state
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
                durationMillis = if (isThinking) 3600 else 6800,
                easing = LinearEasing
            ),
            repeatMode = RepeatMode.Restart
        ),
        label = "phase"
    )

    val breatheScale by infiniteTransition.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.04f,
        animationSpec = infiniteRepeatable(
            animation = tween(2600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breathe"
    )

    // Precompute 48 Fibonacci sphere unit vectors once
    val sphereNodes = remember {
        val count = 48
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
        val baseR = minDim * 0.28f * breatheScale * (1f + clampedAmp * 0.16f)

        // 1. Volumetric Inner Plasma Core
        val coreGlowColor = if (isThinking) secondaryAccent else primaryAccent
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.85f),
                    coreGlowColor.copy(alpha = 0.42f),
                    secondaryAccent.copy(alpha = 0.14f),
                    Color.Transparent
                ),
                center = center,
                radius = baseR * 1.35f
            ),
            radius = baseR * 1.35f,
            center = center
        )

        // 2. Three Counter-Rotating Orbital Telemetry Rings
        val ringBase = baseR * 1.18f
        val phaseDeg = (phase * 180f / PI.toFloat())
        for (rIdx in 0..2) {
            val dir = if (rIdx % 2 == 0) 1f else -1.35f
            val ringR = ringBase + rIdx * (minDim * 0.048f)
            val squash = 0.85f + 0.10f * sin(phase + rIdx)
            val ringW = ringR * 2f
            val ringH = ringR * 2f * squash
            val dashArr = if (rIdx == 0) floatArrayOf(8f, 14f) else floatArrayOf(28f, 16f, 6f, 14f)
            val ringColor = if (rIdx == 1 && isThinking) {
                secondaryAccent.copy(alpha = 0.55f)
            } else {
                primaryAccent.copy(alpha = 0.28f)
            }

            rotate(degrees = phaseDeg * dir + rIdx * 45f, pivot = center) {
                drawOval(
                    color = ringColor,
                    topLeft = Offset(cx - ringW / 2f, cy - ringH / 2f),
                    size = Size(ringW, ringH),
                    style = Stroke(
                        width = if (rIdx == 0) 1.3.dp.toPx() else 1.8.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(dashArr, 0f)
                    )
                )
            }
        }

        // 3. Project 3D Fibonacci Nodes with Voice Ripple
        val rotYAngle = phase * (if (isThinking) 1.5f else 1f)
        val rotXAngle = phase * 0.55f
        val cosY = cos(rotYAngle)
        val sinY = sin(rotYAngle)
        val cosX = cos(rotXAngle)
        val sinX = sin(rotXAngle)

        val projected = ArrayList<ProjectedNode>(sphereNodes.size)
        for (idx in sphereNodes.indices) {
            val n = sphereNodes[idx]
            val ripple = 1f + (clampedAmp * 0.22f + (if (isThinking) 0.08f else 0f)) * sin(phase * 4f + idx * 0.7f)

            // Rotate Y then X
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
        val maxEdgeDist = baseR * 0.62f
        val fireTick = (phase * 7f).toInt()
        for (i in projected.indices) {
            val a = projected[i]
            if (a.depth < 0.25f) continue
            for (j in (i + 1) until projected.size) {
                val b = projected[j]
                if (b.depth < 0.25f) continue
                val dist = hypot(a.x - b.x, a.y - b.y)
                if (dist < maxEdgeDist) {
                    val proximity = 1f - (dist / maxEdgeDist)
                    val baseAlpha = proximity * min(a.depth, b.depth) * (if (isThinking) 0.78f else 0.45f)
                    val isFiring = (isThinking || clampedAmp > 0.35f) && ((i + j + fireTick) % 13 == 0)

                    if (isFiring) {
                        val mx = (a.x + b.x) / 2f + sin(phase * 18f + i) * (minDim * 0.025f)
                        val my = (a.y + b.y) / 2f + cos(phase * 18f + j) * (minDim * 0.025f)
                        val arcPath = Path().apply {
                            moveTo(a.x, a.y)
                            quadraticBezierTo(mx, my, b.x, b.y)
                        }
                        drawPath(
                            path = arcPath,
                            color = secondaryAccent.copy(alpha = (baseAlpha * 2.1f).coerceIn(0f, 0.95f)),
                            style = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round)
                        )
                    } else {
                        drawLine(
                            color = primaryAccent.copy(alpha = baseAlpha.coerceIn(0f, 0.8f)),
                            start = Offset(a.x, a.y),
                            end = Offset(b.x, b.y),
                            strokeWidth = 0.9.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                    }
                }
            }
        }

        // 5. Glowing Neural Nodes
        for (p in projected) {
            if (p.depth < 0.16f) continue
            val nodeColor = if (p.depth > 0.76f) {
                Color.White.copy(alpha = p.depth)
            } else {
                primaryAccent.copy(alpha = (p.depth * 0.9f).coerceIn(0.15f, 0.95f))
            }
            drawCircle(
                color = nodeColor,
                radius = (1.1f + p.depth * 1.9f).dp.toPx(),
                center = Offset(p.x, p.y)
            )
        }
    }
}
