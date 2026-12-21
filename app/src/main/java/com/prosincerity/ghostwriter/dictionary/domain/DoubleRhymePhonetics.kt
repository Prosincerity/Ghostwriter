package com.prosincerity.ghostwriter.dictionary.domain

/** Two independent rimes, with a more detailed score for ranking complete vowel matches. */
internal object DoubleRhymePhonetics {
    private val syllabicConsonants = setOf("n̩", "l̩", "m̩")

    private fun needsNormalization(text: String) = '̯' in text || 'ɑ' in text
    fun keys(ipa: String): IpaSearchKeys.Keys? =
        IpaSearchKeys.fromIpa(ipa, "de")?.let(::normalized)

    /** Expand syllabic consonants and keep a vocalized R in its preceding syllable. */
    fun normalized(keys: IpaSearchKeys.Keys): IpaSearchKeys.Keys {
        if (!needsNormalization(keys.assonance) &&
            keys.tokens.none { needsNormalization(it) || it in syllabicConsonants }) return keys

        var expanded = false
        val tokens = buildList<String> {
            for (field in keys.tokens) {
                // Both a joined vowel + R and separate IPA fields occur in the index.
                if (field.endsWith("ɐ̯")) {
                    val joined = field.removeSuffix("ɐ̯").replace('ɑ', 'a')
                    val vowel = joined.ifEmpty { lastOrNull().orEmpty() }
                    if (IpaSearchKeys.isVowel(vowel, "de")) {
                        if (joined.isNotEmpty()) add(joined)
                        add("ʁ")
                        expanded = true
                        continue
                    }
                }
                val token = if (needsNormalization(field)) field.replace("̯", "").replace('ɑ', 'a') else field
                if (token in syllabicConsonants) {
                    add("ə")
                    add(token.take(1))
                    if (field in syllabicConsonants) expanded = true
                } else add(token)
            }
        }
        val vowels = if (expanded) {
            vowelKey(tokens)
        } else keys.assonance.replace("̯", "").replace('ɑ', 'a')
        return keys.copy(tokens = tokens, assonance = vowels)
    }

    // Fields have already been tokenized. Only complex fields need the IPA scanner.
    fun vowelKey(tokens: List<String>): String = buildString {
        for (index in tokens.indices.reversed()) {
            val token = tokens[index]
            val vowel = when {
                IpaSearchKeys.vowelBase(token, "de") -> token
                token.length == 1 && (token == "ˈ" || token == "ˌ" || IpaSearchKeys.pair(token, "de")) -> continue
                token.endsWith('ː') && IpaSearchKeys.vowelBase(token.dropLast(1), "de") -> token
                else -> IpaSearchKeys.assonance(token, "de", false)
            }
            if (vowel.isEmpty()) continue
            if (isNotEmpty()) append(' ')
            append(vowel)
        }
    }

    /** 0: exact rime, 1: voicing difference, 2: vowel match, null: no match. */
    fun distance(input: List<String>, candidate: String): Int? = Matcher(input).distance(candidate)

    /** Compile query pronunciations once and analyse each distinct candidate IPA once per anchor. */
    data class Score(val cost: Int, val legacyDistance: Int?, val onsetCost: Int, val allowsVariation: Boolean) {
        val strong get() = cost <= 1
        val close get() = cost <= 3
    }

    fun clean(left: Score, right: Score): Boolean =
        // A strong finish allows a substitution (4) plus an insertion (3)
        // when the first word has sufficient matching sounds at the end.
        (left.close && right.close) || (right.strong && left.allowsVariation && left.cost <= 7)

    class Matcher(
        input: List<String>,
        stored: List<IpaSearchKeys.Keys> = emptyList(),
        private val varyLength: Boolean = false,
        private val rankOnset: Boolean = false,
        private val precedingConsonant: String? = null,
        private val parse: (String) -> IpaSearchKeys.Keys? = ::keys,
    ) {
        private data class Profile(
            val vowels: String,
            val rime: List<String>?,
            val devoiced: List<String>?,
            val minimum: IpaSearchKeys.MatchMinimum,
            val shortVowels: String,
            val onset: List<String>,
            val vocalizedVowels: String?,
            val ending: List<String>?,
            val vowelCount: Int,
        )
        private val profiles = mutableMapOf<String, Profile?>()
        private val queries = (input.distinct().mapNotNull(::profile) + stored.map(::profile)).distinct()
        private val vowelKeys = queries.mapTo(mutableSetOf()) { it.vowels }

        private val eligible = queries.filter { it.rime != null && it.minimum.accepts(it.rime, "de") }

        // Only a full vowel followed by at least two more sounds is distinctive
        // enough to use without the preceding vowel. Never relax a schwa ending.
        private fun closedEnding(rime: List<String>): List<String>? {
            val last = rime.indexOfLast { IpaSearchKeys.isVowel(it, "de") }
            if (last <= 0 || rime.size - last < 3 || rime[last] == "ə" || rime[last] == "ɐ") return null
            return rime.drop(last)
        }

        val closedEndings = eligible.mapNotNull { it.ending }.distinct()

        /** A different initial vowel only qualifies for loose pairs with aligned stress. */
        fun endingScore(candidate: IpaSearchKeys.Keys, rime: List<String>): Score? {
            val ending = closedEnding(rime) ?: return null
            // The vowel index can split a glide across fields. Count the actual
            // phonemes to keep the syllable count and stress position aligned.
            val count = candidate.tokens.count { IpaSearchKeys.isVowel(it, "de") }
            val tail = rime.filter { IpaSearchKeys.isVowel(it, "de") }.drop(1)
            var best: Int? = null
            for (query in eligible) {
                if (query.ending != ending || query.vowelCount != count) continue
                val base = requireNotNull(query.rime)
                if (base.filter { IpaSearchKeys.isVowel(it, "de") }.drop(1) != tail) continue
                val cost = rimeCost(base, rime)
                if (best == null || cost < best) best = cost
            }
            return best?.let { Score(it, null, 0, false) }
        }

        private fun profile(ipa: String): Profile? {
            if (!profiles.containsKey(ipa)) {
                profiles[ipa] = parse(ipa)?.let(::profile)
            }
            return profiles[ipa]
        }

        private fun profile(keys: IpaSearchKeys.Keys): Profile {
            val minimum = IpaSearchKeys.matchMinimum(keys, "de")
            val rime = IpaSearchKeys.rimeTokens(keys, "de")
            val onset = if (rankOnset && rime != null) {
                IpaSearchKeys.phonemeTokens(keys).dropLast(rime.size)
            } else emptyList()
            // The producer indexes vocalized R as a vowel even when it shares
            // an IPA field with the preceding vowel. Probe both spellings.
            val vocalized = if ("ʁ" in keys.tokens) vowelKey(keys.tokens.mapIndexed { i, token ->
                if (token == "ʁ" && i > 0 && IpaSearchKeys.isVowel(keys.tokens[i - 1], "de")) "ɐ̯" else token
            }) else null
            return Profile(keys.assonance, rime, rime?.map(::devoice), minimum, withoutLength(keys.assonance),
                onset, vocalized, rime?.let(::closedEnding), keys.tokens.count { IpaSearchKeys.isVowel(it, "de") })
        }

        private val flexibleVowels = if (varyLength) vowelKeys.mapTo(mutableSetOf(), ::withoutLength) else emptySet()

        fun indexKeys() = indexVariants(vowelKeys + queries.mapNotNull { it.vocalizedVowels }, varyLength)
        fun matchesVowels(candidate: String): Boolean = profile(candidate)?.vowels in vowelKeys
        fun matchesIndexVowels(value: String): Boolean =
            matchesVowelKey(value.replace("̯", "").replace('ɑ', 'a'))
        fun matchesVowels(candidate: IpaSearchKeys.Keys) = matchesVowelKey(candidate.assonance)
        private fun matchesVowelKey(value: String) =
            value in vowelKeys || (varyLength && withoutLength(value) in flexibleVowels)
        fun distance(candidate: String): Int? = profile(candidate)?.let {
            it.rime?.let { rime -> score(it.vowels, rime, emptyList())?.legacyDistance }
        }

        fun distance(candidate: IpaSearchKeys.Keys): Int? = score(candidate)?.legacyDistance

        fun score(candidate: IpaSearchKeys.Keys): Score? =
            IpaSearchKeys.rimeTokens(candidate, "de")?.let { score(candidate, it) }

        // A left rime is shared by many headwords. Its onset has no effect on ranking.
        private val scores = mutableMapOf<Pair<String, List<String>>, Score?>()

        fun score(candidate: IpaSearchKeys.Keys, rime: List<String>): Score? {
            if (rankOnset) {
                val onset = IpaSearchKeys.phonemeTokens(candidate).dropLast(rime.size)
                return score(candidate.assonance, rime, onset)
            }
            val key = candidate.assonance to rime
            if (!scores.containsKey(key)) scores[key] = score(candidate.assonance, rime, emptyList())
            return scores[key]
        }

        // For equally good rimes, preserve a distinct consonant across the
        // word boundary. Dropping it should cost more than substituting it.
        private fun onsetCost(expected: List<String>, actual: List<String>): Int {
            val cost = rimeCost(expected, actual)
            if (precedingConsonant == null || expected.isEmpty()) return cost
            if (actual.isEmpty()) return cost + 2
            val previous = devoice(precedingConsonant)
            return if (devoice(actual.first()) == previous && devoice(expected.first()) != previous) cost + 1 else cost
        }

        private fun score(vowels: String, rime: List<String>, onset: List<String>): Score? {
            var best: Int? = null
            var bestOnset = 0
            var legacy: Int? = null
            var sharedEnding = false
            for (query in eligible) {
                val queryRime = query.rime ?: continue
                if (!query.minimum.accepts(rime, "de")) continue
                val exactVowels = query.vowels == vowels
                if (!exactVowels && (!varyLength || query.shortVowels != withoutLength(vowels))) continue
                if (exactVowels) {
                    val distance = when {
                        queryRime == rime -> 0
                        query.devoiced?.size == rime.size && rime.indices.all { query.devoiced[it] == devoice(rime[it]) } -> 1
                        else -> 2
                    }
                    legacy = minOf(legacy ?: distance, distance)
                }
                val cost = rimeCost(queryRime, rime)
                val onsetCost = if (rankOnset) onsetCost(query.onset, onset) else 0
                if (best == null || cost < best || (cost == best && onsetCost < bestOnset)) {
                    best = cost
                    bestOnset = onsetCost
                    sharedEnding = query.ending != null && query.ending == closedEnding(rime)
                }
            }
            return best?.let { Score(it, legacy, bestOnset, sharedEnding || ' ' !in vowels || vowels.startsWith("ə ")) }
        }
    }

    /** Stored indexes can omit syllabic schwas and mark diphthongs as nonsyllabic. */
    fun indexKeys(ipa: List<String>) = Matcher(ipa).indexKeys()

    private fun withoutLength(value: String) = if ('ː' in value) value.replace("ː", "") else value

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
        val row = IntArray(second.size + 1) { it * 3 }
        for ((index, left) in first.withIndex()) {
            var diagonal = row[0]
            row[0] = (index + 1) * 3
            for ((column, right) in second.withIndex()) {
                val substitution = when {
                    left == right -> 0
                    devoice(left) == devoice(right) -> 1
                    withoutLength(left) == withoutLength(right) -> 2
                    consonantGroups.any { left in it && right in it } -> 2
                    else -> 4
                }
                val above = row[column + 1]
                row[column + 1] = minOf(above + 3, row[column] + 3, diagonal + substitution)
                diagonal = above
            }
        }
        return row.last()
    }
}
