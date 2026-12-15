package com.prosincerity.ghostwriter.dictionary.data

import com.prosincerity.ghostwriter.dictionary.domain.AssonanceFormFilter
import com.prosincerity.ghostwriter.dictionary.domain.CompoundRhymeFilter
import com.prosincerity.ghostwriter.dictionary.domain.DictionaryHeadword
import com.prosincerity.ghostwriter.dictionary.domain.IpaSearchKeys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

internal enum class DictionarySearchMode { RHYME, WORD_PREFIX, WORD_SUFFIX, ASSONANCE, DOUBLE_RHYME }

internal data class DictionaryMatch(
    val word: String,
    val ipa: String,
    val source: PronunciationSource,
    val components: List<String> = emptyList(),
    val keys: IpaSearchKeys.Keys? = null,
)

internal data class DictionarySearchResult(
    val pronunciation: PronunciationResult?,
    val matches: List<DictionaryMatch>,
    val hasNext: Boolean = false,
    val inputHint: String? = null,
)

/** Reads the producer's existing indexes; no database is modified. */
internal class DictionarySearch(
    private val data: DictionarySearchData,
) {
    constructor(
        installer: DictionaryInstaller,
        pronunciations: DictionaryPronunciations = DictionaryPronunciations(installer),
    ) : this(InstalledDictionarySearchData(installer, pronunciations))

    suspend fun search(
        word: String,
        language: String,
        mode: DictionarySearchMode,
        page: Int = 0,
    ): DictionarySearchResult = withContext(Dispatchers.IO) {
        require(page >= 0)
        require(language in data.languages)
        val normalized = DictionaryHeadword.lookupSpelling(word.trim(), language)
        if (normalized.isEmpty()) return@withContext DictionarySearchResult(null, emptyList())
        val firstIndex = page.toLong() * PAGE_SIZE
        require(firstIndex < Int.MAX_VALUE - PAGE_SIZE)
        if (mode == DictionarySearchMode.DOUBLE_RHYME) {
            require(language == "de") { "Double rhyme currently supports German" }
            return@withContext DoubleRhymeSearch(data).search(normalized, page)
        }
        if (DictionaryHeadword.normalizedEligible(word.trim(), language) == null) {
            return@withContext DictionarySearchResult(null, emptyList())
        }
        val nextPageIndex = (firstIndex + PAGE_SIZE).toInt()
        val pronunciation = data.lookup(normalized, language, generateIfMissing = mode == DictionarySearchMode.RHYME)
        val queryKeys = pronunciation?.let { result ->
            if (result.variants.isEmpty()) result.ipa.mapNotNull { IpaSearchKeys.fromIpa(it, language) }
            else result.variants.mapNotNull { it.keys }
        }.orEmpty()
        val plan = DictionarySearchPlan.fromKeys(queryKeys, language, mode)
        val filterGermanCompounds = mode == DictionarySearchMode.RHYME && language == "de" &&
            plan.prefixes.any { !IpaSearchKeys.isShortGermanRime(requireNotNull(it.tokens)) }
        val lexicon = if (filterGermanCompounds) {
            DictionaryLexicon(data, language).also { it.prepare(listOf(normalized)) }
        } else null
        val matches = linkedMapOf<String, DictionaryMatch>()
        val earlierPageWords = mutableSetOf<String>()
        var filteredCount = -1
        var filtered = emptyList<DictionaryMatch>()
        fun visibleMatches(): List<DictionaryMatch> {
            if (filteredCount == matches.size) return filtered
            val collected = matches.values.toList()
            val excluded = when (mode) {
                DictionarySearchMode.RHYME -> if (language != "de" || filterGermanCompounds) {
                    CompoundRhymeFilter.excludedWords(
                        collected.map { CompoundRhymeFilter.Entry(it.word, it.ipa, it.keys) },
                        queryKeys.map { CompoundRhymeFilter.Entry(normalized, "", it) },
                        language,
                        lexicon?.let { it::decompound },
                        headPronunciations = { word -> lexicon?.entries(word).orEmpty().mapNotNull { it.keys } },
                    )
                } else emptySet()
                DictionarySearchMode.ASSONANCE -> AssonanceFormFilter.excludedWords(
                    collected.map { AssonanceFormFilter.Entry(it.word, it.ipa, it.keys) }, language, earlierPageWords,
                )
                else -> emptySet()
            }
            filtered = collected.filterNot { it.word in excluded }
            filteredCount = matches.size
            return filtered
        }
        fun enough(): Boolean {
            val visible = visibleMatches()
            if (mode == DictionarySearchMode.ASSONANCE) {
                // Finalize full pages at the same scan checkpoints on every request.
                // A later family member must not replace an already paged form and
                // shift the offsets used by following pages. Keep one lookahead match.
                val fullPages = (visible.size - 1).coerceAtLeast(0) / PAGE_SIZE
                visible.take(fullPages * PAGE_SIZE).forEach { earlierPageWords += it.word }
            }
            return visible.size > nextPageIndex
        }
        fun result(): DictionarySearchResult {
            val visible = visibleMatches()
            return DictionarySearchResult(
                pronunciation = pronunciation,
                matches = visible.drop(firstIndex.toInt()).take(PAGE_SIZE),
                hasNext = visible.size > nextPageIndex,
            )
        }

        // Every stage visits curated data first and closes each database before advancing.
        suspend fun scanSources(scan: suspend (DictionarySearchRows, PronunciationSource) -> Unit) {
            for (source in DictionarySource.entries) {
                coroutineContext.ensureActive()
                data.withSource(language, source) { database ->
                    scan(database, source.pronunciationSource)
                }
                if (enough()) break
            }
        }

        if (mode == DictionarySearchMode.ASSONANCE) {
            for (key in plan.prefixes) {
                scanSources { database, source ->
                    collectRows(
                        database,
                        "SELECT word, ipa, ipa_reversed, assonance_reversed FROM dictionary WHERE assonance_reversed = ? " +
                            "ORDER BY word, ipa",
                        arrayOf(key.value), normalized, source, matches, ::enough,
                    ) { it.assonance == key.value }
                }
                if (enough()) break
            }
            if (enough()) return@withContext result()

            // Finish exact matches across both sources before appending shorter vowel tiers.
            // Rebuild the same ordered sequence before slicing each requested page.
            for (prefix in plan.assonanceFallbacks) {
                scanSources { database, source ->
                    collectRows(
                        database,
                        "SELECT word, ipa, ipa_reversed, assonance_reversed FROM dictionary WHERE (assonance_reversed = ? OR (assonance_reversed >= ? AND assonance_reversed < ?)) " +
                            "ORDER BY assonance_reversed, word, ipa",
                        arrayOf(prefix, "$prefix ", "$prefix!"), normalized, source, matches, ::enough,
                    ) { keys ->
                        keys.assonance == prefix || keys.assonance.startsWith("$prefix ")
                    }
                }
                if (enough()) break
            }
            return@withContext result()
        }
        scanSources { database, source ->
            if (mode == DictionarySearchMode.WORD_PREFIX) {
                collectRows(
                    database,
                    "SELECT word, ipa, ipa_reversed, assonance_reversed FROM dictionary WHERE word LIKE ? ESCAPE '\\' " +
                        "ORDER BY word, ipa",
                    arrayOf("${escapeLike(normalized)}%"), normalized, source, matches, ::enough,
                ) { true }
            } else {
                for (searchPrefix in plan.prefixes) {
                    val suffix = requireNotNull(searchPrefix.tokens)
                    val candidates = DictionaryTokenQuery(suffix, mode == DictionarySearchMode.RHYME)
                    collectRows(database, candidates.sql, candidates.arguments, normalized, source, matches, ::enough,
                        prepare = { lexicon?.prepare(it.map(DictionaryMatch::word)) }) { keys ->
                        if (mode == DictionarySearchMode.RHYME) IpaSearchKeys.rimeTokens(keys, language) == suffix
                        else IpaSearchKeys.phonemeTokens(keys).takeLast(suffix.size) == suffix
                    }
                    if (enough()) break
                }
            }
        }
        result()
    }

    private suspend fun collectRows(
        database: DictionarySearchRows,
        sql: String,
        args: Array<String>,
        input: String,
        source: PronunciationSource,
        matches: MutableMap<String, DictionaryMatch>,
        enough: () -> Boolean,
        prepare: suspend (List<DictionaryMatch>) -> Unit = {},
        validIpa: (IpaSearchKeys.Keys) -> Boolean,
    ) {
        var offset = 0
        while (!enough()) {
            val added = mutableListOf<DictionaryMatch>()
            val rows = database.read("$sql LIMIT $SCAN_LIMIT OFFSET $offset", args) { candidate, ipa, keys ->
                if (candidate != input && candidate !in matches) {
                    if (validIpa(keys)) {
                        val match = DictionaryMatch(candidate, ipa, source, keys = keys)
                        matches[candidate] = match
                        added += match
                    }
                }
            }
            prepare(added)
            if (rows < SCAN_LIMIT) break
            offset += rows
        }
    }

    private companion object {
        const val PAGE_SIZE = 60
        const val SCAN_LIMIT = 200

        fun escapeLike(value: String): String = buildString {
            value.forEach { character ->
                if (character == '\\' || character == '%' || character == '_') append('\\')
                append(character)
            }
        }
    }
}
