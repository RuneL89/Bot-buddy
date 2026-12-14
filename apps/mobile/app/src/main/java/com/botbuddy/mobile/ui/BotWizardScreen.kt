package com.botbuddy.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.botbuddy.mobile.data.ApiClient
import com.botbuddy.mobile.data.BotSummaryUi
import com.botbuddy.mobile.data.BotsStore
import com.botbuddy.mobile.data.MascotGenResult
import com.botbuddy.mobile.data.McpServerUi
import com.botbuddy.mobile.data.ModelOption
import com.botbuddy.mobile.data.Mood
import com.botbuddy.mobile.data.SkillsTools
import com.botbuddy.mobile.data.ToolFlip
import com.botbuddy.mobile.data.parseMcpServers
import com.botbuddy.mobile.data.parseModelOptions
import com.botbuddy.mobile.data.serverEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * AI-Driven 5-Step Bot Setup Wizard (docs/MULTI_BOT_PLAN.md §7, D-MB-7/D-MB-8):
 * 1. Pitch + optional name + required explicit model (from `/models`).
 * 2. AI clarifying questions (`POST /bots/wizard/questions`), skippable.
 * 3. AI-drafted editable Name, Tagline, `personality.md`, `purpose.md`, and MCP tool toggles
 *    (A5 payment tools locked).
 * 4. ArtCraft PhotoCraft custom mascot (`POST /bots/wizard/mascot`) with Approve, Regenerate,
 *    Request tweaks, or Skip & use default mascot (regenerate later).
 * 5. Review summary + Create bot (`POST /bots`), then open the new bot in Chat.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BotWizardScreen(
    api: ApiClient,
    botsStore: BotsStore,
    linkLive: Boolean,
    pendingCount: Int,
    onOpenDecisions: () -> Unit,
    onBack: () -> Unit,
    onCreated: (BotSummaryUi) -> Unit,
    onToast: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()

    var step by rememberSaveable { mutableIntStateOf(1) }

    // Step 1 state
    var optionalName by rememberSaveable { mutableStateOf("") }
    var pitch by rememberSaveable { mutableStateOf("") }
    var modelRef by rememberSaveable { mutableStateOf("") }
    var models by remember { mutableStateOf<List<ModelOption>>(emptyList()) }
    var modelsError by remember { mutableStateOf("") }
    var modelsOpen by remember { mutableStateOf(false) }

    // Step 2 state
    var questions by remember { mutableStateOf<List<String>>(emptyList()) }
    val answers = remember { mutableStateListOf<String>() }
    var questionsLoading by remember { mutableStateOf(false) }
    var questionsError by remember { mutableStateOf<String?>(null) }

    // Step 3 state
    var draftLoading by remember { mutableStateOf(false) }
    var draftError by remember { mutableStateOf<String?>(null) }
    var botName by rememberSaveable { mutableStateOf("") }
    var botSlug by rememberSaveable { mutableStateOf("") }
    var botTagline by rememberSaveable { mutableStateOf("") }
    var personalityMd by rememberSaveable { mutableStateOf("") }
    var purposeMd by rememberSaveable { mutableStateOf("") }
    var mascotBrief by rememberSaveable { mutableStateOf("") }
    var disabledTools by remember { mutableStateOf<List<String>>(emptyList()) }
    var mcpServers by remember { mutableStateOf<List<McpServerUi>>(emptyList()) }

    // Step 4 state
    var mascotLoading by remember { mutableStateOf(false) }
    var mascotResult by remember { mutableStateOf<MascotGenResult?>(null) }
    var mascotJobId by rememberSaveable { mutableStateOf<String?>(null) }
    var mascotPreviewUrl by rememberSaveable { mutableStateOf<String?>(null) }
    var mascotSkipped by rememberSaveable { mutableStateOf(false) }
    var tweakInput by rememberSaveable { mutableStateOf("") }

    // Step 5 state
    var creating by remember { mutableStateOf(false) }
    var createError by remember { mutableStateOf<String?>(null) }

    fun fetchModels() {
        scope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) { parseModelOptions(api.request("/models")) }
                models = loaded
                modelsError = ""
            } catch (error: Exception) {
                modelsError = error.message ?: "couldn't load models"
            }
        }
    }

    fun fetchMcpServers() {
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { parseMcpServers(api.request("/zcode/mcp")) }
            }.onSuccess { mcpServers = it }
        }
    }

    LaunchedEffect(Unit) {
        fetchModels()
        fetchMcpServers()
    }

    fun loadQuestions() {
        questionsLoading = true
        questionsError = null
        scope.launch {
            try {
                val list = withContext(Dispatchers.IO) {
                    botsStore.wizardQuestions(
                        api = api,
                        pitch = pitch,
                        name = optionalName.ifBlank { null },
                        model = modelRef.ifBlank { null },
                    )
                }
                questions = list
                answers.clear()
                repeat(list.size) { answers.add("") }
            } catch (error: Exception) {
                questionsError = error.message ?: "couldn't generate clarifying questions"
            } finally {
                questionsLoading = false
            }
        }
    }

    fun generateDraft(includeAnswers: Boolean) {
        step = 3
        draftLoading = true
        draftError = null
        scope.launch {
            try {
                val pairs = if (includeAnswers) {
                    questions.mapIndexed { idx, q -> q to answers.getOrElse(idx) { "" } }
                } else {
                    emptyList()
                }
                val proposal = withContext(Dispatchers.IO) {
                    botsStore.wizardDraft(
                        api = api,
                        pitch = pitch,
                        name = optionalName.ifBlank { null },
                        model = modelRef.ifBlank { null },
                        answers = pairs,
                    )
                }
                botName = proposal.name
                botSlug = proposal.slug
                botTagline = proposal.tagline
                personalityMd = proposal.personalityMd
                purposeMd = proposal.purposeMd
                mascotBrief = proposal.mascotBrief
                disabledTools = proposal.recommendedDisabledTools
            } catch (error: Exception) {
                draftError = error.message ?: "couldn't draft bot specification"
            } finally {
                draftLoading = false
            }
        }
    }

    fun generateMascot(tweak: String? = null) {
        if (mascotLoading) return
        mascotLoading = true
        mascotSkipped = false
        mascotResult = null
        scope.launch {
            try {
                val res = withContext(Dispatchers.IO) {
                    botsStore.wizardMascot(
                        api = api,
                        name = botName.ifBlank { optionalName.ifBlank { "Specialist Bot" } },
                        tagline = botTagline.ifBlank { null },
                        personalityMd = personalityMd,
                        purposeMd = purposeMd,
                        mascotBrief = mascotBrief.ifBlank { null },
                        model = modelRef.ifBlank { null },
                        tweak = tweak?.ifBlank { null },
                    )
                }
                mascotResult = res
                if (res.ok && res.jobId.isNotBlank()) {
                    mascotJobId = res.jobId
                    mascotPreviewUrl = res.previewUrl
                }
            } catch (error: Exception) {
                mascotResult = MascotGenResult(
                    ok = false,
                    error = error.message ?: "mascot generation failed or timed out",
                )
            } finally {
                mascotLoading = false
            }
        }
    }

    fun submitCreate() {
        if (creating) return
        creating = true
        createError = null
        scope.launch {
            try {
                val created = withContext(Dispatchers.IO) {
                    botsStore.createBot(
                        api = api,
                        name = botName.trim(),
                        slug = botSlug.ifBlank { null },
                        tagline = botTagline.ifBlank { null },
                        model = modelRef.trim(),
                        personalityMd = personalityMd,
                        purposeMd = purposeMd,
                        disabledTools = disabledTools,
                        mascotJobId = mascotJobId,
                    )
                }
                onToast("Created ${created.name}")
                onCreated(created)
            } catch (error: Exception) {
                createError = error.message ?: "failed to create bot"
            } finally {
                creating = false
            }
        }
    }

    val stepTitle = when (step) {
        1 -> "Step 1 of 5 · Pitch & Model"
        2 -> "Step 2 of 5 · Clarifying Questions"
        3 -> "Step 3 of 5 · Review & Tools"
        4 -> "Step 4 of 5 · Custom Mascot"
        else -> "Step 5 of 5 · Create Bot"
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
        ShellTopBar(
            title = "New bot",
            linkLive = linkLive,
            pendingCount = pendingCount,
            onOpenDecisions = onOpenDecisions,
            onBack = onBack,
        )
        Text(
            stepTitle,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.secondary,
            modifier = Modifier.padding(top = 4.dp, bottom = 6.dp).semantics { heading() },
        )
        LinearProgressIndicator(
            progress = { step / 5f },
            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(4.dp)),
        )
        Spacer(Modifier.height(12.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (step) {
                1 -> {
                    Text(
                        "Describe the specialist bot you want. Pick an explicit model for it — you can always adjust it later.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = optionalName,
                        onValueChange = { optionalName = it.take(60) },
                        label = { Text("Bot name (optional)") },
                        placeholder = { Text("e.g. Tax Coach, Trip Planner, Paper Reader") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = pitch,
                        onValueChange = { pitch = it },
                        label = { Text("What should this bot be great at? *") },
                        placeholder = { Text("Explain its role, tone, workflows, and what outputs it should create…") },
                        minLines = 4,
                        maxLines = 8,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(
                            1.dp,
                            if (modelRef.isBlank()) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text("Explicit model *", style = MaterialTheme.typography.labelMedium)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                models.firstOrNull { it.ref == modelRef }?.label
                                    ?: modelRef.ifBlank { "No model selected yet" },
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (modelRef.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (modelsError.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(modelsError, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                            }
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = {
                                    if (models.isEmpty()) fetchModels()
                                    modelsOpen = true
                                },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(if (modelRef.isBlank()) "Choose model" else "Change model")
                            }
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Button(
                            onClick = {
                                step = 2
                                loadQuestions()
                            },
                            enabled = pitch.isNotBlank() && modelRef.isNotBlank(),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        ) {
                            Text("Ask clarifying Qs →")
                        }
                    }
                    TextButton(
                        onClick = { generateDraft(includeAnswers = false) },
                        enabled = pitch.isNotBlank() && modelRef.isNotBlank(),
                        modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp),
                    ) {
                        Text("Skip questions & draft now")
                    }
                }

                2 -> {
                    when {
                        questionsLoading -> {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    CircularProgressIndicator()
                                    Spacer(Modifier.height(10.dp))
                                    Text(
                                        "Thinking of 2–4 sharp questions for your bot…",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        questionsError != null -> {
                            Text(
                                "Couldn't generate questions — $questionsError",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { loadQuestions() }) { Text("Retry") }
                                Button(onClick = { generateDraft(includeAnswers = false) }) {
                                    Text("Skip & draft now")
                                }
                            }
                        }
                        else -> {
                            Text(
                                "Answer any questions you like to sharpen personality.md and purpose.md, or skip straight to drafting.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            questions.forEachIndexed { index, question ->
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Text(
                                            "${index + 1}. $question",
                                            style = MaterialTheme.typography.titleSmall,
                                        )
                                        Spacer(Modifier.height(6.dp))
                                        OutlinedTextField(
                                            value = answers.getOrElse(index) { "" },
                                            onValueChange = { value ->
                                                while (answers.size <= index) answers.add("")
                                                answers[index] = value
                                            },
                                            placeholder = { Text("Your answer (optional)…") },
                                            minLines = 2,
                                            maxLines = 4,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                }
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedButton(
                                    onClick = { step = 1 },
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) { Text("← Back") }
                                OutlinedButton(
                                    onClick = { generateDraft(includeAnswers = false) },
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) { Text("Skip & draft now") }
                                Button(
                                    onClick = { generateDraft(includeAnswers = true) },
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) { Text("Draft with AI →") }
                            }
                        }
                    }
                }

                3 -> {
                    when {
                        draftLoading -> {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    CircularProgressIndicator()
                                    Spacer(Modifier.height(10.dp))
                                    Text(
                                        "Drafting name, personality.md, purpose.md, and tool permissions…",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        draftError != null -> {
                            Text(
                                "Draft failed — $draftError",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { step = 2 }) { Text("← Back") }
                                Button(onClick = { generateDraft(includeAnswers = answers.any { it.isNotBlank() }) }) {
                                    Text("Retry draft")
                                }
                            }
                        }
                        else -> {
                            OutlinedTextField(
                                value = botName,
                                onValueChange = { botName = it.take(60) },
                                label = { Text("Bot name *") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = botTagline,
                                onValueChange = { botTagline = it.take(120) },
                                label = { Text("Tagline") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = personalityMd,
                                onValueChange = { personalityMd = it },
                                label = { Text("personality.md") },
                                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                minLines = 5,
                                maxLines = 12,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = purposeMd,
                                onValueChange = { purposeMd = it },
                                label = { Text("purpose.md") },
                                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                minLines = 5,
                                maxLines = 12,
                                modifier = Modifier.fillMaxWidth(),
                            )

                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        "Recommended MCP tools",
                                        style = MaterialTheme.typography.titleSmall,
                                        modifier = Modifier.semantics { heading() },
                                    )
                                    Text(
                                        "Turn off toolsets this specialist doesn't need. Payments always stay carded.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    // Locked A5 payment row (D-MB-7 / D-SP-2)
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(MaterialTheme.colorScheme.surfaceVariant)
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("Payment tools (A5)", style = MaterialTheme.typography.bodyMedium)
                                            Text(
                                                "Always on · carded",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.tertiary,
                                            )
                                        }
                                        Switch(
                                            checked = true,
                                            onCheckedChange = null,
                                            enabled = false,
                                            modifier = Modifier.semantics {
                                                contentDescription = "Payment tools are always carded and cannot be toggled"
                                            },
                                        )
                                    }
                                    for (server in mcpServers) {
                                        val entry = serverEntry(server.name)
                                        val isEnabled = entry !in disabledTools
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(server.name, style = MaterialTheme.typography.bodyMedium)
                                                Text(
                                                    if (isEnabled) "Enabled for this bot" else "Disabled",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                            Switch(
                                                checked = isEnabled,
                                                onCheckedChange = { wantEnabled ->
                                                    when (val flipped = SkillsTools.flip(disabledTools, entry, wantEnabled)) {
                                                        is ToolFlip.Applied -> disabledTools = flipped.next
                                                        is ToolFlip.Refused -> onToast(flipped.reason)
                                                    }
                                                },
                                                modifier = Modifier.semantics {
                                                    contentDescription = "Toggle ${server.name} for this bot"
                                                },
                                            )
                                        }
                                    }
                                }
                            }

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                OutlinedButton(
                                    onClick = { step = 2 },
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) { Text("← Back") }
                                Button(
                                    onClick = {
                                        step = 4
                                        generateMascot(tweak = null)
                                    },
                                    enabled = botName.trim().isNotEmpty(),
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                ) { Text("Draw mascot →") }
                            }
                        }
                    }
                }

                4 -> {
                    Text(
                        "ArtCraft PhotoCraft draws a custom themed mascot over Bot Buddy's silhouette.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            when {
                                mascotLoading -> {
                                    CircularProgressIndicator(modifier = Modifier.size(48.dp))
                                    Text(
                                        "Drawing custom mascot with PhotoCraft…",
                                        style = MaterialTheme.typography.titleSmall,
                                    )
                                    Text(
                                        "This runs locally on your laptop and can take up to a minute.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                mascotResult?.ok == true && !mascotPreviewUrl.isNullOrBlank() -> {
                                    BotAvatar(
                                        api = api,
                                        size = 148.dp,
                                        previewUrl = mascotPreviewUrl,
                                        isPrimary = false,
                                        hasAvatar = true,
                                        contentDescription = "Custom mascot preview for $botName",
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Button(
                                            onClick = { step = 5 },
                                            modifier = Modifier.heightIn(min = 48.dp),
                                        ) { Text("Approve mascot →") }
                                        OutlinedButton(
                                            onClick = { generateMascot(tweak = null) },
                                            enabled = !mascotLoading,
                                            modifier = Modifier.heightIn(min = 48.dp),
                                        ) { Text("Regenerate") }
                                    }
                                    OutlinedTextField(
                                        value = tweakInput,
                                        onValueChange = { tweakInput = it },
                                        label = { Text("Request tweaks (optional)") },
                                        placeholder = { Text("e.g. Add glasses and a green notebook") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    OutlinedButton(
                                        onClick = {
                                            val req = tweakInput.trim()
                                            tweakInput = ""
                                            generateMascot(tweak = req)
                                        },
                                        enabled = !mascotLoading && tweakInput.isNotBlank(),
                                        modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp),
                                    ) { Text("Apply tweaks") }
                                }
                                mascotSkipped -> {
                                    BuddyMascot(mood = Mood.IDLE, size = 96.dp, animated = false)
                                    Text(
                                        "Using default mascot — regenerate later in Bot Settings",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        OutlinedButton(
                                            onClick = { generateMascot(tweak = null) },
                                            enabled = !mascotLoading,
                                            modifier = Modifier.heightIn(min = 48.dp),
                                        ) { Text("Regenerate") }
                                        Button(
                                            onClick = { step = 5 },
                                            modifier = Modifier.heightIn(min = 48.dp),
                                        ) { Text("Continue without mascot") }
                                    }
                                }
                                else -> {
                                    BuddyMascot(mood = Mood.CONCERNED, size = 96.dp, animated = false)
                                    Text(
                                        mascotResult?.error?.ifBlank { null } ?: "Mascot couldn't be generated right now.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                    OutlinedButton(
                                        onClick = { generateMascot(tweak = null) },
                                        enabled = !mascotLoading,
                                        modifier = Modifier.heightIn(min = 48.dp),
                                    ) { Text("Retry PhotoCraft") }
                                }
                            }
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        OutlinedButton(
                            onClick = { step = 3 },
                            enabled = !mascotLoading,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text("← Back") }
                        TextButton(
                            onClick = {
                                mascotJobId = null
                                mascotPreviewUrl = null
                                mascotResult = null
                                mascotSkipped = true
                                step = 5
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        ) {
                            Text("Skip & use default mascot (regenerate later)")
                        }
                    }
                }

                else -> {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (!mascotPreviewUrl.isNullOrBlank() && !mascotJobId.isNullOrBlank()) {
                                    BotAvatar(
                                        api = api,
                                        size = 64.dp,
                                        previewUrl = mascotPreviewUrl,
                                        isPrimary = false,
                                        hasAvatar = true,
                                    )
                                } else {
                                    BuddyMascot(mood = Mood.HAPPY, size = 64.dp, animated = false)
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(botName.ifBlank { "Specialist Bot" }, style = MaterialTheme.typography.titleLarge)
                                    if (botTagline.isNotBlank()) {
                                        Text(
                                            botTagline,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                            Text(
                                "Model: ${models.firstOrNull { it.ref == modelRef }?.label ?: modelRef}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                "PC folder: Documents\\Bot Buddy\\Bots\\${botSlug.ifBlank { botName.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-') }}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                if (disabledTools.isEmpty()) "All installed MCP servers enabled"
                                else "${disabledTools.size} MCP toolset(s) disabled",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (mascotJobId == null) {
                                Text(
                                    "Mascot: Default Buddy (you can generate a custom one later in Bot Settings)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    if (createError != null) {
                        Text(
                            "Couldn't create bot — $createError",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        OutlinedButton(
                            onClick = { step = 4 },
                            enabled = !creating,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text("← Back") }
                        Button(
                            onClick = { submitCreate() },
                            enabled = !creating && botName.trim().isNotEmpty() && modelRef.trim().isNotEmpty(),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        ) {
                            Text(if (creating) "Creating…" else "Create bot")
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    if (modelsOpen) {
        ModelSheet(
            models = models,
            modelRef = modelRef,
            modelsError = modelsError,
            allowAutomatic = false,
            onPick = {
                modelRef = it
                modelsOpen = false
            },
            onRetry = { fetchModels() },
            onDismiss = { modelsOpen = false },
        )
    }
}
