package com.prosincerity.ghostwriter.projects.domain

import com.prosincerity.ghostwriter.projects.data.ProjectSummary
import java.util.Locale

/** The display title can differ from the project identifier used for actions. */
internal data class HomeProjectRow(
    val projectId: String,
    val title: String,
    val summary: ProjectSummary?,
) {
    fun details(formatEditedAt: (Long) -> String): String? {
        val info = summary ?: return null
        return buildList {
            if (info.lastEditedAt > 0) add("Edited ${formatEditedAt(info.lastEditedAt)}")
            info.bpm?.let { add("$it BPM") }
            info.key?.let { add(it) }
        }.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }
}

internal fun homeProjectRows(
    existingProjects: List<String>,
    projectSummaries: Map<String, ProjectSummary>,
    projectTitles: Map<String, String>,
): List<HomeProjectRow> = existingProjects.map { id ->
    HomeProjectRow(id, projectTitles[id] ?: id, projectSummaries[id])
}.sortedWith(
    compareByDescending<HomeProjectRow> { it.summary?.lastEditedAt ?: 0L }
        .thenBy { it.title.lowercase(Locale.ROOT) },
)
