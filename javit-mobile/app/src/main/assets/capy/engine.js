// Capy Nano TTS v0.3 inference engine. Plain JavaScript, no dependencies; browsers and Node.js.
// Text frames flow through: phoneme encoder -> durations -> frame decoder -> filter vocoder. Audio comes out in pieces.
// SPDX-License-Identifier: Apache-2.0
export const SAMPLE_RATE = 24000;
const HOP = 300, N = 1024, BINS = 513, PAD = (N - HOP) / 2, MCEP = 48, BAP = 5, FEAT = 88, ROW = 516, RAW = 1540; // ROW, RAW: sizes rounded up to a multiple of 4
const sigmoid = (x) => 1 / (1 + Math.exp(-x));
const clamp = (x, a, b) => (x < a ? a : x > b ? b : x);

/** "CAPY" | uint32 header length | JSON header | tensors (int8 rows with one float32 scale each, or float32). */
export function readModel(buffer) {
  const view = new DataView(buffer);
  if (view.getUint32(0, false) !== 0x43415059) throw new Error("not a Capy model file");
  const size = view.getUint32(4, true);
  const head = JSON.parse(new TextDecoder().decode(new Uint8Array(buffer, 8, size)));
  const base = 8 + size, w = {};
  for (const [name, shape, type, at] of head.tensors) {
    const n = shape.reduce((a, b) => a * b, 1);
    if (type === "f32") { w[name] = new Float32Array(buffer.slice(base + at, base + at + 4 * n)); continue; }
    const rows = shape[0], cols = n / rows, out = new Float32Array(n);
    const scale = new Float32Array(buffer.slice(base + at, base + at + 4 * rows)), q = new Int8Array(buffer, base + at + 4 * rows, n);
    for (let r = 0, i = 0; r < rows; r++) for (let c = 0; c < cols; c++, i++) out[i] = q[i] * scale[r];
    w[name] = out;
  }
  return { config: head.config, w };
}

// Two matrix kernels in WebAssembly SIMD (source: tools/v03/kernels.py). Without SIMD the JavaScript versions below run.
const KERNELS = "AGFzbQEAAAABEgJgBn9/f39/fwBgBX9/f39/AAIIAQFtAW0CAAEDAwIAAQcJAgF2AAABdAABCu4EAqYDAgR/BnsgA0EEbCEIA0AgACEGIAIiByAIaiEJ/QwAAAAAAAAAAAAAAAAAAAAAIQr9DAAAAAAAAAAAAAAAAAAAAAAhC/0MAAAAAAAAAAAAAAAAAAAAACEM/QwAAAAAAAAAAAAAAAAAAAAAIQ0DQCAH/QACACEOIAogBv0AAgAgDv3mAf3kASEKIAsgBiAIav0AAgAgDv3mAf3kASELIAwgBiAIaiAIav0AAgAgDv3mAf3kASEMIA0gBiAIaiAIaiAIav0AAgAgDv3mAf3kASENIAZBEGohBiAHQRBqIgcgCUkNAAsgCiAL/Q0AAQIDEBESEwQFBgcUFRYXIAogC/0NCAkKCxgZGhsMDQ4PHB0eH/3kASEOIAwgDf0NAAECAxAREhMEBQYHFBUWFyAMIA39DQgJCgsYGRobDA0ODxwdHh/95AEhDyAEIAH9AAIAIA4gD/0NAAECAwQFBgcQERITFBUWF/3kASAOIA/9DQgJCgsMDQ4PGBkaGxwdHh/95AH9CwIAIAAgCEEEbGohACABQRBqIQEgBEEQaiEEIAVBBGsiBQ0ACwvDAQIEfwR7IANBBGwhBwNAIAAhBSACIgYgB2ohCCAB/QkCACEJIAH9CQIEIQogAf0JAgghCyAB/QkCDCEMA0AgBiAG/QACACAF/QACACAJ/eYB/eQBIAUgB2r9AAIAIAr95gH95AEgBSAHaiAHav0AAgAgC/3mAf3kASAFIAdqIAdqIAdq/QACACAM/eYB/eQB/QsCACAFQRBqIQUgBkEQaiIGIAhJDQALIAAgB0EEbGohACABQRBqIQEgBEEEayIEDQALCw==";
let simd; try { simd = new WebAssembly.Module(Uint8Array.from(atob(KERNELS), (c) => c.charCodeAt(0))); } catch { simd = null; }
/** All weights and work arrays of one engine in a single block of memory. */
export class Memory {
  constructor(floats, useSimd = true) { const pages = Math.ceil((floats * 4) / 65536); this.wasm = simd && useSimd ? new WebAssembly.Memory({ initial: pages }) : null; this.buffer = this.wasm ? this.wasm.buffer : new ArrayBuffer(pages * 65536); this.f = this.wasm && new WebAssembly.Instance(simd, { m: { m: this.wasm } }).exports; this.top = 16; }
  alloc(n) { const a = new Float32Array(this.buffer, this.top, n); this.top += (n * 4 + 15) & ~15; return a.fill(0); }
  store(x) { const a = this.alloc(x.length); a.set(x); return a; }
  /** y = W x + b */
  linear(W, b, x, xo, cols, y, yo, rows) {
    if (!this.f || cols & 3 || rows & 3) return linear(W, b, x, xo, cols, y, yo, rows);
    this.f.v(W.byteOffset, b.byteOffset, x.byteOffset + 4 * xo, cols, y.byteOffset + 4 * yo, rows);
  }
  /** y += a V */
  mix(V, vo, a, ao, y, cols, rows) {
    if (this.f) return this.f.t(V.byteOffset + 4 * vo, a.byteOffset + 4 * ao, y.byteOffset, cols, rows);
    for (let r = 0; r < rows; r++) { const z = a[ao + r], p = vo + r * cols; if (z) for (let c = 0; c < cols; c++) y[c] += z * V[p + c]; }
  }
}
// y[yo..yo+rows] = W x + b; four rows at a time
function linear(W, b, x, xo, cols, y, yo, rows) {
  let r = 0;
  for (; r + 3 < rows; r += 4) {
    const p0 = r * cols, p1 = p0 + cols, p2 = p1 + cols, p3 = p2 + cols;
    let a0 = b[r], a1 = b[r + 1], a2 = b[r + 2], a3 = b[r + 3];
    for (let c = 0; c < cols; c++) { const v = x[xo + c]; a0 += W[p0 + c] * v; a1 += W[p1 + c] * v; a2 += W[p2 + c] * v; a3 += W[p3 + c] * v; }
    y[yo + r] = a0; y[yo + r + 1] = a1; y[yo + r + 2] = a2; y[yo + r + 3] = a3;
  }
  for (; r < rows; r++) { let a = b[r]; const p = r * cols; for (let c = 0; c < cols; c++) a += W[p + c] * x[xo + c]; y[yo + r] = a; }
}
export function layerNorm(x, xo, n, w, b, y) {
  let m = 0, v = 0;
  for (let i = 0; i < n; i++) m += x[xo + i];
  m /= n;
  for (let i = 0; i < n; i++) { const d = x[xo + i] - m; v += d * d; }
  const s = 1 / Math.sqrt(v / n + 1e-5);
  for (let i = 0; i < n; i++) y[i] = (x[xo + i] - m) * s * w[i] + b[i];
}

/** One weight-tied attention block run `loops` times. push() accepts frames, out() returns finished ones as soon as their look-ahead is known. */
class LoopedBlock {
  constructor(M, w, p, dim, window, ahead, film, heads = 4, loops = 4, sinks = 2) {
    Object.assign(this, { M, dim, window, ahead, film, heads, loops, sinks, hd: dim / heads });
    const g = (k) => w[p + k];
    this.p = { le: g("loop_emb"), sk: g("sink_k"), sv: g("sink_v"), n1w: g("norm1.weight"), n1b: g("norm1.bias"), qw: g("qkv.weight"), qb: g("qkv.bias"), ow: g("out_proj.weight"), ob: g("out_proj.bias"), n2w: g("norm2.weight"), n2b: g("norm2.bias"), gw: g("ffn.w_gate_up.weight"), gb: g("ffn.w_gate_up.bias"), dw: g("ffn.w_down.weight"), db: g("ffn.w_down.bias") };
    // Ring buffers: the window behind, the look-ahead, and room for the pipeline. Keys and values: one matrix per head
    const cap = (this.cap = (window + ahead * 2 + 2 + 3 + 3) & ~3), rings = (n) => Array.from({ length: n }, () => M.alloc(cap * dim));
    this.h = rings(loops + 1); this.k = rings(loops); this.v = rings(loops); this.q = rings(loops);
    this.fed = new Int32Array(loops + 1); // frames whose h, k, q, v exist per loop
    this.done = new Int32Array(loops); // frames finished per loop
    this.t = M.alloc(4 * dim); this.u = M.alloc(4 * dim); this.y = M.alloc(dim); this.a = M.alloc(cap); this.zero = M.alloc(cap); this.qv = M.alloc(this.hd); this.yv = M.alloc(this.hd); this.sa = new Float32Array(sinks);
    this.inv = Float32Array.from({ length: this.hd / 2 }, (_, i) => 1 / Math.pow(10000, (2 * i) / this.hd));
    this.cos = new Float32Array(this.hd / 2); this.sin = new Float32Array(this.hd / 2);
  }
  _feed(l, x, xo) { // frame number fed[l] enters loop l
    const { dim, hd, heads, p, t, u, film } = this, n = this.fed[l]++, at = (n % this.cap) * dim, h = this.h[l];
    for (let i = 0; i < dim; i++) { h[at + i] = x[xo + i]; t[i] = x[xo + i] + p.le[l * dim + i]; }
    layerNorm(t, 0, dim, p.n1w, p.n1b, t);
    if (film) for (let i = 0, f = l * 2 * dim; i < dim; i++) t[i] = t[i] * (1 + film[f + i]) + film[f + dim + i];
    this.M.linear(p.qw, p.qb, t, 0, dim, u, 0, 3 * dim);
    const half = hd / 2, { cos, sin, cap } = this, q = this.q[l], k = this.k[l], v = this.v[l], row = n % cap;
    for (let i = 0; i < half; i++) { cos[i] = Math.cos(n * this.inv[i]); sin[i] = Math.sin(n * this.inv[i]); }
    for (let m = 0; m < heads; m++) for (let i = 0; i < half; i++) {
      const a = m * hd + i, b = a + half, c = cos[i], s = sin[i], o = (m * cap + row) * hd + i;
      q[at + a] = u[a] * c - u[b] * s; q[at + b] = u[a] * s + u[b] * c;
      k[o] = u[dim + a] * c - u[dim + b] * s; k[o + half] = u[dim + a] * s + u[dim + b] * c; v[o] = u[2 * dim + a]; v[o + half] = u[2 * dim + b];
    }
  }
  _finish(l) { // attention and feed-forward for frame number done[l]; the last known frame is fed[l] - 1
    const { dim, hd, heads, sinks, p, a, y, t, u, cap } = this, n = this.done[l]++, at = (n % cap) * dim, K = this.k[l], V = this.v[l], Q = this.q[l], scale = 1 / Math.sqrt(hd);
    // Rows are visited in blocks of four; a ring row outside lo..hi gets weight 0
    const lo = Math.max(0, n - this.window + 1), hi = Math.min(this.fed[l], n + this.ahead + 1), lo4 = lo & ~3, rows = ((hi + 3) & ~3) - lo4, from = lo4 % cap, one = Math.min(rows, cap - from), { sa, qv, yv, M } = this;
    for (let m = 0; m < heads; m++) {
      const qo = at + m * hd, base = m * cap * hd; let max = -1e9, sum = 0;
      for (let i = 0; i < hd; i++) { qv[i] = Q[qo + i] * scale; yv[i] = 0; }
      for (let s = 0; s < sinks; s++) { let d = 0; const o = ((l * heads + m) * sinks + s) * hd; for (let i = 0; i < hd; i++) d += qv[i] * p.sk[o + i]; sa[s] = d; if (d > max) max = d; }
      M.linear(K.subarray(base + from * hd), this.zero, qv, 0, hd, a, 0, one); if (rows > one) M.linear(K.subarray(base), this.zero, qv, 0, hd, a, one, rows - one);
      const i0 = lo - lo4, i1 = hi - lo4; for (let i = i0; i < i1; i++) if (a[i] > max) max = a[i];
      for (let s = 0; s < sinks; s++) sum += sa[s] = Math.exp(sa[s] - max); for (let i = i0; i < i1; i++) sum += a[i] = Math.exp(a[i] - max);
      for (let i = 0; i < i0; i++) a[i] = 0; for (let i = i1; i < rows; i++) a[i] = 0; for (let i = i0; i < i1; i++) a[i] /= sum;
      for (let s = 0; s < sinks; s++) { const z = sa[s] / sum, o = ((l * heads + m) * sinks + s) * hd; for (let i = 0; i < hd; i++) yv[i] += z * p.sv[o + i]; }
      M.mix(V, base + from * hd, a, 0, yv, hd, one); if (rows > one) M.mix(V, base, a, one, yv, hd, rows - one);
      const vo = base + (n % cap) * hd; let nn = 0, dot = 0; for (let i = 0; i < hd; i++) { const z = V[vo + i]; nn += z * z; dot += yv[i] * z; }
      nn = Math.sqrt(nn) + 1e-6; dot /= nn * nn; for (let i = 0; i < hd; i++) y[m * hd + i] = yv[i] - dot * V[vo + i];
    }
    this.M.linear(p.ow, p.ob, y, 0, dim, t, 0, dim);
    const h = this.h[l]; for (let i = 0; i < dim; i++) h[at + i] += t[i];
    layerNorm(h, at, dim, p.n2w, p.n2b, t);
    this.M.linear(p.gw, p.gb, t, 0, dim, u, 0, 4 * dim);
    for (let i = 0; i < 2 * dim; i++) u[i] = u[i] / (1 + Math.exp(-u[i])) * u[2 * dim + i];
    this.M.linear(p.dw, p.db, u, 0, 2 * dim, t, 0, dim);
    for (let i = 0; i < dim; i++) t[i] += h[at + i];
    return t;
  }
  /** Feed one frame (null = end of input); calls emit(frame) for each finished frame. */
  push(x, emit) {
    if (x) { this._feed(0, x, 0); this._run(0, false, emit); } else this._run(0, true, emit);
  }
  _run(l, end, emit) {
    while (this.done[l] < this.fed[l] && (end || this.done[l] + this.ahead < this.fed[l])) {
      const out = this._finish(l);
      if (l + 1 < this.loops) { this._feed(l + 1, out, 0); this._run(l + 1, false, emit); } else emit(out);
    }
    if (end && l + 1 < this.loops) this._run(l + 1, true, emit);
  }
}

// Radix-2 complex FFT of size 512, used for real transforms of size 1024
const FFT = (() => {
  const M = N / 2, rev = new Uint16Array(M), tc = new Float64Array(M), ts = new Float64Array(M), bits = Math.log2(M);
  for (let i = 0; i < M; i++) { let r = 0; for (let b = 0; b < bits; b++) if (i & (1 << b)) r |= 1 << (bits - 1 - b); rev[i] = r; tc[i] = Math.cos((2 * Math.PI * i) / N); ts[i] = Math.sin((2 * Math.PI * i) / N); }
  const re = new Float64Array(M), im = new Float64Array(M);
  const run = (sign) => {
    for (let len = 2; len <= M; len <<= 1) {
      const h = len >> 1, step = N / len;
      for (let i = 0; i < M; i += len) for (let j = 0; j < h; j++) {
        const c = tc[j * step], s = sign * ts[j * step], a = i + j, b = a + h, xr = re[b] * c - im[b] * s, xi = re[b] * s + im[b] * c;
        re[b] = re[a] - xr; im[b] = im[a] - xi; re[a] += xr; im[a] += xi;
      }
    }
  };
  return {
    forward(x, xr, xi) {
      for (let i = 0; i < M; i++) { const r = rev[i]; re[r] = x[2 * i]; im[r] = x[2 * i + 1]; }
      run(-1);
      for (let k = 0; k <= M; k++) {
        const a = k % M, b = (M - k) % M, er = (re[a] + re[b]) / 2, ei = (im[a] - im[b]) / 2, or = (im[a] + im[b]) / 2, oi = (re[b] - re[a]) / 2;
        const c = k === M ? -1 : tc[k], s = k === M ? 0 : -ts[k];
        xr[k] = er + or * c - oi * s; xi[k] = ei + or * s + oi * c;
      }
    },
    inverse(xr, xi, x) {
      for (let k = 0; k < M; k++) {
        const br = xr[M - k], bi = -(k === 0 ? 0 : xi[M - k]), ai = k === 0 ? 0 : xi[k], er = (xr[k] + br) / 2, ei = (ai + bi) / 2, dr = (xr[k] - br) / 2, di = (ai - bi) / 2;
        const or = dr * tc[k] - di * ts[k], oi = dr * ts[k] + di * tc[k], r = rev[k];
        re[r] = er - oi; im[r] = ei + or;
      }
      run(1);
      for (let i = 0; i < M; i++) { x[2 * i] = re[i] / M; x[2 * i + 1] = im[i] / M; }
    }
  };
})();

// Fixed tables: cepstrum -> log envelope and minimum phase; noise bands -> bins
let TABLES = null;
function tables() {
  if (TABLES) return TABLES;
  const mel = (f) => 2595 * Math.log10(1 + f / 700), top = mel(SAMPLE_RATE / 2), env = new Float32Array(MCEP * ROW), phase = new Float32Array(MCEP * ROW);
  const cep = new Float64Array(N), xr = new Float64Array(BINS), xi = new Float64Array(BINS);
  for (let m = 0; m < MCEP; m++) {
    for (let k = 0; k < BINS; k++) { env[m * ROW + k] = xr[k] = Math.cos((Math.PI * m * mel((k * SAMPLE_RATE) / N)) / top); xi[k] = 0; }
    for (let k = 0; k < BINS; k++) xr[k] = env[m * ROW + k];
    FFT.inverse(xr, xi, cep);
    for (let i = 1; i < N / 2; i++) cep[i] *= 2;
    for (let i = N / 2 + 1; i < N; i++) cep[i] = 0;
    FFT.forward(cep, xr, xi);
    for (let k = 0; k < BINS; k++) phase[m * ROW + k] = -xi[k];
  }
  const edge = [0, 1000, 2000, 4000, 8000, 12000], mid = [0, 1, 2, 3, 4].map((i) => (edge[i] + edge[i + 1]) / 2), band = new Float32Array(BAP * ROW);
  for (let k = 0; k < BINS; k++) {
    const f = (k * SAMPLE_RATE) / N; let sum = 0;
    for (let i = 0; i < BAP; i++) { const up = i ? clamp((f - mid[i - 1]) / (mid[i] - mid[i - 1]), 0, 1) : 1, dn = i < BAP - 1 ? clamp((mid[i + 1] - f) / (mid[i + 1] - mid[i]), 0, 1) : 1; sum += band[i * ROW + k] = Math.min(up, dn); }
    for (let i = 0; i < BAP; i++) band[i * ROW + k] /= Math.max(sum, 1e-8);
  }
  const win = Float64Array.from({ length: N }, (_, i) => 0.5 - 0.5 * Math.cos((2 * Math.PI * i) / N));
  return (TABLES = { env, phase, band, win });
}

/** Turns 88 numbers per frame into sound: a pulse wave with continuous pitch plus noise, shaped by a learned filter. */
class Vocoder {
  constructor(M, w, spk, random) {
    const d = (this.dim = 120), g = (k) => w["voc." + k];
    this.M = M; this.g = g; this.random = random; this.T = M.tables;
    const f1 = M.alloc(16); this.film = M.alloc(960);
    M.linear(g("voc_film.0.weight"), g("voc_film.0.bias"), spk, 0, 128, f1, 0, 16);
    for (let i = 0; i < 16; i++) f1[i] *= sigmoid(f1[i]);
    M.linear(g("voc_film.2.weight"), g("voc_film.2.bias"), f1, 0, 16, this.film, 0, 960);
    this.ctx = M.alloc(5 * FEAT); this.hist = [1, 2, 4, 8].map((q) => new Float32Array((6 * q + 1) * d)); this.pos = 0; this.nf = 0; // frames received
    this.minPhase = g("min_phase_scale")[0];
    this.frames = []; // parameters waiting for the pitch of later frames
    this.phase = 0; this.made = 0; this.ex = new Float64Array(0); this.nz = new Float64Array(0); this.exAt = -PAD;
    this.synth = 0; this.ola = new Float64Array(N); this.olw = new Float64Array(N); this.lf0 = []; this.voi = []; this.base = 0;
    this.x = new Float64Array(N); this.pr = new Float64Array(BINS); this.pi = new Float64Array(BINS); this.zr = new Float64Array(BINS); this.zi = new Float64Array(BINS);
    this.a = M.alloc(d); this.b = M.alloc(240); this.c = M.alloc(d); this.h = M.alloc(d); this.raw = M.alloc(RAW); this.m48 = M.alloc(48); this.E = M.alloc(ROW); this.P = M.alloc(ROW); this.A = M.alloc(ROW); this.mc = M.alloc(MCEP);
  }
  push(o, end, emit) {
    const { ctx } = this;
    if (o) {
      this.lf0.push(o[0]); this.voi.push(o[1]);
      ctx.copyWithin(0, FEAT); const at = 4 * FEAT;
      ctx[at] = (o[0] - 5.2) * 2.5; ctx[at + 1] = o[1];
      for (let i = 0; i < MCEP; i++) ctx[at + 2 + i] = o[2 + i] * 0.25;
      for (let i = 2 + MCEP; i < FEAT; i++) ctx[at + i] = o[i];
      this.pending ??= []; this.pending.push(o.slice(0, 2 + MCEP + BAP)); this.nf++;
      if (this.nf > 1) this._net();
    }
    if (end) { ctx.copyWithin(0, FEAT); ctx.fill(0, 4 * FEAT); this._net(); }
    // Sound source up to the middle of the last known frame, then every filter frame it covers
    const total = this.nf * HOP, ready = end ? total : (this.nf - 1) * HOP + HOP / 2 - 1; this._source(ready, end);
    while (this.frames.length && (end || this.synth * HOP - PAD + N <= ready)) this._frame(emit);
    if (end) { const left = total - (this.synth * HOP - PAD); this._out(left, emit); }
  }
  _net() {
    const { M, g, dim: d, a, b, c, h, film } = this, o = this.pending.shift();
    M.linear(g("stem"), g("stem.0.bias"), this.ctx, 0, 5 * FEAT, a, 0, d);
    layerNorm(a, 0, d, g("stem.1.weight"), g("stem.1.bias"), h);
    [1, 2, 4, 8].forEach((q, i) => {
      const H = this.hist[i], len = 6 * q + 1, p = `blocks.${i}.`, K = g(p + "dwconv.weight"), B = g(p + "dwconv.bias"); H.set(h, (this.pos % len) * d);
      for (let j = 0; j < d; j++) c[j] = B[j];
      for (let t = 0; t < 7; t++) { const at = ((this.pos - (6 - t) * q + len * 8) % len) * d; if (this.pos - (6 - t) * q >= 0) for (let j = 0; j < d; j++) c[j] += K[j * 7 + t] * H[at + j]; }
      layerNorm(c, 0, d, g(p + "norm.weight"), g(p + "norm.bias"), a);
      for (let j = 0, f = i * 2 * d; j < d; j++) a[j] = a[j] * (1 + film[f + j]) + film[f + d + j];
      M.linear(g(p + "pw1.weight"), g(p + "pw1.bias"), a, 0, d, b, 0, 240);
      for (let j = 0; j < 240; j++) b[j] /= 1 + Math.exp(-b[j]);
      M.linear(g(p + "pw2.weight"), g(p + "pw2.bias"), b, 0, 240, c, 0, d);
      for (let j = 0; j < d; j++) h[j] += c[j];
    });
    this.pos++;
    layerNorm(h, 0, d, g("out_norm.weight"), g("out_norm.bias"), a);
    const m = this.m48; M.linear(g("head0.weight"), g("head0.bias"), a, 0, d, m, 0, 48);
    for (let i = 0; i < 48; i++) m[i] *= 0.5 * (1 + erf(m[i] / Math.SQRT2));
    M.linear(g("head.weight"), g("head.bias"), m, 0, 48, this.raw, 0, RAW); this.frames.push([o, this.raw.slice(0, 3 * BINS)]);
  }
  _source(upto, end) { // samples made .. upto
    const need = (end ? upto + PAD + N : upto) - this.exAt, keep = Math.max(0, this.synth * HOP - PAD - this.exAt);
    const ex = new Float64Array(need - keep), nz = new Float64Array(need - keep), had = this.ex.length; ex.set(this.ex.subarray(keep)); nz.set(this.nz.subarray(keep)); this.ex = ex; this.nz = nz; this.exAt += keep;
    const R = 0.98, last = this.nf - 1;
    for (let s = this.made; s < upto; s++) {
      const x = clamp((s + 0.5) / HOP - 0.5, 0, last), i = Math.floor(x), j = Math.min(i + 1, last), f = x - i, L = this.lf0, v = this.voi[i] * (1 - f) + this.voi[j] * f, f0 = Math.exp(L[i] * (1 - f) + L[j] * f);
      this.phase += f0 / SAMPLE_RATE; this.phase -= Math.floor(this.phase);
      const th = 2 * Math.PI * this.phase, k = Math.max(1, (0.45 * SAMPLE_RATE) / f0), K = Math.floor(k), rk = Math.pow(R, K), ct = Math.cos(th), c1 = Math.cos((K + 1) * th);
      const y = (R * ct - R * R - rk * R * c1 + rk * R * R * Math.cos(K * th)) / (1 - 2 * R * ct + R * R) + (k - K) * rk * R * c1;
      this.ex[s - this.exAt] = (y / Math.sqrt((0.5 * R * R * (1 - rk * rk)) / (1 - R * R) + 1e-8)) * v; this.nz[s - this.exAt] = this.random();
    }
    this.made = upto;
  }
  _frame(emit) {
    const { T, x, pr, pi, zr, zi } = this, [o, raw] = this.frames.shift(), at = this.synth * HOP - PAD - this.exAt, win = T.win;
    for (let i = 0; i < N; i++) x[i] = (at + i < 0 ? 0 : this.ex[at + i] || 0) * win[i]; FFT.forward(x, pr, pi);
    for (let i = 0; i < N; i++) x[i] = (at + i < 0 ? 0 : this.nz[at + i] || 0) * win[i]; FFT.forward(x, zr, zi);
    const gate = sigmoid((o[2] + 9) * 1.5), v = o[1], { M, E, P, A, mc } = this; E.fill(0); P.fill(0); A.fill(0);
    mc.set(o.subarray(2, 2 + MCEP)); M.mix(T.env, 0, mc, 0, E, ROW, MCEP); M.mix(T.phase, 0, mc, 0, P, ROW, MCEP);
    for (let m = 0; m < BAP; m++) { const c = o[2 + MCEP + m], b = m * ROW; for (let k = 0; k < BINS; k++) A[k] += c * T.band[b + k]; }
    for (let k = 0; k < BINS; k++) {
      const e = clamp(E[k], -12, 6), gh = gate * Math.exp(e + clamp(raw[k], -5, 4)), an = raw[BINS + k] + P[k] * this.minPhase, c = gh * Math.cos(an), s = gh * Math.sin(an);
      const gn = gate * (1 - v * (1 - clamp(A[k], 0.03, 1))) * Math.exp(e + clamp(raw[2 * BINS + k], -5, 4)), r = pr[k] * c - pi[k] * s + zr[k] * gn; pi[k] = pr[k] * s + pi[k] * c + zi[k] * gn; pr[k] = r;
    }
    FFT.inverse(pr, pi, x);
    for (let i = 0; i < N; i++) { this.ola[i] += x[i] * win[i]; this.olw[i] += win[i] * win[i]; }
    this.synth++; this._out(HOP, emit);
  }
  _out(n, emit) { // the first n samples of the overlap buffer are final
    const from = (this.synth - (n === HOP ? 1 : 0)) * HOP - PAD, out = new Float32Array(n);
    for (let i = 0; i < n; i++) out[i] = clamp(this.ola[i] / Math.max(this.olw[i], 1e-3), -0.99, 0.99);
    this.ola.copyWithin(0, n); this.ola.fill(0, N - n); this.olw.copyWithin(0, n); this.olw.fill(0, N - n);
    const skip = Math.max(0, -from); if (skip < n) emit(skip ? out.subarray(skip) : out);
  }
}
function erf(x) { // Abramowitz-Stegun 7.1.26, error < 1.5e-7
  const s = x < 0 ? -1 : 1, t = 1 / (1 + 0.3275911 * Math.abs(x)); return s * (1 - ((((1.061405429 * t - 1.453152027) * t + 1.421413741) * t - 0.284496736) * t + 0.254829592) * t * Math.exp(-x * x));
}

/** Standard normal numbers from a small seeded generator, so that the same text gives the same file. */
export function gaussian(seed = 1) {
  let a = seed >>> 0, spare = null;
  const u = () => { a = (a + 0x6d2b79f5) | 0; let t = Math.imul(a ^ (a >>> 15), 1 | a); t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t; return ((t ^ (t >>> 14)) >>> 0) / 4294967296; };
  return () => { if (spare !== null) { const s = spare; spare = null; return s; } const r = Math.sqrt(-2 * Math.log(1 - u())), t = 2 * Math.PI * u(); spare = r * Math.sin(t); return r * Math.cos(t); };
}

export class Engine {
  constructor(buffer, { simd = true } = {}) {
    const { config, w } = readModel(buffer), T = tables(); this.config = config;
    // Shapes the kernels like: tap-first convolution, row and column counts in multiples of four
    const s = w["voc.stem.0.weight"], stem = new Float32Array(s.length), din = w["pred.dec_in.weight"], wide = new Float32Array(96 * 104), pad = (k, n) => { const a = new Float32Array(n); a.set(w[k]); w[k] = a; };
    for (let o = 0; o < 120; o++) for (let i = 0; i < FEAT; i++) for (let t = 0; t < 5; t++) stem[o * 5 * FEAT + t * FEAT + i] = s[(o * FEAT + i) * 5 + t];
    for (let r = 0; r < 96; r++) wide.set(din.subarray(r * 102, r * 102 + 102), r * 104);
    w["voc.stem"] = stem; delete w["voc.stem.0.weight"]; w["pred.dec_in.weight"] = wide; pad("voc.head.weight", RAW * 48); pad("voc.head.bias", RAW);
    const size = Object.values(w).reduce((a, x) => a + x.length + 4, 0) + (2 * MCEP + BAP) * ROW, M = (this.M = new Memory(size + 600000, simd)); this.w = {};
    for (const k in w) this.w[k] = M.store(w[k]); M.tables = { env: M.store(T.env), phase: M.store(T.phase), band: M.store(T.band), win: T.win }; this.work = M.top;
  }
  /** Frames (12.5 ms) per phoneme and the encoder output. pauses: Map(position -> ms). speed 1 = as trained. */
  encode(ids, voice, pauses = new Map(), speed = 1) {
    const { w, M } = this; M.top = this.work; const D = 96, vt = w["pred.voice_table"].subarray(voice * 224, voice * 224 + 96), emb = w["pred.emb.weight"], enc = [], block = new LoopedBlock(M, w, "pred.encoder.", D, 60, 2, null);
    const x = M.alloc(D), t = M.alloc(32), one = M.alloc(1), emit = (f) => enc.push(f.slice(0, D));
    for (const id of ids) { for (let i = 0; i < D; i++) x[i] = emb[id * D + i] + vt[i]; block.push(x, emit); }
    block.push(null, emit);
    const durs = enc.map((e, i) => {
      if (pauses.has(i)) return Math.max(1, Math.round(pauses.get(i) / 12.5));
      x.set(e); M.linear(w["pred.dur_head.0.weight"], w["pred.dur_head.0.bias"], x, 0, D, t, 0, 32); for (let k = 0; k < 32; k++) t[k] *= sigmoid(t[k]);
      linear(w["pred.dur_head.2.weight"], w["pred.dur_head.2.bias"], t, 0, 32, one, 0, 1); return Math.max(1, roundEven(Math.exp(clamp(one[0], 0, 4.5)) / speed));
    });
    return { enc, durs };
  }
  /** Calls emit(Float32Array) with consecutive pieces of audio. Return false from emit to stop. */
  synthesize(ids, voice, { pauses, speed = 1, random = gaussian(), durs: fixed } = {}, emit) {
    const { w, M } = this, D = 96, spk = w["pred.voice_table"].subarray(voice * 224 + 96, voice * 224 + 224), { enc, durs: own } = this.encode(ids, voice, pauses, speed), durs = fixed || own;
    M.top = this.work; const bias = M.alloc(D), f1 = M.alloc(16), film = M.alloc(8 * D); M.linear(w["pred.dec_spk_proj.weight"], w["pred.dec_spk_proj.bias"], spk, 0, 128, bias, 0, D);
    M.linear(w["pred.dec_film.0.weight"], w["pred.dec_film.0.bias"], spk, 0, 128, f1, 0, 16); for (let i = 0; i < 16; i++) f1[i] *= sigmoid(f1[i]); M.linear(w["pred.dec_film.2.weight"], w["pred.dec_film.2.bias"], f1, 0, 16, film, 0, 8 * D);
    const dec = new LoopedBlock(M, w, "pred.decoder.", D, 122, 4, film), voc = new Vocoder(M, w, spk, random), o = M.alloc(FEAT), ms = w["pred.mcep_std"], mm = w["pred.mcep_mean"], fs = w["pred.lf0_std"][0], fm = w["pred.lf0_mean"][0];
    let go = true; const out = (a) => { if (go && emit(a) === false) go = false; };
    const frame = (h) => {
      M.linear(w["pred.out_head.weight"], w["pred.out_head.bias"], h, 0, D, o, 0, FEAT); o[0] = clamp(o[0] * fs + fm, 3.85, 6.2); o[1] = sigmoid(o[1]);
      for (let i = 0; i < MCEP; i++) o[2 + i] = o[2 + i] * ms[i] + mm[i]; for (let i = 2 + MCEP; i < 2 + MCEP + BAP; i++) o[i] = 0.03 + 0.97 * sigmoid(o[i]);
      this.trace?.push(o.slice()); voc.push(o, false, out);
    };
    const x = M.alloc(D + 8), y = M.alloc(D); let t = 0;
    for (let p = 0; p < durs.length && go; p++) for (let j = 0, d = durs[p]; j < d && go; j++, t++) {
      const f = d > 1 ? j / (d - 1) : 0.5; x.set(enc[p]); x[D] = f; x[D + 1] = f * f; x[D + 2] = Math.min(j, 10) / 10; x[D + 3] = Math.min(d - 1 - j, 10) / 10; x[D + 4] = Math.log(d); x[D + 5] = Math.tanh(t / 300);
      M.linear(w["pred.dec_in.weight"], w["pred.dec_in.bias"], x, 0, D + 8, y, 0, D); for (let i = 0; i < D; i++) y[i] += bias[i]; dec.push(y, frame);
    }
    if (go) { dec.push(null, frame); voc.push(null, true, out); }
    return { durs, frames: t };
  }
}
const roundEven = (x) => { const r = Math.round(x); return Math.abs(x % 1) === 0.5 && r % 2 ? r - 1 : r; };
