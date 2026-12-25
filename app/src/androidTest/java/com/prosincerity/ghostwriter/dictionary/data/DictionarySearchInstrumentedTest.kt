package com.prosincerity.ghostwriter.dictionary.data

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.prosincerity.ghostwriter.dictionary.domain.IpaSearchKeys
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class DictionarySearchInstrumentedTest {
    @Test
    fun missingQueryUsesLocalEspeakToFindRhymesAcrossSources() = withDictionaryTestContext { context ->
        val installer = DictionaryInstaller(context)
        val dir = File(context.filesDir, "dictionaries/en/${installer.release.tag}").apply { mkdirs() }
        database(File(dir, "wiktionary.db"), listOf(
            Row("bat", "/ˈbat/", "/ t a ˈb /", "a"),
            Row("cut", "/ˈkʌt/", "/ t ʌ ˈk /", "ʌ"),
        ))
        database(File(dir, "espeak.db"), listOf(Row("mat", "mˈat", "t ˈa m", "a")))
        val engine = EspeakIpa(InstrumentationRegistry.getInstrumentation().targetContext)
        val search = DictionarySearch(installer, DictionaryPronunciations(installer, engine))

        val result = runBlocking { search.search("ZATT", "en", DictionarySearchMode.RHYME) }

        assertEquals(listOf("zˈat"), result.pronunciation?.ipa)
        assertEquals(PronunciationSource.ESPEAK_GENERATED, result.pronunciation?.source)
        assertEquals(listOf("bat", "mat"), result.matches.map { it.word })
    }

    @Test
    fun blankStoredIpaUsesGeneratedPronunciationForRhymes() = withDictionaryTestContext { context ->
        val installer = DictionaryInstaller(context)
        val dir = File(context.filesDir, "dictionaries/en/${installer.release.tag}").apply { mkdirs() }
        database(File(dir, "espeak.db"), listOf(
            Row("zatt", "", "", ""),
            Row("mat", "mˈat", "t ˈa m", "a"),
        ))
        val search = DictionarySearch(installer, DictionaryPronunciations(installer) { _, _ -> "zˈat" })

        val result = runBlocking { search.search("zatt", "en", DictionarySearchMode.RHYME) }

        assertEquals(listOf("zˈat"), result.pronunciation?.ipa)
        assertEquals(PronunciationSource.ESPEAK_GENERATED, result.pronunciation?.source)
        assertEquals(listOf("mat"), result.matches.map { it.word })
    }

    @Test
    fun storedAndGeneratedQueryVariantsFindDistinctMatches() = withDictionaryTestContext { context ->
        val installer = DictionaryInstaller(context)
        val dir = File(context.filesDir, "dictionaries/de/${installer.release.tag}").apply { mkdirs() }
        database(File(dir, "wiktionary.db"), listOf(
            germanRow("probe", "at"), germanRow("kurz", "bat"), germanRow("ring", "bit"),
            germanRow("klang", "but"), germanRow("proben", "ə"), germanRow("ziel", "op"),
            germanRow("ton", "bop"),
        ))
        database(File(dir, "espeak.db"), listOf(germanRow("probe", "it")))
        val search = DictionarySearch(installer, DictionaryPronunciations(installer) { word, _ ->
            if (word == "probe") "ut" else null
        })
        for (mode in listOf(DictionarySearchMode.RHYME, DictionarySearchMode.WORD_SUFFIX,
                DictionarySearchMode.ASSONANCE, DictionarySearchMode.WORD_PREFIX)) {
            val result = runBlocking { search.search("PROBE", "de", mode) }
            assertEquals(listOf("at", "it", "ut"), result.pronunciation?.ipa)
            assertEquals(PronunciationSource.entries.toList(), result.pronunciation?.variants?.map { it.source })
            val words = result.matches.map { it.word }
            if (mode == DictionarySearchMode.WORD_PREFIX) assertEquals(listOf("proben"), words)
            else assertEquals(setOf("kurz", "ring", "klang"), words.toSet())
        }
        // Only the generated left anchor has a partner after removing its two stored matches.
        SQLiteDatabase.openDatabase(File(dir, "wiktionary.db").path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("DELETE FROM dictionary WHERE word IN ('kurz', 'ring')")
        }
        val double = runBlocking { search.search("probe ziel", "de", DictionarySearchMode.DOUBLE_RHYME) }
        assertEquals(listOf("klang + ton"), double.matches.map { it.word })
        assertTrue("ut op" in double.pronunciation!!.ipa)
    }

    @Test
    fun authoritativeFieldsAndIndexedTokenBoundaries() = withDictionaryTestContext { context ->
        val installer = DictionaryInstaller(context)
        val dir = File(context.filesDir, "dictionaries/de/${installer.release.tag}").apply { mkdirs() }
        database(File(dir, "wiktionary.db"), listOf(
            Row("input", "ats", "s t a", "a"),
            Row("split", "[ˈhats]", "[ s t a ˈh ]", "a"),
            Row("joined", "[ˈhats]", "[ ts a ˈh ]", "a"),
            Row("dotted", "/ˈhat.s/", "/ s . t a ˈh /", "a"),
            Row("switch", "ˈhats(en)", "(en) s t a ˈh", "a"),
            Row("marked", "hˈˌats", "s t ˈˌa h", "a"),
        ))
        val search = DictionarySearch(installer, DictionaryPronunciations(installer) { _, _ -> null })
        val result = runBlocking { search.search("INPUT", "de", DictionarySearchMode.RHYME) }
        assertEquals(setOf("split", "dotted", "switch", "marked"), result.matches.map { it.word }.toSet())
        installer.openReadOnly("de", DictionarySource.WIKTIONARY)!!.use { db ->
            val query = DictionaryTokenQuery(listOf("s"), true)
            val plan = mutableListOf<String>()
            db.rawQuery("EXPLAIN QUERY PLAN " + query.sql, query.arguments).use { cursor ->
                while (cursor.moveToNext()) plan += cursor.getString(3)
            }
            assertTrue(plan.toString(), plan.any { "SEARCH" in it && "idx_ipa_reversed" in it })
            assertFalse(plan.toString(), plan.any { "SCAN dictionary" in it })
        }
    }

    @Test
    fun doubleRhymesRankCompleteFormsThenIndexedClosedEndingsAcrossSources() = withDictionaryTestContext { context ->
        val installer = DictionaryInstaller(context)
        val dir = File(context.filesDir, "dictionaries/de/${installer.release.tag}").apply { mkdirs() }
        database(File(dir, "wiktionary.db"), listOf(
            germanRow("felduns", "[ˈfɛldʊns]"), germanRow("bol", "[boːl]"),
            germanRow("meldun", "[ˈmɛldʊn]"), germanRow("wolduns", "[ˈvɔldʊns]"),
            germanRow("kol", "[koːl]"), germanRow("sol", "[zoːl]"),
        ))
        database(File(dir, "espeak.db"), listOf(
            germanRow("melduns", "mˈɛldʊns"), germanRow("wolduns", "vˈɔldʊns"),
            germanRow("wrong", "vˈɔldʊnz"), germanRow("shift", "vɔldˈʊns"),
        ))
        val search = DictionarySearch(installer, DictionaryPronunciations(installer) { _, _ -> null })
        val result = runBlocking { search.search("felduns bol", "de", DictionarySearchMode.DOUBLE_RHYME) }
        assertEquals(listOf("melduns", "wolduns"), result.matches.map { it.components.first() })
        assertEquals(listOf(DoubleRhymeQuality.CLEAN, DoubleRhymeQuality.LOOSE), result.matches.map { it.doubleRhymeQuality })
        assertEquals(4, result.matches.flatMap { it.components }.distinct().size)
    }

    @Test
    fun doubleRhymesRejectWeakAnchorsFromBothSources() = withDictionaryTestContext { context ->
        val installer = DictionaryInstaller(context)
        val version = File(context.filesDir, "dictionaries/de/${installer.release.tag}").apply { mkdirs() }
        val rows = listOf(
            germanRow("Bande", "/ˈbandə/"), germanRow("Bote", "/ˈboːtə/"),
            germanRow("Kante", "/ˈkantə/"), germanRow("Note", "/ˈnoːtə/"),
            germanRow("kantenote", "/ˈkantəˌnoːtə/"),
            germanRow("Kurz", "/ˈban/"), germanRow("Winzig", "/ˈaə/"),
            germanRow("Endbetont", "/baˈtə/"), germanRow("Kurzote", "/ˈboː/"),
            germanRow("Endbote", "/boːˈtə/"), germanRow("Winzignote", "/ˈaəˌnoːtə/"),
            germanRow("Endbetontnote", "/baˈtəˌnoːtə/"),
        )
        database(File(version, "wiktionary.db"), rows)
        database(File(version, "espeak.db"), rows)
        val search = DictionarySearch(installer, DictionaryPronunciations(installer) { _, _ -> null })

        val result = runBlocking { search.search("Bande Bote", "de", DictionarySearchMode.DOUBLE_RHYME) }

        assertEquals(listOf("kantenote"), result.matches.map { it.word })
        assertFalse(result.hasNext)
    }

    @Test
    fun germanDoubleRhymesUseRealIndexesAndRequireStoredComponentIpa() = withDictionaryTestContext { context ->
        val installer = DictionaryInstaller(context)
        val version = File(context.filesDir, "dictionaries/de/${installer.release.tag}").apply { mkdirs() }
        database(File(version, "wiktionary.db"), listOf(
            germanRow("bleibe", "/ˈblaɪ̯bə/"), germanRow("Straße", "/ˈʃtʁaːsə/"),
            germanRow("Keine", "/ˈkaɪ̯nə/"), germanRow("Frage", "/ˈfʁaːɡə/"),
            germanRow("Geisel", "/ˈɡaɪ̯zl̩/"), germanRow("nehmen", "/ˈneːmən/"),
            germanRow("geiselnahme", "/ˈɡaɪ̯zl̩ˌnaːmə/"), germanRow("Seife", "/ˈzaɪ̯fə/"),
            germanRow("Seifen", "/ˈzaɪ̯fn̩/"), germanRow("Blase", "/ˈblaːzə/"),
            germanRow("seifenblase", "/ˈzaɪ̯fn̩ˌblaːzə/"), germanRow("Seite", "/ˈzaɪ̯tə/"),
            germanRow("Seiten", "/ˈzaɪ̯tn̩/"), germanRow("seitenstraße", "/ˈzaɪ̯tn̩ˌʃtʁaːsə/"),
        ))
        val pronunciations = DictionaryPronunciations(installer) { _, _ -> null }
        val withoutHead = runBlocking {
            DictionarySearch(installer, pronunciations).search("bleibe Straße", "de", DictionarySearchMode.DOUBLE_RHYME)
        }
        assertFalse(withoutHead.matches.any { it.word == "geiselnahme" })
        SQLiteDatabase.openDatabase(File(version, "wiktionary.db").path, null, SQLiteDatabase.OPEN_READWRITE).use {
            val head = germanRow("nahme", "nˈɑːmə")
            it.execSQL("INSERT INTO dictionary VALUES (?, ?, ?, ?)",
                arrayOf(head.word, head.ipa, head.reversed, head.assonance))
        }
        val result = runBlocking {
            DictionarySearch(installer, pronunciations).search("bleibe Straße", "de", DictionarySearchMode.DOUBLE_RHYME)
        }
        assertEquals(setOf("geiselnahme", "seifenblase", "seitenstraße", "keine + frage"),
            result.matches.map { it.word }.toSet())
        assertTrue(result.matches.take(3).all { it.source == PronunciationSource.WIKTIONARY })
        val components = result.matches.flatMap { it.components }.map { it.lowercase() }
        assertEquals(components.size, components.toSet().size)
        assertFalse(result.hasNext)
    }

    @Test
    fun cancellationStopsReadingRowsAndClosesCursor() = withDictionaryFixture { installer ->
        installer.openReadOnly("en", DictionarySource.WIKTIONARY)!!.use { database ->
            var visited = 0
            var readCursor: Cursor? = null
            val failure = runCatching {
                runBlocking {
                    val queryContext = coroutineContext
                    database.readDictionaryRows("SELECT word, ipa FROM dictionary", emptyArray()) { cursor ->
                        visited++
                        readCursor = cursor
                        queryContext.cancel()
                    }
                }
            }.exceptionOrNull()

            assertTrue(failure is CancellationException)
            assertEquals(1, visited)
            assertTrue(readCursor?.isClosed == true)
            database.rawQuery("SELECT count(*) FROM dictionary", null).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertTrue(cursor.getInt(0) > 1)
            }
        }
    }

    @Test
    fun prefixBatchBoundaryPreservesFirstVariantAndSkipsTheQuery() = withDictionaryFixture { installer ->
        val file = File(installer.appContext.filesDir, "dictionaries/en/${installer.release.tag}/wiktionary.db")
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            fun insert(word: String, ipa: String) {
                db.execSQL("INSERT INTO dictionary VALUES (?, ?, ?, ?)", arrayOf(word, ipa, "t æ b", "æ"))
            }
            insert("batch", "query")
            repeat(60) { insert("batch${it.toString().padStart(2, '0')}", "first") }
            insert("batch59", "second")
            insert("batch59", "third")
            insert("batch60", "last")
        }
        val search = DictionarySearch(installer, DictionaryPronunciations(installer) { _, _ -> null })
        val first = runBlocking { search.search("batch", "en", DictionarySearchMode.WORD_PREFIX) }
        val second = runBlocking { search.search("batch", "en", DictionarySearchMode.WORD_PREFIX, 1) }
        assertEquals(60, first.matches.size)
        assertEquals("batch59", first.matches.last().word)
        assertEquals("first", first.matches.last().ipa)
        assertTrue(first.hasNext)
        assertEquals(listOf("batch60"), second.matches.map { it.word })
        assertFalse(second.hasNext)
    }

    @Test
    fun deepRhymePageRunsOneTokenQueryWhenRowsFillThePage() = withDictionaryTestContext { context ->
        val installer = DictionaryInstaller(context)
        val dir = File(context.filesDir, "dictionaries/en/${installer.release.tag}").apply { mkdirs() }
        val rows = (0..609).map {
            Row("word${it.toString().padStart(3, '0')}", "/ˈbæt/", "/ t æ ˈb /", "æ")
        }
        database(File(dir, "wiktionary.db"), rows + Row("cat", "/ˈkæt/", "/ t æ ˈk /", "æ"))
        val data = CountingSearchData(installer)
        val result = runBlocking { DictionarySearch(data).search("cat", "en", DictionarySearchMode.RHYME, 9) }
        assertEquals(rows.subList(540, 600).map { it.word }, result.matches.map { it.word })
        assertTrue(result.hasNext)
        assertEquals(1, data.queries)
        assertEquals("Stop at the lookahead before reading the query word", 601, data.rowsRead)
    }

    @Test
    fun paginatesPastResultAndDatabaseScanLimits() = withDictionaryFixture { installer ->
        val file = File(installer.appContext.filesDir, "dictionaries/en/${installer.release.tag}/wiktionary.db")
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.beginTransaction()
            try {
                repeat(205) { index ->
                    db.execSQL("INSERT INTO dictionary VALUES (?, ?, ?, ?)", arrayOf(
                        "rhyme${index.toString().padStart(3, '0')}", "/ˈbæt/", "/ t æ ˈb /", "æ",
                    ))
                }
                repeat(70) { index ->
                    db.execSQL("INSERT INTO dictionary VALUES (?, ?, ?, ?)", arrayOf(
                        "ending${index.toString().padStart(3, '0')}", "/ˈlaɪtɪŋ/", "/ ŋ ɪ t aɪ ˈl /", "ɪ aɪ",
                    ))
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        val search = DictionarySearch(installer, DictionaryPronunciations(installer) { _, _ -> null })

        val rhymePages = (0..3).map { page ->
            runBlocking { search.search("cat", "en", DictionarySearchMode.RHYME, page) }
        }
        assertEquals(listOf(60, 60, 60, 30), rhymePages.map { it.matches.size })
        assertEquals(listOf(true, true, true, false), rhymePages.map { it.hasNext })
        assertEquals(210, rhymePages.flatMap { it.matches }.map { it.word }.toSet().size)

        val data = CountingSearchData(installer)
        val prefixSearch = DictionarySearch(data)
        val prefixPages = (0..3).map { page ->
            val result = runBlocking { prefixSearch.search("rhyme", "en", DictionarySearchMode.WORD_PREFIX, page) }
            if (page == 0) assertEquals("One full page and a lookahead", 61, data.rowsRead)
            result
        }
        assertEquals(listOf(60, 60, 60, 25), prefixPages.map { it.matches.size })
        assertEquals(205, prefixPages.flatMap { it.matches }.map { it.word }.toSet().size)

        val suffixFirst = runBlocking { search.search("writing", "en", DictionarySearchMode.WORD_SUFFIX, 0) }
        val suffixSecond = runBlocking { search.search("writing", "en", DictionarySearchMode.WORD_SUFFIX, 1) }
        assertEquals(60, suffixFirst.matches.size)
        assertTrue(suffixFirst.hasNext)
        assertEquals(11, suffixSecond.matches.size)
        assertFalse(suffixSecond.hasNext)
        assertFalse((suffixFirst.matches + suffixSecond.matches).any { it.word == "sing" })
        assertTrue(suffixFirst.matches.map { it.word }.toSet().intersect(
            suffixSecond.matches.map { it.word }.toSet()).isEmpty())
    }

    @Test
    fun unstressedGermanRhymesSurviveCommonEndingScanLimit() = withDictionaryFixture { installer ->
        val version = File(installer.appContext.filesDir, "dictionaries/de/${installer.release.tag}")
        version.mkdirs()
        val longIpa = "/ˈa${"b".repeat(10)}aft/"
        val longReversed = "tfa${"b".repeat(10)}aˈ"
        database(File(version, "wiktionary.db"),
            (0..205).map { Row("decoy$it", longIpa, longReversed, "a a") } + listOf(
                Row("Kraft", "/kʁaft/", "/ t f a ʁ k /", "a"),
                Row("saft", "/zaft/", "/ t f a z /", "a"),
                Row("schaft", "[ʃaft]", "[ t f a ʃ ]", "a"),
                Row("pafft", "[paft]", "[ t f a p ]", "a"),
            ))
        val search = DictionarySearch(installer, DictionaryPronunciations(installer) { _, _ -> null })

        val rhymes = runBlocking { search.search("Kraft", "de", DictionarySearchMode.RHYME) }
        assertEquals(setOf("saft", "schaft", "pafft"), rhymes.matches.map { it.word }.toSet())
    }

    @Test
    fun germanRhymeSearchMatchesBothDiphthongSpellings() = withDictionaryTestContext { context ->
        val installer = DictionaryInstaller(context)
        val version = File(context.filesDir, "dictionaries/de/${installer.release.tag}").apply { mkdirs() }
        database(File(version, "wiktionary.db"), listOf(
            germanRow("Bäckerei", "[bɛkəˈʁaɪ̯]"), germanRow("Druckerei", "[dʁʊkəˈʁaɪ̯]"),
            germanRow("Fischerei", "/fɪʃəˈʁaɪ̯/"), germanRow("Ei", "/aɪ̯/"),
            germanRow("Eisbrei", "/ˈaɪ̯sˌbʁaɪ̯/"), germanRow("Seite", "/ˈzaɪ̯tə/"),
        ))
        database(File(version, "espeak.db"), listOf(
            germanRow("Pai", "pˈaɪ"), germanRow("Lei", "lˈaɪ"), germanRow("Hey", "hˈɛɪ"),
            germanRow("Drucker", "dɾˈʊkɜ"), germanRow("Fischer", "fˈɪʃɜ"),
        ))
        val search = DictionarySearch(installer, DictionaryPronunciations(installer) { _, _ -> null })

        val rhymes = runBlocking { search.search("Bäckerei", "de", DictionarySearchMode.RHYME) }

        assertEquals(setOf("ei", "druckerei", "fischerei", "pai", "lei"), rhymes.matches.map { it.word }.toSet())
    }

    @Test
    fun germanRhymeSearchMatchesConsonantAndVowelFormsOfFinalR() = withDictionaryTestContext { context ->
        val installer = DictionaryInstaller(context)
        val version = File(context.filesDir, "dictionaries/de/${installer.release.tag}").apply { mkdirs() }
        database(File(version, "wiktionary.db"), listOf(
            germanRow("Klavier", "[klaˈviːɐ̯]"), germanRow("Papier", "[paˈpiːɐ̯]"),
            germanRow("Elixier", "/elɪkˈsiːr/"), germanRow("Niere", "/ˈniːʁə/"),
        ))
        database(File(version, "espeak.db"), listOf(
            germanRow("Manier", "manˈiːɾ"), germanRow("Heer", "hˈeːɾ"),
        ))
        val search = DictionarySearch(installer, DictionaryPronunciations(installer) { _, _ -> null })

        val rhymes = runBlocking { search.search("Klavier", "de", DictionarySearchMode.RHYME) }

        assertEquals(setOf("papier", "elixier", "manier"), rhymes.matches.map { it.word }.toSet())
    }

    @Test
    fun germanRhymeSearchOmitsCompoundsWithUnlistedModifiers() = withDictionaryTestContext { context ->
        val installer = DictionaryInstaller(context)
        val version = File(context.filesDir, "dictionaries/de/${installer.release.tag}").apply { mkdirs() }
        database(File(version, "wiktionary.db"), listOf(
            germanRow("Zelle", "[ˈt͡sɛlə]"), germanRow("Protozelle", "[pʁoːtoˈt͡sɛlə]"),
            germanRow("Endozelle", "[ɛndoˈt͡sɛlə]"), germanRow("Welle", "[ˈvɛlə]"),
        ))
        val search = DictionarySearch(installer, DictionaryPronunciations(installer) { _, _ -> null })

        val rhymes = runBlocking { search.search("Zelle", "de", DictionarySearchMode.RHYME) }

        assertEquals(listOf("welle"), rhymes.matches.map { it.word })
    }

    @Test
    fun germanRhymeSearchKeepsInflectedWordsDespiteConflictingDictionaryHeads() = withDictionaryTestContext { context ->
        val installer = DictionaryInstaller(context)
        val version = File(context.filesDir, "dictionaries/de/${installer.release.tag}").apply { mkdirs() }
        database(File(version, "wiktionary.db"), listOf(
            germanRow("Säen", "[ˈzɛːən]"), germanRow("Mähen", "[ˈmɛːən]"),
            germanRow("Nähen", "[ˈnɛːən]"), germanRow("Vernähen", "[fɛɐ̯ˈnɛːən]"),
        ))
        database(File(version, "espeak.db"), listOf(
            germanRow("sä", "zˈɛː"), germanRow("mäh", "mˈɛː"),
            germanRow("näh", "nˈɛː"), germanRow("en", "ˈeːn"),
        ))
        val search = DictionarySearch(installer, DictionaryPronunciations(installer) { _, _ -> null })

        val rhymes = runBlocking { search.search("Säen", "de", DictionarySearchMode.RHYME) }

        assertEquals(setOf("mähen", "nähen", "vernähen"), rhymes.matches.map { it.word }.toSet())
    }

    @Test
    fun germanRhymeSearchMatchesSingleVowelEndingsInInflectedVerbs() = withDictionaryTestContext { context ->
        val installer = DictionaryInstaller(context)
        val version = File(context.filesDir, "dictionaries/de/${installer.release.tag}").apply { mkdirs() }
        database(File(version, "wiktionary.db"), listOf(
            germanRow("Besäst", "[bəˈzɛːst]"), germanRow("Säst", "[ˈzɛːst]"),
            germanRow("Nähst", "[ˈnɛːst]"), germanRow("Vernähst", "[fɛɐ̯ˈnɛːst]"),
        ))
        database(File(version, "espeak.db"), listOf(
            germanRow("Mähst", "mˈɛːst"), germanRow("Nest", "nˈɛst"),
        ))
        val search = DictionarySearch(installer, DictionaryPronunciations(installer) { _, _ -> null })

        val rhymes = runBlocking { search.search("Besäst", "de", DictionarySearchMode.RHYME) }

        assertEquals(setOf("säst", "nähst", "vernähst", "mähst"), rhymes.matches.map { it.word }.toSet())
    }

    @Test
    fun germanRhymeSearchFindsShortEndingsAcrossVerbForms() = withDictionaryTestContext { context ->
        val installer = DictionaryInstaller(context)
        val version = File(context.filesDir, "dictionaries/de/${installer.release.tag}").apply { mkdirs() }
        database(File(version, "wiktionary.db"), listOf(
            germanRow("Erfleh", "[ɛɐ̯ˈfleː]"), germanRow("Erflehe", "[ɛɐ̯ˈfleːə]"), germanRow("Erfleht", "[ɛɐ̯ˈfleːt]"),
            germanRow("Wehe", "[ˈveːə]"), germanRow("Verwehe", "[fɛɐ̯ˈveːə]"), germanRow("Wehte", "[ˈveːtə]"),
            germanRow("Verlief", "[fɛɐ̯ˈliːf]"), germanRow("Verschlief", "[fɛɐ̯ˈʃliːf]"),
            germanRow("Kaffee", "[ˈkafeː]"),
        ))
        database(File(version, "espeak.db"), listOf(
            germanRow("Weh", "vˈeː"), germanRow("Weht", "vˈeːt"), germanRow("Rief", "ɾˈiːf"),
        ))
        val search = DictionarySearch(installer, DictionaryPronunciations(installer) { _, _ -> null })
        val cases = listOf(
            "Erfleh" to setOf("weh"), "Erflehe" to setOf("wehe", "verwehe"),
            "Erfleht" to setOf("weht"), "Verlief" to setOf("verschlief", "rief"),
        )

        runBlocking {
            for ((word, expected) in cases) {
                val rhymes = search.search(word, "de", DictionarySearchMode.RHYME)
                assertEquals(word, expected, rhymes.matches.map { it.word }.toSet())
            }
        }
    }

    @Test
    fun germanRhymeSearchMatchesMarkedDiphthongsInInflectedVerbsAcrossSources() = withDictionaryTestContext { context ->
        val installer = DictionaryInstaller(context)
        val version = File(context.filesDir, "dictionaries/de/${installer.release.tag}").apply { mkdirs() }
        database(File(version, "wiktionary.db"), listOf(
            germanRow("Verlauft", "[fɛɐ̯ˈlaʊ̯ft]"), germanRow("Verkaufte", "[fɛɐ̯ˈkaʊ̯ftə]"),
        ))
        database(File(version, "espeak.db"), listOf(germanRow("Kauft", "kˈaʊft"), germanRow("Rauft", "ɾˈaʊft")))
        val search = DictionarySearch(installer, DictionaryPronunciations(installer) { _, _ -> null })

        val rhymes = runBlocking { search.search("Kauft", "de", DictionarySearchMode.RHYME) }

        assertEquals(setOf("verlauft", "rauft"), rhymes.matches.map { it.word }.toSet())
    }

    @Test
    fun germanLongUnstressedEndingsFollowFullRhymesAcrossSources() = withDictionaryTestContext { context ->
        val installer = DictionaryInstaller(context)
        val dir = File(context.filesDir, "dictionaries/de/${installer.release.tag}").apply { mkdirs() }
        database(File(dir, "wiktionary.db"), listOf(
            germanRow("zelum", "[ˈzeːluːm]"), germanRow("zelum", "[ˈzeːluːms]"),
            germanRow("rums", "[ʁuːms]"), germanRow("felum", "[ˈfeːluːm]"),
            germanRow("retum", "[ˈʁetuːm]"), germanRow("fatum", "[ˈfaːtuːm]"),
            germanRow("selu", "[ˈzeːluː]"), germanRow("mut", "[muːt]"),
        ))
        database(File(dir, "espeak.db"), listOf(
            germanRow("rum", "ʁˈuːm"), germanRow("felum", "fˈeːluːm"),
            germanRow("tu", "tˈuː"), germanRow("zum", "tsˈʊm"),
        ))
        val search = DictionarySearch(installer, DictionaryPronunciations(installer) { _, _ -> null })
        fun matches(query: String) = runBlocking {
            val result = search.search(query, "de", DictionarySearchMode.RHYME)
            if (query == "Zelum") assertEquals(2, result.endingMatches)
            result.matches.map { it.word }
        }
        assertEquals(listOf("felum", "rum", "retum"), matches("Zelum"))
        assertEquals(listOf("tu"), matches("Selu"))
        assertEquals(emptyList<String>(), matches("rum"))
    }

    @Test
    fun endingMatchesPageAfterFullRhymesWithoutRepeatingWords() = withDictionaryTestContext { context ->
        val installer = DictionaryInstaller(context)
        val dir = File(context.filesDir, "dictionaries/de/${installer.release.tag}").apply { mkdirs() }
        val mono = (0..60).map { germanRow("short$it", "[tuː]") }
        database(File(dir, "wiktionary.db"), listOf(germanRow("zelu", "[ˈzeːluː]"),
            germanRow("felu", "[ˈfeːluː]"), germanRow("retu", "[ˈʁetuː]")) + mono.first())
        database(File(dir, "espeak.db"), mono)
        val search = DictionarySearch(installer, DictionaryPronunciations(installer) { _, _ -> null })
        val pages = (0..1).map { runBlocking { search.search("zelu", "de", DictionarySearchMode.RHYME, it) } }
        assertEquals(listOf(59, 3), pages.map { it.endingMatches })
        assertEquals(listOf(true, false), pages.map { it.hasNext })
        val words = pages.flatMap { it.matches }.map { it.word }
        assertEquals("felu", words.first())
        assertEquals("retu", words.last())
        assertEquals(63, words.distinct().size)
    }

    @Test
    fun germanRhymeSearchChecksSoundsBeforeTheSharedUnstressedEnding() = withDictionaryTestContext { context ->
        val installer = DictionaryInstaller(context)
        val version = File(context.filesDir, "dictionaries/de/${installer.release.tag}").apply { mkdirs() }
        database(File(version, "wiktionary.db"), listOf(
            germanRow("Tania", "[ˈtani̯a]"), germanRow("Sania", "[ˈzani̯a]"), germanRow("Daria", "[ˈdaʁi̯a]"),
        ))
        val search = DictionarySearch(installer, DictionaryPronunciations(installer) { _, _ -> null })

        val rhymes = runBlocking { search.search("Tania", "de", DictionarySearchMode.RHYME) }

        assertEquals(listOf("sania"), rhymes.matches.map { it.word })
    }

    @Test
    fun shortGermanSuffixesUseAllInputPhonemes() = withDictionaryFixture { installer ->
        val version = File(installer.appContext.filesDir, "dictionaries/de/${installer.release.tag}")
        version.mkdirs()
        database(File(version, "wiktionary.db"), listOf(
            Row("und", "/ʊnt/", "/ t n ʊ /", "ʊ"),
            Row("hund", "/hʊnt/", "/ t n ʊ h /", "ʊ"),
            Row("windhund", "/vɪnthʊnt/", "/ t n ʊ h t n ɪ v /", "ʊ ɪ"),
            Row("Knall", "/knal/", "/ l a n k /", "a"),
            Row("urknall", "/uːɐ̯knal/", "/ l a n k uːɐ̯ /", "a ɐ̯ uː"),
            Row("Ah", "/a/", "/ a /", "a"),
            Row("bah", "/ba/", "/ a b /", "a"),
        ))
        val search = DictionarySearch(installer, DictionaryPronunciations(installer) { _, _ -> null })

        val und = runBlocking { search.search("und", "de", DictionarySearchMode.WORD_SUFFIX) }
        assertEquals(setOf("hund", "windhund"), und.matches.map { it.word }.toSet())
        val hund = runBlocking { search.search("hund", "de", DictionarySearchMode.WORD_SUFFIX) }
        assertEquals(listOf("windhund"), hund.matches.map { it.word })
        val knall = runBlocking { search.search("Knall", "de", DictionarySearchMode.WORD_SUFFIX) }
        assertEquals(listOf("urknall"), knall.matches.map { it.word })
        val ah = runBlocking { search.search("Ah", "de", DictionarySearchMode.WORD_SUFFIX) }
        assertTrue(ah.matches.any { it.word == "bah" })
    }

    @Test
    fun assonanceAppendsShorterTiersAfterExactMatchesAcrossSources() = withDictionaryFixture { installer ->
        val version = File(installer.appContext.filesDir, "dictionaries/de/${installer.release.tag}")
        version.mkdirs()
        database(File(version, "wiktionary.db"), listOf(
            germanRow("source", "/aeiou/"),
            germanRow("four", "/eiou/"),
            germanRow("partial", "/iou/"),
            germanRow("two", "/ou/"),
            germanRow("one", "/u/"),
            germanRow("oneexact", "/bu/"),
            germanRow("wrongBoundary", "/oːu/"),
            germanRow("absent", "/ɑeiou/"),
            germanRow("short", "/æɒ/"),
            germanRow("shortexact", "/bæɒ/"),
            germanRow("extended", "/uæɒ/"),
        ))
        database(File(version, "espeak.db"), listOf(germanRow("exact", "/baeiosu/")))
        val search = DictionarySearch(installer, DictionaryPronunciations(installer) { _, _ -> null })

        val exact = runBlocking { search.search("source", "de", DictionarySearchMode.ASSONANCE) }
        assertEquals(listOf("exact", "four", "absent", "partial", "two"), exact.matches.map { it.word })
        assertTrue(runBlocking { search.search("source", "de", DictionarySearchMode.ASSONANCE, 1) }
            .matches.isEmpty())

        val fallback = runBlocking { search.search("absent", "de", DictionarySearchMode.ASSONANCE) }
        assertEquals(listOf("four", "source", "exact", "partial", "two"), fallback.matches.map { it.word })
        val short = runBlocking { search.search("short", "de", DictionarySearchMode.ASSONANCE) }
        assertEquals(listOf("shortexact"), short.matches.map { it.word })
        val single = runBlocking { search.search("one", "de", DictionarySearchMode.ASSONANCE) }
        assertEquals(listOf("oneexact"), single.matches.map { it.word })
    }

    @Test
    fun assonanceKeepsTierOrderAcrossSourcesAndEveryPage() = withDictionaryFixture { installer ->
        val version = File(installer.appContext.filesDir, "dictionaries/de/${installer.release.tag}")
        version.mkdirs()
        val tiers = listOf(
            "exact" to "/a.e.i.o.u/",
            "four" to "/æ.e.i.o.u/",
            "three" to "/æ.i.o.u/",
            "two" to "/æ.o.u/",
        )
        fun rows(source: String) = buildList {
            for ((tier, ipa) in tiers) {
                repeat(if (tier == "exact" && source == "wiki") 30 else 35) { index ->
                    add(germanRow("$tier$source${index.toString().padStart(3, '0')}", ipa))
                }
            }
        }
        database(File(version, "wiktionary.db"), rows("wiki") + listOf(
            germanRow("source", "/a.e.i.o.u/"),
            germanRow("single", "/u/"),
            germanRow("wrongBoundary", "/oː.u/"),
        ))
        database(File(version, "espeak.db"), rows("espeak") + listOf(
            germanRow("exactwiki000", "/æ.i.o.u/"), // A weaker pronunciation must not replace the exact result.
        ))
        val search = DictionarySearch(installer, DictionaryPronunciations(installer) { _, _ -> null })
        val pages = (0..4).map { page ->
            runBlocking { search.search("source", "de", DictionarySearchMode.ASSONANCE, page) }
        }
        val expected = tiers.flatMap { (tier, _) ->
            listOf("wiki", "espeak").flatMap { source ->
                val count = if (tier == "exact" && source == "wiki") 30 else 35
                (0 until count).map { "$tier$source${it.toString().padStart(3, '0')}" }
            }
        }
        assertEquals(listOf(60, 60, 60, 60, 35), pages.map { it.matches.size })
        assertEquals(listOf(true, true, true, true, false), pages.map { it.hasNext })
        assertEquals(expected, pages.flatMap { it.matches }.map { it.word })
        assertEquals(275, pages.flatMap { it.matches }.map { it.word }.toSet().size)
        assertTrue(pages[1].matches.take(5).all { it.word.startsWith("exact") })
        assertTrue(runBlocking { search.search("source", "de", DictionarySearchMode.ASSONANCE, 5) }
            .matches.isEmpty())
    }

    @Test
    fun assonancePaginatesDistinctBaseForms() = withDictionaryFixture { installer ->
        val version = File(installer.appContext.filesDir, "dictionaries/de/${installer.release.tag}")
        version.mkdirs()
        val rows = buildList {
            add(Row("source", "/ae/", "/ e a /", "e a"))
            repeat(65) { index ->
                val base = "stem${index.toString().padStart(3, '0')}"
                add(Row(base, "/bae/", "/ e a b /", "e a"))
                add(Row("${base}e", "/baen/", "/ n e a b /", "e a"))
            }
        }
        database(File(version, "wiktionary.db"), rows)
        val search = DictionarySearch(installer, DictionaryPronunciations(installer) { _, _ -> null })

        val first = runBlocking { search.search("source", "de", DictionarySearchMode.ASSONANCE) }
        val second = runBlocking { search.search("source", "de", DictionarySearchMode.ASSONANCE, 1) }
        assertEquals(60, first.matches.size)
        assertTrue(first.hasNext)
        assertEquals(5, second.matches.size)
        assertFalse(second.hasNext)
        assertEquals(65, (first.matches + second.matches).map { it.word }.toSet().size)
        assertFalse((first.matches + second.matches).any { it.word.endsWith("e") })
    }

    @Test
    fun assonanceChecksShorterExactKeyBeforeLargeLongerKey() = withDictionaryFixture { installer ->
        val version = File(installer.appContext.filesDir, "dictionaries/de/${installer.release.tag}")
        version.mkdirs()
        database(File(version, "wiktionary.db"), buildList {
            add(germanRow("source", "/aeio/"))
            add(germanRow("source", "/eio/"))
            add(germanRow("base", "/beio/"))
            repeat(70) { index -> add(germanRow("form${index.toString().padStart(2, '0')}", "/baeio/")) }
        })
        val search = DictionarySearch(installer, DictionaryPronunciations(installer) { _, _ -> null })

        val first = runBlocking { search.search("source", "de", DictionarySearchMode.ASSONANCE) }
        assertEquals("base", first.matches.first().word)
        assertTrue(first.hasNext)
    }

    @Test
    fun assonanceCollapsesReleasedGermanInflections() = withDictionaryFixture { installer ->
        val version = File(installer.appContext.filesDir, "dictionaries/de/${installer.release.tag}")
        version.mkdirs()
        database(File(version, "wiktionary.db"), listOf(
            germanRow("verfolgen", "/fɛɐ̯ˈfɔlɡən/"),
            germanRow("verfolgen", "[fɛɐ̯ˈfɔlɡn̩]"),
            germanRow("erblond", "[ɛɐ̯ˈblɔnt]"),
            germanRow("erblonde", "[ɛɐ̯ˈblɔndə]"),
            germanRow("erblonden", "[ɛɐ̯ˈblɔndn̩]"),
            germanRow("erblondende", "[ɛɐ̯ˈblɔndn̩də]"),
            germanRow("erblondendem", "[ɛɐ̯ˈblɔndn̩dəm]"),
            germanRow("erborg", "[ɛɐ̯ˈbɔʁk]"),
            germanRow("erborge", "[ɛɐ̯ˈbɔʁɡə]"),
            germanRow("erborgende", "[ɛɐ̯ˈbɔʁɡn̩də]"),
            germanRow("erborgendem", "[ɛɐ̯ˈbɔʁɡn̩dəm]"),
            germanRow("erborgte", "[ɛɐ̯ˈbɔʁktə]"),
            germanRow("erborgtem", "[ɛɐ̯ˈbɔʁktəm]"),
            germanRow("erborget", "[ɛɐ̯ˈbɔʁɡət]"),
            germanRow("erborgtet", "[ɛɐ̯ˈbɔʁktət]"),
            germanRow("erborgen", "[ɛɐ̯ˈbɔʁɡn̩]"),
            germanRow("erdrossel", "[ɛɐ̯ˈdʁɔsl̩]"),
            germanRow("erdrosseln", "[ɛɐ̯ˈdʁɔsl̩n]"),
            germanRow("erdrosselnde", "[ɛɐ̯ˈdʁɔsl̩ndə]"),
            germanRow("erdrosselte", "[ɛɐ̯ˈdʁɔsl̩tə]"),
            germanRow("verdoppel", "[fɛɐ̯ˈdɔpl̩]"),
            germanRow("verdoppeln", "[fɛɐ̯ˈdɔpl̩n]"),
            germanRow("verdoppelnde", "[fɛɐ̯ˈdɔpl̩ndə]"),
            germanRow("verborgen", "[fɛɐ̯ˈbɔʁɡn̩]"),
            germanRow("verborgenste", "[fɛɐ̯ˈbɔʁɡn̩stə]"),
            germanRow("erfolg", "[ɛɐ̯ˈfɔlk]"),
            germanRow("erfolgen", "[ɛɐ̯ˈfɔlɡn̩]"),
            germanRow("erfolgende", "[ɛɐ̯ˈfɔlɡn̩də]"),
        ))
        val search = DictionarySearch(installer, DictionaryPronunciations(installer) { _, _ -> null })

        val result = runBlocking { search.search("verfolgen", "de", DictionarySearchMode.ASSONANCE) }
        assertEquals(setOf("erblonden", "erborgen", "erdrosseln", "verdoppeln", "verborgen", "erfolgen"),
            result.matches.map { it.word }.toSet())
        assertFalse(result.hasNext)
    }

    @Test
    fun searchesRhymeAssonanceAndWordsWithSourcePrecedence() = withDictionaryFixture { installer ->
        val pronunciations = DictionaryPronunciations(installer) { _, _ -> null }
        val search = DictionarySearch(installer, pronunciations)

        val rhymes = runBlocking { search.search("cat", "en", DictionarySearchMode.RHYME) }
        assertEquals(PronunciationSource.WIKTIONARY, rhymes.pronunciation?.source)
        assertEquals(listOf("bat", "kat", "flat", "cot", "mat"), rhymes.matches.map { it.word })
        assertEquals(PronunciationSource.WIKTIONARY, rhymes.matches.first().source)
        assertEquals(2, rhymes.pronunciation?.ipa?.size)
        assertFalse(rhymes.matches.any { it.word == "cat" })

        val writing = runBlocking { search.search("writing", "en", DictionarySearchMode.RHYME) }
        assertEquals(listOf("lighting"), writing.matches.map { it.word })

        val assonance = runBlocking { search.search("cat", "en", DictionarySearchMode.ASSONANCE) }
        assertTrue(assonance.matches.any { it.word == "bat" })
        assertFalse(assonance.matches.any { it.word == "cut" })

        val prefix = runBlocking { search.search("ba", "en", DictionarySearchMode.WORD_PREFIX) }
        assertEquals(listOf("baiting", "bat"), prefix.matches.map { it.word })
        val suffix = runBlocking { search.search("writing", "en", DictionarySearchMode.WORD_SUFFIX) }
        assertEquals(listOf("lighting"), suffix.matches.map { it.word })
        assertFalse(suffix.matches.any { it.word == "sing" })
        assertFalse(suffix.matches.any { it.word == "writing" })

        val stressShift = runBlocking { search.search("suffixlong", "en", DictionarySearchMode.WORD_SUFFIX) }
        assertEquals("stressshift", stressShift.matches.first().word)

        val jointSuffix = runBlocking { search.search("joint", "en", DictionarySearchMode.WORD_SUFFIX) }
        assertTrue(jointSuffix.matches.isEmpty())
        val pointSuffix = runBlocking { search.search("point", "en", DictionarySearchMode.WORD_SUFFIX) }
        assertEquals(setOf("checkpoint", "outpoint"), pointSuffix.matches.map { it.word }.toSet())
        val batSuffix = runBlocking { search.search("bat", "en", DictionarySearchMode.WORD_SUFFIX) }
        assertTrue(batSuffix.matches.isEmpty())
        val outpointSuffix = runBlocking { search.search("outpoint", "en", DictionarySearchMode.WORD_SUFFIX) }
        assertTrue(outpointSuffix.matches.isEmpty())
        val jointRhymes = runBlocking { search.search("joint", "en", DictionarySearchMode.RHYME) }
        assertTrue(jointRhymes.matches.any { it.word == "point" })
        assertFalse(jointRhymes.matches.any { it.word == "outpoint" })

        val escaped = runBlocking { search.search("a%", "en", DictionarySearchMode.WORD_PREFIX) }
        assertTrue(escaped.matches.isEmpty())
        val underscore = runBlocking { search.search("a_", "en", DictionarySearchMode.WORD_PREFIX) }
        assertTrue(underscore.matches.isEmpty())
        val escapeCharacter = runBlocking { search.search("a!", "en", DictionarySearchMode.WORD_PREFIX) }
        assertTrue(escapeCharacter.matches.isEmpty())

        val file = File(installer.appContext.filesDir, "dictionaries/en/${installer.release.tag}/wiktionary.db")
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            listOf(
                "ghostwriter" to "/ˈɡoʊstɹaɪtɚ/",
                "acrobat" to "/ˈækrəbæt/",
                "action" to "/ˈækʃən/",
                "information" to "/ˌɪnfəˈmeɪʃən/",
            ).forEach { (word, ipa) ->
                val keys = IpaSearchKeys.fromIpa(ipa, "en")!!
                db.execSQL("INSERT INTO dictionary VALUES (?, ?, ?, ?)",
                    arrayOf(word, ipa, keys.reversed, keys.assonance))
            }
        }
        val nativeLookup = DictionaryPronunciations(
            installer, EspeakIpa(InstrumentationRegistry.getInstrumentation().targetContext),
        )
        val found = runBlocking { nativeLookup.lookup("ghostwriter", "en") }!!
        assertEquals(listOf(PronunciationSource.WIKTIONARY, PronunciationSource.ESPEAK_GENERATED),
            found.variants.map { it.source })
        assertEquals("ɡˈəʊstɹaɪtə", found.variants.last().ipa)
        assertTrue(found.variants.last().keys != null)

        val batEnding = runBlocking { search.search("bat", "en", DictionarySearchMode.WORD_SUFFIX) }
        assertEquals(listOf("acrobat"), batEnding.matches.map { it.word })
        val actionEnding = runBlocking { search.search("action", "en", DictionarySearchMode.WORD_SUFFIX) }
        assertTrue(actionEnding.matches.isEmpty())
    }

    private fun withDictionaryFixture(block: (DictionaryInstaller) -> Unit) = withDictionaryTestContext { context ->
        val installer = DictionaryInstaller(context)
        val version = File(context.filesDir, "dictionaries/en/${installer.release.tag}")
        version.mkdirs()
        database(File(version, "wiktionary.db"), listOf(
            Row("cat", "/ˈkæt/", "/ t æ ˈk /", "æ"),
            Row("cat", "/ˈkɑt/", "/ t ɑ ˈk /", "ɑ"),
            Row("kat", "/ˈkæt/", "/ t æ ˈk /", "æ"),
            Row("bat", "/ˈbæt/", "/ t æ ˈb /", "æ"),
            Row("flat", "/ˈflæt/", "/ t æ l ˈf /", "æ"),
            Row("cot", "/ˈkɑt/", "/ t ɑ ˈk /", "ɑ"),
            Row("cut", "/ˈkʌt/", "/ t ʌ ˈk /", "ʌ"),
            Row("writing", "/ˈɹaɪtɪŋ/", "/ ŋ ɪ t aɪ ˈɹ /", "ɪ aɪ"),
            Row("lighting", "/ˈlaɪtɪŋ/", "/ ŋ ɪ t aɪ ˈl /", "ɪ aɪ"),
            Row("sing", "/ˈsɪŋ/", "/ ŋ ɪ ˈs /", "ɪ"),
            Row("baiting", "/ˈbeɪtɪŋ/", "/ ŋ ɪ t eɪ ˈb /", "ɪ eɪ"),
            Row("suffixlong", "/ˈkatɪŋab/", "/ b a ŋ ɪ t a ˈk /", "a ɪ a"),
            Row("stressshift", "/katɪˈŋab/", "/ b a ˈŋ ɪ t a k /", "a ɪ a"),
            Row("joint", "/ˈdʒɔɪnt/", "/ t n ɔɪ ˈdʒ /", "ɔɪ"),
            Row("point", "/ˈpɔɪnt/", "/ t n ɔɪ ˈp /", "ɔɪ"),
            Row("checkpoint", "/ˈtʃɛkpɔɪnt/", "/ t n ɔɪ p k ɛ ˈtʃ /", "ɔɪ ɛ"),
            Row("outpoint", "/aʊtˈpɔɪnt/", "/ t n ɔɪ ˈp t aʊ /", "ɔɪ aʊ"),
            Row("a%mazing", "/əˈmeɪzɪŋ/", "/ ŋ ɪ z eɪ ˈm ə /", "ɪ eɪ ə"),
            Row("a_mazing", "/əˈmeɪzɪŋ/", "/ ŋ ɪ z eɪ ˈm ə /", "ɪ eɪ ə"),
            Row("a!mazing", "/əˈmeɪzɪŋ/", "/ ŋ ɪ z eɪ ˈm ə /", "ɪ eɪ ə"),
        ))
        database(File(version, "espeak.db"), listOf(
            Row("bat", "/ˈbæt/", "/ t æ ˈb /", "æ"),
            Row("mat", "/ˈmæt/", "/ t æ ˈm /", "æ"),
        ))
        block(installer)
    }

    private fun germanRow(word: String, ipa: String): Row {
        val keys = IpaSearchKeys.fromIpa(ipa, "de")!!
        return Row(word, ipa, keys.reversed, keys.assonance)
    }

    private fun database(file: File, rows: List<Row>) {
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.beginTransaction()
            try {
                db.version = 3
                db.execSQL("CREATE TABLE dictionary (word TEXT NOT NULL, ipa TEXT NOT NULL, " +
                    "ipa_reversed TEXT NOT NULL, assonance_reversed TEXT NOT NULL, " +
                    "PRIMARY KEY (word, ipa)) WITHOUT ROWID")
                db.execSQL("CREATE INDEX idx_ipa_reversed ON dictionary(ipa_reversed)")
                db.execSQL("CREATE INDEX idx_assonance_reversed ON dictionary(assonance_reversed)")
                rows.forEach { row ->
                    db.execSQL("INSERT INTO dictionary VALUES (?, ?, ?, ?)",
                        arrayOf(row.word.lowercase(), row.ipa, row.reversed, row.assonance))
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    private class CountingSearchData(
        private val installed: DictionarySearchData,
    ) : DictionarySearchData by installed {
        constructor(installer: DictionaryInstaller) : this(
            InstalledDictionarySearchData(installer, DictionaryPronunciations(installer) { _, _ -> null }),
        )

        var queries = 0
        var rowsRead = 0

        override suspend fun withSource(language: String, source: DictionarySource, scan: suspend (DictionarySearchRows) -> Unit) {
            installed.withSource(language, source) { database ->
                scan(DictionarySearchRows { sql, args, onRow ->
                    queries++
                    database.readWhile(sql, args, onRow).also { rowsRead += it }
                })
            }
        }
    }

    private data class Row(val word: String, val ipa: String, val reversed: String, val assonance: String)
}
