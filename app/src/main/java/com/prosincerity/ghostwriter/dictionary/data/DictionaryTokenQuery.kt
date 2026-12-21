package com.prosincerity.ghostwriter.dictionary.data

import com.prosincerity.ghostwriter.dictionary.domain.IpaKeyCodec

/**
 * Follow only prefixes present in the BINARY index. Each step consumes a query sound or
 * skips notation. A finished field matches equality or the interval [key + ' ', key + '!').
 * Partial-field probes handle attached stress and eSpeak's parenthesized language switches.
 */
internal class DictionaryTokenQuery(suffix: List<String>, rhyme: Boolean, singleVowelFirst: Boolean = false) {
    val arguments = arrayOf(IpaKeyCodec.serialize(suffix) + " ")
    private val order = buildString {
        if (singleVowelFirst) append("instr(assonance_reversed, ' ') > 0, ")
        if (rhyme) append("length(ipa_reversed), ")
    }
    val sql = """
        WITH RECURSIVE options(state, dest, mark, sound) AS (VALUES $options),
        walk(prefix, rest, state) AS (
            SELECT '', ?, $FIELD
            UNION ALL
            SELECT $next || CASE WHEN dest = $FIELD THEN ' ' ELSE '' END,
                CASE WHEN sound THEN substr(rest, instr(rest, ' ') + 1) ELSE rest END, dest
            FROM walk JOIN options USING (state)
            WHERE rest <> '' AND CASE WHEN dest = $FIELD THEN
                EXISTS (SELECT 1 FROM dictionary WHERE ipa_reversed = $next)
                OR EXISTS (SELECT 1 FROM dictionary WHERE ipa_reversed >= $next || ' '
                    AND ipa_reversed < $next || '!')
            ELSE EXISTS (SELECT 1 FROM dictionary WHERE ipa_reversed >= $next
                    AND ipa_reversed < prefix || char(unicode(mark) + 1))
            END
        ), hits(key) AS (SELECT substr(prefix, 1, length(prefix)-1) FROM walk WHERE rest = '')
        SELECT word, ipa, ipa_reversed, assonance_reversed FROM hits CROSS JOIN dictionary
        WHERE ipa_reversed = key OR (ipa_reversed >= key || ' ' AND ipa_reversed < key || '!')
        ORDER BY ${order}ipa_reversed, word, ipa
    """.trimIndent()

    private companion object {
        const val FIELD = 0
        const val STRESSED = 1
        const val LANGUAGE_SWITCH = 2
        const val next = "(prefix || mark || CASE WHEN sound THEN substr(rest, 1, instr(rest, ' ') - 1) ELSE '' END)"

        // These are static grammar symbols. All query IPA is passed as one bound parameter.
        val options = buildList {
            val spaces = (0x9..0xd) + (0x1c..0x20) + listOf(0x85, 0xa0, 0x1680, 0x2028,
                0x2029, 0x202f, 0x205f, 0x3000) + (0x2000..0x200a)
            val trivia = IpaKeyCodec.notation.map(Char::toString) + spaces.map { it.toChar().toString() }
            trivia.map(IpaKeyCodec::field).distinct().forEach { add("($FIELD,$FIELD,'$it',0)") }
            for (state in listOf(FIELD, STRESSED)) {
                add("($state,$FIELD,'',1)")
                for (stress in "ˈˌ") add("($state,$STRESSED,'$stress',0)")
            }
            add("($STRESSED,$FIELD,'',0)") // Detached stress field.
            add("($FIELD,$LANGUAGE_SWITCH,'(',0)")
            for (c in ('a'..'z') + ('0'..'9') + '-') add("($LANGUAGE_SWITCH,$LANGUAGE_SWITCH,'$c',0)")
            add("($LANGUAGE_SWITCH,$FIELD,')',0)")
        }.joinToString(",")
    }
}
