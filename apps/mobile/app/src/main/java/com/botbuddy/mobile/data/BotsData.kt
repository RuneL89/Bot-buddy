package com.botbuddy.mobile.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId
import java.util.Locale

/**
 * Pure-JVM data models, parsers, sorting/filtering, and formatting for the multi-bot
 * inventory, AI setup wizard, bot settings, and workspace files (docs/MULTI_BOT_PLAN.md §7).
 * Zero Android framework imports so the JVM unit suite pins every contract directly.
 */

/** Last conversation metadata shown on a bot's inventory card (D-MB-13: no body snippet). */
data class BotLastChatUi(
    val sessionId: String,
    val title: String,
    val messageCount: Int,
    val lastActiveAt: String,
)

/** One enriched bot row from `GET /bots`. */
data class BotSummaryUi(
    val id: String,
    val slug: String,
    val name: String,
    val tagline: String,
    val model: String,
    val isPrimary: Boolean,
    val hasAvatar: Boolean,
    val avatarUpdatedAt: String,
    val createdAt: String,
    val lastChat: BotLastChatUi?,
    /** `idle` | `working` | `needs_you` — host-computed live status. */
    val status: String,
    val pendingCount: Int,
)

/** Full bot detail from `GET /bots/:id` (disk-backed `.md` files + disabled tool list). */
data class BotDetailUi(
    val summary: BotSummaryUi,
    val personalityMd: String,
    val purposeMd: String,
    val disabledTools: List<String>,
)

/** One file entry inside a bot's `files/` or `outputs/` workspace folder. */
data class BotFileUi(
    /** `files` | `outputs` */
    val folder: String,
    val name: String,
    val relativePath: String,
    val size: Long,
    val mtime: String,
)

/** AI-drafted specification returned by `POST /bots/wizard/draft`. */
data class BotWizardProposalUi(
    val name: String,
    val slug: String,
    val tagline: String,
    val personalityMd: String,
    val purposeMd: String,
    val recommendedDisabledTools: List<String>,
    val mascotBrief: String,
)

/** Outcome of `POST /bots/wizard/mascot`. */
data class MascotGenResult(
    val ok: Boolean,
    val jobId: String = "",
    val previewUrl: String = "",
    val error: String = "",
)

/** Outcome of `POST /bots/:id/avatar/generate`. */
data class AvatarRegenResult(
    val ok: Boolean,
    val avatarUpdatedAt: String = "",
    val avatarUrl: String = "",
    val error: String = "",
)

/** Parse one bot object from `/bots` or `/bots/:id`. Null when the row lacks an id. */
fun parseBotSummary(row: JSONObject): BotSummaryUi? {
    val id = row.optText("id")
    if (id.isBlank()) return null
    val slug = row.optText("slug")
    val isPrimary = row.optBoolean("isPrimary", false) ||
        row.optInt("is_primary", 0) == 1 ||
        slug == "primary"
    val lastChatObj = row.optJSONObject("lastChat")
    val lastChat = if (lastChatObj != null && lastChatObj.optText("sessionId").isNotBlank()) {
        BotLastChatUi(
            sessionId = lastChatObj.optText("sessionId"),
            title = lastChatObj.optText("title").ifBlank { "New chat" },
            messageCount = lastChatObj.optInt("messageCount", 0).coerceAtLeast(0),
            lastActiveAt = lastChatObj.optText("lastActiveAt"),
        )
    } else {
        null
    }
    val avatarUpdatedAt = row.optText("avatarUpdatedAt").ifBlank { row.optText("avatar_updated_at") }
    val status = row.optText("status").ifBlank { "idle" }
    return BotSummaryUi(
        id = id,
        slug = slug,
        name = row.optText("name").ifBlank { if (isPrimary) "Bot Buddy" else "Bot" },
        tagline = row.optText("tagline").ifBlank { if (isPrimary) "Your all-purpose teammate" else "" },
        model = row.optText("model"),
        isPrimary = isPrimary,
        hasAvatar = row.optBoolean("hasAvatar", false),
        avatarUpdatedAt = avatarUpdatedAt,
        createdAt = row.optText("created_at").ifBlank { row.optText("createdAt") },
        lastChat = lastChat,
        status = status,
        pendingCount = row.optInt("pendingCount", 0).coerceAtLeast(0),
    )
}

/** Parse a `GET /bots` JSON array body. Tolerates corrupt bodies/entries cleanly. */
fun parseBotSummaries(body: String): List<BotSummaryUi> {
    val array = runCatching { JSONArray(body) }.getOrNull() ?: return emptyList()
    return (0 until array.length()).mapNotNull { index ->
        val row = array.optJSONObject(index) ?: return@mapNotNull null
        parseBotSummary(row)
    }
}

/** Parse a `GET /bots/:id` or `PUT /bots/:id` JSON object body. */
fun parseBotDetail(body: String): BotDetailUi? {
    val root = runCatching { JSONObject(body) }.getOrNull() ?: return null
    val summary = parseBotSummary(root) ?: return null
    val disabledArray = root.optJSONArray("disabledTools")
    val disabled = if (disabledArray != null) {
        (0 until disabledArray.length()).map { disabledArray.textAt(it) }.filter { it.isNotBlank() }
    } else {
        emptyList()
    }
    return BotDetailUi(
        summary = summary,
        personalityMd = root.optText("personalityMd"),
        purposeMd = root.optText("purposeMd"),
        disabledTools = disabled,
    )
}

/**
 * Parse a `GET /bots/:id/files` body (`{ workspacePath, files: [...] }` or bare `[...]`).
 * Entries missing folder or name are dropped.
 */
fun parseBotFiles(body: String): List<BotFileUi> {
    val array = runCatching {
        val trimmed = body.trim()
        if (trimmed.startsWith("[")) JSONArray(trimmed)
        else JSONObject(trimmed).optJSONArray("files")
    }.getOrNull() ?: return emptyList()
    return (0 until array.length()).mapNotNull { index ->
        val row = array.optJSONObject(index) ?: return@mapNotNull null
        val folder = row.optText("folder")
        val name = row.optText("name")
        if (folder.isBlank() || name.isBlank()) return@mapNotNull null
        BotFileUi(
            folder = folder,
            name = name,
            relativePath = row.optText("relativePath").ifBlank { "$folder/$name" },
            size = row.optLong("size", 0L).coerceAtLeast(0L),
            mtime = row.optText("mtime"),
        )
    }
}

/** Parse `POST /bots/wizard/questions` (`{ questions: string[], model? }`). */
fun parseWizardQuestions(body: String): List<String> {
    val root = runCatching { JSONObject(body) }.getOrNull() ?: return emptyList()
    val arr = root.optJSONArray("questions") ?: return emptyList()
    return (0 until arr.length())
        .map { arr.textAt(it).trim() }
        .filter { it.isNotEmpty() }
}

/**
 * Parse `POST /bots/wizard/draft` (`{ proposal: {...}, model? }` or unwrapped root object).
 * A5 payment tools are stripped defensively (D-MB-7: payments can never be disabled).
 */
fun parseWizardProposal(body: String): BotWizardProposalUi? {
    val root = runCatching { JSONObject(body) }.getOrNull() ?: return null
    val node = root.optJSONObject("proposal") ?: root
    val name = node.optText("name").trim()
    if (name.isEmpty() && node.optText("personalityMd").isBlank() && node.optText("purposeMd").isBlank()) {
        return null
    }
    val rawTools = node.optJSONArray("recommendedDisabledTools")
    val tools = if (rawTools != null) {
        (0 until rawTools.length())
            .map { rawTools.textAt(it).trim() }
            .filter { it.isNotEmpty() && !isPaymentEntry(it) }
            .distinct()
    } else {
        emptyList()
    }
    return BotWizardProposalUi(
        name = name.ifBlank { "Specialist Bot" },
        slug = node.optText("slug").trim(),
        tagline = node.optText("tagline").trim(),
        personalityMd = node.optText("personalityMd"),
        purposeMd = node.optText("purposeMd"),
        recommendedDisabledTools = tools,
        mascotBrief = node.optText("mascotBrief").trim(),
    )
}

/**
 * Sort and filter the bot inventory (D-MB-13):
 * - Primary bot pinned first (when matched or when query is blank).
 * - Specialists ordered by most recent conversation activity DESC (falling back to createdAt).
 * - Search query matches name, tagline, slug, or last chat title (case-insensitive).
 */
fun filterAndSortBots(bots: List<BotSummaryUi>, query: String = ""): List<BotSummaryUi> {
    val needle = query.trim().lowercase()
    val filtered = if (needle.isEmpty()) {
        bots
    } else {
        bots.filter { bot ->
            bot.name.lowercase().contains(needle) ||
                bot.tagline.lowercase().contains(needle) ||
                bot.slug.lowercase().contains(needle) ||
                (bot.lastChat?.title?.lowercase()?.contains(needle) == true)
        }
    }
    return filtered.sortedWith(
        Comparator { a, b ->
            if (a.isPrimary != b.isPrimary) return@Comparator if (a.isPrimary) -1 else 1
            val aTs = botActivitySortKey(a)
            val bTs = botActivitySortKey(b)
            bTs.compareTo(aTs)
        },
    )
}

private fun botActivitySortKey(bot: BotSummaryUi): String =
    bot.lastChat?.lastActiveAt?.takeIf { it.isNotBlank() } ?: bot.createdAt

/**
 * D-MB-13 card preview line: chat title + message count + relative timestamp, or
 * `"No chats yet"` when the bot has never had a conversation.
 */
fun formatLastChatMeta(
    lastChat: BotLastChatUi?,
    nowMs: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String {
    if (lastChat == null) return "No chats yet"
    val title = lastChat.title.ifBlank { "Untitled chat" }
    val count = if (lastChat.messageCount == 1) "1 message" else "${lastChat.messageCount} messages"
    val rel = activityRelativeTime(lastChat.lastActiveAt, nowMs, zone, locale)
    return listOf(title, count, rel).filter { it.isNotBlank() }.joinToString(" · ")
}

/** Plain-words badge for a bot's live status. */
fun botStatusLabel(status: String, pendingCount: Int): String = when {
    status == "needs_you" || pendingCount > 0 ->
        if (pendingCount > 0) "Needs you ($pendingCount)" else "Needs you"
    status == "working" -> "Working"
    else -> ""
}
