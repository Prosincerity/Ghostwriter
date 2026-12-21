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
internal enum class DoubleRhymeQuality { CLEAN, LOOSE }

internal data class DictionaryMatch(
    val word: String,
    val ipa: String,
    val source: PronunciationSource,
    val components: List<String> = emptyList(),
    val keys: IpaSearchKeys.Keys? = null,
    val doubleRhymeQuality: DoubleRhymeQuality? = null,
)

internal data class DictionarySearchResult(
    val pronunciation: PronunciationResult?,
    val matches: List<DictionaryMatch>,
    val hasNext: Boolean = false,
    val inputHint: String? = null,
    val endingMatches: Int = 0,
)

/** Reads the producer's existing indexes; no database is modified. */
internal class DictionarySearch(
    private val data: DictionarySearchData,
) {
    constructor(
        installer: DictionaryInstaller,
        pronunciations: DictionaryPronunciations = DictionaryPronunciations(installer),
    ) : this(InstalledDictionarySearchData(installer, pronunciations))

    private val doubleRhymes = DoubleRhymeSearch(data)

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
            return@withContext doubleRhymes.search(normalized, page)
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
        if (mode == DictionarySearchMode.RHYME) {
            return@withContext rhymes(normalized, language, pronunciation, queryKeys, plan, firstIndex.toInt())
        }
        val matches = linkedMapOf<String, DictionaryMatch>()
        val earlierPageWords = mutableSetOf<String>()
        var filteredCount = -1
        var filtered = emptyList<DictionaryMatch>()
        fun visibleMatches(): List<DictionaryMatch> {
            if (filteredCount == matches.size) return filtered
            val collected = matches.values
            val excluded = when (mode) {
                DictionarySearchMode.ASSONANCE -> AssonanceFormFilter.excludedWords(
                    collected.map { AssonanceFormFilter.Entry(it.word, it.ipa, it.keys) }, language, earlierPageWords,
                )
                else -> emptySet()
            }
            filtered = if (excluded.isEmpty()) collected.toList() else collected.filterNot { it.word in excluded }
            filteredCount = matches.size
            return filtered
        }
        fun enough(): Boolean {
            // Only assonance needs to freeze earlier choices at each scan boundary.
            // Other filters can only remove matches, so defer them until a page could be full.
            if (mode != DictionarySearchMode.ASSONANCE && matches.size <= nextPageIndex) return false
            if (filteredCount == matches.size) return filtered.size > nextPageIndex
            val visible = visibleMatches()
            if (mode == DictionarySearchMode.ASSONANCE) {
                // Finalize full pages at the same scan checkpoints on every request.
                // A later family member must not replace an already paged form and
                // shift the offsets used by following pages. Keep one lookahead match.
                val fullPages = (visible.size - 1).coerceAtLeast(0) / PAGE_SIZE
                for (index in 0 until fullPages * PAGE_SIZE) {
                    earlierPageWords += visible[index].word
                }
            }
            return visible.size > nextPageIndex
        }
        fun result(): DictionarySearchResult {
            val visible = visibleMatches()
            return DictionarySearchResult(
                pronunciation = pronunciation,
                matches = visible.subList(firstIndex.toInt().coerceAtMost(visible.size),
                    nextPageIndex.coerceAtMost(visible.size)).toList(),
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
                // Resume after the last spelling. Its first IPA has already won,
                // even if more variants of the same word cross the batch boundary.
                val pattern = "${escapeLike(normalized)}%"
                var after = normalized
                while (matches.size <= nextPageIndex) {
                    val limit = (nextPageIndex + 1 - matches.size).coerceIn(PAGE_SIZE, SCAN_LIMIT)
                    val rows = database.read(
                        "SELECT word, ipa, ipa_reversed, assonance_reversed FROM dictionary " +
                            "WHERE word > ? AND word LIKE ? ESCAPE '\\' ORDER BY word, ipa LIMIT $limit",
                        arrayOf(after, pattern),
                    ) { word, ipa, keys ->
                        after = word
                        if (word !in matches) {
                            matches[word] = DictionaryMatch(word, ipa, source, keys = keys)
                        }
                    }
                    if (rows < limit) break
                }
            } else {
                for (searchPrefix in plan.prefixes) {
                    val suffix = requireNotNull(searchPrefix.tokens)
                    val candidates = DictionaryTokenQuery(suffix, rhyme = false)
                    collectRows(database, candidates.sql, candidates.arguments, normalized, source, matches, ::enough,
                        nextPageIndex = nextPageIndex) { keys ->
                        IpaSearchKeys.phonemeTokens(keys).takeLast(suffix.size) == suffix
                    }
                    if (enough()) break
                }
            }
        }
        result()
    }

    private suspend fun rhymes(
        normalized: String,
        language: String,
        pronunciation: PronunciationResult?,
        queryKeys: List<IpaSearchKeys.Keys>,
        plan: DictionarySearchPlan,
        firstIndex: Int,
    ): DictionarySearchResult {
        val nextPageIndex = firstIndex + PAGE_SIZE
        val filterGermanCompounds = language == "de" &&
            plan.prefixes.any { !IpaSearchKeys.isShortGermanRime(requireNotNull(it.tokens)) }
        val lexicon = if (filterGermanCompounds) {
            DictionaryLexicon(data, language).also { it.prepare(listOf(normalized)) }
        } else null
        val exclude = if (language == "de" && lexicon == null) null else CompoundRhymeFilter.exclusionTest(
            queryKeys.map { CompoundRhymeFilter.Entry(normalized, "", it) }, language, lexicon?.let { it::decompound },
            headPronunciations = { word -> lexicon?.entries(word).orEmpty().mapNotNull { it.keys } },
        )
        val visible = mutableListOf<DictionaryMatch>()
        val seen = mutableSetOf(normalized)
        val pending = mutableListOf<DictionaryMatch>()
        suspend fun flush() {
            if (pending.isEmpty()) return
            lexicon?.prepare(pending.map { it.word })
            for (match in pending) {
                if (exclude == null || !exclude(CompoundRhymeFilter.Entry(match.word, match.ipa, match.keys))) {
                    visible += match
                    if (visible.size > nextPageIndex) break
                }
            }
            pending.clear()
        }
        val queries = plan.prefixes.map { prefix ->
            val suffix = requireNotNull(prefix.tokens)
            suffix to DictionaryTokenQuery(suffix, rhyme = true)
        }
        for (source in DictionarySource.entries) {
            coroutineContext.ensureActive()
            data.withSource(language, source) { database ->
                for ((suffix, candidates) in queries) {
                    // Many index hits have the wrong stress. Stream a sorted cursor once
                    // and batch only the words that need a dictionary-backed split.
                    database.readWhile(candidates.sql, candidates.arguments) { candidate, ipa, keys ->
                        if (candidate !in seen && IpaSearchKeys.rimeTokens(keys, language) == suffix) {
                            seen += candidate
                            pending += DictionaryMatch(candidate, ipa, source.pronunciationSource, keys = keys)
                            // If compound filtering leaves only a small gap, avoid
                            // splitting another full page to find a single lookahead.
                            val minimumBatch = if (lexicon == null) 1 else 12
                            val remaining = nextPageIndex + 1 - visible.size
                            if (pending.size >= remaining.coerceIn(minimumBatch, SCAN_LIMIT)) flush()
                        }
                        visible.size <= nextPageIndex
                    }
                    if (visible.size + pending.size > nextPageIndex) flush()
                    if (visible.size > nextPageIndex) break
                }
            }
            if (visible.size > nextPageIndex) break
        }
        flush()
        val fullCount = visible.size
        if (language == "de" && fullCount <= nextPageIndex) {
            visible += endingMatches(queryKeys, seen, nextPageIndex + 1 - fullCount)
        }
        val page = visible.drop(firstIndex).take(PAGE_SIZE)
        val fullOnPage = (fullCount - firstIndex).coerceIn(0, page.size)
        return DictionarySearchResult(pronunciation, page, visible.size > nextPageIndex,
            endingMatches = page.size - fullOnPage)
    }

    /** Keep a later long vowel and its complete coda. Never shorten a reduced ending. */
    private suspend fun endingMatches(
        query: List<IpaSearchKeys.Keys>, seen: Set<String>, limit: Int,
    ): List<DictionaryMatch> {
        fun pattern(vowels: String) = vowels.replace("ː", "").replace('ɑ', 'a')
        val endings = query.mapNotNull { keys ->
            val rime = IpaSearchKeys.rimeTokens(keys, "de") ?: return@mapNotNull null
            val last = rime.indexOfLast { IpaSearchKeys.isVowel(it, "de") }
            if (last <= 0 || !rime[last].endsWith('ː')) return@mapNotNull null
            rime.drop(last) to pattern(keys.assonance)
        }.groupBy({ it.first }, { it.second })
        if (endings.isEmpty()) return emptyList()

        val single = linkedMapOf<String, DictionaryMatch>()
        val longer = linkedMapOf<String, DictionaryMatch>()
        for ((suffix, patterns) in endings) {
            // A dictionary can include inflected variants of the same headword.
            // Avoid adding an entire extra family for a trailing genitive or plural s.
            if (suffix.last() == "s" && suffix.dropLast(1) in endings) continue
            val candidates = DictionaryTokenQuery(suffix, rhyme = true, singleVowelFirst = true)
            for (source in DictionarySource.entries) {
                data.withSource("de", source) { database ->
                    database.readWhile(candidates.sql, candidates.arguments) { word, ipa, keys ->
                        val mono = ' ' !in keys.assonance
                        if (!mono && longer.size >= limit) return@readWhile false
                        if (word !in seen && word !in single && (mono || pattern(keys.assonance) in patterns) &&
                            IpaSearchKeys.phonemeTokens(keys).takeLast(suffix.size) == suffix) {
                            val match = DictionaryMatch(word, ipa, source.pronunciationSource, keys = keys)
                            if (mono) {
                                single[word] = match
                                longer.remove(word)
                            } else longer.putIfAbsent(word, match)
                        }
                        single.size < limit
                    }
                }
                if (single.size >= limit) return single.values.toList()
            }
        }
        return (single.values + longer.values).take(limit)
    }

    private suspend fun collectRows(
        database: DictionarySearchRows,
        sql: String,
        args: Array<String>,
        input: String,
        source: PronunciationSource,
        matches: MutableMap<String, DictionaryMatch>,
        enough: () -> Boolean,
        nextPageIndex: Int? = null,
        validIpa: (IpaSearchKeys.Keys) -> Boolean,
    ) {
        var offset = 0
        while (!enough()) {
            // Avoid rerunning the sorted token query at checkpoints where even
            // accepting every row cannot fill the page plus lookahead. Assonance
            // retains every checkpoint because it freezes earlier form choices.
            val remaining = nextPageIndex?.let { (it - matches.size).coerceAtLeast(0) } ?: 0
            val batches = (remaining / SCAN_LIMIT + 1).coerceAtMost(MAX_TOKEN_BATCHES)
            val limit = batches * SCAN_LIMIT
            val rows = database.read("$sql LIMIT $limit OFFSET $offset", args) { candidate, ipa, keys ->
                if (candidate != input && candidate !in matches) {
                    if (validIpa(keys)) {
                        val match = DictionaryMatch(candidate, ipa, source, keys = keys)
                        matches[candidate] = match
                    }
                }
            }
            if (rows < limit) break
            offset += rows
        }
    }

    private companion object {
        const val PAGE_SIZE = 60
        const val SCAN_LIMIT = 200
        const val MAX_TOKEN_BATCHES = 10

        fun escapeLike(value: String): String = buildString {
            value.forEach { character ->
                if (character == '\\' || character == '%' || character == '_') append('\\')
                append(character)
            }
        }
    }
}
