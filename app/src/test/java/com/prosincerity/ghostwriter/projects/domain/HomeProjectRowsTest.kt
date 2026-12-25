package com.prosincerity.ghostwriter.projects.domain

import com.prosincerity.ghostwriter.projects.data.ProjectSummary
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeProjectRowsTest {
    @Test
    fun onlyRequestedRowsFormatTheirEditTimes() {
        val ids = List(1_000) { "track$it" }
        val summaries = ids.mapIndexed { index, id -> id to ProjectSummary(id, index + 1L) }.toMap()
        val rows = homeProjectRows(ids, summaries, emptyMap())
        val formatted = mutableListOf<Long>()

        val details = rows.take(3).map { row -> row.details { formatted += it; it.toString() } }

        assertEquals(listOf(1000L, 999L, 998L), formatted)
        assertEquals(listOf("Edited 1000", "Edited 999", "Edited 998"), details)
    }

    @Test
    fun noProjectsProducesNoRowsEvenWithUnrelatedMetadata() {
        val rows = homeProjectRows(
            emptyList(),
            mapOf("other" to ProjectSummary("Other", 1000)),
            mapOf("other" to "Other"),
        )

        assertEquals(emptyList<HomeProjectRow>(), rows)
    }

    @Test
    fun displayTitlesKeepProjectIdentityAndFallBackToTheOriginalIdentifier() {
        val rows = homeProjectRows(
            listOf("uuid", "Legacy"),
            mapOf("uuid" to ProjectSummary("Stale title", 0)),
            mapOf("uuid" to "Verse / chorus"),
        )

        assertEquals(
            listOf(
                HomeProjectRow("Legacy", "Legacy", null),
                HomeProjectRow("uuid", "Verse / chorus", ProjectSummary("Stale title", 0)),
            ),
            rows,
        )
        assertEquals(listOf(null, null), rows.map { it.details { error("Undated project") } })
    }

    @Test
    fun summaryTitleDoesNotReplaceAMissingDisplayTitle() {
        val rows = homeProjectRows(
            listOf("project-id"), mapOf("project-id" to ProjectSummary("Metadata title", 0)), emptyMap(),
        )

        assertEquals("project-id", rows.single().title)
    }

    @Test
    fun detailsKeepEditedTimeTempoAndKeyInTheirOriginalOrder() {
        val rows = homeProjectRows(
            listOf("project"),
            mapOf("project" to ProjectSummary("Title", 1234, 92, "C minor")),
            emptyMap(),
        )
        val details = rows.single().details { timestamp ->
            assertEquals(1234L, timestamp)
            "formatted edit time"
        }

        assertEquals("Edited formatted edit time · 92 BPM · C minor", details)
    }

    @Test
    fun absentMusicalDetailsLeaveOnlyTheEditedTime() {
        val rows = homeProjectRows(
            listOf("project"), mapOf("project" to ProjectSummary("Title", 1)), emptyMap(),
        )

        assertEquals("Edited date", rows.single().details { "date" })
    }

    @Test
    fun unknownEditTimesDoNotHideAvailableMusicalDetails() {
        for (timestamp in listOf(0L, -1L)) {
            val rows = homeProjectRows(
                listOf("project"), mapOf("project" to ProjectSummary("Title", timestamp, 120, "D major")), emptyMap(),
            )

            assertEquals("120 BPM · D major", rows.single().details { error("Nonpositive edit time") })
        }
    }

    @Test
    fun eachOptionalMusicalDetailCanAppearOnItsOwnWithoutSeparators() {
        val rows = homeProjectRows(
            listOf("key", "tempo"),
            mapOf("key" to ProjectSummary("Key", 0, key = "F minor"),
                "tempo" to ProjectSummary("Tempo", 0, bpm = 80)),
            emptyMap(),
        )

        assertEquals(listOf("F minor", "80 BPM"), rows.map { it.details { error("Undated project") } })
    }

    @Test
    fun newestEditsSortFirstAndMissingSummariesUseZeroWithoutOverflow() {
        val rows = homeProjectRows(
            listOf("oldest", "missing", "newest", "recent"),
            mapOf("oldest" to ProjectSummary("Oldest", Long.MIN_VALUE),
                "newest" to ProjectSummary("Newest", Long.MAX_VALUE),
                "recent" to ProjectSummary("Recent", 1000)),
            emptyMap(),
        )

        assertEquals(listOf("newest", "recent", "missing", "oldest"), rows.map { it.projectId })
        assertEquals(null, rows.first { it.projectId == "missing" }.details { error("No summary") })
    }

    @Test
    fun anEmptyKeyRetainsTheOriginalSubtitlePresence() {
        val rows = homeProjectRows(
            listOf("project"), mapOf("project" to ProjectSummary("Title", 0, key = "")), emptyMap(),
        )

        assertEquals("", rows.single().details { error("Undated project") })
    }

    @Test
    fun tiedEditsSortByDisplayTitleIgnoringCase() {
        val rows = homeProjectRows(
            listOf("a-id", "Legacy", "z-id"), emptyMap(),
            mapOf("a-id" to "Beta", "z-id" to "alpha"),
        )

        assertEquals(listOf("z-id", "a-id", "Legacy"), rows.map { it.projectId })
    }

    @Test
    fun equivalentTitlesRetainInputOrderAndDoNotMutateTheProjectList() {
        val projects = mutableListOf("second", "first")
        val rows = homeProjectRows(projects, emptyMap(), mapOf("second" to "ALPHA", "first" to "alpha"))

        assertEquals(listOf("second", "first"), rows.map { it.projectId })
        assertEquals(listOf("second", "first"), projects)
    }
}
