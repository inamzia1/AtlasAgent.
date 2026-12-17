package com.atlas.sovereign.core

import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode

/** Bounded arithmetic only. No code evaluation, arbitrary names or dynamic functions. */
object Arithmetic {
    private val opener = Regex("""(?i)^(?:what is|what's|calculate|compute|evaluate|check|is)\s+""")
    private val date = Regex("""\d{1,4}([/-])\d{1,2}\1\d{1,4}""")
    private val allowed = Regex("""[0-9+*×÷−./=()\s-]+""")
    private val operators = Regex("""[+*×÷−/=-]""")

    fun answer(raw: String): String? {
        val original = raw.trim().removeSuffix("?").trim()
        val expression = opener.replaceFirst(original, "").trim()
        if (!allowed.matches(expression) || !operators.containsMatchIn(expression) || expression.none(Char::isDigit)) return null
        if (expression == original && (date.matches(expression) || expression.matches(Regex("""[+-]\d+""")))) return null
        if (expression.length > 160) return "Use up to 160 characters for arithmetic."
        return try {
            val terms = expression.replace('×','*').replace('÷','/').replace('−','-').removeSuffix("=").split('=')
            require(terms.size in 1..2)
            val left = Parser(terms.first()).parse()
            if (terms.size == 1) return left.display()
            val right = Parser(terms.last()).parse()
            if (left == right) "Correct. Both sides equal " + left.display() + "."
            else "Incorrect. The left side is " + left.display() + " and the right side is " + right.display() + "."
        } catch (_: ArithmeticException) {
            "Division by zero is undefined."
        } catch (_: IllegalArgumentException) {
            "Check the expression. Use numbers, parentheses and + − × ÷."
        }
    }

    private data class Fraction(val n: BigInteger, val d: BigInteger) {
        companion object {
            fun of(n: BigInteger, d: BigInteger): Fraction {
                if (d.signum() == 0) throw ArithmeticException()
                val divisor = n.gcd(d) * BigInteger.valueOf(d.signum().toLong())
                return Fraction(n / divisor, d / divisor)
            }
        }
        operator fun plus(other: Fraction) = of(n * other.d + d * other.n, d * other.d)
        operator fun unaryMinus() = Fraction(-n, d)
        operator fun times(other: Fraction) = of(n * other.n, d * other.d)
        operator fun div(other: Fraction) = of(n * other.d, d * other.n)
        fun display(): String {
            val decimal = BigDecimal(n).divide(BigDecimal(d), 12, RoundingMode.HALF_UP).stripTrailingZeros()
            return if ((decimal * BigDecimal(d)).compareTo(BigDecimal(n)) == 0) decimal.toPlainString()
            else n.toString() + "/" + d + " ≈ " + decimal.toPlainString()
        }
    }
    private class Parser(private val input: String) {
        private var i = 0
        private fun eat(ch: Char): Boolean {
            while (i < input.length && input[i].isWhitespace()) i++
            if (input.getOrNull(i) != ch) return false
            i++
            return true
        }
        fun parse(): Fraction = sum(0).also { require(i == input.length) }
        private fun sum(depth: Int): Fraction {
            var left = product(depth)
            while (true) left = when {
                eat('+') -> left + product(depth)
                eat('-') -> left + -product(depth)
                else -> return left
            }
        }
        private fun product(depth: Int): Fraction {
            var left = factor(depth)
            while (true) left = when {
                eat('*') -> left * factor(depth)
                eat('/') -> left / factor(depth)
                else -> return left
            }
        }
        private fun factor(depth: Int): Fraction {
            require(depth <= 16)
            if (eat('-')) return -factor(depth + 1)
            if (eat('+')) return factor(depth + 1)
            if (eat('(')) return sum(depth + 1).also { require(eat(')')) }
            val start = i
            while (i < input.length && (input[i].isDigit() || input[i] == '.')) i++
            require(i > start)
            val num = BigDecimal(input.substring(start, i))
            return Fraction.of(num.unscaledValue(), BigInteger.TEN.pow(num.scale()))
        }
    }
}
