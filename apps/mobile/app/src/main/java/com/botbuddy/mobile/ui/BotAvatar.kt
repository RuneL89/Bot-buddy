package com.botbuddy.mobile.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.botbuddy.mobile.data.ApiClient
import com.botbuddy.mobile.data.BotSummaryUi
import com.botbuddy.mobile.data.Mood

/**
 * Shared Coil [ImageLoader] backed by [ApiClient.imageClient] so every custom mascot load
 * attaches `Authorization: Bearer ...` and `X-BB-Device` headers and reuses one decoded
 * memory cache across the bot inventory, chat transcript, wizard, and badges.
 */
private object BotImageLoaderCache {
    @Volatile
    private var cachedApi: ApiClient? = null

    @Volatile
    private var cachedLoader: ImageLoader? = null

    fun get(context: Context, api: ApiClient): ImageLoader {
        val current = cachedLoader
        if (current != null && cachedApi === api) return current
        return synchronized(this) {
            val again = cachedLoader
            if (again != null && cachedApi === api) again
            else {
                val created = ImageLoader.Builder(context.applicationContext)
                    .okHttpClient(api.imageClient)
                    .crossfade(true)
                    .build()
                cachedApi = api
                cachedLoader = created
                created
            }
        }
    }
}

/**
 * Renders a bot's custom ArtCraft PhotoCraft PNG mascot via Coil with device-authenticated
 * headers, falling back cleanly to [BuddyMascot] (with live mood/animation support) for the
 * primary Bot Buddy, when `hasAvatar == false`, while loading, or on any network/404 failure.
 */
@Composable
fun BotAvatar(
    api: ApiClient,
    size: Dp,
    bot: BotSummaryUi? = null,
    botId: String = bot?.id.orEmpty(),
    hasAvatar: Boolean = bot?.hasAvatar ?: false,
    avatarUpdatedAt: String = bot?.avatarUpdatedAt.orEmpty(),
    isPrimary: Boolean = bot?.isPrimary ?: (botId.isBlank()),
    previewUrl: String? = null,
    mood: Mood = Mood.IDLE,
    animated: Boolean = false,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val imageUrl = remember(api, botId, hasAvatar, avatarUpdatedAt, isPrimary, previewUrl) {
        when {
            !previewUrl.isNullOrBlank() -> api.resolveUrl(previewUrl)
            !isPrimary && hasAvatar && botId.isNotBlank() -> api.botAvatarUrl(botId, avatarUpdatedAt)
            else -> null
        }
    }

    if (imageUrl == null) {
        BuddyMascot(
            mood = mood,
            size = size,
            animated = animated,
            modifier = modifier,
            onClick = onClick,
        )
        return
    }

    val context = LocalContext.current
    val loader = remember(context, api) { BotImageLoaderCache.get(context, api) }
    var failed by remember(imageUrl) { mutableStateOf(false) }
    var loaded by remember(imageUrl) { mutableStateOf(false) }

    if (failed) {
        BuddyMascot(
            mood = mood,
            size = size,
            animated = animated,
            modifier = modifier,
            onClick = onClick,
        )
        return
    }

    val boxMod = modifier
        .size(size)
        .clip(CircleShape)
        .background(MaterialTheme.colorScheme.surfaceVariant)
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)

    Box(modifier = boxMod, contentAlignment = Alignment.Center) {
        if (!loaded) {
            BuddyMascot(mood = mood, size = size, animated = false)
        }
        AsyncImage(
            model = ImageRequest.Builder(context)
                .data(imageUrl)
                .crossfade(true)
                .build(),
            imageLoader = loader,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            onSuccess = { loaded = true },
            onError = { failed = true },
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/**
 * Compact pill badge identifying which bot owns an item across Tasks, Activity, Approvals,
 * and Routines (D-MB-11). Renders the bot's custom avatar (16 dp) alongside its name.
 */
@Composable
fun BotBadge(
    botName: String,
    api: ApiClient,
    bot: BotSummaryUi? = null,
    botId: String = bot?.id.orEmpty(),
    avatarUpdatedAt: String = bot?.avatarUpdatedAt.orEmpty(),
    modifier: Modifier = Modifier,
) {
    if (botName.isBlank()) return
    val isPrimary = bot?.isPrimary ?: (botName.equals("Buddy", ignoreCase = true) || botName.equals("Bot Buddy", ignoreCase = true))
    val hasAvatar = bot?.hasAvatar ?: avatarUpdatedAt.isNotBlank()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 8.dp, vertical = 2.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = "Bot $botName"
            },
    ) {
        BotAvatar(
            api = api,
            size = 16.dp,
            botId = botId,
            hasAvatar = hasAvatar,
            avatarUpdatedAt = avatarUpdatedAt,
            isPrimary = isPrimary,
        )
        Spacer(Modifier.width(5.dp))
        Text(
            botName,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
