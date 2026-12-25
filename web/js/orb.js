/**
 * JARVIS Geodesic Synapse Neural Orb (Web Studio)
 * - 3D Fibonacci sphere of 56 neural nodes + synaptic edges & gold lightning arcs
 * - 3 counter-rotating dashed orbital telemetry rings
 * - Smooth damped energy interpolation across ambient, listening, thinking, and speaking states
 * - Respects prefers-reduced-motion & pauses when tab/section is hidden
 */

let canvasEl = null;
let ctx = null;
let aiState = 'ambient'; // 'ambient' | 'listening' | 'thinking' | 'speaking'
let externalAmp = null;
let t = 0;
let energy = 0.08;
let rafId = null;

const NODES = 64;
const sphereNodes = [];
const goldenAngle = Math.PI * (3 - Math.sqrt(5));
for (let i = 0; i < NODES; i++) {
  const y = 1 - (i / (NODES - 1)) * 2;
  const r = Math.sqrt(Math.max(0, 1 - y * y));
  const theta = goldenAngle * i;
  sphereNodes.push({ x: Math.cos(theta) * r, y, z: Math.sin(theta) * r });
}

function rotY(p, a) {
  const c = Math.cos(a), s = Math.sin(a);
  return { x: p.x * c + p.z * s, y: p.y, z: -p.x * s + p.z * c };
}

function rotX(p, a) {
  const c = Math.cos(a), s = Math.sin(a);
  return { x: p.x, y: p.y * c - p.z * s, z: p.y * s + p.z * c };
}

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

  let target = 0.08;
  if (aiState === 'listening') {
    target = externalAmp !== null ? externalAmp : (0.35 + 0.55 * Math.abs(Math.sin(t * 5.2) * Math.cos(t * 2.1)));
  } else if (aiState === 'thinking') {
    target = 0.42 + 0.18 * Math.sin(t * 7);
  } else if (aiState === 'speaking') {
    target = 0.28 + 0.5 * Math.abs(Math.sin(t * 6.8));
  }

  energy += (target - energy) * (reduced ? 1 : 0.12);
  if (!reduced) {
    t += aiState === 'thinking' ? 0.032 : 0.017;
  }

  const baseR = minDim * 0.24 + energy * (minDim * 0.045);

  // 1. Orbital telemetry rings
  ctx.save();
  ctx.translate(CX, CY);
  for (let rIdx = 0; rIdx < 3; rIdx++) {
    ctx.save();
    ctx.rotate(t * (rIdx % 2 === 0 ? 0.35 : -0.5) + rIdx);
    ctx.strokeStyle = rIdx === 1 && aiState === 'thinking'
      ? 'rgba(245, 158, 11, 0.52)'
      : 'rgba(56, 189, 248, 0.26)';
    ctx.lineWidth = rIdx === 0 ? 1.2 : 1.7;
    ctx.setLineDash(rIdx === 0 ? [5, 10] : [22, 13, 4, 11]);
    const rr = baseR + minDim * (0.095 + rIdx * 0.044);
    ctx.beginPath();
    ctx.ellipse(0, 0, rr, rr * (0.86 + 0.09 * Math.sin(t + rIdx)), 0, 0, Math.PI * 2);
    ctx.stroke();
    ctx.restore();
  }
  ctx.restore();

  // 2. Volumetric plasma core
  const coreColor = aiState === 'thinking'
    ? 'rgba(245, 158, 11, 0.44)'
    : (aiState === 'speaking' ? 'rgba(16, 185, 129, 0.42)' : 'rgba(56, 189, 248, 0.38)');
  const grad = ctx.createRadialGradient(CX, CY, 4, CX, CY, baseR * 1.22);
  grad.addColorStop(0, 'rgba(255,255,255,0.92)');
  grad.addColorStop(0.24, coreColor);
  grad.addColorStop(1, 'transparent');
  ctx.fillStyle = grad;
  ctx.beginPath();
  ctx.arc(CX, CY, baseR * 1.22, 0, Math.PI * 2);
  ctx.fill();

  // 3. Project 3D Fibonacci nodes
  const projected = sphereNodes.map((n, idx) => {
    const ripple = reduced ? 1 : (1 + energy * 0.2 * Math.sin(t * 5 + idx * 0.7));
    let p = rotY(n, t * (aiState === 'thinking' ? 1.45 : 0.48));
    p = rotX(p, t * 0.28);
    return {
      x: CX + p.x * baseR * ripple,
      y: CY + p.y * baseR * ripple,
      depth: (p.z + 1) * 0.5
    };
  });

  // 4. Synaptic edges + firing gold lightning arcs
  const maxEdge = baseR * 0.56;
  const fireTick = Math.floor(t * 14);
  for (let i = 0; i < projected.length; i++) {
    const a = projected[i];
    if (a.depth < 0.24) continue;
    for (let j = i + 1; j < projected.length; j++) {
      const b = projected[j];
      if (b.depth < 0.24) continue;
      const dist = Math.hypot(a.x - b.x, a.y - b.y);
      if (dist < maxEdge) {
        const alpha = (1 - dist / maxEdge) * Math.min(a.depth, b.depth) * (aiState === 'thinking' ? 0.78 : 0.44);
        const isFiring = (aiState === 'thinking' || energy > 0.35) && ((i + j + fireTick) % 15 === 0);
        ctx.strokeStyle = isFiring
          ? `rgba(251, 191, 36, ${Math.min(1, alpha * 2.2)})`
          : `rgba(56, 189, 248, ${alpha})`;
        ctx.lineWidth = isFiring ? 1.8 : 0.9;
        ctx.beginPath();
        ctx.moveTo(a.x, a.y);
        if (isFiring) {
          const mx = (a.x + b.x) / 2 + Math.sin(t * 28 + i) * 5;
          const my = (a.y + b.y) / 2 + Math.cos(t * 28 + j) * 5;
          ctx.quadraticCurveTo(mx, my, b.x, b.y);
        } else {
          ctx.lineTo(b.x, b.y);
        }
        ctx.stroke();
      }
    }
  }

  // 5. Neural nodes
  for (const p of projected) {
    if (p.depth < 0.16) continue;
    ctx.fillStyle = p.depth > 0.76 ? `rgba(255,255,255,${p.depth})` : `rgba(125,211,252,${p.depth * 0.88})`;
    ctx.beginPath();
    ctx.arc(p.x, p.y, 1.1 + p.depth * 1.9, 0, Math.PI * 2);
    ctx.fill();
  }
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
