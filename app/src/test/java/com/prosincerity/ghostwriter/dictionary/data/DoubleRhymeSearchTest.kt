package com.prosincerity.ghostwriter.dictionary.data

import com.prosincerity.ghostwriter.dictionary.domain.IpaSearchKeys
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class DoubleRhymeSearchTest {
    @Test fun betterMatchingInflectionBeatsItsShorterStem() = runBlocking {
        val rows = listOf(row("Felduns", "[ˈfɛldʊns]"), row("Bol", "[boːl]"),
            row("Meldun", "[ˈmɛldʊn]"), row("Melduns", "[ˈmɛldʊns]"), row("Kol", "[koːl]"))
        val result = DictionarySearch(Fixture(rows)).search("Felduns Bol", "de", DictionarySearchMode.DOUBLE_RHYME)
        assertEquals("Melduns + Kol", result.matches.single().word)
        assertEquals(DoubleRhymeQuality.CLEAN, result.matches.single().doubleRhymeQuality)
    }

    @Test fun identicalRimePrefersTheSpellingWithoutAConflictingPronunciation() = runBlocking {
        val rows = listOf(row("Felduns", "[ˈfɛldʊns]"), row("Bol", "[boːl]"),
            row("Meldun", "[ˈmɛldʊn]"), row("Meldun", "[ˈmɛldʊns]"),
            row("Melduns", "[ˈmɛldʊns]"), row("Kol", "[koːl]"))
        val result = DictionarySearch(Fixture(rows)).search("Felduns Bol", "de", DictionarySearchMode.DOUBLE_RHYME)
        assertEquals("Melduns + Kol", result.matches.single().word)
    }

    @Test fun equalRimesPreferKeepingADistinctConsonantAtTheWordBoundary() = runBlocking {
        val rows = listOf(row("Felduns", "[ˈfɛldʊns]"), row("Bol", "[boːl]"),
            row("Melduns", "[ˈmɛldʊns]"), row("Ol", "[oːl]"),
            row("Sol", "[zoːl]"), row("Wol", "[voːl]"))
        val result = DictionarySearch(Fixture(rows)).search("Felduns Bol", "de", DictionarySearchMode.DOUBLE_RHYME)
        assertEquals("Melduns + Wol", result.matches.first().word)
    }

    @Test fun oneGlidingVowelCountsAsOneBeatInTheEndingSearch() = runBlocking {
        val rows = listOf(row("Felduns", "[ˈfɛldʊns]"), row("Bol", "[boːl]"),
            row("Moiduns", "[ˈmɔɪ̯dʊns]"), row("Kol", "[koːl]"))
        val result = DictionarySearch(Fixture(rows)).search("Felduns Bol", "de", DictionarySearchMode.DOUBLE_RHYME)
        assertEquals("Moiduns + Kol", result.matches.single().word)
        assertEquals(DoubleRhymeQuality.LOOSE, result.matches.single().doubleRhymeQuality)
    }

    @Test fun strongFinishAllowsVariationBeforeAnIntactClosedEnding() = runBlocking {
        val rows = listOf(row("Felduns", "[ˈfɛldʊns]"), row("Bol", "[boːl]"),
            row("Mesuns", "[ˈmɛsʊns]"), row("Kol", "[koːl]"))
        val result = DictionarySearch(Fixture(rows)).search("Felduns Bol", "de", DictionarySearchMode.DOUBLE_RHYME)
        assertEquals("Mesuns + Kol", result.matches.single().word)
        assertEquals(DoubleRhymeQuality.CLEAN, result.matches.single().doubleRhymeQuality)
    }

    @Test fun differentStressedVowelNeedsAnExactClosedEndingAndAClosePartner() = runBlocking {
        val rows = listOf(row("Felduns", "[ˈfɛldʊns]"), row("Bol", "[boːl]"),
            row("Wolduns", "[ˈvɔldʊns]"), row("Felt", "[fɛlt]"), row("Koldun", "[ˈkɔldʊn]"),
            row("Shift", "[kɔlˈdʊns]"), row("Longer", "[ˈkɔlədʊns]"), row("Kol", "[koːl]"))
        fun search(words: List<DictionaryMatch>) = DictionarySearch(Fixture(words))
        val found = search(rows).search("Felduns Bol", "de", DictionarySearchMode.DOUBLE_RHYME)
        assertEquals(listOf("Wolduns + Kol"), found.matches.map { it.word })
        assertEquals(DoubleRhymeQuality.LOOSE, found.matches.single().doubleRhymeQuality)
        val weak = search(rows.dropLast(1) + row("Kof", "[koːf]"))
            .search("Felduns Bol", "de", DictionarySearchMode.DOUBLE_RHYME)
        assertTrue(weak.matches.isEmpty())
    }

    @Test fun vocalizedRDoesNotIntroduceAnExtraSyllable() = runBlocking {
        val rows = listOf(row("Fertu", "[ˈfeːɐ̯tu]"), row("Mel", "[mɛl]"),
            row("Bertu", "[ˈbeːʁtu]"), row("Fereru", "[ˈfeːɐʁu]"), row("Zel", "[zɛl]"),
            row("Rel", "[ʁɛl]"))
        val result = DictionarySearch(Fixture(rows)).search("Fertu Mel", "de", DictionarySearchMode.DOUBLE_RHYME)
        val clean = result.matches.filter { it.doubleRhymeQuality == DoubleRhymeQuality.CLEAN }
        assertTrue(clean.any { "Bertu" in it.components })
        assertFalse(clean.any { "Fereru" in it.components })
    }

    @Test fun oneHeadwordCanSpanBothRimesWithoutInventingComponentWords() = runBlocking {
        val rows = listOf(row("Fertu", "[ˈfeːɐ̯tu]"), row("Mel", "[mɛl]"),
            row("Bertuzel", "[ˌbeʁtuˈzɛl]"), row("Bertuke", "[ˌbeʁtuˈkɛ]"),
            row("Bertuzels", "[ˌbeʁtuˈzɛls]"), row("Besuzel", "[ˌbesuˈzɛl]"))
        val result = DictionarySearch(Fixture(rows)).search("Fertu Mel", "de", DictionarySearchMode.DOUBLE_RHYME)
        // A guessed stem with a dropped e cannot be used as evidence for a lexical split.
        val guessed = Fixture(rows + row("Bertue", "[ˈbeʁtuə]") + row("Zel", "[zɛl]"))
        val withStem = DictionarySearch(guessed).search("Fertu Mel", "de", DictionarySearchMode.DOUBLE_RHYME)
        val word = result.matches.single()
        assertTrue(word in withStem.matches)
        assertEquals("Bertuzel", word.word)
        assertTrue(word.components.isEmpty())
        assertEquals(DoubleRhymeQuality.CLEAN, word.doubleRhymeQuality)
    }

    @Test fun exactFinalRimeCannotRescueAnUnrelatedFirstRime() = runBlocking {
        val rows = listOf(row("Fetu", "[ˈfeːtu]"), row("Mel", "[mɛl]"),
            row("Beskums", "[ˈbeːskums]"), row("Zel", "[zɛl]"))
        val result = DictionarySearch(Fixture(rows)).search("Fetu Mel", "de", DictionarySearchMode.DOUBLE_RHYME)
        assertEquals(DoubleRhymeQuality.LOOSE, result.matches.single().doubleRhymeQuality)
    }

    @Test fun bestPronunciationWinsBeforeSourceAndSpellingTies() = runBlocking {
        val wiki = listOf(row("Bande", "/ˈbandə/"), row("Bote", "/ˈboːtə/"),
            row("Kante", "/ˈkantə/"), row("Note", "/ˈnoːtə/"))
        val generated = listOf(row("kante", "/ˈkandə/"), row("note", "/ˈnoːtə/"))

        val result = DictionarySearch(Fixture(wiki, generated)).search("Bande Bote", "de", DictionarySearchMode.DOUBLE_RHYME)

        val match = result.matches.single()
        assertEquals("kante + Note", match.word)
        assertEquals("/ˈkandə/ + /ˈnoːtə/", match.ipa)
        assertEquals(PronunciationSource.ESPEAK_DATABASE, match.source)
    }

    @Test fun rejectsWeakAnchorsInCompoundsAndFreePairsAcrossSources() = runBlocking {
        val rows = listOf(
            row("Bande", "/ˈbandə/"), row("Bote", "/ˈboːtə/"),
            row("Kante", "/ˈkantə/"), row("Note", "/ˈnoːtə/"),
            row("Kantenote", "/ˈkantəˌnoːtə/"),
            row("Kurz", "/ˈban/"), row("Winzig", "/ˈaə/"), row("Endbetont", "/baˈtə/"),
            row("Kurzote", "/ˈboː/"), row("Endbote", "/boːˈtə/"),
            row("Winzignote", "/ˈaəˌnoːtə/"), row("Endbetontnote", "/baˈtəˌnoːtə/"),
        )
        val search = DictionarySearch(Fixture(rows, rows.reversed()))

        val result = search.search("Bande Bote", "de", DictionarySearchMode.DOUBLE_RHYME)

        assertEquals(listOf("Kantenote"), result.matches.map { it.word })
        assertFalse(result.hasNext)
        assertTrue(search.search("Bande Bote", "de", DictionarySearchMode.DOUBLE_RHYME, 1).matches.isEmpty())
    }

    @Test fun shortMonosyllableAnchorsKeepShortPairs() = runBlocking {
        val rows = listOf(row("Kat", "/ˈkat/"), row("Hund", "/hʊnt/"),
            row("Hat", "/ˈhat/"), row("Bunt", "/bʊnt/"))

        val result = DictionarySearch(Fixture(rows)).search("Kat Hund", "de", DictionarySearchMode.DOUBLE_RHYME)

        assertEquals(listOf("Hat + Bunt"), result.matches.map { it.word })
    }

    @Test fun cleanFreePairReservesComponentsBeforeLooseCompounds() = runBlocking {
        val rows = listOf(
            row("Plume", "/ˈpluːmə/"), row("Trem", "/tʁɛm/"),
            row("Flute", "/ˈfluːtə/"), row("Klem", "/klɛm/"),
            row("Zube", "/ˈzuːbə/"), row("Greck", "/ɡʁɛk/"),
            row("Flutegreck", "/ˈfluːtəˌɡʁɛk/"), row("Zubegreck", "/ˈzuːbəˌɡʁɛk/"),
        )
        val result = DictionarySearch(Fixture(rows)).search("Plume Trem", "de", DictionarySearchMode.DOUBLE_RHYME)

        assertEquals(listOf("Flute + Klem", "Zubegreck"), result.matches.map { it.word })
        assertEquals(listOf(DoubleRhymeQuality.CLEAN, DoubleRhymeQuality.LOOSE), result.matches.map { it.doubleRhymeQuality })
        assertFalse(result.hasNext)
    }

    @Test fun firstAnchorMayVaryVowelLengthWithACompleteFinalRime() = runBlocking {
        val rows = listOf(
            row("Plume", "/ˈpluːmə/"), row("Trem", "/tʁɛm/"),
            row("Flusse", "/ˈflusə/"), row("Klem", "/klɛm/"),
            row("Klim", "/klɪm/"),
        )
        val result = DictionarySearch(Fixture(rows)).search("Plume Trem", "de", DictionarySearchMode.DOUBLE_RHYME)
        assertEquals(listOf("Flusse + Klem"), result.matches.map { it.word })
        assertEquals(DoubleRhymeQuality.CLEAN, result.matches.single().doubleRhymeQuality)
    }

    @Test fun compoundQueryUsesVowelsOfItsActualPronunciation() = runBlocking {
        val rows = listOf(
            row("Plumetrem", "/ˈpluːməˌtʁɛm/"), row("Plume", "/ˈpluːmə/"),
            row("Trem", "/tʁɛm/"), row("Trem", "/tʁɪm/"),
            row("Flute", "/ˈfluːtə/"), row("Klem", "/klɛm/"), row("Klim", "/klɪm/"),
        )
        val result = DictionarySearch(Fixture(rows)).search("Plumetrem", "de", DictionarySearchMode.DOUBLE_RHYME)
        assertEquals(listOf("Flute + Klem"), result.matches.map { it.word })
    }

    @Test fun cleanCompoundsUseActualVowelsAndCanRetainAnInputComponent() = runBlocking {
        val rows = listOf(
            row("Plom", "/plɔm/"), row("Trak", "/tʁak/"),
            row("Fre", "/fʁɛ/"), row("Drak", "/dʁak/"), row("Fredrak", "/fʁɔˈdʁak/"),
            row("Bre", "/bʁɔ/"), row("Vrak", "/vʁak/"), row("Brevrak", "/bʁɔˈvʁaːk/"),
            row("Splom", "/splɔm/"),
        )
        val result = DictionarySearch(Fixture(rows)).search("Plom Trak", "de", DictionarySearchMode.DOUBLE_RHYME)
        assertTrue(result.matches.any { it.word == "Fredrak" && it.doubleRhymeQuality == DoubleRhymeQuality.CLEAN })
        assertFalse(result.matches.any { it.word == "Brevrak" || it.word == "Plom + Trak" })
        assertTrue(result.matches.any { it.components.contains("Trak") && it.doubleRhymeQuality == DoubleRhymeQuality.CLEAN })
    }

    @Test fun bothGroupsPageIndependentlyWithoutReusingComponents() = runBlocking {
        val rows = listOf(row("Plom", "/plɔm/"), row("Trak", "/tʁak/")) +
            (0..124).flatMap {
                listOf(row("left$it", "/blɔm/"), row("right$it", "/kak/"),
                    row("looseleft$it", "/blɔs/"), row("looseright$it", "/taʃ/"))
            }
        val search = DictionarySearch(Fixture(rows))
        val pages = (0..2).map { search.search("Plom Trak", "de", DictionarySearchMode.DOUBLE_RHYME, it) }
        assertEquals(listOf(60, 60, 5), pages.map { page -> page.matches.count { it.doubleRhymeQuality == DoubleRhymeQuality.CLEAN } })
        assertEquals(listOf(60, 60, 5), pages.map { page -> page.matches.count { it.doubleRhymeQuality == DoubleRhymeQuality.LOOSE } })
        assertEquals(listOf(true, true, false), pages.map { it.hasNext })
        val components = pages.flatMap { it.matches }.flatMap { it.components }
        assertEquals(components.size, components.distinct().size)
    }

    @Test fun aFullCleanCompoundPageStillChecksForLooseAlternatives() = runBlocking {
        val compounds = (0..69).flatMap { index ->
            val suffix = "${('a'.code + index / 26).toChar()}${('a'.code + index % 26).toChar()}"
            val left = "links$suffix"
            val right = "rechts$suffix"
            listOf(row(left, "/ˈʃʁankɐ/"), row(right, "/ˈʁoːtə/"), row(left + right, "/ˈʃʁankɐˌʁoːtə/"))
        }
        val fixture = Fixture(listOf(row("Anker", "/ˈankɐ/"), row("Bote", "/ˈboːtə/")) + compounds)
        val result = DictionarySearch(fixture).search("Anker Bote", "de", DictionarySearchMode.DOUBLE_RHYME)
        assertEquals(compounds.filter { it.word.contains("rechts") && it.word.startsWith("links") }
            .sortedBy { it.word }.take(60).map { it.word }, result.matches.map { it.word })
        assertTrue(result.hasNext)
        assertEquals("Both sections need the compound and standalone buckets", 6, fixture.candidateReads.get())
    }
    @Test fun pairingSkipsTheSameSpellingAndReservesWordsAcrossBothPositions() = runBlocking {
        // Artificial homograph rows isolate pairing order without asserting linguistic facts.
        val rows = listOf(row("Anker", "/ˈankɐ/"), row("Bote", "/ˈboːtə/"),
            row("shared", "/ˈʃʁankɐ/"), row("shared", "/ˈʁoːtə/"),
            row("zleft", "/ˈʃʁankɐ/"), row("zright", "/ˈʁoːtə/"))
        val result = DictionarySearch(Fixture(rows)).search("Anker Bote", "de", DictionarySearchMode.DOUBLE_RHYME)
        assertEquals(listOf("shared + zright", "zleft + Bote"), result.matches.map { it.word })
        assertEquals(4, result.matches.flatMap { it.components }.map(String::lowercase).toSet().size)
        assertFalse(result.hasNext)
    }
    @Test fun scansEachCandidateBucketOnceInsteadOfRepeatingSortedOffsets() = runBlocking {
        val rows = listOf(row("Anker", "/ˈankɐ/"), row("Bote", "/ˈboːtə/")) +
            (0..204).flatMap { listOf(row("links$it", "/ˈʃʁankɐ/"), row("rechts$it", "/ˈʁoːtə/")) }
        val fixture = Fixture(rows)
        val search = DictionarySearch(fixture)
        val result = search.search("Anker Bote", "de", DictionarySearchMode.DOUBLE_RHYME)
        assertEquals(60, result.matches.size)
        assertTrue(result.hasNext)
        assertEquals("Three buckets across two sources need six indexed scans", 6, fixture.candidateReads.get())
        val next = search.search("Anker Bote", "de", DictionarySearchMode.DOUBLE_RHYME, 1)
        assertEquals(60, next.matches.size)
        assertEquals(result, search.search("Anker Bote", "de", DictionarySearchMode.DOUBLE_RHYME))
        assertEquals("Paging reuses the completed selection", 6, fixture.candidateReads.get())

        fixture.revision++
        assertEquals(result, search.search("Anker Bote", "de", DictionarySearchMode.DOUBLE_RHYME))
        assertEquals("Replacing a dictionary invalidates the selection", 12, fixture.candidateReads.get())

        fixture.candidateReads.set(0)
        val repeated = DictionarySearch(fixture).search("Anker Anker", "de", DictionarySearchMode.DOUBLE_RHYME)
        assertEquals(60, repeated.matches.size)
        assertEquals(120, repeated.matches.flatMap { it.components }.distinct().size)
        assertEquals("Identical anchors still need different length and onset matching rules", 6, fixture.candidateReads.get())
    }
    private fun row(word: String, ipa: String) = DictionaryMatch(word, ipa, PronunciationSource.WIKTIONARY)
    private val street = listOf(
        row("Straße", "/ˈʃtʁaːsə/"), row("Straßen", "/ˈʃtʁaːsən/"), row("Bande", "/ˈbandə/"),
        row("Straßenbande", "/ˈʃtʁaːsənˌbandə/"), row("Nase", "/ˈnaːzə/"), row("Nasen", "/ˈnaːzən/"),
        row("Kante", "/ˈkantə/"), row("Nasenkante", "/ˈnaːzənˌkantə/"),
        row("Phasen", "/ˈfaːzən/"), row("Vasen", "/ˈvaːzən/"),
        row("Schande", "/ˈʃandə/"), row("Tante", "/ˈtantə/"),
    )
    private val phrase = listOf(
        row("bleibe", "/ˈblaɪbə/"), row("Straße", "/ˈʃtʁaːsə/"), row("Keine", "/ˈkaɪnə/"),
        row("Frage", "/ˈfʁaːɡə/"), row("Geisel", "/ˈɡaɪzl̩/"), row("nahme", "nˈɑːmə"),
        row("Geiselnahme", "/ˈɡaɪzl̩ˌnaːmə/"), row("Seife", "/ˈzaɪfə/"), row("Seifen", "/ˈzaɪfn̩/"),
        row("Blase", "/ˈblaːzə/"), row("Seifenblase", "/ˈzaɪfn̩ˌblaːzə/"), row("Seite", "/ˈzaɪtə/"),
        row("Seiten", "/ˈzaɪtn̩/"), row("Seitenstraße", "/ˈzaɪtn̩ˌʃtʁaːsə/"),
    )

    @Test fun prioritizesNasenkanteAndPairsRemainingWordsOnce() = runBlocking {
        val result = DictionarySearch(Fixture(street)).search("Straßenbande", "de", DictionarySearchMode.DOUBLE_RHYME)
        assertEquals(listOf("Nasenkante", "Phasen + Schande", "Vasen + Tante"), result.matches.map { it.word })
        assertEquals(listOf("Nasen", "kante"), result.matches.first().components)
        assertFalse(result.hasNext)
    }

    @Test fun phraseFindsCompoundsBeforeNonrepeatingFreePairs() = runBlocking {
        val result = DictionarySearch(Fixture(phrase))
            .search("bleibe Straße", "de", DictionarySearchMode.DOUBLE_RHYME)
        assertEquals(setOf("Seitenstraße", "Geiselnahme", "Seifenblase", "Keine + Frage"), result.matches.map { it.word }.toSet())
        assertTrue(result.matches.take(3).all { !it.word.contains(" + ") })
        val components = result.matches.flatMap { it.components }.map { it.lowercase() }
        assertEquals(components.size, components.distinct().size)
        assertNotNull(result.pronunciation)
    }

    @Test fun bothAnchorsMustMatchVowelsEvenForLooseRhymes() = runBlocking {
        val rows = listOf(row("Hund", "/hʊnt/"), row("Hunde", "/ˈhʊndə/"), row("Hütte", "/ˈhʏtə/"),
            row("Hundehütte", "/ˈhʊndəˌhʏtə/"), row("bunte", "/ˈbʊntə/"), row("Mitte", "/ˈmɪtə/"),
            row("Tüte", "/ˈtyːtə/"), row("Sünde", "/ˈzʏndə/"))
        val result = DictionarySearch(Fixture(rows)).search("Hundehütte", "de", DictionarySearchMode.DOUBLE_RHYME)
        assertEquals(listOf("bunte + Sünde"), result.matches.map { it.word })
        assertTrue(result.matches.none { "Mitte" in it.components || "Tüte" in it.components })
    }

    @Test fun freePairsRequireARealLookaheadForTheNextPage() = runBlocking {
        for (size in 60..61) {
            val rows = listOf(row("Anker", "/ˈankɐ/"), row("Bote", "/ˈboːtə/")) +
                (1..size).flatMap { listOf(row("left$it", "/ˈʃʁankɐ/"), row("right$it", "/ˈʁoːtə/")) }
            val search = DictionarySearch(Fixture(rows))
            val first = search.search("Anker Bote", "de", DictionarySearchMode.DOUBLE_RHYME)
            val second = search.search("Anker Bote", "de", DictionarySearchMode.DOUBLE_RHYME, 1)
            assertEquals(60, first.matches.size)
            assertEquals(size > 60, first.hasNext)
            assertEquals(size - 60, second.matches.size)
            assertFalse(second.hasNext)
        }
    }

    @Test fun pagesAreStableAndDoNotReuseComponentsAcrossPagesOrSources() = runBlocking {
        val rows = listOf(row("Anker", "/ˈankɐ/"), row("Bote", "/ˈboːtə/")) +
            (0..124).flatMap { listOf(row("links$it", "/ˈʃʁankɐ/"), row("rechts$it", "/ˈʁoːtə/")) }
        val search = DictionarySearch(Fixture(rows, rows.reversed()))
        val pages = (0..2).map { search.search("Anker Bote", "de", DictionarySearchMode.DOUBLE_RHYME, it) }
        assertEquals(listOf(60, 60, 5), pages.map { it.matches.size })
        assertEquals(listOf(true, true, false), pages.map { it.hasNext })
        val words = pages.flatMap { it.matches }.flatMap { it.components }
        assertEquals(250, words.toSet().size)
        assertEquals(pages[1], search.search("Anker Bote", "de", DictionarySearchMode.DOUBLE_RHYME, 1))
        assertTrue(pages.flatMap { it.matches }.all { it.source == PronunciationSource.WIKTIONARY })
    }

    @Test fun returnsWholeWordIpaWhenNoCompoundSplitIsAvailable() = runBlocking {
        val rows = listOf(row("bäckerei", "[bɛkəˈʁaɪ̯]"), row("skateboard", "/ˈskɛɪ̯tˌbɔʁt/"),
            row("skate", "[ˈskeːtə]"))
        val search = DictionarySearch(Fixture(rows))
        for (word in rows.take(2)) {
            val result = search.search(word.word, "de", DictionarySearchMode.DOUBLE_RHYME)
            assertEquals(listOf(word.ipa), result.pronunciation?.ipa)
            assertNotNull(result.inputHint)
            assertTrue(result.matches.isEmpty())
        }
    }

    @Test fun rejectsUnsplittableAndMalformedInputsAndMissingPronunciations() = runBlocking {
        val search = DictionarySearch(Fixture(street))
        for (input in listOf("Straße", "Hinterziehung", "one two three", "fehlend Straße", "")) {
            assertTrue(search.search(input, "de", DictionarySearchMode.DOUBLE_RHYME).matches.isEmpty())
        }
    }

    @Test fun fixtureStopsAtAndCountsTheLastRequestedRow() = runBlocking {
        val visited = mutableListOf<String>()
        Fixture(street).withSource("de", DictionarySource.WIKTIONARY) { rows ->
            val count = rows.readWhile(
                "SELECT word, ipa FROM dictionary WHERE word IN (?, ?, ?) ORDER BY word",
                arrayOf("Bande", "Kante", "Nase"),
            ) { word, _, _ ->
                visited += word
                word != "Kante"
            }
            assertEquals(2, count)
        }
        assertEquals(listOf("Bande", "Kante"), visited)
    }

    internal class Fixture(
        private val wiki: List<DictionaryMatch>, private val espeak: List<DictionaryMatch> = emptyList(),
    ) : DictionarySearchData {
        val candidateReads = AtomicInteger()
        var revision = 0
        override fun version(language: String) = listOf(revision.toString())
        override val languages = setOf("de")
        override suspend fun lookup(word: String, language: String, generateIfMissing: Boolean): PronunciationResult? =
            wiki.filter { it.word.equals(word, ignoreCase = true) }.map { it.ipa }.takeIf { it.isNotEmpty() }
                ?.let { PronunciationResult(it, PronunciationSource.WIKTIONARY) }
        override suspend fun withSource(language: String, source: DictionarySource, scan: suspend (DictionarySearchRows) -> Unit) {
            scan(DictionarySearchRows { sql, args, onRow ->
                if ("WHERE assonance_reversed" in sql) candidateReads.incrementAndGet()
                val rows = if (source == DictionarySource.WIKTIONARY) wiki else espeak
                val bounds = Regex("LIMIT (\\d+) OFFSET (\\d+)$").find(sql)?.groupValues
                val batch = rows.filter {
                    when {
                        "WITH RECURSIVE" in sql -> true // Search must verify each returned phoneme sequence.
                        "WHERE word IN" in sql -> it.word in args
                        "WHERE assonance_reversed IN" in sql -> IpaSearchKeys.fromIpa(it.ipa, language)?.assonance in args
                        else -> error(sql)
                    }
                }.sortedWith(compareBy<DictionaryMatch> { it.word }.thenBy { it.ipa })
                    .drop(bounds?.get(2)?.toInt() ?: 0).take(bounds?.get(1)?.toInt() ?: Int.MAX_VALUE)
                batch.readFixtureRowsWhile { onRow(it.word, it.ipa, IpaSearchKeys.fromIpa(it.ipa, language)!!) }
            })
        }
    }
}
