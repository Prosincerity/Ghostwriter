package com.prosincerity.ghostwriter.editor.ui

import com.prosincerity.ghostwriter.typography.ui.toTextStyle

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardCapitalization
import com.prosincerity.ghostwriter.typography.LyricTextSettings

/**
 * The state-hoisted lyrics editing surface.
 *
 * Keeping the notepad layout here leaves [EditorScreen][com.prosincerity.ghostwriter.editor.ui.EditorScreen]
 * responsible for persistence and screen-level behavior while this component can later arrange optional
 * syllable and bar-count gutters around the text field.
 */
@Composable
internal fun LyricsNotepad(
    lyrics: String,
    onLyricsChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    textSettings: LyricTextSettings = LyricTextSettings(),
) {
    val baseStyle = MaterialTheme.typography.bodyLarge
    val textStyle = remember(textSettings, baseStyle) { textSettings.toTextStyle(baseStyle) }
    TextField(
        value = lyrics,
        onValueChange = onLyricsChange,
        modifier = modifier,
        placeholder = {
            Text("Start writing...", style = textStyle, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth())
        },
        textStyle = textStyle,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.background,
            unfocusedContainerColor = MaterialTheme.colorScheme.background,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
    )
}
