package org.nekomanga.mi.alternatives

import org.junit.Assert.*
import org.junit.Test

class TitleMatcherTest {
    private fun title(vararg names: String) = MatchMetadata(names.toList())

    @Test
    fun exactTitlesAndLocalizedAliasesSurviveWidthCaseAndPunctuation() {
        val original = title("Midnight Express", "Ночной экспресс", "真夜中の急行列車")
        for (name in
            listOf("Midnight Express", "ＭＩＤＮＩＧＨＴ—express!", "Ночной: Экспресс", "真夜中の急行列車")) {
            assertTrue(name, TitleMatcher.score(original, title(name)) >= 90)
        }
        assertEquals(0, TitleMatcher.score(title("..."), title("!!!")))
    }

    @Test
    fun scriptAndTypoMatchesNeedCorroborationForConfidence() {
        for ((a, b) in
            listOf(
                "Снежинка" to "Snezhinka",
                "Midnight Express" to "Midnigth Express",
                "真夜中の急行列車" to "真夜中の急光列車",
            )) {
            val left = title(a)
            val right = title(b)
            assertTrue(b, TitleMatcher.score(left, right) in 75..89)
            assertTrue(
                b,
                TitleMatcher.score(
                    left.copy(authors = "Aki Ito"),
                    right.copy(authors = "Ito Aki"),
                ) >= 90,
            )
        }
    }

    @Test
    fun shortNamesDoNotGainConfidenceFromYearAloneOrMatchByTypo() {
        val short = title("Ai").copy(year = 2020)
        assertTrue(TitleMatcher.score(short, short) in 75..89)
        assertTrue(TitleMatcher.score(short, title("Ao")) < 75)
        assertTrue(TitleMatcher.score(title("星"), title("星")) in 75..89)
    }

    @Test
    fun sharedAliasesCannotHideSequelsOrSpinOffs() {
        val original = title("Winter Garden", "冬の庭")
        for (suffix in listOf("2", "II", "Side Story", "Сезон 3", "After Dark")) {
            val sequel = title("Winter Garden $suffix", "冬の庭")
            assertTrue(suffix, TitleMatcher.score(original, sequel) < 75)
            assertTrue(suffix, TitleMatcher.score(sequel, original) < 75)
        }
    }

    @Test
    fun conflictingReliableIdOverridesBothExactTitleAndAnotherMatchingId() {
        val original =
            title("Winter Garden").copy(identifiers = mapOf("AniList" to "0042", "mal" to "17"))
        val translated = title("冬の庭").copy(identifiers = mapOf("al" to "42"))
        assertEquals(100, TitleMatcher.score(original, translated))
        val conflict = original.copy(identifiers = mapOf("al" to "42", "MyAnimeList" to "18"))
        assertEquals(0, TitleMatcher.score(original, conflict))
        assertEquals(
            0,
            TitleMatcher.score(original, translated.copy(identifiers = mapOf("al" to "0"))),
        )
    }

    @Test
    fun similarUnrelatedWorksStayBelowSuggestionThreshold() {
        val original = title("Winter Garden").copy(authors = "Aki Ito", year = 2020)
        assertTrue(TitleMatcher.score(original, title("Winter Guardian")) < 75)
        assertTrue(TitleMatcher.score(original, original.copy(authors = "Kai Mori")) < 75)
        assertTrue(TitleMatcher.score(original, original.copy(year = 1995)) < 75)
    }
}
