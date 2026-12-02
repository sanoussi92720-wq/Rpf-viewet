package com.example.ui.screens

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.text.font.FontWeight
import com.example.yft.ModelDiagnostics
import java.text.NumberFormat
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.OnlineProcessState
import com.example.data.VehicleEntity
import com.example.renderer.CameraPreset
import com.example.renderer.ShowroomBackdrop
import com.example.renderer.ShowroomPaintFinish
import com.example.renderer.Vehicle3DViewport
import com.example.renderer.VehicleGlRenderer
import com.example.ui.ViewerUiState
import com.example.ui.components.GlassSurface
import com.example.ui.theme.BrushedTitaniumBorder
import com.example.ui.theme.CarbonCard
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.ChampagneGoldDark
import com.example.ui.theme.ElevatedCarbon
import com.example.ui.theme.EmeraldTelemetry
import com.example.ui.theme.GlassBorder
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.PlatinumText
import com.example.ui.theme.RossoCrimson
import com.example.ui.theme.SteelText

@Composable
fun VehicleViewerScreen(
    vehicleId: String,
    viewerState: ViewerUiState,
    onlineState: OnlineProcessState,
    initialBackdrop: ShowroomBackdrop,
    initialAutoRotate: Boolean,
    onLoadVehicle: (String) -> Unit,
    onBack: () -> Unit,
    onPrevVehicle: () -> Unit,
    onNextVehicle: () -> Unit,
    onToggleFavorite: (VehicleEntity) -> Unit,
    onRetryLocal: () -> Unit,
    onProcessOnline: (VehicleEntity) -> Unit,
    onSaveThumbnail: (String, Bitmap) -> Unit,
    modifier: Modifier = Modifier
) {
    LaunchedEffect(vehicleId) {
        onLoadVehicle(vehicleId)
    }

    var backdrop by remember(initialBackdrop) { mutableStateOf(initialBackdrop) }
    var paintFinish by remember { mutableStateOf(ShowroomPaintFinish.ORIGINAL) }
    var autoRotate by remember(initialAutoRotate) { mutableStateOf(initialAutoRotate) }
    var activePreset by remember { mutableStateOf(CameraPreset.HERO_3_4) }
    var showDiagnostics by remember { mutableStateOf(false) }
    var rendererRef by remember { mutableStateOf<VehicleGlRenderer?>(null) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg)
    ) {
        when (viewerState) {
            is ViewerUiState.Idle, is ViewerUiState.Loading -> {
                val name = (viewerState as? ViewerUiState.Loading)?.vehicleName ?: "Vehicle"
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator(color = ChampagneGold)
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "Decoding RPF7 / YFT / YTD...",
                        style = MaterialTheme.typography.labelMedium,
                        color = ChampagneGold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = name,
                        style = MaterialTheme.typography.titleMedium,
                        color = PlatinumText
                    )
                }
            }

            is ViewerUiState.Ready -> {
                val res = viewerState.result
                Vehicle3DViewport(
                    model = res.model,
                    textures = res.textures,
                    backdrop = backdrop,
                    paintFinish = paintFinish,
                    autoRotate = autoRotate,
                    rendererHolder = { rendererRef = it },
                    onThumbnailCaptured = { bmp -> onSaveThumbnail(res.vehicle.id, bmp) },
                    modifier = Modifier.fillMaxSize()
                )
            }

            is ViewerUiState.Error -> {
                val fail = viewerState.failure
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth(),
                        color = CarbonCard,
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(1.dp, RossoCrimson.copy(alpha = 0.5f))
                    ) {
                        Column(
                            modifier = Modifier.padding(22.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.ErrorOutline,
                                    contentDescription = null,
                                    tint = RossoCrimson,
                                    modifier = Modifier.size(26.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = fail.errorTitle,
                                    style = MaterialTheme.typography.titleLarge,
                                    color = PlatinumText
                                )
                            }
                            Text(
                                text = fail.errorDetail,
                                style = MaterialTheme.typography.bodyMedium,
                                color = SteelText
                            )
                            Text(
                                text = "Source: ${fail.vehicle.dlcFolderPath}/${fail.vehicle.dlcFileName}".trimStart('/'),
                                style = MaterialTheme.typography.labelSmall,
                                color = ChampagneGold
                            )

                            when (onlineState) {
                                is OnlineProcessState.Uploading -> {
                                    Text("Uploading package for remote decoding...", style = MaterialTheme.typography.labelSmall, color = ChampagneGold)
                                    LinearProgressIndicator(progress = { onlineState.progress }, modifier = Modifier.fillMaxWidth(), color = ChampagneGold)
                                }
                                is OnlineProcessState.ProcessingRemote -> {
                                    Text("Processing RAGE assets on server...", style = MaterialTheme.typography.labelSmall, color = ChampagneGold)
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = ChampagneGold)
                                }
                                is OnlineProcessState.Downloading -> {
                                    Text("Downloading converted preview assets...", style = MaterialTheme.typography.labelSmall, color = EmeraldTelemetry)
                                    LinearProgressIndicator(progress = { onlineState.progress }, modifier = Modifier.fillMaxWidth(), color = EmeraldTelemetry)
                                }
                                is OnlineProcessState.Failed -> {
                                    Text(onlineState.message, style = MaterialTheme.typography.labelSmall, color = RossoCrimson)
                                }
                                else -> Unit
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Button(
                                    onClick = onRetryLocal,
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = ChampagneGold,
                                        contentColor = ObsidianBg
                                    )
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Retry Local")
                                }
                                OutlinedButton(
                                    onClick = { onProcessOnline(fail.vehicle) },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, BrushedTitaniumBorder)
                                ) {
                                    Icon(Icons.Default.CloudUpload, contentDescription = null, tint = PlatinumText, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Process Online", color = PlatinumText)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Top Floating Glass HUD
        val activeVehicle: VehicleEntity? = when (viewerState) {
            is ViewerUiState.Ready -> viewerState.result.vehicle
            is ViewerUiState.Error -> viewerState.failure.vehicle
            else -> null
        }

        GlassSurface(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            shape = RoundedCornerShape(18.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("viewer_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.cd_back),
                        tint = PlatinumText
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = activeVehicle?.displayName ?: "Showroom",
                        style = MaterialTheme.typography.titleMedium,
                        color = PlatinumText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (viewerState is ViewerUiState.Ready) {
                        val m = viewerState.result.model
                        val d = m.diagnostics
                        val vertsText = NumberFormat.getIntegerInstance().format(d.vertexCount)
                        val trisText = NumberFormat.getIntegerInstance().format(d.triangleCount)
                        Text(
                            text = "${d.visibleParts}/${d.discoveredParts} parts  •  LOD${d.selectedLod}  •  $vertsText v  •  $trisText t",
                            style = MaterialTheme.typography.labelSmall,
                            color = ChampagneGold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                IconButton(
                    onClick = onPrevVehicle,
                    modifier = Modifier.testTag("viewer_prev_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.NavigateBefore,
                        contentDescription = stringResource(R.string.cd_prev_vehicle),
                        tint = PlatinumText
                    )
                }
                IconButton(
                    onClick = onNextVehicle,
                    modifier = Modifier.testTag("viewer_next_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.NavigateNext,
                        contentDescription = stringResource(R.string.cd_next_vehicle),
                        tint = PlatinumText
                    )
                }

                if (activeVehicle != null) {
                    IconButton(
                        onClick = { onToggleFavorite(activeVehicle) },
                        modifier = Modifier.testTag("viewer_favorite_button")
                    ) {
                        Icon(
                            imageVector = if (activeVehicle.isFavorite) Icons.Filled.Star else Icons.Outlined.StarBorder,
                            contentDescription = stringResource(R.string.cd_favorite_toggle),
                            tint = if (activeVehicle.isFavorite) ChampagneGold else PlatinumText
                        )
                    }
                }
            }
        }

        if (showDiagnostics && viewerState is ViewerUiState.Ready) {
            ModelDiagnosticsSheet(
                result = viewerState.result,
                onDismiss = { showDiagnostics = false }
            )
        }

        // Bottom Showroom Camera Controls Dock
        if (viewerState is ViewerUiState.Ready) {
            GlassSurface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Camera View Presets (Front, Rear, Side, Top, 3/4)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CameraPreset.entries.forEach { preset ->
                            val selected = preset == activePreset
                            Surface(
                                onClick = {
                                    activePreset = preset
                                    rendererRef?.applyPreset(preset)
                                },
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) ChampagneGoldDark else ElevatedCarbon,
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) ChampagneGold else BrushedTitaniumBorder
                                ),
                                modifier = Modifier.testTag("camera_preset_${preset.name.lowercase()}")
                            ) {
                                Text(
                                    text = preset.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (selected) ChampagneGold else PlatinumText,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }

                    // Showroom Paint Finish Selector for CAR_PAINT shaders
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Paint",
                            style = MaterialTheme.typography.labelSmall,
                            color = SteelText
                        )
                        ShowroomPaintFinish.entries.forEach { finish ->
                            val selected = finish == paintFinish
                            val swatchColor = androidx.compose.ui.graphics.Color(
                                finish.primaryRgb[0],
                                finish.primaryRgb[1],
                                finish.primaryRgb[2]
                            )
                            Surface(
                                onClick = { paintFinish = finish },
                                shape = CircleShape,
                                color = swatchColor,
                                border = BorderStroke(
                                    if (selected) 2.dp else 1.dp,
                                    if (selected) ChampagneGold else BrushedTitaniumBorder
                                ),
                                modifier = Modifier
                                    .size(26.dp)
                                    .testTag("paint_finish_${finish.name.lowercase()}")
                            ) {}
                        }
                    }

                    // Action Strip: Fit, Reset, Auto-Rotate, Backdrop, Telemetry
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ViewerDockButton(
                            icon = Icons.Default.CenterFocusStrong,
                            label = stringResource(R.string.action_fit_screen),
                            active = false,
                            onClick = {
                                rendererRef?.let { it.cameraState = it.computeFitCamera().copy(autoRotate = autoRotate) }
                            },
                            testTag = "viewer_fit_button"
                        )
                        ViewerDockButton(
                            icon = Icons.Default.Refresh,
                            label = stringResource(R.string.action_reset_camera),
                            active = false,
                            onClick = {
                                activePreset = CameraPreset.HERO_3_4
                                rendererRef?.applyPreset(CameraPreset.HERO_3_4)
                            },
                            testTag = "viewer_reset_button"
                        )
                        ViewerDockButton(
                            icon = Icons.Default.RotateRight,
                            label = stringResource(R.string.action_auto_rotate),
                            active = autoRotate,
                            onClick = { autoRotate = !autoRotate },
                            testTag = "viewer_autorotate_button"
                        )
                        ViewerDockButton(
                            icon = Icons.Default.Palette,
                            label = backdrop.label.substringBefore(' '),
                            active = false,
                            onClick = {
                                val all = ShowroomBackdrop.entries
                                backdrop = all[(all.indexOf(backdrop) + 1) % all.size]
                            },
                            testTag = "viewer_backdrop_button"
                        )
                        ViewerDockButton(
                            icon = Icons.Default.Info,
                            label = "Diag",
                            active = showDiagnostics,
                            onClick = { showDiagnostics = !showDiagnostics },
                            testTag = "viewer_specs_button"
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ModelDiagnosticsSheet(
    result: com.example.data.VehicleLoadResult.Success,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val model = result.model
    val diag: ModelDiagnostics = model.diagnostics
    val nf = remember { NumberFormat.getIntegerInstance() }
    val extTexCount = result.textures?.textures?.size ?: 0
    val embTexCount = model.embeddedTextures?.textures?.size ?: 0

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CarbonCard,
        contentColor = PlatinumText,
        modifier = Modifier.testTag("model_diagnostics_panel")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Model Diagnostics",
                        style = MaterialTheme.typography.titleLarge,
                        color = ChampagneGold
                    )
                    Text(
                        text = diag.sourceModelFile.ifBlank { "${model.name}.yft" },
                        style = MaterialTheme.typography.labelMedium,
                        color = SteelText
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("diagnostics_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close diagnostics",
                        tint = PlatinumText
                    )
                }
            }

            // Core 8-metric grid required for every vehicle
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DiagMetricTile(
                        label = "Discovered Parts",
                        value = nf.format(diag.discoveredParts),
                        modifier = Modifier.weight(1f)
                    )
                    DiagMetricTile(
                        label = "Decoded Parts",
                        value = nf.format(diag.decodedParts),
                        accentColor = EmeraldTelemetry,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DiagMetricTile(
                        label = "Visible Parts",
                        value = "${nf.format(diag.visibleParts)} / ${nf.format(diag.discoveredParts)}",
                        accentColor = EmeraldTelemetry,
                        modifier = Modifier.weight(1f)
                    )
                    DiagMetricTile(
                        label = "Failed / Unsupported",
                        value = nf.format(diag.failedOrUnsupportedParts),
                        accentColor = if (diag.failedOrUnsupportedParts > 0) RossoCrimson else EmeraldTelemetry,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DiagMetricTile(
                        label = "Vertex Count",
                        value = nf.format(diag.vertexCount),
                        modifier = Modifier.weight(1f)
                    )
                    DiagMetricTile(
                        label = "Triangle Count",
                        value = nf.format(diag.triangleCount),
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DiagMetricTile(
                        label = "Loaded Textures",
                        value = "${diag.loadedTextureNames.size} ($extTexCount ytd + $embTexCount emb)",
                        accentColor = if (diag.loadedTextureNames.isNotEmpty()) EmeraldTelemetry else ChampagneGold,
                        modifier = Modifier.weight(1f)
                    )
                    DiagMetricTile(
                        label = "Selected LOD Level",
                        value = "LOD${diag.selectedLod} (${diag.availableLods.joinToString { "L$it" }.ifBlank { "L${diag.selectedLod}" }})",
                        accentColor = ChampagneGold,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            HorizontalDivider(color = BrushedTitaniumBorder)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Materials: ${model.materials.size}",
                    style = MaterialTheme.typography.labelMedium,
                    color = PlatinumText
                )
                Text(
                    text = "Skeleton Bones: ${model.bones.size}",
                    style = MaterialTheme.typography.labelMedium,
                    color = PlatinumText
                )
                Text(
                    text = "Frag Parts: ${model.fragmentChildCount}",
                    style = MaterialTheme.typography.labelMedium,
                    color = PlatinumText
                )
            }

            // Loaded textures list
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Loaded Textures (${diag.loadedTextureNames.size})",
                    style = MaterialTheme.typography.titleSmall,
                    color = PlatinumText
                )
                if (diag.loadedTextureNames.isEmpty()) {
                    Text(
                        text = "No textures loaded; rendering with shader material colors.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SteelText
                    )
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        diag.loadedTextureNames.forEach { texName ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = ElevatedCarbon,
                                border = BorderStroke(1.dp, BrushedTitaniumBorder)
                            ) {
                                Text(
                                    text = texName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = EmeraldTelemetry,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (diag.missingTextureNames.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Unresolved Shader Texture Refs (${diag.missingTextureNames.size})",
                        style = MaterialTheme.typography.titleSmall,
                        color = ChampagneGold
                    )
                    Text(
                        text = diag.missingTextureNames.joinToString(", "),
                        style = MaterialTheme.typography.bodySmall,
                        color = SteelText
                    )
                }
            }

            if (diag.failedPartDetails.isNotEmpty() || result.warnings.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Decode Notes & Unsupported Parts",
                        style = MaterialTheme.typography.titleSmall,
                        color = if (diag.failedPartDetails.isNotEmpty()) RossoCrimson else ChampagneGold
                    )
                    diag.failedPartDetails.forEach { detail ->
                        Text(
                            text = "• $detail",
                            style = MaterialTheme.typography.bodySmall,
                            color = SteelText
                        )
                    }
                    result.warnings.distinct().take(6).forEach { w ->
                        Text(
                            text = "• $w",
                            style = MaterialTheme.typography.bodySmall,
                            color = SteelText
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun DiagMetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    accentColor: androidx.compose.ui.graphics.Color = PlatinumText
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = ElevatedCarbon,
        border = BorderStroke(1.dp, BrushedTitaniumBorder)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = SteelText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = accentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ViewerDockButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (active) ChampagneGoldDark else ColorTransparent,
        border = if (active) BorderStroke(1.dp, ChampagneGold) else null,
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (active) ChampagneGold else PlatinumText,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (active) ChampagneGold else SteelText
            )
        }
    }
}

private val ColorTransparent = androidx.compose.ui.graphics.Color.Transparent
