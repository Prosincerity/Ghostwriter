package com.prosincerity.ghostwriter.dictionary.domain

/** Two independent rimes; vowel agreement admits the loose rhymes used in rap. */
internal object DoubleRhymePhonetics {
    private val syllabicConsonant = Regex("([nlm])̩")
    fun keys(ipa: String): IpaSearchKeys.Keys? =
        IpaSearchKeys.fromIpa(ipa, "de")?.let(::normalized)

    /** Treat syllabic consonants as schwa + consonant for German loose rhymes only. */
    fun normalized(keys: IpaSearchKeys.Keys): IpaSearchKeys.Keys {
        val tokens = keys.tokens.flatMap { field ->
            val token = field.replace("̯", "").replace('ɑ', 'a')
            if (syllabicConsonant.matches(token)) listOf("ə", token.take(1)) else listOf(token)
        }
        val vowels = if (keys.tokens.any(syllabicConsonant::matches)) {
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
        fun distance(candidate: String): Int? = profile(candidate)?.let(::distance)
        fun distance(candidate: IpaSearchKeys.Keys): Int? = distance(profile(candidate))

        private fun distance(other: Profile): Int? {
            if (other.rime == null) return null
            var best: Int? = null
            for (query in queries) {
                if (query.vowels != other.vowels || query.rime == null) continue
                if (!query.minimum.accepts(query.rime, "de") || !query.minimum.accepts(other.rime, "de")) continue
                if (query.rime == other.rime) return 0
                val score = if (query.devoiced == other.devoiced) 1 else 2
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
