package com.prosincerity.ghostwriter.dictionary.domain

import java.text.Normalizer

/**
 * Adapted from Ghostwriter-Dict's ipa_tokens.py for database format 3. Copyright (c) 2026 Ghostwriter Dictionary
 * contributors; MIT license. See assets/licenses/Ghostwriter-Dict-MIT.txt.
 */
internal object IpaSearchKeys {
    private val germanDiphthongs = words("aɪ aʊ ɔʏ oʏ ʊɪ")
    private const val VOCALIZED_R = "ɐ̯"
    private val germanFinalR = words("r ɾ ʁ ʀ $VOCALIZED_R")
    private val vowels = mapOf(
        "en" to words("a e i o u y æ ɑ ɒ ɔ ə ɛ ɚ ɘ ɜ ɝ ɞ ɤ ɨ ɪ ɯ ɵ ʉ ʊ ʌ ʏ ø œ ɐ ᵊ ᵻ ᵿ aɪ aʊ eɪ oʊ ɔɪ əʊ ɪə eə ʊə"),
        "de" to (words("a e i o u y æ ɑ ɒ ɔ ə ɛ ɐ ɘ ɜ ɝ ɚ ɤ ɨ ɪ ɯ ɶ ɵ ʉ ʊ ʌ ʏ ø œ ᵊ") + germanDiphthongs),
        "tr" to words("a e i o u y ä æ ɑ ɒ ɔ ə ɛ ɐ ɜ ɚ ɞ ɤ ɨ ɪ ɯ ɶ ʊ ʌ ʏ ø œ"),
    )
    private val consonants = mapOf(
        "en" to words("b c d f g h j k l m n p r q s t v w x z ç ð β ɓ ɕ ɖ ɗ ɟ ɢ ɡ ɣ ɥ ɦ ɫ ɬ ɭ ɱ ɲ ɳ ɸ ɹ ɺ ɻ ɽ ɾ ʀ ʁ ʂ ʃ ʈ ʋ ʎ ʑ ʒ ʔ ʕ ʝ ʟ ʙ ʍ θ χ ŋ ł ǀ ǁ ǃ tʃ dʒ t͡ʃ d͡ʒ t͜ʃ d͜ʒ ʤ"),
        "de" to words("b c d f g h j k l m n p q r s t v w x z ç ð β ɓ ɕ ɟ ɡ ɣ ɥ ɦ ɫ ɬ ɮ ɱ ɲ ɴ ɸ ɹ ɺ ɽ ɾ ʀ ʁ ʂ ʃ ʈ ʋ ʎ ʑ ʒ ʔ ʕ ʝ ʟ ʙ θ χ ŋ pf ts ħ ɰ tʃ dʒ p͡f t͡s t͡ʃ d͡ʒ p͜f t͜s t͜ʃ d͜ʒ ʦ ʧ ǀ ǁ ǃ"),
        "tr" to words("b c d f g h j k l m n p q r s t v w x z ç β ɕ ɟ ɡ ɣ ɥ ɦ ɫ ɰ ɱ ɲ ɳ ɸ ɹ ɾ ł ʀ ʁ ʃ ʈ ʋ ʎ ʑ ʐ ʒ ʔ ʕ ʝ θ χ ŋ tʃ dʒ t͡ʃ d͡ʒ t͜ʃ d͜ʒ ʧ ʤ ǀ ǁ ǃ"),
    )
    private val vowelInitials = vowels.mapValues { (_, inventory) -> inventory.mapTo(mutableSetOf()) { it.first() } }
    private val decomposedVowelInitials = vowels.mapValues { (_, inventory) ->
        inventory.mapTo(mutableSetOf()) { Normalizer.normalize(it, Normalizer.Form.NFD).first() }
    }
    private val candidates = vowels.keys.associateWith { language ->
        (vowels.getValue(language) + consonants.getValue(language))
            .sortedWith(compareByDescending<String> { it.length }.thenBy { it })
    }
    private val singleBases = candidates.mapValues { (_, inventory) ->
        inventory.filter { it.length == 1 }.toSet()
    }
    private val candidatesByInitial = candidates.mapValues { (_, inventory) -> inventory.groupBy { it.first() } }
    private val baseInitials = candidatesByInitial.mapValues { (_, inventory) -> inventory.keys }
    private val allBaseInitials = baseInitials.values.flatten().toSet()
    private val postfix = words(": ː ˑ ̆ ̯ ̃ ̥ ̬ ̩ ̪ ̺ ̻ ̝ ̞ ̘ ̙ ̚ ̰ ̤ ̹ ̜ ̟ ̠ ̼ ̽ ˀ ˔ ˭ ʰ ʱ ʲ ˠ ˤ ʴ ʷ ⁿ ˡ ˞ ʳ ʵ ʶ ˣ ˕ ˖ ᵈ ᵏ ᵐ ᵝ ᶦ ᶴ")
    private val prefix = words("ˀ ʰ ʱ ʲ ˠ ˤ ʷ ⁿ ˡ ᵈ ᵏ ᵐ")
    private val prosody = words("˥ ˦ ˧ ˨ ˩ ¹ ² ³ ⁴ ⁵ ⁻ ↗ ↘ ↑ ↓ ꜛ ꜜ")
    private val stress = setOf("ˈ", "ˌ")
    private val postfixCharacters = postfix.mapTo(mutableSetOf()) { it.single() }
    private val prefixCharacters = prefix.mapTo(mutableSetOf()) { it.single() }
    private val ignored = " ./[]()⟨⟩⁽⁾|‿⁀‖⫽︎"

    data class Keys(val tokens: List<String>, val reversed: String, val assonance: String)

    fun pair(value: String, language: String) = if (value.length == 1) {
        value in singleBases.getValue(language)
    } else value in candidates.getValue(language)
    fun vowelBase(value: String?, language: String) = value in vowels.getValue(language)

    fun base(c: Char, language: String): String? {
        val bases = singleBases.getValue(language)
        val value = c.toString()
        if (value in bases || c in "ʦʧʤ") return value
        val nfd = Normalizer.normalize(value, Normalizer.Form.NFD)
        return nfd.take(1).takeIf { nfd.length > 1 && it in bases && nfd.drop(1).all(::isPostfix) }
    }

    /** Project whole stored fields into the stress/phoneme sequence used for matching. */
    fun stored(reversed: String, assonance: String): Keys {
        val tokens = buildList(reversed.length / 2 + 1) {
            IpaKeyCodec.forEachToken(reversed) { field ->
                if (IpaKeyCodec.ignored(field)) return@forEachToken
                var start = 0
                while (start < field.length && (field[start] == 'ˈ' || field[start] == 'ˌ')) {
                    add(if (field[start++] == 'ˈ') "ˈ" else "ˌ")
                }
                if (start == 0) add(field) else if (start < field.length) add(field.substring(start))
            }
        }
        return Keys(tokens, reversed, assonance)
    }

    fun fromIpa(ipa: String, language: String, espeak: Boolean = false, reference: String? = null): Keys? {
        if (language !in vowels) return null
        val fields = IpaKeyCodec.tokenize(ipa, language, espeak, reference)
        val reversed = IpaKeyCodec.serialize(fields)
        val keys = stored(reversed, assonance(ipa, language, espeak))
        val sounds = phonemeTokens(keys)
        return keys.takeIf { sounds.isNotEmpty() && sounds.all { token -> token.any { base(it, language) != null } } }
    }

    fun assonance(ipa: String, language: String, espeak: Boolean): String {
        val inventory = candidatesByInitial.getValue(language)
        val separated = ipa.trim().replace('‍', '͡').replace('‌', '.')
        val input = Normalizer.normalize(if (espeak) separated.replace('_', '.') else separated, Normalizer.Form.NFC)
        val tokens = mutableListOf<String>()
        fun matchBase(offset: Int): String? {
            val c = input.getOrNull(offset) ?: return null
            return inventory[c]?.firstOrNull { input.startsWith(it, offset) }
                ?: c.toString().takeIf { base(c, language) != null }
        }
        var position = 0
        var atBoundary = true
        while (position < input.length) {
            val character = input[position]
            val value = character.toString()
            if (character in ignored) {
                position++
                atBoundary = true
                continue
            }
            if (value in stress || value in prosody) {
                tokens += value
                position++
                atBoundary = true
                continue
            }
            if (isPostfix(character)) {
                val start = position
                while (position < input.length && isPostfix(input[position])) position++
                val modifiers = input.substring(start, position)
                val following = matchBase(position)
                if (atBoundary && value in prefix && following != null) {
                    position += following.length
                    val token = StringBuilder(modifiers).append(following)
                    while (position < input.length && isPostfix(input[position])) token.append(input[position++])
                    tokens += token.toString()
                } else if (tokens.lastOrNull()?.let(::isPhoneme) == true) {
                    tokens[tokens.lastIndex] += modifiers
                } else {
                    tokens += modifiers
                }
                atBoundary = false
                continue
            }
            val match = matchBase(position) ?: value
            position += match.length
            val token = StringBuilder(match)
            while (position < input.length && isPostfix(input[position])) token.append(input[position++])
            tokens += token.toString()
            atBoundary = false
        }
        return tokens.filter { isVowel(it, language) }.asReversed().joinToString(" ")
    }

    /**
     * Use the vowel after the last primary stress, falling back to secondary stress. Unmarked
     * words require exactly one vowel. Return null if no anchor qualifies.
     */
    fun rimeTokens(keys: Keys, language: String): List<String>? {
        if (language !in vowels) return null
        val tokens = keys.tokens
        val stressIndex = tokens.indexOfLast { it == "ˈ" }.takeIf { it >= 0 }
            ?: tokens.indexOfLast { it == "ˌ" }.takeIf { it >= 0 }
        val vowelIndex = if (stressIndex != null) {
            (stressIndex + 1 until tokens.size).firstOrNull { isVowel(tokens[it], language) }
        } else {
            tokens.indices.singleOrNull { isVowel(tokens[it], language) }
        } ?: return null
        return phonemeTokens(tokens.subList(vowelIndex, tokens.size))
    }

    fun rhymeVariants(keys: Keys, language: String): List<List<String>> {
        val rime = rimeTokens(keys, language) ?: return emptyList()
        if (language != "de") {
            return if (matchMinimum(keys, language).accepts(rime, language)) listOf(rime) else emptyList()
        }

        val diphthong = germanDiphthong(rime.first())
        if (diphthong != null) {
            val coda = rime.drop(1)
            return listOf(listOf(diphthong) + coda, listOf("${diphthong}̯") + coda)
        }
        val longVowel = germanLongVowelBeforeR(rime)
        if (longVowel != null) {
            return germanFinalR.map { listOf(longVowel, it) } + listOf(listOf(longVowel + VOCALIZED_R))
        }
        return listOf(rime)
    }

    fun isShortGermanRime(rime: List<String>): Boolean =
        germanDiphthong(rime.singleOrNull()) != null || germanLongVowelBeforeR(rime) != null

    private fun germanDiphthong(vowel: String?): String? =
        vowel?.removeSuffix("̯")?.takeIf { it in germanDiphthongs }

    private fun germanLongVowelBeforeR(rime: List<String>): String? {
        val vowel = when {
            rime.size == 2 && rime[1] in germanFinalR -> rime[0]
            rime.size == 1 && rime[0].endsWith(VOCALIZED_R) -> rime[0].removeSuffix(VOCALIZED_R)
            else -> return null
        }
        return vowel.takeIf { it.endsWith('ː') && vowelBase(it.dropLast(1), "de") }
    }

    /** Minimum overlap shared by phoneme-based modes, counted without stress or tone markers. */
    data class MatchMinimum(val phonemes: Int, val vowels: Int) {
        fun accepts(tokens: List<String>, language: String): Boolean =
            tokens.count(::isPhoneme) >= phonemes && vowelCount(tokens, language) >= vowels
    }

    fun matchMinimum(keys: Keys, language: String): MatchMinimum {
        val vowelCount = vowelCount(keys.tokens, language)
        val shortMonosyllable = keys.tokens.count(::isPhoneme) <= 4 && vowelCount == 1
        return MatchMinimum(if (shortMonosyllable) 1 else 3, vowelCount.coerceIn(1, 2))
    }

    /** Drop two leading phonemes per tier without violating the minimum overlap. */
    fun phonemeSuffixes(keys: Keys, language: String): List<List<String>> {
        val phonemes = phonemeTokens(keys)
        val minimum = matchMinimum(keys, language)
        if (language !in vowels || phonemes.size < minimum.phonemes) return emptyList()
        // Locate the shortest eligible ending once, even for long consonant tails.
        var start = phonemes.size
        var needed = minimum.vowels
        while (start > 0 && needed > 0) {
            if (isVowel(phonemes[--start], language)) needed--
        }
        if (needed > 0) return emptyList()
        if (phonemes.size <= 4) return listOf(phonemes)
        val minimumLength = maxOf(phonemes.size - start, minimum.phonemes)
        return buildList {
            for (length in phonemes.size - 2 downTo 3 step 2) {
                add(phonemes.takeLast(maxOf(length, minimumLength)))
                if (length <= minimumLength) break
            }
        }
    }

    fun phonemeTokens(keys: Keys): List<String> = phonemeTokens(keys.tokens)

    fun phonemeTokens(tokens: List<String>): List<String> = tokens.filter(::isPhoneme)

    fun hasVowel(tokens: List<String>, language: String): Boolean =
        language in vowels && tokens.any { isVowel(it, language) }

    private fun vowelCount(tokens: List<String>, language: String): Int =
        if (language in vowels) tokens.count { isVowel(it, language) } else 0

    /** Reversed-key prefixes for x-1, x-2, ... vowel suffix matches, down to two vowels. */
    fun assonanceFallbacks(keys: Keys): List<String> {
        val vowelsOnly = keys.assonance.split(' ').filter { it.isNotEmpty() }
        return (vowelsOnly.size - 1 downTo 2).map { length ->
            vowelsOnly.take(length).joinToString(" ")
        }
    }

    internal fun isVowel(token: String, language: String): Boolean {
        val first = token.firstOrNull { it !in prefixCharacters } ?: return false
        if (first in vowelInitials.getValue(language)) return true
        if (first in baseInitials.getValue(language) || first.toString() in stress || first.toString() in prosody) return false
        // Only uncommon precomposed characters need Unicode decomposition. Ordinary
        // vowels, consonants, affricates and modifiers stay on the character-set path.
        val decomposed = Normalizer.normalize(first.toString(), Normalizer.Form.NFD)
        return decomposed.firstOrNull() in decomposedVowelInitials.getValue(language)
    }

    internal fun isPostfix(character: Char): Boolean {
        if (character == '︎') return false
        if (character in postfixCharacters) return true
        if (character in allBaseInitials) return false
        val type = Character.getType(character)
        return type == Character.NON_SPACING_MARK.toInt() || type == Character.ENCLOSING_MARK.toInt()
    }

    private fun isPhoneme(token: String): Boolean = token !in stress && token !in prosody

    private fun words(text: String): Set<String> = text.split(' ').filter { it.isNotEmpty() }.toSet()
}
