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
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.ShowroomSettings
import com.example.renderer.ShowroomBackdrop
import com.example.ui.theme.GraphiteBg
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.MatteCard
import com.example.ui.theme.MutedError
import com.example.ui.theme.SoftAccent
import com.example.ui.theme.SoftAccentContainer
import com.example.ui.theme.SoftElevated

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
            .background(GraphiteBg)
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = stringResource(R.string.nav_settings),
                style = MaterialTheme.typography.headlineMedium,
                color = InkPrimary
            )

            // Library Source
            SettingsCard(title = "مصدر ملفات الإضافات") {
                Text(
                    text = settings.savedFolderLabel ?: "لم يتم اختيار مجلد بعد",
                    style = MaterialTheme.typography.bodyLarge,
                    color = InkPrimary
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onSelectFolder,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, HairlineBorder)
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, tint = InkPrimary)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("تغيير مجلد الإضافات", color = InkPrimary)
                }
            }

            // 3D Viewer Preferences
            SettingsCard(title = "العرض ثلاثي الأبعاد") {
                SettingSwitchRow(
                    title = "تفضيل الجودة العالية (_hi.yft)",
                    subtitle = "تحميل أعلى دقة متوفرة للنموذج تلقائياً عند وجودها",
                    checked = settings.preferHiLod,
                    onCheckedChange = onPreferHiLodChange
                )
                HorizontalDivider(color = HairlineBorder, modifier = Modifier.padding(vertical = 12.dp))
                SettingSwitchRow(
                    title = "تدوير تلقائي عند الفتح",
                    subtitle = "تدوير المركبة ببطء عند فتح العارض",
                    checked = settings.autoRotateDefault,
                    onCheckedChange = onAutoRotateChange
                )
                Spacer(modifier = Modifier.height(14.dp))
                Text("خلفية الاستوديو الافتراضية", style = MaterialTheme.typography.labelLarge, color = InkPrimary)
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
                                        containerColor = GraphiteBg,
                                        labelColor = InkSecondary,
                                        selectedContainerColor = SoftAccentContainer,
                                        selectedLabelColor = InkPrimary
                                    ),
                                    border = FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = selected,
                                        borderColor = HairlineBorder,
                                        selectedBorderColor = SoftAccent
                                    )
                                )
                            }
                        }
                    }
                }
            }

            // Hybrid Processing & Encryption
            SettingsCard(title = "المعالجة والتشفير") {
                SettingSwitchRow(
                    title = "السماح بالمعالجة عبر الخادم",
                    subtitle = "يُستخدم فقط عند الطلب للأرشيفات المشفرة أو غير المدعومة",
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
                    label = { Text("رابط خادم التحويل (اختياري)") },
                    placeholder = { Text("https://your-converter.example.com") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = GraphiteBg,
                        unfocusedContainerColor = GraphiteBg,
                        focusedBorderColor = SoftAccent,
                        unfocusedBorderColor = HairlineBorder,
                        focusedTextColor = InkPrimary,
                        unfocusedTextColor = InkPrimary
                    )
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = aesKeyDraft,
                    onValueChange = {
                        aesKeyDraft = it
                        onAesKeyChange(it)
                    },
                    label = { Text("مفتاح AES-256 (اختياري - 64 خانة)") },
                    placeholder = { Text("لفك تشفير حزم RPF7 المحمية") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = GraphiteBg,
                        unfocusedContainerColor = GraphiteBg,
                        focusedBorderColor = SoftAccent,
                        unfocusedBorderColor = HairlineBorder,
                        focusedTextColor = InkPrimary,
                        unfocusedTextColor = InkPrimary
                    )
                )
            }

            // Cache Management
            SettingsCard(title = "الذاكرة المؤقتة") {
                Text(
                    text = "يتم حفظ النماذج والخامات المستخرجة محلياً لتعمل المركبات المفتوحة سابقاً بسرعة دون اتصال.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = InkSecondary
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedButton(
                    onClick = onClearCache,
                    modifier = Modifier.testTag("settings_clear_cache_button"),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MutedError.copy(alpha = 0.5f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MutedError)
                ) {
                    Icon(Icons.Default.DeleteSweep, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("مسح الذاكرة المؤقتة والفهرس")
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
        color = MatteCard,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, HairlineBorder)
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = InkPrimary)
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
            Text(title, style = MaterialTheme.typography.bodyLarge, color = InkPrimary)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = InkSecondary)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = GraphiteBg,
                checkedTrackColor = SoftAccent,
                uncheckedThumbColor = InkMuted,
                uncheckedTrackColor = SoftElevated
            )
        )
    }
}
