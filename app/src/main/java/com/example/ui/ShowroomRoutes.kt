package com.example.ui

import kotlinx.serialization.Serializable

@Serializable
data object HomeRoute

@Serializable
data object FolderPickerRoute

@Serializable
data object ScanningRoute

@Serializable
data object GalleryRoute

@Serializable
data object FavoritesRoute

@Serializable
data object SettingsRoute

@Serializable
data class ViewerRoute(val vehicleId: String)
