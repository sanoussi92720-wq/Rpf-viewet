package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.rememberAsyncImagePainter
import com.example.R
import com.example.data.VehicleEntity
import com.example.scanner.VehicleStatus
import com.example.ui.theme.AmberTelemetry
import com.example.ui.theme.BrushedTitaniumBorder
import com.example.ui.theme.CarbonCard
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.ElevatedCarbon
import com.example.ui.theme.EmeraldTelemetry
import com.example.ui.theme.GlassBorder
import com.example.ui.theme.GlassOverlay
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.PlatinumText
import com.example.ui.theme.RossoCrimson
import com.example.ui.theme.SteelText
import java.io.File

@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(16.dp),
    borderColor: Color = GlassBorder,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = modifier,
        shape = shape,
        color = GlassOverlay,
        border = BorderStroke(1.dp, borderColor),
        content = content
    )
}

@Composable
fun VehicleCard(
    vehicle: VehicleEntity,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    modifier: Modifier = Modifier
) {
    val status = runCatching { VehicleStatus.valueOf(vehicle.status) }
        .getOrDefault(VehicleStatus.DECODE_FAILED)
    val thumbFile = vehicle.thumbnailPath?.let { File(it) }?.takeIf { it.exists() }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("vehicle_card_${vehicle.id}")
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = CarbonCard,
        border = BorderStroke(1.dp, BrushedTitaniumBorder),
        tonalElevation = 2.dp
    ) {
        Column {
            // Preview Thumbnail Bay
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 10f)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0xFF0D0F14), Color(0xFF171B24))
                        )
                    )
            ) {
                if (thumbFile != null) {
                    Image(
                        painter = rememberAsyncImagePainter(thumbFile),
                        contentDescription = "${vehicle.displayName} 3D render preview",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = if (status.isPreviewAvailable) {
                                Icons.Rounded.ViewInAr
                            } else {
                                Icons.Default.ErrorOutline
                            },
                            contentDescription = null,
                            tint = if (status.isPreviewAvailable) ChampagneGold.copy(alpha = 0.85f) else RossoCrimson,
                            modifier = Modifier.size(36.dp)
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = if (status.isPreviewAvailable) {
                                "TAP TO DECODE 3D YFT"
                            } else {
                                status.label.uppercase()
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = SteelText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Top badges row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    StatusBadge(status = status)
                    IconButton(
                        onClick = onToggleFavorite,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color(0xAA090A0D))
                            .border(1.dp, GlassBorder, CircleShape)
                            .testTag("favorite_toggle_${vehicle.id}")
                    ) {
                        Icon(
                            imageVector = if (vehicle.isFavorite) Icons.Filled.Star else Icons.Outlined.StarBorder,
                            contentDescription = stringResource(R.string.cd_favorite_toggle),
                            tint = if (vehicle.isFavorite) ChampagneGold else PlatinumText,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            // Card Telemetry Body
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = vehicle.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        color = PlatinumText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Surface(
                        color = ElevatedCarbon,
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, BrushedTitaniumBorder)
                    ) {
                        Text(
                            text = vehicle.modelName,
                            style = MaterialTheme.typography.labelSmall,
                            color = ChampagneGold,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.DirectionsCar,
                            contentDescription = null,
                            tint = SteelText,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        val sourceLabel = if (vehicle.dlcFolderPath.isNotBlank()) {
                            "${vehicle.dlcFolderPath}/${vehicle.dlcFileName}"
                        } else {
                            vehicle.dlcFileName
                        }
                        Text(
                            text = sourceLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            color = SteelText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (vehicle.triangleCount > 0) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "${vehicle.triangleCount / 1000}k tris",
                            style = MaterialTheme.typography.labelSmall,
                            color = EmeraldTelemetry
                        )
                    }
                }

                if (!status.isPreviewAvailable && !vehicle.errorMessage.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = vehicle.errorMessage,
                        style = MaterialTheme.typography.labelSmall,
                        color = RossoCrimson,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
fun StatusBadge(status: VehicleStatus, modifier: Modifier = Modifier) {
    val (bg, fg) = when (status) {
        VehicleStatus.CACHED, VehicleStatus.DECODED -> Color(0xCC112A1F) to EmeraldTelemetry
        VehicleStatus.READY -> Color(0xCC1B1F2A) to ChampagneGold
        VehicleStatus.MISSING_YTD, VehicleStatus.UNSUPPORTED_TEXTURE -> Color(0xCC2E220E) to AmberTelemetry
        else -> Color(0xCC351317) to RossoCrimson
    }
    Surface(
        modifier = modifier,
        color = bg,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, fg.copy(alpha = 0.4f))
    ) {
        Text(
            text = status.label,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}
