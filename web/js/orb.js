/**
 * Aurora Singularity (Siri 2.0) Neural Orb (Web Studio)
 * - Dark glass containment sphere (#080D18) with specular highlight arc
 * - 4 layered additive sine-wave energy ribbons clipped inside the sphere
 * - Smooth damped energy interpolation across ambient, listening, thinking, and speaking states
 * - Respects prefers-reduced-motion & pauses when tab/section is hidden
 */

let canvasEl = null;
let ctx = null;
let aiState = 'ambient'; // 'ambient' | 'listening' | 'thinking' | 'speaking'
let externalAmp = null;
let t = 0;
let energy = 0.12;
let rafId = null;

const PALETTES = [
  ['#38bdf8', '#818cf8'],
  ['#f59e0b', '#fb7185'],
  ['#34d399', '#22d3ee'],
  ['#c084fc', '#38bdf8']
];

function drawFrame() {
  rafId = requestAnimationFrame(drawFrame);
  if (!canvasEl || !ctx || document.hidden) return;
  const notesSec = document.getElementById('notes-section-container');
  if (notesSec && notesSec.style.display === 'none') return;

  const W = canvasEl.width;
  const H = canvasEl.height;
  const CX = W / 2;
  const CY = H / 2;
  const minDim = Math.min(W, H);
  ctx.clearRect(0, 0, W, H);

  const reduced = window.matchMedia?.('(prefers-reduced-motion: reduce)')?.matches;

  let target = 0.12;
  if (aiState === 'listening') {
    target = externalAmp !== null ? (0.2 + externalAmp * 0.8) : (0.38 + 0.55 * Math.abs(Math.sin(t * 5.2) * Math.cos(t * 2.1)));
  } else if (aiState === 'thinking') {
    target = 0.48 + 0.20 * Math.sin(t * 6.5);
  } else if (aiState === 'speaking') {
    target = 0.30 + 0.50 * Math.abs(Math.sin(t * 6.8));
  }

  energy += (target - energy) * (reduced ? 1 : 0.11);
  if (!reduced) {
    t += aiState === 'thinking' ? 0.036 : 0.020;
  }

  const sphereR = minDim * 0.40 + energy * (minDim * 0.035);

  // 1. Glass containment sphere
  const bgGrad = ctx.createRadialGradient(CX, CY - sphereR * 0.22, sphereR * 0.08, CX, CY, sphereR);
  bgGrad.addColorStop(0, 'rgba(30, 41, 59, 0.58)');
  bgGrad.addColorStop(0.85, 'rgba(8, 13, 24, 0.94)');
  bgGrad.addColorStop(1, 'rgba(56, 189, 248, 0.35)');
  ctx.fillStyle = bgGrad;
  ctx.beginPath();
  ctx.arc(CX, CY, sphereR, 0, Math.PI * 2);
  ctx.fill();

  // 2. Clipped Aurora energy ribbons
  ctx.save();
  ctx.beginPath();
  ctx.arc(CX, CY, sphereR - 2, 0, Math.PI * 2);
  ctx.clip();

  ctx.globalCompositeOperation = 'lighter';
  for (let w = 0; w < PALETTES.length; w++) {
    const [c1, c2] = PALETTES[w];
    const grad = ctx.createLinearGradient(CX - sphereR, CY, CX + sphereR, CY);
    grad.addColorStop(0, c1);
    grad.addColorStop(1, c2);

    ctx.beginPath();
    const step = Math.max(4, sphereR / 24);
    for (let x = -sphereR; x <= sphereR; x += step) {
      const normX = x / sphereR;
      const envelope = Math.cos(normX * Math.PI * 0.5);
      const freq = 2.2 + w * 0.7;
      const waveY = Math.sin(normX * freq * Math.PI + t * (1.8 + w * 0.45) + w * 1.1)
        * sphereR * (0.14 + energy * 0.40) * envelope;
      const px = CX + x;
      const py = CY + waveY;
      if (x === -sphereR) ctx.moveTo(px, py);
      else ctx.lineTo(px, py);
    }
    ctx.strokeStyle = grad;
    ctx.lineWidth = Math.max(3, sphereR * (0.095 - w * 0.014));
    ctx.lineCap = 'round';
    ctx.globalAlpha = 0.50;
    ctx.stroke();
  }
  ctx.restore();

  // 3. Rim & top-left specular glass arc
  ctx.strokeStyle = 'rgba(56, 189, 248, 0.28)';
  ctx.lineWidth = 1.8;
  ctx.beginPath();
  ctx.arc(CX, CY, sphereR, 0, Math.PI * 2);
  ctx.stroke();

  ctx.strokeStyle = 'rgba(255, 255, 255, 0.36)';
  ctx.lineWidth = 2.6;
  ctx.lineCap = 'round';
  ctx.beginPath();
  ctx.arc(CX, CY, sphereR - 5, -Math.PI * 0.8, -Math.PI * 0.25);
  ctx.stroke();
}

export function initHeroOrb(canvasId = 'hero-orb-canvas') {
  canvasEl = document.getElementById(canvasId);
  if (!canvasEl) return;
  ctx = canvasEl.getContext('2d');
  if (!rafId) rafId = requestAnimationFrame(drawFrame);
}

export function setOrbState(state, liveAmp = null) {
  aiState = state || 'ambient';
  externalAmp = typeof liveAmp === 'number' ? Math.max(0, Math.min(1, liveAmp)) : null;
}
