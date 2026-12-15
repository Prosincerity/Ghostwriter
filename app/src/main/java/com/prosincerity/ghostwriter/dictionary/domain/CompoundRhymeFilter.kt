package com.prosincerity.ghostwriter.dictionary.domain

import java.util.Locale

/** Removes a compound from rhyme results when its standalone ending is also in the search. */
internal object CompoundRhymeFilter {
    private val germanVerbPrefixes = setOf("be", "durch", "emp", "ent", "er", "ge", "hinter", "miss",
        "über", "um", "unter", "ver", "wider", "wieder", "zer")

    data class Entry(val word: String, val ipa: String, val keys: IpaSearchKeys.Keys? = null)

    fun excludedWords(
        results: List<Entry>, query: List<Entry>, language: String,
        decompound: ((String) -> List<GermanDecompounder.Part>)? = null,
        headPronunciations: (String) -> List<IpaSearchKeys.Keys> = { emptyList() },
    ): Set<String> {
        if (language == "de") return germanExclusions(results, query, decompound, headPronunciations)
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
            if (language == "de") {
                candidate.rime == rime && repeatsGermanHead(candidate, base.spelling, base.phonemes)
            } else repeatsPhoneticEnding(candidate, rime, language)
        }
    }

    private fun repeatsPhoneticEnding(candidate: Pronounced, ending: List<String>, language: String): Boolean =
        candidate.phonemes.size > ending.size && candidate.phonemes.takeLast(ending.size) == ending &&
            IpaSearchKeys.hasVowel(candidate.phonemes.dropLast(ending.size), language)

    private fun repeatsGermanHead(candidate: Pronounced, head: String, phonemes: List<String>): Boolean {
        val prefix = candidate.spelling.removeSuffix(head)
        if (prefix.isEmpty() || prefix == candidate.spelling) return false
        val tokens = candidate.keys.tokens
        val lastStress = candidate.lastStress
        if (lastStress >= 0) {
            // A written split inside the marked onset repeats only part of the stressed syllable.
            if (phonemes.size < IpaSearchKeys.phonemeTokens(tokens.drop(lastStress)).size) return false
            if (prefix in germanVerbPrefixes) {
                val primaryStress = tokens.indexOfLast { it == "ˈ" }.takeIf { it >= 0 } ?: lastStress
                if (phonemes.size >= IpaSearchKeys.phonemeTokens(tokens.drop(primaryStress)).size) return false
            }
        }
        return repeatsPhoneticEnding(candidate, phonemes, "de")
    }

    private fun germanExclusions(
        results: List<Entry>, query: List<Entry>,
        decompound: ((String) -> List<GermanDecompounder.Part>)?,
        headPronunciations: (String) -> List<IpaSearchKeys.Keys>,
    ): Set<String> {
        val vocabulary = (results + query).map { GermanDecompounder.key(it.word) }.toSet()
        val split = decompound ?: GermanDecompounder { it in vocabulary }::decompound
        fun pronounced(entry: Entry) = pronounce(entry, GermanDecompounder.key(entry.word), "de")
        fun headRime(entry: Pronounced): List<String>? {
            val rime = entry.rime
            // These short rimes occur in many unrelated words, including false compound splits.
            if (rime != null && IpaSearchKeys.isShortGermanRime(rime)) return null
            val lastStress = entry.lastStress
            return if (lastStress < 0) rime else {
                val keys = entry.keys
                IpaSearchKeys.rimeTokens(keys.copy(tokens = keys.tokens.drop(lastStress)), "de")
            }
        }
        val queryPronunciations = query.mapNotNull(::pronounced)
        val seenWords = queryPronunciations.groupByTo(mutableMapOf()) { it.spelling }
        fun compoundHead(candidate: Pronounced, rime: List<String>): String? {
            val parts = split(candidate.entry.word)
            if (parts.size < 2) return null
            val head = parts.last().lemma
            val seen = seenWords[head].orEmpty()
            if (seen.any { it.rime == rime && repeatsGermanHead(candidate, head, it.phonemes) }) return head
            return head.takeIf {
                headPronunciations(head).any { keys ->
                    IpaSearchKeys.rimeTokens(keys, "de") == rime &&
                        repeatsGermanHead(candidate, head, IpaSearchKeys.phonemeTokens(keys))
                }
            }
        }
        val seenHeads = queryPronunciations.mapNotNull { entry ->
            headRime(entry)?.let { (compoundHead(entry, it) ?: entry.spelling) to it }
        }.toMutableSet()
        return buildSet {
            for (entry in results) {
                val candidate = pronounced(entry) ?: continue
                val rime = headRime(candidate) ?: continue
                val compound = compoundHead(candidate, rime)
                val head = (compound ?: candidate.spelling) to rime
                if ((compound != null && head in seenHeads) || repeatsWrittenEnding(candidate, seenWords, "de")) {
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
    ) {
        val lastStress: Int get() = keys.tokens.indexOfLast { it == "ˈ" || it == "ˌ" }
    }
}
