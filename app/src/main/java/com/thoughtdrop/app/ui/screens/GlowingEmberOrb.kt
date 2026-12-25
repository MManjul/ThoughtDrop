package com.thoughtdrop.app.ui.screens

import android.annotation.SuppressLint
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
 * JARVIS Geodesic Synapse Neural Orb
 * Rendered via a 100% offline transparent HTML5 Canvas WebView
 * matching advanced-ai-orb-mockup.html 1:1 on Android.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun GlowingEmberOrb(
    modifier: Modifier = Modifier,
    size: Dp = 125.dp,
    amplitude: Float = 0f,
    isListening: Boolean = false,
    isThinking: Boolean = false,
    isSpeaking: Boolean = false,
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
        <canvas id="c" width="520" height="520"></canvas>
        <script>
          const canvas = document.getElementById('c');
          const ctx = canvas.getContext('2d');
          const W = canvas.width, H = canvas.height, CX = W / 2, CY = H / 2;
          let aiState = 'ambient';
          let liveAmp = 0;
          let t = 0;
          let energy = 0.08;

          const NODES = 64;
          const sphereNodes = [];
          const goldenAngle = Math.PI * (3 - Math.sqrt(5));
          for (let i = 0; i < NODES; i++) {
            const y = 1 - (i / (NODES - 1)) * 2;
            const r = Math.sqrt(1 - y * y);
            const theta = goldenAngle * i;
            sphereNodes.push({ x: Math.cos(theta) * r, y, z: Math.sin(theta) * r });
          }

          window.setOrbParams = function(amp, listening, thinking, speaking) {
            liveAmp = Math.max(0, Math.min(1, Number(amp) || 0));
            if (thinking) aiState = 'thinking';
            else if (speaking) aiState = 'speaking';
            else if (listening || liveAmp > 0.02) aiState = 'listening';
            else aiState = 'ambient';
          };

          function rotY(p, a) {
            const c = Math.cos(a), s = Math.sin(a);
            return { x: p.x * c + p.z * s, y: p.y, z: -p.x * s + p.z * c };
          }
          function rotX(p, a) {
            const c = Math.cos(a), s = Math.sin(a);
            return { x: p.x, y: p.y * c - p.z * s, z: p.y * s + p.z * c };
          }

          function drawJarvis(amp) {
            const baseR = 114 + amp * 20;

            ctx.save();
            ctx.translate(CX, CY);
            for (let rIdx = 0; rIdx < 3; rIdx++) {
              ctx.save();
              ctx.rotate(t * (rIdx % 2 === 0 ? 0.35 : -0.5) + rIdx);
              ctx.strokeStyle = rIdx === 1 && aiState === 'thinking'
                ? 'rgba(245, 158, 11, 0.50)'
                : 'rgba(56, 189, 248, 0.28)';
              ctx.lineWidth = rIdx === 0 ? 1.4 : 2.0;
              ctx.setLineDash(rIdx === 0 ? [7, 12] : [30, 18, 5, 14]);
              const rr = baseR + 34 + rIdx * 16;
              ctx.beginPath();
              ctx.ellipse(0, 0, rr, rr * (0.86 + 0.1 * Math.sin(t + rIdx)), 0, 0, Math.PI * 2);
              ctx.stroke();
              ctx.restore();
            }
            ctx.restore();

            const coreColor = aiState === 'thinking'
              ? 'rgba(245, 158, 11, 0.42)'
              : (aiState === 'speaking' ? 'rgba(16, 185, 129, 0.42)' : 'rgba(56, 189, 248, 0.38)');
            const grad = ctx.createRadialGradient(CX, CY, 8, CX, CY, baseR * 1.15);
            grad.addColorStop(0, '#ffffff');
            grad.addColorStop(0.22, coreColor);
            grad.addColorStop(1, 'transparent');
            ctx.fillStyle = grad;
            ctx.beginPath();
            ctx.arc(CX, CY, baseR * 1.15, 0, Math.PI * 2);
            ctx.fill();

            const projected = sphereNodes.map((n, idx) => {
              const ripple = 1 + amp * 0.22 * Math.sin(t * 5 + idx * 0.7);
              let p = rotY(n, t * (aiState === 'thinking' ? 1.4 : 0.45));
              p = rotX(p, t * 0.28);
              return {
                x: CX + p.x * baseR * ripple,
                y: CY + p.y * baseR * ripple,
                depth: (p.z + 1) * 0.5
              };
            });

            for (let i = 0; i < projected.length; i++) {
              const a = projected[i];
              if (a.depth < 0.25) continue;
              for (let j = i + 1; j < projected.length; j++) {
                const b = projected[j];
                if (b.depth < 0.25) continue;
                const dist = Math.hypot(a.x - b.x, a.y - b.y);
                if (dist < 64) {
                  const alpha = (1 - dist / 64) * Math.min(a.depth, b.depth) * (aiState === 'thinking' ? 0.78 : 0.46);
                  const isFiring = (aiState === 'thinking' || amp > 0.22) && ((i + j + Math.floor(t * 14)) % 17 === 0);
                  ctx.strokeStyle = isFiring
                    ? 'rgba(251, 191, 36, ' + Math.min(1, alpha * 2.2) + ')'
                    : 'rgba(56, 189, 248, ' + alpha + ')';
                  ctx.lineWidth = isFiring ? 2.2 : 1.05;
                  ctx.beginPath();
                  ctx.moveTo(a.x, a.y);
                  if (isFiring) {
                    const mx = (a.x + b.x) / 2 + Math.sin(t * 30 + i) * 7;
                    const my = (a.y + b.y) / 2 + Math.cos(t * 30 + j) * 7;
                    ctx.quadraticCurveTo(mx, my, b.x, b.y);
                  } else {
                    ctx.lineTo(b.x, b.y);
                  }
                  ctx.stroke();
                }
              }
            }

            for (const p of projected) {
              if (p.depth < 0.15) continue;
              ctx.fillStyle = p.depth > 0.75
                ? 'rgba(255,255,255,' + p.depth + ')'
                : 'rgba(125,211,252,' + (p.depth * 0.85) + ')';
              ctx.beginPath();
              ctx.arc(p.x, p.y, 1.3 + p.depth * 2.3, 0, Math.PI * 2);
              ctx.fill();
            }
          }

          function frame() {
            requestAnimationFrame(frame);
            ctx.clearRect(0, 0, W, H);
            let target = 0.08;
            if (aiState === 'listening') {
              target = Math.max(0.35 + 0.65 * Math.abs(Math.sin(t * 5.2) * Math.cos(t * 2.1)), liveAmp);
            } else if (aiState === 'thinking') {
              target = 0.42 + 0.18 * Math.sin(t * 7);
            } else if (aiState === 'speaking') {
              target = 0.28 + 0.55 * Math.abs(Math.sin(t * 6.8));
            }
            energy += (target - energy) * 0.11;
            t += aiState === 'thinking' ? 0.032 : 0.018;
            drawJarvis(energy);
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
                webViewClient = object : android.webkit.WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        view?.evaluateJavascript("window.setOrbParams && window.setOrbParams($amplitude, $isListening, $isThinking, $isSpeaking);", null)
                    }
                }
                loadDataWithBaseURL("https://localhost/", html, "text/html", "utf-8", null)
            }
        },
        update = { webView ->
            webView.evaluateJavascript("window.setOrbParams && window.setOrbParams($amplitude, $isListening, $isThinking, $isSpeaking);", null)
        }
    )
}
