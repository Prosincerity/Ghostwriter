package com.prosincerity.ghostwriter.projects.data

import com.prosincerity.ghostwriter.settings.Settings

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.IOException
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestName
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PersistentLyricsStorageTest {
    @get:Rule val testName = TestName()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val scope get() = "persistent-lyrics-${testName.methodName}"
    private val tree get() = DocumentsContract.buildTreeDocumentUri(LyricArchiveTestProvider.AUTHORITY, scope)
    private val provider = Uri.parse("content://${LyricArchiveTestProvider.AUTHORITY}")
    private var originalFolder: String? = null
    private val projects = mutableListOf<String>()

    @Before fun setup() {
        originalFolder = Settings.getPersistentLyricsFolder(context)
        context.contentResolver.call(provider, "clear", scope, null)
        instrumentation.context.grantUriPermission(context.packageName, tree,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
    }

    @After fun cleanup() {
        projects.forEach { ProjectStorage.deleteProject(context, it) }
        Settings.setPersistentLyricsFolder(context, originalFolder)
        val _ = runCatching {
            context.contentResolver.releasePersistableUriPermission(
                tree,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        instrumentation.context.revokeUriPermission(tree,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        context.contentResolver.call(provider, "clear", scope, null)
    }

    @Test fun connectRemembersFolderAndReconciliationRestoresDeletedWorkingCopy() {
        val project = ProjectStorage.createProject(context, "Test Persistent ${testName.methodName}")
        projects += project.name
        assertTrue(ProjectStorage.saveManual(project, "retained lyrics", 3))
        PersistentLyricsStorage.connect(context, tree)
        assertEquals(tree.toString(), Settings.getPersistentLyricsFolder(context))
        assertTrue(context.contentResolver.persistedUriPermissions.any { it.uri == tree && it.isReadPermission && it.isWritePermission })
        assertTrue(ProjectStorage.deleteProject(context, project.name))
        PersistentLyricsStorage.reconcile(context, tree)
        assertEquals("retained lyrics", ProjectStorage.loadLatest(ProjectStorage.projectDir(context, project.name)))
        assertTrue(PersistentLyricsStorage.delete(context, project.name))
        assertTrue(PersistentLyricsStorage.delete(context, project.name))
        assertTrue(project.exists())
        assertEquals(project.name, ProjectStorage.renameProject(context, ProjectStorage.loadMetadata(project, "").title, "Renamed"))
        assertNull(ProjectStorage.renameProject(context, "Missing ${testName.methodName}", "other"))
        assertThrows(IllegalArgumentException::class.java) { ProjectStorage.projectDir(context, "00000000-0000-4000-8000-000000000002") }
    }

    @Test fun reconciliationPublishesCommittedBeatBeforeBackingUpMetadata() {
        val project = ProjectStorage.createProject(context, "Interrupted import")
        projects += project.name
        assertTrue(ProjectStorage.saveManual(project, "lyrics", 3))
        val beat = ProjectStorage.assignBeatToProject(project, "old.wav") { it.writeText("old") }
        PersistentLyricsStorage.connect(context, tree)
        val journal = BeatImportJournal(project)
        val updated = ProjectStorage.loadMetadata(project, "Track").copy(beatOriginalName = "new.wav")
        val contents = updated.toJsonObject().toString(2)
        journal.audio.writeText("new")
        journal.prepare(contents)
        ProjectStorage.metadataFile(project).writeText(contents)

        val result = PersistentLyricsStorage.reconcile(context, tree)
        assertFalse(project.name in result.unavailable)
        assertFalse(project.name in result.backups.failed)
        assertEquals("new", beat.readText())
        assertFalse(journal.exists)
        assertTrue(ProjectStorage.deleteProject(context, project.name))
        PersistentLyricsStorage.reconcile(context, tree)
        assertEquals("new.wav", ProjectStorage.loadMetadata(project, "Track").beatOriginalName)
        assertEquals("lyrics", ProjectStorage.loadLatest(project))
    }

    @Test fun legacyFailureStillBacksUpHealthyProjects() {
        val root = ProjectStorage.rootDir(context)
        val broken = java.io.File(root, "Broken-$scope").apply { check(mkdir()) }
        val healthy = java.io.File(root, "Healthy-$scope").apply { check(mkdir()) }
        val current = ProjectStorage.createProject(context, "Current")
        projects += current.name
        try {
            ProjectStorage.metadataFile(broken).writeText("{")
            healthy.resolve("autosave1.txt").writeText("legacy")
            assertTrue(ProjectStorage.saveManual(current, "current", 3))
            val failures = PersistentLyricsStorage.connect(context, tree)
            val migrated = ProjectStorage.currentProjectIds(root).single {
                ProjectStorage.loadMetadata(root.resolve(it), it).title == healthy.name
            }
            projects += migrated
            assertEquals(setOf(broken.name), failures.unavailable)
            assertTrue(ProjectStorage.deleteProject(context, migrated))
            assertTrue(ProjectStorage.deleteProject(context, current.name))
            PersistentLyricsStorage.reconcile(context, tree)
            assertEquals("legacy", ProjectStorage.loadLatest(root.resolve(migrated)))
            assertEquals("current", ProjectStorage.loadLatest(current))
            assertEquals("{", ProjectStorage.metadataFile(broken).readText())
        } finally {
            broken.deleteRecursively()
            healthy.deleteRecursively()
        }
    }

    @Test fun corruptMetadataDoesNotBlockOtherProjectsOrOverwriteSharedCopy() {
        val broken = ProjectStorage.createProject(context, "Broken")
        val healthy = ProjectStorage.createProject(context, "Healthy")
        projects += broken.name
        projects += healthy.name
        assertTrue(ProjectStorage.saveManual(broken, "original", 3))
        assertTrue(ProjectStorage.saveManual(healthy, "draft", 3))
        PersistentLyricsStorage.connect(context, tree)
        ProjectStorage.metadataFile(broken).writeText("{")
        assertTrue(ProjectStorage.deleteProject(context, healthy.name))
        assertEquals(setOf(broken.name), PersistentLyricsStorage.reconcile(context, tree).unavailable)
        assertEquals("draft", ProjectStorage.loadLatest(healthy))
        assertEquals("{", ProjectStorage.metadataFile(broken).readText())
        assertTrue(ProjectStorage.deleteProject(context, broken.name))
        PersistentLyricsStorage.reconcile(context, tree)
        assertEquals("original", ProjectStorage.loadLatest(broken))
    }

    @Test fun corruptNewDraftDoesNotPreventBackupOfOtherDrafts() {
        val broken = ProjectStorage.createProject(context, "Broken")
        val healthy = ProjectStorage.createProject(context, "Healthy")
        projects += broken.name
        projects += healthy.name
        ProjectStorage.metadataFile(broken).writeText("{")
        assertTrue(ProjectStorage.saveManual(healthy, "new draft", 3))

        assertEquals(setOf(broken.name), PersistentLyricsStorage.connect(context, tree).unavailable)
        assertTrue(ProjectStorage.deleteProject(context, healthy.name))
        assertEquals(setOf(broken.name), PersistentLyricsStorage.reconcile(context, tree).unavailable)
        assertEquals("new draft", ProjectStorage.loadLatest(healthy))
    }

    @Test fun reconciliationListsSharedProjectsOncePerPass() {
        val drafts = List(6) { index ->
            ProjectStorage.createProject(context, "Batch $index").also {
                projects += it.name
                assertTrue(ProjectStorage.saveManual(it, "lyrics $index", 3))
            }
        }
        PersistentLyricsStorage.connect(context, tree)
        val count = context.contentResolver.call(provider, "projectListings", scope, null)!!.getInt("count")
        assertEquals("One listing for restore and one for saves", 2, count)

        drafts.forEach { assertTrue(ProjectStorage.deleteProject(context, it.name)) }
        PersistentLyricsStorage.reconcile(context, tree)
        drafts.forEachIndexed { index, file -> assertEquals("lyrics $index", ProjectStorage.loadLatest(file)) }
    }

    @Test fun missingAndDisconnectedFoldersReportSaveAndDeleteFailure() {
        val project = ProjectStorage.createProject(context, "Test Draft ${testName.methodName}")
        projects += project.name
        Settings.setPersistentLyricsFolder(context, null)
        assertFalse(PersistentLyricsStorage.save(context, project, 3))
        assertFalse(PersistentLyricsStorage.delete(context, project.name))
        Settings.setPersistentLyricsFolder(context, tree.toString())
        assertTrue(PersistentLyricsStorage.save(context, project, 3))
        context.contentResolver.call(provider, "failWrites", scope, Bundle().apply { putBoolean("enabled", true) })
        assertTrue(ProjectStorage.saveManual(project, "local draft", 3))
        assertFalse(PersistentLyricsStorage.save(context, project, 3))
        context.contentResolver.call(provider, "fault", scope, Bundle().apply { putString("kind", "delete") })
        assertFalse(PersistentLyricsStorage.delete(context, project.name))
        assertEquals("local draft", ProjectStorage.loadLatest(project))
    }

    @Test fun failedBackupsKeepReadableDraftsAndPreviousFolderUntilRetry() {
        val draft = ProjectStorage.createProject(context, "Local")
        projects += draft.name
        assertTrue(ProjectStorage.saveManual(draft, "latest", 3))
        fun failWrites(enabled: Boolean) {
            context.contentResolver.call(provider, "failWrites", scope, Bundle().apply { putBoolean("enabled", enabled) })
        }
        failWrites(true)
        val result = PersistentLyricsStorage.reconcile(context, tree)
        assertTrue(draft.name in result.backups.failed)
        assertFalse(draft.name in result.unavailable)
        assertEquals("latest", ProjectStorage.loadLatest(draft))
        assertThrows(IOException::class.java) { PersistentLyricsStorage.connect(context, tree) }
        assertEquals(originalFolder, Settings.getPersistentLyricsFolder(context))

        failWrites(false)
        assertTrue(PersistentLyricsStorage.connect(context, tree).backups.failed.isEmpty())
        assertTrue(ProjectStorage.deleteProject(context, draft.name))
        PersistentLyricsStorage.reconcile(context, tree)
        assertEquals("latest", ProjectStorage.loadLatest(draft))
    }

    private fun seedRemoteOnlyProject(): java.io.File {
        val remote = ProjectStorage.createProject(context, "Remote only")
        projects += remote.name
        assertTrue(ProjectStorage.saveManual(remote, "private draft", 3))
        DocumentProjectArchive(context, tree).save(remote, 3)
        assertTrue(ProjectStorage.deleteProject(context, remote.name))
        return remote
    }

    @Test fun failedSwitchNeverImportsDraftsIntoThePreviousArchive() {
        val remote = seedRemoteOnlyProject()
        val oldScope = "$scope-old"
        val old = DocumentsContract.buildTreeDocumentUri(LyricArchiveTestProvider.AUTHORITY, oldScope)
        try {
            Settings.setPersistentLyricsFolder(context, old.toString())
            context.contentResolver.call(provider, "failWrites", scope, Bundle().apply { putBoolean("enabled", true) })
            assertThrows(IOException::class.java) { PersistentLyricsStorage.connect(context, tree) }
            assertEquals(old.toString(), Settings.getPersistentLyricsFolder(context))
            assertFalse(remote.exists())
            PersistentLyricsStorage.reconcile(context, old)
            assertFalse(remote.exists())

            context.contentResolver.call(provider, "failWrites", scope, Bundle().apply { putBoolean("enabled", false) })
            PersistentLyricsStorage.connect(context, tree)
            assertEquals("private draft", ProjectStorage.loadLatest(remote))
            assertEquals(tree.toString(), Settings.getPersistentLyricsFolder(context))
        } finally {
            context.contentResolver.call(provider, "clear", oldScope, null)
        }
    }

    @Test fun failedPreferenceCommitDoesNotReportAConnectedFolder() {
        val remote = seedRemoteOnlyProject()
        val failingContext = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                val preferences = context.getSharedPreferences(name, mode)
                return object : SharedPreferences by preferences {
                    override fun edit(): SharedPreferences.Editor {
                        val editor = preferences.edit()
                        return object : SharedPreferences.Editor by editor {
                            override fun putString(key: String?, value: String?): SharedPreferences.Editor = this
                            override fun commit(): Boolean = false
                        }
                    }
                }
            }
        }
        assertThrows(IOException::class.java) { PersistentLyricsStorage.connect(failingContext, tree) }
        assertFalse(remote.exists())
        assertEquals(originalFolder, Settings.getPersistentLyricsFolder(context))
    }
}
