// English words -> phonemes. Condensed from misaki-js 0.2.0 (Crealika) / misaki (hexgrad), both Apache-2.0: same
// lexicon rules, endings, stress and function words. Changed: letters-only input, packed data, a pruned tagger,
// and a small letter-to-sound network in place of BART.
// SPDX-License-Identifier: Apache-2.0
const P1 = "ˈ", P2 = "ˌ", VOWELS = new Set("AIOQWYaiuæɑɒɔəɛɜɪʊʌᵻ"), CONS = new Set("bdfhjklmnpstvwzðŋɡɹɾʃʒʤʧθ"), TAUS = new Set("AIOWYiuæɑəɛɪɹʊʌ"), DIPH = new Set("AIOQWYʤʧ");
const low = (s) => s.toLowerCase(), upp = (s) => s.toUpperCase(), cap = (s) => (s ? upp(s[0]) + low(s.slice(1)) : s), alpha = (s) => /^\p{L}+$/u.test(s);
const parent = (t) => (t == null ? t : t.startsWith("VB") ? "VERB" : t.startsWith("NN") ? "NOUN" : /^(ADV|RB)/.test(t) ? "ADV" : /^(ADJ|JJ)/.test(t) ? "ADJ" : t);

export function applyStress(ps, stress) {
  const stressed = ps.includes(P1) || ps.includes(P2), move = (p) => {
    const c = [...p], pos = c.map((x, i) => { if (x !== P1 && x !== P2) return i; const j = c.findIndex((v, k) => k >= i && VOWELS.has(v)); return j < 0 ? i : j - 0.5; });
    return c.map((x, i) => [pos[i], x]).sort((a, b) => a[0] - b[0] || (a[1] < b[1] ? -1 : 1)).map((x) => x[1]).join("");
  }, vowel = () => [...ps].some((c) => VOWELS.has(c));
  if (stress == null) return ps;
  if (stress < -1) return ps.replaceAll(P1, "").replaceAll(P2, "");
  if (stress === -1 || ((stress === 0 || stress === -0.5) && ps.includes(P1))) return ps.replaceAll(P2, "").replaceAll(P1, P2);
  if (stress >= 0 && stress <= 1 && !stressed) return vowel() ? move(P2 + ps) : ps;
  if (stress >= 1 && !ps.includes(P1) && ps.includes(P2)) return ps.replaceAll(P2, P1);
  if (stress > 1 && !stressed) return vowel() ? move(P1 + ps) : ps;
  return ps;
}

const plural = (p) => ("ptkfθ".includes(p.at(-1)) ? "s" : "szʃʒʧʤ".includes(p.at(-1)) ? "ᵻz" : "z");

class Lexicon {
  constructor(dict, guess) { this.dict = dict; this.guess = guess; this.cache = new Map(); }
  /** {gold, ps: string | {TAG: string}} or null. An empty entry is a common word that the network reads correctly. A lower-case entry also answers for its capitalised form and the reverse. */
  entry(word) {
    if (this.cache.has(word)) return this.cache.get(word);
    let v = this.dict.get(word); if (v == null && word.length > 1) v = word === low(word) ? this.dict.get(cap(word)) : word === cap(word) ? this.dict.get(low(word)) : null;
    let r = null; if (v === "") r = { gold: true, ps: this.guess(word) }; else if (v != null) { const gold = v[0] !== "~"; if (!gold) v = v.slice(1); r = { gold, ps: v.includes("=") ? Object.fromEntries(v.split("|").map((x) => x.split("="))) : v }; }
    if (this.cache.size > 2000) this.cache.clear(); this.cache.set(word, r); return r;
  }
  has(word) { return this.entry(word) !== null; }
  gold(word) { const e = this.entry(word); return e && e.gold ? e.ps : null; }
  spell(word) {
    let s = ""; for (const c of word) if (alpha(c)) { const p = this.gold(upp(c)); if (p == null) return null; s += p; }
    s = applyStress(s, 0); const i = s.lastIndexOf(P2); return i < 0 ? s : s.slice(0, i) + P1 + s.slice(i + 1);
  }
  special(word, tag, stress, ctx) {
    const t = tag ?? "", l = low(word);
    if (word === "IT") return this.spell(word);
    if (l === "a" && word.length === 1) return tag === "DT" ? "ɐ" : "ˈA";
    if (/^(am|Am|AM)$/.test(word)) return t.startsWith("NN") ? this.spell(word) : ctx.vowel == null || word !== "am" || stress > 0 ? this.gold("am") : "ɐm";
    if (/^(an|An|AN)$/.test(word)) return word === "AN" && t.startsWith("NN") ? this.spell(word) : "ɐn";
    if (word === "I" && tag === "PRP") return P2 + "I";
    if (/^(by|By|BY)$/.test(word) && parent(tag) === "ADV") return "bˈI";
    if (/^(to|To)$/.test(word) || (word === "TO" && /^(TO|IN)$/.test(t))) return ctx.vowel == null ? this.gold("to") : ctx.vowel ? "tʊ" : "tə";
    if (/^(in|In)$/.test(word) || (word === "IN" && tag !== "NNP")) return (ctx.vowel == null || tag !== "IN" ? P1 : "") + "ɪn";
    if (/^(the|The)$/.test(word) || (word === "THE" && tag === "DT")) return ctx.vowel === true ? "ði" : "ðə";
    if (tag === "IN" && l === "vs") return this.look("versus", null, null, ctx);
    if (/^(used|Used|USED)$/.test(word)) { const u = this.gold("used"); return /^(VBD|JJ)$/.test(t) && ctx.to ? u.VBD : u.DEFAULT; }
    return null;
  }
  known(word) { return this.has(word) || (alpha(word) && /^[-'A-Za-z]*$/.test(word) && (word.length === 1 || (word === upp(word) && this.gold(low(word)) != null) || word.slice(1) === upp(word.slice(1)))); }
  look(word, tag, stress, ctx) {
    let nnp = null; if (word === upp(word) && this.gold(word) == null) { word = low(word); nnp = tag === "NNP"; }
    const e = this.entry(word); let ps = e && (e.gold || !nnp) ? e.ps : null;
    if (ps && typeof ps === "object") { if (ctx && ctx.vowel == null && ps.None) tag = "None"; else if (!(tag in ps)) tag = parent(tag); ps = (tag in ps ? ps[tag] : ps.DEFAULT) || null; } // an empty reading: spelled, as in "the US"
    if (ps == null || (nnp && !ps.includes(P1))) { const s = this.spell(word); if (s != null) return s; ps = null; }
    return ps == null ? null : applyStress(ps, stress);
  }
  ending(word, tag, stress, ctx) {
    const k = (n, add = "") => { const s = word.slice(0, -n) + add; return this.known(s) ? s : null; }, L = word.length; let st, p;
    if (L > 2 && word.endsWith("s") && (st = (!word.endsWith("ss") && k(1)) || ((word.endsWith("'s") || (L > 4 && /es$/.test(word) && !/ies$/.test(word))) && k(2)) || (L > 4 && /ies$/.test(word) && k(3, "y"))) && (p = this.look(st, tag, stress, ctx)))
      return p + plural(p);
    if (L > 3 && word.endsWith("d") && (st = (!word.endsWith("dd") && k(1)) || (L > 4 && /ed$/.test(word) && !/eed$/.test(word) && k(2))) && (p = this.look(st, tag, stress, ctx))) {
      const z = p.at(-1); return "pkfθʃsʧ".includes(z) ? p + "t" : z === "d" ? p + "ᵻd" : z !== "t" ? p + "d" : p.length < 2 ? p + "ɪd" : TAUS.has(p.at(-2)) ? p.slice(0, -1) + "ɾᵻd" : p + "ᵻd";
    }
    if (L > 4 && word.endsWith("ing") && (st = (L > 5 && k(3)) || k(3, "e") || (L > 5 && /([bcdgklmnprstvxz])\1ing$|cking$/.test(word) && k(4))) && (p = this.look(st, tag, stress ?? 0.5, ctx)))
      return p.length > 1 && p.at(-1) === "t" && TAUS.has(p.at(-2)) ? p.slice(0, -1) + "ɾɪŋ" : p + "ɪŋ";
    return null;
  }
  word(word, tag, ctx) {
    word = word.replace(/[‘’]/g, "'"); let stress = word === low(word) ? null : word === upp(word) ? 2 : 0.5; const wl = low(word), sp = this.special(word, tag, stress, ctx); if (sp != null) return sp;
    if (word.length > 1 && alpha(word.replaceAll("'", "")) && word !== wl && (tag !== "NNP" || word.length > 7) && !this.has(word) && (word === upp(word) || word.slice(1) === low(word.slice(1))) && (this.has(wl) || this.ending(wl, tag, stress, ctx))) word = wl;
    if (this.known(word)) return this.look(word, tag, stress, ctx);
    if (word.endsWith("s'") && this.known(word.slice(0, -2) + "'s")) return this.look(word.slice(0, -2) + "'s", tag, stress, ctx);
    if (word.endsWith("'") && this.known(word.slice(0, -1))) return this.look(word.slice(0, -1), tag, stress, ctx);
    return this.ending(word, tag, stress, ctx);
  }
}

// Averaged-perceptron part-of-speech tagger; only needed for words such as "read" and "the".
function tagger(weights, { tags, tagdict, unit }) {
  const known = new Map(Object.entries(tagdict).flatMap(([t, ws]) => ws.split(" ").map((w) => [w, t]))), punct = new Set([".", ",", ":", "``", "''", "-LRB-", "-RRB-", "HYPH", "NFP", "$", "#"].map((t) => tags.indexOf(t)));
  const shape = (w) => { let o = ""; for (const c of w) { const s = c !== low(c) ? "X" : c !== upp(c) ? "x" : c; if (!(o.length > 2 && o.endsWith(s + s + s))) o += s; } return o; };
  return (words) => {
    let a = "-START-", b = "-START2-"; const W = ["-START-", "-START2-", ...words, "-END-", "-END2-"];
    return words.map((w, i) => {
      let t = known.get(w);
      if (!t) {
        const n = low(w), sh = shape(w), p = low(W[i + 1]), x = low(W[i + 3]), S = new Float64Array(tags.length);
        for (const f of ["b", `w ${n}`, `s3 ${n.slice(-3)}`, `s2 ${n.slice(-2)}`, `sh ${sh}`, `t1 ${a}`, `t12 ${a} ${b}`, `w1 ${p}`, `n1 ${x}`, `n1sh ${shape(W[i + 3])}`]) { const r = weights.raw(f); if (r) for (let k = 0; k < r.length; k += 2) S[r[k]] += ((r[k + 1] << 24) >> 24) * unit; }
        let best = -1; for (let k = 0; k < S.length; k++) if (!(punct.has(k) && /\p{L}/u.test(w)) && (best < 0 || S[k] >= S[best])) best = k; t = tags[best];
      }
      b = a; a = t; return t;
    });
  };
}

const SUB = /^['‘’]+|\p{Lu}(?=\p{Lu}\p{Ll})|[-_]+|['‘’]{2,}|\p{L}*?(?:['‘’]\p{L})*?\p{Ll}(?=\p{Lu})|\p{L}+(?:['‘’]\p{L})*|[^-_\p{L}'‘’\d]|['‘’]+$/gu, JUNK = /^['\-_‘’]*$/;
/** createEnglish(parts)(span) -> phonemes. A span holds letters, spaces, apostrophes and hyphens only. */
export function createEnglish({ dict, weights, tags, reader }) {
  const guess = (w) => reader.read(low(w).replace(/[^a-z']/g, "")), lex = new Lexicon(dict, guess), tag = tagger(weights, tags);
  const fallback = (w) => { const m = /^(.*[a-z])'s$/i.exec(w), p = guess(m ? m[1] : w); return p ? (m ? p + plural(p) : p) : lex.spell(w) || ""; };
  return function read(span) {
    // spaCy-like tokens: hyphens and contractions are separate for the tagger, glued again for the lexicon
    const toks = []; for (const w of span.trim().split(/\s+/)) { const parts = w.split(/(?<=[A-Za-z])(-)(?=[A-Za-z])/).flatMap((p) => /^cannot$/i.test(p) ? [p.slice(0, 3), p.slice(3)] : p.split(/(?<=[A-Za-z])(n't|'s|'re|'ve|'ll|'d|'m)$/i).filter(Boolean)); parts.forEach((p, i) => toks.push({ t: p, end: i === parts.length - 1 })); }
    const T = tag(toks.map((x) => x.t)), words = []; let open = false;
    toks.forEach((x, i) => { const subs = x.t.match(SUB) ?? []; subs.forEach((s, j) => { const k = { t: s, tag: T[i], ph: T[i] === ":" && s === "-" ? "—" : null }; if (open) words.at(-1).push(k); else words.push([k]); open = !(x.end && j === subs.length - 1); }); });
    let ctx = { vowel: null, to: false }; const next = (ph, w, t) => { let v = ctx.vowel; for (const c of ph || "") if (VOWELS.has(c) || CONS.has(c) || c === "—") { v = c === "—" ? null : VOWELS.has(c); break; } ctx = { vowel: v, to: /^(to|To)$/.test(w) || (w === "TO" && /^(TO|IN)$/.test(t)) }; };
    for (let i = words.length - 1; i >= 0; i--) {
      const w = words[i];
      if (w.length === 1) { const k = w[0]; k.ph ??= lex.word(k.t, k.tag, ctx) ?? fallback(k.t); next(k.ph, k.t, k.tag); continue; }
      let l = 0, r = w.length, whole = false; const big = (p) => p.reduce((a, b) => (size(b.t) > size(a.t) ? b : a)).tag;
      while (l < r) {
        const part = w.slice(l, r), text = part.map((x) => x.t).join(""), t = big(part), ph = part.some((x) => x.ph != null) ? null : lex.word(text, t, ctx);
        if (ph != null) { w[l].ph = ph; for (const x of w.slice(l + 1, r)) x.ph = ""; next(ph, text, t); r = l; l = 0; } else if (l + 1 < r) l++;
        else { r--; if (w[r].ph == null) { if (JUNK.test(w[r].t)) w[r].ph = ""; else { whole = true; break; } } l = 0; }
      }
      if (whole) { const text = w.map((x) => x.t).join(""); w.forEach((x, k) => { x.ph = k ? "" : fallback(text); }); } else soften(w);
    }
    return words.map((w) => w.map((x) => x.ph ?? "").join("")).join(" ").replaceAll("ɾ", "T").replaceAll("ʔ", "t").replace(/\s+/g, " ").trim();
  };
}
const size = (t) => [...t].reduce((a, c) => a + (c === low(c) ? 1 : 2), 0);
function soften(w) { // compounds keep the main stress of about half of their parts
  let k = w.map((x, i) => [x.ph?.includes(P1) ? 1 : 0, [...(x.ph || "")].reduce((a, c) => a + (DIPH.has(c) ? 2 : 1), 0), i]).filter((x) => w[x[2]].ph);
  if (k.length === 2 && w[k[0][2]].t.length === 1) { const x = w[k[1][2]]; x.ph = applyStress(x.ph, -0.5); return; }
  if (k.length < 2 || k.reduce((a, x) => a + x[0], 0) <= Math.floor((k.length + 1) / 2)) return;
  k = k.sort((a, b) => a[0] - b[0] || a[1] - b[1] || a[2] - b[2]).slice(0, Math.floor(k.length / 2)); for (const [, , i] of k) w[i].ph = applyStress(w[i].ph, -0.5);
}
