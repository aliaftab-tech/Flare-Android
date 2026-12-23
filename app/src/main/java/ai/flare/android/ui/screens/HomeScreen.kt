package ai.flare.android.ui.screens

import ai.flare.android.safety.ApprovalRequest
import ai.flare.android.ui.FeedItem
import ai.flare.android.ui.FlareUiState
import ai.flare.android.ui.components.FlareMascot
import ai.flare.android.ui.theme.FlareColors
import ai.flare.android.voice.VoiceSessionState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    uiState: FlareUiState,
    onStartVoice: () -> Unit,
    onStopAction: () -> Unit,
    onEndSession: () -> Unit,
    onSubmitTyped: (String) -> Unit,
    onApprove: () -> Unit,
    onDeny: () -> Unit,
    onOpenSettings: () -> Unit
) {
    var typedInput by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FlareMascot(state = uiState.sessionState, size = 40.dp)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("Flare", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            StatusPill(state = uiState.sessionState)
                        }
                    }
                },
                actions = {
                    TextButton(onClick = onOpenSettings) {
                        Text("Settings")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            if (!uiState.hasApiKey) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = FlareColors.HoldAmber.copy(alpha = 0.16f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Add your ${uiState.selectedVendor.displayName} API key in Settings to start.",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onOpenSettings) {
                            Text("Configure")
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }

            if (uiState.statusNotice.isNotBlank()) {
                Text(
                    text = uiState.statusNotice,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
            }

            if (uiState.partialTranscript.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                ) {
                    Text(
                        text = "Heard: ${uiState.partialTranscript}",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            // Conversation & verified outcome feed
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (uiState.feed.isEmpty()) {
                    item {
                        EmptyWelcomeCard(vendorName = uiState.selectedVendor.displayName)
                    }
                }
                items(uiState.feed, key = { it.id }) { item ->
                    FeedBubble(item = item)
                }
            }

            // Explicit approval card for consequential actions (draft email / SMS / share)
            uiState.pendingApproval?.let { req ->
                Spacer(Modifier.height(8.dp))
                ApprovalCard(request = req, onApprove = onApprove, onDeny = onDeny)
            }

            Spacer(Modifier.height(10.dp))

            // Primary voice controls: Start Voice | Stop Action | End Session
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onStartVoice,
                    modifier = Modifier.weight(1.3f),
                    colors = ButtonDefaults.buttonColors(containerColor = FlareColors.FlameOrange)
                ) {
                    Text(
                        if (uiState.sessionState == VoiceSessionState.LISTENING) "Listening…" else "Speak"
                    )
                }
                FilledTonalButton(
                    onClick = onStopAction,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Stop Action")
                }
                OutlinedButton(
                    onClick = onEndSession,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("End Session")
                }
            }

            Spacer(Modifier.height(8.dp))

            // Typed command bar (supports Urdu/Roman Urdu & English)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = typedInput,
                    onValueChange = { typedInput = it },
                    placeholder = { Text("Command likhein (Roman Urdu / English)…") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp)
                )
                Button(
                    onClick = {
                        val cmd = typedInput.trim()
                        if (cmd.isNotEmpty()) {
                            typedInput = ""
                            onSubmitTyped(cmd)
                        }
                    }
                ) {
                    Text("Send")
                }
            }
        }
    }
}

@Composable
private fun StatusPill(state: VoiceSessionState) {
    val dotColor = when (state) {
        VoiceSessionState.LISTENING -> FlareColors.FlameOrange
        VoiceSessionState.THINKING, VoiceSessionState.WORKING -> FlareColors.FlameCoral
        VoiceSessionState.AWAITING_APPROVAL -> FlareColors.HoldAmber
        VoiceSessionState.ERROR -> FlareColors.CutawayRed
        VoiceSessionState.SESSION_ENDED -> MaterialTheme.colorScheme.onSurfaceVariant
        VoiceSessionState.IDLE -> FlareColors.LandedGreen
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = state.label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun EmptyWelcomeCard(vendorName: String) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Flare for Android", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                text = "Voice-first AI assistant powered by $vendorName. Try opening an installed app, searching the web, drafting an email or AI prompt, adjusting media volume, or setting an alarm — in Roman Urdu or English.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "Play-compliant: uses official Android intents & APIs only (no AccessibilityService).",
                style = MaterialTheme.typography.labelSmall,
                color = FlareColors.LandedGreen
            )
        }
    }
}

@Composable
private fun FeedBubble(item: FeedItem) {
    val bg = if (item.isUser) {
        FlareColors.FlameOrange.copy(alpha = 0.16f)
    } else {
        MaterialTheme.colorScheme.surface
    }
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = bg),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = if (item.isUser) "You" else "Flare",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (item.isUser) FlareColors.FlameOrange else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(text = item.text, style = MaterialTheme.typography.bodyMedium)
            item.outcomes.forEach { out ->
                val badgeColor = when {
                    out.unsupported -> FlareColors.HoldAmber
                    out.ok && out.subtaskVerified -> FlareColors.LandedGreen
                    else -> FlareColors.CutawayRed
                }
                val badgeText = when {
                    out.unsupported -> "Android limit: not supported without Accessibility"
                    out.ok && out.subtaskVerified -> "Verified"
                    else -> "Unverified / Not completed"
                }
                Text(
                    text = "$badgeText • ${out.summary}",
                    style = MaterialTheme.typography.labelSmall,
                    color = badgeColor
                )
            }
            if (!item.isUser && item.latencyMs > 0L) {
                Text(
                    text = "${item.latencyMs} ms",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ApprovalCard(
    request: ApprovalRequest,
    onApprove: () -> Unit,
    onDeny: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = FlareColors.HoldAmber.copy(alpha = 0.15f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = request.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = FlareColors.HoldAmber
            )
            Text(text = request.summary, style = MaterialTheme.typography.bodySmall)
            if (request.isReplyAllOrMultiRecipient) {
                Text(
                    text = "WARNING: Reply-All selected — double-check recipients before continuing.",
                    style = MaterialTheme.typography.labelSmall,
                    color = FlareColors.CutawayRed,
                    fontWeight = FontWeight.Bold
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onApprove,
                    colors = ButtonDefaults.buttonColors(containerColor = FlareColors.LandedGreen),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Approve")
                }
                OutlinedButton(
                    onClick = onDeny,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Cancel")
                }
            }
        }
    }
}
