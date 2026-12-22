package com.prosincerity.ghostwriter.dictionary.domain

import java.util.Locale

/** Dictionary-backed longest-head analysis. Surface parts always reconstruct the input. */
internal class GermanDecompounder(
    private val pronunciations: (String) -> List<IpaSearchKeys.Keys> = { emptyList() },
    private val contains: (String) -> Boolean,
) {
    data class Part(val surface: String, val lemma: String, val linking: String = "")

    fun decompound(input: String): List<Part> {
        val word = if (isLookupKey(input)) input else DictionaryHeadword.normalize(input)
        if (word.length > MAX_LENGTH || word.any { !it.isLetter() }) return listOf(Part(word, key(word)))
        val memo = mutableMapOf<Pair<String, Boolean>, List<Part>?>()
        fun split(text: String, modifier: Boolean): List<Part>? {
            val cacheKey = text to modifier
            if (memo.containsKey(cacheKey)) return memo[cacheKey]
            val atom = atom(text, modifier)
            if (atom == null || !isDerivation(atom.lemma)) {
                // Try the longest head first, but backtrack if the entire modifier cannot be analysed.
                for (boundary in 2..text.length - 2) {
                    val head = text.substring(boundary)
                    val headPart = atom(head, modifier) ?: continue
                    val left = split(text.substring(0, boundary), true) ?: continue
                    val result = left + headPart
                    memo[cacheKey] = result
                    return result
                }
            }
            val result = atom?.let(::listOf)
            memo[cacheKey] = result
            return result
        }
        return split(word, false) ?: listOf(Part(word, key(word)))
    }

    // Atom/stem callers already pass lowercase NFC text from the normalized input.
    private fun known(word: String): Boolean = contains(word)

    private fun atom(text: String, modifier: Boolean): Part? {
        val normalized = text.lowercase(Locale.GERMAN)
        // Keep the linking material on the modifier, while retaining its dictionary lemma.
        for (link in if (modifier) LINKS else emptyList()) {
            val base = normalized.removeSuffix(link)
            if (base.length >= 2 && base != normalized && known(base)) return Part(text, base, link)
        }
        if (known(normalized)) return Part(text, normalized)
        // A bound compound lexeme is licensed by its independently attested source verb.
        if (BOUND_HEADS[normalized]?.let(::known) == true) return Part(text, normalized)
        // A modifier can lose the final -e of its lemma, as in Schule → Schulfest.
        if (modifier && normalized.length >= 3 && known(normalized + "e")) return Part(text, normalized + "e")
        return null
    }

    private fun isDerivation(word: String): Boolean {
        if (!known(word)) return false
        for (suffix in DERIVATIONAL_SUFFIXES) {
            if (!word.endsWith(suffix)) continue
            val stem = word.removeSuffix(suffix)
            if (stem.length < 3 || stemForms(stem).none(::known)) continue
            // Schaft is also a noun: an independently stressed head licenses Gewehr|schaft.
            val headRimes = pronunciations(suffix).mapNotNull { keys ->
                IpaSearchKeys.rimeTokens(keys, "de")
            }.map(IpaSearchKeys::phonemeTokens)
            val independentHead = pronunciations(word).any { keys ->
                val stress = keys.tokens.indexOfLast { it == "ˈ" || it == "ˌ" }
                if (stress < 0) return@any false
                IpaSearchKeys.rimeTokens(keys.copy(tokens = keys.tokens.drop(stress)), "de")
                    ?.let(IpaSearchKeys::phonemeTokens) in headRimes
            }
            if (!independentHead) return true
        }
        return false
    }

    companion object {
        const val MAX_LENGTH = 96
        private val LINKS = listOf("ens", "ns", "es", "en", "er", "s", "n", "e")
        // See documentation/DICTIONARIES.md for the derivations and their limits.
        private val DERIVATIONAL_SUFFIXES = listOf("schaft", "heit", "keit", "ung", "nis", "tum", "ling")
        private val BOUND_HEADS = mapOf("nahme" to "nehmen")
        private fun stemForms(stem: String): List<String> =
            listOf(stem, stem + "e", stem + "en", stem + "n", stem.removeSuffix("l") + "eln")
        private fun isLookupKey(word: String) = word.all { it in 'a'..'z' || it in "äöüß" }

        fun key(word: String): String {
            // The producer stores lowercase NFC words. Common German headwords
            // already have the exact lookup spelling.
            if (isLookupKey(word)) return word
            return DictionaryHeadword.normalize(word).lowercase(Locale.GERMAN)
        }

    }
}
