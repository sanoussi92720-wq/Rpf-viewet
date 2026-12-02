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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.scanner.ScanProgress
import com.example.ui.theme.GraphiteBg
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.MatteCard
import com.example.ui.theme.MutedError
import com.example.ui.theme.MutedOk
import com.example.ui.theme.SlateSurface
import com.example.ui.theme.SoftAccent
import com.example.ui.theme.SoftElevated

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
        containerColor = GraphiteBg,
        topBar = {
            TopAppBar(
                title = { Text("اختيار مصدر الإضافات", style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("folder_picker_back")) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = SlateSurface,
                    titleContentColor = InkPrimary,
                    navigationIconContentColor = InkPrimary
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
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Surface(
                    color = MatteCard,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, HairlineBorder)
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.AccountTree,
                                contentDescription = null,
                                tint = InkPrimary,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = "اكتشاف تلقائي للملفات",
                                style = MaterialTheme.typography.titleMedium,
                                color = InkPrimary
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "اختر أي مجلد يحتوي على حزم المركبات، وسيتم فحص جميع المجلدات الفرعية والبحث عن ملفات dlc.rpf تلقائياً:",
                            style = MaterialTheme.typography.bodyMedium,
                            color = InkSecondary
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                color = GraphiteBg,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, HairlineBorder)
                            ) {
                                Text(
                                    text = "/VehicleMods/Car01/dlc.rpf\n/VehicleMods/Car02/dlc.rpf\n/VehicleMods/Pack/Subfolder/dlc.rpf",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                    color = InkSecondary,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        }
                    }
                }

                Button(
                    onClick = onPickFolder,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("pick_folder_tree_button"),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SoftAccent,
                        contentColor = GraphiteBg
                    )
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("استعراض مجلد الإضافات", style = MaterialTheme.typography.labelLarge)
                }

                OutlinedButton(
                    onClick = onPickSingleRpf,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("pick_single_rpf_button"),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, HairlineBorder),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = MatteCard,
                        contentColor = InkPrimary
                    )
                ) {
                    Icon(Icons.Outlined.Inventory2, contentDescription = null, tint = InkSecondary)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("فتح ملف dlc.rpf واحد", style = MaterialTheme.typography.labelLarge)
                }

                if (!savedFolderLabel.isNullOrBlank()) {
                    OutlinedButton(
                        onClick = onRescanSaved,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("rescan_saved_folder_button"),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, HairlineBorder)
                    ) {
                        Text(
                            text = "إعادة فحص \"$savedFolderLabel\"",
                            style = MaterialTheme.typography.labelLarge,
                            color = InkPrimary
                        )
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
            .background(GraphiteBg)
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth(),
            color = MatteCard,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, HairlineBorder)
        ) {
            Column(
                modifier = Modifier.padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (progress.isComplete) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = MutedOk,
                            modifier = Modifier.size(26.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                    }
                    Text(
                        text = if (progress.isComplete) "اكتمل فحص الملفات" else "جاري فحص حزم RPF7",
                        style = MaterialTheme.typography.headlineMedium,
                        color = InkPrimary
                    )
                }

                if (progress.discoveredRpfCount > 0) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp),
                        color = SoftAccent,
                        trackColor = SoftElevated
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp),
                        color = SoftAccent,
                        trackColor = SoftElevated
                    )
                }

                Text(
                    text = progress.currentLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = InkSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ScanMetricPill(
                        label = "الأرشيفات",
                        value = "${progress.scannedRpfCount}/${progress.discoveredRpfCount}",
                        color = InkPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    ScanMetricPill(
                        label = "المركبات",
                        value = progress.vehiclesDetected.toString(),
                        color = MutedOk,
                        modifier = Modifier.weight(1f)
                    )
                    ScanMetricPill(
                        label = "متجاهلة",
                        value = progress.errorCount.toString(),
                        color = if (progress.errorCount > 0) MutedError else InkSecondary,
                        modifier = Modifier.weight(1f)
                    )
                }

                if (progress.isComplete) {
                    Button(
                        onClick = onContinueToGallery,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("scan_view_gallery_button"),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SoftAccent,
                            contentColor = GraphiteBg
                        )
                    ) {
                        Text("فتح معرض المركبات", style = MaterialTheme.typography.labelLarge)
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
        color = SoftElevated,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, HairlineBorder)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(value, style = MaterialTheme.typography.titleLarge, color = color)
            Text(label, style = MaterialTheme.typography.labelSmall, color = InkSecondary)
        }
    }
}
