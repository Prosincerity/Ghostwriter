package com.prosincerity.ghostwriter.projects.data

import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import org.junit.Assert.*
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DocumentProjectArchiveTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    @get:Rule val folder = TemporaryFolder(context.cacheDir)
    private val scope get() = folder.root.name
    private val tree get() = DocumentsContract.buildTreeDocumentUri(LyricArchiveTestProvider.AUTHORITY, scope)
    private val localRoot get() = folder.root
    private val archive get() = DocumentProjectArchive(context, tree)
    private val resolver get() = context.contentResolver
    private val provider = Uri.parse("content://${LyricArchiveTestProvider.AUTHORITY}")

    @Before fun setup() { resolver.call(provider, "clear", scope, null) }
    @After fun cleanup() {
        resolver.call(provider, "clear", scope, null)
    }

    private fun children(parent: Uri): List<Pair<String, Uri>> {
        val query = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(parent))
        return resolver.query(query, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)!!.use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(0) to
                DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(1))) }
        }
    }
    private fun savedFiles(projectId: String): List<Uri> {
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, scope)
        val ghostwriter = children(root).single { it.first == "Ghostwriter" }.second
        val project = children(ghostwriter).single { it.first == projectId }.second
        return children(project).map { it.second }
    }
    private fun latestArchiveTime(projectId: String): Long = savedFiles(projectId).maxOf { uri ->
        resolver.openInputStream(uri)!!.bufferedReader().use {
            PersistentProjectSnapshot.decode(it.readText(), projectId)!!.savedAt
        }
    }
    private fun failWrites(enabled: Boolean) {
        resolver.call(provider, "failWrites", scope, Bundle().apply { putBoolean("enabled", enabled) })
    }
    private fun fault(kind: String?) {
        resolver.call(provider, "fault", scope, kind?.let { Bundle().apply { putString("kind", it) } })
    }
    private val selected get() = DocumentsContract.buildDocumentUriUsingTree(tree, scope)
    private fun create(parent: Uri, name: String, directory: Boolean = false): Uri =
        DocumentsContract.createDocument(resolver, parent,
            if (directory) DocumentsContract.Document.MIME_TYPE_DIR else "application/json", name)!!
    private fun draft(project: File, text: String) {
        assertTrue(ProjectStorage.saveManual(project, text, 3))
    }

    private fun removeLocalLyrics(project: File) {
        val lyrics = project.listFiles()!!.filter { it.extension == "txt" }
        assertTrue(lyrics.isNotEmpty())
        lyrics.forEach { assertTrue(it.delete()) }
    }

    @Test fun missingLyricFilesRecoverFromTheSharedSaveWithoutPublishingBlankLyrics() {
        val project = ProjectStorage.createProjectDirectory(localRoot, "song")
        draft(project, "retained verse 字"); archive.save(project, 3)
        removeLocalLyrics(project)

        assertEquals(1, archive.restore(localRoot))
        assertEquals("retained verse 字", ProjectStorage.loadLatest(project))
        archive.save(project, 3)
        assertEquals(1, savedFiles(project.name).size)
    }

    @Test fun missingLyricRecoveryPreservesLocalMetadataEditsDespiteClockRollback() {
        val project = ProjectStorage.createProjectDirectory(localRoot, "song")
        draft(project, "retained verse"); archive.save(project, 3)
        val edited = ProjectStorage.loadMetadata(project, "song").copy(title = "local title", notes = "new notes")
        assertTrue(ProjectStorage.saveMetadata(project, edited, now = { 1_000L }))
        removeLocalLyrics(project)

        assertEquals(1, archive.restore(localRoot))
        val metadata = ProjectStorage.loadMetadata(project, "fallback")
        assertEquals("local title", metadata.title)
        assertEquals("new notes", metadata.notes)
        assertEquals("retained verse", ProjectStorage.loadLatest(project))
        archive.save(project, 3)
        assertTrue(project.deleteRecursively())
        assertEquals(1, archive.restore(localRoot))
        assertEquals("local title", ProjectStorage.loadMetadata(project, "fallback").title)
        assertEquals("retained verse", ProjectStorage.loadLatest(project))
    }

    @Test fun missingLyricRecoveryUsesSharedMetadataWhenLocalMetadataWasUnchanged() {
        val project = ProjectStorage.createProjectDirectory(localRoot, "old title")
        draft(project, "old verse"); archive.save(project, 3)
        val oldMetadata = ProjectStorage.metadataFile(project).readText()
        val oldCheckpoint = File(project, ".lyric-archive.json").readText()
        assertNotNull(ProjectStorage.renameProjectDirectory(project, "shared title"))
        draft(project, "latest shared verse"); archive.save(project, 3)
        ProjectStorage.metadataFile(project).writeText(oldMetadata)
        File(project, ".lyric-archive.json").writeText(oldCheckpoint)
        removeLocalLyrics(project)

        assertEquals(1, archive.restore(localRoot))
        assertEquals("latest shared verse", ProjectStorage.loadLatest(project))
        assertEquals("shared title", ProjectStorage.loadMetadata(project, "fallback").title)
    }

    @Test fun intentionallyEmptyLocalLyricsRemainANewerDraft() {
        val project = ProjectStorage.createProjectDirectory(localRoot, "song")
        draft(project, "archived verse"); archive.save(project, 3)
        draft(project, "")

        assertEquals(0, archive.restore(localRoot))
        assertEquals("", ProjectStorage.loadLatest(project))
    }

    @Test fun missingLyricRecoveryKeepsLocalMetadataWhenResumingAFailedRestore() {
        val project = ProjectStorage.createProjectDirectory(localRoot, "song")
        draft(project, "previous verse"); archive.save(project, 3)
        draft(project, "latest verse"); archive.save(project, 3)
        assertNotNull(ProjectStorage.renameProjectDirectory(project, "local title"))
        removeLocalLyrics(project)
        val blocker = File(project, "autosave2.txt/keep").apply {
            assertTrue(parentFile!!.mkdir())
            writeText("unrelated file")
        }

        assertThrows(IOException::class.java) { archive.restore(localRoot) }
        assertEquals("local title", ProjectStorage.loadMetadata(project, "fallback").title)
        assertEquals("unrelated file", blocker.readText())
        assertTrue(blocker.delete())
        assertTrue(blocker.parentFile!!.delete())

        assertEquals(1, archive.restore(localRoot))
        assertEquals("latest verse", ProjectStorage.loadLatest(project))
        assertEquals("previous verse", File(project, "autosave2.txt").readText())
        assertEquals("local title", ProjectStorage.loadMetadata(project, "fallback").title)
        assertFalse(File(project, ".lyric-restore.json").exists())
    }

    @Test fun metadataEditAfterFailedRestoreStillRecoversMissingLyrics() {
        val project = ProjectStorage.createProjectDirectory(localRoot, "song")
        draft(project, "retained verse"); archive.save(project, 3)
        removeLocalLyrics(project)
        val blocker = File(project, "autosave1.txt/keep").apply {
            assertTrue(parentFile!!.mkdir())
            writeText("unrelated file")
        }
        assertThrows(IOException::class.java) { archive.restore(localRoot) }
        assertTrue(File(project, ".lyric-restore.json").isFile)
        assertNotNull(ProjectStorage.renameProjectDirectory(project, "edited local title"))
        assertTrue(blocker.delete())
        assertTrue(blocker.parentFile!!.delete())

        assertEquals(1, archive.restore(localRoot))

        assertEquals("retained verse", ProjectStorage.loadLatest(project))
        assertEquals("edited local title", ProjectStorage.loadMetadata(project, "fallback").title)
        assertFalse(File(project, ".lyric-restore.json").exists())
        archive.save(project, 3)
        val reinstall = folder.newFolder("reinstall_after_metadata_edit")
        assertEquals(1, archive.restore(reinstall))
        val restored = File(reinstall, project.name)
        assertEquals("retained verse", ProjectStorage.loadLatest(restored))
        assertEquals("edited local title", ProjectStorage.loadMetadata(restored, "fallback").title)
    }

    @Test fun lyricEditAfterFailedRestoreTakesPrecedenceEvenWhenEmpty() {
        for (lyrics in listOf("new local draft", "")) {
            val project = ProjectStorage.createProjectDirectory(localRoot, "song")
            draft(project, "archived verse"); archive.save(project, 3)
            removeLocalLyrics(project)
            val blocker = File(project, "autosave1.txt/keep").apply {
                assertTrue(parentFile!!.mkdir())
                writeText("unrelated file")
            }
            assertThrows(IOException::class.java) { archive.restore(localRoot) }
            assertTrue(blocker.delete())
            assertTrue(blocker.parentFile!!.delete())
            draft(project, lyrics)

            assertEquals(0, archive.restore(localRoot))

            assertEquals(lyrics, ProjectStorage.loadLatest(project))
            assertFalse(File(project, ".lyric-restore.json").exists())
            assertEquals(1, savedFiles(project.name).size)
        }
    }

    @Test fun missingLyricRecoveryUsesSharedMetadataWhenLocalMetadataIsUnreadable() {
        for (corrupt in listOf(false, true)) {
            val project = ProjectStorage.createProjectDirectory(localRoot, "shared title")
            draft(project, "archived verse"); archive.save(project, 3)
            removeLocalLyrics(project)
            val metadata = ProjectStorage.metadataFile(project)
            if (corrupt) metadata.writeText("incomplete") else assertTrue(metadata.delete())

            assertEquals(1, archive.restore(localRoot))
            assertEquals("shared title", ProjectStorage.loadMetadata(project, "fallback").title)
            assertEquals("archived verse", ProjectStorage.loadLatest(project))
        }
    }

    @Test fun missingLyricsCannotRepairCorruptSharedSavesWithABlankDraft() {
        val project = ProjectStorage.createProjectDirectory(localRoot, "song")
        draft(project, "archived verse"); archive.save(project, 3)
        removeLocalLyrics(project)
        val saved = savedFiles(project.name).single()
        resolver.openOutputStream(saved, "wt")!!.use { it.write("incomplete".toByteArray()) }

        assertThrows(IOException::class.java) { archive.restore(localRoot) }
        assertEquals(listOf(saved), savedFiles(project.name))
        assertFalse(File(project, "lyrics.txt").exists())
    }

    @Test fun missingLyricRecoveryPreservesMetadataWhenItsCheckpointSaveWasPruned() {
        val project = ProjectStorage.createProjectDirectory(localRoot, "song")
        draft(project, "first verse"); archive.save(project, 3)
        val checkpoint = File(project, ".lyric-archive.json").readText()
        for (index in 2..4) {
            draft(project, "verse $index"); archive.save(project, 3)
        }
        File(project, ".lyric-archive.json").writeText(checkpoint)
        assertNotNull(ProjectStorage.renameProjectDirectory(project, "local title"))
        removeLocalLyrics(project)

        assertEquals(1, archive.restore(localRoot))
        assertEquals("verse 4", ProjectStorage.loadLatest(project))
        assertEquals("local title", ProjectStorage.loadMetadata(project, "fallback").title)
    }

    @Test fun missingLyricRecoveryCannotOverwriteLocalMetadataThatCannotBeRead() {
        val project = ProjectStorage.createProjectDirectory(localRoot, "song")
        draft(project, "archived verse"); archive.save(project, 3)
        assertNotNull(ProjectStorage.renameProjectDirectory(project, "local title"))
        removeLocalLyrics(project)
        val metadata = ProjectStorage.metadataFile(project)
        val original = metadata.readText()
        assertTrue(metadata.setReadable(false, false))
        try {
            assertFalse(metadata.canRead())
            assertThrows(IOException::class.java) { archive.restore(localRoot) }
        } finally {
            assertTrue(metadata.setReadable(true, true))
        }

        assertEquals(original, metadata.readText())
        assertFalse(File(project, "lyrics.txt").exists())
        assertEquals(1, savedFiles(project.name).size)
    }

    @Test fun unavailableFolderQueriesAndCreationReportUsefulFailures() {
        val project = ProjectStorage.createProjectDirectory(localRoot, "song")
        for (kind in listOf("nullRoot", "emptyRoot", "nullChildren", "createFolder")) {
            fault(kind)
            assertThrows(IOException::class.java) { archive.save(project, 3) }
            assertTrue(project.isDirectory)
        }
        fault(null)
        create(selected, "Ghostwriter")
        assertThrows(IOException::class.java) { archive.save(project, 3) }
    }

    @Test fun failedBeatRemovalKeepsTheLocalAssignmentWhenReconnectingAfterAPublishedSave() {
        val project = ProjectStorage.createProjectDirectory(localRoot, "song")
        val beat = ProjectStorage.assignBeatToProject(project, "original.wav") { it.writeText("audio") }
        draft(project, "lyrics")
        archive.save(project, 3)
        val previousMetadata = ProjectStorage.metadataFile(project).readText()

        assertThrows(IOException::class.java) {
            ProjectStorage.removeBeatAndPersist(project, project) {
                archive.save(it, 3)
                throw IOException("Folder failed after publishing the save")
            }
        }

        assertEquals(0, archive.restore(localRoot))
        assertEquals(previousMetadata, ProjectStorage.metadataFile(project).readText())
        assertEquals(beat, ProjectStorage.getProjectBeatFile(project))
        assertEquals("audio", beat.readText())
        assertEquals("lyrics", ProjectStorage.loadLatest(project))
    }

    @Test fun failedCreationOpeningAndReadBackLeaveEarlierVerifiedSaveIntact() {
        val project = ProjectStorage.createProjectDirectory(localRoot, "song")
        draft(project, "previous"); archive.save(project, 3)
        val previous = savedFiles(project.name).single()
        draft(project, "new draft")
        for (kind in listOf("createSnapshot", "nullWrite", "read")) {
            fault(kind)
            assertThrows(IOException::class.java) { archive.save(project, 3) }
            fault(null)
            assertEquals(listOf(previous), savedFiles(project.name))
            assertEquals("new draft", ProjectStorage.loadLatest(project))
        }
        // A corrupt read-back must also remove the just-created snapshot.
        val fresh = ProjectStorage.createProjectDirectory(localRoot, "fresh")
        draft(fresh, "fresh draft")
        fault("corruptRead")
        assertThrows(IOException::class.java) { archive.save(fresh, 3) }
        fault(null)
        assertTrue(savedFiles(fresh.name).isEmpty())
    }

    @Test fun validationRejectsInvalidIdsAndBackupCountsBeforeWriting() {
        val project = ProjectStorage.createProjectDirectory(localRoot, "song")
        assertThrows(IllegalArgumentException::class.java) { archive.save(localRoot, 3) }
        assertThrows(IllegalArgumentException::class.java) { archive.save(project, 0) }
        assertThrows(IllegalArgumentException::class.java) { archive.delete("../song") }
        archive.delete(project.name)
        assertTrue(project.isDirectory)
    }

    @Test fun restoreIgnoresUnrelatedEntriesAndEmptyProjectFolders() {
        val folder = create(selected, "Ghostwriter", true)
        create(folder, "readme")
        create(folder, "unrelated", true)
        val emptyId = "00000000-0000-4000-8000-000000000001"
        val empty = create(folder, emptyId, true)
        create(empty, "readme")
        create(empty, "snapshot-incomplete.txt")
        assertEquals(0, archive.restore(localRoot))
        assertFalse(File(localRoot, emptyId).exists())
        val project = ProjectStorage.createProjectDirectory(localRoot, "song")
        draft(project, "lyrics"); archive.save(project, 3)
        val directory = children(folder).single { it.first == project.name }.second
        create(directory, "snapshot-directory.json", true)
        create(directory, "other.json")
        assertTrue(project.deleteRecursively())
        assertEquals(1, archive.restore(localRoot))
        assertEquals("lyrics", ProjectStorage.loadLatest(project))
        fault("delete")
        assertThrows(IllegalArgumentException::class.java) { archive.delete(project.name) }
        fault(null)
        archive.delete(project.name)
    }

    @Test fun missingOrForeignCheckpointsPreserveExistingLocalLyrics() {
        val project = ProjectStorage.createProjectDirectory(localRoot, "song")
        draft(project, "lyrics"); archive.save(project, 3)
        val checkpoint = File(project, ".lyric-archive.json")
        val original = checkpoint.readText()
        assertTrue(checkpoint.delete())
        assertEquals(0, archive.restore(localRoot))
        checkpoint.writeText(org.json.JSONObject(original).put("archive", "another/folder").toString())
        assertEquals(0, archive.restore(localRoot))
        checkpoint.writeText("invalid")
        assertEquals(0, archive.restore(localRoot))
        assertEquals("lyrics", ProjectStorage.loadLatest(project))
    }

    @Test fun missingMetadataCanBeArchivedAndBlockedRestoreDoesNotDestroyLocalFiles() {
        val project = ProjectStorage.createProjectDirectory(localRoot, "song")
        draft(project, "lyrics")
        assertTrue(ProjectStorage.metadataFile(project).delete())
        archive.save(project, 3)
        val blockedRoot = File(localRoot, ".blocked").apply { mkdir() }
        val blocked = File(blockedRoot, project.name).apply { writeText("keep") }
        assertThrows(IllegalStateException::class.java) { archive.restore(blockedRoot) }
        assertEquals("keep", blocked.readText())
    }

    @Test fun corruptLocalMetadataCannotReplaceVerifiedSharedSnapshots() {
        val project = ProjectStorage.createProjectDirectory(localRoot, "Retained title")
        assertTrue(ProjectStorage.saveMetadata(project, ProjectMetadata("Retained title", bpm = 92, notes = "Keep notes")))
        draft(project, "Verified lyrics")
        archive.save(project, 3)
        val before = savedFiles(project.name).associateWith { uri ->
            resolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
        }
        val metadata = ProjectStorage.metadataFile(project)
        draft(project, "New local lyrics")

        for (invalid in listOf("{broken metadata", """{"title":"Partial"}{"notes":"Keep"}""")) {
            metadata.writeText(invalid)
            assertThrows(IOException::class.java) { archive.save(project, 3) }
            assertEquals(invalid, metadata.readText())
        }

        assertEquals(before, savedFiles(project.name).associateWith { uri ->
            resolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
        })
        val restoredRoot = File(localRoot, ".restored").apply { mkdir() }
        assertEquals(1, archive.restore(restoredRoot))
        val recovered = ProjectStorage.loadMetadata(File(restoredRoot, project.name), "fallback")
        assertEquals("Retained title", recovered.title)
        assertEquals(92, recovered.bpm)
        assertEquals("Keep notes", recovered.notes)
    }

    @Test fun unreadableLocalMetadataCannotBeArchivedAsDefaults() {
        val project = ProjectStorage.createProjectDirectory(localRoot, "Retained title")
        draft(project, "Verified lyrics")
        archive.save(project, 3)
        val before = savedFiles(project.name).toSet()
        val metadata = ProjectStorage.metadataFile(project)
        assertTrue(metadata.delete())
        assertTrue(metadata.mkdir())
        File(metadata, "keep").writeText("Retained bytes")

        assertThrows(IOException::class.java) { archive.save(project, 3) }

        assertEquals(before, savedFiles(project.name).toSet())
        assertEquals("Retained bytes", File(metadata, "keep").readText())
    }

    @Test fun reinstallRecoveryKeepsStableIdUnicodeLyricsAndMetadata() {
        val project = ProjectStorage.createProjectDirectory(localRoot, "Verse / chorus 🎵")
        ProjectStorage.saveMetadata(project, ProjectMetadata("Verse / chorus 🎵", bpm = 92, notes = "keep notes"))
        File(project, "beat.wav").writeText("not part of lyric archive")
        File(project, "waveform.dat").writeText("regenerable")
        draft(project, "first 字")
        archive.save(project, 3)
        draft(project, "latest 🎵")
        archive.save(project, 3)
        assertTrue(project.deleteRecursively()) // Simulate uninstall removing only app-specific working data.
        assertEquals(1, archive.restore(localRoot))
        val restored = File(localRoot, project.name)
        assertEquals("latest 🎵", ProjectStorage.loadLatest(restored))
        assertEquals("first 字", File(restored, "autosave2.txt").readText())
        val metadata = ProjectStorage.loadMetadata(restored, "fallback")
        assertEquals("Verse / chorus 🎵", metadata.title)
        assertEquals(92, metadata.bpm)
        assertEquals("keep notes", metadata.notes)
        assertFalse(File(restored, "beat.wav").exists())
        assertFalse(File(restored, "waveform.dat").exists())
    }

    @Test fun failedNewWritePreservesThePreviousSaveForRecovery() {
        val project = ProjectStorage.createProjectDirectory(localRoot, "song")
        draft(project, "previous")
        archive.save(project, 3)
        draft(project, "new local draft")
        failWrites(true)
        assertThrows(IOException::class.java) { archive.save(project, 3) }
        assertEquals("new local draft", ProjectStorage.loadLatest(project))
        assertEquals(1, savedFiles(project.name).size)
        failWrites(false)
        assertTrue(project.deleteRecursively())
        archive.restore(localRoot)
        assertEquals("previous", ProjectStorage.loadLatest(File(localRoot, project.name)))
    }

    @Test fun failedLocalListingCannotPublishBlankLyricsOrPruneSharedHistory() {
        val project = ProjectStorage.createProjectDirectory(localRoot, "song")
        for (index in 1..3) {
            assertTrue(ProjectStorage.rotateAndSave(project, "verse $index", 3))
            archive.save(project, 3)
        }
        val before = savedFiles(project.name).toSet()
        val unavailable = object : File(project.path) {
            override fun listFiles(): Array<File>? = null
        }

        assertThrows(IOException::class.java) { archive.save(unavailable, 3) }

        assertEquals(before, savedFiles(project.name).toSet())
        assertEquals("verse 3", ProjectStorage.loadLatest(project))
        assertTrue(project.deleteRecursively())
        assertEquals(1, archive.restore(localRoot))
        assertEquals("verse 3", ProjectStorage.loadLatest(File(localRoot, project.name)))
    }

    @Test fun corruptedNewestSaveFallsBackToOlderVerifiedLyrics() {
        val project = ProjectStorage.createProjectDirectory(localRoot, "song")
        draft(project, "previous"); archive.save(project, 3)
        draft(project, "latest"); archive.save(project, 3)
        val newest = savedFiles(project.name).maxBy { uri ->
            resolver.openInputStream(uri)!!.bufferedReader().use {
                PersistentProjectSnapshot.decode(it.readText(), project.name)!!.savedAt
            }
        }
        resolver.openOutputStream(newest, "wt")!!.use { it.write("incomplete".toByteArray()) }
        assertTrue(project.deleteRecursively())
        archive.restore(localRoot)
        assertEquals("previous", ProjectStorage.loadLatest(File(localRoot, project.name)))
    }

    @Test fun newerLocalDraftIsKeptWhenReconnectingAndThenArchived() {
        val project = ProjectStorage.createProjectDirectory(localRoot, "song")
        draft(project, "archived"); archive.save(project, 3)
        draft(project, "newer local")
        File(project, "lyrics.txt").setLastModified(latestArchiveTime(project.name) + 60_000)
        assertEquals(0, archive.restore(localRoot))
        assertEquals("newer local", ProjectStorage.loadLatest(project))
        archive.save(project, 3)
        assertTrue(project.deleteRecursively())
        archive.restore(localRoot)
        assertEquals("newer local", ProjectStorage.loadLatest(File(localRoot, project.name)))
    }

    @Test fun temporaryReadFailureCannotPromoteAnOlderWorkingCopy() {
        val project = ProjectStorage.createProjectDirectory(localRoot, "song")
        draft(project, "older local copy")
        archive.save(project, 3)
        val old = localRoot.resolve(".app-backup")
        assertTrue(project.copyRecursively(old))
        draft(project, "latest shared lyrics")
        archive.save(project, 3)
        val originals = savedFiles(project.name).toSet()
        assertTrue(project.deleteRecursively())
        assertTrue(old.renameTo(project))

        val unavailable = mutableSetOf<String>()
        fault("read")
        archive.restore(localRoot, unavailable)
        fault(null)
        archive.saveAll(listOf(project), 3, unavailable)

        assertEquals(originals, savedFiles(project.name).toSet())
        assertEquals(setOf(project.name), unavailable)
        assertEquals(1, archive.restore(localRoot))
        assertEquals("latest shared lyrics", ProjectStorage.loadLatest(project))
    }

    @Test fun restoringOldAppDataUsesTheSharedSaveEvenIfFileTimesWereReset() {
        val project = ProjectStorage.createProjectDirectory(localRoot, "song")
        draft(project, "older app backup"); archive.save(project, 3)
        val oldWorkingCopy = File(localRoot, ".app-backup")
        project.copyRecursively(oldWorkingCopy)
        draft(project, "latest shared lyrics"); archive.save(project, 3)
        assertTrue(project.deleteRecursively())
        assertTrue(oldWorkingCopy.renameTo(project))
        project.listFiles { it.extension == "txt" }!!.forEach {
            it.setLastModified(latestArchiveTime(project.name) + 60_000)
        }
        assertEquals(1, archive.restore(localRoot))
        assertEquals("latest shared lyrics", ProjectStorage.loadLatest(project))
    }

    @Test fun failedRestoreCanBeRetriedWithoutPublishingPartialMetadata() {
        val project = interruptedRestore()

        assertEquals(1, archive.restore(localRoot))
        assertEquals("latest lyrics", ProjectStorage.loadLatest(project))
        assertEquals("latest title", ProjectStorage.loadMetadata(project, "fallback").title)
        assertEquals("old lyrics", File(project, "autosave2.txt").readText())
        assertFalse(File(project, ".lyric-restore.json").exists())
    }

    @Test fun editsAfterFailedRestoreArePreservedOnRetry() {
        val project = interruptedRestore()
        draft(project, "new local draft")
        assertNotNull(ProjectStorage.renameProjectDirectory(project, "local title"))

        assertEquals(0, archive.restore(localRoot))

        assertEquals("new local draft", ProjectStorage.loadLatest(project))
        assertEquals("local title", ProjectStorage.loadMetadata(project, "fallback").title)
        assertFalse(File(project, ".lyric-restore.json").exists())
    }

    private fun interruptedRestore(): File {
        val project = ProjectStorage.createProjectDirectory(localRoot, "old title")
        draft(project, "old lyrics")
        archive.save(project, 3)
        val oldWorkingCopy = File(localRoot, ".app-backup")
        assertTrue(project.copyRecursively(oldWorkingCopy))
        assertNotNull(ProjectStorage.renameProjectDirectory(project, "latest title"))
        draft(project, "latest lyrics")
        archive.save(project, 3)
        assertTrue(project.deleteRecursively())
        assertTrue(oldWorkingCopy.renameTo(project))
        val blocked = File(project, "autosave2.txt/keep").apply {
            assertTrue(parentFile!!.mkdir())
            writeText("blocked backup")
        }

        assertThrows(IOException::class.java) { archive.restore(localRoot) }
        assertTrue(blocked.delete())
        assertTrue(blocked.parentFile!!.delete())

        return project
    }

    @Test fun restoringOldAppDataWithExtraBackupsLoadsTheLatestSharedLyrics() {
        val project = ProjectStorage.createProjectDirectory(localRoot, "song")
        for (index in 1..5) {
            assertTrue(ProjectStorage.saveManual(project, "old take $index", 5))
        }
        archive.save(project, 3)
        val oldWorkingCopy = File(localRoot, ".app-backup")
        assertTrue(project.copyRecursively(oldWorkingCopy))
        draft(project, "latest shared lyrics")
        archive.save(project, 3)
        assertTrue(project.deleteRecursively())
        assertTrue(oldWorkingCopy.renameTo(project))
        val resetTime = latestArchiveTime(project.name) + 60_000L
        project.listFiles { it.extension == "txt" }!!.forEach {
            assertTrue(it.setLastModified(resetTime))
        }

        assertEquals(1, archive.restore(localRoot))

        assertEquals("latest shared lyrics", ProjectStorage.loadLatest(project))
        for (slot in 3..5) {
            assertEquals("old take ${6 - slot}", File(project, "autosave$slot.txt").readText())
        }
        archive.save(project, 3)
        val recoveredRoot = File(localRoot, ".reinstall").apply { assertTrue(mkdir()) }
        assertEquals(1, archive.restore(recoveredRoot))
        assertEquals("latest shared lyrics", ProjectStorage.loadLatest(File(recoveredRoot, project.name)))
    }

    @Test fun restoringOldAppDataKeepsMixedCaseBackupsBehindSharedLyrics() {
        val project = ProjectStorage.createProjectDirectory(localRoot, "song")
        draft(project, "old lyrics")
        archive.save(project, 3)
        val oldWorkingCopy = File(localRoot, ".app-backup")
        assertTrue(project.copyRecursively(oldWorkingCopy))
        draft(project, "latest shared lyrics")
        archive.save(project, 3)
        val latestTime = latestArchiveTime(project.name)
        assertTrue(project.deleteRecursively())
        assertTrue(oldWorkingCopy.renameTo(project))
        val legacy = File(project, "AUTOSAVE10.TXT").apply {
            writeText("old lyrics")
            assertTrue(setLastModified(latestTime + 60_000L))
        }

        assertEquals(1, archive.restore(localRoot))

        assertEquals("latest shared lyrics", ProjectStorage.loadLatest(project))
        assertEquals("old lyrics", legacy.readText())
        assertTrue(legacy.lastModified() < latestTime)
        // Reconciliation must not publish the stale local backup as a new save.
        archive.save(project, 3)
        val recoveredRoot = File(localRoot, ".reinstall").apply { assertTrue(mkdir()) }
        assertEquals(1, archive.restore(recoveredRoot))
        assertEquals("latest shared lyrics", ProjectStorage.loadLatest(File(recoveredRoot, project.name)))
    }

    @Test fun restoringOldAppDataKeepsLegacyLyricsBehindTheSharedSnapshot() {
        val project = ProjectStorage.createProjectDirectory(localRoot, "renamed song")
        draft(project, "old lyrics")
        archive.save(project, 3)
        val legacy = File(project, "original title.txt").apply { writeText("old lyrics") }
        val oldWorkingCopy = File(localRoot, ".app-backup")
        assertTrue(project.copyRecursively(oldWorkingCopy))
        draft(project, "latest shared lyrics")
        archive.save(project, 3)
        // Leave one verified snapshot to cover restoring without archive history.
        val newestTime = latestArchiveTime(project.name)
        for (uri in savedFiles(project.name)) {
            val snapshot = resolver.openInputStream(uri)!!.bufferedReader().use {
                PersistentProjectSnapshot.decode(it.readText(), project.name)!!
            }
            if (snapshot.savedAt != newestTime) assertTrue(DocumentsContract.deleteDocument(resolver, uri))
        }
        assertTrue(project.deleteRecursively())
        assertTrue(oldWorkingCopy.renameTo(project))
        project.listFiles { it.extension == "txt" }!!.forEach {
            assertTrue(it.setLastModified(newestTime + 60_000L))
        }
        val older = File(project, "earlier title.txt").apply {
            writeText("earliest lyrics")
            assertTrue(setLastModified(1_000L))
        }

        assertEquals(1, archive.restore(localRoot))

        assertEquals("latest shared lyrics", ProjectStorage.loadLatest(project))
        assertEquals("old lyrics", legacy.readText())
        assertEquals("earliest lyrics", older.readText())
        assertEquals(1_000L, older.lastModified())
    }

    @Test fun clockChangesCannotOverwriteAnUnarchivedLocalDraft() {
        val project = ProjectStorage.createProjectDirectory(localRoot, "song")
        draft(project, "archived"); archive.save(project, 3)
        draft(project, "unarchived draft")
        project.listFiles { it.extension == "txt" }!!.forEach {
            it.setLastModified(if (it.name == "autosave2.txt") 0L else 1L)
        }
        assertEquals(0, archive.restore(localRoot))
        assertEquals("unarchived draft", ProjectStorage.loadLatest(project))
    }

    @Test fun allCorruptSavesReportFailureUntilAnExistingLocalCopyRepairsThem() {
        val project = ProjectStorage.createProjectDirectory(localRoot, "song")
        draft(project, "good local copy"); archive.save(project, 3)
        val saved = savedFiles(project.name).single()
        resolver.openOutputStream(saved, "wt")!!.use { it.write("incomplete".toByteArray()) }
        val missingRoot = File(localRoot, ".reinstall").apply { mkdir() }
        assertThrows(IOException::class.java) { archive.restore(missingRoot) }
        assertEquals(0, archive.restore(localRoot))
        archive.save(project, 3)
        assertTrue(project.deleteRecursively())
        archive.restore(localRoot)
        assertEquals("good local copy", ProjectStorage.loadLatest(File(localRoot, project.name)))
    }

    @Test fun selectingAnExistingGhostwriterFolderDoesNotNestAnotherFolder() {
        val selected = DocumentsContract.buildDocumentUriUsingTree(tree, scope)
        val folder = DocumentsContract.createDocument(resolver, selected,
            DocumentsContract.Document.MIME_TYPE_DIR, "Ghostwriter")!!
        val nestedTree = DocumentsContract.buildTreeDocumentUri(LyricArchiveTestProvider.AUTHORITY,
            DocumentsContract.getDocumentId(folder))
        val project = ProjectStorage.createProjectDirectory(localRoot, "song")
        draft(project, "lyrics")
        DocumentProjectArchive(context, nestedTree).save(project, 3)
        assertEquals(listOf(project.name), children(folder).map { it.first })
    }

    @Test fun unchangedLegacyMetadataDoesNotConsumeAnotherBackupSlot() {
        val project = ProjectStorage.createProjectDirectory(localRoot, "song")
        draft(project, "lyrics")
        val metadata = org.json.JSONObject(ProjectStorage.metadataFile(project).readText())
        metadata.remove("createdAt"); metadata.remove("updatedAt")
        ProjectStorage.metadataFile(project).writeText(metadata.toString())
        archive.save(project, 3)
        val before = savedFiles(project.name).toSet()
        archive.save(project, 3)
        assertEquals(before, savedFiles(project.name).toSet())
    }

    @Test fun unchangedSavesDoNotRotateAndRetentionPrunesOnlyAfterSuccess() {
        val project = ProjectStorage.createProjectDirectory(localRoot, "song")
        for (index in 1..6) { draft(project, "take $index"); archive.save(project, 3) }
        val before = savedFiles(project.name).toSet()
        assertEquals(3, before.size)
        val checkpoint = File(project, ".lyric-archive.json")
        assertTrue(checkpoint.setLastModified(100_000L))
        archive.save(project, 3)
        assertEquals(100_000L, checkpoint.lastModified())
        assertEquals(before, savedFiles(project.name).toSet())
        assertTrue(ProjectStorage.renameProjectDirectory(project, "New / title") != null)
        archive.save(project, 3)
        assertTrue(project.deleteRecursively())
        archive.restore(localRoot)
        assertEquals("New / title", ProjectStorage.loadMetadata(File(localRoot, project.name), "fallback").title)
        archive.delete(project.name)
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, scope)
        val ghostwriter = children(root).single().second
        assertTrue(children(ghostwriter).isEmpty())
    }
}
