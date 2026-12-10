package com.prosincerity.ghostwriter.dictionary.data

import com.prosincerity.ghostwriter.dictionary.domain.IpaSearchKeys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import com.prosincerity.ghostwriter.dictionary.domain.DictionaryHeadword
import kotlin.coroutines.coroutineContext

internal enum class PronunciationSource { WIKTIONARY, ESPEAK_DATABASE, ESPEAK_GENERATED }

internal data class PronunciationResult(
    val ipa: List<String>,
    val source: PronunciationSource,
    val variants: List<DictionaryMatch> = emptyList(),
)

/** Reads the producer's documented schema without modifying the release files. */
internal class DictionaryPronunciations(
    private val installer: DictionaryInstaller,
    private val generator: IpaGenerator = EspeakIpa(installer.appContext),
) {
    suspend fun lookup(word: String, language: String): PronunciationResult? = withContext(Dispatchers.IO) {
        require(language in installer.release.languages)
        val normalized = DictionaryHeadword.normalizedEligible(word, language) ?: return@withContext null
        val variants = buildList {
            for (source in DictionarySource.entries) {
                coroutineContext.ensureActive()
                installer.openReadOnly(language, source)?.use { database ->
                    database.readDictionaryRows(
                        "SELECT ipa, ipa_reversed, assonance_reversed FROM dictionary WHERE word = ? ORDER BY ipa",
                        arrayOf(normalized),
                    ) { row ->
                        add(DictionaryMatch(normalized, row.getString(0), source.pronunciationSource,
                            keys = IpaSearchKeys.stored(row.getString(1), row.getString(2))))
                    }
                }
            }
        }
        if (variants.isNotEmpty()) return@withContext PronunciationResult(
            variants.map { it.ipa }.distinct(), variants.first().source, variants,
        )
        coroutineContext.ensureActive()
        generator.ipa(normalized, language)?.let { ipa ->
            val keys = IpaSearchKeys.fromIpa(ipa, language, espeak = true,
                reference = generator.boundaries(normalized, language))
            PronunciationResult(listOf(ipa), PronunciationSource.ESPEAK_GENERATED,
                listOf(DictionaryMatch(normalized, ipa, PronunciationSource.ESPEAK_GENERATED, keys = keys)))
        }
    }
}
