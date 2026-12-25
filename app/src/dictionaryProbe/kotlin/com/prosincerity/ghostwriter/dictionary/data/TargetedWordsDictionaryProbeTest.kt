package com.prosincerity.ghostwriter.dictionary.data

import android.os.Debug
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.prosincerity.ghostwriter.dictionary.domain.DictionaryHeadword
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Manual check of installed dictionary data. Enable with -Pghostwriter.dictionaryProbe=true. */
@RunWith(AndroidJUnit4::class)
class TargetedWordsDictionaryProbeTest {
    @Test
    fun checksRequestedMatchesAcrossInstalledSources() = runBlocking {
        val arguments = InstrumentationRegistry.getArguments()
        val language = requireNotNull(arguments.getString("language")) { "Supply -e language LANG" }
        val mode = arguments.getString("mode")?.let(DictionarySearchMode::valueOf) ?: DictionarySearchMode.RHYME
        val installer = DictionaryInstaller(InstrumentationRegistry.getInstrumentation().targetContext)
        assertTrue("Install a $language dictionary in the debug app first", language in installer.availableLanguages())
        val pronunciations = DictionaryPronunciations(installer)
        arguments.getString("words")?.let { words ->
            for (word in words.split('+').map(String::trim).filter(String::isNotEmpty)) {
                val result = pronunciations.lookup(word, language)
                Log.i("TargetedDictionaryProbe", "$word: ${result?.variants?.map { "${it.ipa} (${it.source})" }}")
            }
            return@runBlocking
        }
        val cases = requireNotNull(arguments.getString("cases")) { "Supply -e cases 'query:expected:excluded'" }
        val search = DictionarySearch(installer, pronunciations)
        if (arguments.getString("benchmark") == "true") {
            fun allocatedBytes() = Debug.getRuntimeStat("art.gc.bytes-allocated")?.toLongOrNull()
            for (case in cases.split(',')) {
                val (searchMode, query, pageNumber) = case.split(':')
                val allocated = allocatedBytes()
                val start = System.nanoTime()
                val result = search.search(query, language, DictionarySearchMode.valueOf(searchMode), pageNumber.toInt())
                val millis = (System.nanoTime() - start) / 1_000_000
                val after = allocatedBytes()
                val memory = if (allocated != null && after != null) "${(after - allocated) / 1024}KiB" else "unavailable"
                val signature = result.toString().hashCode()
                Log.i("DictionaryBench", "$case ${millis}ms $memory ${result.matches.size} $signature")
            }
            return@runBlocking
        }
        val scanAll = mode == DictionarySearchMode.DOUBLE_RHYME && arguments.getString("all") == "true"

        fun spelling(value: String): String {
            val text = if (mode == DictionarySearchMode.DOUBLE_RHYME) value.replace(" + ", " ") else value
            return DictionaryHeadword.lowercaseForLookup(DictionaryHeadword.normalize(text), language)
        }
        fun spellings(value: String): Set<String> = value.split('+').filter { it.isNotBlank() }
            .mapTo(linkedSetOf()) { spelling(it.trim()) }

        val failures = mutableListOf<String>()
        for (case in cases.split(',')) {
            val fields = case.split(':', limit = 3)
            val query = fields.first().trim()
            require(query.isNotEmpty()) { "Each case needs a query word" }
            val expected = spellings(fields.getOrElse(1) { "" })
            val excluded = spellings(fields.getOrElse(2) { "" })
            val matches = linkedMapOf<String, Int>()
            val requestedComponents = if (mode == DictionarySearchMode.DOUBLE_RHYME) {
                (expected + excluded).filter { ' ' in it }.flatMap { it.split(' ') }.toSet()
            } else emptySet()
            val componentMatches = linkedMapOf<String, String>()
            val qualityCounts = mutableMapOf<DoubleRhymeQuality, Int>()
            var page = 0
            do {
                val result = if (scanAll) withContext(Dispatchers.IO) {
                    DoubleRhymeSearch(InstalledDictionarySearchData(installer, pronunciations), Int.MAX_VALUE)
                        .search(spelling(query), 0)
                } else search.search(query, language, mode, page)
                page++
                if (page == 1) {
                    Log.i("TargetedDictionaryProbe", "$query pronunciation: ${result.pronunciation?.ipa}")
                    if (mode == DictionarySearchMode.DOUBLE_RHYME) {
                        for ((quality, rows) in result.matches.groupBy { it.doubleRhymeQuality }) {
                            Log.i("TargetedDictionaryProbe", "$query $quality: ${rows.take(60).joinToString { it.word }}")
                        }
                    }
                }
                result.matches.forEach { match ->
                    val matchPage = if (scanAll) (qualityCounts[match.doubleRhymeQuality] ?: 0) / 60 + 1 else page
                    matches[spelling(match.word)] = matchPage
                    match.doubleRhymeQuality?.let { quality -> qualityCounts[quality] = (qualityCounts[quality] ?: 0) + 1 }
                    for (component in match.components.map(::spelling)) {
                        if (component in requestedComponents) {
                            componentMatches[component] = "page $matchPage (${match.doubleRhymeQuality}): ${match.word} (${match.ipa})"
                        }
                    }
                }
            } while (!scanAll && result.hasNext && (excluded.isNotEmpty() || !matches.keys.containsAll(expected)))
            if (scanAll) page = ((qualityCounts.values.maxOrNull() ?: 0) + 59) / 60

            val requested = expected + excluded
            val reported = if (requested.isEmpty()) matches else requested.associateWith(matches::get)
            Log.i("TargetedDictionaryProbe", "$query ($mode): ${matches.size} matches across $page checked pages: $reported")
            if (qualityCounts.isNotEmpty()) Log.i("TargetedDictionaryProbe", "$query groups: $qualityCounts")
            for (component in requestedComponents) {
                val pronunciation = pronunciations.lookup(component, language)
                Log.i("TargetedDictionaryProbe", "$component: ${pronunciation?.ipa}; result: ${componentMatches[component]}")
            }
            val missing = expected - matches.keys
            val unexpected = excluded.intersect(matches.keys)
            if (missing.isNotEmpty()) failures += "$query missing $missing"
            if (unexpected.isNotEmpty()) failures += "$query unexpectedly matched $unexpected"
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
