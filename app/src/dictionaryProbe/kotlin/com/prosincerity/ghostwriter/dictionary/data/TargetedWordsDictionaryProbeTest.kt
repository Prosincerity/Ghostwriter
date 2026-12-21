package com.prosincerity.ghostwriter.dictionary.data

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.prosincerity.ghostwriter.dictionary.domain.DictionaryHeadword
import kotlinx.coroutines.runBlocking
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
        val cases = requireNotNull(arguments.getString("cases")) { "Supply -e cases 'query:expected:excluded'" }
        val installer = DictionaryInstaller(InstrumentationRegistry.getInstrumentation().targetContext)
        assertTrue("Install a $language dictionary in the debug app first", language in installer.availableLanguages())
        val pronunciations = DictionaryPronunciations(installer)
        val search = DictionarySearch(installer, pronunciations)

        fun spelling(value: String): String = DictionaryHeadword.lookupSpelling(
            if (mode == DictionarySearchMode.DOUBLE_RHYME) value.replace(" + ", " ") else value,
            language,
        )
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
            var page = 0
            do {
                val result = search.search(query, language, mode, page)
                page++
                if (page == 1) {
                    Log.i("TargetedDictionaryProbe", "$query pronunciation: ${result.pronunciation?.ipa}")
                }
                result.matches.forEach { match ->
                    matches[spelling(match.word)] = page
                    for (component in match.components.map(::spelling)) {
                        if (component in requestedComponents) {
                            componentMatches[component] = "page $page: ${match.word} (${match.ipa})"
                        }
                    }
                }
            } while (result.hasNext && (excluded.isNotEmpty() || !matches.keys.containsAll(expected)))

            val requested = expected + excluded
            val reported = if (requested.isEmpty()) matches else requested.associateWith(matches::get)
            Log.i("TargetedDictionaryProbe", "$query ($mode): ${matches.size} matches across $page checked pages: $reported")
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
