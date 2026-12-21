package com.prosincerity.ghostwriter.dictionary.data

import com.prosincerity.ghostwriter.dictionary.domain.AssonanceFormFilter
import com.prosincerity.ghostwriter.dictionary.domain.DoubleRhymePhonetics
import com.prosincerity.ghostwriter.dictionary.domain.GermanDecompounder
import com.prosincerity.ghostwriter.dictionary.domain.IpaSearchKeys
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/** German two-anchor search with clean results reserving components before loose results. */
internal class DoubleRhymeSearch(private val data: DictionarySearchData, private val pageSize: Int = 60) {
    // Keep only the finished rows for the current search. A page never owns a
    // cursor, a lexicon or a candidate bucket.
    private class Selection(
        val input: String,
        val version: List<String>?,
        val pronunciation: PronunciationResult,
        val clean: List<DictionaryMatch>,
        val loose: List<DictionaryMatch>,
    ) {
        fun page(number: Int, size: Int): DictionarySearchResult {
            val offset = number * size
            val end = offset + size
            fun slice(rows: List<DictionaryMatch>) =
                rows.subList(offset.coerceAtMost(rows.size), end.coerceAtMost(rows.size))
            return DictionarySearchResult(pronunciation, slice(clean) + slice(loose),
                clean.size > end || loose.size > end)
        }
    }

    @Volatile private var lastSelection: Selection? = null

    suspend fun search(input: String, page: Int): DictionarySearchResult {
        val version = data.version("de")
        val previous = lastSelection
        if (version != null && previous != null && previous.input == input && previous.version == version) {
            return previous.page(page, pageSize)
        }
        val lexicon = DictionaryLexicon(data, "de")
        val tokens = input.split(Regex("\\s+")).filter(String::isNotEmpty)
        suspend fun incomplete(hint: String) = DictionarySearchResult(
            tokens.singleOrNull()?.let { data.lookup(it, "de") }, emptyList(), inputHint = hint,
        )
        val anchors = when (tokens.size) {
            1 -> {
                lexicon.prepare(tokens)
                val parts = lexicon.decompound(input)
                if (parts.size < 2) return incomplete(
                    "Double rhyme needs two parts. Try entering two words or a compound the dictionary can split.",
                )
                listOf(parts.dropLast(1).joinToString("") { it.surface }, parts.last().surface)
            }
            2 -> tokens
            else -> return incomplete("Enter a compound or exactly two words for Double rhyme.")
        }
        val leftIpa = data.lookup(anchors[0], "de")
            ?: return incomplete("No dictionary pronunciation for “${anchors[0]}”. Try another word for that part.")
        val rightIpa = if (anchors[1] == anchors[0]) leftIpa else
            data.lookup(anchors[1], "de")
                ?: return incomplete("No dictionary pronunciation for “${anchors[1]}”. Try another word for that part.")
        fun forms(anchor: PronunciationResult) = anchor.variants.map { it.ipa to it.source }.distinct()
            .ifEmpty { anchor.ipa.map { it to anchor.source } }
        val rightForms = forms(rightIpa)
        val combined = forms(leftIpa).flatMap { (left, leftSource) ->
            rightForms.map { (right, rightSource) ->
                DictionaryMatch(input, "$left $right", weakerSource(leftSource, rightSource))
            }
        }.distinct()
        val wholePronunciation = if (tokens.size == 1) data.lookup(input, "de") else null
        val pronunciation = wholePronunciation ?: PronunciationResult(combined.map { it.ipa }.distinct(),
            weakerSource(leftIpa.source, rightIpa.source), combined)
        fun profiles(result: PronunciationResult) = if (result.variants.isEmpty()) {
            result.ipa.mapNotNull(DoubleRhymePhonetics::keys)
        } else result.variants.mapNotNull { it.keys?.let(DoubleRhymePhonetics::normalized) }
        var leftProfiles = profiles(leftIpa)
        var rightProfiles = profiles(rightIpa)
        fun combinedKeys(left: IpaSearchKeys.Keys, right: IpaSearchKeys.Keys) =
            IpaSearchKeys.Keys(left.tokens + right.tokens, "", "${right.assonance} ${left.assonance}".trim())
        if (tokens.size == 1) {
            // Component lookups can include unrelated inflections or pronunciations.
            // Prefer combinations that occur in the actual compound pronunciation.
            val wholeVowels = wholePronunciation?.let(::profiles).orEmpty().map { it.assonance }.toSet()
            val compatible = leftProfiles.flatMap { left -> rightProfiles.map { right -> left to right } }
                .filter { (left, right) -> combinedKeys(left, right).assonance in wholeVowels }
            if (compatible.isNotEmpty()) {
                leftProfiles = compatible.map { it.first }.distinct()
                rightProfiles = compatible.map { it.second }.distinct()
            }
        }
        val leftMatcher = DoubleRhymePhonetics.Matcher(emptyList(), leftProfiles, varyLength = true)
        val finalSound = leftProfiles.map { IpaSearchKeys.phonemeTokens(it).lastOrNull() }.distinct().singleOrNull()
        val rightMatcher = DoubleRhymePhonetics.Matcher(emptyList(), rightProfiles, rankOnset = true,
            precedingConsonant = finalSound?.takeUnless { IpaSearchKeys.isVowel(it, "de") })
        val used = mutableSetOf<String>()
        val clean = mutableListOf<DictionaryMatch>()
        val loose = mutableListOf<DictionaryMatch>()
        fun reserve(match: DictionaryMatch, quality: DoubleRhymeQuality) {
            val words = match.components.ifEmpty { listOf(match.word) }.map(GermanDecompounder::key)
            if (words.any { it in used } || (words.size == 2 && words[0] == words[1])) return
            used += words
            val target = if (quality == DoubleRhymeQuality.CLEAN) clean else loose
            target += match.copy(doubleRhymeQuality = quality)
        }
        fun identity(parts: List<String>): Boolean = parts.indices.all { index ->
            lexicon.decompound(parts[index]).last().lemma == lexicon.decompound(anchors[index]).last().lemma
        }
        val pairs = leftProfiles.flatMap { left -> rightProfiles.map { right -> combinedKeys(left, right) } }
        val exactCompoundVowels = pairs.map { it.assonance }.toSet()
        val compounds = mutableListOf<DictionaryMatch>()
        forEachCandidate(DoubleRhymePhonetics.Matcher(emptyList(), pairs, varyLength = true)) { word, ipa, source, keys, normalized ->
            // Only the first anchor can relax vowel length, including in an attested word.
            if (rightProfiles.any { right ->
                    val prefix = "${right.assonance} "
                    normalized.assonance.startsWith(prefix) && leftProfiles.any { left ->
                        normalized.assonance.removePrefix(prefix).replace("ː", "") == left.assonance.replace("ː", "")
                    }
                }) compounds += DictionaryMatch(word, ipa, source, keys = keys)
        }
        lexicon.prepare(compounds.map { it.word })
        // Linked stems and multi-part modifiers can need extra lookups. Resolve
        // their surface forms in batches instead of opening both sources per word.
        val attested = mutableListOf<ScoredCompound>()
        val joined = anchors.joinToString("")
        fun checkWholeWord(compound: DictionaryMatch) {
            if (compound.word != joined && compound.word !in anchors) {
                spanningWord(compound, leftMatcher, rightMatcher)?.let(attested::add)
            }
        }
        val splitCompounds = compounds.mapNotNull { compound ->
            coroutineContext.ensureActive()
            val parts = lexicon.decompound(compound.word)
            if (parts.size < 2) {
                checkWholeWord(compound)
                return@mapNotNull null
            }
            val surfaces = listOf(parts.dropLast(1).joinToString("") { it.surface }, parts.last().surface)
            compound.copy(components = surfaces)
        }
        lexicon.load(splitCompounds.flatMap { it.components })
        for (compound in splitCompounds) {
            coroutineContext.ensureActive()
            val surfaces = compound.components
            if (identity(surfaces)) continue
            val leftEntries = lexicon.entries(surfaces[0])
            val rightEntries = lexicon.entries(surfaces[1])
            if (leftEntries.isEmpty() || rightEntries.isEmpty()) {
                // A plausible stem does not guarantee a standalone pronunciation.
                checkWholeWord(compound.copy(components = emptyList()))
                continue
            }
            val leftScore = leftEntries.bestScore(leftMatcher)
            val rightScore = rightEntries.bestScore(rightMatcher)
            val keys = DoubleRhymePhonetics.normalized(requireNotNull(compound.keys))
            val actual = compoundScores(keys, rightEntries, leftMatcher, rightMatcher)
            val first = actual?.first ?: leftScore ?: continue
            val second = actual?.second ?: rightScore ?: continue
            // The loose phase retains only candidates eligible under the original
            // independent-component and exact vowel-key rules.
            val legacy = keys.assonance in exactCompoundVowels
            attested += ScoredCompound(compound,
                first.copy(legacyDistance = leftScore?.legacyDistance.takeIf { legacy }),
                second.copy(legacyDistance = rightScore?.legacyDistance.takeIf { legacy }))
        }
        val compoundRank = compareBy<ScoredCompound> { it.left.cost + it.right.cost }
            .thenBy { it.right.onsetCost }.thenBy { it.match.source.ordinal }.thenBy { it.match.word }.thenBy { it.match.ipa }
        val rankedCompounds = attested.filter { DoubleRhymePhonetics.clean(it.left, it.right) }.sortedWith(compoundRank)
            .distinctBy { GermanDecompounder.key(it.match.word) }
        val queryForm = wholePronunciation?.let { result ->
            profiles(result).firstOrNull()?.let { AssonanceFormFilter.Entry(input, "", it) }
        }
        val excludedCompounds = AssonanceFormFilter.excludedWords(
            rankedCompounds.map {
                AssonanceFormFilter.Entry(it.match.word, it.match.ipa, it.match.keys, it.left.cost + it.right.cost)
            } + listOfNotNull(queryForm),
            "de", setOf(input),
        )
        val cleanCompounds = rankedCompounds.filter { it.match.word !in excludedCompounds }
        cleanCompounds.filter { it.right.strong }
            .forEach { reserve(it.match, DoubleRhymeQuality.CLEAN) }

        suspend fun ranked(matcher: DoubleRhymePhonetics.Matcher, anchor: String): RankedWords {
            val anchorKey = GermanDecompounder.key(anchor)
            val byRime = mutableMapOf<Pair<String, List<String>>, ScoredWord>()
            val legacy = mutableMapOf<String, ScoredWord>()
            forEachCandidate(matcher) { word, ipa, source, _, normalized ->
                val rime = IpaSearchKeys.rimeTokens(normalized, "de") ?: return@forEachCandidate
                val score = matcher.score(normalized, rime) ?: return@forEachCandidate
                val key = GermanDecompounder.key(word)
                val candidate = ScoredWord(DictionaryMatch(word, ipa, source, keys = normalized), score,
                    key, rime)
                val rimeKey = key to candidate.rime
                val previous = byRime[rimeKey]
                if (previous == null) byRime[rimeKey] = candidate
                else {
                    // Several stored variants agreeing on a rime support that choice.
                    val winner = if (cleanRank.compare(candidate, previous.copy(support = 1)) < 0) candidate else previous
                    byRime[rimeKey] = winner.copy(support = previous.support + 1)
                }
                val old = legacy[key]
                if (key != anchorKey && key !in used && score.legacyDistance != null &&
                    (old == null || looseRank.compare(candidate, old) < 0)) legacy[key] = candidate
            }
            val winners = linkedMapOf<String, ScoredWord>()
            val ambiguous = mutableSetOf<String>()
            for (candidate in byRime.values.sortedWith(cleanRank)) {
                val winner = winners.putIfAbsent(candidate.key, candidate)
                if (winner != null && candidate.score.cost > winner.score.cost) {
                    ambiguous += candidate.key
                }
            }
            val ordered = winners.values
            coroutineContext.ensureActive()
            val preserved = mutableSetOf<String>()
            val forms = ordered.mapNotNull {
                if (it.key == anchorKey || it.key in used) preserved += it.match.word
                if (it.match.word.all(Char::isLetter)) {
                    AssonanceFormFilter.Entry(it.match.word, it.match.ipa, it.match.keys, it.score.cost, it.key in ambiguous)
                } else null
            }
            val excluded = AssonanceFormFilter.excludedWords(forms, "de", preserved)
            coroutineContext.ensureActive()
            return RankedWords(ordered.filter { it.match.word !in excluded && it.key !in used },
                legacy.values.sortedWith(looseRank))
        }
        // Each anchor owns its matcher and cursors. Both see the same reserved
        // compounds, and pairing only mutates that set once both scans finish.
        val (left, right) = coroutineScope {
            val right = async { ranked(rightMatcher, anchors[1]) }
            ranked(leftMatcher, anchors[0]) to right.await()
        }
        suspend fun pairWords(firstWords: List<ScoredWord>, secondWords: List<ScoredWord>, quality: DoubleRhymeQuality) {
            val remaining = secondWords.associateByTo(linkedMapOf()) { it.key }
            used.forEach(remaining::remove)
            for (first in firstWords) {
                coroutineContext.ensureActive()
                val firstKey = first.key
                if (firstKey in used) continue
                val choices = remaining.entries.iterator()
                if (!choices.hasNext()) break
                var choice = choices.next()
                while (choice.key == firstKey || (firstKey == anchors[0] && choice.key == anchors[1])) {
                    if (!choices.hasNext()) break
                    choice = choices.next()
                }
                if (choice.key == firstKey || (firstKey == anchors[0] && choice.key == anchors[1])) continue
                val second = choice.value
                if (quality == DoubleRhymeQuality.CLEAN && !DoubleRhymePhonetics.clean(first.score, second.score)) continue
                remaining.remove(firstKey)
                remaining.remove(choice.key)
                reserve(DictionaryMatch("${first.match.word} + ${second.match.word}", "${first.match.ipa} + ${second.match.ipa}",
                    weakerSource(first.match.source, second.match.source), listOf(first.match.word, second.match.word)), quality)
            }
        }
        // When the second rhyme is strong, offer different first rime patterns before
        // repeating the same pattern with another onset or spelling.
        val leftAlternatives = left.clean.filter { it.key != anchors[0] }
        val rightAlternatives = right.clean.filter { it.key != anchors[1] }
        val seen = mutableSetOf<List<String>>()
        val (varied, repeated) = leftAlternatives.sortedBy { it.score.legacyDistance == null }.partition { seen.add(it.rime) }
        val rightAnchor = right.clean.filter { it.key == anchors[1] }
        pairWords(varied + repeated, rightAlternatives.filter { it.score.cost == 0 }, DoubleRhymeQuality.CLEAN)
        cleanCompounds.filter { !it.right.strong }
            .forEach { reserve(it.match, DoubleRhymeQuality.CLEAN) }
        pairWords(leftAlternatives, rightAlternatives, DoubleRhymeQuality.CLEAN)

        val looseCompounds = attested.filter { it.left.legacyDistance != null && it.right.legacyDistance != null }
            .sortedWith(compareBy<ScoredCompound> { requireNotNull(it.left.legacyDistance) + requireNotNull(it.right.legacyDistance) }
                .thenBy { it.match.source.ordinal }.thenBy { it.match.word }.thenBy { it.match.ipa })
        for (compound in looseCompounds.distinctBy { GermanDecompounder.key(it.match.word) }) {
            coroutineContext.ensureActive()
            reserve(compound.match, DoubleRhymeQuality.LOOSE)
        }
        // Give exact closed endings a close partner before the broad vowel-only
        // pass consumes those words. A changed stressed vowel stays in Loose.
        if (leftMatcher.closedEndings.isNotEmpty()) {
            val partners = rightAlternatives.filter { it.score.close && it.key !in used }
            if (partners.isNotEmpty()) {
                val endings = endingAlternatives(leftMatcher, used + anchors[0])
                pairWords(endings, partners, DoubleRhymeQuality.LOOSE)
            }
        }
        pairWords(left.loose, right.loose, DoubleRhymeQuality.LOOSE)
        // A pair may retain one input component when the other component could not
        // be paired with a different spelling. Do not displace two changed words.
        val leftAnchor = left.clean.filter { it.key == anchors[0] }
        pairWords(leftAlternatives, rightAnchor, DoubleRhymeQuality.CLEAN)
        pairWords(leftAnchor, rightAlternatives, DoubleRhymeQuality.CLEAN)
        coroutineContext.ensureActive()
        val selection = Selection(input, version, pronunciation, clean, loose)
        if (version != null && version == data.version("de")) lastSelection = selection
        return selection.page(page, pageSize)
    }

    private data class ScoredWord(val match: DictionaryMatch, val score: DoubleRhymePhonetics.Score, val key: String, val rime: List<String>, val support: Int = 1)
    private data class RankedWords(val clean: List<ScoredWord>, val loose: List<ScoredWord>)
    private data class ScoredCompound(val match: DictionaryMatch, val left: DoubleRhymePhonetics.Score, val right: DoubleRhymePhonetics.Score)
    private val cleanRank = compareBy<ScoredWord> { it.score.cost }.thenBy { it.score.onsetCost }.thenBy { it.match.source.ordinal }
        .thenByDescending { it.support }.thenBy { it.match.word }.thenBy { it.match.ipa }
    private val looseRank = compareBy<ScoredWord> { requireNotNull(it.score.legacyDistance) }.thenBy { it.match.source.ordinal }
        .thenBy { it.match.word }.thenBy { it.match.ipa }

    private suspend fun endingAlternatives(
        matcher: DoubleRhymePhonetics.Matcher,
        excluded: Set<String>,
    ): List<ScoredWord> {
        val words = mutableMapOf<String, ScoredWord>()
        for (ending in matcher.closedEndings) {
            val query = DictionaryTokenQuery(ending, rhyme = true)
            for (source in DictionarySource.entries) {
                data.withSource("de", source) { database ->
                    database.read(query.sql, query.arguments) { word, ipa, keys ->
                        val key = GermanDecompounder.key(word)
                        if (key in excluded) return@read
                        val normalized = DoubleRhymePhonetics.normalized(keys)
                        val rime = IpaSearchKeys.rimeTokens(normalized, "de") ?: return@read
                        val score = matcher.endingScore(normalized, rime) ?: return@read
                        val match = DictionaryMatch(word, ipa, source.pronunciationSource, keys = normalized)
                        val candidate = ScoredWord(match, score, key, rime)
                        val previous = words[key]
                        if (previous == null || cleanRank.compare(candidate, previous) < 0) words[key] = candidate
                    }
                }
            }
        }
        return words.values.sortedWith(cleanRank)
    }

    private fun List<DictionaryMatch>.bestScore(matcher: DoubleRhymePhonetics.Matcher): DoubleRhymePhonetics.Score? {
        val scores = mapNotNull { match -> match.keys?.let(DoubleRhymePhonetics::normalized)?.let(matcher::score) }
        return scores.minWithOrNull(compareBy<DoubleRhymePhonetics.Score> { it.cost }.thenBy { it.onsetCost })
            ?.copy(legacyDistance = scores.mapNotNull { it.legacyDistance }.minOrNull())
    }

    /** A single headword can carry two marked beats without a lexical compound split. */
    private fun spanningWord(
        match: DictionaryMatch,
        left: DoubleRhymePhonetics.Matcher,
        right: DoubleRhymePhonetics.Matcher,
    ): ScoredCompound? {
        val tokens = DoubleRhymePhonetics.normalized(requireNotNull(match.keys)).tokens
        val boundary = tokens.indexOfLast { it == "ˈ" || it == "ˌ" }
        if (boundary <= 0 || tokens.take(boundary).none { it == "ˈ" || it == "ˌ" }) return null
        val first = left.score(segment(tokens.take(boundary))) ?: return null
        if (!first.close) return null
        val second = right.score(segment(tokens.drop(boundary))) ?: return null
        if (second.cost != 0) return null
        return ScoredCompound(match, first.copy(legacyDistance = null), second.copy(legacyDistance = null))
    }

    private fun segment(tokens: List<String>) =
        IpaSearchKeys.Keys(tokens, "", DoubleRhymePhonetics.vowelKey(tokens))

    private fun compoundScores(
        keys: IpaSearchKeys.Keys,
        rightEntries: List<DictionaryMatch>,
        leftMatcher: DoubleRhymePhonetics.Matcher,
        rightMatcher: DoubleRhymePhonetics.Matcher,
    ): Pair<DoubleRhymePhonetics.Score, DoubleRhymePhonetics.Score>? {
        val vowels = keys.tokens.indices.filter { IpaSearchKeys.isVowel(keys.tokens[it], "de") }
        if (vowels.size != 2) return null
        val sounds = IpaSearchKeys.phonemeTokens(keys)
        val stressBoundary = (vowels[0] + 1 until vowels[1]).firstOrNull {
            keys.tokens[it] == "ˈ" || keys.tokens[it] == "ˌ"
        }
        val boundary = if (stressBoundary != null) IpaSearchKeys.phonemeTokens(keys.tokens.take(stressBoundary)).size else {
            rightEntries.mapNotNull { it.keys?.let(DoubleRhymePhonetics::normalized)?.let(IpaSearchKeys::phonemeTokens) }
                .filter { it.size < sounds.size && sounds.takeLast(it.size) == it }.minOfOrNull { sounds.size - it.size }
                ?: IpaSearchKeys.phonemeTokens(keys.tokens.take(vowels[1])).size
        }
        val first = leftMatcher.score(segment(sounds.take(boundary))) ?: return null
        val second = rightMatcher.score(segment(sounds.drop(boundary))) ?: return null
        return first to second
    }

    private suspend fun forEachCandidate(
        matcher: DoubleRhymePhonetics.Matcher,
        accept: (String, String, PronunciationSource, IpaSearchKeys.Keys, IpaSearchKeys.Keys) -> Unit,
    ) {
        val keys = matcher.indexKeys()
        if (keys.isEmpty()) return
        // A shorter indexed sequence can only regain a missing schwa from
        // a syllabic consonant. Skip the other rows before decoding their IPA.
        val reduced = keys.filter { "ɐ̯" !in it && !matcher.matchesIndexVowels(it) }
            .takeIf { keys.size + it.size <= 999 }.orEmpty() // Respect SQLite's variable limit.
        fun placeholders(count: Int) = List(count) { "?" }.joinToString(",")
        val schwaFilter = if (reduced.isEmpty()) "" else
            "AND (assonance_reversed NOT IN (${placeholders(reduced.size)}) OR instr(ipa_reversed, '̩') > 0) "
        val sql = "SELECT word, ipa, ipa_reversed, assonance_reversed FROM dictionary " +
            "WHERE assonance_reversed IN (${placeholders(keys.size)}) $schwaFilter" +
            "ORDER BY assonance_reversed, word, ipa"
        val arguments = (keys.toList() + reduced).toTypedArray()
        for (source in DictionarySource.entries) {
            data.withSource("de", source) { rows ->
                coroutineContext.ensureActive()
                // This mode consumes the entire bucket. One covering-index cursor avoids
                // sorting and revisiting the bucket for each 200-row OFFSET page.
                rows.read(sql, arguments) { word, candidate, candidateKeys ->
                    val normalized = DoubleRhymePhonetics.normalized(candidateKeys)
                    if (matcher.matchesVowels(normalized)) {
                        accept(word, candidate, source.pronunciationSource, candidateKeys, normalized)
                    }
                }
            }
        }
    }

    private fun weakerSource(first: PronunciationSource, second: PronunciationSource): PronunciationSource =
        if (first.ordinal >= second.ordinal) first else second

}
