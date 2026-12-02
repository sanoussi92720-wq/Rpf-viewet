package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.example.renderer.VehicleGlRenderer
import com.example.rpf.Rpf7Archive
import com.example.rpf.RpfEntry
import com.example.rpf.RpfException
import com.example.rpf.Rsc7Flags
import com.example.rpf.Rsc7Header
import com.example.rpf.Rsc7Payload
import com.example.rpf.SafFileSeekableSource
import com.example.scanner.FolderScanner
import com.example.scanner.ScanProgress
import com.example.scanner.ScannedVehicleCandidate
import com.example.scanner.VehicleStatus
import com.example.scanner.VehiclesMetaParser
import com.example.yft.DecodedVehicleModel
import com.example.yft.YftDecoder
import com.example.yft.YftException
import com.example.ytd.DecodedTextureDictionary
import com.example.ytd.YtdDecoder
import com.example.ytd.YtdException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.Inflater

sealed class VehicleLoadResult {
    data class Success(
        val vehicle: VehicleEntity,
        val model: DecodedVehicleModel,
        val textures: DecodedTextureDictionary?,
        val warnings: List<String> = emptyList()
    ) : VehicleLoadResult()

    data class Failure(
        val vehicle: VehicleEntity,
        val status: VehicleStatus,
        val errorTitle: String,
        val errorDetail: String
    ) : VehicleLoadResult()
}

class VehicleRepository(
    private val context: Context,
    private val dao: VehicleDao,
    private val scanner: FolderScanner,
    private val preferencesStore: PreferencesStore,
    val onlineProcessor: OnlineAssetProcessor = OnlineAssetProcessor()
) {
    val allVehicles: Flow<List<VehicleEntity>> = dao.observeAll()
    val favorites: Flow<List<VehicleEntity>> = dao.observeFavorites()
    val recentlyViewed: Flow<List<VehicleEntity>> = dao.observeRecentlyViewed()
    val settings: Flow<ShowroomSettings> = preferencesStore.settings

    suspend fun saveFolder(uri: Uri, label: String) {
        preferencesStore.saveFolder(uri.toString(), label)
    }

    fun scanFolder(treeUri: Uri, aesKey: ByteArray? = null): Flow<ScanProgress> =
        scanner.scanFolderTree(treeUri, aesKey)

    suspend fun saveScannedResults(candidates: List<ScannedVehicleCandidate>) {
        val existing = dao.getAllSnapshot().associateBy { it.id }
        val entities = candidates.map { c ->
            val id = computeVehicleId(c.dlcUriString, c.modelName)
            val prev = existing[id]
            VehicleEntity(
                id = id,
                displayName = c.displayName,
                modelName = c.modelName,
                makeName = c.makeName,
                vehicleClass = c.vehicleClass,
                dlcFileName = c.dlcFileName,
                dlcFolderPath = c.dlcFolderPath,
                dlcUriString = c.dlcUriString,
                nestedRpfPath = c.nestedRpfPath,
                yftEntryPath = c.yftEntryPath,
                yftHiEntryPath = c.yftHiEntryPath,
                ytdEntryPath = c.ytdEntryPath,
                status = if (prev?.cachedDirPath != null && File(prev.cachedDirPath).exists() && prev.status == VehicleStatus.CACHED.name) {
                    VehicleStatus.CACHED.name
                } else {
                    c.status.name
                },
                errorMessage = c.errorMessage,
                thumbnailPath = prev?.thumbnailPath?.takeIf { File(it).exists() },
                isFavorite = prev?.isFavorite ?: false,
                lastViewedAt = prev?.lastViewedAt ?: 0L,
                vertexCount = prev?.vertexCount ?: 0,
                triangleCount = prev?.triangleCount ?: 0,
                activeLod = prev?.activeLod ?: -1,
                cachedDirPath = prev?.cachedDirPath
            )
        }
        dao.clearAll()
        dao.upsertAll(entities)
    }

    suspend fun inspectAndAddSingleRpf(uri: Uri, displayName: String, aesKey: ByteArray?): List<VehicleEntity> =
        withContext(Dispatchers.IO) {
            val candidates = scanner.inspectSingleRpf(uri, displayName, aesKey)
            val existing = dao.getAllSnapshot().associateBy { it.id }
            val entities = candidates.map { c ->
                val id = computeVehicleId(c.dlcUriString, c.modelName)
                val prev = existing[id]
                VehicleEntity(
                    id = id,
                    displayName = c.displayName,
                    modelName = c.modelName,
                    makeName = c.makeName,
                    vehicleClass = c.vehicleClass,
                    dlcFileName = c.dlcFileName,
                    dlcFolderPath = c.dlcFolderPath,
                    dlcUriString = c.dlcUriString,
                    nestedRpfPath = c.nestedRpfPath,
                    yftEntryPath = c.yftEntryPath,
                    yftHiEntryPath = c.yftHiEntryPath,
                    ytdEntryPath = c.ytdEntryPath,
                    status = c.status.name,
                    errorMessage = c.errorMessage,
                    thumbnailPath = prev?.thumbnailPath,
                    isFavorite = prev?.isFavorite ?: false,
                    lastViewedAt = prev?.lastViewedAt ?: 0L
                )
            }
            dao.upsertAll(entities)
            entities
        }

    suspend fun toggleFavorite(id: String, isFavorite: Boolean) {
        dao.setFavorite(id, isFavorite)
    }

    suspend fun markViewed(id: String) {
        dao.markViewed(id, System.currentTimeMillis())
    }

    suspend fun saveThumbnail(id: String, bitmap: Bitmap) = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, "thumbnails").apply { mkdirs() }
        val file = File(dir, "$id.png")
        VehicleGlRenderer.saveThumbnail(bitmap, file)
        dao.updateThumbnail(id, file.absolutePath)
    }

    suspend fun clearAllCache() = withContext(Dispatchers.IO) {
        File(context.filesDir, "vehicle_cache").deleteRecursively()
        File(context.filesDir, "vehicle_cache_v2").deleteRecursively()
        File(context.filesDir, "vehicle_cache_v3").deleteRecursively()
        File(context.filesDir, "vehicle_cache_v4").deleteRecursively()
        File(context.filesDir, "vehicle_cache_v5").deleteRecursively()
        File(context.filesDir, "vehicle_cache_v6").deleteRecursively()
        File(context.filesDir, "vehicle_cache_v7").deleteRecursively()
        File(context.filesDir, "thumbnails").deleteRecursively()
        dao.clearAll()
    }

    /**
     * Loads and decodes a vehicle's real YFT + YTD assets on demand.
     * Uses offline cached extracted RSC7 payloads if available (never requiring internet),
     * otherwise streams only the requested vehicle's entries directly from its dlc.rpf SAF URI.
     */
    suspend fun loadVehicleForViewer(
        vehicleId: String,
        preferHiLod: Boolean,
        aesKey: ByteArray?
    ): VehicleLoadResult = withContext(Dispatchers.IO) {
        val vehicle = dao.getById(vehicleId) ?: return@withContext VehicleLoadResult.Failure(
            vehicle = VehicleEntity(
                id = vehicleId, displayName = "Unknown", modelName = "", makeName = "",
                vehicleClass = "", dlcFileName = "", dlcFolderPath = "", dlcUriString = "",
                nestedRpfPath = null, yftEntryPath = null, yftHiEntryPath = null, ytdEntryPath = null,
                status = VehicleStatus.DECODE_FAILED.name, errorMessage = "Vehicle not found in index",
                thumbnailPath = null
            ),
            status = VehicleStatus.DECODE_FAILED,
            errorTitle = "المركبة غير موجودة",
            errorDetail = "لم يتم العثور على المركبة المطلوبة في الفهرس المحلي."
        )

        listOf("vehicle_cache_v2", "vehicle_cache_v3", "vehicle_cache_v4", "vehicle_cache_v5", "vehicle_cache_v6").forEach { oldVer ->
            val oldDir = File(context.filesDir, "$oldVer/${vehicle.id}")
            if (oldDir.exists()) oldDir.deleteRecursively()
        }

        val cacheDir = File(context.filesDir, "vehicle_cache_v7/${vehicle.id}")
        val cachedYft = File(cacheDir, "model.rsc7")
        val cachedBaseYft = File(cacheDir, "model_base.rsc7")
        val cachedMetaFile = File(cacheDir, "source_name.txt")
        val cachedColorsFile = File(cacheDir, "original_colors.txt")

        try {
            val rawModel: DecodedVehicleModel
            var decodedTxd: DecodedTextureDictionary? = null
            val sourceModelFile: String
            val originalColors: com.example.scanner.VehiclePaintColors?
            val warnings = mutableListOf<String>()

            if (cachedYft.exists() && cachedYft.length() > 16L) {
                val yftPayload = readCachedRsc7(cachedYft)
                val fallbackBaseYft = if (cachedBaseYft.exists() && cachedBaseYft.length() > 16L) {
                    readCachedRsc7(cachedBaseYft)
                } else null
                val ytdPayloads = cacheDir.listFiles { f -> f.name.startsWith("txd_") && f.name.endsWith(".rsc7") }
                    ?.sortedBy { it.name }
                    ?.mapNotNull { runCatching { readCachedRsc7(it) }.getOrNull() }
                    ?: emptyList()
                sourceModelFile = if (cachedMetaFile.exists()) {
                    cachedMetaFile.readText().trim()
                } else {
                    (vehicle.yftHiEntryPath ?: vehicle.yftEntryPath ?: "${vehicle.modelName}.yft").substringAfterLast('/')
                }
                originalColors = if (cachedColorsFile.exists()) {
                    com.example.scanner.VehiclePaintColors.fromCacheString(cachedColorsFile.readText())
                } else null

                for (ytdP in ytdPayloads) {
                    try {
                        val part = YtdDecoder.decode(ytdP)
                        decodedTxd = if (decodedTxd == null) part else decodedTxd.mergeWith(part)
                    } catch (e: YtdException) {
                        warnings.add(e.message ?: "Texture dictionary decode warning")
                    }
                }
                decodedTxd?.warnings?.let { warnings.addAll(it) }
                rawModel = YftDecoder.decode(yftPayload, vehicle.modelName, fallbackBaseYft)
            } else {
                val bundle = extractAndDecodeFromDlcArchive(vehicle, preferHiLod, aesKey)
                rawModel = bundle.decodedModel
                decodedTxd = bundle.decodedTxd
                sourceModelFile = bundle.sourceModelFile
                originalColors = bundle.originalColors
                warnings.addAll(bundle.warnings)

                // Persist extracted RSC7 payloads so vehicle works completely offline & fast on revisit
                cacheDir.mkdirs()
                writeCachedRsc7(cachedYft, bundle.primaryYft)
                if (bundle.fallbackBaseYft != null) writeCachedRsc7(cachedBaseYft, bundle.fallbackBaseYft)
                bundle.orderedYtds.forEachIndexed { idx, p ->
                    writeCachedRsc7(File(cacheDir, "txd_%02d.rsc7".format(idx)), p)
                }
                runCatching { cachedMetaFile.writeText(sourceModelFile) }
                if (originalColors != null) {
                    runCatching { cachedColorsFile.writeText(originalColors.toCacheString()) }
                }
            }

            if (decodedTxd == null && rawModel.embeddedTextures == null) {
                warnings.add("No external .ytd or embedded texture dictionary found; missing textures reported")
            }

            val resolvedLoaded = LinkedHashSet<String>()
            val resolvedMissing = LinkedHashSet<String>()
            decodedTxd?.textures?.values?.forEach { resolvedLoaded.add(it.name) }
            rawModel.embeddedTextures?.textures?.values?.forEach { resolvedLoaded.add(it.name) }

            fun hasTex(name: String?): Boolean {
                if (name.isNullOrBlank()) return true
                return decodedTxd?.find(name) != null || rawModel.embeddedTextures?.find(name) != null
            }

            for (mat in rawModel.materials) {
                val diffCandidates = (listOfNotNull(mat.diffuseTextureName) + mat.candidateDiffuseTextures).distinct()
                if (diffCandidates.isNotEmpty()) {
                    val matched = diffCandidates.firstOrNull { cand -> hasTex(cand) }
                    if (matched == null) {
                        resolvedMissing.add(diffCandidates.first())
                    }
                }
                if (!mat.normalTextureName.isNullOrBlank() && !hasTex(mat.normalTextureName)) {
                    resolvedMissing.add(mat.normalTextureName)
                }
                if (!mat.specularTextureName.isNullOrBlank() && !hasTex(mat.specularTextureName)) {
                    resolvedMissing.add(mat.specularTextureName)
                }
                if (!mat.detailTextureName.isNullOrBlank() && !hasTex(mat.detailTextureName)) {
                    resolvedMissing.add(mat.detailTextureName)
                }
            }

            val combinedFailedDetails = (
                rawModel.diagnostics.failedPartDetails +
                    warnings.filter { w ->
                        w.contains("Unsupported", ignoreCase = true) ||
                            w.contains("Failed", ignoreCase = true) ||
                            w.contains("No external .ytd", ignoreCase = true)
                    }
                ).distinct().take(40)

            val materialDiagnostics = rawModel.materials.take(64).map { mat ->
                val diffCandidates = (listOfNotNull(mat.diffuseTextureName) + mat.candidateDiffuseTextures).distinct()
                val texDesc = when {
                    diffCandidates.isEmpty() -> {
                        val t = mat.shaderDiffuseTint
                        if (t != null) "tint(${"%.2f".format(t[0])},${"%.2f".format(t[1])},${"%.2f".format(t[2])})"
                        else "shader-only"
                    }
                    else -> {
                        val matched = diffCandidates.firstOrNull { cand -> hasTex(cand) }
                        if (matched != null) "$matched [OK]" else "${diffCandidates.first()} [MISSING]"
                    }
                }
                val extraFlags = buildList {
                    if (!mat.normalTextureName.isNullOrBlank() && !hasTex(mat.normalTextureName)) add("n:${mat.normalTextureName}[MISSING]")
                    if (!mat.specularTextureName.isNullOrBlank() && !hasTex(mat.specularTextureName)) add("s:${mat.specularTextureName}[MISSING]")
                    if (!mat.detailTextureName.isNullOrBlank() && !hasTex(mat.detailTextureName)) add("d:${mat.detailTextureName}[MISSING]")
                }
                val extraSuffix = if (extraFlags.isEmpty()) "" else " | ${extraFlags.joinToString(",")}"
                "#${mat.index} ${mat.shaderName} -> $texDesc (${mat.materialType.name})$extraSuffix"
            }

            val decodedModel = rawModel.copy(
                originalColors = originalColors,
                diagnostics = rawModel.diagnostics.copy(
                    loadedTextureNames = resolvedLoaded.toList().sorted(),
                    missingTextureNames = resolvedMissing.toList().sorted(),
                    failedPartDetails = combinedFailedDetails,
                    materialDiagnostics = materialDiagnostics,
                    sourceModelFile = sourceModelFile
                )
            )
            warnings.addAll(decodedModel.warnings)

            val newStatus = if (cachedYft.exists()) VehicleStatus.CACHED else VehicleStatus.DECODED
            dao.updateDecodeResult(
                id = vehicle.id,
                status = newStatus.name,
                errorMessage = warnings.firstOrNull(),
                verts = decodedModel.totalVertices,
                tris = decodedModel.totalTriangles,
                lod = decodedModel.activeLod,
                cacheDir = cacheDir.absolutePath
            )
            dao.markViewed(vehicle.id, System.currentTimeMillis())

            val updated = dao.getById(vehicle.id) ?: vehicle
            VehicleLoadResult.Success(updated, decodedModel, decodedTxd, warnings)
        } catch (e: RpfException.EncryptedArchive) {
            failAndRecord(vehicle, VehicleStatus.ENCRYPTED_ARCHIVE, "أرشيف RPF مشفر", e.message ?: "الأرشيف مشفر ويتطلب مفتاح فك التشفير")
        } catch (e: RpfException.InvalidMagic) {
            failAndRecord(vehicle, VehicleStatus.CORRUPTED_ARCHIVE, "ملف RPF7 غير صالح", e.message ?: "ترويسة الملف غير صالحة")
        } catch (e: RpfException) {
            failAndRecord(vehicle, VehicleStatus.CORRUPTED_ARCHIVE, "أرشيف تالف", e.message ?: "تعذر قراءة الأرشيف")
        } catch (e: YftException.UnsupportedVersion) {
            failAndRecord(vehicle, VehicleStatus.UNSUPPORTED_YFT, "إصدار YFT غير مدعوم", e.message ?: "الإصدار غير مدعوم")
        } catch (e: YftException) {
            failAndRecord(vehicle, VehicleStatus.DECODE_FAILED, "فشل فك نموذج YFT", e.message ?: "تعذر فك هندسة المركبة")
        } catch (e: OutOfMemoryError) {
            failAndRecord(vehicle, VehicleStatus.OUT_OF_MEMORY, "الذاكرة غير كافية", "حجم بيانات المركبة يتجاوز الذاكرة المتاحة")
        } catch (e: Exception) {
            failAndRecord(vehicle, VehicleStatus.DECODE_FAILED, "خطأ في تحميل المركبة", e.message ?: "حدث خطأ غير متوقع")
        }
    }

    private suspend fun failAndRecord(
        vehicle: VehicleEntity,
        status: VehicleStatus,
        title: String,
        detail: String
    ): VehicleLoadResult.Failure {
        dao.updateDecodeResult(vehicle.id, status.name, detail, 0, 0, -1, vehicle.cachedDirPath)
        val updated = dao.getById(vehicle.id) ?: vehicle
        return VehicleLoadResult.Failure(updated, status, title, detail)
    }

    private data class ExtractedAssetBundle(
        val primaryYft: Rsc7Payload,
        val fallbackBaseYft: Rsc7Payload?,
        /** Ordered lowest-priority (shared/parent) to highest-priority (vehicle +hi.ytd) */
        val orderedYtds: List<Rsc7Payload>,
        val decodedModel: DecodedVehicleModel,
        val decodedTxd: DecodedTextureDictionary?,
        val originalColors: com.example.scanner.VehiclePaintColors?,
        val sourceModelFile: String,
        val warnings: List<String> = emptyList()
    )

    private fun extractAndDecodeFromDlcArchive(
        vehicle: VehicleEntity,
        preferHiLod: Boolean,
        aesKey: ByteArray?
    ): ExtractedAssetBundle {
        val uri = Uri.parse(vehicle.dlcUriString)
        val pfd = context.contentResolver.openFileDescriptor(uri, "r")
            ?: throw RpfException.CorruptedArchive("Cannot open ${vehicle.dlcFileName}")
        val tmpDir = File(context.cacheDir, "rpf_extract_tmp").apply { mkdirs() }
        val extractWarnings = mutableListOf<String>()

        return try {
            SafFileSeekableSource(pfd).use { src ->
                Rpf7Archive.open(src, aesKey).use { root ->
                    val txdParents = HashMap<String, String>()
                    val customCarCols = HashMap<Int, FloatArray>()
                    val carVarXmls = mutableListOf<ByteArray>()

                    fun scanMetadataIn(archive: Rpf7Archive) {
                        for (metaEntry in archive.findByName("vehicles.meta").filterIsInstance<RpfEntry.BinaryFile>()) {
                            runCatching { txdParents.putAll(VehiclesMetaParser.parseTxdRelationships(archive.extractBinary(metaEntry))) }
                        }
                        for (colsEntry in archive.findByName("carcols.meta").filterIsInstance<RpfEntry.BinaryFile>()) {
                            runCatching { customCarCols.putAll(com.example.scanner.CarVariationsParser.parseCarCols(archive.extractBinary(colsEntry))) }
                        }
                        for (varsEntry in archive.findByName("carvariations.meta").filterIsInstance<RpfEntry.BinaryFile>()) {
                            runCatching { carVarXmls.add(archive.extractBinary(varsEntry)) }
                        }
                    }

                    scanMetadataIn(root)

                    val openedSubArchives = mutableListOf<Rpf7Archive>()
                    try {
                        val arch = if (vehicle.nestedRpfPath != null) {
                            val segments = vehicle.nestedRpfPath.split("::")
                            var current: Rpf7Archive = root
                            for (seg in segments) {
                                val nestedEntry = current.entries
                                    .filterIsInstance<RpfEntry.BinaryFile>()
                                    .firstOrNull { it.path.equals(seg, ignoreCase = true) }
                                    ?: throw RpfException.EntryNotFound(seg)
                                current = current.openNestedRpf(nestedEntry, tmpDir)
                                openedSubArchives.add(current)
                            }
                            current
                        } else {
                            root
                        }

                        if (arch !== root) scanMetadataIn(arch)

                        val chosenYftPath = if (preferHiLod && vehicle.yftHiEntryPath != null) {
                            vehicle.yftHiEntryPath
                        } else {
                            vehicle.yftEntryPath ?: vehicle.yftHiEntryPath
                        } ?: throw RpfException.EntryNotFound("${vehicle.modelName}.yft")

                        val resources = arch.entries.filterIsInstance<RpfEntry.ResourceFile>()
                        val yftEntry = resources.firstOrNull { it.path.equals(chosenYftPath, ignoreCase = true) }
                            ?: throw RpfException.EntryNotFound(chosenYftPath)

                        val primaryYft = arch.extractResource(yftEntry)

                        // If _hi.yft was selected and base .yft also exists, extract it for split FragTypeChild merging / fallback
                        val fallbackBaseYft = if (
                            vehicle.yftHiEntryPath != null &&
                            vehicle.yftEntryPath != null &&
                            !chosenYftPath.equals(vehicle.yftEntryPath, ignoreCase = true)
                        ) {
                            resources.firstOrNull { it.path.equals(vehicle.yftEntryPath, ignoreCase = true) }
                                ?.let { baseEntry ->
                                    runCatching { arch.extractResource(baseEntry) }
                                        .onFailure { err ->
                                            extractWarnings.add("Base .yft fallback extract failed (${baseEntry.name}): ${err.message}")
                                        }
                                        .getOrNull()
                                }
                        } else null

                        // Collect YTD layers in priority order:
                        // 1. vehshare*.ytd / shared parent TXDs & fallback TXDs (lowest priority)
                        // 2. primary base .ytd
                        // 3. +hi.ytd override (highest priority)
                        val lowPriorityYtds = mutableListOf<Rsc7Payload>()
                        val primaryYtds = mutableListOf<Rsc7Payload>()
                        val hiYtds = mutableListOf<Rsc7Payload>()
                        val addedKeys = HashSet<String>()

                        fun addYtdTo(
                            dest: MutableList<Rsc7Payload>,
                            archive: Rpf7Archive,
                            tag: String,
                            entry: RpfEntry.ResourceFile
                        ): Boolean {
                            val key = "$tag:${entry.path.lowercase()}"
                            if (!addedKeys.add(key)) return false
                            return try {
                                dest.add(archive.extractResource(entry))
                                true
                            } catch (e: Exception) {
                                extractWarnings.add("Failed to extract ${entry.name}: ${e.message}")
                                false
                            }
                        }

                        val allYtdsInArch = resources.filter { it.name.lowercase().endsWith(".ytd") }
                        val allYtdsInRoot = if (arch !== root) {
                            root.entries.filterIsInstance<RpfEntry.ResourceFile>().filter { it.name.lowercase().endsWith(".ytd") }
                        } else emptyList()

                        // Walk txdRelationships parent chain (e.g. car -> car_shared -> vehshare)
                        val baseTxdName = vehicle.ytdEntryPath
                            ?.substringAfterLast('/')
                            ?.lowercase()
                            ?.removeSuffix("+hi.ytd")
                            ?.removeSuffix(".ytd")
                            ?: vehicle.modelName.lowercase()

                        val parentChain = mutableListOf<String>()
                        var cursor: String? = baseTxdName
                        val seenNames = HashSet<String>()
                        while (cursor != null && seenNames.add(cursor) && parentChain.size < 6) {
                            val p = txdParents[cursor]
                            if (p != null) {
                                parentChain.add(p)
                                cursor = p
                            } else {
                                cursor = null
                            }
                        }

                        // 1a. Generic shared vehshare*.ytd
                        for (y in allYtdsInArch) {
                            if (y.name.lowercase().contains("vehshare")) addYtdTo(lowPriorityYtds, arch, "arch", y)
                        }
                        for (y in allYtdsInRoot) {
                            if (y.name.lowercase().contains("vehshare")) addYtdTo(lowPriorityYtds, root, "root", y)
                        }
                        // 1b. Parent TXDs from txdRelationships (furthest ancestor first)
                        for (pName in parentChain.reversed()) {
                            allYtdsInArch.firstOrNull { it.name.equals("$pName.ytd", ignoreCase = true) }
                                ?.let { addYtdTo(lowPriorityYtds, arch, "arch", it) }
                            allYtdsInRoot.firstOrNull { it.name.equals("$pName.ytd", ignoreCase = true) }
                                ?.let { addYtdTo(lowPriorityYtds, root, "root", it) }
                        }

                        // 2. Primary vehicle .ytd (check target archive first, then root dlc.rpf)
                        val primaryFileNames = linkedSetOf(
                            "${baseTxdName}.ytd",
                            "${vehicle.modelName.lowercase()}.ytd"
                        )
                        val primaryYtdInArch = vehicle.ytdEntryPath?.let { ytdPath ->
                            allYtdsInArch.firstOrNull { it.path.equals(ytdPath, ignoreCase = true) }
                        } ?: allYtdsInArch.firstOrNull { it.name.lowercase() in primaryFileNames }
                        var foundPrimary = false
                        if (primaryYtdInArch != null) {
                            foundPrimary = addYtdTo(primaryYtds, arch, "arch", primaryYtdInArch)
                        } else {
                            val primaryInRoot = allYtdsInRoot.firstOrNull { it.name.lowercase() in primaryFileNames }
                            if (primaryInRoot != null) {
                                foundPrimary = addYtdTo(primaryYtds, root, "root", primaryInRoot)
                            }
                        }

                        // 3. High-res +hi.ytd override (target archive or root)
                        val hiYtdNames = setOf("${baseTxdName}+hi.ytd", "${vehicle.modelName.lowercase()}+hi.ytd")
                        var foundHi = false
                        for (y in allYtdsInArch) {
                            if (y.name.lowercase() in hiYtdNames) {
                                if (addYtdTo(hiYtds, arch, "arch", y)) foundHi = true
                            }
                        }
                        for (y in allYtdsInRoot) {
                            if (y.name.lowercase() in hiYtdNames) {
                                if (addYtdTo(hiYtds, root, "root", y)) foundHi = true
                            }
                        }

                        // 3b. Load remaining fallback .ytd files from single-vehicle/small archives, shared dictionaries, or matching prefixes
                        val modelLow = vehicle.modelName.lowercase()
                        val sharedKeywords = listOf("share", "common", "wheel", "tire", "tyre", "interior", "engine", "bike", "moto", "tex")
                        for (y in allYtdsInArch) {
                            val lowStem = y.name.lowercase().removeSuffix(".ytd")
                            val matchesModel = lowStem.contains(modelLow) || (baseTxdName.length >= 3 && lowStem.contains(baseTxdName))
                            val matchesShared = sharedKeywords.any { lowStem.contains(it) }
                            if (matchesModel || matchesShared || ((!foundPrimary || !foundHi) && allYtdsInArch.size <= 24)) {
                                addYtdTo(lowPriorityYtds, arch, "arch", y)
                            }
                        }
                        for (y in allYtdsInRoot) {
                            val lowStem = y.name.lowercase().removeSuffix(".ytd")
                            val matchesModel = lowStem.contains(modelLow) || (baseTxdName.length >= 3 && lowStem.contains(baseTxdName))
                            val matchesShared = sharedKeywords.any { lowStem.contains(it) }
                            if (matchesModel || matchesShared || (!foundPrimary && allYtdsInRoot.size <= 16)) {
                                addYtdTo(lowPriorityYtds, root, "root", y)
                            }
                        }

                        // 4. Search sibling nested .rpf files (up to 2 levels deep) in dlc.rpf for shared/primary/+hi YTDs and carcols/carvariations
                        val siblingRpfs = root.findByExtension(".rpf")
                            .filterIsInstance<RpfEntry.BinaryFile>()
                            .filter { !it.path.equals(vehicle.nestedRpfPath, ignoreCase = true) }

                        fun inspectSiblingYtds(archive: Rpf7Archive, tag: String, archNameLow: String) {
                            val likelyTextureRpf = !foundPrimary || !foundHi ||
                                archNameLow.contains("tex") || archNameLow.contains("share") ||
                                archNameLow.contains("veh") || archNameLow.contains("x64")
                            if (!likelyTextureRpf) return
                            val sibYtds = archive.findByExtension(".ytd").filterIsInstance<RpfEntry.ResourceFile>()
                            for (y in sibYtds) {
                                val low = y.name.lowercase()
                                val lowStem = low.removeSuffix(".ytd")
                                when {
                                    low in hiYtdNames -> if (addYtdTo(hiYtds, archive, tag, y)) foundHi = true
                                    low in primaryFileNames -> if (addYtdTo(primaryYtds, archive, tag, y)) foundPrimary = true
                                    low.contains("vehshare") ||
                                        parentChain.any { low == "$it.ytd" } ||
                                        lowStem.contains(modelLow) ||
                                        ((!foundPrimary || !foundHi) && sibYtds.size <= 16) ->
                                        addYtdTo(lowPriorityYtds, archive, tag, y)
                                }
                            }
                        }

                        var crossArchBaseYft = fallbackBaseYft
                        for (sibEntry in siblingRpfs) {
                            runCatching {
                                root.openNestedRpf(sibEntry, tmpDir).use { sib ->
                                    scanMetadataIn(sib)
                                    inspectSiblingYtds(sib, "sib_${sibEntry.name}", sibEntry.name.lowercase())
                                    if (crossArchBaseYft == null && vehicle.yftHiEntryPath != null) {
                                        sib.findByExtension(".yft").filterIsInstance<RpfEntry.ResourceFile>()
                                            .firstOrNull { it.name.equals("$modelLow.yft", ignoreCase = true) }
                                            ?.let { baseE -> crossArchBaseYft = runCatching { sib.extractResource(baseE) }.getOrNull() }
                                    }
                                    val level2Rpfs = sib.findByExtension(".rpf")
                                        .filterIsInstance<RpfEntry.BinaryFile>()
                                        .filter { !"$sibEntry::${it.path}".equals(vehicle.nestedRpfPath, ignoreCase = true) }
                                    for (sub2Entry in level2Rpfs) {
                                        runCatching {
                                            sib.openNestedRpf(sub2Entry, tmpDir).use { sub2 ->
                                                scanMetadataIn(sub2)
                                                inspectSiblingYtds(sub2, "sib2_${sibEntry.name}_${sub2Entry.name}", sub2Entry.name.lowercase())
                                                if (crossArchBaseYft == null && vehicle.yftHiEntryPath != null) {
                                                    sub2.findByExtension(".yft").filterIsInstance<RpfEntry.ResourceFile>()
                                                        .firstOrNull { it.name.equals("$modelLow.yft", ignoreCase = true) }
                                                        ?.let { baseE -> crossArchBaseYft = runCatching { sub2.extractResource(baseE) }.getOrNull() }
                                                }
                                            }
                                        }
                                    }
                                }
                            }.onFailure { err ->
                                extractWarnings.add("Sibling RPF ${sibEntry.name} warning: ${err.message}")
                            }
                        }

                        // Decode YFT & current YTD layers so we can hunt down any remaining missing material textures across the DLC
                        val orderedYtds = (lowPriorityYtds + primaryYtds + hiYtds).toMutableList()
                        var decodedTxd: DecodedTextureDictionary? = null
                        for (ytdP in orderedYtds) {
                            try {
                                val part = YtdDecoder.decode(ytdP)
                                decodedTxd = if (decodedTxd == null) part else decodedTxd.mergeWith(part)
                            } catch (e: YtdException) {
                                extractWarnings.add(e.message ?: "Texture dictionary decode warning")
                            }
                        }
                        decodedTxd?.warnings?.let { extractWarnings.addAll(it) }

                        val rawModel = YftDecoder.decode(primaryYft, vehicle.modelName, crossArchBaseYft)

                        fun texExists(name: String?): Boolean {
                            if (name.isNullOrBlank()) return true
                            return decodedTxd?.find(name) != null || rawModel.embeddedTextures?.find(name) != null
                        }

                        val missingNeeded = LinkedHashSet<String>()
                        for (mat in rawModel.materials) {
                            val diffCands = (listOfNotNull(mat.diffuseTextureName) + mat.candidateDiffuseTextures).distinct()
                            if (diffCands.isNotEmpty() && diffCands.none { texExists(it) }) {
                                diffCands.forEach { missingNeeded.add(DecodedTextureDictionary.normalizeKey(it)) }
                            }
                            if (!mat.normalTextureName.isNullOrBlank() && !texExists(mat.normalTextureName)) {
                                missingNeeded.add(DecodedTextureDictionary.normalizeKey(mat.normalTextureName))
                            }
                            if (!mat.specularTextureName.isNullOrBlank() && !texExists(mat.specularTextureName)) {
                                missingNeeded.add(DecodedTextureDictionary.normalizeKey(mat.specularTextureName))
                            }
                            if (!mat.detailTextureName.isNullOrBlank() && !texExists(mat.detailTextureName)) {
                                missingNeeded.add(DecodedTextureDictionary.normalizeKey(mat.detailTextureName))
                            }
                        }

                        // Targeted fallback scan: inspect remaining unvisited .ytd entries in arch, root, and siblings/deep RPFs if textures remain missing
                        if (missingNeeded.isNotEmpty()) {
                            fun scanRemainingYtds(archive: Rpf7Archive, tag: String, entries: List<RpfEntry.ResourceFile>) {
                                for (y in entries) {
                                    if (missingNeeded.isEmpty()) break
                                    val key = "$tag:${y.path.lowercase()}"
                                    if (key in addedKeys) continue
                                    runCatching {
                                        val payload = archive.extractResource(y)
                                        val candDict = YtdDecoder.decode(payload)
                                        val hits = missingNeeded.filter { candDict.find(it) != null }
                                        if (hits.isNotEmpty()) {
                                            addedKeys.add(key)
                                            orderedYtds.add(0, payload)
                                            decodedTxd = if (decodedTxd == null) candDict else candDict.mergeWith(decodedTxd!!)
                                            hits.forEach { missingNeeded.remove(it) }
                                        }
                                    }
                                }
                            }

                            scanRemainingYtds(arch, "arch", allYtdsInArch)
                            if (missingNeeded.isNotEmpty()) {
                                scanRemainingYtds(root, "root", allYtdsInRoot)
                            }
                            if (missingNeeded.isNotEmpty()) {
                                for (sibEntry in siblingRpfs) {
                                    if (missingNeeded.isEmpty()) break
                                    runCatching {
                                        root.openNestedRpf(sibEntry, tmpDir).use { sib ->
                                            val sibYtds = sib.findByExtension(".ytd").filterIsInstance<RpfEntry.ResourceFile>()
                                            scanRemainingYtds(sib, "sib_${sibEntry.name}", sibYtds)
                                            if (missingNeeded.isNotEmpty()) {
                                                val level2Rpfs = sib.findByExtension(".rpf").filterIsInstance<RpfEntry.BinaryFile>()
                                                for (sub2Entry in level2Rpfs) {
                                                    if (missingNeeded.isEmpty()) break
                                                    runCatching {
                                                        sib.openNestedRpf(sub2Entry, tmpDir).use { sub2 ->
                                                            val sub2Ytds = sub2.findByExtension(".ytd").filterIsInstance<RpfEntry.ResourceFile>()
                                                            scanRemainingYtds(sub2, "sib2_${sibEntry.name}_${sub2Entry.name}", sub2Ytds)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        var originalColors: com.example.scanner.VehiclePaintColors? = null
                        for (varsXml in carVarXmls) {
                            val parsedVars = com.example.scanner.CarVariationsParser.parseCarVariations(varsXml, customCarCols)
                            val found = parsedVars[modelLow] ?: parsedVars[baseTxdName]
                            if (found != null) {
                                originalColors = found
                                break
                            }
                        }

                        ExtractedAssetBundle(
                            primaryYft = primaryYft,
                            fallbackBaseYft = crossArchBaseYft,
                            orderedYtds = orderedYtds,
                            decodedModel = rawModel,
                            decodedTxd = decodedTxd,
                            originalColors = originalColors,
                            sourceModelFile = chosenYftPath.substringAfterLast('/'),
                            warnings = extractWarnings
                        )
                    } finally {
                        openedSubArchives.asReversed().forEach { sub ->
                            runCatching { sub.close() }
                        }
                    }
                }
            }
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    /**
     * Imports raw RSC7 files converted via Online Mode into the local offline cache.
     */
    suspend fun importOnlineConvertedFiles(vehicleId: String, yftFile: File, ytdFile: File?) =
        withContext(Dispatchers.IO) {
            val cacheDir = File(context.filesDir, "vehicle_cache/$vehicleId").apply { mkdirs() }
            if (yftFile.exists()) {
                val payload = parseStandaloneRsc7File(yftFile)
                writeCachedRsc7(File(cacheDir, "model.rsc7"), payload)
            }
            if (ytdFile != null && ytdFile.exists()) {
                val payload = parseStandaloneRsc7File(ytdFile)
                writeCachedRsc7(File(cacheDir, "textures.rsc7"), payload)
            }
        }

    private fun parseStandaloneRsc7File(file: File): Rsc7Payload {
        val bytes = file.readBytes()
        if (bytes.size < 16) throw RpfException.CorruptedArchive("Downloaded RSC7 file too small")
        val bb = ByteBuffer.wrap(bytes, 0, 16).order(ByteOrder.LITTLE_ENDIAN)
        val magic = bb.int.toUInt()
        val ver = bb.int
        val sysFlags = bb.int.toUInt()
        val gfxFlags = bb.int.toUInt()
        val sysSize = Rsc7Flags.getSizeFromFlags(sysFlags)
        val gfxSize = Rsc7Flags.getSizeFromFlags(gfxFlags)

        val body = bytes.copyOfRange(16, bytes.size)
        val inflated = runCatching {
            val inf = Inflater(true)
            inf.setInput(body)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16384)
            while (!inf.finished()) {
                val c = inf.inflate(buf)
                if (c == 0) break
                out.write(buf, 0, c)
            }
            inf.end()
            out.toByteArray()
        }.getOrElse { body }

        val sEnd = sysSize.coerceAtMost(inflated.size)
        val gEnd = (sEnd + gfxSize).coerceAtMost(inflated.size)
        return Rsc7Payload(
            header = Rsc7Header(magic, ver, sysFlags, gfxFlags, sysSize, gfxSize),
            systemData = inflated.copyOfRange(0, sEnd),
            graphicsData = if (gEnd > sEnd) inflated.copyOfRange(sEnd, gEnd) else ByteArray(0)
        )
    }

    private fun writeCachedRsc7(file: File, payload: Rsc7Payload) {
        val hdr = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(payload.header.version)
            putInt(payload.header.systemFlags.toInt())
            putInt(payload.header.graphicsFlags.toInt())
            putInt(payload.systemData.size)
            putInt(payload.graphicsData.size)
        }.array()
        FileOutputStream(file).use { fos ->
            fos.write(hdr)
            fos.write(payload.systemData)
            fos.write(payload.graphicsData)
        }
    }

    private fun readCachedRsc7(file: File): Rsc7Payload {
        val all = file.readBytes()
        val bb = ByteBuffer.wrap(all, 0, 20).order(ByteOrder.LITTLE_ENDIAN)
        val ver = bb.int
        val sysFlags = bb.int.toUInt()
        val gfxFlags = bb.int.toUInt()
        val sysLen = bb.int
        val gfxLen = bb.int
        val sysData = all.copyOfRange(20, (20 + sysLen).coerceAtMost(all.size))
        val gfxData = all.copyOfRange(
            (20 + sysLen).coerceAtMost(all.size),
            (20 + sysLen + gfxLen).coerceAtMost(all.size)
        )
        return Rsc7Payload(
            header = Rsc7Header(Rpf7Archive.RSC7_MAGIC, ver, sysFlags, gfxFlags, sysLen, gfxLen),
            systemData = sysData,
            graphicsData = gfxData
        )
    }

    fun exportDlcToTempFileForOnline(vehicle: VehicleEntity): File? {
        val uri = Uri.parse(vehicle.dlcUriString)
        val out = File(context.cacheDir, "upload_${vehicle.id}.rpf")
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(out).use { output -> input.copyTo(output) }
        } ?: return null
        return out
    }

    private fun computeVehicleId(dlcUri: String, modelName: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$dlcUri::$modelName".toByteArray())
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }
}
