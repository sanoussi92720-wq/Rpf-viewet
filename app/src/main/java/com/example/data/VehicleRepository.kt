package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.example.renderer.VehicleGlRenderer
import com.example.rpf.FileSeekableSource
import com.example.rpf.Rpf7Archive
import com.example.rpf.RpfEntry
import com.example.rpf.RpfException
import com.example.rpf.RpfEncryption
import com.example.rpf.Rsc7Flags
import com.example.rpf.Rsc7Header
import com.example.rpf.Rsc7Payload
import com.example.rpf.SafFileSeekableSource
import com.example.scanner.FolderScanner
import com.example.scanner.ScanProgress
import com.example.scanner.ScannedVehicleCandidate
import com.example.scanner.VehicleStatus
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
            errorTitle = "Vehicle Record Missing",
            errorDetail = "The requested vehicle was not found in the local gallery index."
        )

        val cacheDir = File(context.filesDir, "vehicle_cache/${vehicle.id}")
        val cachedYft = File(cacheDir, "model.rsc7")
        val cachedYtd = File(cacheDir, "textures.rsc7")

        try {
            val yftPayload: Rsc7Payload
            val ytdPayload: Rsc7Payload?

            if (cachedYft.exists() && cachedYft.length() > 16L) {
                yftPayload = readCachedRsc7(cachedYft)
                ytdPayload = if (cachedYtd.exists() && cachedYtd.length() > 16L) readCachedRsc7(cachedYtd) else null
            } else {
                val (extractedYft, extractedYtd) = extractFromDlcArchive(vehicle, preferHiLod, aesKey)
                yftPayload = extractedYft
                ytdPayload = extractedYtd
                // Persist extracted RSC7 payloads so vehicle works completely offline & fast on revisit
                cacheDir.mkdirs()
                writeCachedRsc7(cachedYft, yftPayload)
                if (ytdPayload != null) writeCachedRsc7(cachedYtd, ytdPayload)
            }

            val warnings = mutableListOf<String>()
            val decodedTxd = if (ytdPayload != null) {
                try {
                    YtdDecoder.decode(ytdPayload)
                } catch (e: YtdException) {
                    warnings.add(e.message ?: "Texture dictionary decode warning")
                    null
                }
            } else {
                warnings.add("No external .ytd found; using embedded/shader defaults")
                null
            }

            val decodedModel = YftDecoder.decode(yftPayload, vehicle.modelName)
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
            failAndRecord(vehicle, VehicleStatus.ENCRYPTED_ARCHIVE, "Encrypted RPF Archive", e.message ?: "Archive is encrypted")
        } catch (e: RpfException.InvalidMagic) {
            failAndRecord(vehicle, VehicleStatus.CORRUPTED_ARCHIVE, "Invalid RPF7 File", e.message ?: "Invalid header")
        } catch (e: RpfException) {
            failAndRecord(vehicle, VehicleStatus.CORRUPTED_ARCHIVE, "Corrupted Archive", e.message ?: "Archive read failed")
        } catch (e: YftException.UnsupportedVersion) {
            failAndRecord(vehicle, VehicleStatus.UNSUPPORTED_YFT, "Unsupported YFT Version", e.message ?: "Unsupported version")
        } catch (e: YftException) {
            failAndRecord(vehicle, VehicleStatus.DECODE_FAILED, "YFT Decode Failure", e.message ?: "Failed to decode geometry")
        } catch (e: OutOfMemoryError) {
            failAndRecord(vehicle, VehicleStatus.OUT_OF_MEMORY, "Insufficient Memory", "Vehicle buffers exceeded device heap memory")
        } catch (e: Exception) {
            failAndRecord(vehicle, VehicleStatus.DECODE_FAILED, "Vehicle Load Error", e.message ?: "Unexpected failure")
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

    private fun extractFromDlcArchive(
        vehicle: VehicleEntity,
        preferHiLod: Boolean,
        aesKey: ByteArray?
    ): Pair<Rsc7Payload, Rsc7Payload?> {
        val uri = Uri.parse(vehicle.dlcUriString)
        val pfd = context.contentResolver.openFileDescriptor(uri, "r")
            ?: throw RpfException.CorruptedArchive("Cannot open ${vehicle.dlcFileName}")
        val tmpDir = File(context.cacheDir, "rpf_extract_tmp").apply { mkdirs() }

        return try {
            SafFileSeekableSource(pfd).use { src ->
                Rpf7Archive.open(src, aesKey).use { root ->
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
                        val chosenYftPath = if (preferHiLod && vehicle.yftHiEntryPath != null) {
                            vehicle.yftHiEntryPath
                        } else {
                            vehicle.yftEntryPath ?: vehicle.yftHiEntryPath
                        } ?: throw RpfException.EntryNotFound("${vehicle.modelName}.yft")

                        val yftEntry = arch.entries
                            .filterIsInstance<RpfEntry.ResourceFile>()
                            .firstOrNull { it.path.equals(chosenYftPath, ignoreCase = true) }
                            ?: throw RpfException.EntryNotFound(chosenYftPath)

                        val yftPayload = arch.extractResource(yftEntry)

                        val ytdPayload = vehicle.ytdEntryPath?.let { ytdPath ->
                            arch.entries
                                .filterIsInstance<RpfEntry.ResourceFile>()
                                .firstOrNull { it.path.equals(ytdPath, ignoreCase = true) }
                                ?.let { arch.extractResource(it) }
                        }

                        yftPayload to ytdPayload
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
