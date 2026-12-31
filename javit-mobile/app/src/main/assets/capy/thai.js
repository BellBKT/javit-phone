// Thai text -> phonemes: dictionary segmentation, then the letter-to-sound network for names and new words.
// Greedy segmentation follows MakHamTTS / FastThaiG2P (Apache-2.0); the recovery step and storage are new.
// SPDX-License-Identifier: Apache-2.0
const MARK = /[\u0E30\u0E32\u0E33\u0E45\u0E31\u0E34-\u0E3A\u0E47-\u0E4E]/, LATIN = /[A-Za-z0-9]/, THAI = /[\u0E01-\u0E4E]/;
const NAMES = Object.fromEntries("ก:กอ ข:ขอ ฃ:ขอ ค:คอ ฅ:คอ ฆ:คอ ง:งอ จ:จอ ฉ:ฉอ ช:ชอ ซ:ซอ ฌ:ชอ ญ:ยอ ฎ:ดอ ฏ:ตอ ฐ:ถอ ฑ:ทอ ฒ:ทอ ณ:นอ ด:ดอ ต:ตอ ถ:ถอ ท:ทอ ธ:ทอ น:นอ บ:บอ ป:ปอ ผ:ผอ ฝ:ฝอ พ:พอ ฟ:ฟอ ภ:พอ ม:มอ ย:ยอ ร:รอ ล:ลอ ว:วอ ศ:สอ ษ:สอ ส:สอ ห:หอ ฬ:ลอ อ:ออ ฮ:ฮอ".split(" ").map((x) => x.split(":")));

// Costs of the recovery step, by word length; tuned on sentences with words hidden from the dictionary.
const COST = [0, 5, 3.5, 1.8, 1, 1], COMMON = new Set("กับ มี ได้ ที่ ให้ และ ของ ใน จะ ไม่ แล้ว คะ ค่ะ ครับ นะ คุณ จาก มา ไป เป็น คือ หรือ ก็ ว่า ผ่าน".split(" "));

export class ThaiReader {
  constructor(dict, reader, characters) { Object.assign(this, { dict, reader, characters, longest: 0, cache: new Map() }); }
  /** Ends of all dictionary words that start at i and do not cut a syllable. */
  matches(s, i) { const out = []; for (let e = i + 1; e <= s.length && e - i <= 32; e++) if (!(e < s.length && MARK.test(s[e])) && this.dict.has(s.slice(i, e))) out.push(e); return out; }
  segment(s) {
    const out = []; let bad = false;
    for (let i = 0; i < s.length;) {
      const m = this.matches(s, i); let e = m.length ? m.at(-1) : i + 1;
      if (!m.length) { if (LATIN.test(s[i])) while (e < s.length && LATIN.test(s[e])) e++; else { while (e < s.length && MARK.test(s[e])) e++; bad ||= THAI.test(s[i]); } }
      out.push(s.slice(i, e)); i = e;
    }
    return bad ? this.recover(s) : out;
  }
  /** Best mix of dictionary words and unknown stretches; a stretch costs more than a word but does not have to be one letter. */
  recover(s) {
    const n = s.length, best = new Array(n + 1).fill(null); best[n] = { c: 0, e: n };
    for (let i = n - 1; i >= 0; i--) {
      if (MARK.test(s[i])) continue; let p = null; const offer = (e, c) => { if (best[e] && (!p || best[e].c + c < p.c)) p = { c: best[e].c + c, e }; };
      for (const e of this.matches(s, i)) offer(e, COMMON.has(s.slice(i, e)) ? 1 : COST[Math.min(e - i, 5)]);
      if (THAI.test(s[i])) { for (let e = i + 2; e <= Math.min(n, i + 24); e++) if (THAI.test(s[e - 1])) { if (!(e < n && MARK.test(s[e]))) offer(e, 1.5 + 0.5 * (e - i)); } else break; offer(i + 1, 7.5); } else offer(i + 1, 0.1);
      best[i] = p;
    }
    const out = []; for (let i = 0; i < n;) { if (!best[i]) { out.push(s[i++]); continue; } out.push(s.slice(i, best[i].e)); i = best[i].e; } return out;
  }
  word(w) {
    if (this.cache.has(w)) return this.cache.get(w);
    let p = w.length === 1 && this.characters[w] ? this.characters[w] : this.dict.get(w);
    if (p == null && NAMES[w]) p = this.word(NAMES[w]); else if (p == null || p === "") p = THAI.test(w) ? this.reader.read(w) || w : w;
    if (this.cache.size > 3000) this.cache.clear(); this.cache.set(w, p); return p;
  }
  /** Normalised text without spaces -> list of phoneme words */
  read(s) { return this.segment(s).map((w) => this.word(w)).join(" ").split(/\s+/).filter(Boolean); }
}
