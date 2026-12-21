package com.prosincerity.ghostwriter.projects.domain

internal sealed interface ProjectTitleState {
    val title: String

    data class Available(override val title: String) : ProjectTitleState
    data class Existing(override val title: String) : ProjectTitleState
}

/** Display titles are independent of filenames and keep punctuation and Unicode. */
internal object ProjectTitleRules {
    fun normalize(title: String): String = title.trim().ifBlank { "Untitled" }

    fun resolve(title: String, existingProjects: List<String>): String {
        val normalized = normalize(title)
        return existingProjects.firstOrNull { it.equals(normalized, ignoreCase = true) } ?: normalized
    }

    fun forCreation(input: String, existingProjects: List<String>): ProjectTitleState {
        val title = resolve(input, existingProjects)
        return if (title in existingProjects) ProjectTitleState.Existing(title)
        else ProjectTitleState.Available(title)
    }

    fun forRename(input: String, currentTitle: String, existingProjects: List<String>): ProjectTitleState {
        val title = normalize(input)
        // Distinct project IDs can share a display title. Skip only one exact match.
        val currentIndex = existingProjects.indexOf(currentTitle)
        val alreadyExists = existingProjects.indices.any { index ->
            index != currentIndex && existingProjects[index].equals(title, ignoreCase = true)
        }
        return if (alreadyExists) ProjectTitleState.Existing(title) else ProjectTitleState.Available(title)
    }
}
