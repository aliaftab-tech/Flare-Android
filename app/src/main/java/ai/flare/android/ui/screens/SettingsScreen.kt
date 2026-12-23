package ai.flare.android.ui.screens

import ai.flare.android.providers.ProviderVendor
import ai.flare.android.ui.FlareUiState
import ai.flare.android.ui.theme.FlareColors
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    uiState: FlareUiState,
    onSaveProvider: (ProviderVendor, String, String, String) -> Unit,
    onClearApiKey: () -> Unit,
    onSelectLanguage: (String) -> Unit,
    onSelectTheme: (Boolean?) -> Unit,
    onToggleSpeakReplies: (Boolean) -> Unit,
    onRequestScreenAwareness: () -> Unit,
    onRevokeScreenAwareness: () -> Unit,
    onBack: () -> Unit
) {
    var vendor by remember(uiState.selectedVendor) { mutableStateOf(uiState.selectedVendor) }
    var apiKeyInput by remember { mutableStateOf("") }
    var modelInput by remember(uiState.modelName) { mutableStateOf(uiState.modelName) }
    var baseUrlInput by remember(uiState.customBaseUrl) { mutableStateOf(uiState.customBaseUrl) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Flare Settings") },
                navigationIcon = {
                    TextButton(onClick = onBack) { Text("Back") }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("AI Provider (BYOK — Stored in Android Keystore)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)

            // Provider chips
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ProviderVendor.entries.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        row.forEach { v ->
                            FilterChip(
                                selected = vendor == v,
                                onClick = {
                                    vendor = v
                                    modelInput = v.defaultModel
                                },
                                label = { Text(v.displayName) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            if (vendor.requiresKey) {
                OutlinedTextField(
                    value = apiKeyInput,
                    onValueChange = { apiKeyInput = it },
                    label = { Text(if (uiState.hasApiKey) "Replace API Key (saved)" else "Paste ${vendor.displayName} API Key") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            OutlinedTextField(
                value = modelInput,
                onValueChange = { modelInput = it },
                label = { Text("Model ID") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            if (vendor == ProviderVendor.OPENAI_COMPATIBLE) {
                OutlinedTextField(
                    value = baseUrlInput,
                    onValueChange = { baseUrlInput = it },
                    label = { Text("Custom OpenAI-Compatible Base URL") },
                    placeholder = { Text("http://192.168.1.10:11434/v1") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = {
                        onSaveProvider(vendor, apiKeyInput, modelInput, baseUrlInput)
                        apiKeyInput = ""
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = FlareColors.FlameOrange),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Save Provider")
                }
                if (vendor.requiresKey && uiState.hasApiKey) {
                    OutlinedButton(onClick = onClearApiKey) {
                        Text("Clear Key")
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
            Text("Language & Voice", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = uiState.preferredLanguage == "roman_urdu",
                    onClick = { onSelectLanguage("roman_urdu") },
                    label = { Text("Roman Urdu (Default)") }
                )
                FilterChip(
                    selected = uiState.preferredLanguage == "english",
                    onClick = { onSelectLanguage("english") },
                    label = { Text("English") }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Speak Flare replies (TTS)", style = MaterialTheme.typography.bodyMedium)
                    Text("Read concise replies aloud after actions", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = uiState.speakReplies, onCheckedChange = onToggleSpeakReplies)
            }

            Text("Appearance", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = uiState.darkThemeOverride == null, onClick = { onSelectTheme(null) }, label = { Text("System") })
                FilterChip(selected = uiState.darkThemeOverride == true, onClick = { onSelectTheme(true) }, label = { Text("Dark") })
                FilterChip(selected = uiState.darkThemeOverride == false, onClick = { onSelectTheme(false) }, label = { Text("Light") })
            }

            Text("Optional Screen Awareness (MediaProjection)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "When explicitly enabled, Flare captures a single in-memory snapshot during your active turn (never saved to disk, respects Android FLAG_SECURE screens, and auto-stops when your voice session ends).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (uiState.screenAwarenessEnabled) {
                        OutlinedButton(onClick = onRevokeScreenAwareness) {
                            Text("Stop Screen Awareness")
                        }
                    } else {
                        Button(onClick = onRequestScreenAwareness) {
                            Text("Enable Screen Awareness")
                        }
                    }
                }
            }

            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Privacy & Google Play Compliance", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "• Flare Android is free & MIT open-source; you supply your own provider key (provider usage/billing rules apply).\n" +
                            "• No AccessibilityService, no hidden background listening, no silent sending of emails/SMS.\n" +
                            "• Keys are encrypted locally via Android Keystore (AES256-GCM).",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}
