package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.ShowroomSettings
import com.example.renderer.ShowroomBackdrop
import com.example.ui.theme.BrushedTitaniumBorder
import com.example.ui.theme.CarbonCard
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.ChampagneGoldDark
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.PlatinumText
import com.example.ui.theme.RossoCrimson
import com.example.ui.theme.SteelText

@Composable
fun SettingsScreen(
    settings: ShowroomSettings,
    onSelectFolder: () -> Unit,
    onPreferHiLodChange: (Boolean) -> Unit,
    onAutoRotateChange: (Boolean) -> Unit,
    onBackdropChange: (ShowroomBackdrop) -> Unit,
    onOnlineEnabledChange: (Boolean) -> Unit,
    onServerUrlChange: (String) -> Unit,
    onAesKeyChange: (String) -> Unit,
    onClearCache: () -> Unit,
    modifier: Modifier = Modifier
) {
    var serverUrlDraft by remember(settings.processingServerUrl) { mutableStateOf(settings.processingServerUrl) }
    var aesKeyDraft by remember(settings.aesKeyHex) { mutableStateOf(settings.aesKeyHex) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg)
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "Settings",
                style = MaterialTheme.typography.headlineMedium,
                color = PlatinumText
            )

            // Library Section
            SettingsCard(title = "Mod Library Source") {
                Text(
                    text = settings.savedFolderLabel ?: "No mod folder selected",
                    style = MaterialTheme.typography.bodyLarge,
                    color = PlatinumText
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onSelectFolder,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, ChampagneGold.copy(alpha = 0.6f))
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, tint = ChampagneGold)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Change Mod Folder", color = ChampagneGold)
                }
            }

            // 3D Viewer Preferences
            SettingsCard(title = "3D Showroom Engine") {
                SettingSwitchRow(
                    title = "Prefer High LOD (_hi.yft)",
                    subtitle = "Load highest detail vehicle geometry when present, with automatic LOD fallback",
                    checked = settings.preferHiLod,
                    onCheckedChange = onPreferHiLodChange
                )
                Spacer(modifier = Modifier.height(12.dp))
                SettingSwitchRow(
                    title = "Auto-Rotate Turntable",
                    subtitle = "Start turntable rotation automatically when opening a vehicle",
                    checked = settings.autoRotateDefault,
                    onCheckedChange = onAutoRotateChange
                )
                Spacer(modifier = Modifier.height(14.dp))
                Text("Default Studio Backdrop", style = MaterialTheme.typography.labelLarge, color = PlatinumText)
                Spacer(modifier = Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ShowroomBackdrop.entries.chunked(2).forEach { rowItems ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            rowItems.forEach { bg ->
                                val selected = bg == settings.defaultBackdrop
                                FilterChip(
                                    selected = selected,
                                    onClick = { onBackdropChange(bg) },
                                    label = { Text(bg.label) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = ObsidianBg,
                                        labelColor = SteelText,
                                        selectedContainerColor = ChampagneGoldDark,
                                        selectedLabelColor = ChampagneGold
                                    ),
                                    border = FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = selected,
                                        borderColor = BrushedTitaniumBorder,
                                        selectedBorderColor = ChampagneGold
                                    )
                                )
                            }
                        }
                    }
                }
            }

            // Hybrid Processing & Encryption
            SettingsCard(title = "Hybrid Processing & Encryption") {
                SettingSwitchRow(
                    title = "Allow Optional Online Processing",
                    subtitle = "Upload only when explicitly requested for encrypted or unsupported archives. Offline cached vehicles never require internet.",
                    checked = settings.onlineProcessingEnabled,
                    onCheckedChange = onOnlineEnabledChange
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = serverUrlDraft,
                    onValueChange = {
                        serverUrlDraft = it
                        onServerUrlChange(it)
                    },
                    label = { Text("Conversion Server URL (optional)") },
                    placeholder = { Text("https://your-converter.example.com") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = ObsidianBg,
                        unfocusedContainerColor = ObsidianBg,
                        focusedBorderColor = ChampagneGold,
                        unfocusedBorderColor = BrushedTitaniumBorder,
                        focusedTextColor = PlatinumText,
                        unfocusedTextColor = PlatinumText
                    )
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = aesKeyDraft,
                    onValueChange = {
                        aesKeyDraft = it
                        onAesKeyChange(it)
                    },
                    label = { Text("AES-256 Key (64 hex chars, optional)") },
                    placeholder = { Text("Optional key for AES-encrypted RPF7") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = ObsidianBg,
                        unfocusedContainerColor = ObsidianBg,
                        focusedBorderColor = ChampagneGold,
                        unfocusedBorderColor = BrushedTitaniumBorder,
                        focusedTextColor = PlatinumText,
                        unfocusedTextColor = PlatinumText
                    )
                )
            }

            // Cache Management
            SettingsCard(title = "Offline Cache") {
                Text(
                    text = "Extracted RSC7 models, textures, and rendered 3D thumbnails are cached locally so previously opened vehicles load instantaneously offline.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = SteelText
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedButton(
                    onClick = onClearCache,
                    modifier = Modifier.testTag("settings_clear_cache_button"),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, RossoCrimson.copy(alpha = 0.6f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = RossoCrimson)
                ) {
                    Icon(Icons.Default.DeleteSweep, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Clear Extracted Cache & Index")
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = CarbonCard,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, BrushedTitaniumBorder)
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = ChampagneGold)
            Spacer(modifier = Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = PlatinumText)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = SteelText)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = ObsidianBg,
                checkedTrackColor = ChampagneGold,
                uncheckedThumbColor = SteelText,
                uncheckedTrackColor = ObsidianBg
            )
        )
    }
}
