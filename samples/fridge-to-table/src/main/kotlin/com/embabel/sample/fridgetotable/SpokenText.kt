/*
 * Copyright 2024-2026 Embabel Pty Ltd.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.embabel.sample.fridgetotable

/**
 * A recipe's text, made ready to be spoken: the speech model reads `1/2` as "one, two" and `tbsp` letter by letter, so
 * fractions become words ("half a cup", "one and a half"), kitchen abbreviations after a number become their words
 * ("2 tablespoons", "180 degrees Celsius"), and ranges read "3 to 4". Only what is spoken changes: the recipe on the
 * page, and Walter's words as shown, stay as written. Plain whole numbers are left for the speech model, which reads
 * them well.
 */
object SpokenText {

    /** The [text] as it should be spoken. */
    fun normalise(text: String): String =
        listOf(::glyphs, ::units, ::ranges, ::mixed, ::fractions).fold(text) { spoken, step -> step(spoken) }

    /** `½`, `1½` and `1 ½` as `1/2`, `1 1/2` and `1 1/2`, and the fraction slash as `/`; `½tsp` as `1/2 tsp`. */
    private fun glyphs(text: String): String =
        text.replace('⁄', '/').let { slashed ->
            GLYPH.replace(slashed) { match ->
                val whole = match.groupValues[1]
                val glued = slashed.getOrNull(match.range.last + 1)?.isLetter() == true
                (if (whole.isEmpty()) "" else "$whole ") + GLYPHS.getValue(match.groupValues[2]) + if (glued) " " else ""
            }
        }

    /**
     * A unit abbreviation after a number, as its word: singular after 1 or a fraction of at most one, plural
     * otherwise (after a range, a mixed number, or any other number).
     */
    private fun units(text: String): String =
        UNIT.replace(text) { match ->
            val (amount, abbreviation) = match.destructured
            val (one, many) = UNITS.getValue(unitKey(abbreviation))
            "$amount ${if (singular(amount)) one else many}"
        }

    /**
     * `3-4` and `3–4` as `3 to 4`, and `1/2-1` as `1/2 to 1`; not inside a longer chain such as a date. A whole number
     * then a fraction below one, `1-1/2`, is the mixed number `1 1/2`.
     */
    private fun ranges(text: String): String =
        RANGE.replace(text) { match ->
            val (from, to) = match.destructured
            val mixed = from.all(Char::isDigit) && FRACTION_ONLY.matchEntire(to)?.destructured
                ?.let { (top, bottom) -> top.toInt() < bottom.toInt() } == true
            if (mixed) "$from $to" else "$from to $to"
        }

    /** `1 1/2` as "one and a half": a whole number and a fraction. */
    private fun mixed(text: String): String =
        MIXED.replace(text) { match ->
            val (whole, top, bottom) = match.destructured
            if (!spoken(top, bottom)) match.value else "${words(whole)} and ${fraction(top.toInt(), bottom.toInt())}"
        }

    /**
     * A fraction on its own: `1/2 cup` as "half a cup", `1/2 of` as "half of", `3/4` as "three quarters", and before a
     * hyphen without its "a": `1/2-inch` as "half-inch".
     */
    private fun fractions(text: String): String =
        FRACTION.replace(text) { match ->
            val (top, bottom) = match.destructured
            val next = match.groupValues[3]
            val half = top == "1" && bottom == "2"
            val hyphened = text.getOrNull(match.range.last + 1) == '-'
            when {
                !spoken(top, bottom) -> match.value
                half && next in HALF_THEN -> "half $next"
                half && next.lowercase() in NOT_A_THING -> "a half $next"
                half && next.isNotEmpty() -> "half ${article(next)} $next"
                hyphened -> fraction(top.toInt(), bottom.toInt()).removePrefix("an ").removePrefix("a ")
                else -> fraction(top.toInt(), bottom.toInt()) + if (next.isEmpty()) "" else " $next"
            }
        }

    /** Whether `top/bottom` reads as a recipe fraction (`3/4`, `1/16`), not a score, ratio or date (`50/50`, `24/7`). */
    private fun spoken(top: String, bottom: String) = top.toInt() in 1 until (bottom.toInt()) && bottom.toInt() <= 16

    /** "a half", "a quarter", "three quarters", "a third", "two thirds", "an eighth"; any other as "five over eight". */
    private fun fraction(top: Int, bottom: Int): String = when (top to bottom) {
        1 to 2 -> "a half"
        1 to 4 -> "a quarter"
        3 to 4 -> "three quarters"
        1 to 3 -> "a third"
        2 to 3 -> "two thirds"
        1 to 8 -> "an eighth"
        else -> "${words(top.toString())} over ${words(bottom.toString())}"
    }

    private fun article(word: String) = if (word[0].lowercaseChar() in "aeiou" || word.startsWith("hour", ignoreCase = true)) "an" else "a"

    /** A whole number up to twenty as its word, and any larger one as it is, which the speech model reads well. */
    private fun words(number: String): String = number.toIntOrNull()?.let { NUMBERS.getOrNull(it) } ?: number

    /** Whether an amount is one, or a fraction of at most one: "1", "1/2", "3/4". */
    private fun singular(amount: String): Boolean {
        val plain = amount.trim()
        if (plain == "1") return true
        val (top, bottom) = FRACTION_ONLY.matchEntire(plain)?.destructured ?: return false
        return top.toInt() <= bottom.toInt()
    }

    private fun unitKey(abbreviation: String) = when (abbreviation) {
        "Tbsp", "TBSP", "tbs", "Tbs" -> "tbsp"
        "Tsp", "TSP" -> "tsp"
        "mins" -> "min"
        "hrs" -> "hr"
        "mL" -> "ml"
        "L" -> "l"
        else -> abbreviation
    }

    private val NUMBERS = listOf(
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve",
        "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen", "twenty",
    )

    private val GLYPHS = mapOf(
        "½" to "1/2", "¼" to "1/4", "¾" to "3/4", "⅓" to "1/3", "⅔" to "2/3", "⅛" to "1/8", "⅜" to "3/8", "⅝" to "5/8",
        "⅞" to "7/8", "⅕" to "1/5",
    )

    /** Each abbreviation's words, for one and for more. */
    private val UNITS = mapOf(
        "tbsp" to ("tablespoon" to "tablespoons"),
        "tsp" to ("teaspoon" to "teaspoons"),
        "g" to ("gram" to "grams"),
        "kg" to ("kilogram" to "kilograms"),
        "ml" to ("millilitre" to "millilitres"),
        "l" to ("litre" to "litres"),
        "°C" to ("degree Celsius" to "degrees Celsius"),
        "°F" to ("degree Fahrenheit" to "degrees Fahrenheit"),
        "min" to ("minute" to "minutes"),
        "hr" to ("hour" to "hours"),
    )

    /** Words that follow a half as "half a" would not: "half of", "half to", "half the", "half a lemon". */
    private val HALF_THEN = setOf("of", "to", "the", "a", "an")

    /** Words after a fraction that are not the thing measured, so no "a" goes in before them: "add 1/2 and stir". */
    private val NOT_A_THING = setOf(
        "and", "or", "then", "with", "in", "into", "on", "at", "for", "until", "till", "by", "as", "from", "plus", "but",
        "is", "if", "per", "each", "over", "when", "while", "before", "after", "it", "you", "i",
    )

    private val GLYPH = Regex("(?<!\\d)(?:(\\d+)\\h?)?([${GLYPHS.keys.joinToString("")}])")

    /** A whole or decimal number. */
    private const val NUMBER = "\\d+(?:\\.\\d+)?"

    /** An amount: a range, a mixed number, a fraction or a number. */
    private const val AMOUNT = "$NUMBER\\h*[-–]\\h*$NUMBER|\\d+(?:\\h+|-)\\d+/\\d+|\\d+/\\d+|\\d+(?:\\.\\d+)?"

    /**
     * An amount, then an abbreviation as a whole word: `200g`, `200 g`, `3-4 min`, `1 tbsp/15 ml`. `g` inside a word
     * (`2 garlic`) is not one; `l` and `L` only right after a number, as `1 l` or `1l`. Not across a line break.
     */
    private val UNIT = Regex("(?<![\\d.]|\\d/)($AMOUNT)\\h?(tbsp|Tbsp|TBSP|tbs|Tbs|tsp|Tsp|TSP|kg|g|mL|ml|l|L|°C|°F|mins|min|hrs|hr)(?![\\p{L}\\d])")

    private val RANGE = Regex("(?<![\\d/.–-])($NUMBER(?:/\\d+)?)\\h*[-–]\\h*($NUMBER(?:/\\d+)?)(?!\\d|\\.\\d|[–-]\\d|/)")

    private val MIXED = Regex("(?<![\\d/.])\\b(\\d+)\\h+(\\d+)/(\\d+)\\b(?![/]|\\.\\d)")

    /** A fraction, and the word after it, if one follows. */
    private val FRACTION = Regex("(?<![\\d/.]|[Ss]tep )\\b(\\d+)/(\\d+)\\b(?![/]|\\.\\d)(?:\\h+(\\p{L}+))?")

    private val FRACTION_ONLY = Regex("(\\d+)/(\\d+)")
}
