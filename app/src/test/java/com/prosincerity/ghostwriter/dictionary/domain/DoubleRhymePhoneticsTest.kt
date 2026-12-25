package com.prosincerity.ghostwriter.dictionary.domain

import org.junit.Assert.*
import org.junit.Test

class DoubleRhymePhoneticsTest {
    @Test fun joinedAndSeparateVocalizedRFieldsMatchConsonantalRInEitherDirection() {
        val matcher = DoubleRhymePhonetics.Matcher(listOf("[ˈfeːʁtu]"))
        assertTrue("u ɐ̯ eː" in matcher.indexKeys())
        for (ipa in listOf("[ˈbeːɐ̯tu]", "[ˈbeː.ɐ̯tu]")) {
            assertEquals(ipa, 0, matcher.distance(ipa))
            assertTrue("u eː" in DoubleRhymePhonetics.indexKeys(listOf(ipa)))
        }
    }

    @Test fun affricateCostsAccountForBothConsonantSounds() {
        val matcher = DoubleRhymePhonetics.Matcher(listOf("/klɔx/"))
        val simple = requireNotNull(matcher.score(requireNotNull(DoubleRhymePhonetics.keys("/pʁɔn/"))))
        val affricate = requireNotNull(matcher.score(requireNotNull(DoubleRhymePhonetics.keys("/pʁɔt͡s/"))))
        assertTrue(simple.cost < affricate.cost)
        assertEquals(2, simple.legacyDistance)
        assertEquals(2, affricate.legacyDistance)
    }

    @Test fun storedCandidatesAgreeWithParsedScoresAcrossVariants() {
        val matcher = DoubleRhymePhonetics.Matcher(listOf("/ˈbandə/", "/ˈblaɪbə/"))
        for (ipa in listOf("/ˈʃandə/", "/ˈkantə/", "/ˈkapə/", "/ˈblaɪ̯bə/", "/ˈzaɪtn̩/", "nˈɑːmə", "/ˈbʊntə/")) {
            val stored = requireNotNull(IpaSearchKeys.fromIpa(ipa, "de"))
            val normalized = DoubleRhymePhonetics.normalized(stored)
            assertEquals(ipa, matcher.distance(ipa), matcher.distance(normalized))
        }
    }

    @Test fun normalizingStoredSyllabicConsonantsRestoresEachSchwa() {
        val stored = IpaSearchKeys.Keys(listOf("ɑ", "l̩", "m̩", "n̩"), "", "ɑ")
        val normalized = DoubleRhymePhonetics.normalized(stored)
        assertEquals(listOf("a", "ə", "l", "ə", "m", "ə", "n"), normalized.tokens)
        assertEquals("ə ə ə a", normalized.assonance)
    }

    @Test fun multiVowelAnchorsRejectSingleVowelCandidates() {
        val matcher = DoubleRhymePhonetics.Matcher(listOf("/ˈbandə/"))

        assertFalse(matcher.matchesVowels("/ˈban/"))
        assertNull(matcher.distance("/ˈban/"))
        assertEquals(2, matcher.distance("/ˈkapə/"))
    }

    @Test fun multiVowelAnchorsRejectTinyRimesDespiteCompleteVowelAgreement() {
        assertNull(DoubleRhymePhonetics.distance(listOf("/ˈbandə/"), "/baˈtə/"))
        assertNull(DoubleRhymePhonetics.distance(listOf("/ˈbandə/"), "/ˈaə/"))
        assertNull(DoubleRhymePhonetics.distance(listOf("/baˈtə/"), "/kaˈtə/"))
    }

    @Test fun shortMonosyllableAnchorsStillMatchShortRhymes() {
        assertEquals(0, DoubleRhymePhonetics.distance(listOf("/ˈkat/"), "/ˈhat/"))
        assertEquals(0, DoubleRhymePhonetics.distance(listOf("/ˈa/"), "/ˈba/"))
        assertNull(DoubleRhymePhonetics.distance(listOf("/ˈʃtʁampfst/"), "/ˈat/"))
    }

    @Test fun matcherParsesEachPronunciationOnlyOnceIncludingInvalidInput() {
        val calls = mutableMapOf<String, Int>()
        val query = "/ˈbandə/"
        val candidate = "/ˈkantə/"
        val matcher = DoubleRhymePhonetics.Matcher(listOf(query, query)) {
            calls[it] = calls.getOrDefault(it, 0) + 1
            DoubleRhymePhonetics.keys(it)
        }
        repeat(3) {
            assertTrue(matcher.matchesVowels(candidate))
            assertEquals(1, matcher.distance(candidate))
            assertFalse(matcher.matchesVowels("☃"))
            assertNull(matcher.distance("☃"))
        }
        assertEquals(mapOf(query to 1, candidate to 1, "☃" to 1), calls)
    }
    @Test fun ranksExactBeforeVoicingBeforeLooseMatches() {
        assertEquals(0, DoubleRhymePhonetics.distance(listOf("/ˈbandə/"), "/ˈʃandə/"))
        assertEquals(1, DoubleRhymePhonetics.distance(listOf("/ˈʃtʁaːsən/"), "/ˈnaːzən/"))
        assertEquals(1, DoubleRhymePhonetics.distance(listOf("/ˈbandə/"), "/ˈkantə/"))
        assertEquals(2, DoubleRhymePhonetics.distance(listOf("/ˈbandə/"), "/ˈkapə/"))
        assertNull(DoubleRhymePhonetics.distance(listOf("/ˈbandə/"), "/ˈbʊntə/"))
    }
    @Test fun recognizesSyllabicConsonantsAndDiphthongVariants() {
        assertEquals(2, DoubleRhymePhonetics.distance(listOf("/ˈblaɪ̯bə/"), "/ˈzaɪtn̩/"))
        assertTrue("aɪ̯" in DoubleRhymePhonetics.indexKeys(listOf("/ˈblaɪbə/")))
        assertTrue("ə aɪ" in DoubleRhymePhonetics.indexKeys(listOf("/ˈzaɪtn̩/")))
    }
    @Test fun rejectsInvalidOrUnstressedAmbiguousPronunciations() {
        assertNull(DoubleRhymePhonetics.distance(listOf("☃", "bandə"), "/ˈkantə/"))
        assertNull(DoubleRhymePhonetics.distance(emptyList(), "/ˈkantə/"))
        assertNull(DoubleRhymePhonetics.distance(listOf("/ˈbandə/"), "☃"))
        assertEquals(emptySet<String>(), DoubleRhymePhonetics.indexKeys(listOf("☃")))
    }

    @Test fun matchesEspeakOpenAWithWiktionaryOpenA() {
        assertEquals(2, DoubleRhymePhonetics.distance(listOf("/ˈʃtʁaːsə/"), "nˈɑːmə"))
        val keys = DoubleRhymePhonetics.indexKeys(listOf("/ˈʃtʁaːsə/"))
        assertTrue("ə aː" in keys)
        assertTrue("ə ɑː" in keys)
    }
}
