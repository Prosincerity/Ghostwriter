package com.prosincerity.ghostwriter.dictionary.domain

import java.util.Locale

/** Keeps one returned form per compatible spelling-prefix family. */
internal object AssonanceFormFilter {
    data class Entry(
        val word: String, val ipa: String, val keys: IpaSearchKeys.Keys? = null,
        val rhymeCost: Int = 0,
        val ambiguousRime: Boolean = false,
    )

    fun excludedWords(
        results: List<Entry>,
        language: String,
        preservedWords: Set<String> = emptySet(),
    ): Set<String> {
        if (language != "de" && language != "en") return emptySet()
        val locale = Locale.forLanguageTag(language)
        val pronounced = results.mapIndexedNotNull { index, entry ->
            val keys = entry.keys ?: IpaSearchKeys.fromIpa(entry.ipa, language) ?: return@mapIndexedNotNull null
            val spelling = entry.word.lowercase(locale)
            Pronounced(entry, spelling, keys.assonance, IpaSearchKeys.phonemeTokens(keys), index)
        }
        // A spelling can only extend an existing word. Look up eligible prefixes
        // directly, without allocating a trie node and a map for every letter.
        val bySpelling = pronounced.groupBy { it.spelling }
        val parents = IntArray(results.size) { it }
        val exactExtensions = IntArray(results.size)
        fun representative(index: Int): Int {
            var current = index
            while (parents[current] != current) {
                parents[current] = parents[parents[current]]
                current = parents[current]
            }
            return current
        }
        for (candidate in pronounced) {
            val spelling = candidate.spelling
            val start = if (language == "de" && (spelling == "tun" || spelling == "sein")) spelling.length - 1 else 4
            for (length in start until spelling.length) {
                val bases = bySpelling[spelling.substring(0, length)] ?: continue
                for (base in bases) {
                    if (!compatible(base, candidate, language)) continue
                    parents[representative(candidate.index)] = representative(base.index)
                    if (candidate.extendsPronunciationOf(base)) {
                        exactExtensions[base.index]++
                    }
                }
            }
        }
        val families = pronounced.groupBy { representative(it.index) }
        val excluded = mutableSetOf<String>()
        for (family in families.values) {
            if (family.size == 1) continue
            // Full pages have already selected these forms. New rows may join
            // families, but must not remove a word from an earlier page.
            if (family.any { it.entry.word in preservedWords }) {
                family.filter { it.entry.word !in preservedWords }.forEach { excluded += it.entry.word }
                continue
            }
            // An inflection can complete the rhyme even when its stem does not.
            // Retain the usual spelling preferences for equally good pronunciations.
            val best = family.minWith(formRank)
            val tied = family.filter { formRank.compare(it, best) == 0 }
            val kept = if (tied.size == 1) best else preferredForm(tied, language, exactExtensions)
            family.filter { it !== kept }.forEach { excluded += it.entry.word }
        }
        return excluded
    }

    private val formRank = compareBy<Pronounced> { it.entry.rhymeCost }.thenBy { it.entry.ambiguousRime }

    private fun preferredForm(
        family: List<Pronounced>,
        language: String,
        exactExtensions: IntArray,
    ): Pronounced {
        val shortestFirst = compareBy<Pronounced> { it.spelling.length }.thenBy { it.index }
        if (language == "de") {
            val spellings = family.mapTo(mutableSetOf()) { it.spelling }
            // A returned German stem plus -en or -n identifies an infinitive among the forms.
            val infinitive = family.filter { infinitiveStem(it.spelling) in spellings }
                .minWithOrNull(shortestFirst)
            if (infinitive != null) return infinitive
        }
        // Prefer the form that actually starts the most returned pronunciations.
        // A spelling-only shortest form can end in a different sound (erblond/erblonden).
        if (family.any { exactExtensions[it.index] > 0 }) {
            return family.maxWith(compareBy<Pronounced> { exactExtensions[it.index] }
                .thenByDescending { it.spelling.length }.thenByDescending { it.index })
        }
        return family.minWith(shortestFirst)
    }

    private fun infinitiveStem(spelling: String): String? = when {
        spelling.endsWith("en") -> spelling.dropLast(2)
        spelling.endsWith("n") -> spelling.dropLast(1)
        else -> null
    }

    private fun Pronounced.extendsPronunciationOf(base: Pronounced): Boolean =
        phonemes.size > base.phonemes.size && phonemes.take(base.phonemes.size) == base.phonemes

    private fun compatible(base: Pronounced, candidate: Pronounced, language: String): Boolean {
        if (base.assonance == candidate.assonance) return true
        if (language == "en") return candidate.extendsPronunciationOf(base)
        if (base.assonance.isEmpty() || candidate.assonance.isEmpty()) return false
        if (base.assonance != "ə ${candidate.assonance}" &&
            candidate.assonance != "ə ${base.assonance}") return false
        val root = if (base.phonemes.lastOrNull()?.startsWith("ə") == true) {
            base.phonemes.dropLast(1)
        } else base.phonemes
        if (root.isEmpty() || candidate.phonemes.size <= root.size) return false
        if (candidate.phonemes.take(root.size) == root) return true
        return root.dropLast(1) == candidate.phonemes.take(root.size - 1) &&
            when (root.last() to candidate.phonemes[root.lastIndex]) {
                "k" to "ɡ", "t" to "d", "p" to "b" -> true
                else -> false
            }
    }

    private data class Pronounced(
        val entry: Entry,
        val spelling: String,
        val assonance: String,
        val phonemes: List<String>,
        val index: Int,
    )
}
