package com.prosincerity.ghostwriter.dictionary.ui

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.prosincerity.ghostwriter.dictionary.data.DictionaryArchiveSource
import com.prosincerity.ghostwriter.dictionary.data.DictionaryInstaller
import com.prosincerity.ghostwriter.dictionary.data.dictionaryTestInstaller
import com.prosincerity.ghostwriter.dictionary.data.dictionaryFixtureRelease
import com.prosincerity.ghostwriter.dictionary.data.dictionaryFixtureMetadata
import com.prosincerity.ghostwriter.dictionary.data.dictionaryFixtureChecksums
import com.prosincerity.ghostwriter.dictionary.data.DictionaryReleaseCatalog
import com.prosincerity.ghostwriter.dictionary.data.DictionarySource
import com.prosincerity.ghostwriter.dictionary.data.dictionaryArchive
import com.prosincerity.ghostwriter.dictionary.data.withDictionaryTestContext
import com.prosincerity.ghostwriter.core.ui.theme.GhostwriterTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.random.Random
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.runBlocking

@RunWith(AndroidJUnit4::class)
class DictionaryDownloadsTest {
    // Queue resumptions after IO instead of running recomposition on the IO worker.
    @get:Rule val composeRule = createComposeRule(ComposeUiTestConfig(effectContext = StandardTestDispatcher()))

    @Test
    fun removeFreesSelectedSourceAndAllowsItToBeDownloadedAgain() = withDictionaryTestContext { context ->
        val bytes = dictionaryArchive(context, listOf("word" to "/wɜːd/"))
        val installer = dictionaryTestInstaller(context, bytes, source = DictionaryArchiveSource { ByteArrayInputStream(bytes) })
        runBlocking {
            installer.install("en", DictionarySource.WIKTIONARY)
            installer.install("en", DictionarySource.ESPEAK)
        }
        composeRule.setContent { GhostwriterTheme { DictionaryDownloads(installer) } }
        val remove = "Remove Wiktionary Kaikki for English"
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithContentDescription(remove).fetchSemanticsNodes()
                .any { !it.config.contains(SemanticsProperties.Disabled) }
        }

        composeRule.onNodeWithContentDescription(remove).performClick()
        waitForDownloadButton()

        assertNull(installer.availableDatabase("en", DictionarySource.WIKTIONARY))
        assertNotNull(installer.availableDatabase("en", DictionarySource.ESPEAK))
        composeRule.onNodeWithContentDescription(remove).assertDoesNotExist()
        composeRule.onNodeWithContentDescription(DOWNLOAD_ENGLISH_WIKTIONARY).performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithContentDescription(INSTALLED_ENGLISH_WIKTIONARY).fetchSemanticsNodes().isNotEmpty()
        }
        assertNotNull(installer.installedDatabase("en", DictionarySource.WIKTIONARY))
    }

    @Test
    fun unreadableLanguageKeepsOtherDownloadsAvailableAndCanBeRetried() = withDictionaryTestContext { context ->
        val bytes = dictionaryArchive(context, listOf("word" to "/wɜːd/"))
        val installer = dictionaryTestInstaller(context, bytes, source = DictionaryArchiveSource { ByteArrayInputStream(bytes) })
        val blocked = java.io.File(context.filesDir, "dictionaries/en")
        blocked.parentFile!!.mkdirs()
        blocked.writeText("keep")
        composeRule.setContent { GhostwriterTheme { DictionaryDownloads(installer) } }
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithContentDescription("Download Wiktionary Kaikki for German")
                .fetchSemanticsNodes().any { !it.config.contains(SemanticsProperties.Disabled) }
        }
        composeRule.onNodeWithContentDescription(DOWNLOAD_ENGLISH_WIKTIONARY).assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Remove Wiktionary Kaikki for English").assertDoesNotExist()
        assertEquals("keep", blocked.readText())

        assertTrue(blocked.delete())
        composeRule.onNodeWithText("Check for updates").performClick()
        waitForDownloadButton()
    }

    @Test
    fun unusableStoredDictionaryStillOffersRemoval() = withDictionaryTestContext { context ->
        val bytes = dictionaryArchive(context, listOf("word" to "/wɜːd/"))
        val installer = dictionaryTestInstaller(context, bytes, source = DictionaryArchiveSource { ByteArrayInputStream(bytes) })
        val damaged = java.io.File(context.filesDir, "dictionaries/en/previous/wiktionary.db")
        damaged.parentFile!!.mkdirs()
        damaged.writeText("damaged")
        composeRule.setContent { GhostwriterTheme { DictionaryDownloads(installer) } }
        waitForDownloadButton()

        composeRule.onNodeWithContentDescription("Remove Wiktionary Kaikki for English").performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithContentDescription("Remove Wiktionary Kaikki for English").fetchSemanticsNodes().isEmpty()
        }

        assertTrue(!damaged.exists())
    }

    @Test
    fun openingDownloadsDiscoversFutureReleaseAndOffersItsUpdate() = withDictionaryTestContext { context ->
        val old = dictionaryArchive(context, listOf("older" to "/oʊld/"))
        val latest = dictionaryArchive(context, listOf("newer" to "/njuː/"))
        val oldRelease = dictionaryFixtureRelease(context, old, tag = "previous")
        val latestRelease = dictionaryFixtureRelease(context, latest, tag = "upcoming")
        val installer = DictionaryInstaller(context, DictionaryArchiveSource { url ->
            ByteArrayInputStream(if ("/upcoming/" in url) latest else old)
        }, oldRelease, DictionaryArchiveSource { url ->
            ByteArrayInputStream((if (url == DictionaryReleaseCatalog.LATEST_URL) dictionaryFixtureMetadata(latestRelease)
                else dictionaryFixtureChecksums(latestRelease)).toByteArray())
        })
        runBlocking { installer.install("en", DictionarySource.WIKTIONARY) }

        composeRule.setContent { GhostwriterTheme { DictionaryDownloads(installer) } }

        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithContentDescription("Update Wiktionary Kaikki for English").fetchSemanticsNodes()
                .any { !it.config.contains(SemanticsProperties.Disabled) }
        }
        composeRule.onNodeWithText("Release: upcoming").assertExists()
        composeRule.onNodeWithContentDescription("Update Wiktionary Kaikki for English").performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithContentDescription(INSTALLED_ENGLISH_WIKTIONARY).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals("upcoming", installer.installedDatabase("en", DictionarySource.WIKTIONARY)?.parentFile?.name)
    }

    @Test
    fun languageSectionsAndSourceNoticesRemainReachableWithLargeText() = withDictionaryTestContext { context ->
        val attempts = AtomicInteger()
        val installer = dictionaryTestInstaller(context, byteArrayOf(1), source = DictionaryArchiveSource {
            attempts.incrementAndGet()
            error("Downloads must be explicitly requested")
        })
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.5f)) {
                GhostwriterTheme {
                    DictionaryDownloads(
                        installer,
                        Modifier.width(320.dp).height(480.dp).verticalScroll(rememberScrollState()),
                    )
                }
            }
        }

        waitForDownloadButton()
        for (language in listOf("English", "German", "Turkish")) {
            composeRule.onNodeWithText(language).performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithContentDescription("Download Wiktionary Kaikki for $language")
                .performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithContentDescription("Download eSpeak NG generated for $language")
                .performScrollTo().assertIsDisplayed()
        }
        composeRule.onNodeWithText("Dictionary sources").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Data sources, attribution, and licensing are listed in Settings → About Ghostwriter.")
            .performScrollTo().assertIsDisplayed()
        assertEquals(0, attempts.get())
    }

    @Test
    fun olderDictionary_offersAnUpdateAndKeepsWorkingAfterAFailedAttempt() = withDictionaryTestContext { context ->
        val oldArchive = dictionaryArchive(context, listOf("older" to "/oʊld/"))
        val updatedArchive = dictionaryArchive(context, listOf("newer" to "/njuː/"))
        val response = AtomicReference(byteArrayOf(1, 2, 3))
        val installer = dictionaryTestInstaller(context, updatedArchive, source = DictionaryArchiveSource { ByteArrayInputStream(response.get()) })
        val oldDatabase = java.io.File(context.filesDir, "dictionaries/en/previous-release/wiktionary.db")
        assertTrue(oldDatabase.parentFile!!.mkdirs())
        java.util.zip.GZIPInputStream(ByteArrayInputStream(oldArchive)).use { input ->
            oldDatabase.outputStream().use { input.copyTo(it) }
        }
        composeRule.setContent { GhostwriterTheme { DictionaryDownloads(installer) } }
        val update = "Update Wiktionary Kaikki for English"
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithContentDescription(update).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Update available · Available offline").assertExists()
        composeRule.onNodeWithContentDescription(update).performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("Could not download Wiktionary Kaikki for English:", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(oldDatabase, installer.availableDatabase("en", DictionarySource.WIKTIONARY))
        assertNull(installer.installedDatabase("en", DictionarySource.WIKTIONARY))

        response.set(updatedArchive)
        composeRule.onNodeWithContentDescription(update).performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithContentDescription(INSTALLED_ENGLISH_WIKTIONARY).fetchSemanticsNodes().isNotEmpty()
        }
        assertNotNull(installer.installedDatabase("en", DictionarySource.WIKTIONARY))
        installer.openReadOnly("en", DictionarySource.WIKTIONARY)!!.use { db ->
            db.rawQuery("SELECT word FROM dictionary", null).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("newer", cursor.getString(0))
            }
        }
    }

    @Test
    fun failedDownloadCanBeRetriedAndMarksInstalledSource() = withDictionaryTestContext { context ->
        val valid = dictionaryArchive(context, listOf("word" to "/wɜːd/"))
        val invalid = dictionaryArchive(context, listOf("other" to "/ʌðə/"))
        val archive = AtomicReference(invalid)
        val installer = dictionaryTestInstaller(context, valid, source = DictionaryArchiveSource {
            ByteArrayInputStream(archive.get())
        })
        composeRule.setContent { GhostwriterTheme { DictionaryDownloads(installer) } }

        waitForDownloadButton()
        composeRule.onNodeWithContentDescription(DOWNLOAD_ENGLISH_WIKTIONARY).performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("Could not download Wiktionary Kaikki for English: Dictionary archive SHA-256 does not match the release")
                .fetchSemanticsNodes().isNotEmpty()
        }
        waitForDownloadButton()
        archive.set(valid)
        composeRule.onNodeWithContentDescription(DOWNLOAD_ENGLISH_WIKTIONARY).performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithContentDescription(INSTALLED_ENGLISH_WIKTIONARY)
                .fetchSemanticsNodes().isNotEmpty()
        }

        assertNotNull(installer.installedDatabase("en", DictionarySource.WIKTIONARY))
        composeRule.onNodeWithText("Installed · Available offline").assertExists()
        composeRule.onNodeWithText("Could not download Wiktionary Kaikki for English: Dictionary archive SHA-256 does not match the release")
            .assertDoesNotExist()
    }

    @Test
    fun cancelBeforeReading_restoresControlsWithoutInstalling() = checkDownloadCancellation(afterProgress = false)

    @Test
    fun cancelAfterProgress_restoresControlsWithoutInstalling() = checkDownloadCancellation(afterProgress = true)

    private fun checkDownloadCancellation(afterProgress: Boolean) = withDictionaryTestContext { context ->
        val dictionary = dictionaryArchive(context, listOf("word" to "/wɜːd/"))
        val archive = if (afterProgress) {
            ByteArrayOutputStream().use { output ->
                GZIPOutputStream(output).use { gzip ->
                    GZIPInputStream(dictionary.inputStream()).use { it.copyTo(gzip) }
                    gzip.write(Random(7).nextBytes(500_000))
                }
                output.toByteArray()
            }
        } else {
            dictionary
        }
        val started = CountDownLatch(1)
        val beginReading = CountDownLatch(1)
        val paused = CountDownLatch(1)
        val release = CountDownLatch(1)
        val installer = dictionaryTestInstaller(context, archive, source = DictionaryArchiveSource {
            started.countDown()
            beginReading.await()
            object : InputStream() {
                private var offset = 0

                override fun read(): Int {
                    val byte = ByteArray(1)
                    return if (read(byte, 0, 1) < 0) -1 else byte[0].toInt() and 0xff
                }

                override fun read(buffer: ByteArray, bufferOffset: Int, length: Int): Int {
                    if (length == 0) return 0
                    if (offset >= archive.size) return -1
                    if (offset >= 380_000) {
                        paused.countDown()
                        release.await()
                    }
                    val beforePause = if (offset < 380_000) 380_000 - offset else length
                    val count = minOf(length, archive.size - offset, beforePause)
                    archive.copyInto(buffer, bufferOffset, offset, offset + count)
                    offset += count
                    return count
                }
            }
        })
        composeRule.setContent { GhostwriterTheme { DictionaryDownloads(installer) } }

        try {
            waitForDownloadButton()
            composeRule.onNodeWithContentDescription(DOWNLOAD_ENGLISH_WIKTIONARY).performClick()
            composeRule.waitForIdle()
            assertTrue(started.await(5, TimeUnit.SECONDS))
            composeRule.onNodeWithText("Downloading Wiktionary Kaikki...").assertExists()
            composeRule.onNode(SemanticsMatcher.expectValue(
                SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate,
            )).assertExists()
            composeRule.onNodeWithContentDescription("Download eSpeak NG generated for English")
                .assertIsNotEnabled()
            if (afterProgress) {
                beginReading.countDown()
                assertTrue(paused.await(5, TimeUnit.SECONDS))
                composeRule.waitUntil(5_000) {
                    composeRule.onAllNodesWithText("%", substring = true).fetchSemanticsNodes().isNotEmpty()
                }
                val indicator = composeRule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
                    .fetchSemanticsNodes().single().config[SemanticsProperties.ProgressBarRangeInfo]
                assertTrue(indicator.current > 0f && indicator.current <= 1f)
            }
            composeRule.onNodeWithText("Cancel download").performClick()
        } finally {
            beginReading.countDown()
            release.countDown()
        }

        waitForDownloadButton()
        composeRule.onNodeWithText("Cancel download").assertDoesNotExist()
        composeRule.onNodeWithText("Could not download", substring = true).assertDoesNotExist()
        composeRule.onNodeWithContentDescription(INSTALLED_ENGLISH_WIKTIONARY).assertDoesNotExist()
        assertNull(installer.installedDatabase("en", DictionarySource.WIKTIONARY))
    }

    private fun waitForDownloadButton() {
        composeRule.waitUntil(5_000) {
            val node = composeRule.onAllNodesWithContentDescription(DOWNLOAD_ENGLISH_WIKTIONARY)
                .fetchSemanticsNodes().singleOrNull()
            node != null && !node.config.contains(SemanticsProperties.Disabled)
        }
    }

    private companion object {
        const val DOWNLOAD_ENGLISH_WIKTIONARY = "Download Wiktionary Kaikki for English"
        const val INSTALLED_ENGLISH_WIKTIONARY = "Wiktionary Kaikki installed for English"
    }
}
