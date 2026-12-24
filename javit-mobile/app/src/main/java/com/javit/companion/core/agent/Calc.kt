package com.javit.companion.core.agent

import org.json.JSONObject
import kotlin.math.*

/** Port of firmware/src/util/Calc.h (trig in degrees, "50%" = 0.5, "x" multiplies). */
object Calc {
    fun evaluate(expression: String): Double {
        require(expression.length <= 500) { "expression too long" }
        val p = Parser(expression)
        val v = p.expr(0)
        p.skip()
        if (p.err == null && p.peek() != NUL) p.err = "unexpected character"
        require(p.err == null) { p.err!! }
        require(v.isFinite()) { "result is not a finite number" }
        return v
    }

    val tool = Tool(
        "calculate",
        "Exact calculator. Use for ANY arithmetic, percentages, VAT, interest, splitting bills.",
        JSONObject(
            """{"type":"object","properties":{"expression":{"type":"string",
               "description":"Math, e.g. '(1500*12)*7%', 'sqrt(2)', 'sin(30)' (degrees), '2^10'."}},
               "required":["expression"]}"""
        )
    ) { args -> JSONObject().put("result", evaluate(args.optString("expression"))) }

    private const val NUL = '\u0000'
    private fun Char.isAsciiLetter() = this in 'a'..'z' || this in 'A'..'Z'
    private fun Char.isAsciiDigit() = this in '0'..'9'

    private class Parser(private val s: String) {
        private var i = 0
        var err: String? = null

        fun peek(ahead: Int = 0): Char = if (i + ahead < s.length) s[i + ahead] else NUL
        fun skip() { while (peek() == ' ' || peek() == '\t') i++ }
        private fun eat(c: Char): Boolean {
            skip()
            if (peek() != c) return false
            i++
            return true
        }

        fun expr(depth: Int): Double {
            if (depth > 40) { err = "too deeply nested"; return 0.0 }
            var v = term(depth)
            while (true) {
                v = when {
                    eat('+') -> v + term(depth)
                    eat('-') -> v - term(depth)
                    else -> return v
                }
            }
        }

        private fun term(depth: Int): Double {
            var v = power(depth)
            while (true) {
                skip()
                if (peek() == '*' || (peek() == 'x' && !peek(1).isAsciiLetter())) {
                    i++
                    v *= power(depth)
                } else if (eat('/')) {
                    val d = power(depth)
                    if (d == 0.0) err = "division by zero" else v /= d
                } else if (peek() == '%' && !isPercentSuffix()) {
                    i++
                    val d = power(depth)
                    if (d == 0.0) err = "modulo by zero" else v %= d
                } else return v
            }
        }

        private fun isPercentSuffix(): Boolean {
            var k = 1
            while (peek(k) == ' ') k++
            return peek(k) in charArrayOf(NUL, ')', '+', '-', '*', '/')
        }

        private fun power(depth: Int): Double {
            val b = unary(depth)
            return if (eat('^')) b.pow(power(depth)) else b
        }

        private fun unary(depth: Int): Double = when {
            eat('-') -> -unary(depth)
            eat('+') -> unary(depth)
            else -> postfix(depth)
        }

        private fun postfix(depth: Int): Double {
            var v = primary(depth)
            skip()
            if (peek() == '%' && isPercentSuffix()) { i++; v /= 100.0 }
            return v
        }

        private fun primary(depth: Int): Double {
            skip()
            if (eat('(')) {
                val v = expr(depth + 1)
                if (!eat(')')) err = "missing )"
                return v
            }
            if (peek().isAsciiDigit() || peek() == '.') return number()
            if (peek().isAsciiLetter()) return function(depth)
            err = "expected a number"
            return 0.0
        }

        private fun number(): Double {
            val b = StringBuilder()
            while (peek().isAsciiDigit() || peek() == '.' || peek() == ',') {
                if (peek() != ',') b.append(peek())
                i++
            }
            if ((peek() == 'e' || peek() == 'E') && (peek(1).isAsciiDigit() || peek(1) == '-' || peek(1) == '+')) {
                b.append(s[i++])
                if (peek() == '-' || peek() == '+') b.append(s[i++])
                while (peek().isAsciiDigit()) b.append(s[i++])
            }
            // like strtod: take the longest numeric prefix
            val m = Regex("^(\\d+(\\.\\d*)?|\\.\\d+)([eE][+-]?\\d+)?").find(b)
            return m?.value?.toDouble() ?: 0.0
        }

        private fun function(depth: Int): Double {
            val start = i
            while (peek().isAsciiLetter() && i - start < 11) i++
            val name = s.substring(start, i).lowercase()
            if (name == "pi") return PI
            if (name == "e") return E
            val a = unary(depth + 1)
            return when (name) {
                "sqrt" -> if (a < 0) { err = "sqrt of a negative number"; 0.0 } else sqrt(a)
                "abs" -> abs(a)
                "round" -> if (a < 0) -floor(-a + 0.5) else floor(a + 0.5)
                "floor" -> floor(a)
                "ceil" -> ceil(a)
                "sin" -> sin(a * PI / 180)
                "cos" -> cos(a * PI / 180)
                "tan" -> tan(a * PI / 180)
                "asin" -> asin(a) * 180 / PI
                "acos" -> acos(a) * 180 / PI
                "atan" -> atan(a) * 180 / PI
                "log" -> log10(a)
                "ln" -> ln(a)
                "exp" -> exp(a)
                else -> { err = "unknown function"; 0.0 }
            }
        }
    }
}
