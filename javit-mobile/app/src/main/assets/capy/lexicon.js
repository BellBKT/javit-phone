// Compact dictionary: sorted, front-coded keys in blocks of 16, searched in place (nothing is unpacked into objects),
// and the small letter-to-sound network that reads words the dictionary does not have.
// SPDX-License-Identifier: Apache-2.0
import { readModel, Memory, layerNorm } from "./engine.js";

export class PackedDict {
  constructor(bytes, meta) {
    this.bytes = bytes; this.data = bytes.subarray(meta.blocks * 4); this.index = new Uint32Array(bytes.slice(0, meta.blocks * 4).buffer);
    this.code = new Map([...meta.keys].map((c, i) => [c, i])); this.values = meta.values && [...meta.values];
  }
  encode(word) { const out = new Uint8Array(word.length); for (let i = 0; i < word.length; i++) { const c = this.code.get(word[i]); if (c === undefined) return null; out[i] = c; } return out; }
  /** Last block whose first key <= w */
  _block(w) {
    const { index, data } = this; let lo = 0, hi = index.length - 1;
    while (lo < hi) {
      const mid = (lo + hi + 1) >> 1, p = index[mid], n = data[p + 1]; let c = 0;
      for (let i = 0; i < n && i < w.length && !c; i++) c = data[p + 3 + i] - w[i];
      if (!c) c = n - w.length; if (c <= 0) lo = mid; else hi = mid - 1;
    }
    return lo;
  }
  _find(w) { // [start, length] of the value, or null
    const { data, index } = this, b = this._block(w), end = b + 1 < index.length ? index[b + 1] : data.length; let match = 0;
    for (let p = index[b]; p < end;) {
      const shared = data[p], n = data[p + 1], v = data[p + 2], at = p + 3; p = at + n + v;
      if (shared > match) continue;   // still differs at the same place as an earlier, smaller key
      if (shared < match) return null; // passed the place where the key would be
      let i = 0; while (i < n && match < w.length && data[at + i] === w[match]) { i++; match++; }
      if (i === n) { if (match === w.length) return [at + n, v]; continue; }
      if (match === w.length || data[at + i] > w[match]) return null;
    }
    return null;
  }
  raw(word) { const w = this.encode(word), r = w && w.length ? this._find(w) : null; return r && this.data.subarray(r[0], r[0] + r[1]); }
  has(word) { return this.raw(word) !== null; }
  /** Value as text; "" = listed, but pronounced by the letter-to-sound network */
  get(word) { const r = this.raw(word); return r && Array.from(r, (c) => this.values[c]).join(""); }
}

/** Letters in, sounds out: a 5-block convolutional network with CTC output. */
export class LetterReader {
  constructor(buffer, meta) {
    const { w } = readModel(buffer), D = meta.dim, size = Object.values(w).reduce((a, x) => a + x.length + 4, 0), M = new Memory(size + 60 * D); Object.assign(this, meta, { M, w: {} });
    for (const k in w) this.w[k] = M.store(w[k]);
    this.a = M.alloc(D); this.u = M.alloc(2 * D); this.o = M.alloc(D); this.y = M.alloc(w["o.bias"].length);
    this.code = new Map([...meta.letters].map((c, i) => [c, i + 1])); this.sounds = [...meta.sounds];
  }
  read(word) {
    const { w, M, a, u, o, y, dim: D, dilations, up } = this, ids = [...word].map((c) => this.code.get(c)).filter(Boolean), T = ids.length, S = this.sounds.length + 1; if (!T) return "";
    let h = new Float32Array(T * D); ids.forEach((c, t) => h.set(w["e.weight"].subarray(c * D, c * D + D), t * D));
    const norm = (p) => layerNorm(a, 0, D, w[p + "weight"], w[p + "bias"], a);
    dilations.forEach((q, b) => {
      const K = w[`b.${b}.c.weight`], B = w[`b.${b}.c.bias`], next = h.slice(), p = `b.${b}.`;
      for (let t = 0; t < T; t++) {
        a.set(B); for (let k = 0; k < 5; k++) { const s = t + (k - 2) * q; if (s >= 0 && s < T) for (let i = 0; i < D; i++) a[i] += K[i * 5 + k] * h[s * D + i]; }
        norm(p + "n."); M.linear(w[p + "a.weight"], w[p + "a.bias"], a, 0, D, u, 0, 2 * D); for (let i = 0; i < 2 * D; i++) u[i] /= 1 + Math.exp(-u[i]);
        M.linear(w[p + "b.weight"], w[p + "b.bias"], u, 0, 2 * D, o, 0, D); for (let i = 0; i < D; i++) next[t * D + i] += o[i];
      }
      h = next;
    });
    let out = "", last = 0;
    for (let t = 0; t < T; t++) {
      a.set(h.subarray(t * D, t * D + D)); norm("n."); M.linear(w["o.weight"], w["o.bias"], a, 0, D, y, 0, up * S);
      for (let k = 0; k < up; k++) { let best = 0; for (let c = 1; c < S; c++) if (y[k * S + c] > y[k * S + best]) best = c; if (best && best !== last) out += this.sounds[best - 1]; last = best; }
    }
    return out;
  }
}
