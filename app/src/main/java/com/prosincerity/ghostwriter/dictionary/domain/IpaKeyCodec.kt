package com.prosincerity.ghostwriter.dictionary.domain

/** Ghostwriter-Dict format 3, adapted from ipa_reversal.py (MIT). */
internal object IpaKeyCodec {
    private const val delimiters = "[]()⟨⟩⁽⁾"
    private const val ties = "͜͡‍"
    private const val stress = "ˈˌ"
    private const val prefixes = "ˀʰʱʲˠˤʷⁿˡᵈᵏᵐᵑᶮ"
    const val notation = " ./[]()⟨⟩⁽⁾|‿⁀‖⫽︎~·,;-#‧‌_˥˦˧˨˩¹²³⁴⁵⁻↗↘↑↓ꜛꜜ"
    private val languageSwitch = Regex("\\([a-z]{2,3}(?:-[a-z0-9]+)*\\)")

    fun whitespace(cp: Int) = Character.isWhitespace(cp) || Character.isSpaceChar(cp) || cp == 0x85

    private fun mirror(token: String): String {
        val i = token.singleOrNull()?.let(delimiters::indexOf) ?: -1
        return if (i < 0) token else delimiters[i xor 1].toString()
    }

    fun field(token: String): String = buildString {
        require(token.isNotEmpty())
        val text = mirror(token)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            when {
                cp == '\\'.code -> append("\\\\")
                whitespace(cp) -> append("\\u{").append(cp.toString(16)).append('}')
                else -> appendCodePoint(cp)
            }
            i += Character.charCount(cp)
        }
    }

    private fun decode(field: String): String {
        // Only escapes need a canonical re-encoding check. Raw whitespace is
        // invalid inside a field, including tabs and non-breaking spaces.
        if ('\\' !in field) {
            require(field.isNotEmpty() && field.none { whitespace(it.code) }) { "Invalid dictionary IPA field" }
            return mirror(field)
        }
        val token = buildString {
            var i = 0
            while (i < field.length) {
                val ch = field[i++]
                when {
                    ch != '\\' -> append(ch)
                    field.getOrNull(i) == '\\' -> { append('\\'); i++ }
                    else -> {
                        require(field.startsWith("u{", i))
                        val end = field.indexOf('}', i + 2)
                        require(end > i + 2)
                        appendCodePoint(field.substring(i + 2, end).toInt(16))
                        i = end + 1
                    }
                }
            }
        }
        return mirror(token).also { require(field(it) == field) { "Invalid dictionary IPA field" } }
    }

    // One-character phonemes account for most stored fields. Share their decoded
    // strings across rows, including the mirrored notation around a pronunciation.
    private val singleFields = Array(0x300) { code ->
        if (code == '\\'.code || whitespace(code)) null else mirror(code.toChar().toString())
    }

    /** The index stores fields in reverse order. Visit them without a split list. */
    inline fun forEachToken(key: String, visit: (String) -> Unit) {
        if (key.isEmpty()) return
        var end = key.length
        while (end >= 0) {
            val space = key.lastIndexOf(' ', end - 1)
            val single = if (end - space == 2) singleFields.getOrNull(key[end - 1].code) else null
            visit(single ?: decode(key.substring(space + 1, end)))
            end = space
        }
    }

    fun tokens(key: String): List<String> = buildList { forEachToken(key) { add(it) } }

    fun serialize(tokens: List<String>) = tokens.asReversed().joinToString(" ", transform = ::field)

    fun ignored(token: String): Boolean = token.singleOrNull()?.let { it in notation || whitespace(it.code) }
        ?: (token.startsWith('(') && languageSwitch.matches(token))

    fun tokenize(ipa: String, language: String, espeak: Boolean = false, reference: String? = null): List<String> {
        val marked = reference?.trim()
        if (espeak && '_' !in ipa && '\u200c' !in ipa && marked?.replace("_", "") == ipa) {
            return scan(marked, language, espeak = true, separated = true).filterNot { it == "_" }
        }
        val separated = espeak && ('_' in ipa || '\u200c' in ipa)
        return scan(ipa, language, espeak, separated)
    }

    private fun scan(ipa: String, language: String, espeak: Boolean, separated: Boolean): List<String> {
        fun modifier(c: Char) = c !in ties && c != '︎' && (c == 'ʼ' || IpaSearchKeys.isPostfix(c))
        fun marks(start: Int): Int {
            var i = start
            while (i < ipa.length && modifier(ipa[i])) i++
            return i
        }
        fun written(start: Int): Int {
            var i = start
            while (i < ipa.length) {
                val close = when (ipa[i]) { '(' -> ')'; '⁽' -> '⁾'; else -> null }
                if (close != null) {
                    val end = marks(i + 1)
                    if (end == i + 1 || ipa.getOrNull(end) != close) break
                    i = marks(end + 1)
                } else if (ipa[i] == ' ') {
                    var next = i + 1
                    while (ipa.getOrNull(next) == ' ') next++
                    val c = ipa.getOrNull(next) ?: break
                    if (Character.getType(c) != Character.NON_SPACING_MARK.toInt() || !modifier(c)) break
                    i = marks(next)
                } else break
            }
            return i
        }
        fun base(c: Char) = IpaSearchKeys.base(c, language)
        fun opaque(c: Char) = c.isLetter() && c !in prefixes && c !in stress && !modifier(c)
        return buildList {
            var i = 0
            while (i < ipa.length) {
                val start = i
                val switch = if (espeak && ipa[i] == '(') languageSwitch.matchAt(ipa, i) else null
                if (switch != null) {
                    add(switch.value)
                    i = switch.range.last + 1
                    continue
                }
                if (ipa[i] in notation || whitespace(ipa[i].code)) {
                    add(ipa[i++].toString())
                    continue
                }
                while (i < ipa.length && ipa[i] in stress) i++
                while (i < ipa.length && ipa[i] in prefixes) i++
                val first = i
                val left = ipa.getOrNull(i)?.let(::base)
                if (left == null && !(i < ipa.length && opaque(ipa[i]) &&
                        (separated || ipa.getOrNull(written(marks(i + 1)))?.let { it in ties } == true))) {
                    if (i == start) i = marks(i + Character.charCount(ipa.codePointAt(i)))
                    add(ipa.substring(start, i))
                    continue
                }
                i = marks(i + 1)
                var joined = false
                while (i < ipa.length) {
                    val end = written(i)
                    if (ipa.getOrNull(end)?.let { it in ties } == true) {
                        val right = marks(end + 1)
                        if (right >= ipa.length || (base(ipa[right]) == null && !opaque(ipa[right]))) {
                            i = end
                            break
                        }
                        i = marks(right + 1)
                        joined = true
                        continue
                    }
                    if (end != i) {
                        i = end
                        if (separated) continue
                        break
                    }
                    val right = base(ipa[i])
                    if (right == null && !(separated && opaque(ipa[i]))) break
                    val next = marks(i + 1)
                    if (!separated) {
                        if (joined || ipa.getOrNull(written(next))?.let { it in ties } == true) break
                        val leftMarks = ipa.substring(first + 1, i)
                        val glide = IpaSearchKeys.vowelBase(left, language) && IpaSearchKeys.vowelBase(right, language) &&
                            ('̯' in leftMarks || '̯' in ipa.substring(i + 1, next))
                        if (!glide && (!IpaSearchKeys.pair("$left$right", language) || leftMarks.any { it in "ːˑ:" })) break
                    }
                    i = next
                    joined = true
                }
                add(ipa.substring(start, i))
            }
        }
    }
}
