package com.thoughtdrop.app.ui.screens

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.*

/**
 * Aurora Singularity (Siri 2.0) Neural Orb
 * - Dark glass containment sphere (#080D18) with subtle cyan rim & top-left specular arc
 * - 4 layered additive sine-wave energy ribbons clipped cleanly inside the sphere
 * - Smoothly expands with voice amplitude and accelerates during AI reasoning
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
    val infiniteTransition = rememberInfiniteTransition(label = "auroraSingularityOrb")

    val phase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 2f * PI.toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = if (isThinking) 2200 else 4400,
                easing = LinearEasing
            ),
            repeatMode = RepeatMode.Restart
        ),
        label = "phase"
    )

    val breathe by infiniteTransition.animateFloat(
        initialValue = 0.97f,
        targetValue = 1.03f,
        animationSpec = infiniteRepeatable(
            animation = tween(2600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breathe"
    )

    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val minDim = min(w, h)
        val cx = w / 2f
        val cy = h / 2f
        val center = Offset(cx, cy)

        val clampedAmp = amplitude.coerceIn(0f, 1f)
        val energy = (0.10f + clampedAmp * 0.75f + if (isThinking) 0.25f else 0f).coerceIn(0.10f, 1.0f)
        val sphereR = minDim * 0.42f * breathe * (1f + clampedAmp * 0.08f)

        // 0. Subtle ambient outer halo
        drawCircle(
            brush = Brush.radialGradient(
                0.65f to primaryAccent.copy(alpha = 0.16f),
                1.0f to Color.Transparent,
                center = center,
                radius = sphereR * 1.16f
            ),
            radius = sphereR * 1.16f,
            center = center
        )

        // 1. Dark Glass Containment Sphere
        drawCircle(
            brush = Brush.radialGradient(
                0.0f to Color(0x8C1E293B),
                0.84f to Color(0xEB080D18),
                1.0f to Color(0x5938BDF8),
                center = Offset(cx, cy - sphereR * 0.22f),
                radius = sphereR
            ),
            radius = sphereR,
            center = center
        )

        // 2. Clipped 4-Ribbon Aurora Energy Waves
        val sphereClip = Path().apply {
            addOval(Rect(cx - (sphereR - 1.5f), cy - (sphereR - 1.5f), cx + (sphereR - 1.5f), cy + (sphereR - 1.5f)))
        }

        val palettes = listOf(
            Color(0xFF38BDF8) to Color(0xFF818CF8),
            Color(0xFFF59E0B) to Color(0xFFFB7185),
            Color(0xFF34D399) to Color(0xFF22D3EE),
            Color(0xFFC084FC) to Color(0xFF38BDF8)
        )

        clipPath(sphereClip) {
            val steps = 42
            for (wIdx in palettes.indices) {
                val (c1, c2) = palettes[wIdx]
                val wavePath = Path()
                val freq = 2.2f + wIdx * 0.7f
                val speed = 1f + wIdx * 0.35f
                val maxWaveH = sphereR * (0.14f + energy * 0.40f)

                for (s in 0..steps) {
                    val normX = -1f + (2f * s / steps)
                    val envelope = cos(normX * PI.toFloat() * 0.5f)
                    val waveY = sin(normX * freq * PI.toFloat() + phase * speed + wIdx * 1.1f) * maxWaveH * envelope
                    val px = cx + normX * sphereR
                    val py = cy + waveY
                    if (s == 0) wavePath.moveTo(px, py) else wavePath.lineTo(px, py)
                }

                val ribbonStroke = (sphereR * (0.095f - wIdx * 0.014f)).coerceAtLeast(2.dp.toPx())
                drawPath(
                    path = wavePath,
                    brush = Brush.horizontalGradient(
                        colors = listOf(c1.copy(alpha = 0.52f), c2.copy(alpha = 0.52f)),
                        startX = cx - sphereR,
                        endX = cx + sphereR
                    ),
                    style = Stroke(width = ribbonStroke, cap = StrokeCap.Round),
                    blendMode = BlendMode.Plus
                )
            }
        }

        // 3. Glass Rim & Specular Top-Left Highlight Arc
        drawCircle(
            color = primaryAccent.copy(alpha = 0.28f),
            radius = sphereR,
            center = center,
            style = Stroke(width = 1.2.dp.toPx())
        )

        val arcInset = sphereR - 3.dp.toPx()
        drawArc(
            color = Color.White.copy(alpha = 0.38f),
            startAngle = -144f,
            sweepAngle = 98f,
            useCenter = false,
            topLeft = Offset(cx - arcInset, cy - arcInset),
            size = Size(arcInset * 2f, arcInset * 2f),
            style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round)
        )
    }
}
