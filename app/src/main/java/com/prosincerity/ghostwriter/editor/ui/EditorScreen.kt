package com.prosincerity.ghostwriter.editor.ui

import com.prosincerity.ghostwriter.projects.ui.ProjectInfoDialog

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.prosincerity.ghostwriter.R
import com.prosincerity.ghostwriter.editor.data.EditorLyricsSession
import com.prosincerity.ghostwriter.editor.data.EditorSaveQueue
import com.prosincerity.ghostwriter.editor.data.importProjectBeat
import com.prosincerity.ghostwriter.projects.data.ProjectMetadata
import com.prosincerity.ghostwriter.projects.data.ProjectStorage
import com.prosincerity.ghostwriter.typography.LyricTextSettings
import com.prosincerity.ghostwriter.typography.SystemFontCatalog
import com.prosincerity.ghostwriter.typography.SystemFontFile
import com.prosincerity.ghostwriter.waveform.domain.WaveformMarker
import com.prosincerity.ghostwriter.waveform.domain.MarkerLoopRole
import com.prosincerity.ghostwriter.waveform.domain.moveMarker
import com.prosincerity.ghostwriter.settings.Settings as AppSettings
import com.prosincerity.ghostwriter.waveform.data.WaveformExtractor
import com.prosincerity.ghostwriter.waveform.domain.WaveformPreparationState
import com.prosincerity.ghostwriter.waveform.domain.prepareWaveform
import com.prosincerity.ghostwriter.player.ui.rememberBeatPlayback
import com.prosincerity.ghostwriter.player.ui.BeatPlayerPanel
import com.prosincerity.ghostwriter.editor.ui.LongBeatWarningDialog
import com.prosincerity.ghostwriter.editor.ui.LyricsNotepad
import com.prosincerity.ghostwriter.editor.ui.ReassignBeatDialog
import com.prosincerity.ghostwriter.core.ui.theme.GhostButtonShape
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Manual, periodic and lifecycle saves begin only after a draft loads.
 * Activity stop queues an autosave. Disposal queues the final write, which can outlive the editor.
 */
@Composable
fun EditorScreen(
    projectTitle: String,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDictionary: () -> Unit = {},
    projectId: String = projectTitle,
    persistLyrics: (File, Int) -> Boolean = { _, _ -> true },
    onStorageFailure: () -> Unit = {},
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val draft = rememberSaveable(projectId) { mutableStateOf<String?>(null) }
    var project by remember(projectId) { mutableStateOf<EditorProject?>(null) }
    LaunchedEffect(projectId) {
        try {
            val restored = draft.value
            val (files, lyrics) = withContext(Dispatchers.IO) {
                val directory = ProjectStorage.projectDir(context, projectId)
                val lyrics = restored ?: EditorSaveQueue.process.pendingLyrics(directory)
                    ?: ProjectStorage.loadLatest(directory)
                EditorSaveQueue.process.awaitMetadata(directory)
                val metadata = ProjectStorage.loadMetadata(directory, projectTitle)
                val textSettings = AppSettings.getLyricTextSettings(context)
                // Populate the single-face cache before the notepad requests its text style.
                (textSettings.fontFamily as? SystemFontFile)?.let(SystemFontCatalog::typeface)
                EditorProject(
                    directory, metadata, ProjectStorage.getProjectBeatFile(directory, metadata),
                    ProjectStorage.waveformCacheDirectory(context, directory),
                    textSettings, AppSettings.getAutosaveIntervalSeconds(context), AppSettings.getAutosaveCount(context),
                ) to lyrics
            }
            draft.value = lyrics
            project = files
        } catch (_: IOException) {
            onStorageFailure()
            Toast.makeText(context, "Couldn't read this project's lyrics. Existing files have been kept.", Toast.LENGTH_LONG).show()
            onBack()
        }
    }

    // Install save observers only after a readable draft is available.
    LoadedEditor(
        project = project ?: return,
        projectId = projectId,
        draft = draft,
        onBack = onBack,
        onOpenSettings = onOpenSettings,
        onOpenDictionary = onOpenDictionary,
        persistLyrics = persistLyrics,
        onStorageFailure = onStorageFailure,
    )
}

private class EditorProject(
    val directory: File,
    val metadata: ProjectMetadata,
    val beat: File?,
    val waveformDirectory: File,
    val textSettings: LyricTextSettings,
    val autosaveIntervalSeconds: Int,
    val autosaveCount: Int,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LoadedEditor(
    project: EditorProject,
    projectId: String,
    draft: MutableState<String?>,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDictionary: () -> Unit,
    persistLyrics: (File, Int) -> Boolean,
    onStorageFailure: () -> Unit,
) {
    val context = LocalContext.current
    val projectDir = project.directory
    val projectTitle = project.metadata.title
    val waveformDirectory = project.waveformDirectory
    val playback = rememberBeatPlayback(projectId, projectTitle)
    val haptics = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()
    val lyricsSession = remember(projectDir, projectTitle) { EditorLyricsSession(projectDir, persistLyrics) }

    var keepCount by remember(project) { mutableIntStateOf(project.autosaveCount) }

    var metadata by remember(projectId) {
        mutableStateOf(project.metadata)
    }
    var showInfoDialog by rememberSaveable { mutableStateOf(false) }

    val beatPlayer = playback?.player
    var isBeatReady by remember(projectId) { mutableStateOf(false) }
    var beatFile by remember(projectId) {
        mutableStateOf(project.beat)
    }
    var isImporting by remember(projectId) { mutableStateOf(false) }
    var isReassigningBeat by remember(projectId) { mutableStateOf(false) }
    var waveformAmplitudes by remember(projectId) { mutableStateOf(IntArray(0)) }
    var waveformPreparation by remember(projectId) {
        mutableStateOf<WaveformPreparationState>(WaveformPreparationState.Idle)
    }
    val isWaveformLoading = beatFile != null && (
        waveformPreparation is WaveformPreparationState.Idle ||
            waveformPreparation is WaveformPreparationState.Loading
        )
    var waveformRevision by remember(projectId) { mutableIntStateOf(0) }
    var waveformCancellation by remember(projectId) { mutableStateOf<AtomicBoolean?>(null) }
    var cancellationRequested by remember(projectId) { mutableStateOf(false) }
    var autoPlayWhenBeatReady by remember(projectId) { mutableStateOf(false) }
    var isImportedBeatPreparation by remember(projectId) { mutableStateOf(false) }
    var approvedLongBeatPath by remember(projectId) { mutableStateOf<String?>(null) }
    var showReassignConfirmation by rememberSaveable(projectId) { mutableStateOf(false) }
    var markerPositionToAdd by remember(projectId) { mutableStateOf<Long?>(null) }
    var markerToEdit by remember(projectId) { mutableStateOf<WaveformMarker?>(null) }
    // Read the text state directly: lifecycle callbacks can precede recomposition.
    fun latestLyrics(): String = checkNotNull(draft.value)
    val latestWaveformCancellation = rememberUpdatedState(waveformCancellation)
    fun reportStorageFailure() {
        val report = {
            onStorageFailure()
            Toast.makeText(context, "Couldn't update the lyric folder. Local draft kept; reconnect before uninstalling.", Toast.LENGTH_LONG).show()
        }
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) report()
        else android.os.Handler(android.os.Looper.getMainLooper()).post { report() }
    }

    fun queueSave(content: String, changesMetadata: Boolean = false, save: () -> Boolean) =
        EditorSaveQueue.process.enqueue(projectDir, content, changesMetadata) {
            val saved = runCatching(save).getOrDefault(false)
            if (!saved) reportStorageFailure()
            saved
        }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, lyricsSession) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                val content = latestLyrics()
                val backups = keepCount
                queueSave(content) { lyricsSession.autosave(content, backups) }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val projectMutationRevision = remember(projectId) { AtomicLong(0L) }

    fun persistMetadataUpdate(
        updatedMetadata: ProjectMetadata,
        successMessage: String?,
        failureMessage: String,
        successHaptic: HapticFeedbackType? = null,
    ) {
        // Publish the edit before queuing IO so the next marker change sees the updated list.
        metadata = updatedMetadata
        if (isBeatReady) beatPlayer?.setMarkers(updatedMetadata.markers)
        val revision = projectMutationRevision.incrementAndGet()
        val backups = keepCount
        val saving = queueSave(latestLyrics(), changesMetadata = true) {
            ProjectStorage.saveMetadata(projectDir, updatedMetadata) && persistLyrics(projectDir, backups)
        }
        coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            val saved = saving.await()
            // Compose test scopes can resume off the UI thread after IO.
            withContext(Dispatchers.Main.immediate) {
                if (revision != projectMutationRevision.get()) return@withContext
                if (saved) {
                    successHaptic?.let { haptics.performHapticFeedback(it) }
                    successMessage?.let { message ->
                        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                    }
                } else {
                    val recovered = withContext(Dispatchers.IO) {
                        ProjectStorage.loadMetadata(projectDir, projectTitle)
                    }
                    // A newer edit can arrive while the failed save is being reloaded.
                    if (revision != projectMutationRevision.get()) return@withContext
                    metadata = recovered
                    Toast.makeText(context, failureMessage, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    fun persistMarkers(
        markers: List<WaveformMarker>,
        successMessage: String?,
        failureMessage: String,
        successHaptic: HapticFeedbackType? = null,
    ) {
        val beatPlayer = beatPlayer ?: return
        val valid = beatPlayer.hasValidMarkerLoop(markers)
        if (markers.any { it.loopRole != MarkerLoopRole.NONE } && !valid) {
            Toast.makeText(context, "Loop start must be before loop end", Toast.LENGTH_SHORT).show()
            return
        }
        persistMetadataUpdate(
            updatedMetadata = metadata.copy(markers = markers.map { it.withSampleRate(beatPlayer.sampleRate) }),
            successMessage = successMessage,
            failureMessage = failureMessage,
            successHaptic = successHaptic,
        )
    }

    fun removeBeatFromEditor(
        successHaptic: HapticFeedbackType? = null,
        onRemoved: () -> Unit = {},
    ) {
        isReassigningBeat = true
        val removalRevision = projectMutationRevision.incrementAndGet()
        val backups = keepCount
        val removing = EditorSaveQueue.process.submit(projectDir, latestLyrics()) {
            ProjectStorage.removeBeatAndPersist(projectDir, waveformDirectory) {
                persistLyrics(it, backups)
            }
        }
        coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val updatedMetadata = removing.await()
                val removed = successHaptic != null && withContext(Dispatchers.IO) {
                    updatedMetadata.beatFile == null &&
                        ProjectStorage.getProjectBeatFile(projectDir, updatedMetadata) == null
                }
                withContext(Dispatchers.Main.immediate) {
                    if (removalRevision == projectMutationRevision.get()) {
                        metadata = updatedMetadata
                        beatFile = null
                        approvedLongBeatPath = null
                        if (removed) haptics.performHapticFeedback(successHaptic)
                        onRemoved()
                    }
                }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                withContext(Dispatchers.Main.immediate) {
                    reportStorageFailure()
                    if (removalRevision == projectMutationRevision.get()) {
                        // The retained beat was released before removal. Reload
                        // it so transport controls remain usable after a failure.
                        isImportedBeatPreparation = false
                        waveformRevision++
                    }
                }
            } finally {
                isReassigningBeat = false
            }
        }
    }

    // Load playback before preparing peaks. Cancelling a new import requests beat removal.
    LaunchedEffect(playback, beatFile, waveformRevision) {
        val currentBeat = beatFile
        if (currentBeat == null) {
            waveformAmplitudes = IntArray(0)
            waveformPreparation = WaveformPreparationState.Idle
            isBeatReady = false
            autoPlayWhenBeatReady = false
            isImportedBeatPreparation = false
            return@LaunchedEffect
        }
        if (playback == null || beatPlayer == null) {
            isBeatReady = false
            return@LaunchedEffect
        }

        val removeBeatOnCancellation = isImportedBeatPreparation
        val cancellation = AtomicBoolean(false)
        waveformCancellation = cancellation
        cancellationRequested = false
        waveformPreparation = WaveformPreparationState.Loading
        playback.setBeatTitle(metadata.beatOriginalName ?: currentBeat.nameWithoutExtension)
        try {
            isBeatReady = beatPlayer.ensureLoaded(currentBeat)
            if (cancellation.get()) throw CancellationException()
            if (isBeatReady) beatPlayer.setMarkers(metadata.markers)
            else Toast.makeText(context, "Couldn't play the selected audio file", Toast.LENGTH_SHORT).show()
            // Waveform retries and warning approval must not override a user pause.
            if (isBeatReady && autoPlayWhenBeatReady) beatPlayer.play()
            autoPlayWhenBeatReady = false
            val approvedPath = approvedLongBeatPath
            val result = withContext(Dispatchers.IO) {
                prepareWaveform(
                    file = currentBeat,
                    removeBeatOnCancel = removeBeatOnCancellation,
                    approvedLongBeatPath = approvedPath,
                    loadCached = {
                        ProjectStorage.loadCachedWaveform(
                            waveformDirectory,
                            WaveformExtractor.DEFAULT_TARGET_SAMPLE_COUNT,
                        )
                    },
                    readDurationMs = { WaveformExtractor.durationMs(currentBeat) },
                    extract = {
                        ProjectStorage.loadOrExtractWaveform(
                            projectDir = projectDir,
                            beatFile = currentBeat,
                            shouldCancel = cancellation::get,
                            waveformDirectory = waveformDirectory,
                        )
                    },
                    shouldCancel = cancellation::get,
                )
            }
            // A cancellation can arrive while the result waits to resume on Main.
            if (result !is WaveformPreparationState.AwaitingApproval && cancellation.get()) {
                throw CancellationException()
            }
            waveformPreparation = result
            when (result) {
                is WaveformPreparationState.Ready -> waveformAmplitudes = result.amplitudes
                WaveformPreparationState.Failed -> waveformAmplitudes = IntArray(0)
                else -> return@LaunchedEffect
            }
            isImportedBeatPreparation = false
        } catch (cancellation: CancellationException) {
            if (!cancellationRequested) throw cancellation
            if (beatFile == currentBeat) {
                if (removeBeatOnCancellation) {
                    beatPlayer.release()
                    isBeatReady = false
                    removeBeatFromEditor {
                        waveformRevision++
                        isImportedBeatPreparation = false
                    }
                } else {
                    waveformPreparation = WaveformPreparationState.Cancelled
                }
                waveformAmplitudes = IntArray(0)
                autoPlayWhenBeatReady = false
            }
        } finally {
            if (waveformCancellation === cancellation) {
                waveformCancellation = null
                waveformPreparation = waveformPreparation.finish()
            }
        }
    }

    LaunchedEffect(beatPlayer, metadata.markers, isBeatReady, beatPlayer?.sampleRate) {
        if (isBeatReady && beatPlayer != null) {
            val frameMarkers = metadata.markers.map { it.withSampleRate(beatPlayer.sampleRate) }
            if (frameMarkers != metadata.markers) persistMetadataUpdate(
                metadata.copy(markers = frameMarkers), null, "Couldn't save frame marker positions",
            ) else beatPlayer.setMarkers(metadata.markers)
        }
    }

    val importBeatLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult

        isImporting = true
        val importRevision = projectMutationRevision.incrementAndGet()
        val backups = keepCount
        val importing = EditorSaveQueue.process.submit(projectDir, latestLyrics()) {
            runCatching {
                importProjectBeat(
                    projectDir = projectDir,
                    projectTitle = projectTitle,
                    originalName = displayNameFor(context, uri),
                    waveformDirectory = waveformDirectory,
                    persistLyrics = { directory ->
                        persistLyrics(directory, backups).also { saved ->
                            if (!saved) reportStorageFailure()
                        }
                    },
                ) { destination ->
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        destination.outputStream().use { output -> input.copyTo(output) }
                    } ?: error("Couldn't read the selected beat")
                }
            }
        }
        coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val imported = importing.await()
                if (importRevision != projectMutationRevision.get()) return@launch

                imported.onSuccess { importedBeat ->
                    metadata = importedBeat.metadata
                    approvedLongBeatPath = null
                    autoPlayWhenBeatReady = true
                    isImportedBeatPreparation = true
                    beatFile = importedBeat.file
                    waveformRevision++
                }.onFailure {
                    if (it is CancellationException) throw it
                    // The local replacement may have committed before the shared save failed.
                    val recovered = withContext(Dispatchers.IO) {
                        try {
                            val current = ProjectStorage.loadMetadata(projectDir, projectTitle)
                            current to ProjectStorage.getProjectBeatFile(projectDir, current)
                        } catch (_: java.io.IOException) {
                            // Leave a pending local import intact for the next open.
                            null
                        }
                    }
                    if (importRevision != projectMutationRevision.get()) return@launch
                    if (recovered != null) {
                        metadata = recovered.first
                        beatFile = recovered.second
                        approvedLongBeatPath = null
                        waveformRevision++
                    }
                    Toast.makeText(
                        context,
                        it.message ?: "Couldn't import the selected beat",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            } finally {
                isImporting = false
            }
        }
    }

    LaunchedEffect(projectId) {
        var intervalSeconds = project.autosaveIntervalSeconds
        while (true) {
            delay(intervalSeconds.seconds)
            intervalSeconds = AppSettings.getAutosaveIntervalSeconds(context)
            keepCount = AppSettings.getAutosaveCount(context)
            val contentToSave = latestLyrics()
            val backupsToKeep = keepCount
            queueSave(contentToSave) {
                lyricsSession.autosave(contentToSave, backupsToKeep)
            }.await()
        }
    }

    // Capture the draft on disposal. The process queue owns the final write.
    DisposableEffect(lyricsSession) {
        onDispose {
            latestWaveformCancellation.value?.set(true)
            val content = latestLyrics()
            val backups = keepCount
            queueSave(content) { lyricsSession.finish(content, backups) }
        }
    }

    if (showInfoDialog) {
        ProjectInfoDialog(
            metadata = metadata,
            onDismiss = { showInfoDialog = false },
            onSave = { updatedMeta ->
                persistMetadataUpdate(
                    updatedMetadata = updatedMeta,
                    successMessage = "Project info saved",
                    failureMessage = "Couldn't save project info",
                )
                showInfoDialog = false
            },
        )
    }

    val isBeatProcessing = isImporting || isReassigningBeat || isWaveformLoading
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = projectTitle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(shape = GhostButtonShape, onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        shape = GhostButtonShape,
                        onClick = onOpenDictionary,
                        enabled = !isBeatProcessing,
                    ) {
                        Icon(Icons.Filled.Book, contentDescription = "Dictionary")
                    }
                    IconButton(
                        shape = GhostButtonShape,
                        onClick = { showInfoDialog = true },
                        enabled = !isBeatProcessing,
                    ) {
                        Icon(Icons.Filled.Info, contentDescription = "Project Info")
                    }
                    IconButton(shape = GhostButtonShape, onClick = {
                        val contentToSave = latestLyrics()
                        val backupsToKeep = keepCount
                        val saving = queueSave(contentToSave) {
                            lyricsSession.saveManual(contentToSave, backupsToKeep)
                        }
                        coroutineScope.launch {
                            val saved = saving.await()
                            withContext(Dispatchers.Main.immediate) {
                                Toast.makeText(
                                    context,
                                    if (saved) "Saved lyrics"
                                    else "Couldn't save lyrics",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                    }) {
                        Icon(
                            painter = painterResource(R.drawable.ic_save),
                            contentDescription = "Save",
                        )
                    }
                    IconButton(shape = GhostButtonShape, onClick = onOpenSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = "Settings")
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .padding(horizontal = 16.dp),
        ) {
            BeatPlayerPanel(
                beatPlayer = beatPlayer,
                isBeatReady = isBeatReady,
                isImporting = isImporting,
                beatDisplayName = metadata.beatOriginalName?.let { originalName ->
                    originalName.substringBeforeLast('.', originalName)
                }
                    ?: beatFile?.nameWithoutExtension.orEmpty(),
                onImportBeat = {
                    importBeatLauncher.launch(
                        arrayOf(
                            "audio/mpeg",
                            "audio/wav",
                            "audio/ogg",
                            "audio/flac",
                            "audio/mp4",
                            "audio/aac",
                        )
                    )
                },
                onReassignBeat = { showReassignConfirmation = true },
                isReassigningBeat = isReassigningBeat,
                waveformAmplitudes = waveformAmplitudes,
                isWaveformLoading = isWaveformLoading,
                markers = metadata.markers,
                onAddMarker = { positionMs -> markerPositionToAdd = positionMs },
                onMarkerClick = { marker -> markerToEdit = marker },
                onMarkerMove = { marker, positionMs ->
                    val updatedMarkers = moveMarker(metadata.markers, marker, positionMs, beatPlayer?.sampleRate ?: 0)
                    if (updatedMarkers != null) {
                        persistMarkers(
                            markers = updatedMarkers,
                            successMessage = null,
                            failureMessage = "Couldn't move marker",
                        )
                    }
                },
                onCancelWaveformPreparation = {
                    cancellationRequested = true
                    waveformCancellation?.set(true)
                },
                cancelRemovesImportedBeat = isImportedBeatPreparation,
                waveformPreparationCancelled = waveformPreparation is WaveformPreparationState.Cancelled,
                waveformPreparationFailed = waveformPreparation is WaveformPreparationState.Failed,
                onRetryWaveformPreparation = { waveformRevision++ },
                isAwaitingWaveformApproval = waveformPreparation is WaveformPreparationState.AwaitingApproval,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
            )

            LyricsNotepad(
                lyrics = { latestLyrics() },
                onLyricsChange = { draft.value = it },
                textSettings = project.textSettings,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(top = 4.dp),
            )
        }
    }

    EditorMarkerDialogs(
        sampleRate = beatPlayer?.sampleRate ?: 0,
        markers = metadata.markers,
        positionToAdd = markerPositionToAdd,
        markerToEdit = markerToEdit,
        onMarkersChange = { markers, successMessage, failureMessage, successHaptic ->
            persistMarkers(markers, successMessage, failureMessage, successHaptic)
        },
        onAddDismiss = { markerPositionToAdd = null },
        onEditDismiss = { markerToEdit = null },
    )

    if (showReassignConfirmation) {
        ReassignBeatDialog(
            onConfirm = {
                showReassignConfirmation = false
                beatPlayer?.release()
                isBeatReady = false
                removeBeatFromEditor(successHaptic = HapticFeedbackType.LongPress) { waveformRevision++ }
            },
            onDismiss = { showReassignConfirmation = false },
        )
    }

    (waveformPreparation as? WaveformPreparationState.AwaitingApproval)?.let { pendingBeat ->
        LongBeatWarningDialog(
            durationMs = pendingBeat.durationMs,
            cancelRemovesImportedBeat = pendingBeat.removeBeatOnCancel,
            onProcess = {
                approvedLongBeatPath = pendingBeat.file.absolutePath
                isImportedBeatPreparation = pendingBeat.removeBeatOnCancel
                beatFile = pendingBeat.file
                waveformRevision++
                waveformPreparation = WaveformPreparationState.Idle
            },
            onCancel = {
                waveformPreparation = WaveformPreparationState.Idle
                if (!pendingBeat.removeBeatOnCancel) {
                    waveformPreparation = WaveformPreparationState.Cancelled
                } else {
                    beatPlayer?.release()
                    isBeatReady = false
                    autoPlayWhenBeatReady = false
                    removeBeatFromEditor {
                        Toast.makeText(context, "Beat import cancelled", Toast.LENGTH_SHORT).show()
                    }
                }
            },
        )
    }
}

private fun displayNameFor(context: Context, uri: Uri): String? {
    return context.contentResolver.query(
        uri,
        arrayOf(OpenableColumns.DISPLAY_NAME),
        null,
        null,
        null,
    )?.use { cursor ->
        val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (nameColumn >= 0 && cursor.moveToFirst()) cursor.getString(nameColumn) else null
    }
}
