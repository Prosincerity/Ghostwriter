package com.prosincerity.ghostwriter.dictionary.domain

/** Two independent rimes; multiple vowels admit the loose rhymes used in rap. */
internal object DoubleRhymePhonetics {
    private val syllabicConsonants = setOf("n̩", "l̩", "m̩")

    private fun needsNormalization(text: String) = '̯' in text || 'ɑ' in text
    fun keys(ipa: String): IpaSearchKeys.Keys? =
        IpaSearchKeys.fromIpa(ipa, "de")?.let(::normalized)

    /** Treat syllabic consonants as schwa + consonant for German loose rhymes only. */
    fun normalized(keys: IpaSearchKeys.Keys): IpaSearchKeys.Keys {
        if (!needsNormalization(keys.assonance) &&
            keys.tokens.none { needsNormalization(it) || it in syllabicConsonants }) return keys

        var expanded = false
        val tokens = buildList {
            for (field in keys.tokens) {
                val token = if (needsNormalization(field)) field.replace("̯", "").replace('ɑ', 'a') else field
                if (token in syllabicConsonants) {
                    add("ə")
                    add(token.take(1))
                    if (field in syllabicConsonants) expanded = true
                } else add(token)
            }
        }
        val vowels = if (expanded) {
            tokens.asReversed().map { IpaSearchKeys.assonance(it, "de", false) }.filter(String::isNotEmpty).joinToString(" ")
        } else keys.assonance.replace("̯", "").replace('ɑ', 'a')
        return keys.copy(tokens = tokens, assonance = vowels)
    }

    /** 0: exact rime, 1: voicing difference, 2: vowel match, null: no match. */
    fun distance(input: List<String>, candidate: String): Int? = Matcher(input).distance(candidate)

    /** Compile query pronunciations once and analyse each distinct candidate IPA once per anchor. */
    class Matcher(input: List<String>, stored: List<IpaSearchKeys.Keys> = emptyList(), private val parse: (String) -> IpaSearchKeys.Keys? = ::keys) {
        private data class Profile(
            val vowels: String,
            val rime: List<String>?,
            val devoiced: List<String>?,
            val minimum: IpaSearchKeys.MatchMinimum,
        )
        private val profiles = mutableMapOf<String, Profile?>()
        private val queries = input.distinct().mapNotNull(::profile) + stored.distinct().map(::profile)
        private val vowelKeys = queries.mapTo(mutableSetOf()) { it.vowels }

        private fun profile(ipa: String): Profile? {
            if (!profiles.containsKey(ipa)) {
                profiles[ipa] = parse(ipa)?.let(::profile)
            }
            return profiles[ipa]
        }

        private fun profile(keys: IpaSearchKeys.Keys): Profile {
            val rime = IpaSearchKeys.rimeTokens(keys, "de")
            return Profile(keys.assonance, rime, rime?.map(::devoice), IpaSearchKeys.matchMinimum(keys, "de"))
        }

        fun indexKeys() = indexVariants(vowelKeys)
        fun matchesVowels(candidate: String): Boolean = profile(candidate)?.vowels in vowelKeys
        fun matchesVowels(candidate: IpaSearchKeys.Keys) = candidate.assonance in vowelKeys
        fun distance(candidate: String): Int? = profile(candidate)?.let { distance(it.vowels, it.rime) }
        fun distance(candidate: IpaSearchKeys.Keys): Int? =
            distance(candidate.assonance, IpaSearchKeys.rimeTokens(candidate, "de"))

        private fun distance(vowels: String, rime: List<String>?): Int? {
            if (rime == null) return null
            var best: Int? = null
            for (query in queries) {
                if (query.vowels != vowels || query.rime == null) continue
                if (!query.minimum.accepts(query.rime, "de") || !query.minimum.accepts(rime, "de")) continue
                if (query.rime == rime) return 0
                val devoiced = query.devoiced
                val score = if (devoiced != null && devoiced.size == rime.size &&
                    rime.indices.all { devoiced[it] == devoice(rime[it]) }) 1
                else if (query.minimum.vowels > 1) 2
                else continue
                if (best == null || score < best) best = score
            }
            return best
        }
    }

    /** Stored indexes can omit syllabic schwas and mark diphthongs as nonsyllabic. */
    fun indexKeys(ipa: List<String>) = Matcher(ipa).indexKeys()

    private fun indexVariants(vowels: Set<String>): Set<String> = buildSet {
        for (key in vowels) {
            var variants = listOf("")
            for (vowel in key.split(' ').filter(String::isNotEmpty)) {
                val choices = when {
                    vowel == "ə" -> listOf("ə", "")
                    vowel in setOf("aɪ", "aʊ", "ɔʏ", "oʏ") -> listOf(vowel, vowel + "̯")
                    vowel == "a" || vowel == "aː" -> listOf(vowel, vowel.replace('a', 'ɑ'))
                    else -> listOf(vowel)
                }
                variants = variants.flatMap { prefix -> choices.map { "$prefix $it".trim() } }.distinct().take(256)
            }
            addAll(variants.filter(String::isNotEmpty))
        }
    }

    private fun devoice(token: String): String = when (token) {
        "b" -> "p"; "d" -> "t"; "ɡ", "g" -> "k"; "z" -> "s"; "v" -> "f"; else -> token
    }
}
