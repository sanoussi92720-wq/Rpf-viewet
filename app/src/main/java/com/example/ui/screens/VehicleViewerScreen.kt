package com.example.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Close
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.OnlineProcessState
import com.example.data.VehicleEntity
import com.example.data.VehicleLoadResult
import com.example.renderer.CameraPreset
import com.example.renderer.ShowroomBackdrop
import com.example.renderer.ShowroomPaintFinish
import com.example.renderer.Vehicle3DViewport
import com.example.renderer.VehicleGlRenderer
import com.example.ui.ViewerUiState
import com.example.ui.components.GlassSurface
import com.example.ui.theme.GraphiteBg
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.MatteCard
import com.example.ui.theme.MutedError
import com.example.ui.theme.MutedOk
import com.example.ui.theme.MutedWarn
import com.example.ui.theme.SoftAccent
import com.example.ui.theme.SoftAccentContainer
import com.example.ui.theme.SoftElevated
import com.example.yft.ModelDiagnostics
import java.text.NumberFormat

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
            .background(GraphiteBg)
    ) {
        when (viewerState) {
            is ViewerUiState.Idle, is ViewerUiState.Loading -> {
                val name = (viewerState as? ViewerUiState.Loading)?.vehicleName ?: "المركبة"
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator(color = SoftAccent, strokeWidth = 2.5.dp)
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "جاري فك ملفات RPF7 / YFT / YTD...",
                        style = MaterialTheme.typography.labelMedium,
                        color = InkSecondary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = name,
                        style = MaterialTheme.typography.titleMedium,
                        color = InkPrimary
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
                        color = MatteCard,
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(1.dp, MutedError.copy(alpha = 0.4f))
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.ErrorOutline,
                                    contentDescription = null,
                                    tint = MutedError,
                                    modifier = Modifier.size(24.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = fail.errorTitle,
                                    style = MaterialTheme.typography.titleLarge,
                                    color = InkPrimary
                                )
                            }
                            Text(
                                text = fail.errorDetail,
                                style = MaterialTheme.typography.bodyMedium,
                                color = InkSecondary
                            )
                            Text(
                                text = "المصدر: ${fail.vehicle.dlcFolderPath}/${fail.vehicle.dlcFileName}".trimStart('/'),
                                style = MaterialTheme.typography.labelSmall,
                                color = InkMuted
                            )

                            when (onlineState) {
                                is OnlineProcessState.Uploading -> {
                                    Text("جاري رفع الحزمة للمعالجة...", style = MaterialTheme.typography.labelSmall, color = InkSecondary)
                                    LinearProgressIndicator(progress = { onlineState.progress }, modifier = Modifier.fillMaxWidth(), color = SoftAccent)
                                }
                                is OnlineProcessState.ProcessingRemote -> {
                                    Text("جاري معالجة النموذج على الخادم...", style = MaterialTheme.typography.labelSmall, color = InkSecondary)
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = SoftAccent)
                                }
                                is OnlineProcessState.Downloading -> {
                                    Text("جاري تنزيل ملفات المعاينة...", style = MaterialTheme.typography.labelSmall, color = MutedOk)
                                    LinearProgressIndicator(progress = { onlineState.progress }, modifier = Modifier.fillMaxWidth(), color = MutedOk)
                                }
                                is OnlineProcessState.Failed -> {
                                    Text(onlineState.message, style = MaterialTheme.typography.labelSmall, color = MutedError)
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
                                        containerColor = SoftAccent,
                                        contentColor = GraphiteBg
                                    )
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(stringResource(R.string.action_retry))
                                }
                                OutlinedButton(
                                    onClick = { onProcessOnline(fail.vehicle) },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, HairlineBorder)
                                ) {
                                    Icon(Icons.Default.CloudUpload, contentDescription = null, tint = InkPrimary, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("معالجة بالخادم", color = InkPrimary)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Top Minimal Floating HUD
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
            shape = RoundedCornerShape(16.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("viewer_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.cd_back),
                        tint = InkPrimary
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = activeVehicle?.displayName ?: "عارض المركبة",
                        style = MaterialTheme.typography.titleMedium,
                        color = InkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (viewerState is ViewerUiState.Ready) {
                        val m = viewerState.result.model
                        val d = m.diagnostics
                        val nf = remember { NumberFormat.getIntegerInstance() }
                        Text(
                            text = "${d.visibleParts}/${d.discoveredParts} جزء • LOD${d.selectedLod} • ${nf.format(d.triangleCount)} مثلث",
                            style = MaterialTheme.typography.labelSmall,
                            color = InkSecondary,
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
                        tint = InkPrimary
                    )
                }
                IconButton(
                    onClick = onNextVehicle,
                    modifier = Modifier.testTag("viewer_next_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.NavigateNext,
                        contentDescription = stringResource(R.string.cd_next_vehicle),
                        tint = InkPrimary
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
                            tint = if (activeVehicle.isFavorite) InkPrimary else InkSecondary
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

        // Bottom Minimal Showroom Dock
        if (viewerState is ViewerUiState.Ready) {
            GlassSurface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Camera View Presets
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
                                color = if (selected) SoftAccentContainer else SoftElevated,
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) SoftAccent else HairlineBorder
                                ),
                                modifier = Modifier.testTag("camera_preset_${preset.name.lowercase()}")
                            ) {
                                Text(
                                    text = preset.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) InkPrimary else InkSecondary,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }

                    // Paint Finish Selector (Original colors selected by default)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "الطلاء: ${paintFinish.label}",
                            style = MaterialTheme.typography.labelSmall,
                            color = InkSecondary
                        )
                        ShowroomPaintFinish.entries.forEach { finish ->
                            val selected = finish == paintFinish
                            val swatchColor = Color(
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
                                    if (selected) InkPrimary else HairlineBorder
                                ),
                                modifier = Modifier
                                    .size(24.dp)
                                    .testTag("paint_finish_${finish.name.lowercase()}")
                            ) {}
                        }
                    }

                    // Action Strip: Fit, Reset, Auto-Rotate, Backdrop, Details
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
                            label = "التفاصيل",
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
    result: VehicleLoadResult.Success,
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
        containerColor = MatteCard,
        contentColor = InkPrimary,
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
                        text = "تفاصيل النموذج",
                        style = MaterialTheme.typography.titleLarge,
                        color = InkPrimary
                    )
                    Text(
                        text = diag.sourceModelFile.ifBlank { "${model.name}.yft" },
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = InkSecondary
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
                        contentDescription = "إغلاق التفاصيل",
                        tint = InkPrimary
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DiagMetricTile(
                        label = "الأجزاء المكتشفة",
                        value = nf.format(diag.discoveredParts),
                        modifier = Modifier.weight(1f)
                    )
                    DiagMetricTile(
                        label = "الأجزاء المفككة",
                        value = nf.format(diag.decodedParts),
                        accentColor = MutedOk,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DiagMetricTile(
                        label = "الأجزاء الظاهرة",
                        value = "${nf.format(diag.visibleParts)} / ${nf.format(diag.discoveredParts)}",
                        accentColor = MutedOk,
                        modifier = Modifier.weight(1f)
                    )
                    DiagMetricTile(
                        label = "فاشلة / غير مدعومة",
                        value = nf.format(diag.failedOrUnsupportedParts),
                        accentColor = if (diag.failedOrUnsupportedParts > 0) MutedError else MutedOk,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DiagMetricTile(
                        label = "عدد الرؤوس (Verts)",
                        value = nf.format(diag.vertexCount),
                        modifier = Modifier.weight(1f)
                    )
                    DiagMetricTile(
                        label = "عدد المثلثات (Tris)",
                        value = nf.format(diag.triangleCount),
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DiagMetricTile(
                        label = "الخامات المحملة",
                        value = "${diag.loadedTextureNames.size} ($extTexCount خارجي + $embTexCount مدمج)",
                        accentColor = if (diag.loadedTextureNames.isNotEmpty()) MutedOk else MutedWarn,
                        modifier = Modifier.weight(1f)
                    )
                    DiagMetricTile(
                        label = "مستوى التفصيل LOD",
                        value = "LOD${diag.selectedLod} (${diag.availableLods.joinToString { "L$it" }.ifBlank { "L${diag.selectedLod}" }})",
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            HorizontalDivider(color = HairlineBorder)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "المواد: ${model.materials.size}",
                    style = MaterialTheme.typography.labelMedium,
                    color = InkPrimary
                )
                Text(
                    text = "العظام: ${model.bones.size}",
                    style = MaterialTheme.typography.labelMedium,
                    color = InkPrimary
                )
                Text(
                    text = "أجزاء الهيكل: ${model.fragmentChildCount}",
                    style = MaterialTheme.typography.labelMedium,
                    color = InkPrimary
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "الخامات المحملة (${diag.loadedTextureNames.size})",
                    style = MaterialTheme.typography.titleSmall,
                    color = InkPrimary
                )
                if (diag.loadedTextureNames.isEmpty()) {
                    Text(
                        text = "لا توجد خامات محملة؛ يتم العرض بألوان المواد الافتراضية.",
                        style = MaterialTheme.typography.bodySmall,
                        color = InkSecondary
                    )
                } else {
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            diag.loadedTextureNames.forEach { texName ->
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = SoftElevated,
                                    border = BorderStroke(1.dp, HairlineBorder)
                                ) {
                                    Text(
                                        text = texName,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                        color = MutedOk,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (diag.fragmentPartNames.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "الأجزاء المكتشفة في الهيكل (${diag.fragmentPartNames.size})",
                        style = MaterialTheme.typography.titleSmall,
                        color = InkPrimary
                    )
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Text(
                            text = diag.fragmentPartNames.joinToString(", "),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = InkSecondary
                        )
                    }
                }
            }

            if (diag.materialDiagnostics.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "ربط المواد والخامات (${diag.materialDiagnostics.size})",
                        style = MaterialTheme.typography.titleSmall,
                        color = InkPrimary
                    )
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        diag.materialDiagnostics.forEach { entry ->
                            Text(
                                text = entry,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = if (entry.contains("[MISSING]")) MutedWarn else InkSecondary
                            )
                        }
                    }
                }
            }

            if (diag.missingTextureNames.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "خامات مطلوبة غير موجودة (${diag.missingTextureNames.size})",
                        style = MaterialTheme.typography.titleSmall,
                        color = MutedWarn
                    )
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Text(
                            text = diag.missingTextureNames.joinToString(", "),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = InkSecondary
                        )
                    }
                }
            }

            if (diag.failedPartDetails.isNotEmpty() || result.warnings.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "ملاحظات التحليل والأجزاء المتعذرة",
                        style = MaterialTheme.typography.titleSmall,
                        color = if (diag.failedPartDetails.isNotEmpty()) MutedError else MutedWarn
                    )
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        diag.failedPartDetails.forEach { detail ->
                            Text(
                                text = "• $detail",
                                style = MaterialTheme.typography.bodySmall,
                                color = InkSecondary
                            )
                        }
                        result.warnings.distinct().take(6).forEach { w ->
                            Text(
                                text = "• $w",
                                style = MaterialTheme.typography.bodySmall,
                                color = InkSecondary
                            )
                        }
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
    accentColor: Color = InkPrimary
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = SoftElevated,
        border = BorderStroke(1.dp, HairlineBorder)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = InkSecondary,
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
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (active) SoftAccentContainer else Color.Transparent,
        border = if (active) BorderStroke(1.dp, SoftAccent) else null,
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
                tint = if (active) InkPrimary else InkSecondary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (active) InkPrimary else InkSecondary
            )
        }
    }
}
