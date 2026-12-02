package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.ui.FavoritesRoute
import com.example.ui.FolderPickerRoute
import com.example.ui.GalleryRoute
import com.example.ui.GallerySortMode
import com.example.ui.HomeRoute
import com.example.ui.MainViewModel
import com.example.ui.ScanningRoute
import com.example.ui.SettingsRoute
import com.example.ui.ViewerRoute
import com.example.ui.screens.FavoritesScreen
import com.example.ui.screens.FolderPickerScreen
import com.example.ui.screens.GalleryScreen
import com.example.ui.screens.ScanningProgressScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.ShowroomHomeScreen
import com.example.ui.screens.VehicleViewerScreen
import com.example.ui.theme.GraphiteBg
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.S18CarGalleryTheme
import com.example.ui.theme.SlateSurface
import com.example.ui.theme.SoftAccentContainer

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        setContent {
            S18CarGalleryTheme {
                S18CarGalleryApp()
            }
        }
    }
}

private data class TopLevelTab<T : Any>(
    val route: T,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String
)

@Composable
fun S18CarGalleryApp(
    viewModel: MainViewModel = viewModel()
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDest = backStackEntry?.destination

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val allVehicles by viewModel.allVehicles.collectAsStateWithLifecycle()
    val filteredGallery by viewModel.filteredGallery.collectAsStateWithLifecycle()
    val favorites by viewModel.favorites.collectAsStateWithLifecycle()
    val recentlyViewed by viewModel.recentlyViewed.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val sortMode by viewModel.sortMode.collectAsStateWithLifecycle()
    val filterMode by viewModel.filterMode.collectAsStateWithLifecycle()
    val scanProgress by viewModel.scanProgress.collectAsStateWithLifecycle()
    val viewerState by viewModel.viewerState.collectAsStateWithLifecycle()
    val onlineState by viewModel.onlineState.collectAsStateWithLifecycle()
    val banner by viewModel.statusBanner.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(banner) {
        banner?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearBanner()
        }
    }

    val folderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            viewModel.onFolderSelected(
                treeUri = uri,
                onStarted = {
                    navController.navigate(ScanningRoute) {
                        launchSingleTop = true
                    }
                },
                onFinished = { }
            )
        }
    }

    val singleRpfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.onSingleRpfSelected(uri) { openedId ->
                if (openedId != null) {
                    navController.navigate(ViewerRoute(openedId))
                } else {
                    navController.navigate(GalleryRoute)
                }
            }
        }
    }

    val tabs = remember {
        listOf(
            TopLevelTab(HomeRoute, R.string.nav_home, Icons.Filled.Home, Icons.Outlined.Home, "nav_home"),
            TopLevelTab(GalleryRoute, R.string.nav_gallery, Icons.Filled.DirectionsCar, Icons.Outlined.DirectionsCar, "nav_gallery"),
            TopLevelTab(FavoritesRoute, R.string.nav_favorites, Icons.Filled.Star, Icons.Outlined.StarOutline, "nav_favorites"),
            TopLevelTab(SettingsRoute, R.string.nav_settings, Icons.Filled.Settings, Icons.Outlined.Settings, "nav_settings")
        )
    }

    val isFullScreenRoute = currentDest?.hasRoute<ViewerRoute>() == true ||
        currentDest?.hasRoute<ScanningRoute>() == true ||
        currentDest?.hasRoute<FolderPickerRoute>() == true

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(GraphiteBg)
        ) {
            val useRail = maxWidth >= 700.dp

            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = GraphiteBg,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                contentWindowInsets = if (isFullScreenRoute) {
                    WindowInsets(0, 0, 0, 0)
                } else {
                    WindowInsets.statusBars
                },
                bottomBar = {
                    if (!isFullScreenRoute && !useRail) {
                        Column {
                            HorizontalDivider(color = HairlineBorder, thickness = 1.dp)
                            NavigationBar(
                                containerColor = SlateSurface,
                                tonalElevation = 0.dp,
                                windowInsets = WindowInsets.navigationBars
                            ) {
                                tabs.forEach { tab ->
                                    val selected = currentDest?.hasRoute(tab.route::class) == true
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = {
                                            navController.navigate(tab.route) {
                                                popUpTo<HomeRoute> { saveState = true }
                                                launchSingleTop = true
                                                restoreState = true
                                            }
                                        },
                                        icon = {
                                            Icon(
                                                imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                contentDescription = stringResource(tab.labelRes)
                                            )
                                        },
                                        label = { Text(stringResource(tab.labelRes)) },
                                        modifier = Modifier.testTag(tab.tag),
                                        colors = NavigationBarItemDefaults.colors(
                                            selectedIconColor = InkPrimary,
                                            selectedTextColor = InkPrimary,
                                            indicatorColor = SoftAccentContainer,
                                            unselectedIconColor = InkMuted,
                                            unselectedTextColor = InkMuted
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (!isFullScreenRoute && useRail) {
                        NavigationRail(containerColor = SlateSurface) {
                            tabs.forEach { tab ->
                                val selected = currentDest?.hasRoute(tab.route::class) == true
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = {
                                        navController.navigate(tab.route) {
                                            popUpTo<HomeRoute> { saveState = true }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = stringResource(tab.labelRes)
                                        )
                                    },
                                    label = { Text(stringResource(tab.labelRes)) },
                                    modifier = Modifier.testTag(tab.tag),
                                    colors = NavigationRailItemDefaults.colors(
                                        selectedIconColor = InkPrimary,
                                        selectedTextColor = InkPrimary,
                                        indicatorColor = SoftAccentContainer,
                                        unselectedIconColor = InkMuted,
                                        unselectedTextColor = InkMuted
                                    )
                                )
                            }
                        }
                    }

                    NavHost(
                        navController = navController,
                        startDestination = HomeRoute,
                        modifier = Modifier.weight(1f)
                    ) {
                        composable<HomeRoute> {
                            ShowroomHomeScreen(
                                vehicles = allVehicles,
                                recentlyViewed = recentlyViewed,
                                favoritesCount = favorites.size,
                                settings = settings,
                                onOpenFolderPicker = { navController.navigate(FolderPickerRoute) },
                                onOpenSingleRpf = { singleRpfLauncher.launch(arrayOf("*/*")) },
                                onRescanFolder = {
                                    viewModel.rescanSavedFolder(
                                        onStarted = { navController.navigate(ScanningRoute) },
                                        onFinished = { }
                                    )
                                },
                                onOpenGallery = { navController.navigate(GalleryRoute) },
                                onOpenVehicle = { id -> navController.navigate(ViewerRoute(id)) },
                                onToggleFavorite = { viewModel.toggleFavorite(it) }
                            )
                        }

                        composable<FolderPickerRoute> {
                            FolderPickerScreen(
                                savedFolderLabel = settings.savedFolderLabel,
                                onBack = { navController.popBackStack() },
                                onPickFolder = { folderLauncher.launch(null) },
                                onPickSingleRpf = { singleRpfLauncher.launch(arrayOf("*/*")) },
                                onRescanSaved = {
                                    viewModel.rescanSavedFolder(
                                        onStarted = { navController.navigate(ScanningRoute) },
                                        onFinished = { }
                                    )
                                }
                            )
                        }

                        composable<ScanningRoute> {
                            ScanningProgressScreen(
                                progress = scanProgress,
                                onContinueToGallery = {
                                    navController.navigate(GalleryRoute) {
                                        popUpTo<HomeRoute>()
                                    }
                                }
                            )
                        }

                        composable<GalleryRoute> {
                            GalleryScreen(
                                vehicles = filteredGallery,
                                searchQuery = searchQuery,
                                sortMode = sortMode,
                                filterMode = filterMode,
                                hasSavedFolder = !settings.savedFolderUri.isNullOrBlank(),
                                onSearchChange = viewModel::updateSearchQuery,
                                onSortCycle = {
                                    val modes = GallerySortMode.entries
                                    viewModel.updateSortMode(modes[(modes.indexOf(sortMode) + 1) % modes.size])
                                },
                                onFilterChange = viewModel::updateFilterMode,
                                onRescan = {
                                    viewModel.rescanSavedFolder(
                                        onStarted = { navController.navigate(ScanningRoute) },
                                        onFinished = { }
                                    )
                                },
                                onSelectFolder = { navController.navigate(FolderPickerRoute) },
                                onVehicleClick = { id -> navController.navigate(ViewerRoute(id)) },
                                onToggleFavorite = { viewModel.toggleFavorite(it) }
                            )
                        }

                        composable<FavoritesRoute> {
                            FavoritesScreen(
                                favorites = favorites,
                                recentlyViewed = recentlyViewed,
                                onVehicleClick = { id -> navController.navigate(ViewerRoute(id)) },
                                onToggleFavorite = { viewModel.toggleFavorite(it) }
                            )
                        }

                        composable<SettingsRoute> {
                            SettingsScreen(
                                settings = settings,
                                onSelectFolder = { folderLauncher.launch(null) },
                                onPreferHiLodChange = viewModel::setPreferHiLod,
                                onAutoRotateChange = viewModel::setAutoRotateDefault,
                                onBackdropChange = viewModel::setDefaultBackdrop,
                                onOnlineEnabledChange = viewModel::setOnlineProcessingEnabled,
                                onServerUrlChange = viewModel::setProcessingServerUrl,
                                onAesKeyChange = viewModel::setAesKeyHex,
                                onClearCache = viewModel::clearCache
                            )
                        }

                        composable<ViewerRoute> { entry ->
                            val route = entry.toRoute<ViewerRoute>()
                            VehicleViewerScreen(
                                vehicleId = route.vehicleId,
                                viewerState = viewerState,
                                onlineState = onlineState,
                                initialBackdrop = settings.defaultBackdrop,
                                initialAutoRotate = settings.autoRotateDefault,
                                onLoadVehicle = viewModel::loadVehicle,
                                onBack = { navController.popBackStack() },
                                onPrevVehicle = {
                                    viewModel.getAdjacentVehicleId(route.vehicleId, -1)?.let { nextId ->
                                        navController.navigate(ViewerRoute(nextId)) {
                                            popUpTo<ViewerRoute> { inclusive = true }
                                        }
                                    }
                                },
                                onNextVehicle = {
                                    viewModel.getAdjacentVehicleId(route.vehicleId, +1)?.let { nextId ->
                                        navController.navigate(ViewerRoute(nextId)) {
                                            popUpTo<ViewerRoute> { inclusive = true }
                                        }
                                    }
                                },
                                onToggleFavorite = { viewModel.toggleFavorite(it) },
                                onRetryLocal = { viewModel.loadVehicle(route.vehicleId) },
                                onProcessOnline = { viewModel.triggerOnlineProcessing(it) },
                                onSaveThumbnail = viewModel::saveThumbnail
                            )
                        }
                    }
                }
            }
        }
    }
}
