// Capy Nano TTS v0.3: Thai + English text to speech in plain JavaScript (browser and Node.js 18+), no dependencies.
//   const tts = await CapyTTS.load(new URL("./", import.meta.url));
//   const audio = tts.speak("สวัสดีค่ะ ยินดีต้อนรับสู่ Bangkok", { voice: "female" });   // Float32Array, 24 kHz
//   tts.stream(text, { voice: "male" }, (samples) => play(samples));                      // pieces as they are ready
// SPDX-License-Identifier: Apache-2.0
import { Engine, SAMPLE_RATE, gaussian } from "./engine.js";
import { PackedDict, LetterReader } from "./lexicon.js";
import { normalize, prepare } from "./normalize.js";
import { ThaiReader } from "./thai.js";
import { createEnglish } from "./english.js";
import { englishNumbers } from "./numbers-en.js";
import { planPauses } from "./pauses.js";
export { SAMPLE_RATE };
export const VOICES = ["female", "male"];

const ENGLISH = /[A-Za-z]+(?:[ '’\-][A-Za-z]+)*/g, THAI = /[\u0E01-\u0E4E]/, NUMBER = /^(ศูนย์|หนึ่ง|เอ็ด|สอง|ยี่|สาม|สี่|ห้า|หก|เจ็ด|แปด|เก้า|สิบ|ร้อย|พัน|หมื่น|แสน|ล้าน|จุด)+$/;
const TONE = /[→↘↑↓↗]/, LETTERS = /^(เอฟ|เอช|เอ็ม|เอ็น|เอ็กซ์|เอส|เอ|บี|ซี|ดี|อี|จี|ไอ|เจ|เค|แอล|โอ|พี|คิว|อาร์|ที|ยู|วี|ดับเบิลยู|วาย|แซด)+$/;
const DIGITS = /^(ศูนย์|หนึ่ง|สอง|สาม|สี่|ห้า|หก|เจ็ด|แปด|เก้า){3,}$/;
// "password abC-12", "รหัสผ่านคือ x9k": the value is spelled out
const CODE = /(?:\b(?:password|pass\s*code|passcode|(?:verification|activation|security|product|coupon|promo|access)\s*code|OTP|PIN|code)\b|รหัสผ่าน|รหัส(?:\s*(?:OTP|PIN|ยืนยัน|ตรวจสอบ|เปิดใช้งาน|สินค้า|ส่วนลด))?(?:\s*ของ(?:คุณ|ท่าน|ลูกค้า)(?=\s*(?:คือ|เป็น|[:：=])))?)\s*(?:คือ|เป็น|:|：|=|is)?\s*["“'‘]?([A-Za-z0-9][A-Za-z0-9@._\-!#$%&*+]{1,31})/giu;
const NOT_CODE = new Set("please is are was not wrong incorrect expired reset change forgot required correct your the".split(" "));
const THAI_ABBR = /(?:^|[^ก-๙.])(?:[ก-ฮ][ะ-์]*[ก-ฮ]{0,3}\.){1,4}$/, EN_ABBR = /\b(?:mr|mrs|ms|dr|prof|st|vs|etc|no|jr|sr|inc|ltd|co|e\.g|i\.e)\.$/i;

export function splitSentences(text) {
  const out = [];
  for (const line of text.replace(/\r/g, "").split(/\n+/)) {
    let from = 0;
    for (const m of line.matchAll(/[.!?…。！？]+["”')\]]*(?=\s|$)|[!?…。！？]+(?=[\u0E01-\u0E4E])/g)) {
      const end = m.index + m[0].length, head = line.slice(from, m.index + 1);
      if (m[0] === "." && (THAI_ABBR.test(head) || EN_ABBR.test(head))) continue; out.push(line.slice(from, end)); from = end;
    }
    out.push(line.slice(from));
  }
  return out.map((s) => s.trim()).filter((s) => /[\u0E01-\u0E5BA-Za-z0-9]/.test(s));
}

async function bytes(source, name) {
  if (source instanceof ArrayBuffer) return source; let data; const url = new URL(name, source);
  if (url.protocol === "file:") { const b = await (await import("node:fs/promises")).readFile(url); data = b.buffer.slice(b.byteOffset, b.byteOffset + b.length); }
  else { const r = await fetch(url); if (!r.ok) throw new Error(`${name}: HTTP ${r.status}`); data = await r.arrayBuffer(); }
  return data;
}
async function gunzip(buffer) { // some servers already unpack .gz files
  const b = new Uint8Array(buffer); if (b[0] !== 0x1f || b[1] !== 0x8b) return buffer; return new Response(new Blob([b]).stream().pipeThrough(new DecompressionStream("gzip"))).arrayBuffer();
}

/** Text -> phoneme ids and pauses. */
export class TextFrontEnd {
  constructor(buffer) {
    const v = new DataView(buffer), n = v.getUint32(0, true), h = JSON.parse(new TextDecoder().decode(new Uint8Array(buffer, 4, n))), part = (k) => buffer.slice(4 + n + h.parts[k][0], 4 + n + h.parts[k][0] + h.parts[k][1]);
    const reader = new LetterReader(part("letters"), h.letters); this.vocab = h.vocab; this.pauses = h.pauses;
    this.thai = new ThaiReader(new PackedDict(new Uint8Array(part("thai")), h.thai), reader, h.characters);
    this.english = createEnglish({ dict: new PackedDict(new Uint8Array(part("english")), h.english), weights: new PackedDict(new Uint8Array(part("tags")), h.tagKeys), tags: h.tags, reader });
  }
  /** One sentence -> {words, gaps, end}. gaps: "" | "space" typed | "stop" always pause | "tie" never pause. end: "." or "?" */
  words(sentence) {
    let text = prepare(sentence);
    if (!THAI.test(text)) text = text.replace(CODE, (m, v) => (NOT_CODE.has(v.toLowerCase()) || !/\d/.test(v) ? m : m.slice(0, -v.length) + [...v].filter((c) => /[A-Za-z0-9]/.test(c)).map((c, i) => (i && i % 3 === 0 ? ", " : " ") + c.toUpperCase()).join("").trim()));
    if (!THAI.test(text) && /[A-Za-z]{2}/.test(text)) text = englishNumbers(text);
    const words = [], gaps = []; let gap = "", end = "", code = false;
    const add = (list, first) => list.forEach((w, i) => { const g = i ? "" : first; if (/^[,—;:]$/.test(w)) { gap = "stop"; return; } if (/^[.?!…]+$/.test(w)) { end = w.includes("?") ? "?" : "."; return; } const s = [...w].filter((c) => c in this.vocab && !" ,—?!".includes(c)).join(""); if (!s) return; if (words.length) gaps.push(gap || g); words.push(s); gap = end = ""; });
    const thai = (piece) => { const c = normalize(piece).split(/\s+/).filter(Boolean); c.forEach((x, i) => {
      const digits = DIGITS.test(x), spelled = digits || LETTERS.test(x), list = this.thai.read(x); if (code && i && c.length > 4 && i % 3 === 0 && c.length - i > 1) gap = "stop";
      if (digits && i && DIGITS.test(c[i - 1])) gap = "stop"; const first = !i ? "" : code || (spelled && LETTERS.test(c[i - 1])) ? "tie" : NUMBER.test(x) || NUMBER.test(c[i - 1]) ? "" : "space"; add(list, first); if (spelled || code) for (let k = 1; k < list.length; k++) gaps[gaps.length - k] = digits && list.length > 5 && k > 1 && (list.length - k) % 3 === 0 ? "stop" : "tie";
    }); };
    const plain = (s) => {
      const t = s.trim(); if (/^[A-Za-z]$/.test(t)) return thai(t); let last = 0;
      for (const m of s.matchAll(ENGLISH)) { thai(s.slice(last, m.index)); add(this.english(m[0].replace(/’/g, "'")).split(" "), ""); last = m.index + m[0].length; } thai(s.slice(last));
    };
    let last = 0;
    if (THAI.test(text)) for (const m of text.matchAll(CODE)) {
      const value = m[1], at = m.index + m[0].length - value.length, trigger = m[0].slice(0, -value.length).toLowerCase().replace(/[:：=]|\bis\b/g, " ").trim();
      if (at < last || NOT_CODE.has(value.toLowerCase()) || (trigger === "code" && !/[0-9A-Z@._\-!#$%&*+]/.test(value)) || (/^[a-z]+$/.test(value) && THAI.test(text) && !/ผ่าน|password|pass/.test(trigger))) continue;
      plain(text.slice(last, at)); code = true; thai([...value].filter((c) => /[A-Za-z0-9]/.test(c)).join(" ")); code = false; last = at + value.length;
    }
    plain(text.slice(last)); return { words, gaps, end };
  }
  /** One sentence -> {ids, pauses: Map(position -> ms), phonemes} */
  encode(sentence) {
    const { words, gaps, end } = this.words(sentence), { vocab: V } = this, plan = planPauses(words, gaps, this.pauses), ids = [0], pauses = new Map(); let text = "";
    words.forEach((w, i) => {
      if (i) {
        const ms = plan.get(i - 1), mark = ms === undefined ? " " : ms >= 300 ? "—" : ",", s = gaps[i - 1] === "stop" && !TONE.test(w + words[i - 1]) ? mark + "  " : mark; // English commas are written this way in the training text
        if (ms !== undefined) pauses.set(ids.length + s.indexOf(mark), ms); for (const c of s) ids.push(V[c]); text += s;
      }
      for (const c of w) ids.push(V[c]); text += w;
    });
    if (end && words.length && !TONE.test(words.at(-1))) { ids.push(V[" "], V[end]); text += " " + end; }
    ids.push(0); return { ids, pauses, phonemes: text };
  }
}

export class CapyTTS {
  constructor(model, text) { this.engine = new Engine(model); this.text = new TextFrontEnd(text); }
  /** base: folder URL that holds model.bin and text.bin.gz, or {model, text} as ArrayBuffers */
  static async load(base) {
    const [m, t] = base.model ? [base.model, base.text] : await Promise.all([bytes(base, "model.bin"), bytes(base, "text.bin.gz")]); return new CapyTTS(m, await gunzip(t));
  }
  /** Sentences ready to speak; very long ones are cut at spaces the writer typed. */
  sentences(text) {
    return splitSentences(text.normalize("NFC").replace(/[\u200B-\u200D\uFEFF]/g, "")).flatMap((s) => {
      if (s.length <= 220) return [s]; const out = [""]; for (const w of s.split(/(?<=\s)/)) { if (out.at(-1).length + w.length > 200 && out.at(-1)) out.push(""); out[out.length - 1] += w; } return out;
    });
  }
  /** Speak one sentence; onAudio gets consecutive Float32Array pieces (return false to stop). lead: silence kept at the start, in seconds. */
  sentence(text, { voice = "female", speed = 1, lead = 0.3 } = {}, onAudio) {
    const v = typeof voice === "number" ? voice : VOICES.indexOf(voice), { ids, pauses } = this.text.encode(text); if (!(v in VOICES)) throw new Error(`unknown voice ${voice}`); if (ids.length < 3) return;
    let skip = Math.max(0, Math.round((0.3 - lead) * SAMPLE_RATE));
    this.engine.synthesize(ids, v, { pauses, speed, random: gaussian(ids.length) }, (a) => {
      if (skip >= a.length) { skip -= a.length; return; } if (skip) { a = a.slice(skip); skip = 0; }
      for (let i = 0; i < a.length; i++) { const x = a[i] * 1.1, m = Math.abs(x); a[i] = m <= 0.8 ? x : Math.sign(x) * (0.8 + 0.18 * Math.tanh((m - 0.8) / 0.18)); } return onAudio(a);
    });
  }
  stream(text, options, onAudio) { let go = true; this.sentences(text).forEach((s, i) => { if (go) this.sentence(s, { ...options, lead: i ? 0.25 : 0.1 }, (a) => (go = onAudio(a) !== false)); }); }
  speak(text, options) { const parts = []; let n = 0, at = 0; this.stream(text, options, (a) => { parts.push(a); n += a.length; }); const out = new Float32Array(n); for (const p of parts) { out.set(p, at); at += p.length; } return out; }
}

/** 16-bit mono WAV file as an ArrayBuffer */
export function toWav(samples) {
  const v = new DataView(new ArrayBuffer(44 + samples.length * 2)), s = (at, t) => [...t].forEach((c, i) => v.setUint8(at + i, c.charCodeAt(0))), n = samples.length * 2;
  s(0, "RIFF"); v.setUint32(4, 36 + n, true); s(8, "WAVEfmt "); v.setUint32(16, 16, true); v.setUint16(20, 1, true); v.setUint16(22, 1, true); v.setUint32(24, SAMPLE_RATE, true); v.setUint32(28, SAMPLE_RATE * 2, true); v.setUint16(32, 2, true); v.setUint16(34, 16, true); s(36, "data"); v.setUint32(40, n, true);
  samples.forEach((x, i) => v.setInt16(44 + 2 * i, Math.round(Math.max(-1, Math.min(1, x)) * 32767), true)); return v.buffer;
}
