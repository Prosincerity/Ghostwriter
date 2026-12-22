package com.prosincerity.ghostwriter.dictionary.domain

import java.text.Normalizer

/**
 * Adapted from Ghostwriter-Dict's clean_rhyme_words.py.
 * Copyright (c) 2026 Ghostwriter Dictionary contributors; MIT license.
 * See assets/licenses/Ghostwriter-Dict-MIT.txt.
 */
internal object DictionaryHeadword {
    private const val LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz" +
        "ÄÖÜẞäöüßÂÇĞÎİÖŞÛÜâçğîıöşûü" +
        "ÀÂÆÇÈÉÊËÎÏÔŒÙÛÜŸàâæçèéêëîïôœùûüÿ" +
        "ÁÃÅÐÍÌÑÒÓÕØÚÝÞáãåðíìñòóõøúýþ" +
        "ĀĂĄĆĈČĎĐĒĖĘĢĤĪĮĶĹĻĽŁŃŅŇ" +
        "ŐŔŖŘŚŜŠŢŤŪŬŰŲŴŶŹŻŽƏ" +
        "āăąćĉčďđēėęģĥīįķĺļľłńņň" +
        "őŕŗřśŝšţťūŭűųŵŷźżžəʻ"
    private const val DIGITS = "0123456789"
    private const val DASHES = "‐‑‒–—−"
    private const val APOSTROPHES = "’‘ʼ"

    fun normalize(input: String): String = Normalizer.normalize(buildString {
        input.forEach { character ->
            append(when {
                character == '\u00ad' -> return@forEach
                character in APOSTROPHES -> '\''
                character in DASHES -> '-'
                character in '₀'..'₉' -> ('0'.code + character.code - '₀'.code).toChar()
                else -> character
            })
        }
    }, Normalizer.Form.NFC)

    fun eligible(word: String): Boolean =
        word.isNotEmpty() && !(word.length == 1 && word[0] in LETTERS) &&
            word.all { it in LETTERS || it in DIGITS }

    fun lowercaseForLookup(normalizedWord: String, language: String): String {
        val cased = if (language == "tr") normalizedWord.replace('I', 'ı').replace('İ', 'i') else normalizedWord
        return Normalizer.normalize(cased.lowercase(), Normalizer.Form.NFC)
    }

    fun normalizedEligible(input: String, language: String): String? =
        eligibleSpelling(normalize(input), language)

    fun eligibleSpelling(normalizedWord: String, language: String): String? {
        if (!eligible(normalizedWord)) return null
        return lowercaseForLookup(normalizedWord, language).takeIf(::eligible)
    }
}
