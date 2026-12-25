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
        val split = decompound ?: if (language == "de") {
            val vocabulary = (results + query).mapTo(mutableSetOf()) { GermanDecompounder.key(it.word) }
            GermanDecompounder { it in vocabulary }::decompound
        } else null
        val exclude = exclusionTest(query, language, split, headPronunciations)
        return results.filter(exclude).mapTo(mutableSetOf()) { it.word }
    }

    /** Consume ordered results once. Even an excluded compound can be a later word's base. */
    fun exclusionTest(
        query: List<Entry>, language: String,
        decompound: ((String) -> List<GermanDecompounder.Part>)?,
        headPronunciations: (String) -> List<IpaSearchKeys.Keys>,
    ): (Entry) -> Boolean {
        if (language == "de") return germanExclusions(query, requireNotNull(decompound), headPronunciations)
        val locale = Locale.forLanguageTag(language)
        fun pronounced(entry: Entry) = pronounce(entry, entry.word.lowercase(locale), language)
        val seen = query.mapNotNull(::pronounced).groupByTo(mutableMapOf()) { it.spelling }
        return check@{ entry ->
            val candidate = pronounced(entry) ?: return@check false
            val exclude = repeatsWrittenEnding(candidate, seen, language)
            seen.getOrPut(candidate.spelling) { mutableListOf() } += candidate
            exclude
        }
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
        query: List<Entry>,
        split: (String) -> List<GermanDecompounder.Part>,
        headPronunciations: (String) -> List<IpaSearchKeys.Keys>,
    ): (Entry) -> Boolean {
        fun pronounced(entry: Entry) = pronounce(entry, GermanDecompounder.key(entry.word), "de")
        fun headRime(entry: Pronounced): List<String>? {
            val rime = entry.rime
            // These short rimes occur in many unrelated words, including false compound splits.
            if (rime != null && IpaSearchKeys.isShortGermanRime(rime)) return null
            val lastStress = entry.lastStress
            return if (lastStress < 0 || entry.keys.tokens[lastStress] == "ˈ") rime else {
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
        return check@{ entry ->
            val candidate = pronounced(entry) ?: return@check false
            val rime = headRime(candidate) ?: return@check false
            val compound = compoundHead(candidate, rime)
            val head = (compound ?: candidate.spelling) to rime
            val exclude = (compound != null && head in seenHeads) || repeatsWrittenEnding(candidate, seenWords, "de")
            seenHeads += head
            seenWords.getOrPut(candidate.spelling) { mutableListOf() } += candidate
            exclude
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
