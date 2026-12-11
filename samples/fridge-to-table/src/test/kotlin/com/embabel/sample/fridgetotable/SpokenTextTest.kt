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

import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class SpokenTextTest {

    @ParameterizedTest(name = "{0} is spoken as {1}")
    @CsvSource(
        delimiter = '|',
        textBlock = """
        1/2 cup flour                                | half a cup flour
        1/2 onion                                    | half an onion
        1/2 hour                                     | half an hour
        1/2 of the rice                              | half of the rice
        add 1/2                                      | add a half
        1/4 cup milk                                 | a quarter cup milk
        3/4 cup                                      | three quarters cup
        1/3 cup                                      | a third cup
        2/3 cup                                      | two thirds cup
        1/8 teaspoon pepper                          | an eighth teaspoon pepper
        5/8 inch                                     | five over eight inch
        1 1/2 cups                                   | one and a half cups
        2 1/2 cups                                   | two and a half cups
        ½ cup                                        | half a cup
        ¼ cup                                        | a quarter cup
        ¾ cup                                        | three quarters cup
        ⅓ cup                                        | a third cup
        ⅔ cup                                        | two thirds cup
        1½ cups                                      | one and a half cups
        add ½                                        | add a half
        2 tbsp oil                                   | 2 tablespoons oil
        1 tbsp oil                                   | 1 tablespoon oil
        1/2 tbsp oil                                 | half a tablespoon oil
        1 Tbsp oil                                   | 1 tablespoon oil
        2 tbs oil                                    | 2 tablespoons oil
        1 tsp salt                                   | 1 teaspoon salt
        3 tsp salt                                   | 3 teaspoons salt
        200g pasta                                   | 200 grams pasta
        200 g pasta                                  | 200 grams pasta
        2 garlic cloves                              | 2 garlic cloves
        1 kg potatoes                                | 1 kilogram potatoes
        250ml milk                                   | 250 millilitres milk
        1 l water                                    | 1 litre water
        2 L water                                    | 2 litres water
        1 large egg                                  | 1 large egg
        180°C                                        | 180 degrees Celsius
        350 °F                                       | 350 degrees Fahrenheit
        10 min                                       | 10 minutes
        1 min                                        | 1 minute
        5 mins                                       | 5 minutes
        5 minutes                                    | 5 minutes
        2 hrs                                        | 2 hours
        1 hr                                         | 1 hour
        3-4                                          | 3 to 4
        3–4                                          | 3 to 4
        3-4 min                                      | 3 to 4 minutes
        2-3 tbsp                                     | 2 to 3 tablespoons
        Add 1 1/2 tbsp oil and fry 3-4 min at 180°C  | Add one and a half tablespoons oil and fry 3 to 4 minutes at 180 degrees Celsius
        1/2-1 tsp salt                               | half to 1 teaspoon salt
        1/2-3/4 cup milk                             | half to three quarters cup milk
        1 1/2-2 cups                                 | one and a half to 2 cups
        2-3 eggs                                     | 2 to 3 eggs
        3-4 servings                                 | 3 to 4 servings
        1.5 l water                                  | 1.5 litres water
        0.5 kg flour                                 | 0.5 kilograms flour
        1g salt                                      | 1 gram salt
        1 Tsp salt                                   | 1 teaspoon salt
        ½tsp salt                                    | half a teaspoon salt
        Add 1/2 and stir                             | Add a half and stir
        Add 1/2 to the bowl                          | Add half to the bowl
        Use 1/2 a lemon                              | Use half a lemon
        1/2 the sauce                                | half the sauce
        Add 1/2. Then stir                           | Add a half. Then stir
        Preheat to 350°F                             | Preheat to 350 degrees Fahrenheit
        Ready at 10:30                               | Ready at 10:30
        Open 24/7                                    | Open 24/7
        A 50/50 mix                                  | A 50/50 mix
        On 3/4/2024                                  | On 3/4/2024
        Dated 2024-12-11                             | Dated 2024-12-11
        step 1/2 of the recipe                       | step 1/2 of the recipe
        one-half teaspoon                            | one-half teaspoon
        Keep it simple                               | Keep it simple
        ½ tsp salt                                   | half a teaspoon salt
        Step 2. Beat the eggs.                       | Step 2. Beat the eggs.
        a 1/2-inch dice                              | a half-inch dice
        cut into 1/4-inch slices                     | cut into quarter-inch slices
        1/2 tsp/2 g salt                             | half a teaspoon/2 grams salt
        1 tbsp/15 ml oil                             | 1 tablespoon/15 millilitres oil
        1-1/2 cups                                   | one and a half cups
        1-1/2 tsp salt                               | one and a half teaspoons salt""",
    )
    fun `each case is spoken in words`(written: String, spoken: String) {
        assertEquals(spoken, SpokenText.normalise(written))
    }

    /** A line break is a pause, not part of an amount: the number before it and the word after it stay apart. */
    @Test
    fun `an amount does not reach across a line break`() {
        assertEquals("Serves 4\n- 2 eggs", SpokenText.normalise("Serves 4\n- 2 eggs"))
        assertEquals("Makes 2\nhalf a cup sugar", SpokenText.normalise("Makes 2\n1/2 cup sugar"))
        assertEquals("Salt: a half\nOnion: 1", SpokenText.normalise("Salt: 1/2\nOnion: 1"))
    }

    /** A long run of digits, such as a pasted number, is handled in time, not one pass of the text per digit. */
    @Test
    fun `a long run of digits is quick`() {
        assertTimeoutPreemptively(Duration.ofSeconds(5)) { SpokenText.normalise("1".repeat(50_000) + " cup") }
    }

    /**
     * Lines as the chat models wrote them for the sample, and the recipes in its tests: once normalised, no digit/digit
     * fraction, fraction glyph or bare unit abbreviation is left for the speech model.
     */
    @Test
    fun `no fraction, glyph or abbreviation survives in real recipes and scripts`() {
        val written = listOf(
            "You will need: 1 cup rice, 2 eggs, 1/4 cup pickles (diced), 1 lemon (juiced), 1 tablespoon oil, 1 teaspoon salt, 1/2 teaspoon flour.",
            "2 eggs, 1/2 cup grated cheese, 1 tomato, diced, 1/2 cup carrots, grated, 2 tablespoons olive oil, 1/4 teaspoon salt, 1/8 teaspoon black pepper",
            "pour egg mixture into the pan with tomatoes and cook for 2-3 minutes until set.",
            "Okay, so: 2 eggs, 1/2 cup grated cheese, 1 tomato, diced. Step one... heat olive oil in a non-stick pan over medium heat.",
            "one-half teaspoon mustard powder, 1/2 cup flour. Step three... stir in flour and cook for 1 min.",
            "Preheat to 200°C. Add 1½ tbsp butter, 250 g mushrooms and ¾ tsp thyme; simmer 10-12 mins, then 1 hr in the oven.",
            Recipe("Spinach and cheddar omelette", listOf("3 eggs", "a handful of spinach", "30 g cheddar"),
                listOf("Beat the eggs.", "Wilt the spinach.", "Cook the omelette and fold in the cheese."), 15).spoken(),
        )
        val left = Regex("\\d\\s*/\\s*\\d|[½¼¾⅓⅔⅛⅜⅝⅞⅕⁄]|\\d\\s*(tbsp|tbs|tsp|kg|g|ml|l|°C|°F|mins?|hrs?)\\b", RegexOption.IGNORE_CASE)
        for (line in written) {
            val spoken = SpokenText.normalise(line)
            assertFalse(left.containsMatchIn(spoken), spoken)
        }
    }
}
