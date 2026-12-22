package com.prosincerity.ghostwriter.dictionary.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DictionaryHeadwordTest {
    @Test
    fun appliesProducerNormalization() {
        assertEquals("d'accord", DictionaryHeadword.normalize("d’accord"))
        assertEquals("May-December", DictionaryHeadword.normalize("May–December"))
        assertEquals("CO2", DictionaryHeadword.normalize("CO₂"))
        assertEquals("software", DictionaryHeadword.normalize("soft\u00adware"))
        assertEquals("", DictionaryHeadword.normalize("\u00ad"))
    }

    @Test
    fun lookupChecksEligibilityBeforeAndAfterCaseConversion() {
        assertNull(DictionaryHeadword.normalizedEligible("I", "tr"))
        assertNull(DictionaryHeadword.normalizedEligible("İZ", "en"))
        assertEquals("iz", DictionaryHeadword.normalizedEligible("İZ", "tr"))
        assertEquals("ab", DictionaryHeadword.normalizedEligible("A\u00adB", "en"))
    }

    @Test
    fun acceptsProducerEligibleHeadwords() {
        listOf("Hawaiʻian", "7", "äußerst", "CO2").forEach {
            assertTrue(it, DictionaryHeadword.eligible(it))
        }
    }

    @Test
    fun rejectsProducerIneligibleHeadwords() {
        listOf("", "t.b.a", "rock&roll", "don\'t", "100%", "AC/DC", "ü", "ß", "zyg-", "Dr.", "a..b", "a-7", "rock&", "tw*t", "email@example.com",
            "AC/", "/DC", "100%off", "%100", "C+17", "+C", "two words", "snow☃man",
            "rock''roll").forEach {
            assertFalse(it, DictionaryHeadword.eligible(it))
        }
    }

    @Test
    fun punctuationIsRejectedIncludingTrailingPlusRuns() {
        listOf("C+", "C++", "grade" + "+".repeat(10_000), "a-b++").forEach {
            assertFalse(it, DictionaryHeadword.eligible(it))
        }
        listOf("+", "++", "7++", "C++17", "C++D+", "C++ ", "a..b++", "C'++").forEach {
            assertFalse(it, DictionaryHeadword.eligible(it))
        }
    }
}
