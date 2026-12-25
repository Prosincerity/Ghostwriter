package com.prosincerity.ghostwriter.dictionary.data

import android.util.Log
import com.prosincerity.ghostwriter.dictionary.domain.DictionaryHeadword
import com.prosincerity.ghostwriter.dictionary.domain.IpaSearchKeys
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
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
    suspend fun lookup(
        word: String,
        language: String,
        generateIfMissing: Boolean = false,
    ): PronunciationResult? = withContext(Dispatchers.IO) {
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
                        val ipa = row.getString(0)
                        if (!ipa.isNullOrBlank()) {
                            add(DictionaryMatch(normalized, ipa, source.pronunciationSource,
                                keys = IpaSearchKeys.stored(row.getString(1), row.getString(2))))
                        }
                    }
                }
            }
            if (firstOrNull()?.source == PronunciationSource.WIKTIONARY || (generateIfMissing && isEmpty())) {
                coroutineContext.ensureActive()
                try {
                    generator.ipa(normalized, language)?.let { ipa ->
                        val keys = IpaSearchKeys.fromIpa(ipa, language, espeak = true,
                            reference = generator.boundaries(normalized, language))
                        if (none { it.ipa == ipa && it.keys == keys }) {
                            add(DictionaryMatch(normalized, ipa, PronunciationSource.ESPEAK_GENERATED, keys = keys))
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    Log.w("DictionaryPronunciations", "Could not generate query IPA", failure)
                } catch (failure: UnsatisfiedLinkError) {
                    Log.w("DictionaryPronunciations", "eSpeak is unavailable for query IPA", failure)
                }
            }
        }
        variants.firstOrNull()?.let { PronunciationResult(variants.map { it.ipa }.distinct(), it.source, variants) }
    }
}
