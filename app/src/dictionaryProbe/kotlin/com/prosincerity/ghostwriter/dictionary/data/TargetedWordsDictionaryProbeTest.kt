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
        val search = DictionarySearch(installer)

        fun spellings(value: String): Set<String> = value.split('+').filter { it.isNotBlank() }
            .mapTo(linkedSetOf()) { DictionaryHeadword.lookupSpelling(it.trim(), language) }

        val failures = mutableListOf<String>()
        for (case in cases.split(',')) {
            val fields = case.split(':', limit = 3)
            val query = fields.first().trim()
            require(query.isNotEmpty()) { "Each case needs a query word" }
            val expected = spellings(fields.getOrElse(1) { "" })
            val excluded = spellings(fields.getOrElse(2) { "" })
            val matches = linkedMapOf<String, Int>()
            var page = 0
            do {
                val result = search.search(query, language, mode, page)
                page++
                result.matches.forEach { match ->
                    matches[DictionaryHeadword.lookupSpelling(match.word, language)] = page
                }
            } while (result.hasNext && (excluded.isNotEmpty() || !matches.keys.containsAll(expected)))

            val requested = expected + excluded
            val reported = if (requested.isEmpty()) matches else requested.associateWith(matches::get)
            Log.i("TargetedDictionaryProbe", "$query ($mode): ${matches.size} matches across $page checked pages: $reported")
            val missing = expected - matches.keys
            val unexpected = excluded.intersect(matches.keys)
            if (missing.isNotEmpty()) failures += "$query missing $missing"
            if (unexpected.isNotEmpty()) failures += "$query unexpectedly matched $unexpected"
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
