package com.example.scanner

import com.example.rpf.Rpf7Archive
import com.example.rpf.RpfEntry
import com.example.rpf.RpfException
import com.example.rpf.SeekableSource
import java.io.File

enum class VehicleStatus(val label: String, val isPreviewAvailable: Boolean) {
    READY("جاهز للعرض", true),
    DECODED("نموذج جاهز", true),
    CACHED("محفوظ محلياً", true),
    MISSING_VEHICLES_RPF("ملف vehicles.rpf مفقود", false),
    MISSING_YFT("نموذج YFT مفقود", false),
    MISSING_YTD("بدون خامات YTD", true),
    UNSUPPORTED_YFT("إصدار YFT غير مدعوم", false),
    UNSUPPORTED_TEXTURE("صيغة خامات غير مدعومة", true),
    ENCRYPTED_ARCHIVE("أرشيف مشفر", false),
    CORRUPTED_ARCHIVE("أرشيف RPF تالف", false),
    DECODE_FAILED("فشل فك النموذج", false),
    OUT_OF_MEMORY("الذاكرة غير كافية", false)
}

data class ScannedVehicleCandidate(
    val displayName: String,
    val modelName: String,
    val makeName: String,
    val vehicleClass: String,
    val dlcFileName: String,
    val dlcFolderPath: String,
    val dlcUriString: String,
    val nestedRpfPath: String?,
    val yftEntryPath: String?,
    val yftHiEntryPath: String?,
    val ytdEntryPath: String?,
    val status: VehicleStatus,
    val errorMessage: String? = null
)

object DlcPackageInspector {

    fun inspectDlc(
        source: SeekableSource,
        dlcFileName: String,
        dlcFolderPath: String,
        dlcUriString: String,
        tempCacheDir: File,
        aesKey: ByteArray? = null
    ): List<ScannedVehicleCandidate> {
        return try {
            Rpf7Archive.open(source, aesKey).use { rootRpf ->
                inspectOpenedRpf(
                    rootRpf = rootRpf,
                    dlcFileName = dlcFileName,
                    dlcFolderPath = dlcFolderPath,
                    dlcUriString = dlcUriString,
                    tempCacheDir = tempCacheDir
                )
            }
        } catch (e: RpfException.EncryptedArchive) {
            listOf(
                ScannedVehicleCandidate(
                    displayName = dlcFolderPath.ifBlank { dlcFileName },
                    modelName = dlcFileName.removeSuffix(".rpf"),
                    makeName = "",
                    vehicleClass = "Encrypted Package",
                    dlcFileName = dlcFileName,
                    dlcFolderPath = dlcFolderPath,
                    dlcUriString = dlcUriString,
                    nestedRpfPath = null,
                    yftEntryPath = null,
                    yftHiEntryPath = null,
                    ytdEntryPath = null,
                    status = VehicleStatus.ENCRYPTED_ARCHIVE,
                    errorMessage = e.message
                )
            )
        } catch (e: RpfException) {
            listOf(
                ScannedVehicleCandidate(
                    displayName = dlcFolderPath.ifBlank { dlcFileName },
                    modelName = dlcFileName.removeSuffix(".rpf"),
                    makeName = "",
                    vehicleClass = "Invalid Archive",
                    dlcFileName = dlcFileName,
                    dlcFolderPath = dlcFolderPath,
                    dlcUriString = dlcUriString,
                    nestedRpfPath = null,
                    yftEntryPath = null,
                    yftHiEntryPath = null,
                    ytdEntryPath = null,
                    status = VehicleStatus.CORRUPTED_ARCHIVE,
                    errorMessage = e.message
                )
            )
        } catch (e: OutOfMemoryError) {
            listOf(
                ScannedVehicleCandidate(
                    displayName = dlcFolderPath.ifBlank { dlcFileName },
                    modelName = dlcFileName.removeSuffix(".rpf"),
                    makeName = "",
                    vehicleClass = "Memory Limit",
                    dlcFileName = dlcFileName,
                    dlcFolderPath = dlcFolderPath,
                    dlcUriString = dlcUriString,
                    nestedRpfPath = null,
                    yftEntryPath = null,
                    yftHiEntryPath = null,
                    ytdEntryPath = null,
                    status = VehicleStatus.OUT_OF_MEMORY,
                    errorMessage = "Insufficient memory while inspecting $dlcFileName"
                )
            )
        } catch (e: Exception) {
            listOf(
                ScannedVehicleCandidate(
                    displayName = dlcFolderPath.ifBlank { dlcFileName },
                    modelName = dlcFileName.removeSuffix(".rpf"),
                    makeName = "",
                    vehicleClass = "Error",
                    dlcFileName = dlcFileName,
                    dlcFolderPath = dlcFolderPath,
                    dlcUriString = dlcUriString,
                    nestedRpfPath = null,
                    yftEntryPath = null,
                    yftHiEntryPath = null,
                    ytdEntryPath = null,
                    status = VehicleStatus.CORRUPTED_ARCHIVE,
                    errorMessage = e.message ?: "Unknown inspection failure"
                )
            )
        }
    }

    private fun inspectOpenedRpf(
        rootRpf: Rpf7Archive,
        dlcFileName: String,
        dlcFolderPath: String,
        dlcUriString: String,
        tempCacheDir: File
    ): List<ScannedVehicleCandidate> {
        // 1. Parse all vehicles.meta files anywhere in the dlc.rpf hierarchy
        val metaEntries = mutableMapOf<String, VehicleMetaEntry>()
        for (entry in rootRpf.findByName("vehicles.meta")) {
            if (entry is RpfEntry.BinaryFile) {
                runCatching {
                    val xml = rootRpf.extractBinary(entry)
                    for (m in VehiclesMetaParser.parse(xml)) {
                        metaEntries[m.modelName] = m
                    }
                }
            }
        }

        // 2. Collect all nested .rpf files (prioritizing vehicles.rpf, then any other .rpf)
        val nestedRpfs = rootRpf.findByExtension(".rpf")
            .filterIsInstance<RpfEntry.BinaryFile>()
            .sortedByDescending { it.name.equals("vehicles.rpf", ignoreCase = true) }

        val candidatesByModel = LinkedHashMap<String, ScannedVehicleCandidate>()
        var foundAnyVehicleRpf = false

        fun mergeCandidates(found: List<ScannedVehicleCandidate>) {
            for (c in found) {
                val key = c.modelName.lowercase()
                val prev = candidatesByModel[key]
                if (prev == null) {
                    candidatesByModel[key] = c
                } else {
                    val yftPath = prev.yftEntryPath ?: c.yftEntryPath
                    val hiPath = prev.yftHiEntryPath ?: c.yftHiEntryPath
                    val ytdPath = prev.ytdEntryPath ?: c.ytdEntryPath
                    val preferredNested = if (prev.yftHiEntryPath != null || prev.yftEntryPath != null) {
                        prev.nestedRpfPath ?: c.nestedRpfPath
                    } else {
                        c.nestedRpfPath ?: prev.nestedRpfPath
                    }
                    val status = when {
                        yftPath == null && hiPath == null -> VehicleStatus.MISSING_YFT
                        ytdPath == null -> VehicleStatus.MISSING_YTD
                        else -> VehicleStatus.READY
                    }
                    candidatesByModel[key] = prev.copy(
                        nestedRpfPath = preferredNested,
                        yftEntryPath = yftPath,
                        yftHiEntryPath = hiPath,
                        ytdEntryPath = ytdPath,
                        status = status,
                        errorMessage = if (status == VehicleStatus.READY) null else (prev.errorMessage ?: c.errorMessage)
                    )
                }
            }
        }

        for (rpfEntry in nestedRpfs) {
            val isVehiclesArchive = rpfEntry.name.contains("vehicle", ignoreCase = true)
            if (isVehiclesArchive) foundAnyVehicleRpf = true

            runCatching {
                rootRpf.openNestedRpf(rpfEntry, tempCacheDir).use { inner ->
                    for (meta in inner.findByName("vehicles.meta").filterIsInstance<RpfEntry.BinaryFile>()) {
                        runCatching {
                            for (m in VehiclesMetaParser.parse(inner.extractBinary(meta))) {
                                metaEntries.putIfAbsent(m.modelName, m)
                            }
                        }
                    }

                    mergeCandidates(
                        collectVehiclesFromArchive(
                            archive = inner,
                            metaMap = metaEntries,
                            dlcFileName = dlcFileName,
                            dlcFolderPath = dlcFolderPath,
                            dlcUriString = dlcUriString,
                            nestedRpfPath = rpfEntry.path
                        )
                    )

                    // Inspect 2nd-level nested RPFs (e.g. dlc.rpf -> x64.rpf -> vehicles.rpf)
                    val deepRpfs = inner.findByExtension(".rpf").filterIsInstance<RpfEntry.BinaryFile>()
                    for (deepEntry in deepRpfs) {
                        if (deepEntry.name.contains("vehicle", ignoreCase = true)) foundAnyVehicleRpf = true
                        runCatching {
                            inner.openNestedRpf(deepEntry, tempCacheDir).use { deep ->
                                for (meta in deep.findByName("vehicles.meta").filterIsInstance<RpfEntry.BinaryFile>()) {
                                    runCatching {
                                        for (m in VehiclesMetaParser.parse(deep.extractBinary(meta))) {
                                            metaEntries.putIfAbsent(m.modelName, m)
                                        }
                                    }
                                }
                                mergeCandidates(
                                    collectVehiclesFromArchive(
                                        archive = deep,
                                        metaMap = metaEntries,
                                        dlcFileName = dlcFileName,
                                        dlcFolderPath = dlcFolderPath,
                                        dlcUriString = dlcUriString,
                                        nestedRpfPath = "${rpfEntry.path}::${deepEntry.path}"
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. Also check root dlc.rpf directly in case vehicle .yft/.ytd live without nested vehicles.rpf
        if (candidatesByModel.isEmpty()) {
            mergeCandidates(
                collectVehiclesFromArchive(
                    archive = rootRpf,
                    metaMap = metaEntries,
                    dlcFileName = dlcFileName,
                    dlcFolderPath = dlcFolderPath,
                    dlcUriString = dlcUriString,
                    nestedRpfPath = null
                )
            )
        }
        val candidates = candidatesByModel.values.toMutableList()

        // 4. If vehicles.meta declared vehicles whose YFTs weren't found
        val discoveredModels = candidates.map { it.modelName.lowercase() }.toSet()
        for ((modelName, meta) in metaEntries) {
            if (modelName !in discoveredModels) {
                candidates.add(
                    ScannedVehicleCandidate(
                        displayName = meta.displayTitle(),
                        modelName = modelName,
                        makeName = meta.makeName,
                        vehicleClass = meta.readableClass(),
                        dlcFileName = dlcFileName,
                        dlcFolderPath = dlcFolderPath,
                        dlcUriString = dlcUriString,
                        nestedRpfPath = null,
                        yftEntryPath = null,
                        yftHiEntryPath = null,
                        ytdEntryPath = null,
                        status = if (!foundAnyVehicleRpf && nestedRpfs.isEmpty()) {
                            VehicleStatus.MISSING_VEHICLES_RPF
                        } else {
                            VehicleStatus.MISSING_YFT
                        },
                        errorMessage = if (!foundAnyVehicleRpf && nestedRpfs.isEmpty()) {
                            "No vehicles.rpf archive found inside $dlcFileName"
                        } else {
                            "Missing ${modelName}.yft inside vehicle archive"
                        }
                    )
                )
            }
        }

        if (candidates.isEmpty()) {
            val status = if (nestedRpfs.isEmpty()) VehicleStatus.MISSING_VEHICLES_RPF else VehicleStatus.MISSING_YFT
            val msg = if (nestedRpfs.isEmpty()) {
                "Archive $dlcFileName does not contain vehicles.rpf or .yft vehicle assets"
            } else {
                "No .yft vehicle models found in ${nestedRpfs.joinToString { it.name }}"
            }
            candidates.add(
                ScannedVehicleCandidate(
                    displayName = dlcFolderPath.ifBlank { dlcFileName },
                    modelName = dlcFileName.removeSuffix(".rpf"),
                    makeName = "",
                    vehicleClass = "Missing Assets",
                    dlcFileName = dlcFileName,
                    dlcFolderPath = dlcFolderPath,
                    dlcUriString = dlcUriString,
                    nestedRpfPath = nestedRpfs.firstOrNull()?.path,
                    yftEntryPath = null,
                    yftHiEntryPath = null,
                    ytdEntryPath = null,
                    status = status,
                    errorMessage = msg
                )
            )
        }

        return candidates
    }

    private fun collectVehiclesFromArchive(
        archive: Rpf7Archive,
        metaMap: Map<String, VehicleMetaEntry>,
        dlcFileName: String,
        dlcFolderPath: String,
        dlcUriString: String,
        nestedRpfPath: String?
    ): List<ScannedVehicleCandidate> {
        val yfts = archive.findByExtension(".yft").filterIsInstance<RpfEntry.ResourceFile>()
        val ytds = archive.findByExtension(".ytd").filterIsInstance<RpfEntry.ResourceFile>()

        if (yfts.isEmpty()) return emptyList()

        // Group .yft and _hi.yft by base vehicle model name (skip tuning mod parts containing '_' when base exists)
        val baseYfts = LinkedHashMap<String, RpfEntry.ResourceFile>()
        val hiYfts = LinkedHashMap<String, RpfEntry.ResourceFile>()

        for (yft in yfts) {
            val lower = yft.name.lowercase()
            if (lower.endsWith("_hi.yft")) {
                val base = lower.removeSuffix("_hi.yft")
                hiYfts[base] = yft
            } else {
                val base = lower.removeSuffix(".yft")
                baseYfts[base] = yft
            }
        }

        val txdByBase = HashMap<String, RpfEntry.ResourceFile>()
        for (ytd in ytds) {
            val base = ytd.name.lowercase().removeSuffix("+hi.ytd").removeSuffix(".ytd")
            // Prefer non-+hi or keep first
            if (!ytd.name.lowercase().endsWith("+hi.ytd") || !txdByBase.containsKey(base)) {
                txdByBase[base] = ytd
            }
        }

        val allModelKeys = (baseYfts.keys + hiYfts.keys).distinct()
            .filter { key ->
                // Filter out standalone modkit parts (e.g. car_wing_1) when they aren't in vehicles.meta and share prefix with a known car
                key in metaMap || !looksLikeTuningPart(key, baseYfts.keys)
            }

        return allModelKeys.map { modelKey ->
            val meta = metaMap[modelKey]
            val txdKey = meta?.txdName?.lowercase() ?: modelKey
            val yftEntry = baseYfts[modelKey]
            val hiEntry = hiYfts[modelKey]
            val ytdEntry = txdByBase[txdKey] ?: txdByBase[modelKey]

            val status = when {
                yftEntry == null && hiEntry == null -> VehicleStatus.MISSING_YFT
                ytdEntry == null -> VehicleStatus.MISSING_YTD
                else -> VehicleStatus.READY
            }

            ScannedVehicleCandidate(
                displayName = meta?.displayTitle() ?: formatModelFallbackName(modelKey, dlcFolderPath),
                modelName = modelKey,
                makeName = meta?.makeName.orEmpty(),
                vehicleClass = meta?.readableClass() ?: "Vehicle Mod",
                dlcFileName = dlcFileName,
                dlcFolderPath = dlcFolderPath,
                dlcUriString = dlcUriString,
                nestedRpfPath = nestedRpfPath,
                yftEntryPath = yftEntry?.path,
                yftHiEntryPath = hiEntry?.path,
                ytdEntryPath = ytdEntry?.path,
                status = status,
                errorMessage = if (status == VehicleStatus.MISSING_YTD) {
                    "Texture dictionary (${txdKey}.ytd) not found; geometry will render with shader defaults"
                } else null
            )
        }
    }

    private fun looksLikeTuningPart(candidate: String, allKeys: Set<String>): Boolean {
        if ('_' !in candidate) return false
        val prefix = candidate.substringBefore('_')
        return prefix.length >= 3 && prefix in allKeys
    }

    private fun formatModelFallbackName(modelKey: String, folderPath: String): String {
        val clean = modelKey.replace('_', ' ').replaceFirstChar { it.uppercase() }
        return if (clean.length <= 2 && folderPath.isNotBlank()) {
            folderPath.substringAfterLast('/')
        } else clean
    }
}
