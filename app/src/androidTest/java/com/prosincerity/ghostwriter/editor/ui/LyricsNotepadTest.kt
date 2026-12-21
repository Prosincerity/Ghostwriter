package com.prosincerity.ghostwriter.editor.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.prosincerity.ghostwriter.typography.LyricFontFamily
import com.prosincerity.ghostwriter.typography.LyricTextAlignment
import com.prosincerity.ghostwriter.typography.LyricTextSettings
import com.prosincerity.ghostwriter.core.ui.theme.GhostwriterTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LyricsNotepadTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun typingUpdatesTheNotepadWithoutRecomposingItsParent() {
        var lyrics by mutableStateOf("First")
        var compositions = 0
        composeRule.setContent {
            GhostwriterTheme {
                SideEffect { compositions++ }
                LyricsNotepad(lyrics = { lyrics }, onLyricsChange = { lyrics = it })
            }
        }
        val before = composeRule.runOnIdle { compositions }
        composeRule.onNodeWithText("First").performTextReplacement("Second")
        composeRule.onNodeWithText("Second").assertExists()
        composeRule.runOnIdle { assertEquals(before, compositions) }
    }

    @Test
    fun notepad_typographyChangesPreserveLyricsAndEditingUpdatesHoistedState() {
        var lyrics by mutableStateOf("")
        var owner = "first"
        var useDefaults by mutableStateOf(true)
        var settings by mutableStateOf(
            LyricTextSettings(LyricFontFamily.SERIF, 20, 1.75f, 0.5f, LyricTextAlignment.CENTER),
        )
        var onLyricsChange by mutableStateOf<(String) -> Unit>({
            lyrics = it
            owner = "first"
        })
        composeRule.setContent {
            GhostwriterTheme {
                if (useDefaults) {
                    LyricsNotepad(lyrics = { lyrics }, onLyricsChange = onLyricsChange)
                } else {
                    LyricsNotepad(
                        lyrics = { lyrics },
                        onLyricsChange = onLyricsChange,
                        modifier = Modifier.fillMaxWidth(),
                        textSettings = settings,
                    )
                }
            }
        }

        // An empty notepad shows the writing prompt.
        composeRule.onNodeWithText("Start writing...").assertExists()
        composeRule.runOnIdle { lyrics = "First line\nSecond line" }
        val defaults = textLayout().layoutInput.style
        assertEquals(FontFamily.Monospace, defaults.fontFamily)
        assertEquals(16.sp, defaults.fontSize)
        assertEquals(1.5.em, defaults.lineHeight)
        assertEquals(0.sp, defaults.letterSpacing)
        assertEquals(TextAlign.Start, defaults.textAlign)

        composeRule.runOnIdle { useDefaults = false }
        val initial = textLayout().layoutInput.style
        assertEquals(FontFamily.Serif, initial.fontFamily)
        assertEquals(20.sp, initial.fontSize)
        assertEquals(1.75.em, initial.lineHeight)
        assertEquals(0.5.sp, initial.letterSpacing)
        assertEquals(TextAlign.Center, initial.textAlign)

        composeRule.runOnIdle {
            settings = settings.copy(fontFamily = LyricFontFamily.MONOSPACE, alignment = LyricTextAlignment.RIGHT)
        }
        val changed = textLayout().layoutInput.style
        assertEquals(FontFamily.Monospace, changed.fontFamily)
        assertEquals(TextAlign.Right, changed.textAlign)
        composeRule.runOnIdle { onLyricsChange = { lyrics = it; owner = "second" } }
        composeRule.onNodeWithText("First line\nSecond line").assertExists()

        composeRule.onNodeWithText("First line\nSecond line").performTextReplacement("Updated line")
        composeRule.onNodeWithText("First line\nSecond line").assertDoesNotExist()
        composeRule.onNodeWithText("Updated line").assertExists()
        composeRule.runOnIdle {
            assertEquals("Updated line", lyrics)
            assertEquals("second", owner)
        }
    }

    @Test
    fun notepad_followsFontScalingAndKeepsLineHeightProportional() {
        var fontScale by mutableStateOf(1f)
        composeRule.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
                GhostwriterTheme {
                    LyricsNotepad(
                        lyrics = { "One\nTwo" },
                        onLyricsChange = {},
                        modifier = Modifier.fillMaxWidth(),
                        textSettings = LyricTextSettings(fontSizeSp = 20, lineHeightMultiplier = 2f),
                    )
                }
            }
        }
        val normal = textLayout()
        composeRule.runOnIdle { fontScale = 2f }
        val scaled = textLayout()
        assertEquals(2, scaled.lineCount)
        assertTrue("Increasing font scale should increase text height", scaled.size.height > normal.size.height)
        val normalFontSizePx = with(normal.layoutInput.density) { normal.layoutInput.style.fontSize.toPx() }
        val scaledFontSizePx = with(scaled.layoutInput.density) { scaled.layoutInput.style.fontSize.toPx() }
        val normalBaselineGap = normal.getLineBaseline(1) - normal.getLineBaseline(0)
        val scaledBaselineGap = scaled.getLineBaseline(1) - scaled.getLineBaseline(0)
        // Compare relative line height with the converted font size, including nonlinear scaling.
        assertEquals("Normal line spacing", normalFontSizePx * 2f, normalBaselineGap, 2f)
        assertEquals("Scaled line spacing", scaledFontSizePx * 2f, scaledBaselineGap, 2f)
        assertEquals(20.sp, scaled.layoutInput.style.fontSize)
        composeRule.onNodeWithText("One\nTwo").assertExists()
    }

    @Test
    fun justifiedNotepad_keepsWrappedWordsInsideTheFieldWithTightAndWideSpacing() {
        val lyrics = "Find the rhythm in the words and let the next line carry the beat. ".repeat(6) +
            "\nA final line"
        var settings by mutableStateOf(
            LyricTextSettings(fontSizeSp = 20, letterSpacingSp = -2f, alignment = LyricTextAlignment.JUSTIFY),
        )
        var fontScale by mutableStateOf(1f)
        composeRule.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
                GhostwriterTheme {
                    LyricsNotepad(
                        lyrics = { lyrics },
                        onLyricsChange = {},
                        modifier = Modifier.width(220.dp),
                        textSettings = settings,
                    )
                }
            }
        }

        for (scale in listOf(1f, 2f)) {
            for (spacing in listOf(-2f, 0f, 5f)) {
                composeRule.runOnIdle {
                    fontScale = scale
                    settings = settings.copy(letterSpacingSp = spacing)
                }
                val layout = textLayout()
                assertEquals(TextAlign.Justify, layout.layoutInput.style.textAlign)
                assertEquals(0.sp, layout.layoutInput.style.letterSpacing)
                assertTrue("Fixture must wrap", layout.lineCount > 2)
                for (offset in lyrics.indices.filter { !lyrics[it].isWhitespace() }) {
                    val bounds = layout.getBoundingBox(offset)
                    assertTrue("Character $offset overflows left: $bounds", bounds.left >= -1f)
                    assertTrue(
                        "Character $offset overflows right: $bounds (width ${layout.size.width})",
                        bounds.right <= layout.size.width + 1f,
                    )
                }
            }
        }

        composeRule.runOnIdle { settings = settings.copy(alignment = LyricTextAlignment.START, letterSpacingSp = -2f) }
        assertEquals((-2).sp, textLayout().layoutInput.style.letterSpacing)
        composeRule.onNodeWithText(lyrics).assertExists()
    }

    private fun textLayout(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        composeRule.onNode(hasSetTextAction()).performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
            assertTrue(it(results))
        }
        return results.single()
    }
}
