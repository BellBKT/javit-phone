// Numbers in English-only text -> English words. SPDX-License-Identifier: Apache-2.0
const ONE = "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen".split(" "), TEN = "- - twenty thirty forty fifty sixty seventy eighty ninety".split(" ");
const below = (n) => (n < 20 ? ONE[n] : n < 100 ? TEN[(n / 10) | 0] + (n % 10 ? " " + ONE[n % 10] : "") : ONE[(n / 100) | 0] + " hundred" + (n % 100 ? " " + below(n % 100) : ""));
export function cardinal(n) { if (n < 1000) return below(n); for (const [v, w] of [[1e9, "billion"], [1e6, "million"], [1e3, "thousand"]]) if (n >= v) return cardinal(Math.floor(n / v)) + " " + w + (n % v ? " " + cardinal(n % v) : ""); }
const digits = (s) => [...s].map((c) => ONE[c]).join(" "), ORD = { one: "first", two: "second", three: "third", five: "fifth", eight: "eighth", nine: "ninth", twelve: "twelfth" };
const ordinal = (n) => cardinal(n).replace(/[a-z]+$/, (w) => ORD[w] ?? (w.endsWith("y") ? w.slice(0, -1) + "ieth" : w + "th"));
const year = (n) => { const a = Math.floor(n / 100), b = n % 100; return n >= 2000 && n < 2010 ? cardinal(n) : b === 0 ? below(a) + " hundred" : below(a) + " " + (b < 10 ? "oh " + ONE[b] : below(b)); };
const number = (s) => { const [i, f] = s.replace(/,/g, "").split("."); return (i.length > 12 || (i.length > 1 && i[0] === "0") ? digits(i) : cardinal(Number(i))) + (f ? " point " + digits(f) : ""); };
export function englishNumbers(text) {
  const N = "\\d[\\d,]*(?:\\.\\d+)?", R = (s, g = "g") => new RegExp(s, g);
  return text
    .replace(/\b\d{2,4}(?:[-.]\d{3,4}){2}\b/g, (m) => m.split(/\D/).map(digits).join(", "))
    .replace(R(`([$€£฿])\\s?(${N})`), (m, c, n) => { const [a, b] = n.replace(/,/g, "").split("."), one = a === "1", u = { $: "dollar", "€": "euro", "£": "pound", "฿": "baht" }[c]; return number(a) + " " + u + (one || c === "฿" ? "" : "s") + (b?.length === 2 && Number(b) ? ` and ${cardinal(Number(b))}` : ""); })
    .replace(/\b([01]?\d|2[0-3]):([0-5]\d)\b/g, (m, h, t) => cardinal(Number(h)) + (t === "00" ? " o'clock" : t[0] === "0" ? " oh " + ONE[t[1]] : " " + cardinal(Number(t))))
    .replace(/\b(\d+)(?:st|nd|rd|th)\b/g, (m, n) => ordinal(Number(n))).replace(R(`(${N})\\s?%`), "$1 percent").replace(R(`(\\d)\\s?[-–]\\s?(?=\\d)`), "$1 to ")
    .replace(/(?<![\d.,])(1[1-9]\d\d|20\d\d)(?![\d,]|\.\d)/g, (m) => year(Number(m))).replace(R(N), number).replace(/&/g, " and ").replace(/@/g, " at ").replace(/\+/g, " plus ");
}
