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

        val legacyV2Dir = File(context.filesDir, "vehicle_cache_v2/${vehicle.id}")
        if (legacyV2Dir.exists()) legacyV2Dir.deleteRecursively()
        val legacyV3Dir = File(context.filesDir, "vehicle_cache_v3/${vehicle.id}")
        if (legacyV3Dir.exists()) legacyV3Dir.deleteRecursively()
        val legacyV4Dir = File(context.filesDir, "vehicle_cache_v4/${vehicle.id}")
        if (legacyV4Dir.exists()) legacyV4Dir.deleteRecursively()

        val cacheDir = File(context.filesDir, "vehicle_cache_v5/${vehicle.id}")
        val cachedYft = File(cacheDir, "model.rsc7")
        val cachedBaseYft = File(cacheDir, "model_base.rsc7")
        val cachedMetaFile = File(cacheDir, "source_name.txt")

        try {
            val yftPayload: Rsc7Payload
            val fallbackBaseYft: Rsc7Payload?
            val ytdPayloads: List<Rsc7Payload>
            val sourceModelFile: String
            val extractWarnings = mutableListOf<String>()

            if (cachedYft.exists() && cachedYft.length() > 16L) {
                yftPayload = readCachedRsc7(cachedYft)
                fallbackBaseYft = if (cachedBaseYft.exists() && cachedBaseYft.length() > 16L) {
                    readCachedRsc7(cachedBaseYft)
                } else null
                ytdPayloads = cacheDir.listFiles { f -> f.name.startsWith("txd_") && f.name.endsWith(".rsc7") }
                    ?.sortedBy { it.name }
                    ?.mapNotNull { runCatching { readCachedRsc7(it) }.getOrNull() }
                    ?: emptyList()
                sourceModelFile = if (cachedMetaFile.exists()) {
                    cachedMetaFile.readText().trim()
                } else {
                    (vehicle.yftHiEntryPath ?: vehicle.yftEntryPath ?: "${vehicle.modelName}.yft").substringAfterLast('/')
                }
            } else {
                val bundle = extractFromDlcArchive(vehicle, preferHiLod, aesKey)
                yftPayload = bundle.primaryYft
                fallbackBaseYft = bundle.fallbackBaseYft
                ytdPayloads = bundle.orderedYtds
                sourceModelFile = bundle.sourceModelFile
                extractWarnings.addAll(bundle.warnings)
                // Persist extracted RSC7 payloads so vehicle works completely offline & fast on revisit
                cacheDir.mkdirs()
                writeCachedRsc7(cachedYft, yftPayload)
                if (fallbackBaseYft != null) writeCachedRsc7(cachedBaseYft, fallbackBaseYft)
                ytdPayloads.forEachIndexed { idx, p ->
                    writeCachedRsc7(File(cacheDir, "txd_%02d.rsc7".format(idx)), p)
                }
                runCatching { cachedMetaFile.writeText(sourceModelFile) }
            }

            val warnings = mutableListOf<String>()
            warnings.addAll(extractWarnings)
            var decodedTxd: DecodedTextureDictionary? = null
            for (ytdP in ytdPayloads) {
                try {
                    val part = YtdDecoder.decode(ytdP)
                    decodedTxd = if (decodedTxd == null) part else decodedTxd.mergeWith(part)
                } catch (e: YtdException) {
                    warnings.add(e.message ?: "Texture dictionary decode warning")
                }
            }
            decodedTxd?.warnings?.let { warnings.addAll(it) }
            if (decodedTxd == null) {
                warnings.add("No external .ytd found; using embedded/shader defaults")
            }

            val rawModel = YftDecoder.decode(yftPayload, vehicle.modelName, fallbackBaseYft)
            val resolvedLoaded = LinkedHashSet<String>()
            val resolvedMissing = LinkedHashSet<String>()
            decodedTxd?.textures?.values?.forEach { resolvedLoaded.add(it.name) }
            rawModel.embeddedTextures?.textures?.values?.forEach { resolvedLoaded.add(it.name) }

            for (mat in rawModel.materials) {
                val diffCandidates = (listOfNotNull(mat.diffuseTextureName) + mat.candidateDiffuseTextures).distinct()
                if (diffCandidates.isNotEmpty()) {
                    val matched = diffCandidates.firstOrNull { cand ->
                        decodedTxd?.find(cand) != null || rawModel.embeddedTextures?.find(cand) != null
                    }
                    if (matched == null) {
                        resolvedMissing.add(diffCandidates.first())
                    }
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

            val materialDiagnostics = rawModel.materials.take(32).map { mat ->
                val diffCandidates = (listOfNotNull(mat.diffuseTextureName) + mat.candidateDiffuseTextures).distinct()
                val texDesc = when {
                    diffCandidates.isEmpty() -> {
                        val t = mat.shaderDiffuseTint
                        if (t != null) "tint(${"%.2f".format(t[0])},${"%.2f".format(t[1])},${"%.2f".format(t[2])})"
                        else "shader-only"
                    }
                    else -> {
                        val matched = diffCandidates.firstOrNull { cand ->
                            decodedTxd?.find(cand) != null || rawModel.embeddedTextures?.find(cand) != null
                        }
                        if (matched != null) "$matched [OK]" else "${diffCandidates.first()} [MISSING]"
                    }
                }
                "#${mat.index} ${mat.shaderName} -> $texDesc (${mat.materialType.name})"
            }

            val decodedModel = rawModel.copy(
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
        val sourceModelFile: String,
        val warnings: List<String> = emptyList()
    )

    private fun extractFromDlcArchive(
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
                    // Parse txdRelationships from vehicles.meta inside dlc.rpf
                    val txdParents = HashMap<String, String>()
                    for (metaEntry in root.findByName("vehicles.meta").filterIsInstance<RpfEntry.BinaryFile>()) {
                        runCatching { txdParents.putAll(VehiclesMetaParser.parseTxdRelationships(root.extractBinary(metaEntry))) }
                    }

                    val targetArchive = if (vehicle.nestedRpfPath != null) {
                        val nestedEntry = root.entries
                            .filterIsInstance<RpfEntry.BinaryFile>()
                            .firstOrNull { it.path.equals(vehicle.nestedRpfPath, ignoreCase = true) }
                            ?: throw RpfException.EntryNotFound(vehicle.nestedRpfPath)
                        root.openNestedRpf(nestedEntry, tmpDir)
                    } else {
                        root
                    }

                    targetArchive.use { arch ->
                        for (metaEntry in arch.findByName("vehicles.meta").filterIsInstance<RpfEntry.BinaryFile>()) {
                            runCatching { txdParents.putAll(VehiclesMetaParser.parseTxdRelationships(arch.extractBinary(metaEntry))) }
                        }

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

                        // 4. Search sibling nested .rpf files in dlc.rpf for shared/primary/+hi YTDs
                        val siblingRpfs = root.findByExtension(".rpf")
                            .filterIsInstance<RpfEntry.BinaryFile>()
                            .filter { !it.path.equals(vehicle.nestedRpfPath, ignoreCase = true) }
                        for (sibEntry in siblingRpfs) {
                            val sibLow = sibEntry.name.lowercase()
                            val likelyTextureRpf = !foundPrimary || !foundHi ||
                                sibLow.contains("tex") || sibLow.contains("share") || sibLow.contains("veh")
                            if (!likelyTextureRpf) continue
                            runCatching {
                                root.openNestedRpf(sibEntry, tmpDir).use { sib ->
                                    val sibYtds = sib.findByExtension(".ytd").filterIsInstance<RpfEntry.ResourceFile>()
                                    for (y in sibYtds) {
                                        val low = y.name.lowercase()
                                        val lowStem = low.removeSuffix(".ytd")
                                        when {
                                            low in hiYtdNames -> addYtdTo(hiYtds, sib, "sib_${sibEntry.name}", y)
                                            low in primaryFileNames -> addYtdTo(primaryYtds, sib, "sib_${sibEntry.name}", y)
                                            low.contains("vehshare") ||
                                                parentChain.any { low == "$it.ytd" } ||
                                                lowStem.contains(modelLow) ||
                                                ((!foundPrimary || !foundHi) && sibYtds.size <= 16) ->
                                                addYtdTo(lowPriorityYtds, sib, "sib_${sibEntry.name}", y)
                                        }
                                    }
                                }
                            }.onFailure { err ->
                                extractWarnings.add("Sibling RPF ${sibEntry.name} warning: ${err.message}")
                            }
                        }

                        ExtractedAssetBundle(
                            primaryYft = primaryYft,
                            fallbackBaseYft = fallbackBaseYft,
                            orderedYtds = lowPriorityYtds + primaryYtds + hiYtds,
                            sourceModelFile = chosenYftPath.substringAfterLast('/'),
                            warnings = extractWarnings
                        )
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
