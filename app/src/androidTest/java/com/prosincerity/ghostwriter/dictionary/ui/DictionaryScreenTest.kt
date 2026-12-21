package com.prosincerity.ghostwriter.dictionary.ui

import android.content.Context
import android.content.ContextWrapper
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.espresso.Espresso
import com.prosincerity.ghostwriter.dictionary.data.DictionaryMatch
import com.prosincerity.ghostwriter.dictionary.data.DictionarySearchMode
import com.prosincerity.ghostwriter.dictionary.data.DictionarySearchResult
import com.prosincerity.ghostwriter.dictionary.data.DoubleRhymeQuality
import com.prosincerity.ghostwriter.dictionary.data.PronunciationResult
import com.prosincerity.ghostwriter.dictionary.data.PronunciationSource
import com.prosincerity.ghostwriter.dictionary.data.withDictionaryTestContext
import com.prosincerity.ghostwriter.core.ui.theme.GhostwriterTheme
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

@RunWith(AndroidJUnit4::class)
class DictionaryScreenTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun discoveryOpensDictionaryStorageOffMainThread() = withDictionaryTestContext { base ->
        val firstAccess = AtomicReference<Thread>()
        val context = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File {
                firstAccess.compareAndSet(null, Thread.currentThread())
                return base.filesDir
            }
        }
        composeRule.setContent {
            CompositionLocalProvider(LocalContext provides context) {
                GhostwriterTheme {
                    DictionaryScreen(onBack = {}, onOpenDownloads = {})
                }
            }
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onNodeWithText("No rhyme dictionaries are installed").isDisplayed()
        }
        assertTrue("Expected storage access off main", checkNotNull(firstAccess.get()) != Looper.getMainLooper().thread)
    }

    @Test
    fun germanDoubleRhymeAcceptsAPhraseAndDisplaysCompoundParts() {
        composeRule.setContent {
            GhostwriterTheme {
                DictionaryScreen(onBack = {}, onOpenDownloads = {}, installedLanguages = listOf("en", "de"),
                    search = { word, language, mode, _ ->
                        assertEquals("bleibe Straße", word)
                        assertEquals("de", language)
                        assertEquals(DictionarySearchMode.DOUBLE_RHYME, mode)
                        DictionarySearchResult(null, listOf(DictionaryMatch("Seitenstraße", "/ˈzaɪtn̩ˌʃtʁaːsə/",
                            PronunciationSource.WIKTIONARY, listOf("Seiten", "straße"))))
                    })
            }
        }
        composeRule.onNodeWithText("Mode: Rhyme").performClick()
        composeRule.onNodeWithText("Double rhyme").assertDoesNotExist()
        composeRule.onNodeWithText("Rhyme").performClick()
        composeRule.onNodeWithText("Language: English").performClick()
        composeRule.onNodeWithText("German").performClick()
        composeRule.onNodeWithText("Mode: Rhyme").performClick()
        composeRule.onNodeWithText("Double rhyme").performClick()
        composeRule.onNodeWithText("Compound or two words").performTextInput("bleibe Straße")
        composeRule.onNodeWithText("Search").performClick()
        composeRule.onNodeWithText("Seitenstraße").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Seiten + straße").assertExists()
        composeRule.onNodeWithText("Language: German").performScrollTo().performClick()
        composeRule.onNodeWithText("English").performClick()
        composeRule.onNodeWithText("Mode: Rhyme").assertExists()
        composeRule.onNodeWithText("Seitenstraße").assertDoesNotExist()
    }

    @Test
    fun rhymeLabelsWeakerEndingsSeparately() {
        composeRule.setContent {
            GhostwriterTheme {
                DictionaryScreen(onBack = {}, onOpenDownloads = {}, installedLanguages = listOf("de"),
                    search = { _, _, _, _ ->
                        DictionarySearchResult(null, listOf(
                            DictionaryMatch("felum", "[ˈfeːluːm]", PronunciationSource.WIKTIONARY),
                            DictionaryMatch("rum", "ʁˈuːm", PronunciationSource.ESPEAK_DATABASE),
                        ), endingMatches = 1)
                    })
            }
        }
        composeRule.onNodeWithTag("Dictionary search options").assertExists()
        composeRule.onNodeWithText("Word").performTextInput("zelum")
        composeRule.onNodeWithText("Search").performClick()
        composeRule.onNodeWithText("Full rhymes (1)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Ending matches (1)").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun doubleRhymeDisplaysCleanAndLooseSections() {
        composeRule.setContent {
            GhostwriterTheme {
                DictionaryScreen(onBack = {}, onOpenDownloads = {}, installedLanguages = listOf("de"),
                    search = { _, _, _, _ ->
                        DictionarySearchResult(null, listOf(
                            DictionaryMatch("Flute + Klem", "/ˈfluːtə/ + /klɛm/", PronunciationSource.WIKTIONARY,
                                listOf("Flute", "Klem"), doubleRhymeQuality = DoubleRhymeQuality.CLEAN),
                            DictionaryMatch("Zube + Greck", "/ˈzuːbə/ + /ɡʁɛk/", PronunciationSource.WIKTIONARY,
                                listOf("Zube", "Greck"), doubleRhymeQuality = DoubleRhymeQuality.LOOSE),
                        ))
                    })
            }
        }
        composeRule.onNodeWithText("Mode: Rhyme").performClick()
        composeRule.onNodeWithText("Double rhyme").performClick()
        composeRule.onNodeWithText("Compound or two words").performTextInput("Plume Trem")
        composeRule.onNodeWithText("Search").performClick()
        composeRule.onNodeWithText("Clean double rhymes (1)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Flute + Klem").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Loose double rhymes (vowel matches) (1)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Zube + Greck").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun doubleRhymeShowsAvailableIpaAndInputGuidance() {
        val hint = "Double rhyme needs two parts."
        composeRule.setContent {
            GhostwriterTheme {
                DictionaryScreen(onBack = {}, onOpenDownloads = {}, installedLanguages = listOf("de"),
                    search = { _, _, mode, _ ->
                        assertEquals(DictionarySearchMode.DOUBLE_RHYME, mode)
                        DictionarySearchResult(
                            PronunciationResult(listOf("[bɛkəˈʁaɪ̯]"), PronunciationSource.WIKTIONARY),
                            emptyList(),
                            inputHint = hint,
                        )
                    })
            }
        }
        composeRule.onNodeWithText("Mode: Rhyme").performClick()
        composeRule.onNodeWithText("Double rhyme").performClick()
        composeRule.onNodeWithText("Compound or two words").performTextInput("bäckerei")
        composeRule.onNodeWithText("Search").performClick()
        composeRule.onNodeWithText(hint).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("IPA: [bɛkəˈʁaɪ̯]").assertExists()
        composeRule.onNodeWithText("No IPA found for this word").assertDoesNotExist()
    }

    @Test
    fun selectorsShareOneRowAndSearchButtonStaysCompact() {
        composeRule.setContent {
            GhostwriterTheme {
                Box(Modifier.width(320.dp)) {
                    DictionaryScreen(
                        onBack = {}, onOpenDownloads = {}, installedLanguages = listOf("en", "de"),
                    )
                }
            }
        }
        val language = composeRule.onNodeWithText("Language: English").fetchSemanticsNode().boundsInRoot
        val mode = composeRule.onNodeWithText("Mode: Rhyme").fetchSemanticsNode().boundsInRoot
        val search = composeRule.onNodeWithText("Search").fetchSemanticsNode().boundsInRoot
        val card = composeRule.onNodeWithTag("Dictionary search options").fetchSemanticsNode().boundsInRoot
        composeRule.onNodeWithText("Search options").assertExists()
        assertTrue(abs(language.center.y - mode.center.y) < 2f)
        assertTrue("Selectors should have equal widths", abs(language.width - mode.width) < 2f)
        assertTrue("Selectors should have a gap", language.right < mode.left)
        for (control in listOf(language, mode, search)) {
            assertTrue("Search controls should sit inside the section card", card.contains(control.topLeft) && card.contains(control.bottomRight))
        }
        assertTrue("Search should stay compact", search.width < card.width / 2f)
        composeRule.onNodeWithText("Mode: Rhyme").performClick()
        composeRule.onNodeWithText("Assonance").performClick()
        composeRule.onNodeWithText("Mode: Assonance").assertExists()
        composeRule.onNodeWithText("Mode: Assonance").performClick()
        composeRule.onNodeWithText("Word suffix").performClick()
        val longMode = composeRule.onNodeWithText("Mode: Word suffix").fetchSemanticsNode().boundsInRoot
        assertTrue("Long mode labels should stay on the selector row", abs(language.center.y - longMode.center.y) < 2f)
        assertTrue("Long mode labels should keep the same button height", abs(mode.height - longMode.height) < 2f)
    }

    @Test
    fun changingWordLanguageOrModeClearsPreviousError() {
        composeRule.setContent {
            GhostwriterTheme {
                DictionaryScreen(
                    onBack = {},
                    onOpenDownloads = {},
                    installedLanguages = listOf("en", "de"),
                    search = { _, _, _, _ -> error("Lookup failed") },
                )
            }
        }

        fun submitAndShowError() {
            // IME animations are outside Compose's test clock. In a lazy list,
            // a shrinking viewport can dispose the error before assertExists.
            Espresso.closeSoftKeyboard()
            composeRule.onNodeWithText("Search").performScrollTo().performClick()
            composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Lookup failed"))
            composeRule.onNodeWithText("Lookup failed").assertExists()
        }

        composeRule.onNodeWithText("Word").performTextInput("cat")
        submitAndShowError()
        composeRule.onNodeWithText("Word").performScrollTo().performTextReplacement("dog")
        Espresso.closeSoftKeyboard()
        composeRule.onNodeWithText("Lookup failed").assertDoesNotExist()

        submitAndShowError()
        composeRule.onNodeWithText("Language: English").performScrollTo().performClick()
        composeRule.onNodeWithText("German").performClick()
        composeRule.onNodeWithText("Lookup failed").assertDoesNotExist()

        submitAndShowError()
        composeRule.onNodeWithText("Mode: Rhyme").performScrollTo().performClick()
        composeRule.onNodeWithText("Word prefix").performClick()
        composeRule.onNodeWithText("Lookup failed").assertDoesNotExist()
    }

    @Test
    fun supersededSearchCannotPublishResultsOrClearNewSearchLoadingState() {
        val pending = mutableMapOf<String, Continuation<DictionarySearchResult>>()
        composeRule.setContent {
            GhostwriterTheme {
                DictionaryScreen(
                    onBack = {},
                    onOpenDownloads = {},
                    installedLanguages = listOf("en"),
                    // Deliberately allow a canceled request to return, as blocking IO can do.
                    search = { word, _, _, _ -> suspendCoroutine { pending[word] = it } },
                )
            }
        }

        fun result(word: String) = DictionarySearchResult(
            null, listOf(DictionaryMatch(word, "/æt/", PronunciationSource.WIKTIONARY)),
        )

        try {
            composeRule.onNodeWithText("Word").performTextInput("cat")
            Espresso.closeSoftKeyboard()
            composeRule.onNodeWithText("Search").performScrollTo().performClick()
            composeRule.onNodeWithText("Searching…").assertExists()
            composeRule.onNodeWithText("Word").performTextReplacement("hat")
            composeRule.onNodeWithText("Searching…").assertDoesNotExist()
            Espresso.closeSoftKeyboard()
            composeRule.onNodeWithText("Search").performScrollTo().performClick()

            composeRule.runOnIdle { checkNotNull(pending.remove("cat")).resume(result("stale result")) }
            composeRule.onNodeWithText("stale result").assertDoesNotExist()
            composeRule.onNodeWithText("Searching…").assertExists()
            composeRule.onNodeWithText("Search").assertIsNotEnabled()

            composeRule.runOnIdle { checkNotNull(pending.remove("hat")).resume(result("current result")) }
            composeRule.onNodeWithText("current result").assertExists()
            composeRule.onNodeWithText("Searching…").assertDoesNotExist()
            composeRule.onNodeWithText("stale result").assertDoesNotExist()
        } finally {
            composeRule.runOnIdle {
                pending.values.toList().forEach { it.resume(DictionarySearchResult(null, emptyList())) }
                pending.clear()
            }
        }
    }

    @Test
    fun searchesAndReturnsToEditor() {
        var searched: Triple<String, String, DictionarySearchMode>? = null
        var returned = false
        var originalSearches = 0
        val search = mutableStateOf<suspend (String, String, DictionarySearchMode, Int) -> DictionarySearchResult>(
            { _, _, _, _ ->
                originalSearches++
                DictionarySearchResult(null, emptyList())
            },
        )
        composeRule.setContent {
            GhostwriterTheme {
                // Keep results below the fold so the test cannot rely on lazy
                // items remaining composed while the keyboard changes size.
                Box(Modifier.width(320.dp).height(360.dp)) {
                    DictionaryScreen(
                        onBack = { returned = true },
                        onOpenDownloads = {},
                        installedLanguages = listOf("en"),
                        search = search.value,
                    )
                }
            }
        }

        composeRule.onNodeWithText("Word").performTextInput("  cat  ")
        composeRule.runOnIdle {
            search.value = { word, language, mode, _ ->
                searched = Triple(word, language, mode)
                DictionarySearchResult(
                    PronunciationResult(listOf("/ˈkæt/"), PronunciationSource.WIKTIONARY),
                    listOf(DictionaryMatch("bat", "/ˈbæt/", PronunciationSource.WIKTIONARY)),
                )
            }
        }
        Espresso.closeSoftKeyboard()
        composeRule.onNodeWithText("Search").performScrollTo().performClick()
        for (text in listOf("Pronunciation", "IPA: /ˈkæt/", "Matches (1)", "bat")) {
            composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text))
            composeRule.onNodeWithText(text).assertIsDisplayed()
        }
        composeRule.runOnIdle {
            assertEquals(0, originalSearches)
            assertEquals(Triple("cat", "en", DictionarySearchMode.RHYME), searched)
        }
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.runOnIdle { assertTrue(returned) }
    }

    @Test
    fun movesBetweenResultPages() {
        val requestedPages = mutableListOf<Int>()
        composeRule.setContent {
            GhostwriterTheme {
                DictionaryScreen(
                    onBack = {},
                    onOpenDownloads = {},
                    installedLanguages = listOf("en"),
                    search = { _, _, _, page ->
                        requestedPages += page
                        DictionarySearchResult(
                            null,
                            if (page == 0) (0 until 60).map {
                                DictionaryMatch("entry-$it", "/æt/", PronunciationSource.WIKTIONARY)
                            } else listOf(DictionaryMatch("entry-60", "/æt/", PronunciationSource.WIKTIONARY)),
                            hasNext = page == 0,
                        )
                    },
                )
            }
        }

        composeRule.onNodeWithText("Word").performTextInput("cat")
        composeRule.onNodeWithText("Search").performClick()
        composeRule.onNodeWithText("Page 1").assertExists()
        composeRule.onNodeWithText("Next").performClick()
        composeRule.onNodeWithText("Page 2").assertExists()
        composeRule.onNodeWithText("entry-60").assertExists()
        composeRule.onNodeWithText("Next").assertIsNotEnabled()
        composeRule.onNodeWithText("Previous").performClick()
        composeRule.onNodeWithText("Page 1").assertExists()
        composeRule.runOnIdle { assertEquals(listOf(0, 1, 0), requestedPages) }
    }

    @Test
    fun noInstalledDictionaryOpensDownloads() {
        var openedDownloads = false
        composeRule.setContent {
            GhostwriterTheme {
                DictionaryScreen(
                    onBack = {},
                    onOpenDownloads = { openedDownloads = true },
                    installedLanguages = emptyList(),
                )
            }
        }

        val screen = composeRule.onRoot().fetchSemanticsNode().boundsInRoot
        val title = composeRule.onNodeWithText("Rhyme Search").fetchSemanticsNode().boundsInRoot
        val headline = composeRule.onNodeWithText("No rhyme dictionaries are installed")
            .fetchSemanticsNode().boundsInRoot
        val description = composeRule.onNodeWithText(
            "Download at least one language to search for matching words.",
        ).fetchSemanticsNode().boundsInRoot
        val button = composeRule.onNodeWithText("Download dictionaries").fetchSemanticsNode().boundsInRoot
        val centerX = screen.center.x
        assertTrue(abs(headline.center.x - centerX) < 4f)
        assertTrue(abs(description.center.x - centerX) < 4f)
        assertTrue(abs(button.center.x - centerX) < 4f)
        val contentCenterY = (title.bottom + screen.bottom) / 2f
        val emptyStateCenterY = (headline.top + button.bottom) / 2f
        assertTrue(abs(emptyStateCenterY - contentCenterY) < screen.height * 0.06f)
        composeRule.onNodeWithText("Search").assertDoesNotExist()
        composeRule.onNodeWithText("Download dictionaries").performClick()
        composeRule.runOnIdle { assertTrue(openedDownloads) }
    }

    @Test
    fun onlyInstalledLanguageAppearsInMenu() {
        composeRule.setContent {
            GhostwriterTheme {
                DictionaryScreen(
                    onBack = {},
                    onOpenDownloads = {},
                    installedLanguages = listOf("de"),
                )
            }
        }

        composeRule.onNodeWithText("Language: German").performClick()
        composeRule.onNodeWithText("German").assertExists()
        composeRule.onNodeWithText("English").assertDoesNotExist()
        composeRule.onNodeWithText("Turkish").assertDoesNotExist()
        composeRule.onNodeWithText("German").performClick()
        composeRule.onNodeWithText("Mode: Rhyme").performClick()
        composeRule.onNodeWithText("Assonance").performClick()
        composeRule.onNodeWithText("Mode: Assonance").assertExists()
    }
}
