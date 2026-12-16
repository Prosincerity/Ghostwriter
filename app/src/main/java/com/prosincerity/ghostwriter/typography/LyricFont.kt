package com.prosincerity.ghostwriter.typography

import org.json.JSONObject
import java.io.File

private val fontWordBoundary = Regex("([a-z])([A-Z])")
private val fontWhitespace = Regex("\\s+")

sealed interface LyricFont {
    val label: String
}

/** Identifies a device font face, including collection and variable-font settings. */
data class SystemFontFile(
    val path: String,
    val ttcIndex: Int = 0,
    val weight: Int = 400,
    val italic: Boolean = false,
    val variationSettings: String = "",
    val familyName: String = "",
) : LyricFont {
    override val label: String = cleanFontFamilyName(familyName.ifBlank {
        // Only for legacy saved selections. Discovery reads the OpenType name table.
        File(path).nameWithoutExtension.substringBefore('-').replace(fontWordBoundary, "$1 $2")
    })
}

internal fun cleanFontFamilyName(name: String): String =
    name.trim().replace(fontWhitespace, " ").removeSuffix(" UI")

internal fun LyricFont.toPreferenceValue(): String = when (this) {
    is LyricFontFamily -> name
    is SystemFontFile -> JSONObject()
        .put("path", path)
        .put("ttcIndex", ttcIndex)
        .put("weight", weight)
        .put("italic", italic)
        .put("variationSettings", variationSettings)
        .put("familyName", familyName)
        .toString()
}

internal fun lyricFontFromPreference(value: String?): LyricFont {
    LyricFontFamily.entries.firstOrNull { it.name == value }?.let { return it }
    if (value == null) return LyricFontFamily.MONOSPACE
    return try {
        val json = JSONObject(value)
        SystemFontFile(
            path = json.getString("path"),
            ttcIndex = json.getInt("ttcIndex"),
            weight = json.getInt("weight"),
            italic = json.getBoolean("italic"),
            variationSettings = json.getString("variationSettings"),
            familyName = json.optString("familyName"),
        ).takeIf { it.path.isNotBlank() && it.ttcIndex >= 0 && it.weight in 1..1000 }
            ?: LyricFontFamily.MONOSPACE
    } catch (_: Exception) {
        LyricFontFamily.MONOSPACE
    }
}
