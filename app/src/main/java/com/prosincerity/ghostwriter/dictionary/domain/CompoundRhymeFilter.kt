package com.prosincerity.ghostwriter.dictionary.domain

import java.util.Locale

/** Removes a compound from rhyme results when its standalone ending is also in the search. */
internal object CompoundRhymeFilter {
    data class Entry(val word: String, val ipa: String, val keys: IpaSearchKeys.Keys? = null)

    fun excludedWords(
        results: List<Entry>, query: List<Entry>, language: String,
        decompound: ((String) -> List<GermanDecompounder.Part>)? = null,
    ): Set<String> {
        if (language == "de") return germanExclusions(results, query, decompound)
        val locale = Locale.forLanguageTag(language)
        fun pronounced(entry: Entry) = pronounce(entry, entry.word.lowercase(locale), language)
        val seen = mutableMapOf<String, MutableList<Pronounced>>()
        query.mapNotNull(::pronounced).forEach { seen.getOrPut(it.spelling) { mutableListOf() } += it }
        val excluded = mutableSetOf<String>()
        results.mapNotNull(::pronounced).forEach { candidate ->
            if (repeatsWrittenEnding(candidate, seen, language)) excluded += candidate.entry.word
            seen.getOrPut(candidate.spelling) { mutableListOf() } += candidate
        }
        return excluded
    }

    private fun repeatsWrittenEnding(
        candidate: Pronounced,
        seen: Map<String, List<Pronounced>>,
        language: String,
    ): Boolean = (1 until candidate.spelling.length).any { start ->
        seen[candidate.spelling.substring(start)].orEmpty().any base@{ base ->
            val rime = base.rime ?: return@base false
            val ending = if (language == "de") {
                if (candidate.rime != rime) return@base false
                base.phonemes
            } else rime
            candidate.phonemes.size > ending.size && candidate.phonemes.takeLast(ending.size) == ending &&
                IpaSearchKeys.hasVowel(candidate.phonemes.dropLast(ending.size), language)
        }
    }

    private fun germanExclusions(
        results: List<Entry>, query: List<Entry>,
        decompound: ((String) -> List<GermanDecompounder.Part>)?,
    ): Set<String> {
        val vocabulary = (results + query).map { GermanDecompounder.key(it.word) }.toSet()
        val split = decompound ?: GermanDecompounder { it in vocabulary }::decompound
        fun pronounced(entry: Entry) = pronounce(entry, GermanDecompounder.key(entry.word), "de")
        fun headRime(entry: Pronounced): List<String>? {
            val keys = entry.keys
            val rime = entry.rime
            // These short rimes occur in many unrelated words, including false compound splits.
            if (rime != null && IpaSearchKeys.isShortGermanRime(rime)) return null
            val lastStress = keys.tokens.indexOfLast { it == "ˈ" || it == "ˌ" }
            return if (lastStress < 0) rime else {
                IpaSearchKeys.rimeTokens(keys.copy(tokens = keys.tokens.drop(lastStress)), "de")
            }
        }
        val queryPronunciations = query.mapNotNull(::pronounced)
        val seenWords = queryPronunciations.groupByTo(mutableMapOf()) { it.spelling }
        val seenHeads = queryPronunciations.mapNotNull { entry ->
            headRime(entry)?.let { split(entry.entry.word).last().lemma to it }
        }.toMutableSet()
        return buildSet {
            for (entry in results) {
                val candidate = pronounced(entry) ?: continue
                val rime = headRime(candidate) ?: continue
                val parts = split(entry.word)
                val head = parts.last().lemma to rime
                if ((parts.size > 1 && head in seenHeads) || repeatsWrittenEnding(candidate, seenWords, "de")) {
                    add(entry.word)
                }
                seenHeads += head
                seenWords.getOrPut(candidate.spelling) { mutableListOf() } += candidate
            }
        }
    }

    private fun pronounce(entry: Entry, spelling: String, language: String): Pronounced? {
        val keys = entry.keys ?: IpaSearchKeys.fromIpa(entry.ipa, language) ?: return null
        return Pronounced(entry, spelling, keys, IpaSearchKeys.phonemeTokens(keys), IpaSearchKeys.rimeTokens(keys, language))
    }

    private data class Pronounced(
        val entry: Entry,
        val spelling: String,
        val keys: IpaSearchKeys.Keys,
        val phonemes: List<String>,
        val rime: List<String>?,
    )
}
