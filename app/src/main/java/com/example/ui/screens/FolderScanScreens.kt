package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.scanner.ScanProgress
import com.example.ui.theme.BrushedTitaniumBorder
import com.example.ui.theme.CarbonCard
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.CharcoalSurface
import com.example.ui.theme.ElevatedCarbon
import com.example.ui.theme.EmeraldTelemetry
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.PlatinumText
import com.example.ui.theme.RossoCrimson
import com.example.ui.theme.SteelText

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FolderPickerScreen(
    savedFolderLabel: String?,
    onBack: () -> Unit,
    onPickFolder: () -> Unit,
    onPickSingleRpf: () -> Unit,
    onRescanSaved: () -> Unit,
    modifier: Modifier = Modifier
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = ObsidianBg,
        topBar = {
            TopAppBar(
                title = { Text("Select Mod Source", style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("folder_picker_back")) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = CharcoalSurface,
                    titleContentColor = PlatinumText,
                    navigationIconContentColor = PlatinumText
                )
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Surface(
                    color = CarbonCard,
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(1.dp, BrushedTitaniumBorder)
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.AccountTree,
                                contentDescription = null,
                                tint = ChampagneGold,
                                modifier = Modifier.size(24.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = "Automatic Nested RPF Detection",
                                style = MaterialTheme.typography.titleMedium,
                                color = PlatinumText
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Select any parent folder using Android Storage Access Framework (no root required). S18 Car Gallery scans structures such as:",
                            style = MaterialTheme.typography.bodyMedium,
                            color = SteelText
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Surface(
                            color = ObsidianBg,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, BrushedTitaniumBorder)
                        ) {
                            Text(
                                text = "/VehicleMods/Car01/dlc.rpf\n/VehicleMods/Car02/dlc.rpf\n/VehicleMods/Pack/Subfolder/dlc.rpf",
                                style = MaterialTheme.typography.labelMedium,
                                color = ChampagneGold,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                }

                Button(
                    onClick = onPickFolder,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .testTag("pick_folder_tree_button"),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ChampagneGold,
                        contentColor = ObsidianBg
                    )
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("Browse Mod Collection Folder (50–100+ DLCs)", style = MaterialTheme.typography.labelLarge)
                }

                OutlinedButton(
                    onClick = onPickSingleRpf,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("pick_single_rpf_button"),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, BrushedTitaniumBorder),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = CarbonCard,
                        contentColor = PlatinumText
                    )
                ) {
                    Icon(Icons.Outlined.Inventory2, contentDescription = null, tint = ChampagneGold)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("Open Single dlc.rpf Package", style = MaterialTheme.typography.labelLarge)
                }

                if (!savedFolderLabel.isNullOrBlank()) {
                    OutlinedButton(
                        onClick = onRescanSaved,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("rescan_saved_folder_button"),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, ChampagneGold.copy(alpha = 0.5f))
                    ) {
                        Text("Rescan \"$savedFolderLabel\"", style = MaterialTheme.typography.labelLarge, color = ChampagneGold)
                    }
                }
            }
        }
    }
}

@Composable
fun ScanningProgressScreen(
    progress: ScanProgress,
    onContinueToGallery: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fraction = if (progress.discoveredRpfCount > 0) {
        (progress.scannedRpfCount.toFloat() / progress.discoveredRpfCount.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg)
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth(),
            color = CarbonCard,
            shape = RoundedCornerShape(22.dp),
            border = BorderStroke(1.dp, BrushedTitaniumBorder)
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (progress.isComplete) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = EmeraldTelemetry,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                    if (progress.isComplete) Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = if (progress.isComplete) "Archive Scan Complete" else "Scanning RPF7 Packages",
                        style = MaterialTheme.typography.headlineMedium,
                        color = PlatinumText
                    )
                }

                if (progress.discoveredRpfCount > 0) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp),
                        color = ChampagneGold,
                        trackColor = ElevatedCarbon
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp),
                        color = ChampagneGold,
                        trackColor = ElevatedCarbon
                    )
                }

                Text(
                    text = progress.currentLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = ChampagneGold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ScanMetricPill(
                        label = "ARCHIVES",
                        value = "${progress.scannedRpfCount}/${progress.discoveredRpfCount}",
                        color = PlatinumText,
                        modifier = Modifier.weight(1f)
                    )
                    ScanMetricPill(
                        label = "VEHICLES",
                        value = progress.vehiclesDetected.toString(),
                        color = EmeraldTelemetry,
                        modifier = Modifier.weight(1f)
                    )
                    ScanMetricPill(
                        label = "SKIPPED",
                        value = progress.errorCount.toString(),
                        color = if (progress.errorCount > 0) RossoCrimson else SteelText,
                        modifier = Modifier.weight(1f)
                    )
                }

                if (progress.isComplete) {
                    Button(
                        onClick = onContinueToGallery,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("scan_view_gallery_button"),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ChampagneGold,
                            contentColor = ObsidianBg
                        )
                    ) {
                        Text("Open Vehicle Gallery", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

@Composable
private fun ScanMetricPill(
    label: String,
    value: String,
    color: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = ElevatedCarbon,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, BrushedTitaniumBorder)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(value, style = MaterialTheme.typography.titleLarge, color = color)
            Text(label, style = MaterialTheme.typography.labelSmall, color = SteelText)
        }
    }
}
