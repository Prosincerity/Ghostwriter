package com.prosincerity.ghostwriter.dictionary.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.prosincerity.ghostwriter.dictionary.data.DictionarySearch
import com.prosincerity.ghostwriter.dictionary.data.DictionarySearchMode
import com.prosincerity.ghostwriter.dictionary.data.DictionarySearchResult
import com.prosincerity.ghostwriter.dictionary.data.DoubleRhymeQuality
import com.prosincerity.ghostwriter.dictionary.data.PronunciationSource
import com.prosincerity.ghostwriter.dictionary.domain.DictionarySearchSession
import com.prosincerity.ghostwriter.core.ui.theme.GhostButtonShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DictionaryScreen(
    onBack: () -> Unit,
    onOpenDownloads: () -> Unit,
    search: (suspend (String, String, DictionarySearchMode, Int) -> DictionarySearchResult)? = null,
    installedLanguages: List<String>? = null,
) {
    BackHandler(onBack = onBack)
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val installer = rememberDictionaryInstaller()
    val searchAction = search ?: remember(installer) { installer?.let { DictionarySearch(it)::search } }
    val discoveredLanguages by produceState<List<String>?>(null, installer, installedLanguages) {
        value = installedLanguages ?: installer?.let { withContext(Dispatchers.IO) { it.availableLanguages() } }
    }
    val checkingDictionaries = installedLanguages == null && discoveredLanguages == null
    val availableLanguages = installedLanguages ?: discoveredLanguages.orEmpty()
    val scope = rememberCoroutineScope()
    var word by rememberSaveable { mutableStateOf("") }
    var selectedLanguage by rememberSaveable { mutableStateOf("en") }
    val language = selectedLanguage.takeIf { it in availableLanguages } ?: availableLanguages.firstOrNull().orEmpty()
    var modeName by rememberSaveable { mutableStateOf(DictionarySearchMode.RHYME.name) }
    val mode = DictionarySearchMode.valueOf(modeName).takeUnless {
        it == DictionarySearchMode.DOUBLE_RHYME && language != "de"
    } ?: DictionarySearchMode.RHYME
    var languageMenu by remember { mutableStateOf(false) }
    var modeMenu by remember { mutableStateOf(false) }
    val searchSession = remember(scope) { DictionarySearchSession(scope) }
    val searchState by searchSession.state.collectAsState()
    val result = searchState.result
    val sections = remember(result, mode) {
        if (mode == DictionarySearchMode.DOUBLE_RHYME && result != null && result.inputHint == null) {
            val (loose, clean) = result.matches.partition { it.doubleRhymeQuality == DoubleRhymeQuality.LOOSE }
            listOf("Clean double rhymes" to clean, "Loose double rhymes (vowel matches)" to loose)
        } else if (mode == DictionarySearchMode.RHYME && result != null && result.endingMatches > 0) {
            val full = result.matches.size - result.endingMatches
            buildList {
                if (full > 0) add("Full rhymes" to result.matches.take(full))
                add("Ending matches" to result.matches.drop(full))
            }
        } else listOf(null to result?.matches.orEmpty())
    }
    val page = searchState.page
    val loading = searchState.loading
    val error = searchState.error

    fun submit(requestedPage: Int = 0) {
        val input = word.trim()
        if (searchAction == null || input.isEmpty() || language !in availableLanguages) return
        keyboard?.hide()
        focusManager.clearFocus()
        searchSession.submit(requestedPage) {
            searchAction(input, language, mode, requestedPage)
        }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Rhyme Search") },
            navigationIcon = {
                IconButton(shape = GhostButtonShape, onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            },
        )
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding().padding(horizontal = 16.dp)) {
            if (checkingDictionaries) {
                Text("Checking installed dictionaries…")
            } else if (availableLanguages.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text("No rhyme dictionaries are installed", textAlign = TextAlign.Center)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Download at least one language to search for matching words.",
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(shape = GhostButtonShape, onClick = onOpenDownloads) { Text("Download dictionaries") }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        Text(
                            "Search options",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(bottom = 12.dp),
                        )
                        Surface(
                            modifier = Modifier.fillMaxWidth().testTag("Dictionary search options"),
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                OutlinedTextField(
                                    value = word,
                                    onValueChange = {
                                        word = it
                                        searchSession.reset()
                                    },
                                    label = { Text(if (mode == DictionarySearchMode.DOUBLE_RHYME) "Compound or two words" else "Word") },
                                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                                    shape = MaterialTheme.shapes.medium,
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                        focusedBorderColor = MaterialTheme.colorScheme.secondary,
                                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                                    ),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(onSearch = { if (!searchState.loading) submit() }),
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(Modifier.weight(1f)) {
                                        OutlinedButton(
                                            shape = GhostButtonShape,
                                            onClick = { languageMenu = true },
                                            modifier = Modifier.fillMaxWidth(),
                                            contentPadding = PaddingValues(horizontal = 8.dp),
                                        ) {
                                            Text(
                                                "Language: ${dictionaryLanguageLabel(language)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        DropdownMenu(expanded = languageMenu, onDismissRequest = { languageMenu = false }) {
                                            availableLanguages.forEach { code ->
                                                DropdownMenuItem(
                                                    text = { Text(dictionaryLanguageLabel(code)) },
                                                    onClick = {
                                                        selectedLanguage = code
                                                        languageMenu = false
                                                        searchSession.reset()
                                                    },
                                                )
                                            }
                                        }
                                    }
                                    Box(Modifier.weight(1f)) {
                                        OutlinedButton(
                                            shape = GhostButtonShape,
                                            onClick = { modeMenu = true },
                                            modifier = Modifier.fillMaxWidth(),
                                            contentPadding = PaddingValues(horizontal = 8.dp),
                                        ) {
                                            Text(
                                                "Mode: ${modeLabel(mode)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        DropdownMenu(expanded = modeMenu, onDismissRequest = { modeMenu = false }) {
                                            DictionarySearchMode.entries.filter {
                                                it != DictionarySearchMode.DOUBLE_RHYME || language == "de"
                                            }.forEach { option ->
                                                DropdownMenuItem(
                                                    text = { Text(modeLabel(option)) },
                                                    onClick = {
                                                        modeName = option.name
                                                        modeMenu = false
                                                        searchSession.reset()
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                                Button(shape = GhostButtonShape, onClick = { submit() }, enabled = word.isNotBlank() && !loading) { Text("Search") }
                                if (mode == DictionarySearchMode.DOUBLE_RHYME) {
                                    Text("Enter a compound or two words. Clean double rhymes appear above loose vowel matches. Each component appears once.",
                                        style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                    if (loading) {
                        item { Text("Searching…", style = MaterialTheme.typography.bodyMedium) }
                    }
                    error?.let { message ->
                        item { Text(message, color = MaterialTheme.colorScheme.error) }
                    }
                    result?.let { found ->
                        if (found.pronunciation != null || found.inputHint == null) item {
                            Text(
                                "Pronunciation",
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(top = 12.dp, bottom = 12.dp),
                            )
                            Surface(
                                shape = MaterialTheme.shapes.large,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                            ) {
                                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                                    val pronunciation = found.pronunciation
                                    if (pronunciation == null) {
                                        Text("No IPA found for this word", style = MaterialTheme.typography.bodyMedium)
                                    } else {
                                        val sources = pronunciation.variants.groupBy { it.source }
                                        val bySource = sources.mapValues { (_, rows) -> rows.map { it.ipa }.distinct() }
                                            .ifEmpty { mapOf(pronunciation.source to pronunciation.ipa) }
                                        for ((source, variants) in bySource) {
                                            Text("IPA: ${variants.joinToString(", ")}", style = MaterialTheme.typography.bodyMedium)
                                            Text(
                                                "Source: ${sourceLabel(source)}", style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(top = 4.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        found.inputHint?.let { hint ->
                            item { Text(hint, style = MaterialTheme.typography.bodyMedium) }
                        }
                        if (found.inputHint == null && found.endingMatches == 0 && mode != DictionarySearchMode.DOUBLE_RHYME) item {
                            Text(
                                "Matches (${found.matches.size})",
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(top = 12.dp),
                            )
                        }
                        if (found.matches.isEmpty() && found.inputHint == null) {
                            item {
                                Text(
                                    "No matches in installed dictionaries",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    for ((title, rows) in sections) {
                        if (title != null) item {
                            Text("$title (${rows.size})", style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(top = 12.dp))
                            if (rows.isEmpty()) Text("No matches on this page", style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        items(rows) { match ->
                            Surface(
                                shape = MaterialTheme.shapes.large,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                            ) {
                                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                                    Text(match.word, style = MaterialTheme.typography.titleMedium)
                                    if (match.components.isNotEmpty() && !match.word.contains(" + ")) {
                                        Text(match.components.joinToString(" + "), style = MaterialTheme.typography.bodyMedium)
                                    }
                                    Text(
                                        match.ipa, style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(top = 4.dp),
                                    )
                                    Text(
                                        sourceLabel(match.source), style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
                result?.let { found ->
                    if (page > 0 || found.hasNext) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(shape = GhostButtonShape, onClick = { submit(searchState.page - 1) }, enabled = page > 0) { Text("Previous") }
                            Text("Page ${page + 1}")
                            TextButton(shape = GhostButtonShape, onClick = { submit(searchState.page + 1) }, enabled = found.hasNext) { Text("Next") }
                        }
                    }
                }
            }
        }
    }
}

private fun modeLabel(mode: DictionarySearchMode): String = when (mode) {
    DictionarySearchMode.RHYME -> "Rhyme"
    DictionarySearchMode.WORD_PREFIX -> "Word prefix"
    DictionarySearchMode.WORD_SUFFIX -> "Word suffix"
    DictionarySearchMode.ASSONANCE -> "Assonance"
    DictionarySearchMode.DOUBLE_RHYME -> "Double rhyme"
}

private fun sourceLabel(source: PronunciationSource): String = when (source) {
    PronunciationSource.WIKTIONARY -> "Wiktionary"
    PronunciationSource.ESPEAK_DATABASE -> "eSpeak dictionary"
    PronunciationSource.ESPEAK_GENERATED -> "Generated offline by eSpeak"
}
