package com.prosincerity.ghostwriter.dictionary.domain

/** Two independent rimes, with a more detailed score for ranking complete vowel matches. */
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
    data class Score(val cost: Int, val legacyDistance: Int?, val onsetCost: Int = 0) {
        val strong get() = cost <= 1
        val close get() = cost <= 3
    }

    fun clean(left: Score, right: Score): Boolean =
        right.strong || (left.close && right.close)

    class Matcher(
        input: List<String>,
        stored: List<IpaSearchKeys.Keys> = emptyList(),
        private val varyLength: Boolean = false,
        private val rankOnset: Boolean = false,
        private val parse: (String) -> IpaSearchKeys.Keys? = ::keys,
    ) {
        private data class Profile(
            val vowels: String,
            val rime: List<String>?,
            val devoiced: List<String>?,
            val minimum: IpaSearchKeys.MatchMinimum,
            val onset: List<String>,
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
            return Profile(keys.assonance, rime, rime?.map(::devoice), IpaSearchKeys.matchMinimum(keys, "de"),
                if (rankOnset && rime != null) IpaSearchKeys.phonemeTokens(keys).dropLast(rime.size) else emptyList())
        }

        private val flexibleVowels = if (varyLength) vowelKeys.mapTo(mutableSetOf(), ::withoutLength) else emptySet()

        fun indexKeys() = indexVariants(vowelKeys, varyLength)
        fun matchesVowels(candidate: String): Boolean = profile(candidate)?.vowels in vowelKeys
        fun matchesVowels(candidate: IpaSearchKeys.Keys) =
            candidate.assonance in vowelKeys || withoutLength(candidate.assonance) in flexibleVowels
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
                    rime.indices.all { devoiced[it] == devoice(rime[it]) }) 1 else 2
                if (best == null || score < best) best = score
            }
            return best
        }

        fun score(candidate: IpaSearchKeys.Keys): Score? {
            val rime = IpaSearchKeys.rimeTokens(candidate, "de") ?: return null
            var best: Int? = null
            var bestOnset = 0
            var legacy: Int? = null
            val onset = if (rankOnset) IpaSearchKeys.phonemeTokens(candidate).dropLast(rime.size) else emptyList()
            for (query in queries) {
                val queryRime = query.rime ?: continue
                if (!query.minimum.accepts(queryRime, "de") || !query.minimum.accepts(rime, "de")) continue
                val exactVowels = query.vowels == candidate.assonance
                if (!exactVowels && (!varyLength || withoutLength(query.vowels) != withoutLength(candidate.assonance))) continue
                if (exactVowels) {
                    val distance = when {
                        queryRime == rime -> 0
                        query.devoiced == rime.map(::devoice) -> 1
                        else -> 2
                    }
                    legacy = minOf(legacy ?: distance, distance)
                }
                val cost = rimeCost(queryRime, rime)
                val onsetCost = if (rankOnset) rimeCost(query.onset, onset) else 0
                if (best == null || cost < best || (cost == best && onsetCost < bestOnset)) {
                    best = cost
                    bestOnset = onsetCost
                }
            }
            return best?.let { Score(it, legacy, bestOnset) }
        }
    }

    /** Stored indexes can omit syllabic schwas and mark diphthongs as nonsyllabic. */
    fun indexKeys(ipa: List<String>) = Matcher(ipa).indexKeys()

    private fun withoutLength(value: String) = value.replace("ː", "")

    private fun indexVariants(vowels: Set<String>, varyLength: Boolean = false): Set<String> = buildSet {
        for (key in vowels) {
            var variants = listOf("")
            for (vowel in key.split(' ').filter(String::isNotEmpty)) {
                val choices = when {
                    vowel == "ə" -> listOf("ə", "")
                    vowel in setOf("aɪ", "aʊ", "ɔʏ", "oʏ") -> listOf(vowel, vowel + "̯")
                    vowel == "a" || vowel == "aː" -> listOf(vowel, vowel.replace('a', 'ɑ'))
                    else -> listOf(vowel)
                }
                val lengths = if (varyLength && vowel != "ə" && IpaSearchKeys.vowelBase(withoutLength(vowel), "de") &&
                    withoutLength(vowel).length == 1) {
                    choices.flatMap { listOf(withoutLength(it), withoutLength(it) + "ː") }.distinct()
                } else choices
                variants = variants.flatMap { prefix -> lengths.map { "$prefix $it".trim() } }.distinct().take(256)
            }
            addAll(variants.filter(String::isNotEmpty))
        }
    }

    private fun devoice(token: String): String = when (token) {
        "b" -> "p"; "d" -> "t"; "ɡ", "g" -> "k"; "z" -> "s"; "v" -> "f"; else -> token
    }

    private val consonantGroups = listOf(
        setOf("f", "v", "s", "z", "ʃ", "ʒ", "ç", "x", "χ", "ʁ"),
        setOf("p", "b", "t", "d", "k", "ɡ", "g"),
        setOf("m", "n", "ŋ"),
        setOf("r", "ɾ", "ʀ", "l"),
    )
    private val affricates = mapOf(
        "ts" to listOf("t", "s"), "t͡s" to listOf("t", "s"), "t͜s" to listOf("t", "s"), "ʦ" to listOf("t", "s"),
        "pf" to listOf("p", "f"), "p͡f" to listOf("p", "f"), "p͜f" to listOf("p", "f"),
        "tʃ" to listOf("t", "ʃ"), "t͡ʃ" to listOf("t", "ʃ"), "t͜ʃ" to listOf("t", "ʃ"), "ʧ" to listOf("t", "ʃ"),
        "dʒ" to listOf("d", "ʒ"), "d͡ʒ" to listOf("d", "ʒ"), "d͜ʒ" to listOf("d", "ʒ"), "ʤ" to listOf("d", "ʒ"),
    )

    /** Weighted edit distance between the stressed vowel and the end. */
    private fun rimeCost(firstRime: List<String>, secondRime: List<String>): Int {
        if (firstRime == secondRime) return 0
        // An affricate contains a closure and a frication phase. Count both
        // when comparing it with a single consonant or a consonant cluster.
        fun expand(rime: List<String>) = if (rime.any { it in affricates }) {
            rime.flatMap { affricates[it] ?: listOf(it) }
        } else rime
        val first = expand(firstRime)
        val second = expand(secondRime)
        var previous = IntArray(second.size + 1) { it * 3 }
        for ((index, left) in first.withIndex()) {
            val current = IntArray(second.size + 1)
            current[0] = (index + 1) * 3
            for ((column, right) in second.withIndex()) {
                val substitution = when {
                    left == right -> 0
                    devoice(left) == devoice(right) -> 1
                    withoutLength(left) == withoutLength(right) -> 2
                    consonantGroups.any { left in it && right in it } -> 2
                    else -> 4
                }
                current[column + 1] = minOf(previous[column + 1] + 3, current[column] + 3, previous[column] + substitution)
            }
            previous = current
        }
        return previous.last()
    }
}
