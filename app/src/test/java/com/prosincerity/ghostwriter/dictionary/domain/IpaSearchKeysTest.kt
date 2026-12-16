package com.prosincerity.ghostwriter.dictionary.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IpaSearchKeysTest {
    @Test
    fun vowelClassificationRetainsAccentsPrefixesAndModifiedAffricates() {
        for (language in listOf("en", "de", "tr")) {
            for (vowel in listOf("a", "áː", "ã", "ʰaː", "øː", "ʷə", "i̯")) {
                val keys = IpaSearchKeys.fromIpa("/$vowel/", language)!!
                assertEquals("$language $vowel", keys.tokens.single(), keys.assonance)
            }
            assertEquals(false, IpaSearchKeys.hasVowel(listOf("ʰkː", "t͡s", "ʃ", "ˈ", "↗"), language))
        }
        assertEquals(listOf("t͡s", "aɪ̯", "t"), IpaSearchKeys.fromIpa("/t͡saɪ̯t/", "de")!!.tokens)
    }
    @Test
    fun matchesProducerTokenFixtures() {
        val fixtures = listOf(
            Triple("en", "[ˈtʃɝːtʃ]", listOf("ˈ", "tʃ", "ɝː", "tʃ")),
            Triple("en", "/ˈkʰæt̚/", listOf("ˈ", "kʰ", "æ", "t̚")),
            Triple("de", "/ˈkat͡sə/", listOf("ˈ", "k", "a", "t͡s", "ə")),
            Triple("de", "/tyːɐ̯/", listOf("t", "yːɐ̯")),
            Triple("tr", "/t͡ʃoˈd͡ʒuːk/", listOf("t͡ʃ", "o", "ˈ", "d͡ʒ", "uː", "k")),
            Triple("tr", "/áː/", listOf("áː")),
            Triple("tr", "/ʃe.ɾi.ˈˤat/", listOf("ʃ", "e", "ɾ", "i", "ˈ", "ˤa", "t")),
            Triple("en", "[ˈkɪtn ̩]", listOf("ˈ", "k", "ɪ", "t", "n ̩")),
            Triple("de", "[kɪnt⁀ʊnt ‖ ↗a]", listOf("k", "ɪ", "n", "t", "ʊ", "n", "t", "a")),
            Triple("en", "⫽tai̯²⁴⁻²¹ p⁽ʲ⁾il↗︎⫽", listOf("t", "ai̯", "p⁽ʲ⁾", "i", "l")),
        )
        fixtures.forEach { (language, ipa, expected) ->
            assertEquals("$language $ipa", expected, IpaSearchKeys.fromIpa(ipa, language)?.tokens)
        }
    }

    @Test
    fun reversedKeysMatchProducerFixtures() {
        val examples = listOf(
            Triple("en", "/ˈkæt/", "/ t æ ˈk /" to "æ"),
            Triple("de", "/ˈhaʊs/", "/ s aʊ ˈh /" to "aʊ"),
            Triple("tr", "/biˈlec/", "/ c e ˈl i b /" to "e i"),
            Triple("en", "/ˈfoʊtoʊˈgræf/", "/ f æ r ˈg oʊ t oʊ ˈf /" to "æ oʊ oʊ"),
        )
        examples.forEach { (language, ipa, expected) ->
            val keys = IpaSearchKeys.fromIpa(ipa, language)
            assertEquals(expected.first, keys?.reversed)
            assertEquals(expected.second, keys?.assonance)
        }
    }

    @Test
    fun rimeStartsAtPrimaryStressedVowel() {
        val keys = IpaSearchKeys.fromIpa("/ˈkæt/", "en")!!
        assertEquals(listOf("æ", "t"), IpaSearchKeys.rimeTokens(keys, "en"))
        assertEquals(listOf("aɪ", "t", "ɪ", "ŋ"),
            IpaSearchKeys.rimeTokens(IpaSearchKeys.fromIpa("/ˈɹaɪtɪŋ/", "en")!!, "en"))
        assertEquals(listOf("ɪ", "ŋ"),
            IpaSearchKeys.rimeTokens(IpaSearchKeys.fromIpa("/ɹaɪˈtɪŋ/", "en")!!, "en"))
        assertEquals(emptyList<String>(), IpaSearchKeys.assonanceFallbacks(keys))
        assertEquals(listOf("æ", "t"),
            IpaSearchKeys.rimeTokens(IpaSearchKeys.fromIpa("/kæt/", "en")!!, "en"))
        assertNull(IpaSearchKeys.rimeTokens(IpaSearchKeys.fromIpa("/kætɪŋ/", "en")!!, "en"))
        assertNull(IpaSearchKeys.fromIpa("/ˈa☃̃/", "en"))
        assertNull(IpaSearchKeys.fromIpa("/a/", "fr"))
    }

    @Test
    fun exactRimeRejectsSharedUnstressedEnding() {
        fun rime(ipa: String) = IpaSearchKeys.rimeTokens(IpaSearchKeys.fromIpa(ipa, "en")!!, "en")

        assertEquals(rime("/ˈɹaɪtɪŋ/"), rime("/ˈlaɪtɪŋ/"))
        assertNotEquals(rime("/ˈɹaɪtɪŋ/"), rime("/ˈsɪŋ/"))
        assertNotEquals(rime("/ˈɹaɪtɪŋ/"), rime("/ˈbeɪtɪŋ/"))
    }

    @Test
    fun unstressedGermanMonosyllablesUseTheirOnlyVowel() {
        fun rime(ipa: String) = IpaSearchKeys.rimeTokens(IpaSearchKeys.fromIpa(ipa, "de")!!, "de")

        assertEquals(listOf("a", "f", "t"), rime("/kʁaft/"))
        assertEquals(rime("/kʁaft/"), rime("/zaft/"))
        assertEquals(rime("/kʁaft/"), rime("[ʃaft]"))
        assertEquals(rime("/kʁaft/"), rime("[paft]"))
    }

    @Test
    fun suffixStagesKeepWholeShortWordsAndTwoVowelsForLongWords() {
        val writing = IpaSearchKeys.fromIpa("/ˈɹaɪtɪŋ/", "en")!!
        assertEquals(listOf(listOf("aɪ", "t", "ɪ", "ŋ")), IpaSearchKeys.phonemeSuffixes(writing, "en"))
        val longWord = IpaSearchKeys.fromIpa("/ˈkatɪŋab/", "en")!!
        assertEquals(listOf(5, 4), IpaSearchKeys.phonemeSuffixes(longWord, "en").map { it.size })
        assertEquals(listOf(listOf("a")), IpaSearchKeys.phonemeSuffixes(IpaSearchKeys.fromIpa("/a/", "en")!!, "en"))
        assertEquals(listOf(listOf("æ", "t")), IpaSearchKeys.phonemeSuffixes(IpaSearchKeys.fromIpa("/æt/", "en")!!, "en"))
        assertEquals(listOf(listOf("p", "ɔɪ", "n", "t")), IpaSearchKeys.phonemeSuffixes(
            IpaSearchKeys.fromIpa("/pɔɪnt/", "en")!!, "en"))
        assertEquals(listOf(listOf("f", "l", "æ", "t")), IpaSearchKeys.phonemeSuffixes(
            IpaSearchKeys.fromIpa("/flæt/", "en")!!, "en"))
        assertEquals(listOf(listOf("k", "æ", "t")), IpaSearchKeys.phonemeSuffixes(
            IpaSearchKeys.fromIpa("/kæt/", "en")!!, "en"))
        assertEquals(listOf(listOf("ʊ", "n", "t")), IpaSearchKeys.phonemeSuffixes(
            IpaSearchKeys.fromIpa("/ʊnt/", "de")!!, "de"))
    }

    @Test
    fun storedFieldsRetainStressAndIgnoreLanguageSwitchesAndEscapedSpaces() {
        val key = IpaKeyCodec.serialize(listOf("[", "(en-us)", "ˌˈb", " ", "aɪ", "ˌ", "t", "]"))
        assertEquals(listOf("ˌ", "ˈ", "b", "aɪ", "ˌ", "t"), IpaSearchKeys.stored(key, "").tokens)
    }

    @Test
    fun longConsonantTailExtendsOnlyOneTierToReachBothVowels() {
        val sounds = listOf("a", "ə") + List(100) { "t" }
        val keys = IpaSearchKeys.Keys(sounds, "", "")
        assertEquals(listOf(sounds), IpaSearchKeys.phonemeSuffixes(keys, "en"))
        assertEquals(emptyList<List<String>>(), IpaSearchKeys.phonemeSuffixes(keys, "unknown"))
        assertEquals(emptyList<List<String>>(), IpaSearchKeys.phonemeSuffixes(keys.copy(tokens = sounds.drop(2)), "en"))
    }

    @Test
    fun suffixStagesHandleOddAndEvenPhonemeCounts() {
        listOf(5 to listOf(3), 6 to listOf(4), 7 to listOf(5, 3), 8 to listOf(6, 4))
            .forEach { (count, expectedLengths) ->
                val keys = IpaSearchKeys.fromIpa("/${"b".repeat(count - 2)}ab/", "en")!!
                assertEquals("$count phonemes", expectedLengths,
                    IpaSearchKeys.phonemeSuffixes(keys, "en").map { it.size })
            }
    }

    @Test
    fun matchMinimumCountsPhonemesAndVowelsRatherThanEncodedCharacters() {
        fun minimum(ipa: String) = IpaSearchKeys.matchMinimum(IpaSearchKeys.fromIpa(ipa, "en")!!, "en")

        assertEquals(IpaSearchKeys.MatchMinimum(1, 1), minimum("/ˈt͡ʃʰaɪːt˥/"))
        assertEquals(IpaSearchKeys.MatchMinimum(1, 1), minimum("/ˈflæt/"))
        assertEquals(IpaSearchKeys.MatchMinimum(3, 1), minimum("/ˈsplæt/"))
        assertEquals(IpaSearchKeys.MatchMinimum(3, 2), minimum("/ˈkata/"))
        assertEquals(false, minimum("/ˈkata/").accepts(listOf("a", "t"), "en"))
        assertEquals(false, minimum("/ˈkata/").accepts(listOf("a", "a", "ˈ", "˥"), "en"))
        assertEquals(true, minimum("/ˈkata/").accepts(listOf("a", "t", "a"), "en"))
        assertEquals(emptyList<List<String>>(), IpaSearchKeys.phonemeSuffixes(
            IpaSearchKeys.fromIpa("/ae/", "en")!!, "en"))
    }

    @Test
    fun assonanceFallbacksDropOneVowelAtATimeThroughTwo() {
        fun fallbacks(ipa: String) =
            IpaSearchKeys.assonanceFallbacks(IpaSearchKeys.fromIpa(ipa, "en")!!)

        assertEquals(emptyList<String>(), fallbacks("/b/"))
        assertEquals(emptyList<String>(), fallbacks("/a/"))
        assertEquals(emptyList<String>(), fallbacks("/ae/"))
        assertEquals(listOf("i e"), fallbacks("/aei/"))
        assertEquals(listOf("o i e", "o i"), fallbacks("/aeio/"))
        assertEquals(listOf("u o i e", "u o i", "u o"), fallbacks("/aeiou/"))
        assertEquals(listOf("æ u o i e", "æ u o i", "æ u o", "æ u"), fallbacks("/aeiouæ/"))
        assertEquals(listOf("ɒ æ u o i e", "ɒ æ u o i", "ɒ æ u o", "ɒ æ u", "ɒ æ"),
            fallbacks("/aeiouæɒ/"))
    }

    @Test
    fun assonanceFallbacksKeepDiphthongsAndVowelModifiersIntact() {
        val keys = IpaSearchKeys.fromIpa("/a.eɪ.oʊ.uː/", "en")!!
        assertEquals(listOf("uː oʊ eɪ", "uː oʊ"), IpaSearchKeys.assonanceFallbacks(keys))
    }

    @Test
    fun rejectsEmptyProsodyOnlyAndUnattachedModifierInput() {
        listOf("", "/[]/", "ˈˌ", "˥↗", "ː", "ʰ", "ˈːa", "↗ːa").forEach { ipa ->
            assertNull(ipa, IpaSearchKeys.fromIpa(ipa, "en"))
        }
    }

    @Test
    fun leadingAndTrailingModifiersStayWithTheirPhoneme() {
        assertEquals(listOf("ʰaː"), IpaSearchKeys.fromIpa("/ʰaː/", "en")!!.tokens)
        assertEquals("ʰaː", IpaSearchKeys.fromIpa("/ʰaː/", "en")!!.assonance)
        assertEquals(listOf("a ̃"), IpaSearchKeys.fromIpa("/a ̃/", "en")!!.tokens)
        assertNull(IpaSearchKeys.fromIpa("/a ʰ/", "en"))
    }

    @Test
    fun enclosingDiacriticIsPartOfTheVowelRatherThanAnotherPhoneme() {
        val keys = IpaSearchKeys.fromIpa("/a\u20dd/", "en")!!

        assertEquals(listOf("a\u20dd"), keys.tokens)
        assertEquals("a\u20dd", keys.assonance)
    }

    @Test
    fun secondaryStressProvidesARimeWhenThereIsNoPrimaryStress() {
        val keys = IpaSearchKeys.fromIpa("/kaˌtɛ/", "en")!!

        assertEquals(listOf("ɛ"), IpaSearchKeys.rimeTokens(keys, "en"))
    }

    @Test
    fun phonemeTokensRemoveStressAndToneMarkers() {
        val keys = IpaSearchKeys.fromIpa("/ˌa˥b/", "en")!!

        assertEquals(listOf("a", "b"), IpaSearchKeys.phonemeTokens(keys))
    }

    @Test
    fun unsupportedLanguageCannotProduceARimeOrReportAVowel() {
        val keys = IpaSearchKeys.fromIpa("/ˈkæt/", "en")!!

        assertNull(IpaSearchKeys.rimeTokens(keys, "fr"))
        assertEquals(false, IpaSearchKeys.hasVowel(keys.tokens, "fr"))
        assertEquals(false, IpaSearchKeys.hasVowel(listOf("k", "t"), "en"))
    }
}
