package com.prosincerity.ghostwriter.dictionary.data

import com.prosincerity.ghostwriter.dictionary.domain.DoubleRhymePhonetics
import com.prosincerity.ghostwriter.dictionary.domain.GermanDecompounder
import com.prosincerity.ghostwriter.dictionary.domain.IpaSearchKeys
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/** German two-anchor search. Attested compounds reserve their components before free pairs. */
internal class DoubleRhymeSearch(private val data: DictionarySearchData) {
    suspend fun search(input: String, page: Int): DictionarySearchResult {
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
        val pronunciation = PronunciationResult(combined.map { it.ipa }.distinct(),
            weakerSource(leftIpa.source, rightIpa.source), combined)
        fun profiles(result: PronunciationResult) = if (result.variants.isEmpty()) {
            result.ipa.mapNotNull(DoubleRhymePhonetics::keys)
        } else result.variants.mapNotNull { it.keys?.let(DoubleRhymePhonetics::normalized) }
        val leftProfiles = profiles(leftIpa)
        val rightProfiles = profiles(rightIpa)
        val leftMatcher = DoubleRhymePhonetics.Matcher(emptyList(), leftProfiles)
        val rightMatcher = DoubleRhymePhonetics.Matcher(emptyList(), rightProfiles)
        val used = mutableSetOf<String>()
        val matches = mutableListOf<DictionaryMatch>()
        val offset = page.toLong() * PAGE_SIZE
        fun pageResult() = DictionarySearchResult(pronunciation, matches.drop(offset.toInt()).take(PAGE_SIZE),
            matches.size.toLong() > offset + PAGE_SIZE)
        fun reserve(match: DictionaryMatch) {
            val left = GermanDecompounder.key(match.components[0])
            val right = GermanDecompounder.key(match.components[1])
            if (left == right || left in used || right in used) return
            used += left
            used += right
            matches += match
        }
        fun identity(parts: List<String>): Boolean = parts.indices.all { index ->
            lexicon.decompound(parts[index]).last().lemma ==
                lexicon.decompound(anchors[index]).last().lemma
        }
        val pairs = leftProfiles.flatMap { left -> rightProfiles.map { right ->
            IpaSearchKeys.Keys(left.tokens + right.tokens, "", listOf(right.assonance, left.assonance)
                .filter(String::isNotEmpty).joinToString(" "))
        } }
        val compounds = mutableListOf<DictionaryMatch>()
        forEachCandidate(DoubleRhymePhonetics.Matcher(emptyList(), pairs)) { word, ipa, source, keys, _ ->
            compounds += DictionaryMatch(word, ipa, source, keys = keys)
        }
        lexicon.prepare(compounds.map { it.word })
        val attested = mutableListOf<Pair<Int, DictionaryMatch>>()
        for (compound in compounds) {
            coroutineContext.ensureActive()
            val parts = lexicon.decompound(compound.word)
            if (parts.size < 2) continue
            val surfaces = listOf(parts.dropLast(1).joinToString("") { it.surface }, parts.last().surface)
            if (identity(surfaces)) continue
            lexicon.load(surfaces)
            val leftScore = lexicon.entries(surfaces[0]).bestScore(leftMatcher) ?: continue
            val rightScore = lexicon.entries(surfaces[1]).bestScore(rightMatcher) ?: continue
            attested += leftScore + rightScore to compound.copy(components = surfaces)
        }
        val ranking = compareBy<Pair<Int, DictionaryMatch>> { it.first }
            .thenBy { it.second.source.ordinal }.thenBy { it.second.word }.thenBy { it.second.ipa }
        attested.sortWith(ranking)
        attested.asSequence().distinctBy { GermanDecompounder.key(it.second.word) }.forEach {
            reserve(it.second)
            // One lookahead determines hasNext for both compound and free-pair pages.
            if (matches.size > offset + PAGE_SIZE) return pageResult()
        }

        suspend fun ranked(matcher: DoubleRhymePhonetics.Matcher, anchor: String): List<DictionaryMatch> {
            val anchorKey = GermanDecompounder.key(anchor)
            data class Candidate(val ranked: Pair<Int, DictionaryMatch>, val phonemes: String)
            // Retain a compact pronunciation key for the best variant of each spelling.
            val best = mutableMapOf<String, Candidate>()
            forEachCandidate(matcher) { word, ipa, source, _, normalized ->
                val score = matcher.distance(normalized) ?: return@forEachCandidate
                val key = GermanDecompounder.key(word)
                if (key == anchorKey || key in used) return@forEachCandidate
                val candidate = score to DictionaryMatch(word, ipa, source)
                val previous = best[key]
                if (previous == null || ranking.compare(candidate, previous.ranked) < 0) {
                    best[key] = Candidate(candidate, normalized.tokens.joinToString(" "))
                }
            }
            val sorted = best.values.sortedWith { first, second -> ranking.compare(first.ranked, second.ranked) }
            // A limited supply of matching words on the other side should offer
            // different sounds before alternative spellings of the same sound.
            val seen = mutableSetOf<String>()
            val (distinct, homophones) = sorted.partition { seen.add(it.phonemes) }
            return (distinct + homophones).map { it.ranked.second }
        }
        val left = ranked(leftMatcher, anchors[0])
        val right = if (anchors[0] == anchors[1]) left else ranked(rightMatcher, anchors[1])
        val remaining = right.associateByTo(linkedMapOf()) { GermanDecompounder.key(it.word) }
        used.forEach(remaining::remove)
        // Pair the strongest remaining alternatives without constructing a Cartesian product.
        for (first in left) {
            coroutineContext.ensureActive()
            val firstKey = GermanDecompounder.key(first.word)
            if (firstKey in used) continue
            val choices = remaining.entries.iterator()
            if (!choices.hasNext()) break
            var choice = choices.next()
            if (choice.key == firstKey) {
                if (!choices.hasNext()) break
                choice = choices.next()
            }
            val second = choice.value
            remaining.remove(firstKey)
            remaining.remove(choice.key)
            reserve(DictionaryMatch("${first.word} + ${second.word}", "${first.ipa} + ${second.ipa}",
                weakerSource(first.source, second.source), listOf(first.word, second.word)))
            if (matches.size > offset + PAGE_SIZE) break
        }
        return pageResult()
    }

    private fun List<DictionaryMatch>.bestScore(matcher: DoubleRhymePhonetics.Matcher): Int? {
        var best: Int? = null
        for (match in this) {
            val keys = match.keys ?: continue
            val score = matcher.distance(DoubleRhymePhonetics.normalized(keys)) ?: continue
            if (score == 0) return 0
            if (best == null || score < best) best = score
        }
        return best
    }

    private suspend fun forEachCandidate(
        matcher: DoubleRhymePhonetics.Matcher,
        accept: (String, String, PronunciationSource, IpaSearchKeys.Keys, IpaSearchKeys.Keys) -> Unit,
    ) {
        val keys = matcher.indexKeys().toTypedArray()
        if (keys.isEmpty()) return
        for (source in DictionarySource.entries) {
            data.withSource("de", source) { rows ->
                coroutineContext.ensureActive()
                // This mode consumes the entire bucket. One covering-index cursor avoids
                // sorting and revisiting the bucket for each 200-row OFFSET page.
                rows.read(
                    "SELECT word, ipa, ipa_reversed, assonance_reversed FROM dictionary WHERE assonance_reversed IN (${keys.joinToString(",") { "?" }}) " +
                        "ORDER BY assonance_reversed, word, ipa", keys,
                ) { word, candidate, candidateKeys ->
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

    private companion object { const val PAGE_SIZE = 60 }
}
