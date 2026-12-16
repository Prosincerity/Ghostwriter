package com.prosincerity.ghostwriter.dictionary.domain

import org.junit.Assert.*
import org.junit.Test

class IpaKeyCodecTest {
    @Test fun reproducesFormatThreeProducerExamplesInBothDirections() {
        val fixtures = listOf(
            Triple("en", "[ˈhæmɚ]", "[ ɚ m æ ˈh ]"),
            Triple("en", "[a  b]", "[ b \\u{20} \\u{20} a ]"),
            Triple("en", "[ˈha\u0303t]", "[ t a\u0303 ˈh ]"),
            Triple("en", "/ˈaɪ/", "/ ˈaɪ /"),
            Triple("de", "/ast/", "/ t s a /"),
            Triple("de", "/ats/", "/ ts a /"),
            Triple("de", "ˈp⁽ʲ⁾͡fa", "a ˈp⁽ʲ⁾͡f"),
            Triple("de", "ˈk͡p⁽ʲ⁾‍wa", "a ˈk͡p⁽ʲ⁾‍w"),
            Triple("en", "t ̪͜sa", "a t\\u{20}̪͜s"),
            Triple("tr", "/t͡ʃoˈd͡ʒuk/", "/ k u ˈd͡ʒ o t͡ʃ /"),
            Triple("tr", "sɯfˈɯr bˈir", "r ˈi b \\u{20} r ˈɯ f ɯ s"),
            Triple("tr", "aɪʦʧʤ", "ʤ ʧ ʦ ɪ a"),
        )
        for ((language, ipa, key) in fixtures) {
            assertEquals(ipa, key, IpaKeyCodec.serialize(IpaKeyCodec.tokenize(ipa, language)))
            assertEquals(ipa, IpaKeyCodec.tokens(key).joinToString(""))
        }
        assertEquals("ã", IpaSearchKeys.fromIpa("[ˈha\u0303t]", "en")!!.assonance)
        assertEquals("u o", IpaSearchKeys.fromIpa("/t͡ʃoˈd͡ʒuk/", "tr")!!.assonance)
    }

    @Test fun espeakBoundariesRequireAnExactReferenceMatch() {
        val marked = " ˈa_p_f_ə_l\n"
        fun key(ipa: String) = IpaSearchKeys.fromIpa(ipa, "de", true, marked)!!.reversed
        assertEquals("l ə f p ˈa", key("ˈapfəl"))
        assertEquals("l ɛ pf ˈa", key("ˈapfɛl"))
        assertEquals("l _ ə _ f _ p _ ˈa", key("ˈa_p_f_ə_l"))
        assertEquals("ts ‌ a", key("a‌ts"))
    }

    @Test fun escapesAreDecodedOnceAndDelimitersMirrorOnlyAsWholeFields() {
        val tokens = listOf("[", "(", "\\u{20}", " ", "\u2002", "\\", "😃", "a⁽ʲ⁾", ")", "]")
        assertEquals(tokens, IpaKeyCodec.tokens(IpaKeyCodec.serialize(tokens)))
        for (invalid in listOf(" ", " a", "a ", "a  b", "a\tb", "a\u00a0", "\u0085", "\\q", "\\u{61}", "\\u{020}", "\\u{110000}")) {
            assertThrows(IllegalArgumentException::class.java) { IpaKeyCodec.tokens(invalid) }
        }
    }

    @Test fun lookupUsesTheProducerAlphabetAndLocalCaseRules() {
        assertEquals("ışık", DictionaryHeadword.normalizedEligible("IŞIK", "tr"))
        assertEquals("izmir", DictionaryHeadword.normalizedEligible("İZMİR", "tr"))
        assertEquals("straße", DictionaryHeadword.normalizedEligible("STRAẞE", "de"))
        assertEquals("café2", DictionaryHeadword.normalizedEligible("CAFE\u0301₂", "en"))
        assertNull(DictionaryHeadword.normalizedEligible("don't", "en"))
    }
}
