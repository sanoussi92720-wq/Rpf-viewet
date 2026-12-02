package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.rememberAsyncImagePainter
import com.example.R
import com.example.data.ShowroomSettings
import com.example.data.VehicleEntity
import com.example.scanner.VehicleStatus
import com.example.ui.components.VehicleCard
import com.example.ui.theme.GraphiteBg
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.MatteCard
import com.example.ui.theme.MutedOk
import com.example.ui.theme.SlateSurface
import com.example.ui.theme.SoftAccent
import com.example.ui.theme.SoftElevated
import java.io.File

@Composable
fun ShowroomHomeScreen(
    vehicles: List<VehicleEntity>,
    recentlyViewed: List<VehicleEntity>,
    favoritesCount: Int,
    settings: ShowroomSettings,
    onOpenFolderPicker: () -> Unit,
    onOpenSingleRpf: () -> Unit,
    onRescanFolder: () -> Unit,
    onOpenGallery: () -> Unit,
    onOpenVehicle: (String) -> Unit,
    onToggleFavorite: (VehicleEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    val previewableCount = vehicles.count {
        runCatching { VehicleStatus.valueOf(it.status).isPreviewAvailable }.getOrDefault(false)
    }
    val cachedCount = vehicles.count { it.status == VehicleStatus.CACHED.name }
    val spotlightVehicle = recentlyViewed.firstOrNull {
        runCatching { VehicleStatus.valueOf(it.status).isPreviewAvailable }.getOrDefault(false)
    } ?: vehicles.firstOrNull {
        it.thumbnailPath != null && File(it.thumbnailPath).exists()
    } ?: vehicles.firstOrNull {
        runCatching { VehicleStatus.valueOf(it.status).isPreviewAvailable }.getOrDefault(false)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(GraphiteBg)
            .drawBehind {
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(Color(0xFF171A20), GraphiteBg, Color(0xFF0D0E10))
                    )
                )
            }
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            // Minimal Brand Top Bar
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = SoftElevated,
                            border = BorderStroke(1.dp, HairlineBorder),
                            modifier = Modifier.size(42.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.DirectionsCar,
                                    contentDescription = null,
                                    tint = InkPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Column {
                            Text(
                                text = stringResource(R.string.brand_title_ar),
                                style = MaterialTheme.typography.titleLarge,
                                color = InkPrimary
                            )
                            Text(
                                text = if (vehicles.isEmpty()) {
                                    "معاينة ثلاثية الأبعاد بدون تعقيد"
                                } else {
                                    "${vehicles.size} مركبة في المكتبة"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = InkSecondary
                            )
                        }
                    }

                    if (!settings.savedFolderUri.isNullOrBlank()) {
                        Surface(
                            shape = CircleShape,
                            color = MatteCard,
                            border = BorderStroke(1.dp, HairlineBorder)
                        ) {
                            IconButton(
                                onClick = onRescanFolder,
                                modifier = Modifier
                                    .size(42.dp)
                                    .testTag("home_rescan_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = stringResource(R.string.action_rescan),
                                    tint = InkPrimary,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Facade Centerpiece: Spotlight Vehicle (if loaded) OR Clean Minimalist Welcome Canvas
            item {
                if (spotlightVehicle != null) {
                    SpotlightVehicleFacadeCard(
                        vehicle = spotlightVehicle,
                        onOpen = { onOpenVehicle(spotlightVehicle.id) }
                    )
                } else {
                    EmptyShowroomFacadeCard(
                        onPickFolder = onOpenFolderPicker,
                        onPickSingleRpf = onOpenSingleRpf
                    )
                }
            }

            // Quick Library Controls (when vehicles exist, show clean folder/file actions below spotlight)
            if (spotlightVehicle != null) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onOpenFolderPicker,
                            modifier = Modifier
                                .weight(1.25f)
                                .height(48.dp)
                                .testTag("home_select_folder_button"),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SoftAccent,
                                contentColor = GraphiteBg
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Default.FolderOpen,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.action_select_folder),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        OutlinedButton(
                            onClick = onOpenSingleRpf,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("home_open_single_rpf_button"),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, HairlineBorder),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = MatteCard,
                                contentColor = InkPrimary
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Inventory2,
                                contentDescription = null,
                                tint = InkSecondary,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "فتح ملف",
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            // Clean Minimal Stats Chips Row
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CompactStatPill(
                        label = "المركبات",
                        value = vehicles.size.toString(),
                        onClick = onOpenGallery,
                        modifier = Modifier.weight(1f)
                    )
                    CompactStatPill(
                        label = "جاهزة",
                        value = previewableCount.toString(),
                        valueColor = if (previewableCount > 0) MutedOk else InkPrimary,
                        onClick = onOpenGallery,
                        modifier = Modifier.weight(1f)
                    )
                    CompactStatPill(
                        label = "محفوظة",
                        value = cachedCount.toString(),
                        modifier = Modifier.weight(1f)
                    )
                    CompactStatPill(
                        label = "المفضلة",
                        value = favoritesCount.toString(),
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Active Folder subtle caption (if saved)
            if (!settings.savedFolderLabel.isNullOrBlank()) {
                item {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(onClick = onOpenFolderPicker),
                        color = SlateSurface,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, HairlineBorder)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.FolderOpen,
                                    contentDescription = null,
                                    tint = InkMuted,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = settings.savedFolderLabel,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = InkSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = "تغيير",
                                style = MaterialTheme.typography.labelSmall,
                                color = InkPrimary
                            )
                        }
                    }
                }
            }

            // Recent / Collection Strip
            val showcaseList = if (recentlyViewed.isNotEmpty()) recentlyViewed else vehicles.take(8)
            if (showcaseList.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (recentlyViewed.isNotEmpty()) "شوهدت مؤخراً" else "من مكتبتك",
                                style = MaterialTheme.typography.titleMedium,
                                color = InkPrimary
                            )
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(onClick = onOpenGallery)
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "عرض الكل",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = InkSecondary
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                    contentDescription = null,
                                    tint = InkSecondary,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }

                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(showcaseList, key = { it.id }) { vehicle ->
                                VehicleCard(
                                    vehicle = vehicle,
                                    onClick = { onOpenVehicle(vehicle.id) },
                                    onToggleFavorite = { onToggleFavorite(vehicle) },
                                    modifier = Modifier.width(256.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyShowroomFacadeCard(
    onPickFolder: () -> Unit,
    onPickSingleRpf: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = SlateSurface,
        border = BorderStroke(1.dp, HairlineBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Minimalist architectural car silhouette in quiet neutral strokes
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0xFF1A1D23), Color(0xFF131519))
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth(0.78f)
                        .height(84.dp)
                ) {
                    val w = size.width
                    val h = size.height
                    // Ground horizon line
                    drawLine(
                        color = Color(0x33FFFFFF),
                        start = Offset(0f, h * 0.84f),
                        end = Offset(w, h * 0.84f),
                        strokeWidth = 2f
                    )
                    // Minimal coupe silhouette path
                    val body = Path().apply {
                        moveTo(w * 0.10f, h * 0.68f)
                        lineTo(w * 0.14f, h * 0.50f)
                        quadraticTo(w * 0.25f, h * 0.44f, w * 0.36f, h * 0.28f)
                        quadraticTo(w * 0.52f, h * 0.18f, w * 0.68f, h * 0.30f)
                        lineTo(w * 0.82f, h * 0.46f)
                        quadraticTo(w * 0.91f, h * 0.50f, w * 0.92f, h * 0.66f)
                        lineTo(w * 0.84f, h * 0.68f)
                    }
                    drawPath(
                        path = body,
                        color = Color(0xFFD5DAE2),
                        style = Stroke(width = 3.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                    // Window crease
                    val window = Path().apply {
                        moveTo(w * 0.38f, h * 0.34f)
                        quadraticTo(w * 0.52f, h * 0.24f, w * 0.66f, h * 0.35f)
                        lineTo(w * 0.68f, h * 0.43f)
                        lineTo(w * 0.34f, h * 0.43f)
                        close()
                    }
                    drawPath(
                        path = window,
                        color = Color(0x669EA5B0),
                        style = Stroke(width = 2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                    // Wheels
                    val r = h * 0.14f
                    drawCircle(
                        color = Color(0xFFD5DAE2),
                        radius = r,
                        center = Offset(w * 0.27f, h * 0.68f),
                        style = Stroke(width = 3f)
                    )
                    drawCircle(
                        color = Color(0x559EA5B0),
                        radius = r * 0.48f,
                        center = Offset(w * 0.27f, h * 0.68f),
                        style = Stroke(width = 2f)
                    )
                    drawCircle(
                        color = Color(0xFFD5DAE2),
                        radius = r,
                        center = Offset(w * 0.74f, h * 0.68f),
                        style = Stroke(width = 3f)
                    )
                    drawCircle(
                        color = Color(0x559EA5B0),
                        radius = r * 0.48f,
                        center = Offset(w * 0.74f, h * 0.68f),
                        style = Stroke(width = 2f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Text(
                text = "استعرض مركباتك بألوانها الأصلية",
                style = MaterialTheme.typography.titleLarge,
                color = InkPrimary
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "اختر مجلد الإضافات ليتعرف التطبيق تلقائياً على جميع المركبات ويعرضها لك بشكل ثلاثي الأبعاد.",
                style = MaterialTheme.typography.bodySmall,
                color = InkSecondary
            )

            Spacer(modifier = Modifier.height(18.dp))

            Button(
                onClick = onPickFolder,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("home_select_folder_button"),
                shape = RoundedCornerShape(13.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = SoftAccent,
                    contentColor = GraphiteBg
                )
            ) {
                Icon(
                    imageVector = Icons.Default.FolderOpen,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.action_select_folder),
                    style = MaterialTheme.typography.labelLarge
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            TextButton(
                onClick = onPickSingleRpf,
                modifier = Modifier.testTag("home_open_single_rpf_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Inventory2,
                    contentDescription = null,
                    tint = InkSecondary,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.action_select_rpf),
                    style = MaterialTheme.typography.labelMedium,
                    color = InkSecondary
                )
            }
        }
    }
}

@Composable
private fun SpotlightVehicleFacadeCard(
    vehicle: VehicleEntity,
    onOpen: () -> Unit
) {
    val thumbFile = vehicle.thumbnailPath?.let { File(it) }?.takeIf { it.exists() }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .clickable(onClick = onOpen),
        shape = RoundedCornerShape(22.dp),
        color = SlateSurface,
        border = BorderStroke(1.dp, HairlineBorder)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 10f)
        ) {
            if (thumbFile != null) {
                Image(
                    painter = rememberAsyncImagePainter(thumbFile),
                    contentDescription = vehicle.displayName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color(0xFF1D2026), SlateSurface)
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ViewInAr,
                        contentDescription = null,
                        tint = InkMuted,
                        modifier = Modifier.size(44.dp)
                    )
                }
            }

            // Quiet bottom gradient overlay for crisp Arabic title readability
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0x18101114),
                                Color(0x55101114),
                                Color(0xE6101114)
                            )
                        )
                    )
            )

            Surface(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(14.dp),
                shape = RoundedCornerShape(8.dp),
                color = GraphiteBg.copy(alpha = 0.72f),
                border = BorderStroke(1.dp, HairlineBorder)
            ) {
                Text(
                    text = "المركبة الحالية",
                    style = MaterialTheme.typography.labelSmall,
                    color = InkSecondary,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }

            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = vehicle.displayName,
                        style = MaterialTheme.typography.headlineMedium,
                        color = InkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = vehicle.modelName,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = InkSecondary,
                        maxLines = 1
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = SoftAccent
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "معاينة",
                            style = MaterialTheme.typography.labelLarge,
                            color = GraphiteBg
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            tint = GraphiteBg,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactStatPill(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = InkPrimary,
    onClick: (() -> Unit)? = null
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        shape = RoundedCornerShape(12.dp),
        color = MatteCard,
        border = BorderStroke(1.dp, HairlineBorder)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                color = valueColor,
                maxLines = 1
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = InkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
