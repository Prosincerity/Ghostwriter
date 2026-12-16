package com.prosincerity.ghostwriter.dictionary.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import com.prosincerity.ghostwriter.dictionary.data.DictionaryInstaller
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun rememberDictionaryInstaller(): DictionaryInstaller? {
    val context = LocalContext.current
    return produceState<DictionaryInstaller?>(null, context) {
        // Construction reads both the bundled release and the cached manifest.
        value = withContext(Dispatchers.IO) { DictionaryInstaller(context) }
    }.value
}
