package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SortByAlpha
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.VehicleEntity
import com.example.ui.GalleryFilterMode
import com.example.ui.GallerySortMode
import com.example.ui.components.VehicleCard
import com.example.ui.theme.BrushedTitaniumBorder
import com.example.ui.theme.CarbonCard
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.ChampagneGoldDark
import com.example.ui.theme.ElevatedCarbon
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.PlatinumText
import com.example.ui.theme.SteelText

@Composable
fun GalleryScreen(
    vehicles: List<VehicleEntity>,
    searchQuery: String,
    sortMode: GallerySortMode,
    filterMode: GalleryFilterMode,
    hasSavedFolder: Boolean,
    onSearchChange: (String) -> Unit,
    onSortCycle: () -> Unit,
    onFilterChange: (GalleryFilterMode) -> Unit,
    onRescan: () -> Unit,
    onSelectFolder: () -> Unit,
    onVehicleClick: (String) -> Unit,
    onToggleFavorite: (VehicleEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg)
    ) {
        // Header + Search + Controls
        Surface(
            color = ObsidianBg,
            border = BorderStroke(0.dp, ObsidianBg)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Vehicle Gallery",
                            style = MaterialTheme.typography.headlineMedium,
                            color = PlatinumText
                        )
                        Text(
                            text = "${vehicles.size} packages indexed",
                            style = MaterialTheme.typography.labelMedium,
                            color = ChampagneGold
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(
                            color = CarbonCard,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, BrushedTitaniumBorder)
                        ) {
                            IconButton(
                                onClick = onSortCycle,
                                modifier = Modifier.testTag("gallery_sort_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.SortByAlpha,
                                    contentDescription = "Sort: ${sortMode.label}",
                                    tint = ChampagneGold
                                )
                            }
                        }
                        Surface(
                            color = CarbonCard,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, BrushedTitaniumBorder)
                        ) {
                            IconButton(
                                onClick = if (hasSavedFolder) onRescan else onSelectFolder,
                                modifier = Modifier.testTag("gallery_rescan_button")
                            ) {
                                Icon(
                                    imageVector = if (hasSavedFolder) Icons.Default.Refresh else Icons.Default.FolderOpen,
                                    contentDescription = stringResource(R.string.action_rescan),
                                    tint = PlatinumText
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = onSearchChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("gallery_search_input"),
                    singleLine = true,
                    placeholder = { Text("Search vehicle, model, or dlc.rpf...", color = SteelText) },
                    leadingIcon = {
                        Icon(Icons.Default.Search, contentDescription = null, tint = SteelText)
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { onSearchChange("") }) {
                                Icon(Icons.Default.Close, contentDescription = "Clear search", tint = SteelText)
                            }
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = CarbonCard,
                        unfocusedContainerColor = CarbonCard,
                        focusedBorderColor = ChampagneGold,
                        unfocusedBorderColor = BrushedTitaniumBorder,
                        focusedTextColor = PlatinumText,
                        unfocusedTextColor = PlatinumText
                    )
                )

                Spacer(modifier = Modifier.height(10.dp))

                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    item {
                        Surface(
                            color = ElevatedCarbon,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, BrushedTitaniumBorder)
                        ) {
                            Text(
                                text = sortMode.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = ChampagneGold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                            )
                        }
                    }
                    items(GalleryFilterMode.entries) { mode ->
                        val selected = mode == filterMode
                        FilterChip(
                            selected = selected,
                            onClick = { onFilterChange(mode) },
                            label = {
                                Text(
                                    text = mode.label,
                                    style = MaterialTheme.typography.labelLarge
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = CarbonCard,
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

        if (vehicles.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Outlined.DirectionsCar,
                        contentDescription = null,
                        tint = ChampagneGold.copy(alpha = 0.7f),
                        modifier = Modifier.size(56.dp)
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = stringResource(R.string.empty_gallery_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = PlatinumText,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.empty_gallery_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = SteelText,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(20.dp))
                    Button(
                        onClick = onSelectFolder,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ChampagneGold,
                            contentColor = ObsidianBg
                        )
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.action_select_folder), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 270.dp),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(vehicles, key = { it.id }) { vehicle ->
                    VehicleCard(
                        vehicle = vehicle,
                        onClick = { onVehicleClick(vehicle.id) },
                        onToggleFavorite = { onToggleFavorite(vehicle) }
                    )
                }
            }
        }
    }
}

@Composable
fun FavoritesScreen(
    favorites: List<VehicleEntity>,
    recentlyViewed: List<VehicleEntity>,
    onVehicleClick: (String) -> Unit,
    onToggleFavorite: (VehicleEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg)
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text(
                text = "Favorites & Recent",
                style = MaterialTheme.typography.headlineMedium,
                color = PlatinumText
            )
            Text(
                text = "${favorites.size} pinned vehicles",
                style = MaterialTheme.typography.labelMedium,
                color = ChampagneGold
            )
        }

        if (favorites.isEmpty() && recentlyViewed.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Outlined.StarOutline,
                        contentDescription = null,
                        tint = ChampagneGold.copy(alpha = 0.7f),
                        modifier = Modifier.size(56.dp)
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = stringResource(R.string.empty_favorites_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = PlatinumText,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.empty_favorites_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = SteelText,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 270.dp),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                val displayList = favorites.ifEmpty { recentlyViewed }
                items(displayList, key = { it.id }) { vehicle ->
                    VehicleCard(
                        vehicle = vehicle,
                        onClick = { onVehicleClick(vehicle.id) },
                        onToggleFavorite = { onToggleFavorite(vehicle) }
                    )
                }
            }
        }
    }
}
