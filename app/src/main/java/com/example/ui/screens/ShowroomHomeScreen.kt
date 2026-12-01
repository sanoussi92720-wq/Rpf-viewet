package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.ShowroomSettings
import com.example.data.VehicleEntity
import com.example.scanner.VehicleStatus
import com.example.ui.components.GlassSurface
import com.example.ui.components.VehicleCard
import com.example.ui.theme.BrushedTitaniumBorder
import com.example.ui.theme.CarbonCard
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.ElevatedCarbon
import com.example.ui.theme.EmeraldTelemetry
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.PlatinumText
import com.example.ui.theme.RossoCrimson
import com.example.ui.theme.SteelText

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

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg),
        contentPadding = PaddingValues(bottom = 32.dp)
    ) {
        // Hero Showroom Banner
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(270.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_showroom_hero),
                    contentDescription = stringResource(R.string.cd_showroom_hero),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color(0x66090A0D),
                                    Color(0xAA090A0D),
                                    ObsidianBg
                                )
                            )
                        )
                )
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .widthIn(max = 720.dp)
                        .padding(horizontal = 20.dp, vertical = 20.dp)
                ) {
                    GlassSurface(shape = RoundedCornerShape(8.dp)) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.CloudOff,
                                contentDescription = null,
                                tint = EmeraldTelemetry,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (settings.onlineProcessingEnabled) {
                                    "LOCAL RPF7 + HYBRID ONLINE READY"
                                } else {
                                    "LOCAL OFFLINE RPF7 / YFT / YTD ENGINE"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = PlatinumText
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.displayLarge,
                        color = PlatinumText
                    )
                    Text(
                        text = stringResource(R.string.tagline_showroom),
                        style = MaterialTheme.typography.labelMedium,
                        color = ChampagneGold
                    )
                }
            }
        }

        // Primary SAF Actions
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(
                        onClick = onOpenFolderPicker,
                        modifier = Modifier
                            .weight(1f)
                            .height(54.dp)
                            .testTag("home_select_folder_button"),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ChampagneGold,
                            contentColor = ObsidianBg
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Default.FolderOpen,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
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
                            .height(54.dp)
                            .testTag("home_open_single_rpf_button"),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, BrushedTitaniumBorder),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = CarbonCard,
                            contentColor = PlatinumText
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Inventory2,
                            contentDescription = null,
                            tint = ChampagneGold,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "dlc.rpf",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }

                if (!settings.savedFolderUri.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = CarbonCard,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, BrushedTitaniumBorder)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "ACTIVE MOD LIBRARY",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SteelText
                                )
                                Text(
                                    text = settings.savedFolderLabel ?: "SAF Mod Folder",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = PlatinumText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            OutlinedButton(
                                onClick = onRescanFolder,
                                modifier = Modifier.testTag("home_rescan_button"),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, BrushedTitaniumBorder)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = null,
                                    tint = ChampagneGold,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Rescan", style = MaterialTheme.typography.labelLarge, color = PlatinumText)
                            }
                        }
                    }
                }
            }
        }

        // Telemetry Summary Grid
        item {
            Spacer(modifier = Modifier.height(20.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                TelemetryStatTile(
                    label = "DETECTED",
                    value = vehicles.size.toString(),
                    accent = PlatinumText,
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClick = onOpenGallery)
                )
                TelemetryStatTile(
                    label = "3D READY",
                    value = previewableCount.toString(),
                    accent = EmeraldTelemetry,
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClick = onOpenGallery)
                )
                TelemetryStatTile(
                    label = "CACHED",
                    value = cachedCount.toString(),
                    accent = ChampagneGold,
                    modifier = Modifier.weight(1f)
                )
                TelemetryStatTile(
                    label = "SAVED",
                    value = favoritesCount.toString(),
                    accent = RossoCrimson,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Recently Viewed Carousel
        if (recentlyViewed.isNotEmpty()) {
            item {
                Spacer(modifier = Modifier.height(24.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Recently Inspected",
                        style = MaterialTheme.typography.titleLarge,
                        color = PlatinumText
                    )
                    Text(
                        text = "View All",
                        style = MaterialTheme.typography.labelLarge,
                        color = ChampagneGold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onOpenGallery)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    items(recentlyViewed, key = { it.id }) { vehicle ->
                        VehicleCard(
                            vehicle = vehicle,
                            onClick = { onOpenVehicle(vehicle.id) },
                            onToggleFavorite = { onToggleFavorite(vehicle) },
                            modifier = Modifier.width(260.dp)
                        )
                    }
                }
            }
        }

        // Supported Pipeline Architecture Card
        item {
            Spacer(modifier = Modifier.height(24.dp))
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                color = CarbonCard,
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, BrushedTitaniumBorder)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.ViewInAr,
                            contentDescription = null,
                            tint = ChampagneGold,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Zero-Extraction RAGE Pipeline",
                            style = MaterialTheme.typography.titleMedium,
                            color = PlatinumText
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Point S18 Car Gallery to a folder containing 50–100+ GTA V mod folders (e.g. /VehicleMods/Car01/dlc.rpf). Each RPF7 archive is traversed lazily via Storage Access Framework—detecting vehicles.meta, nested vehicles.rpf, _hi.yft/.yft geometries, and .ytd texture dictionaries without unpacking everything into RAM.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SteelText
                    )
                }
            }
        }
    }
}

@Composable
private fun TelemetryStatTile(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.clip(RoundedCornerShape(14.dp)),
        color = ElevatedCarbon,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, BrushedTitaniumBorder)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 12.dp, horizontal = 10.dp),
            horizontalAlignment = Alignment.Start
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.headlineMedium,
                color = accent,
                maxLines = 1
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = SteelText,
                maxLines = 1
            )
        }
    }
}
