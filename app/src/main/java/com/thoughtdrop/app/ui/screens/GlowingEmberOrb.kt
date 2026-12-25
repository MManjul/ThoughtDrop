package com.thoughtdrop.app.ui.screens

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Aurora Singularity (Siri 2.0) Neural Orb
 * Rendered via a lightweight, 100% offline transparent HTML5 Canvas WebView
 * so Android matches the Web Studio / HTML mockup pixel-for-pixel (60 FPS hardware accelerated).
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun GlowingEmberOrb(
    modifier: Modifier = Modifier,
    size: Dp = 125.dp,
    amplitude: Float = 0f,
    isThinking: Boolean = false,
    primaryAccent: Color = Color(0xFF38BDF8),
    secondaryAccent: Color = Color(0xFFF59E0B)
) {
    val html = remember {
        """
        <!DOCTYPE html>
        <html>
        <head>
        <meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
        <style>
          html, body {
            margin: 0; padding: 0; width: 100%; height: 100%;
            background: transparent; overflow: hidden;
            display: flex; align-items: center; justify-content: center;
          }
          canvas { width: 100%; height: 100%; display: block; background: transparent; }
        </style>
        </head>
        <body>
        <canvas id="c" width="420" height="420"></canvas>
        <script>
          const canvas = document.getElementById('c');
          const ctx = canvas.getContext('2d');
          const W = canvas.width, H = canvas.height, CX = W / 2, CY = H / 2;
          let aiState = 'ambient';
          let liveAmp = 0;
          let t = 0;
          let energy = 0.10;

          window.setOrbParams = function(amp, thinking) {
            liveAmp = Math.max(0, Math.min(1, Number(amp) || 0));
            if (thinking) aiState = 'thinking';
            else if (liveAmp > 0.02) aiState = 'listening';
            else aiState = 'ambient';
          };

          const palettes = [
            ['#38bdf8', '#818cf8'],
            ['#f59e0b', '#fb7185'],
            ['#34d399', '#22d3ee'],
            ['#c084fc', '#38bdf8']
          ];

          function drawAurora(amp) {
            const sphereR = 172 + amp * 16;

            const bgGrad = ctx.createRadialGradient(CX, CY - 40, 20, CX, CY, sphereR);
            bgGrad.addColorStop(0, 'rgba(30, 41, 59, 0.58)');
            bgGrad.addColorStop(0.85, 'rgba(8, 13, 24, 0.94)');
            bgGrad.addColorStop(1, 'rgba(56, 189, 248, 0.35)');
            ctx.fillStyle = bgGrad;
            ctx.beginPath();
            ctx.arc(CX, CY, sphereR, 0, Math.PI * 2);
            ctx.fill();

            ctx.save();
            ctx.beginPath();
            ctx.arc(CX, CY, sphereR - 2, 0, Math.PI * 2);
            ctx.clip();

            ctx.globalCompositeOperation = 'lighter';
            for (let w = 0; w < 4; w++) {
              const [c1, c2] = palettes[w];
              const grad = ctx.createLinearGradient(CX - sphereR, CY, CX + sphereR, CY);
              grad.addColorStop(0, c1);
              grad.addColorStop(1, c2);

              ctx.beginPath();
              for (let x = -sphereR; x <= sphereR; x += 6) {
                const normX = x / sphereR;
                const envelope = Math.cos(normX * Math.PI * 0.5);
                const freq = 2.4 + w * 0.8;
                const waveY = Math.sin(normX * freq * Math.PI + t * (2.2 + w * 0.55) + w)
                  * (24 + amp * 68) * envelope;
                const px = CX + x;
                const py = CY + waveY;
                if (x === -sphereR) ctx.moveTo(px, py);
                else ctx.lineTo(px, py);
              }
              ctx.strokeStyle = grad;
              ctx.lineWidth = 14 - w * 2;
              ctx.lineCap = 'round';
              ctx.globalAlpha = 0.50;
              ctx.stroke();
            }
            ctx.restore();

            ctx.strokeStyle = 'rgba(255, 255, 255, 0.36)';
            ctx.lineWidth = 2.4;
            ctx.lineCap = 'round';
            ctx.beginPath();
            ctx.arc(CX, CY, sphereR - 6, -Math.PI * 0.8, -Math.PI * 0.25);
            ctx.stroke();
          }

          function frame() {
            requestAnimationFrame(frame);
            ctx.clearRect(0, 0, W, H);
            let target = 0.10;
            if (aiState === 'listening') target = 0.25 + liveAmp * 0.75;
            else if (aiState === 'thinking') target = 0.45 + 0.18 * Math.sin(t * 7);
            energy += (target - energy) * 0.12;
            t += aiState === 'thinking' ? 0.032 : 0.018;
            drawAurora(energy);
          }
          requestAnimationFrame(frame);
        </script>
        </body>
        </html>
        """.trimIndent()
    }

    AndroidView(
        modifier = modifier.size(size),
        factory = { ctx ->
            WebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                background = null
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                isVerticalScrollBarEnabled = false
                isHorizontalScrollBarEnabled = false
                isClickable = false
                isFocusable = false
                setOnTouchListener { _, _ -> false }
                loadDataWithBaseURL("https://localhost/", html, "text/html", "utf-8", null)
            }
        },
        update = { webView ->
            webView.evaluateJavascript("window.setOrbParams && window.setOrbParams($amplitude, $isThinking);", null)
        }
    )
}
