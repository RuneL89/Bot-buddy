package com.botbuddy.mobile.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure parsing for the coding project picker (R3-05, HW-3): the host's GET /folders
 * response — browse roots + recent projects on the root call, or one bounded directory
 * listing — shaped for the UI. No Android classes; the JVM tests pin the shapes.
 */

data class FolderChoice(val name: String, val path: String)

data class FolderCurrent(
    val path: String,
    val name: String,
    val parent: String?,
    val directories: List<FolderChoice>,
    val truncated: Boolean,
)

data class FoldersPage(
    /** Present on the root call: the browsable roots themselves. */
    val roots: List<FolderChoice>,
    /** Recent coding projects, newest first (derived on the laptop, capped at 10). */
    val recent: List<FolderChoice>,
    /** Present on a `?path=` call: the listing of that directory. */
    val current: FolderCurrent?,
)

private fun choices(array: JSONArray?, nameKey: String = "name"): List<FolderChoice> =
    (0 until (array?.length() ?: 0)).mapNotNull { index ->
        val row = array?.optJSONObject(index) ?: return@mapNotNull null
        val path = row.optText("path")
        if (path.isBlank()) return@mapNotNull null
        FolderChoice(name = row.optText(nameKey).ifBlank { path.substringAfterLast('\\').substringAfterLast('/') }, path = path)
    }

/** Parse either shape of /folders (root call or ?path= listing); corrupt bodies read empty. */
fun parseFolders(body: String): FoldersPage {
    val json = runCatching { JSONObject(body) }.getOrNull() ?: return FoldersPage(emptyList(), emptyList(), null)
    val current = json.optJSONObject("current")
    val directories = choices(json.optJSONArray("directories"))
    val listing = if (current != null || directories.isNotEmpty() || json.has("parent")) {
        FolderCurrent(
            path = current?.optText("path") ?: json.optText("path"),
            name = current?.optText("name") ?: json.optText("name"),
            parent = (current?.optText("parent") ?: json.optText("parent")).ifBlank { null },
            directories = directories,
            truncated = (current?.optBoolean("truncated") ?: json.optBoolean("truncated")),
        )
    } else {
        null
    }
    return FoldersPage(
        roots = choices(json.optJSONArray("roots")),
        recent = choices(json.optJSONArray("recent")),
        current = listing,
    )
}
