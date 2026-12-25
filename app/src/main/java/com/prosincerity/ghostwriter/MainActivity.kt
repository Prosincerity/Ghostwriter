package com.prosincerity.ghostwriter

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.core.net.toUri
import com.prosincerity.ghostwriter.projects.data.PersistentLyricsStorage
import com.prosincerity.ghostwriter.projects.data.Reconciliation
import com.prosincerity.ghostwriter.settings.Settings
import com.prosincerity.ghostwriter.projects.data.ProjectStorage
import com.prosincerity.ghostwriter.projects.data.ProjectSummary
import com.prosincerity.ghostwriter.player.playback.BeatPlaybackService
import com.prosincerity.ghostwriter.about.AboutScreen
import com.prosincerity.ghostwriter.dictionary.ui.DictionaryDownloadsScreen
import com.prosincerity.ghostwriter.dictionary.ui.DictionaryScreen
import com.prosincerity.ghostwriter.editor.ui.EditorScreen
import com.prosincerity.ghostwriter.editor.data.EditorSaveQueue
import com.prosincerity.ghostwriter.projects.ui.HomeScreen
import com.prosincerity.ghostwriter.settings.SettingsScreen
import com.prosincerity.ghostwriter.core.ui.theme.GhostwriterTheme
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Rotation is handled in place. Recreating the activity resets navigation to Home. */
private sealed class Screen {
    data object Home : Screen()
    data class Editor(val projectId: String) : Screen()
    data class Settings(val returnTo: Screen) : Screen()
    data class About(val returnTo: Settings) : Screen()
    data class DictionaryDownloads(val returnTo: Screen) : Screen()
    data class Dictionary(val projectId: String) : Screen()
}

// Picking the same URI again is a new request, including after a failed connection.
private class FolderSelection(val uri: Uri)

class MainActivity : ComponentActivity() {
    internal var externalIntentLauncher: (Intent) -> Unit = ::startActivity

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            GhostwriterTheme {
                GhostwriterApp(
                    onOpenExternalLink = { context, url ->
                        openExternalLink(context, url, externalIntentLauncher)
                    },
                )
            }
        }
    }
}

@Composable
private fun GhostwriterApp(
    onOpenExternalLink: (Context, String) -> Boolean,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
    var projects by remember { mutableStateOf(emptyList<String>()) }
    var projectSummaries by remember { mutableStateOf(emptyMap<String, ProjectSummary>()) }
    var storageReady by remember { mutableStateOf(false) }
    var storageLoading by remember { mutableStateOf(true) }
    var storageError by remember { mutableStateOf<String?>(null) }
    var deletingProjects by remember { mutableStateOf(emptySet<String>()) }
    val versionName by produceState("Unknown", context) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName
            }.getOrNull().orEmpty().ifBlank { "Unknown" }
        }
    }

    var skippedProjects by remember { mutableStateOf(emptySet<String>()) }

    suspend fun refreshProjects(result: Reconciliation? = null) {
        if (result != null) skippedProjects = result.unavailable
        val (ids, summaries) = withContext(Dispatchers.IO) {
            val root = ProjectStorage.rootDir(context)
            val ids = ProjectStorage.currentProjectIds(root) - skippedProjects
            ids to ids.associateWith { ProjectSummary.fromDirectory(File(root, it)) }
        }
        if (result != null) {
            storageError = buildList {
                if (result.unavailable.isNotEmpty()) {
                    add("Couldn't load: ${result.unavailable.joinToString(limit = 3)}.")
                }
                if (result.backups.failed.isNotEmpty()) {
                    val titles = result.backups.failed.joinToString(limit = 3) { summaries[it]?.title ?: it }
                    add("Not backed up: $titles. Local drafts kept. Reconnect before uninstalling.")
                }
            }.joinToString(" ").ifEmpty { null }
        }
        projectSummaries = summaries
        projects = ids
    }

    var selection by remember { mutableStateOf<FolderSelection?>(null) }

    // Only the latest request may publish Home state. A picker result supersedes startup.
    val request = selection
    LaunchedEffect(context, request) {
        val selected = request?.uri
        try {
            val result = withContext(Dispatchers.IO) {
                if (selected == null) PersistentLyricsStorage.reconcileSelected(context)
                else PersistentLyricsStorage.connect(context, selected)
            }
            refreshProjects(result ?: withContext(Dispatchers.IO) {
                Reconciliation(ProjectStorage.migrateLegacyProjects(ProjectStorage.rootDir(context)))
            })
            storageReady = result != null
        } catch (failure: Exception) {
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            val active = withContext(Dispatchers.IO) { Settings.getPersistentLyricsFolder(context) }
            if (selected != null && selected.toString() != active) {
                // The picker failed before changing the destination. The old connection is intact.
                storageError = "Couldn't save to this folder. Choose a writable folder on your device. Local drafts have been kept."
            } else {
                storageReady = false
                storageError = "Couldn't access your lyric folder. Select it again to reconnect. Local drafts have been kept."
                try {
                    refreshProjects()
                } catch (_: java.io.IOException) {
                    // Local storage is also unavailable. Keep existing rows disabled.
                }
            }
        } finally {
            if (selection === request) storageLoading = false
        }
    }

    // Home can read the previous edit time while the queued exit save is pending.
    LaunchedEffect(screen) {
        // Initial loading and folder connection already refresh after reconciliation.
        if (screen == Screen.Home && storageReady && !storageLoading) refreshProjects()
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            storageLoading = true
            storageError = null
            screen = Screen.Home
            selection = FolderSelection(uri)
        }
    }
    val chooseFolder = {
        val initial = Settings.getPersistentLyricsFolder(context)?.let(Uri::parse)
            ?: DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Documents")
        folderPicker.launch(initial)
    }
    val persistLyrics = remember(context) {
        { project: File, count: Int -> PersistentLyricsStorage.save(context, project, count) }
    }
    val storageFailure = {
        storageReady = false
        storageError = "The lyric folder couldn't be updated. Reconnect it before uninstalling. Local drafts have been kept."
    }

    when (val current = screen) {
        is Screen.Home -> HomeScreen(
            existingProjects = projects,
            projectSummaries = projectSummaries,
            projectTitles = remember(projectSummaries) { projectSummaries.mapValues { it.value.title } },
            onChooseLyricsFolder = chooseFolder,
            lyricsFolderReady = storageReady,
            storageLoading = storageLoading,
            storageError = storageError,
            deletingProjects = deletingProjects,
            onCreateProject = { title ->
                coroutineScope.launch {
                    runCatching {
                        val directory = withContext(Dispatchers.IO) {
                            val root = ProjectStorage.rootDir(context)
                            val existing = projects.firstOrNull {
                                ProjectStorage.loadMetadata(File(root, it), it)
                                    .title.equals(title, ignoreCase = true)
                            }
                            if (existing != null) File(root, existing)
                            else ProjectStorage.createProjectDirectory(root, title)
                        }
                        val saved = withContext(Dispatchers.IO) {
                            PersistentLyricsStorage.save(context, directory, Settings.getAutosaveCount(context))
                        }
                        refreshProjects()
                        if (saved) screen = Screen.Editor(directory.name) else storageFailure()
                    }.onFailure { failure ->
                        if (failure is kotlinx.coroutines.CancellationException) throw failure
                        withContext(Dispatchers.Main.immediate) {
                            Toast.makeText(context, "Couldn't create project", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            },
            onOpenProject = { title -> if (title !in deletingProjects) screen = Screen.Editor(title) },
            onDeleteProject = { title ->
                if (title !in deletingProjects) {
                    deletingProjects = deletingProjects + title
                    BeatPlaybackService.forgetProject(context, title)
                    coroutineScope.launch {
                        try {
                            val deleted = withContext(Dispatchers.IO) {
                                EditorSaveQueue.process.awaitPending(File(ProjectStorage.rootDir(context), title))
                                PersistentLyricsStorage.delete(context, title) && ProjectStorage.deleteProject(context, title)
                            }
                            if (deleted) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                refreshProjects()
                            } else {
                                withContext(Dispatchers.Main.immediate) {
                                    Toast.makeText(context, "Couldn't delete ${projectSummaries[title]?.title ?: "project"}", Toast.LENGTH_SHORT).show()
                                }
                            }
                        } finally {
                            deletingProjects = deletingProjects - title
                        }
                    }
                }
            },
            onRenameProject = { currentTitle, renamedTitle ->
                BeatPlaybackService.forgetProject(context, currentTitle)
                coroutineScope.launch {
                    val renamed = withContext(Dispatchers.IO) {
                        val project = File(ProjectStorage.rootDir(context), currentTitle)
                        EditorSaveQueue.process.submit(project, lyrics = null) {
                            try {
                                ProjectStorage.renameProject(context, currentTitle, renamedTitle)
                            } catch (_: java.io.IOException) {
                                null
                            }
                        }.await()
                    }
                    if (renamed != null) {
                        val saved = withContext(Dispatchers.IO) {
                            PersistentLyricsStorage.save(context, File(ProjectStorage.rootDir(context), renamed),
                                Settings.getAutosaveCount(context))
                        }
                        refreshProjects()
                        if (!saved) storageFailure()
                    } else {
                        withContext(Dispatchers.Main.immediate) {
                            Toast.makeText(context, "Couldn't rename ${projectSummaries[currentTitle]?.title ?: "project"}", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            },
            onOpenSettings = { screen = Screen.Settings(returnTo = Screen.Home) },
        )

        is Screen.Editor -> EditorScreen(
            projectTitle = projectSummaries[current.projectId]?.title ?: current.projectId,
            projectId = current.projectId,
            persistLyrics = persistLyrics,
            onStorageFailure = storageFailure,
            onBack = {
                screen = Screen.Home
            },
            onOpenSettings = { screen = Screen.Settings(returnTo = Screen.Editor(current.projectId)) },
            onOpenDictionary = { screen = Screen.Dictionary(current.projectId) },
        )

        is Screen.Dictionary -> DictionaryScreen(
            onBack = { screen = Screen.Editor(current.projectId) },
            onOpenDownloads = { screen = Screen.DictionaryDownloads(returnTo = current) },
        )

        is Screen.Settings -> SettingsScreen(
            onBack = { screen = current.returnTo },
            onOpenAbout = { screen = Screen.About(returnTo = current) },
            onOpenDictionaryDownloads = { screen = Screen.DictionaryDownloads(returnTo = current) },
            onChooseLyricsFolder = chooseFolder,
        )

        is Screen.DictionaryDownloads -> DictionaryDownloadsScreen(
            onBack = { screen = current.returnTo },
        )

        is Screen.About -> AboutScreen(
            versionName = versionName,
            onBack = { screen = current.returnTo },
            onOpenLink = { url ->
                val _ = onOpenExternalLink(context, url)
            },
        )
    }
}

internal fun openExternalLink(
    context: Context,
    url: String,
    launchIntent: (Intent) -> Unit = context::startActivity,
): Boolean = runCatching {
    launchIntent(Intent(Intent.ACTION_VIEW, url.toUri()))
}.fold(
    onSuccess = { true },
    onFailure = {
        Toast.makeText(context, "No app can open this link", Toast.LENGTH_SHORT).show()
        false
    },
)
