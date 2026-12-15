package com.prosincerity.ghostwriter.dictionary.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class CompoundRhymeFilterTest {
    private fun entry(word: String, ipa: String) = CompoundRhymeFilter.Entry(word, ipa)

    @Test
    fun unsupportedGermanSplitsAreNotUsedForIdentityFiltering() {
        assertEquals(emptySet<String>(), CompoundRhymeFilter.excludedWords(
            listOf(entry("Handschuh", "/ˈhantˌʃuː/")),
            listOf(entry("Schuh", "/ˈʃuː/")), "de"))
    }

    @Test
    fun handschuhIsAnIdentityCompoundWhenItsPartsAreAttested() {
        val splitter = GermanDecompounder { it in setOf("hand", "schuh") }
        assertEquals(setOf("Handschuh"), CompoundRhymeFilter.excludedWords(
            listOf(entry("Handschuh", "/ˈhantˌʃuː/")),
            listOf(entry("Schuh", "/ˈʃuː/")), "de", splitter::decompound))
    }

    @Test
    fun removesCompoundWhenStandaloneEndingIsAlsoReturned() {
        val results = listOf(
            entry("point", "/ˈpɔɪnt/"),
            entry("checkpoint", "/ˈtʃɛkpɔɪnt/"),
            entry("joint", "/ˈdʒɔɪnt/"),
            entry("at", "/æt/"),
            entry("bat", "/bæt/"),
        )

        assertEquals(setOf("checkpoint"), CompoundRhymeFilter.excludedWords(results, emptyList(), "en"))
        assertEquals(emptySet<String>(), CompoundRhymeFilter.excludedWords(
            listOf(results[1]), emptyList(), "en"))
    }

    @Test
    fun queryWordAlsoCountsAsStandaloneEnding() {
        assertEquals(setOf("checkpoint"), CompoundRhymeFilter.excludedWords(
            listOf(entry("checkpoint", "/ˈtʃɛkpɔɪnt/")),
            listOf(entry("point", "/ˈpɔɪnt/")), "en"))
    }

    @Test
    fun laterMatchesDoNotChangeEarlierPageExclusions() {
        val firstPage = listOf(entry("checkpoint", "/ˈtʃɛkpɔɪnt/"))
        assertEquals(emptySet<String>(), CompoundRhymeFilter.excludedWords(firstPage, emptyList(), "en"))
        assertEquals(emptySet<String>(), CompoundRhymeFilter.excludedWords(
            firstPage + entry("point", "/ˈpɔɪnt/"), emptyList(), "en"))
    }

    @Test
    fun germanDerivationsAreNotCompoundsDespiteMatchingSuffixes() {
        assertEquals(emptySet<String>(), CompoundRhymeFilter.excludedWords(
            listOf(
                entry("Schaft", "/ʃaft/"),
                entry("Anwaltschaft", "/ˈanvaltʃaft/"),
                entry("Wissenschaft", "/ˈvɪsn̩ʃaft/"),
            ), emptyList(), "de"))
    }

    @Test
    fun germanCompoundsWithDifferentModifiersShareAnIdentityHead() {
        val splitter = GermanDecompounder { it in setOf("straße", "seite", "land") }
        val head = requireNotNull(IpaSearchKeys.fromIpa("/ˈʃtʁaːsə/", "de"))
        assertEquals(setOf("Seitenstraße"), CompoundRhymeFilter.excludedWords(
            listOf(entry("Seitenstraße", "/ˈzaɪtn̩ˌʃtʁaːsə/")),
            listOf(entry("Landstraße", "/ˈlantˌʃtʁaːsə/")), "de", splitter::decompound,
            headPronunciations = { if (it == "straße") listOf(head) else emptyList() },
        ))
    }

    @Test
    fun germanRhymeExcludesAnIntactEndingWithAnUnlistedModifier() {
        val splitter = GermanDecompounder { it == "zelle" }
        val results = listOf(
            entry("Protozelle", "/pʁoːtoˈt͡sɛlə/"), entry("Endozelle", "/ɛndoˈt͡sɛlə/"),
            entry("Welle", "/ˈvɛlə/"),
        )

        assertEquals(setOf("Protozelle", "Endozelle"), CompoundRhymeFilter.excludedWords(
            results, listOf(entry("Zelle", "/ˈt͡sɛlə/")), "de", splitter::decompound,
        ))
    }

    @Test
    fun germanRhymeKeepsTheSameWrittenEndingWhenItsOnsetDiffers() {
        val results = listOf(entry("Neurozelle", "/nɔʏ̯ʁoˈsɛlə/"))

        assertEquals(emptySet<String>(), CompoundRhymeFilter.excludedWords(
            results, listOf(entry("Zelle", "/ˈt͡sɛlə/")), "de",
        ))
    }

    @Test
    fun germanRhymeKeepsWordsWhenGuessedHeadPronunciationDiffers() {
        val splitter = GermanDecompounder { it in setOf("sä", "mäh", "näh", "en") }
        val head = requireNotNull(IpaSearchKeys.fromIpa("/ˈeːn/", "de"))
        val results = listOf(entry("Mähen", "/ˈmɛːən/"), entry("Nähen", "/ˈnɛːən/"))

        assertEquals(emptySet<String>(), CompoundRhymeFilter.excludedWords(
            results, listOf(entry("Säen", "/ˈzɛːən/")), "de", splitter::decompound,
            headPronunciations = { if (it == "en") listOf(head) else emptyList() },
        ))
    }

    @Test
    fun germanRhymeKeepsWordsWhenAGuessedHeadStartsInsideTheStressedSyllable() {
        val results = listOf(entry("Eile", "/ˈaɪ̯lə/"), entry("Meile", "/ˈmaɪ̯lə/"), entry("Dateile", "/daˈtaɪ̯lə/"))
        val splitter = GermanDecompounder { it in setOf("eile", "dat") }

        assertEquals(emptySet<String>(), CompoundRhymeFilter.excludedWords(
            results, listOf(entry("Zeile", "/ˈt͡saɪ̯lə/")), "de", splitter::decompound,
        ))
    }

    @Test
    fun germanRhymeKeepsDerivedVerbsWithUnstressedPrefixes() {
        val results = listOf(entry("Nähen", "/ˈnɛːən/"), entry("Vernähen", "/fɛɐ̯ˈnɛːən/"))
        val splitter = GermanDecompounder { it in setOf("ver", "nähen") }

        assertEquals(emptySet<String>(), CompoundRhymeFilter.excludedWords(
            results, listOf(entry("Säen", "/ˈzɛːən/")), "de", splitter::decompound,
        ))
    }

    @Test
    fun germanRhymeKeepsPrefixedSecondPersonVerbForms() {
        val results = listOf(entry("Nähst", "/ˈnɛːst/"), entry("Vernähst", "/fɛɐ̯ˈnɛːst/"))
        val splitter = GermanDecompounder { it in setOf("ver", "nähst") }

        assertEquals(emptySet<String>(), CompoundRhymeFilter.excludedWords(
            results, listOf(entry("Mähst", "/ˈmɛːst/")), "de", splitter::decompound,
        ))
    }

    @Test
    fun germanRhymeKeepsWordsWithAnUnstressedVerbPrefixAcrossInflections() {
        val forms = listOf(
            Triple(entry("Wehe", "/ˈveːə/"), entry("Verwehe", "/fɛɐ̯ˈveːə/"), entry("Flehe", "/ˈfleːə/")),
            Triple(entry("Weht", "/ˈveːt/"), entry("Verweht", "/fɛɐ̯ˈveːt/"), entry("Fleht", "/ˈfleːt/")),
            Triple(entry("Schlief", "/ˈʃliːf/"), entry("Verschlief", "/fɛɐ̯ˈʃliːf/"), entry("Rief", "/ˈʁiːf/")),
        )
        for ((base, prefixed, query) in forms) {
            assertEquals(prefixed.word, emptySet<String>(), CompoundRhymeFilter.excludedWords(
                listOf(base, prefixed), listOf(query), "de",
            ))
        }
    }

    @Test
    fun germanRhymeStillOmitsACompoundWithAStressedPrefix() {
        val splitter = GermanDecompounder { it in setOf("über", "kraft") }

        assertEquals(setOf("Überkraft"), CompoundRhymeFilter.excludedWords(
            listOf(entry("Überkraft", "/ˈyːbɐˌkʁaft/")), listOf(entry("Kraft", "/ˈkʁaft/")),
            "de", splitter::decompound,
        ))
    }

    @Test
    fun germanRhymeKeepsDistinctWordsSharingOnlyADiphthong() {
        val splitter = GermanDecompounder { it in setOf("ei", "drucker", "fischer") }
        val results = listOf(
            entry("Ei", "/aɪ̯/"), entry("Druckerei", "/dʁʊkəˈʁaɪ̯/"), entry("Fischerei", "/fɪʃəˈʁaɪ̯/"),
        )

        assertEquals(emptySet<String>(), CompoundRhymeFilter.excludedWords(
            results, listOf(entry("Bäckerei", "/bɛkəˈʁaɪ̯/")), "de", splitter::decompound,
        ))
    }

    @Test
    fun invalidPronunciationsDoNotExcludeOtherwiseValidCandidates() {
        assertEquals(emptySet<String>(), CompoundRhymeFilter.excludedWords(
            listOf(entry("checkpoint", "/ˈtʃɛkpɔɪnt/"), entry("invalid", "/☃/")),
            listOf(entry("point", "/☃/")), "en"))
    }

    @Test
    fun endingWithoutARimeDoesNotExcludeACompound() {
        assertEquals(emptySet<String>(), CompoundRhymeFilter.excludedWords(
            listOf(entry("ohmm", "/ˈohm/")), listOf(entry("hmm", "/hm/")), "en"))
    }

    @Test
    fun sharedSpellingWithADifferentPronunciationIsKept() {
        assertEquals(emptySet<String>(), CompoundRhymeFilter.excludedWords(
            listOf(entry("checkpoint", "/ˈtʃɛkpɔɪnt/")),
            listOf(entry("point", "/ˈpɪnt/")), "en"))
    }

    @Test
    fun prefixMustContainAVowelToCountAsARepeatedCompoundEnding() {
        assertEquals(emptySet<String>(), CompoundRhymeFilter.excludedWords(
            listOf(entry("repoint", "/ˈpɔɪnt/"), entry("overat", "/æt/")),
            listOf(entry("point", "/ˈpɔɪnt/"), entry("at", "/æt/")), "en"))
    }

    @Test
    fun anyMatchingPronunciationOfTheStandaloneEndingCanExcludeACompound() {
        assertEquals(setOf("checkpoint"), CompoundRhymeFilter.excludedWords(
            listOf(entry("checkpoint", "/ˈtʃɛkpɔɪnt/")),
            listOf(entry("point", "/ˈpɪnt/"), entry("point", "/ˈpɔɪnt/")), "en"))
    }
}
