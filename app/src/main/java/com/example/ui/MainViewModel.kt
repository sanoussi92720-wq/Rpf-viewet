package com.example.ui

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import com.example.data.AppDatabase
import com.example.data.OnlineProcessState
import com.example.data.PreferencesStore
import com.example.data.ShowroomSettings
import com.example.data.VehicleEntity
import com.example.data.VehicleLoadResult
import com.example.data.VehicleRepository
import com.example.renderer.ShowroomBackdrop
import com.example.scanner.FolderScanner
import com.example.scanner.ScanProgress
import com.example.scanner.VehicleStatus
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class GallerySortMode(val label: String) {
    NAME_ASC("A -> Z"),
    NAME_DESC("Z -> A"),
    RECENT("Recent")
}

enum class GalleryFilterMode(val label: String) {
    ALL("All"),
    PREVIEW_AVAILABLE("Available Model"),
    CACHED("Cached Offline"),
    ERRORS("Errors")
}

sealed class ViewerUiState {
    data object Idle : ViewerUiState()
    data class Loading(val vehicleName: String) : ViewerUiState()
    data class Ready(val result: VehicleLoadResult.Success) : ViewerUiState()
    data class Error(val failure: VehicleLoadResult.Failure) : ViewerUiState()
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val db = Room.databaseBuilder(
        application,
        AppDatabase::class.java,
        "s18_car_gallery.db"
    ).build()

    private val preferencesStore = PreferencesStore(application)
    private val scanner = FolderScanner(application)
    private val repository = VehicleRepository(
        context = application,
        dao = db.vehicleDao(),
        scanner = scanner,
        preferencesStore = preferencesStore
    )

    val settings: StateFlow<ShowroomSettings> = repository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ShowroomSettings())

    val allVehicles: StateFlow<List<VehicleEntity>> = repository.allVehicles
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val favorites: StateFlow<List<VehicleEntity>> = repository.favorites
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recentlyViewed: StateFlow<List<VehicleEntity>> = repository.recentlyViewed
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _sortMode = MutableStateFlow(GallerySortMode.NAME_ASC)
    val sortMode: StateFlow<GallerySortMode> = _sortMode.asStateFlow()

    private val _filterMode = MutableStateFlow(GalleryFilterMode.ALL)
    val filterMode: StateFlow<GalleryFilterMode> = _filterMode.asStateFlow()

    val filteredGallery: StateFlow<List<VehicleEntity>> = combine(
        allVehicles,
        _searchQuery,
        _sortMode,
        _filterMode
    ) { list, query, sort, filter ->
        val q = query.trim().lowercase()
        list.filter { v ->
            val matchesQuery = q.isEmpty() ||
                v.displayName.lowercase().contains(q) ||
                v.modelName.lowercase().contains(q) ||
                v.dlcFileName.lowercase().contains(q) ||
                v.dlcFolderPath.lowercase().contains(q)
            val statusEnum = runCatching { VehicleStatus.valueOf(v.status) }.getOrDefault(VehicleStatus.DECODE_FAILED)
            val matchesFilter = when (filter) {
                GalleryFilterMode.ALL -> true
                GalleryFilterMode.PREVIEW_AVAILABLE -> statusEnum.isPreviewAvailable
                GalleryFilterMode.CACHED -> statusEnum == VehicleStatus.CACHED
                GalleryFilterMode.ERRORS -> !statusEnum.isPreviewAvailable
            }
            matchesQuery && matchesFilter
        }.let { filtered ->
            when (sort) {
                GallerySortMode.NAME_ASC -> filtered.sortedBy { it.displayName.lowercase() }
                GallerySortMode.NAME_DESC -> filtered.sortedByDescending { it.displayName.lowercase() }
                GallerySortMode.RECENT -> filtered.sortedByDescending { it.lastViewedAt }
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _scanProgress = MutableStateFlow(ScanProgress("Idle", 0, 0, 0, 0))
    val scanProgress: StateFlow<ScanProgress> = _scanProgress.asStateFlow()

    private val _viewerState = MutableStateFlow<ViewerUiState>(ViewerUiState.Idle)
    val viewerState: StateFlow<ViewerUiState> = _viewerState.asStateFlow()

    private val _onlineState = MutableStateFlow<OnlineProcessState>(OnlineProcessState.Idle)
    val onlineState: StateFlow<OnlineProcessState> = _onlineState.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private var scanJob: Job? = null
    private var loadJob: Job? = null

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun updateSortMode(mode: GallerySortMode) {
        _sortMode.value = mode
    }

    fun updateFilterMode(mode: GalleryFilterMode) {
        _filterMode.value = mode
    }

    fun clearBanner() {
        _statusBanner.value = null
    }

    fun onFolderSelected(treeUri: Uri, onStarted: () -> Unit, onFinished: () -> Unit) {
        val resolver = getApplication<Application>().contentResolver
        runCatching {
            resolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        val label = treeUri.lastPathSegment?.substringAfterLast(':') ?: "Selected Folder"
        viewModelScope.launch {
            repository.saveFolder(treeUri, label)
            startScan(treeUri, onStarted, onFinished)
        }
    }

    fun rescanSavedFolder(onStarted: () -> Unit, onFinished: () -> Unit) {
        viewModelScope.launch {
            val saved = settings.first().savedFolderUri
            if (saved.isNullOrBlank()) {
                _statusBanner.value = "No mod folder selected yet."
                return@launch
            }
            startScan(Uri.parse(saved), onStarted, onFinished)
        }
    }

    private fun startScan(treeUri: Uri, onStarted: () -> Unit, onFinished: () -> Unit) {
        scanJob?.cancel()
        onStarted()
        scanJob = viewModelScope.launch {
            val aesKey = parseAesKeyHex(settings.first().aesKeyHex)
            repository.scanFolder(treeUri, aesKey).collect { progress ->
                _scanProgress.value = progress
                if (progress.isComplete) {
                    repository.saveScannedResults(progress.results)
                    onFinished()
                }
            }
        }
    }

    fun onSingleRpfSelected(fileUri: Uri, onOpened: (String?) -> Unit) {
        val resolver = getApplication<Application>().contentResolver
        runCatching {
            resolver.takePersistableUriPermission(fileUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val fileName = resolveFileName(fileUri) ?: "dlc.rpf"
        viewModelScope.launch {
            val aesKey = parseAesKeyHex(settings.first().aesKeyHex)
            val added = repository.inspectAndAddSingleRpf(fileUri, fileName, aesKey)
            val firstPlayable = added.firstOrNull {
                runCatching { VehicleStatus.valueOf(it.status).isPreviewAvailable }.getOrDefault(false)
            } ?: added.firstOrNull()
            if (firstPlayable == null) {
                _statusBanner.value = "No vehicles found in $fileName"
                onOpened(null)
            } else {
                onOpened(firstPlayable.id)
            }
        }
    }

    fun loadVehicle(vehicleId: String) {
        loadJob?.cancel()
        _onlineState.value = OnlineProcessState.Idle
        loadJob = viewModelScope.launch {
            val existing = allVehicles.value.firstOrNull { it.id == vehicleId }
            _viewerState.value = ViewerUiState.Loading(existing?.displayName ?: "Decoding Vehicle...")
            val s = settings.first()
            val aesKey = parseAesKeyHex(s.aesKeyHex)
            when (val res = repository.loadVehicleForViewer(vehicleId, s.preferHiLod, aesKey)) {
                is VehicleLoadResult.Success -> _viewerState.value = ViewerUiState.Ready(res)
                is VehicleLoadResult.Failure -> _viewerState.value = ViewerUiState.Error(res)
            }
        }
    }

    fun triggerOnlineProcessing(vehicle: VehicleEntity) {
        viewModelScope.launch {
            val s = settings.first()
            if (!s.onlineProcessingEnabled) {
                _onlineState.value = OnlineProcessState.Failed(
                    "Enable Online Processing in Settings first."
                )
                return@launch
            }
            val tmpArchive = repository.exportDlcToTempFileForOnline(vehicle)
            if (tmpArchive == null) {
                _onlineState.value = OnlineProcessState.Failed("Unable to read source archive for upload.")
                return@launch
            }
            val destDir = java.io.File(getApplication<Application>().filesDir, "online_tmp/${vehicle.id}")
            repository.onlineProcessor.processPackage(
                serverUrl = s.processingServerUrl,
                sourceFile = tmpArchive,
                modelName = vehicle.modelName,
                destCacheDir = destDir
            ) { state ->
                _onlineState.value = state
            }
            tmpArchive.delete()
            val finalState = _onlineState.value
            if (finalState is OnlineProcessState.Completed) {
                repository.importOnlineConvertedFiles(vehicle.id, finalState.yftFile, finalState.ytdFile)
                loadVehicle(vehicle.id)
            }
        }
    }

    fun saveThumbnail(vehicleId: String, bitmap: Bitmap) {
        viewModelScope.launch {
            repository.saveThumbnail(vehicleId, bitmap)
        }
    }

    fun toggleFavorite(vehicle: VehicleEntity) {
        viewModelScope.launch {
            repository.toggleFavorite(vehicle.id, !vehicle.isFavorite)
        }
    }

    fun getAdjacentVehicleId(currentId: String, delta: Int): String? {
        val list = filteredGallery.value.ifEmpty { allVehicles.value }
        val playable = list.filter {
            runCatching { VehicleStatus.valueOf(it.status).isPreviewAvailable }.getOrDefault(false)
        }
        val pool = playable.ifEmpty { list }
        if (pool.isEmpty()) return null
        val idx = pool.indexOfFirst { it.id == currentId }
        if (idx == -1) return pool.first().id
        val nextIdx = (idx + delta + pool.size) % pool.size
        return pool[nextIdx].id
    }

    fun setPreferHiLod(enabled: Boolean) {
        viewModelScope.launch { preferencesStore.setPreferHiLod(enabled) }
    }

    fun setAutoRotateDefault(enabled: Boolean) {
        viewModelScope.launch { preferencesStore.setAutoRotateDefault(enabled) }
    }

    fun setDefaultBackdrop(backdrop: ShowroomBackdrop) {
        viewModelScope.launch { preferencesStore.setDefaultBackdrop(backdrop) }
    }

    fun setOnlineProcessingEnabled(enabled: Boolean) {
        viewModelScope.launch { preferencesStore.setOnlineProcessingEnabled(enabled) }
    }

    fun setProcessingServerUrl(url: String) {
        viewModelScope.launch { preferencesStore.setProcessingServerUrl(url) }
    }

    fun setAesKeyHex(hex: String) {
        viewModelScope.launch { preferencesStore.setAesKeyHex(hex) }
    }

    fun clearCache() {
        viewModelScope.launch {
            repository.clearAllCache()
            _statusBanner.value = "Local cache and vehicle index cleared."
        }
    }

    private fun resolveFileName(uri: Uri): String? {
        return getApplication<Application>().contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            } ?: uri.lastPathSegment
    }

    private fun parseAesKeyHex(hex: String): ByteArray? {
        val clean = hex.replace(" ", "").trim()
        if (clean.length != 64) return null
        return runCatching {
            ByteArray(32) { i -> clean.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
        }.getOrNull()
    }
}
