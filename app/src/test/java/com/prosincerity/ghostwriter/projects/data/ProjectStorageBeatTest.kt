package com.prosincerity.ghostwriter.projects.data

import com.prosincerity.ghostwriter.waveform.data.WaveformCache
import com.prosincerity.ghostwriter.waveform.domain.WaveformMarker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ProjectStorageBeatTest {
    @Test
    fun waveformRejectsInvalidResolutionMissingFilesAndBeatsOutsideProject() {
        val project = tempFolder.newFolder("invalid_waveform")
        val beat = File(project, "beat.wav").apply { writeText("audio") }
        val external = tempFolder.newFile("external.wav")
        for ((file, count) in listOf(beat to 0, beat to -1, beat to 100_001,
            File(project, "missing.wav") to 3, external to 3)) {
            val result = ProjectStorage.loadOrExtractWaveform(project, file, count) { _, _ ->
                throw AssertionError("Invalid request must not decode")
            }
            assertTrue(result.isEmpty())
        }
        assertFalse(WaveformCache.file(project).exists())
    }

    @Test
    fun fileBasedImport_preservesDefaultAndExplicitOriginalNames() {
        val source = tempFolder.newFile("original.wav").apply { writeText("audio") }
        for (name in listOf(source.name, "Cool Sample (90 BPM).mp3")) {
            val project = tempFolder.newFolder()
            val copied = if (name == source.name) ProjectStorage.assignBeatToProject(project, source)
                else ProjectStorage.assignBeatToProject(project, source, name)

            assertEquals("beat.${File(name).extension}", copied.name)
            assertEquals("audio", copied.readText())
            val metadata = ProjectStorage.loadMetadata(project, project.name)
            assertEquals(copied.name, metadata.beatFile)
            assertEquals(name, metadata.beatOriginalName)
            assertEquals(copied, ProjectStorage.getProjectBeatFile(project))
        }
    }

    @Test
    fun fileBasedImport_metadataFailureRestoresPreviousAudio() {
        val project = tempFolder.newFolder("file_import")
        val source = tempFolder.newFile("original.wav").apply { writeText("audio") }
        val copied = ProjectStorage.assignBeatToProject(project, source)
        assertTrue(File(project, "project.json").delete())
        File(project, "project.json/keep").apply { parentFile!!.mkdir(); writeText("metadata") }
        source.writeText("replacement audio")
        val result = runCatching { ProjectStorage.assignBeatToProject(project, source) }
        assertTrue(result.exceptionOrNull() is java.io.IOException)
        assertEquals("audio", copied.readText())
        assertEquals("metadata", File(project, "project.json/keep").readText())
    }


    @Test
    fun interruptedImportBeforeMetadataCommitKeepsOriginalAudioAndMarkers() {
        for (prepared in listOf(false, true)) {
            val project = tempFolder.newFolder()
            val old = ProjectStorage.assignBeatToProject(project, "old.wav") { it.writeText("old") }
            val markers = listOf(WaveformMarker("Intro", 500L))
            val original = ProjectStorage.loadMetadata(project, "Track").copy(markers = markers)
            assertTrue(ProjectStorage.saveMetadata(project, original))
            val pending = BeatImportJournal(project)
            pending.audio.writeText("partial")
            if (prepared) pending.prepare(original.copy(beatOriginalName = "new.wav").toJsonObject().toString())

            assertEquals(markers, ProjectStorage.loadMetadata(project, "Track").markers)
            assertEquals("old", old.readText())
            assertEquals(setOf("beat.wav", "project.json"), project.list()!!.toSet())
        }
    }

    @Test
    fun committedImportResumesBeforeOrAfterAudioRenameAndIsIdempotent() {
        for (extension in listOf("wav", "mp3")) for (published in listOf(false, true)) {
            val project = tempFolder.newFolder()
            ProjectStorage.assignBeatToProject(project, "old.wav") { it.writeText("old") }
            val pending = BeatImportJournal(project)
            val destination = project.resolve("beat.$extension")
            val updated = ProjectMetadata("Track", beatFile = destination.name, beatOriginalName = "new.$extension")
            val contents = updated.toJsonObject().toString(2)
            pending.audio.writeText("new")
            pending.prepare(contents)
            ProjectStorage.metadataFile(project).writeText(contents)
            if (published) assertTrue(pending.audio.renameTo(destination))

            repeat(2) {
                val restored = ProjectStorage.loadMetadata(project, "Track")
                assertEquals(updated, restored)
                assertEquals("new", ProjectStorage.getProjectBeatFile(project, restored)!!.readText())
                assertEquals(setOf(destination.name, "project.json"), project.list()!!.toSet())
            }
        }
    }

    @Test
    fun blockedPublicationRetainsPendingAudioUntilRetry() {
        val project = tempFolder.newFolder()
        val pending = BeatImportJournal(project)
        val destination = project.resolve("beat.wav").apply { mkdir() }
        val contents = ProjectMetadata("Track", beatFile = "beat.wav").toJsonObject().toString()
        pending.audio.writeText("new")
        pending.prepare(contents)
        ProjectStorage.metadataFile(project).writeText(contents)

        assertTrue(destination.isDirectory)
        assertTrue(pending.exists)
        assertThrows(java.io.IOException::class.java) { ProjectStorage.recoverBeatImport(project) }
        assertTrue(pending.exists)
        assertTrue(destination.delete())
        ProjectStorage.recoverBeatImport(project)
        assertEquals("new", destination.readText())
        assertFalse(pending.exists)
    }

    @Test
    fun metadataFailurePreservesAudioMarkersAndWaveformAcrossFormats() {
        for (extension in listOf("wav", "mp3")) {
            val project = tempFolder.newFolder()
            val old = ProjectStorage.assignBeatToProject(project, "old.wav") { it.writeText("old") }
            val markers = listOf(WaveformMarker("Hook", 12000L))
            val metadata = ProjectStorage.loadMetadata(project, "Track").copy(markers = markers)
            assertTrue(ProjectStorage.saveMetadata(project, metadata))
            val file = ProjectStorage.metadataFile(project)
            file.appendText("trailing data")
            val original = file.readText()
            assertTrue(ProjectStorage.saveCachedWaveform(project, 2, intArrayOf(7, 8)))

            assertThrows(java.io.IOException::class.java) {
                ProjectStorage.assignBeatToProject(project, "new.$extension") { it.writeText("new") }
            }

            assertEquals(original, file.readText())
            assertEquals("old", old.readText())
            assertEquals(old, ProjectStorage.getProjectBeatFile(project))
            assertEquals(markers, ProjectStorage.loadMetadata(project, "Track").markers)
            assertEquals(listOf(7, 8), ProjectStorage.loadCachedWaveform(project, 2)?.toList())
            assertFalse(project.resolve("beat.mp3").exists())
            assertFalse(project.list()!!.any { it.endsWith(".tmp") })
        }
    }

    @Test
    fun loadOrExtractWaveform_cancelledBeforeExtractionDoesNotCreateCache() {
        val project = tempFolder.newFolder("cancel_before_extraction")
        val beat = File(project, "beat.mp3").apply { writeText("beat") }

        val result = runCatching {
            ProjectStorage.loadOrExtractWaveform(project, beat, 3, shouldCancel = { true }) { _, _ ->
                throw AssertionError("A cancelled request must not decode")
            }
        }

        assertTrue(result.exceptionOrNull() is CancellationException)
        assertFalse(WaveformCache.file(project).exists())
        assertEquals("beat", beat.readText())
    }

    @Test
    fun loadOrExtractWaveform_cancelledDuringExtractionPreservesPreviousCache() {
        val project = tempFolder.newFolder("cancel_during_extraction")
        val beat = File(project, "beat.mp3").apply { writeText("beat") }
        assertTrue(ProjectStorage.saveCachedWaveform(project, 2, intArrayOf(7, 8)))
        val cacheBefore = WaveformCache.file(project).readBytes().toList()
        var cancelled = false

        val result = runCatching {
            ProjectStorage.loadOrExtractWaveform(project, beat, 3, shouldCancel = { cancelled }) { _, _ ->
                cancelled = true
                intArrayOf(1, 2, 3)
            }
        }

        assertTrue(result.exceptionOrNull() is CancellationException)
        assertEquals(cacheBefore, WaveformCache.file(project).readBytes().toList())
        assertEquals("beat", beat.readText())
    }

    @Test
    fun loadOrExtractWaveform_reusesACachedWaveformBeforeDecodingAgain() {
        val project = tempFolder.newFolder("cached_waveform")
        val beat = File(project, "beat.mp3").apply { writeText("beat") }

        val first = ProjectStorage.loadOrExtractWaveform(project, beat, 3) { _, targetCount ->
            IntArray(targetCount) { it + 1 }
        }
        val second = ProjectStorage.loadOrExtractWaveform(project, beat, 3) { _, _ ->
            throw AssertionError("A valid cache should avoid a second extraction")
        }

        assertEquals(listOf(1, 2, 3), first.toList())
        assertEquals(first.toList(), second.toList())
        assertNull(ProjectStorage.loadCachedWaveform(project, 4))
    }

    @Test
    fun loadOrExtractWaveform_regeneratesCorruptOrDifferentResolutionCaches() {
        val project = tempFolder.newFolder("regenerate_waveform")
        val beat = File(project, "beat.mp3").apply { writeText("beat") }
        WaveformCache.file(project).writeText("not a waveform")

        val regenerated = ProjectStorage.loadOrExtractWaveform(project, beat, 2) { _, targetCount ->
            IntArray(targetCount) { 7 }
        }
        val differentResolution = ProjectStorage.loadOrExtractWaveform(project, beat, 3) { _, targetCount ->
            IntArray(targetCount) { 9 }
        }

        assertEquals(listOf(7, 7), regenerated.toList())
        assertEquals(listOf(9, 9, 9), differentResolution.toList())
    }

    @Test
    fun loadOrExtractWaveform_failedEmptyExtractionAllowsSuccessfulRetry() {
        val project = tempFolder.newFolder("failed_waveform")
        val beat = File(project, "beat.mp3").apply { writeText("beat") }
        assertTrue(ProjectStorage.loadOrExtractWaveform(project, beat, 3) { _, _ -> IntArray(0) }.isEmpty())
        assertFalse(WaveformCache.file(project).exists())

        val recovered = ProjectStorage.loadOrExtractWaveform(project, beat, 3) { _, _ -> intArrayOf(4, 5, 6) }
        assertEquals(listOf(4, 5, 6), recovered.toList())
        assertEquals(listOf(4, 5, 6), ProjectStorage.loadCachedWaveform(project, 3)?.toList())
    }

    @Test
    fun loadOrExtractWaveform_doesNotBlockLyricsSaveWhileDecoding() {
        val project = tempFolder.newFolder("non_blocking_waveform")
        val beat = File(project, "beat.mp3").apply { writeText("beat") }
        val extractionStarted = CountDownLatch(1)
        val releaseExtraction = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)

        val extraction = executor.submit<IntArray> {
            ProjectStorage.loadOrExtractWaveform(project, beat, 3) { _, targetCount ->
                extractionStarted.countDown()
                check(releaseExtraction.await(5, TimeUnit.SECONDS))
                IntArray(targetCount) { it + 1 }
            }
        }

        try {
            assertTrue(extractionStarted.await(5, TimeUnit.SECONDS))

            val save = executor.submit<Boolean> {
                ProjectStorage.saveManual(project, "lyrics", 3)
            }

            assertTrue(save.get(1, TimeUnit.SECONDS))
            assertEquals("lyrics", File(project, "lyrics.txt").readText())
        } finally {
            releaseExtraction.countDown()
            extraction.get(5, TimeUnit.SECONDS)
            executor.shutdownNow()
        }
    }

    @Test
    fun loadOrExtractWaveform_replacedBeatDoesNotCacheOldExtraction() {
        val project = tempFolder.newFolder("replaced_during_extraction")
        val beat = ProjectStorage.assignBeatToProject(project, "old.mp3") { it.writeText("old") }
        val extractionStarted = CountDownLatch(1)
        val releaseExtraction = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()

        val oldExtraction = executor.submit<IntArray> {
            ProjectStorage.loadOrExtractWaveform(project, beat, 2) { _, _ ->
                extractionStarted.countDown()
                check(releaseExtraction.await(5, TimeUnit.SECONDS))
                intArrayOf(1, 2)
            }
        }

        try {
            assertTrue(extractionStarted.await(5, TimeUnit.SECONDS))
            ProjectStorage.assignBeatToProject(project, "new.mp3") { it.writeText("new beat") }
        } finally {
            releaseExtraction.countDown()
        }

        try {
            assertEquals(listOf(1, 2), oldExtraction.get(5, TimeUnit.SECONDS).toList())
            assertNull(ProjectStorage.loadCachedWaveform(project, 2))
            val newExtraction = ProjectStorage.loadOrExtractWaveform(project, beat, 2) { _, _ ->
                intArrayOf(3, 4)
            }
            assertEquals(listOf(3, 4), newExtraction.toList())
            assertEquals(listOf(3, 4), ProjectStorage.loadCachedWaveform(project, 2)?.toList())
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun failedImport_preservesExistingBeatAndMetadata() {
        val project = tempFolder.newFolder("failed_import")
        ProjectStorage.assignBeatToProject(project, "original.mp3") { it.writeText("original") }
        val metadataBefore = File(project, "project.json").readText()
        for (name in listOf("replacement.mp3", "replacement.wav")) {
            val result = runCatching {
                ProjectStorage.assignBeatToProject(project, name) {
                    it.writeText("partial")
                    throw java.io.IOException("Interrupted copy")
                }
            }
            assertTrue(result.isFailure)
            assertEquals("original", File(project, "beat.mp3").readText())
            assertEquals(metadataBefore, File(project, "project.json").readText())
            assertEquals(setOf("beat.mp3", "project.json"), project.list()!!.toSet())
            assertTrue(
                "A failed import must not leave a staged file behind",
                project.listFiles().orEmpty().none { it.name.startsWith("beat-import-") },
            )
        }
    }

    @Test
    fun emptyImport_preservesExistingBeatAndMetadata() {
        val project = tempFolder.newFolder("empty_import")
        ProjectStorage.assignBeatToProject(project, "original.mp3") { it.writeText("original") }
        val metadataBefore = File(project, "project.json").readText()

        val result = runCatching {
            ProjectStorage.assignBeatToProject(project, "empty.wav") { it.writeBytes(byteArrayOf()) }
        }

        assertTrue(result.isFailure)
        assertEquals("original", File(project, "beat.mp3").readText())
        assertFalse(File(project, "beat.wav").exists())
        assertEquals(metadataBefore, File(project, "project.json").readText())
        assertTrue(project.listFiles().orEmpty().none { it.name.startsWith("beat-import-") })
    }

    @Test
    fun getProjectBeatFile_rejectsOutsideFilesAndDirectories() {
        val project = tempFolder.newFolder("bounded_beat")
        File(tempFolder.root, "outside.mp3").writeText("outside")
        File(project, "directory.mp3").mkdir()
        for (name in listOf("../outside.mp3", "directory.mp3")) {
            assertNull(ProjectStorage.getProjectBeatFile(project, ProjectMetadata("song", beatFile = name)))
        }
    }

    @Test
    fun getProjectBeatFile_ignoresAnEmptyAssignedBeat() {
        val project = tempFolder.newFolder("empty_assigned_beat")
        File(project, "beat.mp3").createNewFile()

        assertNull(
            ProjectStorage.getProjectBeatFile(
                project,
                ProjectMetadata("empty_assigned_beat", beatFile = "beat.mp3"),
            ),
        )
    }

    @Test
    fun assignBeatToProject_rejectsUnsupportedExtensionBeforeCopy() {
        val project = tempFolder.newFolder("unsupported")
        val result = runCatching {
            ProjectStorage.assignBeatToProject(project, "notes.txt") {
                throw AssertionError("Copy must not run")
            }
        }
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
        assertTrue(project.list()!!.isEmpty())
    }

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun removeBeatAndPersist_onlyDeletesSupportedProjectBeatFiles() {
        val project = tempFolder.newFolder("selective_beat_removal")
        File(project, "beat.mp3").writeText("assigned")
        File(project, "beat.wav").writeText("stale")
        File(project, "beat.txt").writeText("keep")
        File(project, "beat-remix.mp3").writeText("keep")
        File(project, "beat.flac").mkdir()

        ProjectStorage.removeBeatAndPersist(project, project) { true }

        assertFalse(File(project, "beat.mp3").exists())
        assertFalse(File(project, "beat.wav").exists())
        assertEquals("keep", File(project, "beat.txt").readText())
        assertEquals("keep", File(project, "beat-remix.mp3").readText())
        assertTrue(File(project, "beat.flac").isDirectory)
    }

    @Test
    fun assignBeatToProject_replacesOldBeatAndInvalidatesItsTimeline() {
        for (oldExtension in listOf("mp3", "wav")) {
            val projectDir = tempFolder.newFolder("replace_$oldExtension")
            File(projectDir, "beat.$oldExtension").writeText("old beat content")
            assertTrue(ProjectStorage.saveMetadata(projectDir, ProjectMetadata(
                title = "ReplacedBeatSong", beatFile = "beat.$oldExtension",
                markers = listOf(WaveformMarker("Hook", 12_000L)),
            )))
            assertTrue(ProjectStorage.saveCachedWaveform(projectDir, 2, intArrayOf(1, 2)))

            val source = tempFolder.newFile().apply { writeText("new mp3 content") }
            val assigned = ProjectStorage.assignBeatToProject(projectDir, source, "new_beat.mp3")

            assertEquals("beat.mp3", assigned.name)
            assertEquals("new mp3 content", assigned.readText())
            assertFalse(WaveformCache.file(projectDir).exists())
            assertEquals(setOf("beat.mp3", "project.json"), projectDir.list()!!.toSet())
            val meta = ProjectStorage.loadMetadata(projectDir, "ReplacedBeatSong")
            assertEquals("beat.mp3", meta.beatFile)
            assertTrue(meta.markers.isEmpty())
        }
    }

    @Test
    fun assignBeatToProject_copyActionStoresSelectedFileAndOriginalName() {
        val projectDir = tempFolder.newFolder("SelectedBeatSong")

        val assigned = ProjectStorage.assignBeatToProject(
            projectDir = projectDir,
            originalName = "Midnight Loop.FLAC",
        ) { destination ->
            destination.writeText("selected beat content")
        }

        assertEquals("beat.flac", assigned.name)
        assertEquals("selected beat content", assigned.readText())
        assertEquals(
            "Midnight Loop.FLAC",
            ProjectStorage.loadMetadata(projectDir, "SelectedBeatSong").beatOriginalName,
        )
    }

    @Test
    fun removeBeatAndPersist_metadataFailureRetainsBeatAndWaveform() {
        val project = tempFolder.newFolder("failed_removal")
        val beat = ProjectStorage.assignBeatToProject(project, "original.wav") { it.writeText("audio") }
        assertTrue(ProjectStorage.saveCachedWaveform(project, 2, intArrayOf(7, 8)))
        assertTrue(File(project, "project.json").delete())
        File(project, "project.json/keep").apply { parentFile!!.mkdir(); writeText("blocked metadata") }

        assertThrows(java.io.IOException::class.java) {
            ProjectStorage.removeBeatAndPersist(project, project) { error("Cannot publish failed metadata") }
        }

        assertEquals("audio", beat.readText())
        assertEquals(listOf(7, 8), ProjectStorage.loadCachedWaveform(project, 2)?.toList())
        assertEquals("blocked metadata", File(project, "project.json/keep").readText())
    }

    @Test
    fun removeBeatAndPersist_failedSharedSaveRestoresMetadataAndKeepsTimeline() {
        val project = tempFolder.newFolder()
        val beat = ProjectStorage.assignBeatToProject(project, "original.wav") { it.writeText("audio") }
        assertTrue(ProjectStorage.saveMetadata(project, ProjectStorage.loadMetadata(project, "song").copy(
            markers = listOf(WaveformMarker("Hook", 12_000L)),
        ), now = { 1_000L }))
        val previous = ProjectStorage.metadataFile(project).readText()
        val waveform = tempFolder.newFolder()
        assertTrue(ProjectStorage.saveCachedWaveform(waveform, 2, intArrayOf(7, 8)))

        assertThrows(java.io.IOException::class.java) {
            ProjectStorage.removeBeatAndPersist(project, waveform) { false }
        }

        assertEquals(previous, ProjectStorage.metadataFile(project).readText())
        assertEquals("audio", beat.readText())
        assertEquals(listOf(7, 8), ProjectStorage.loadCachedWaveform(waveform, 2)?.toList())
        assertFalse(project.list()!!.any { it.endsWith(".tmp") })
    }

    @Test
    fun removeBeatAndPersist_exceptionsAndCancellationRestoreTheAssignment() {
        for (failure in listOf(java.io.IOException("Folder unavailable"), CancellationException("Cancelled"))) {
            val project = tempFolder.newFolder()
            val beat = ProjectStorage.assignBeatToProject(project, "original.wav") { it.writeText("audio") }
            val previous = ProjectStorage.metadataFile(project).readText()

            val thrown = assertThrows(failure.javaClass) {
                ProjectStorage.removeBeatAndPersist(project, project) { throw failure }
            }

            assertEquals(failure, thrown)
            assertEquals(previous, ProjectStorage.metadataFile(project).readText())
            assertEquals("audio", beat.readText())
        }
    }

    @Test
    fun removeBeatAndPersist_failedSaveRestoresMissingMetadata() {
        val project = tempFolder.newFolder()
        val beat = File(project, "beat.wav").apply { writeText("audio") }

        assertThrows(java.io.IOException::class.java) {
            ProjectStorage.removeBeatAndPersist(project, project) { false }
        }

        assertFalse(ProjectStorage.metadataFile(project).exists())
        assertEquals(beat, ProjectStorage.getProjectBeatFile(project))
        assertEquals("audio", beat.readText())
    }

    @Test
    fun removeBeatAndPersist_successSavesUnassignedMetadataBeforeDeletingAudio() {
        val project = tempFolder.newFolder()
        val beat = ProjectStorage.assignBeatToProject(project, "original.wav") { it.writeText("audio") }
        val waveform = tempFolder.newFolder()
        assertTrue(ProjectStorage.saveCachedWaveform(waveform, 2, intArrayOf(7, 8)))
        var sharedMetadata: ProjectMetadata? = null

        val metadata = ProjectStorage.removeBeatAndPersist(project, waveform) {
            sharedMetadata = ProjectStorage.loadMetadata(it, "song")
            assertNull(sharedMetadata.beatFile)
            assertTrue(beat.isFile)
            true
        }

        assertEquals(sharedMetadata, metadata)
        assertFalse(beat.exists())
        assertNull(ProjectStorage.loadCachedWaveform(waveform, 2))
        assertNull(metadata.beatFile)
        assertNull(metadata.beatOriginalName)
    }

    @Test
    fun removeBeatAndPersist_rollbackFailureReportsBothFailuresAndKeepsAudio() {
        val project = tempFolder.newFolder()
        val beat = ProjectStorage.assignBeatToProject(project, "original.wav") { it.writeText("audio") }
        val failure = java.io.IOException("Shared folder unavailable")

        val thrown = assertThrows(java.io.IOException::class.java) {
            ProjectStorage.removeBeatAndPersist(project, project) {
                val file = ProjectStorage.metadataFile(project)
                assertTrue(file.delete())
                assertTrue(file.mkdir())
                File(file, "keep").writeText("blocked metadata")
                throw failure
            }
        }

        assertEquals(listOf(failure), thrown.suppressed.toList())
        assertEquals("audio", beat.readText())
        assertEquals("blocked metadata", File(project, "project.json/keep").readText())
    }

    @Test
    fun removeBeatAndPersist_deletesBeatAndClearsItsTimeline() {
        val projectDir = tempFolder.newFolder("AcapellaTrack")
        val sourceBeat = tempFolder.newFile("temp_beat.mp3")
        sourceBeat.writeText("audio")
        ProjectStorage.assignBeatToProject(projectDir, sourceBeat, "temp_beat.mp3")
        assertTrue(ProjectStorage.saveMetadata(projectDir,
            ProjectStorage.loadMetadata(projectDir, "AcapellaTrack").copy(
                markers = listOf(WaveformMarker("Hook", 12_000L)),
            ),
        ))
        assertTrue(ProjectStorage.saveCachedWaveform(projectDir, 2, intArrayOf(3, 4)))

        val beatFile = File(projectDir, "beat.mp3")
        assertTrue(beatFile.exists())

        ProjectStorage.removeBeatAndPersist(projectDir, projectDir) { true }

        assertFalse("Beat file should be deleted", beatFile.exists())
        assertFalse(WaveformCache.file(projectDir).exists())
        val meta = ProjectStorage.loadMetadata(projectDir, "AcapellaTrack")
        assertNull(meta.beatFile)
        assertNull(meta.beatOriginalName)
        assertTrue(meta.markers.isEmpty())
        assertNull(ProjectStorage.getProjectBeatFile(projectDir, meta))
    }

}
