package com.botbuddy.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.botbuddy.mobile.data.ApiClient
import com.botbuddy.mobile.data.VaultBodies
import com.botbuddy.mobile.data.VaultCapture
import com.botbuddy.mobile.data.VaultCategory
import com.botbuddy.mobile.data.VaultRequestUi
import com.botbuddy.mobile.data.VaultReveal
import com.botbuddy.mobile.data.VaultRequestsStore
import com.botbuddy.mobile.data.VaultStore
import com.botbuddy.mobile.data.expiryLine
import com.botbuddy.mobile.data.expiryUrgent
import com.botbuddy.mobile.data.optText
import com.botbuddy.mobile.data.vaultKindLabel
import com.botbuddy.mobile.data.vaultListRoute
import com.botbuddy.mobile.data.vaultMatches
import com.botbuddy.mobile.data.vaultRowLine
import com.botbuddy.mobile.data.vaultRowTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Dialog + empty-state wording for one category. */
private fun vaultSingular(category: VaultCategory): String = when (category) {
    VaultCategory.LOGINS -> "login"
    VaultCategory.CARDS -> "card"
    VaultCategory.ADDRESSES -> "address"
    VaultCategory.PERSONAL -> "personal info"
    VaultCategory.NOTES -> "note"
    VaultCategory.IDS -> "ID"
}

private fun vaultEmptyText(category: VaultCategory): String =
    "Nothing saved yet. Tap + to add the first ${vaultSingular(category)}."

/** What the + button (add) or a row's Edit (edit) opened. */
private sealed interface VaultFormTarget {
    val category: VaultCategory

    data class Add(override val category: VaultCategory) : VaultFormTarget
    data class Edit(override val category: VaultCategory, val row: JSONObject) : VaultFormTarget
}

/** The row a confirm-delete dialog is standing in front of (V-13). */
private data class VaultDeleteTarget(val category: VaultCategory, val row: JSONObject)

/**
 * Hub ▸ Vault (docs/VAULT_PLAN.md §8, V-10…V-13): the six-category manager. Rows are
 * masked server-side and stay masked here — the only path to a value is the per-row
 * Reveal, whose hold-to-confirm dialog (the AlwaysAllowDialogV2 pattern) is the gate in
 * front of `POST /vault/items/:id/reveal`. Add/edit forms never prefill a secret (card
 * edits re-collect number + CVV), and every delete — vault items and addresses alike —
 * sits behind a confirm dialog. Addresses keep their own `/addresses` CRUD (D-V12) with
 * full parity (edit + delete behind the same dialogs).
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun VaultScreen(
    api: ApiClient,
    vault: VaultStore,
    onToast: (String) -> Unit,
    focusId: String? = null,
    linkLive: Boolean = true,
    pendingCount: Int = 0,
    onOpenDecisions: () -> Unit = {},
    onBack: () -> Unit = {},
    // V-14: pending capture requests — the requests list renders above the tabs and a
    // vault/<id> deep link whose id matches a request opens its capture sheet here.
    vaultRequests: VaultRequestsStore? = null,
) {
    // All state at function level — the dialogs and the top bar's + button share it.
    // Saveable where it should survive switching (the shell's SaveableStateProvider)
    // and process death: the selected tab and its search text.
    var tabIndex by rememberSaveable { mutableIntStateOf(0) }
    var search by rememberSaveable { mutableStateOf("") }
    var formTarget by remember { mutableStateOf<VaultFormTarget?>(null) }
    val category = VaultCategory.entries[tabIndex]
    val itemsByCategory by vault.items.collectAsState()
    // The fallback keeps the screen whole for a caller without the graph (house pattern).
    val fallbackRequests = remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList<VaultRequestUi>()) }
    val pendingRequests by (vaultRequests?.pending ?: fallbackRequests).collectAsState()
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var retryTrigger by remember { mutableIntStateOf(0) }
    var deleteTarget by remember { mutableStateOf<VaultDeleteTarget?>(null) }
    var revealState by remember { mutableStateOf<VaultReveal.State>(VaultReveal.State.Closed) }
    var focusedId by remember { mutableStateOf<String?>(null) }
    var captureTarget by remember { mutableStateOf<VaultRequestUi?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun refresh(target: VaultCategory) {
        try {
            val body = withContext(Dispatchers.IO) { api.request(vaultListRoute(target)) }
            vault.load(target.id, body)
            loadError = null
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (throwable: Exception) {
            loadError = throwable.message ?: "couldn't reach the laptop"
        }
    }

    // Fetch the visible tab on entry; Retry bumps the key; the link's return re-fetches
    // (F-11 pattern) so a stale list never outlives the reconnect. The requests list
    // reconciles alongside (V-14) so a request that arrived while away is listed.
    LaunchedEffect(tabIndex, retryTrigger, linkLive) {
        loading = true
        refresh(category)
        vaultRequests?.let { store ->
            runCatching {
                withContext(Dispatchers.IO) { store.load(api.request("/vault/requests")) }
            }
        }
        loading = false
    }

    // V-09/V-14: a vault/<id> deep link lands focused on its target — a PENDING REQUEST
    // opens its capture sheet here; otherwise the categories are swept once and the tab
    // holding the vault item is marked. An id that matches neither lands on this screen
    // (the requests list state) gracefully.
    LaunchedEffect(focusId) {
        if (focusId == null) return@LaunchedEffect
        vaultRequests?.let { store ->
            runCatching {
                withContext(Dispatchers.IO) { store.load(api.request("/vault/requests")) }
            }
            store.byId(focusId)?.let { request ->
                captureTarget = request
                return@LaunchedEffect
            }
        }
        for (candidate in VaultCategory.entries) {
            runCatching {
                withContext(Dispatchers.IO) { api.request(vaultListRoute(candidate)) }
            }.getOrNull()?.let { body -> vault.load(candidate.id, body) }
        }
        val home = VaultCategory.entries.firstOrNull { current ->
            vault.rows(current.id).any { it.optText("id") == focusId }
        }
        if (home != null) {
            tabIndex = VaultCategory.entries.indexOf(home)
            focusedId = focusId
        }
    }

    // V-14 round-4 fix: the open capture sheet closes on `vault.resolved` WITHOUT relying
    // on the 409 fallback — the SSE-fed store drops the request, and when this sheet's id
    // is no longer pending the sheet is torn down (a deny/fulfill from another surface,
    // the desktop, or a background expiry all land here). The sheet always renders the
    // store's CURRENT row so a reconcile refresh keeps it accurate.
    LaunchedEffect(captureTarget?.requestId, pendingRequests) {
        val target = captureTarget ?: return@LaunchedEffect
        if (pendingRequests.none { it.requestId == target.requestId }) captureTarget = null
    }

    // V-12: the reveal call fires ONLY while the machine is Requesting — a state that
    // has exactly one predecessor, a completed hold.
    LaunchedEffect(revealState) {
        val requesting = revealState as? VaultReveal.State.Requesting ?: return@LaunchedEffect
        try {
            val body = withContext(Dispatchers.IO) {
                api.request("/vault/items/${requesting.itemId}/reveal", "POST")
            }
            revealState = VaultReveal.onResult(revealState, JSONObject(body), null, System.currentTimeMillis())
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (throwable: Exception) {
            revealState = VaultReveal.onResult(
                revealState,
                null,
                throwable.message ?: "couldn't reveal",
                System.currentTimeMillis(),
            )
        }
    }

    // §8: the revealed value re-masks itself after 30 s.
    LaunchedEffect(revealState) {
        while (revealState is VaultReveal.State.Revealed) {
            delay(1_000)
            revealState = VaultReveal.onTick(revealState, System.currentTimeMillis())
        }
    }

    fun delete(target: VaultDeleteTarget) {
        val id = target.row.optText("id")
        if (id.isEmpty()) return
        val route = if (target.category == VaultCategory.ADDRESSES) "/addresses/$id" else "/vault/$id"
        scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { api.request(route, "DELETE") } }
            result.onSuccess { vault.remove(target.category.id, id) }
            onToast(if (result.isSuccess) "Deleted" else result.exceptionOrNull()?.message ?: "delete failed")
        }
    }

    fun save(target: VaultFormTarget, body: JSONObject) {
        val editing = target is VaultFormTarget.Edit
        val id = (target as? VaultFormTarget.Edit)?.row?.optText("id").orEmpty()
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    when {
                        target.category == VaultCategory.ADDRESSES && editing -> api.request("/addresses/$id", "PUT", body)
                        target.category == VaultCategory.ADDRESSES -> api.request("/addresses", "POST", body)
                        editing -> api.request("/vault/items/$id", "PUT", body)
                        else -> api.request("/vault/items", "POST", body)
                    }
                }
            }
            result.onSuccess { onToast(if (editing) "Updated" else "Saved to the vault") }
                .onFailure { onToast(it.message ?: "couldn't save") }
            formTarget = null
            refresh(target.category)
        }
    }

    // F-03: bar and content stacked in one Column — the bar is drawn first, above the
    // scroll, instead of under a full-size sibling.
    Column(modifier = Modifier.fillMaxSize()) {
        ShellTopBar(
            title = "Vault",
            linkLive = linkLive,
            pendingCount = pendingCount,
            onOpenDecisions = onOpenDecisions,
            onBack = onBack,
            trailing = {
                IconButton(
                    onClick = { formTarget = VaultFormTarget.Add(VaultCategory.entries[tabIndex]) },
                    modifier = Modifier
                        .size(48.dp)
                        .semantics { contentDescription = "Add an entry" },
                ) {
                    Icon(
                        Icons.Filled.Add,
                        contentDescription = null, // the 48 dp button itself says "Add"
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            },
        )
        // Tabs + search + list. Six category chips overflow 320 dp, so the row scrolls
        // horizontally. Above the tabs, V-14's pending capture requests: the one list
        // where every request is reachable (chat only pins its own session's card).
        Column(modifier = Modifier.weight(1f).fillMaxWidth()) {
            var requestNowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
            LaunchedEffect(pendingRequests) {
                while (pendingRequests.any { it.hasExpiry }) {
                    delay(30_000)
                    requestNowMs = System.currentTimeMillis()
                }
            }
            if (pendingRequests.isNotEmpty()) {
                VaultRequestsSection(
                    requests = pendingRequests,
                    nowMs = requestNowMs,
                    onOpen = { captureTarget = it },
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                VaultCategory.entries.forEach { entry ->
                    FilterPill(
                        label = entry.label,
                        selected = entry.id == category.id,
                        onClick = {
                            tabIndex = VaultCategory.entries.indexOf(entry)
                            search = ""
                            loading = vault.rows(entry.id).isEmpty()
                        },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text("Search ${category.label.lowercase()}") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            )
            Spacer(Modifier.height(8.dp))
            val rows = (itemsByCategory[category.id] ?: emptyList())
                .filter { vaultMatches(category, it, search) }
            if (rows.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    when {
                        loadError != null -> {
                            Text(
                                loadError ?: "",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                            OutlinedButton(onClick = { retryTrigger++ }) { Text("Retry") }
                        }
                        loading -> Text(
                            "Loading ${category.label.lowercase()}…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        search.isNotBlank() -> Text(
                            "No ${vaultSingular(category)} matches \"$search\".",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        else -> Text(
                            vaultEmptyText(category),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(rows, key = { it.optText("id") }) { row ->
                        VaultRowCard(
                            category = category,
                            row = row,
                            focused = focusedId != null && row.optText("id") == focusedId,
                            onEdit = { formTarget = VaultFormTarget.Edit(category, row) },
                            onReveal = {
                                revealState = VaultReveal.open(
                                    row.optText("id"),
                                    category.id,
                                    vaultRowTitle(category, row),
                                )
                            },
                            onDelete = { deleteTarget = VaultDeleteTarget(category, row) },
                        )
                    }
                }
            }
        }
    }

    // V-11: add/edit per kind — the dialog builds + validates the body (VaultBodies) and
    // the screen routes it (POST /vault/items, PUT /vault/items/:id, /addresses CRUD).
    formTarget?.let { target ->
        VaultFormDialog(
            target = target,
            onDismiss = { formTarget = null },
            onSave = { body -> save(target, body) },
        )
    }

    // V-13: a confirm dialog stands in front of every delete, addresses included.
    deleteTarget?.let { target ->
        val title = vaultRowTitle(target.category, target.row)
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete ${vaultSingular(target.category)}?") },
            text = {
                Text(
                    "Removes \"$title\" from the vault on the laptop — this cannot be undone.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    delete(target)
                    deleteTarget = null
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Cancel") }
            },
        )
    }

    // V-12: the hold-to-confirm reveal dialog — one session at a time, always re-masked.
    if (revealState != VaultReveal.State.Closed) {
        VaultRevealDialog(
            state = revealState,
            onHoldConfirmed = { revealState = VaultReveal.onHoldCompleted(revealState) },
            onHide = { revealState = VaultReveal.onHide(revealState) },
        )
    }

    // V-14: the capture sheet for a tapped request row or a vault/<id> deep link whose
    // id matched a pending request. Resolved elsewhere → 409/404 close it gracefully,
    // and the store-driven effect above tears it down on vault.resolved first. The
    // request passed in is the store's current row (the effect keeps captureTarget
    // pointing at a live request).
    captureTarget?.let { target ->
        VaultCaptureSheet(
            request = vaultRequests?.byId(target.requestId) ?: target,
            api = api,
            vaultRequests = vaultRequests,
            onDismiss = { captureTarget = null },
            onToast = onToast,
        )
    }
}

/**
 * The pending capture requests list (V-14): metadata-only rows — title, kind · site,
 * field NAMES, and the 30-minute countdown for background-origin requests (D-V3; chat/
 * phone-origin waits carry no expiry and show no countdown). A tap opens the capture
 * sheet. Untrusted request titles/sites render as data, never as instructions.
 */
@Composable
private fun VaultRequestsSection(
    requests: List<VaultRequestUi>,
    nowMs: Long,
    onOpen: (VaultRequestUi) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Text(
            "Buddy needs information",
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(6.dp))
        requests.forEach { request ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp)
                    .clickable(onClick = { onOpen(request) })
                    .semantics {
                        contentDescription = "Bot Buddy needs information: ${request.title}. Opens the capture sheet"
                    },
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Text(request.title, style = MaterialTheme.typography.titleSmall)
                    val where = if (request.site.isNotBlank()) " · ${request.site}" else ""
                    Text(
                        vaultKindLabel(request.kind) + where,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (request.fields.isNotEmpty()) {
                        Text(
                            "Needs: " + request.fields.joinToString(" · ") { VaultCapture.fieldLabel(it) },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    if (request.hasExpiry) {
                        expiryLine(request.expiresAt, nowMs)?.let { line ->
                            Text(
                                line,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (expiryUrgent(request.expiresAt, nowMs)) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

/** One masked row: title + masked line, then Edit / Reveal / Delete as small actions. */
@Composable
private fun VaultRowCard(
    category: VaultCategory,
    row: JSONObject,
    focused: Boolean,
    onEdit: () -> Unit,
    onReveal: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = if (focused) BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary) else null,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
            Text(
                vaultRowTitle(category, row),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.semantics { heading() },
            )
            val line = vaultRowLine(category, row)
            if (line.isNotBlank()) {
                Text(
                    line,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = onEdit) { Text("Edit") }
                if (VaultReveal.canReveal(category.id)) {
                    OutlinedButton(onClick = onReveal) { Text("Reveal") }
                }
                OutlinedButton(onClick = onDelete) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

/**
 * Add/edit per kind (V-11, §4.1 field rules). Secrets are never prefilled: the password,
 * note text, ID number and — on every card edit — the number and CVV start blank, with
 * hints that say what a blank means on an edit (the host keeps the saved DPAPI blob).
 */
@Composable
private fun VaultFormDialog(
    target: VaultFormTarget,
    onDismiss: () -> Unit,
    onSave: (JSONObject) -> Unit,
) {
    val category = target.category
    val editing = target is VaultFormTarget.Edit
    val row = (target as? VaultFormTarget.Edit)?.row ?: JSONObject()

    fun initial(key: String): String = row.optText(key)

    var site by remember(target) { mutableStateOf(initial("site")) }
    var username by remember(target) { mutableStateOf(initial("username")) }
    var password by remember(target) { mutableStateOf("") }
    var cardNumber by remember(target) { mutableStateOf("") }
    var expMonth by remember(target) { mutableStateOf(row.optInt("expMonth").takeIf { it > 0 }?.toString() ?: "") }
    var expYear by remember(target) { mutableStateOf(row.optInt("expYear").takeIf { it > 0 }?.toString() ?: "") }
    var cvv by remember(target) { mutableStateOf("") }
    var holder by remember(target) { mutableStateOf(initial("holder")) }
    var brand by remember(target) { mutableStateOf(initial("brand")) }
    var label by remember(target) { mutableStateOf(initial("label")) }
    var noteText by remember(target) { mutableStateOf("") }
    var idType by remember(target) { mutableStateOf(initial("idType")) }
    var idNumber by remember(target) { mutableStateOf("") }
    var expires by remember(target) { mutableStateOf(initial("expires")) }
    var street by remember(target) { mutableStateOf(initial("street")) }
    var streetNumber by remember(target) { mutableStateOf(initial("number")) }
    var postalCode by remember(target) { mutableStateOf(initial("postalCode")) }
    var city by remember(target) { mutableStateOf(initial("city")) }
    var country by remember(target) { mutableStateOf(initial("country")) }
    var fieldRows by remember(target) {
        val fields = row.optJSONObject("fields")
        val pairs = fields?.keys()?.asSequence()?.toList()?.sorted()
            ?.map { key -> key to fields.optText(key) }
            ?: emptyList()
        mutableStateOf(pairs)
    }
    var error by remember(target) { mutableStateOf<String?>(null) }

    fun buildBody(): JSONObject? = when (category) {
        VaultCategory.LOGINS -> VaultBodies.login(site, username, password, editing)
        VaultCategory.CARDS -> VaultBodies.card(cardNumber, expMonth, expYear, cvv, holder, brand, editing)
        VaultCategory.PERSONAL -> {
            val fields = JSONObject()
            fieldRows.forEach { (key, value) ->
                val trimmed = key.trim()
                if (trimmed.isNotEmpty()) fields.put(trimmed, value.trim())
            }
            VaultBodies.personal(label, fields)
        }
        VaultCategory.NOTES -> VaultBodies.note(label, noteText, editing)
        VaultCategory.IDS -> VaultBodies.id(label, idType, idNumber, expires, holder, editing)
        VaultCategory.ADDRESSES -> VaultBodies.address(label, street, streetNumber, postalCode, city, country)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (editing) "Edit ${vaultSingular(category)}"
                else "New ${vaultSingular(category)}",
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (category) {
                    VaultCategory.LOGINS -> {
                        FormField("Site", site, { site = it })
                        FormField("Username", username, { username = it })
                        FormField(
                            "Password",
                            password,
                            { password = it },
                            secret = true,
                            supporting = if (editing) "Leave blank to keep the saved password" else null,
                        )
                    }
                    VaultCategory.CARDS -> {
                        FormField(
                            "Card number",
                            cardNumber,
                            { cardNumber = it },
                            keyboard = KeyboardType.Number,
                            supporting = if (editing) "Re-enter the number — saved cards never echo it back" else null,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FormField("MM", expMonth, { expMonth = it }, keyboard = KeyboardType.Number, modifier = Modifier.weight(1f))
                            FormField("YYYY", expYear, { expYear = it }, keyboard = KeyboardType.Number, modifier = Modifier.weight(1f))
                            FormField("CVV", cvv, { cvv = it }, secret = true, keyboard = KeyboardType.NumberPassword, modifier = Modifier.weight(1f))
                        }
                        FormField("Holder", holder, { holder = it })
                        FormField("Brand", brand, { brand = it })
                    }
                    VaultCategory.ADDRESSES -> {
                        FormField("Label", label, { label = it })
                        FormField("Street", street, { street = it })
                        FormField("Number", streetNumber, { streetNumber = it })
                        FormField("Postal code", postalCode, { postalCode = it })
                        FormField("City", city, { city = it })
                        FormField("Country", country, { country = it })
                    }
                    VaultCategory.PERSONAL -> {
                        FormField("Label", label, { label = it })
                        Text(
                            "Fields",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        fieldRows.forEachIndexed { index, (key, value) ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                FormField(
                                    "Key",
                                    key,
                                    { newKey -> fieldRows = fieldRows.toMutableList().also { list -> list[index] = newKey to value } },
                                    modifier = Modifier.weight(1f),
                                )
                                FormField(
                                    "Value",
                                    value,
                                    { newValue -> fieldRows = fieldRows.toMutableList().also { list -> list[index] = key to newValue } },
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(
                                    onClick = {
                                        val remaining: List<Pair<String, String>> =
                                            fieldRows.filterIndexed { position, _ -> position != index }
                                        fieldRows = remaining
                                    },
                                    // No explicit size: the default IconButton is the 48 dp
                                    // touch target the sibling screens rely on.
                                    modifier = Modifier.semantics { contentDescription = "Remove field $key" },
                                ) {
                                    Icon(Icons.Filled.Close, contentDescription = null)
                                }
                            }
                        }
                        TextButton(onClick = { fieldRows = fieldRows + ("" to "") }) { Text("Add field") }
                    }
                    VaultCategory.NOTES -> {
                        FormField("Label", label, { label = it })
                        FormField(
                            "Note",
                            noteText,
                            { noteText = it },
                            secret = true,
                            supporting = if (editing) "Leave blank to keep the saved text" else null,
                        )
                    }
                    VaultCategory.IDS -> {
                        FormField("Label", label, { label = it })
                        FormField("Type", idType, { idType = it })
                        FormField(
                            "Number",
                            idNumber,
                            { idNumber = it },
                            secret = true,
                            supporting = if (editing) "Leave blank to keep the saved number" else null,
                        )
                        FormField("Expires", expires, { expires = it })
                        FormField("Holder", holder, { holder = it })
                    }
                }
                error?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val body = buildBody()
                val invalid = body?.let { VaultBodies.validate(category, it, editing) }
                if (body == null) {
                    error = "couldn't build the entry"
                } else if (invalid != null) {
                    error = invalid
                } else {
                    onSave(body)
                }
            }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

/** One labelled form row — the dialog's single field shape (§5 inputs, 14 dp corners). */
@Composable
private fun FormField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    secret: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text,
    supporting: String? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = keyboard),
        supportingText = if (supporting != null) {
            { Text(supporting) }
        } else null,
        modifier = modifier.fillMaxWidth(),
    )
}

/** One category tab (the Tasks screen's segment-chip shape): label + selected state. */
@Composable
private fun FilterPill(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
    )
}

/**
 * The hold-to-confirm reveal dialog (V-12) — the AlwaysAllowDialogV2 interaction pattern:
 * the Reveal button only opens this dialog, and only the completed 600 ms hold inside it
 * reaches `POST /vault/items/:id/reveal`. Revealed values show with the seconds until the
 * 30 s auto-mask; Hide — or anything that dismisses the dialog — re-masks immediately.
 * Every reveal is audited on the laptop with the device attribution (D-V14).
 */
@Composable
private fun VaultRevealDialog(
    state: VaultReveal.State,
    onHoldConfirmed: () -> Unit,
    onHide: () -> Unit,
) {
    when (state) {
        VaultReveal.State.Closed -> Unit
        is VaultReveal.State.Confirming -> AlertDialog(
            onDismissRequest = onHide,
            title = { Text("Reveal ${state.title}?") },
            text = {
                Column {
                    Text(
                        "Buddy will show the saved ${vaultSingular(VaultCategory.byId(state.kind) ?: VaultCategory.NOTES)}. " +
                            "It masks again when you hide it or after 30 s. The reveal is recorded on the laptop.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(16.dp))
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                        HoldToAllowButton(onConfirmed = onHoldConfirmed)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Hold to reveal",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = onHide) { Text("Cancel") } },
        )
        is VaultReveal.State.Requesting -> AlertDialog(
            onDismissRequest = onHide,
            title = { Text("Reveal ${state.title}?") },
            text = { Text("Decrypting on the laptop…") },
            confirmButton = {},
            dismissButton = { TextButton(onClick = onHide) { Text("Cancel") } },
        )
        is VaultReveal.State.Revealed -> {
            // A 1 s tick keeps the "masks again in Ns" caption honest.
            var nowMs by remember(state.revealedAtMs) { mutableStateOf(System.currentTimeMillis()) }
            androidx.compose.runtime.LaunchedEffect(state.revealedAtMs) {
                while (true) {
                    delay(1_000)
                    nowMs = System.currentTimeMillis()
                }
            }
            AlertDialog(
                onDismissRequest = onHide,
                title = { Text(state.title) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        state.rows.forEach { (name, value) ->
                            if (value.isNotBlank()) {
                                Row {
                                    Text(
                                        name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.width(96.dp),
                                    )
                                    Text(
                                        value,
                                        style = MaterialTheme.typography.bodyMedium,
                                        // Note text can be long — let it wrap.
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Masks again in ${VaultReveal.secondsLeft(state, nowMs)} s",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = onHide) { Text("Hide") }
                },
                dismissButton = {},
            )
        }
        is VaultReveal.State.Failed -> AlertDialog(
            onDismissRequest = onHide,
            title = { Text("Couldn't reveal") },
            text = { Text(state.message) },
            confirmButton = {},
            dismissButton = { TextButton(onClick = onHide) { Text("Close") } },
        )
    }
}
