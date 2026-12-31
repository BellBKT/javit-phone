// Where to breathe and for how long. All breaks of a sentence are chosen together by dynamic programming over a small
// logistic model learned from the teacher's pauses. Input is phonemes only, plus the places where the writer typed a space.
// SPDX-License-Identifier: Apache-2.0
const VOW = new Set("aeiouɔɛɯɤæʌɑɪʊəɜɐIAOWYᵊɚ"), TONE = /[→↘↑↓↗]/;
const syllables = (w) => { let n = 0; const c = [...w]; c.forEach((x, i) => { if (VOW.has(x) && !(i && VOW.has(c[i - 1]))) n++; }); return Math.max(1, n); };
const clamp = (x, a, b) => Math.min(b, Math.max(a, x));

/** words: phoneme words; gaps[i]: "", "space" (typed) "tie" (never a pause) or "stop" (comma or dash) between word i and i+1. Returns Map(gap -> ms). */
export function planPauses(words, gaps, m) {
  const n = gaps.length, out = new Map(); if (!n) return out; m.topset ??= new Set(m.top);
  const Y = words.map(syllables), c = [0]; for (const y of Y) c.push(c.at(-1) + y); const total = c.at(-1);
  const feats = (j, l, r) => {
    const a = words[j], b = words[j + 1], f = [`l${Math.min(l, 24) >> 1}`, `r${Math.min(r, 24) >> 1}`, `lang${+TONE.test(a)}${+TONE.test(b)}`, "end" + [...a].at(-1), `la${Math.min(Y[j], 4)}`, `lb${Math.min(Y[j + 1], 4)}`]; if (gaps[j] === "space") f.push("sp");
    for (const [k, i] of [["a", j], ["b", j + 1], ["p", j - 1], ["q", j + 2]]) if (words[i] && m.topset.has(words[i])) f.push(`${k}=${words[i]}`); return f;
  }, sum = (w, f) => f.reduce((s, k) => s + (w[k] || 0), 0);
  const best = new Array(n + 1).fill(-1e9), from = new Array(n + 1).fill(0); best[0] = 0; let end = [-1e9, 0];
  for (let i = 0; i <= n; i++) {
    let s = best[i];
    for (let j = i; j < n; j++) {
      const z = m.bias + m.b + sum(m.w, feats(j, c[j + 1] - c[i], total - c[j + 1])); let yes = -Math.log1p(Math.exp(-z)), no = -Math.log1p(Math.exp(z));
      if (gaps[j] === "stop") { yes = 0; no = -1e6; } else if (gaps[j] === "tie" || total - c[j + 1] <= 2 || c[j + 1] - c[i] < 2) { yes = -1e6; no = 0; }
      if (s + yes > best[j + 1]) { best[j + 1] = s + yes; from[j + 1] = i; } s += no;
    }
    if (s > end[0]) end = [s, i];
  }
  const cut = []; for (let i = end[1]; i > 0; i = from[i]) cut.unshift(i - 1);
  cut.forEach((j, q) => {
    const l = c[j + 1] - (q ? c[cut[q - 1] + 1] : 0), r = (q + 1 < cut.length ? c[cut[q + 1] + 1] : total) - c[j + 1], z = m.b + sum(m.w, feats(j, l, total - c[j + 1]));
    const e = m.lb + (m.lw.z || 0) * clamp(z, -3, 3) + sum(m.lw, feats(j, l, r).filter((k) => k.slice(0, 2) !== "p=" && k.slice(0, 2) !== "q="));
    out.set(j, clamp(Math.exp(m.mu + (e - m.mu) * m.st), 150, 550));
  });
  return out;
}
