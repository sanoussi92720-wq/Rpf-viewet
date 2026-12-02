package com.example.yft

import com.example.rpf.JenkinsHash
import com.example.rpf.ResourceDataReader
import com.example.rpf.Rsc7Payload
import com.example.ytd.DecodedTexture
import com.example.ytd.DecodedTextureDictionary
import com.example.ytd.YtdDecoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Decodes GTA V PC .yft (RSC7 FragType v162) and .ydr (RSC7 Drawable v165) vehicle models:
 * - FragType -> Primary Drawable + Skeleton Bone Hierarchy + FragPhysicsLOD FragTypeChildren
 * - ShaderGroup -> 16-byte ShaderParameter table + Jenkins param hashes + Embedded TXD + Material Tint
 * - DrawableModel -> DrawableGeometry -> VertexBuffer (Data1/Data2) + VertexDeclaration + IndexBuffer
 * - Converts GTA V Z-up coordinates to OpenGL Y-up coordinates
 * - Selects highest available LOD (LOD0 first) with fallback to lower LODs
 */
object YftDecoder {

    private const val RSC7_VERSION_YFT = 162
    private const val RSC7_VERSION_YDR = 165

    fun decode(
        payload: Rsc7Payload,
        modelName: String,
        fallbackBasePayload: Rsc7Payload? = null
    ): DecodedVehicleModel {
        return try {
            decodeSingle(payload, modelName, fallbackBasePayload)
        } catch (primaryErr: Exception) {
            if (fallbackBasePayload != null) {
                try {
                    val fb = decodeSingle(fallbackBasePayload, modelName, null)
                    return fb.copy(warnings = listOf("Used base .yft fallback (${primaryErr.message})") + fb.warnings)
                } catch (_: Exception) {
                    throw primaryErr
                }
            }
            throw primaryErr
        }
    }

    private fun decodeSingle(
        payload: Rsc7Payload,
        modelName: String,
        fallbackBasePayload: Rsc7Payload?
    ): DecodedVehicleModel {
        val version = payload.header.version
        if (version != RSC7_VERSION_YFT && version != RSC7_VERSION_YDR && version != 0) {
            if (version < 100 || version > 200) {
                throw YftException.UnsupportedVersion(version)
            }
        }

        val reader = ResourceDataReader(payload)
        val stats = DecodeStats()
        val warnings = mutableListOf<String>()

        val isDrawableOnly = (version == RSC7_VERSION_YDR)
        val drawablePtr = if (isDrawableOnly) {
            ResourceDataReader.SYSTEM_BASE
        } else {
            resolveFragTypeDrawable(reader, warnings)
        }

        if (!reader.isValidPointer(drawablePtr)) {
            throw YftException.DecodeFailure("FragType does not contain a valid Drawable pointer")
        }

        // 1. Decode Primary Drawable (ShaderGroup, Skeleton, LOD0..3)
        val primary = decodeDrawableParts(
            reader = reader,
            drawableAddress = drawablePtr,
            partPrefix = "body",
            fallbackMaterials = emptyList(),
            boneTransformZUp = null,
            bones = emptyList(),
            stats = stats,
            warnings = warnings
        )

        val allMaterials = primary.materials.toMutableList()
        var mergedEmbeddedTxd = primary.embeddedTxd
        val allSubMeshes = primary.subMeshes.toMutableList()

        val decodedChildKeys = LinkedHashSet<String>()
        val decodedExtraKeys = LinkedHashSet<String>()
        val deferredChildFailures = LinkedHashMap<String, String>()
        val wheelTemplates = mutableListOf<WheelTemplateCandidate>()
        var childCount = 0

        // 2. Decode FragType PhysicsLOD Children (UndamagedEntity: wheels, forks, doors, hood, trunk, bumpers, lights, glass)
        if (!isDrawableOnly) {
            childCount = decodeFragChildren(
                reader = reader,
                bones = primary.bones,
                baseMaterials = primary.materials,
                baseMaterialIndexOffset = 0,
                allMaterials = allMaterials,
                allSubMeshes = allSubMeshes,
                decodedChildKeys = decodedChildKeys,
                deferredFailures = deferredChildFailures,
                wheelTemplates = wheelTemplates,
                txdAccumulator = { extraTxd ->
                    mergedEmbeddedTxd = mergeOptionalTxd(mergedEmbeddedTxd, extraTxd)
                },
                stats = stats,
                warnings = warnings,
                isFallbackPass = false
            )
        }

        // 2b. Decode optional FragType ExtraDrawables (+0x38 / +0x40) if present and distinct
        if (!isDrawableOnly) {
            decodeExtraDrawables(
                reader = reader,
                primaryDrawablePtr = drawablePtr,
                bones = primary.bones,
                baseMaterials = primary.materials,
                baseMaterialIndexOffset = 0,
                allMaterials = allMaterials,
                allSubMeshes = allSubMeshes,
                decodedExtraKeys = decodedExtraKeys,
                wheelTemplates = wheelTemplates,
                txdAccumulator = { extraTxd ->
                    mergedEmbeddedTxd = mergeOptionalTxd(mergedEmbeddedTxd, extraTxd)
                },
                stats = stats,
                warnings = warnings
            )
        }

        // 3. Supplement any missing/null FragTypeChildren (e.g. wheels split into base .yft) or ExtraDrawables from base .yft
        var fallbackMetaPair: Pair<List<VehicleMaterial>, Int>? = null
        if (!isDrawableOnly && fallbackBasePayload != null) {
            try {
                val baseReader = ResourceDataReader(fallbackBasePayload)
                val baseDrawablePtr = resolveFragTypeDrawable(baseReader, mutableListOf())
                if (baseReader.isValidPointer(baseDrawablePtr)) {
                    val baseDrawableInfo = decodeDrawableMetadataOnly(baseReader, baseDrawablePtr)
                    val effectiveBones = if (primary.bones.isNotEmpty()) primary.bones else baseDrawableInfo.first
                    val baseMatOffset = allMaterials.size
                    val baseMats = baseDrawableInfo.second
                    if (baseMats.isNotEmpty()) {
                        baseMats.forEachIndexed { idx, m ->
                            allMaterials.add(m.copy(index = baseMatOffset + idx))
                        }
                    }
                    val effectiveFallbackMats = if (baseMats.isNotEmpty()) baseMats else primary.materials
                    val effectiveFallbackOffset = if (baseMats.isNotEmpty()) baseMatOffset else 0
                    fallbackMetaPair = effectiveFallbackMats to effectiveFallbackOffset
                    val beforeExtraSize = allSubMeshes.size

                    val baseChildren = decodeFragChildren(
                        reader = baseReader,
                        bones = effectiveBones,
                        baseMaterials = effectiveFallbackMats,
                        baseMaterialIndexOffset = effectiveFallbackOffset,
                        allMaterials = allMaterials,
                        allSubMeshes = allSubMeshes,
                        decodedChildKeys = decodedChildKeys,
                        deferredFailures = deferredChildFailures,
                        wheelTemplates = wheelTemplates,
                        txdAccumulator = { extraTxd ->
                            mergedEmbeddedTxd = mergeOptionalTxd(mergedEmbeddedTxd, extraTxd)
                        },
                        stats = stats,
                        warnings = warnings,
                        isFallbackPass = true
                    )
                    decodeExtraDrawables(
                        reader = baseReader,
                        primaryDrawablePtr = baseDrawablePtr,
                        bones = effectiveBones,
                        baseMaterials = effectiveFallbackMats,
                        baseMaterialIndexOffset = effectiveFallbackOffset,
                        allMaterials = allMaterials,
                        allSubMeshes = allSubMeshes,
                        decodedExtraKeys = decodedExtraKeys,
                        wheelTemplates = wheelTemplates,
                        txdAccumulator = { extraTxd ->
                            mergedEmbeddedTxd = mergeOptionalTxd(mergedEmbeddedTxd, extraTxd)
                        },
                        stats = stats,
                        warnings = warnings
                    )
                    val recoveredExtra = allSubMeshes.size - beforeExtraSize
                    if (baseChildren > 0 || recoveredExtra > 0) {
                        childCount += baseChildren
                        mergedEmbeddedTxd = mergeOptionalTxd(mergedEmbeddedTxd, baseDrawableInfo.third)
                        warnings.add("Supplemented $baseChildren fragment parts from base .yft")
                    }
                }
            } catch (e: Exception) {
                warnings.add("Base .yft merge warning: ${e.message}")
            }
        }

        // 3b. Instantiate any orphan wheel_* skeleton bones that have no submesh yet using discovered wheel templates
        if (!isDrawableOnly && wheelTemplates.isNotEmpty() && primary.bones.isNotEmpty()) {
            childCount += instantiateOrphanWheelBones(
                bones = primary.bones,
                wheelTemplates = wheelTemplates,
                fallbackMaterials = fallbackMetaPair?.first ?: primary.materials,
                fallbackMaterialIndexOffset = fallbackMetaPair?.second ?: 0,
                allMaterials = allMaterials,
                allSubMeshes = allSubMeshes,
                decodedChildKeys = decodedChildKeys,
                deferredFailures = deferredChildFailures,
                txdAccumulator = { extraTxd ->
                    mergedEmbeddedTxd = mergeOptionalTxd(mergedEmbeddedTxd, extraTxd)
                },
                stats = stats,
                warnings = warnings
            )
        }

        // Record only unrecovered FragTypeChild failures so base-.yft recoveries aren't marked failed
        for ((key, detail) in deferredChildFailures) {
            if (key !in decodedChildKeys) {
                stats.recordFailure(detail)
            }
        }

        if (allSubMeshes.isEmpty()) {
            throw YftException.DecodeFailure("All available LODs failed to decode any valid triangles")
        }

        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        var totalVerts = 0
        var totalTris = 0
        var visibleParts = 0

        for (sm in allSubMeshes) {
            totalVerts += sm.vertexCount
            totalTris += sm.triangleCount
            if (sm.triangleCount > 0 && sm.indices.size >= 3) visibleParts++
            val v = sm.interleavedVertices
            var i = 0
            while (i + 2 < v.size) {
                val x = v[i]
                val y = v[i + 1]
                val z = v[i + 2]
                if (x.isFinite() && y.isFinite() && z.isFinite()) {
                    minX = min(minX, x); minY = min(minY, y); minZ = min(minZ, z)
                    maxX = max(maxX, x); maxY = max(maxY, y); maxZ = max(maxZ, z)
                }
                i += 12
            }
        }

        if (!minX.isFinite()) {
            minX = -1f; minY = 0f; minZ = -2f; maxX = 1f; maxY = 1.5f; maxZ = 2f
        }

        val diagnostics = ModelDiagnostics(
            discoveredParts = stats.discoveredParts.coerceAtLeast(allSubMeshes.size),
            decodedParts = stats.decodedParts.coerceAtLeast(allSubMeshes.size),
            visibleParts = visibleParts,
            failedOrUnsupportedParts = stats.failedOrUnsupportedParts,
            vertexCount = totalVerts,
            triangleCount = totalTris,
            selectedLod = primary.activeLod,
            availableLods = primary.availableLods,
            failedPartDetails = stats.failedDetails.take(40),
            fragmentPartNames = stats.fragmentPartNames.take(96)
        )

        return DecodedVehicleModel(
            name = modelName,
            activeLod = primary.activeLod,
            availableLods = primary.availableLods,
            subMeshes = allSubMeshes,
            materials = allMaterials,
            embeddedTextures = mergedEmbeddedTxd,
            bones = primary.bones,
            boundsMin = floatArrayOf(minX, minY, minZ),
            boundsMax = floatArrayOf(maxX, maxY, maxZ),
            totalVertices = totalVerts,
            totalTriangles = totalTris,
            warnings = warnings,
            fragmentChildCount = childCount,
            diagnostics = diagnostics
        )
    }

    private class DecodeStats {
        var discoveredParts: Int = 0
        var decodedParts: Int = 0
        var failedOrUnsupportedParts: Int = 0
        val failedDetails = mutableListOf<String>()
        val fragmentPartNames = LinkedHashSet<String>()

        fun recordFailure(detail: String) {
            failedOrUnsupportedParts++
            if (failedDetails.size < 40) failedDetails.add(detail)
        }
    }

    private fun mergeOptionalTxd(
        base: DecodedTextureDictionary?,
        extra: DecodedTextureDictionary?
    ): DecodedTextureDictionary? {
        return when {
            base == null -> extra
            extra == null -> base
            else -> base.mergeWith(extra)
        }
    }

    private fun resolveFragTypeDrawable(
        reader: ResourceDataReader,
        warnings: MutableList<String>
    ): Long {
        reader.seek(ResourceDataReader.SYSTEM_BASE + 0x30)
        val primaryDrawablePtr = reader.readPointer()
        if (reader.isValidPointer(primaryDrawablePtr)) {
            return primaryDrawablePtr
        }

        for (off in 0x20L..0x60L step 8L) {
            reader.seek(ResourceDataReader.SYSTEM_BASE + off)
            val candidate = reader.readPointer()
            if (reader.isValidPointer(candidate) && looksLikeDrawable(reader, candidate)) {
                warnings.add("Resolved Drawable at fallback offset 0x${off.toString(16)}")
                return candidate
            }
        }
        return 0L
    }

    private fun looksLikeDrawable(reader: ResourceDataReader, address: Long): Boolean {
        return try {
            reader.seek(address + 0x10)
            val sg = reader.readPointer()
            reader.seek(address + 0x50)
            val hasAnyLod = (0..3).any { reader.isValidPointer(reader.readPointer()) }
            (sg == 0L || reader.isValidPointer(sg)) && hasAnyLod
        } catch (_: Exception) {
            false
        }
    }

    private data class DrawableDecodeBundle(
        val activeLod: Int,
        val availableLods: List<Int>,
        val subMeshes: List<DecodedSubMesh>,
        val materials: List<VehicleMaterial>,
        val embeddedTxd: DecodedTextureDictionary?,
        val bones: List<VehicleBone>
    )

    private fun decodeDrawableMetadataOnly(
        reader: ResourceDataReader,
        drawableAddress: Long
    ): Triple<List<VehicleBone>, List<VehicleMaterial>, DecodedTextureDictionary?> {
        reader.seek(drawableAddress + 0x10)
        val sgPtr = reader.readPointer()
        val skelPtr = reader.readPointer()
        val warnings = mutableListOf<String>()
        val (mats, txd) = if (reader.isValidPointer(sgPtr)) {
            readShaderGroup(reader, sgPtr, warnings)
        } else {
            emptyList<VehicleMaterial>() to null
        }
        val bones = if (reader.isValidPointer(skelPtr)) readSkeleton(reader, skelPtr) else emptyList()
        return Triple(bones, mats, txd)
    }

    private fun decodeDrawableParts(
        reader: ResourceDataReader,
        drawableAddress: Long,
        partPrefix: String,
        fallbackMaterials: List<VehicleMaterial>,
        fallbackMaterialIndexOffset: Int = 0,
        boneTransformZUp: FloatArray?,
        bones: List<VehicleBone> = emptyList(),
        stats: DecodeStats,
        warnings: MutableList<String>,
        materialIndexOffset: Int = 0
    ): DrawableDecodeBundle {
        reader.seek(drawableAddress + 0x10)
        val shaderGroupPtr = reader.readPointer() // +0x10
        val skeletonPtr = reader.readPointer()    // +0x18

        reader.seek(drawableAddress + 0x50)
        val lodPtrs = LongArray(4) { reader.readPointer() }

        val (ownMaterials, embeddedTxd) = if (reader.isValidPointer(shaderGroupPtr)) {
            readShaderGroup(reader, shaderGroupPtr, warnings)
        } else {
            emptyList<VehicleMaterial>() to null
        }

        val activeMaterials = ownMaterials.ifEmpty { fallbackMaterials }
        val effectiveMatOffset = if (ownMaterials.isNotEmpty()) materialIndexOffset else fallbackMaterialIndexOffset

        val ownBones = if (reader.isValidPointer(skeletonPtr)) {
            readSkeleton(reader, skeletonPtr)
        } else {
            emptyList()
        }
        val activeBones = if (ownBones.isNotEmpty()) ownBones else bones

        val availableLods = lodPtrs.indices.filter { reader.isValidPointer(lodPtrs[it]) }
        if (availableLods.isEmpty()) {
            return DrawableDecodeBundle(-1, emptyList(), emptyList(), ownMaterials, embeddedTxd, ownBones)
        }

        var chosenLod = -1
        var subMeshes: List<DecodedSubMesh> = emptyList()

        // Always try highest available LOD (LOD0 -> LOD1 -> LOD2 -> LOD3)
        for (lodIdx in availableLods) {
            try {
                val decoded = readLodModelList(
                    reader = reader,
                    lodAddress = lodPtrs[lodIdx],
                    partPrefix = partPrefix,
                    materialsCount = activeMaterials.size,
                    materialIndexOffset = effectiveMatOffset,
                    transformZUp = boneTransformZUp,
                    bones = if (boneTransformZUp == null) activeBones else emptyList(),
                    stats = stats,
                    warnings = warnings
                )
                if (decoded.isNotEmpty()) {
                    chosenLod = lodIdx
                    subMeshes = decoded
                    break
                }
            } catch (e: Exception) {
                warnings.add("LOD $lodIdx fallback triggered on $partPrefix: ${e.message}")
            }
        }

        return DrawableDecodeBundle(chosenLod, availableLods, subMeshes, ownMaterials, embeddedTxd, ownBones)
    }

    private data class WheelTemplateCandidate(
        val reader: ResourceDataReader,
        val drawablePtr: Long,
        val nameLow: String
    )

    private fun isWheelName(name: String): Boolean {
        val low = name.lowercase()
        return low == "wheel" ||
            low.startsWith("wheel_") ||
            low.startsWith("wheellf") || low.startsWith("wheelrf") ||
            low.startsWith("wheellr") || low.startsWith("wheelrr") ||
            low.startsWith("wheelfl") || low.startsWith("wheelfr") ||
            low.startsWith("wheelrl") ||
            low.startsWith("tyre_") || low.startsWith("tire_")
    }

    private fun isRearWheelName(low: String): Boolean {
        return low.startsWith("wheel_lr") || low.startsWith("wheel_rr") ||
            low.startsWith("wheel_lm") || low.startsWith("wheel_rm") ||
            low == "wheel_r" ||
            low.endsWith("lr") || low.endsWith("rr") || low.endsWith("rl")
    }

    private fun isFrontWheelName(low: String): Boolean {
        return low.startsWith("wheel_lf") || low.startsWith("wheel_rf") ||
            low == "wheel_f" ||
            low.endsWith("lf") || low.endsWith("rf") ||
            low.endsWith("fl") || low.endsWith("fr")
    }

    private fun isRightWheelName(low: String): Boolean {
        return low.startsWith("wheel_rf") || low.startsWith("wheel_rr") ||
            low.startsWith("wheel_rm") ||
            low.endsWith("rf") || low.endsWith("rr") || low.endsWith("fr")
    }

    private fun instantiateOrphanWheelBones(
        bones: List<VehicleBone>,
        wheelTemplates: List<WheelTemplateCandidate>,
        fallbackMaterials: List<VehicleMaterial>,
        fallbackMaterialIndexOffset: Int,
        allMaterials: MutableList<VehicleMaterial>,
        allSubMeshes: MutableList<DecodedSubMesh>,
        decodedChildKeys: MutableSet<String>,
        deferredFailures: MutableMap<String, String>,
        txdAccumulator: (DecodedTextureDictionary?) -> Unit,
        stats: DecodeStats,
        warnings: MutableList<String>
    ): Int {
        var added = 0
        val frontTmpl = wheelTemplates.firstOrNull { isFrontWheelName(it.nameLow) } ?: wheelTemplates.first()
        val rearTmpl = wheelTemplates.firstOrNull { isRearWheelName(it.nameLow) } ?: frontTmpl
        for (bone in bones) {
            val lowBone = bone.name.lowercase()
            if (!isWheelName(lowBone)) continue
            val prefix = "${lowBone}_"
            val alreadyHasSubMesh = allSubMeshes.any { it.name.lowercase().startsWith(prefix) }
            if (alreadyHasSubMesh) continue

            val tmpl = when {
                isRearWheelName(lowBone) -> rearTmpl
                isFrontWheelName(lowBone) -> frontTmpl
                else -> wheelTemplates.first()
            }
            val boneMat = bone.worldMatrixZUp ?: continue
            val needsXMirror = isRightWheelName(lowBone) &&
                !isRightWheelName(tmpl.nameLow) &&
                boneMat[0] >= 0f
            val effectiveTransform = if (needsXMirror) {
                val m = boneMat.copyOf()
                m[0] = -m[0]; m[1] = -m[1]; m[2] = -m[2]
                m
            } else {
                boneMat
            }
            runCatching {
                val matOffset = allMaterials.size
                val bundle = decodeDrawableParts(
                    reader = tmpl.reader,
                    drawableAddress = tmpl.drawablePtr,
                    partPrefix = bone.name,
                    fallbackMaterials = fallbackMaterials,
                    fallbackMaterialIndexOffset = fallbackMaterialIndexOffset,
                    boneTransformZUp = effectiveTransform,
                    bones = emptyList(),
                    stats = stats,
                    warnings = warnings,
                    materialIndexOffset = matOffset
                )
                if (bundle.materials.isNotEmpty()) {
                    bundle.materials.forEachIndexed { idx, m ->
                        allMaterials.add(m.copy(index = matOffset + idx))
                    }
                }
                txdAccumulator(bundle.embeddedTxd)
                if (bundle.subMeshes.isNotEmpty()) {
                    val finalMeshes = if (needsXMirror) {
                        bundle.subMeshes.map { sm -> flipWinding(sm) }
                    } else {
                        bundle.subMeshes
                    }
                    allSubMeshes.addAll(finalMeshes)
                    val orphanKey = "${lowBone}_b${bone.boneId}#0"
                    decodedChildKeys.add(orphanKey)
                    deferredFailures.remove(orphanKey)
                    added++
                }
            }
        }
        return added
    }

    private fun decodeExtraDrawables(
        reader: ResourceDataReader,
        primaryDrawablePtr: Long,
        bones: List<VehicleBone>,
        baseMaterials: List<VehicleMaterial>,
        baseMaterialIndexOffset: Int,
        allMaterials: MutableList<VehicleMaterial>,
        allSubMeshes: MutableList<DecodedSubMesh>,
        decodedExtraKeys: MutableSet<String>,
        wheelTemplates: MutableList<WheelTemplateCandidate>,
        txdAccumulator: (DecodedTextureDictionary?) -> Unit,
        stats: DecodeStats,
        warnings: MutableList<String>
    ) {
        runCatching {
            var drawablesPtr = 0L
            var namesPtr = 0L
            var count = 0
            var singleDirect = false
            for (baseOff in longArrayOf(0x38L, 0x40L)) {
                reader.seek(ResourceDataReader.SYSTEM_BASE + baseOff)
                val d = reader.readPointer()
                val n = reader.readPointer()
                val rawC = reader.readUInt().toInt()
                val rawC2 = reader.readUInt().toInt()
                val c16 = rawC and 0xFFFF
                val cap16 = (rawC ushr 16) and 0xFFFF
                var resolvedC = when {
                    rawC in 1..128 -> rawC
                    c16 in 1..128 && (cap16 == 0 || cap16 >= c16) -> c16
                    rawC2 in 1..128 -> rawC2
                    else -> 0
                }
                if (resolvedC == 0 && reader.isValidPointer(d)) {
                    if (d != primaryDrawablePtr && looksLikeDrawable(reader, d)) {
                        drawablesPtr = d; namesPtr = n; count = 1; singleDirect = true
                        break
                    }
                    val probePtrs = runCatching { reader.readPointerArrayAt(d, 64) }.getOrElse { LongArray(0) }
                    var validSeq = 0
                    for (cand in probePtrs) {
                        if (reader.isValidPointer(cand) && looksLikeDrawable(reader, cand)) validSeq++ else break
                    }
                    resolvedC = validSeq
                }
                if (resolvedC in 1..128 && reader.isValidPointer(d)) {
                    drawablesPtr = d; namesPtr = n; count = resolvedC
                    break
                }
            }
            if (count !in 1..128 || !reader.isValidPointer(drawablesPtr)) return

            val ptrs = if (singleDirect) {
                longArrayOf(drawablesPtr)
            } else {
                reader.readPointerArrayAt(drawablesPtr, count)
            }
            val namePtrs = if (reader.isValidPointer(namesPtr)) {
                runCatching { reader.readPointerArrayAt(namesPtr, count) }.getOrElse { LongArray(0) }
            } else LongArray(0)
            val packedNames = if (reader.isValidPointer(namesPtr) && namePtrs.none { reader.isValidPointer(it) }) {
                runCatching {
                    val rawBlock = reader.readBytesAt(namesPtr, count * 48)
                    val parsed = ArrayList<String>(count)
                    var cur = 0
                    while (parsed.size < count && cur < rawBlock.size) {
                        var end = cur
                        while (end < rawBlock.size && rawBlock[end] != 0.toByte()) end++
                        val s = if (end > cur && (cur until end).all { (rawBlock[it].toInt() and 0xFF) in 0x20..0x7E }) {
                            String(rawBlock, cur, end - cur, Charsets.US_ASCII).trim()
                        } else ""
                        if (s.isNotBlank()) parsed.add(s)
                        cur = end + 1
                        while (cur < rawBlock.size && rawBlock[cur] == 0.toByte()) cur++
                    }
                    parsed
                }.getOrDefault(emptyList())
            } else emptyList()

            for (i in ptrs.indices) {
                val dPtr = ptrs[i]
                if (dPtr == primaryDrawablePtr || !reader.isValidPointer(dPtr)) continue
                val n = namePtrs.getOrNull(i)?.let { np ->
                    if (reader.isValidPointer(np)) readPrintableAsciiAt(reader, np) else ""
                }.orEmpty()
                    .ifBlank { packedNames.getOrNull(i).orEmpty() }
                    .ifBlank { "extra_$i" }
                val lowName = n.lowercase()
                if (lowName.endsWith("_dam") || lowName.contains("_dam_")) continue
                if (!looksLikeDrawable(reader, dPtr)) continue
                if (isWheelName(lowName)) {
                    wheelTemplates.add(WheelTemplateCandidate(reader, dPtr, lowName))
                }
                val extraKey = "${lowName}_$i"
                if (!decodedExtraKeys.add(extraKey)) continue

                val boneMatch = if (!lowName.startsWith("extra_")) {
                    resolveChildBoneMatrix(bones, n, 0)
                } else null

                val matOffset = allMaterials.size
                val bundle = decodeDrawableParts(
                    reader = reader,
                    drawableAddress = dPtr,
                    partPrefix = n,
                    fallbackMaterials = baseMaterials,
                    fallbackMaterialIndexOffset = baseMaterialIndexOffset,
                    boneTransformZUp = boneMatch,
                    bones = bones,
                    stats = stats,
                    warnings = warnings,
                    materialIndexOffset = matOffset
                )
                if (bundle.materials.isNotEmpty()) {
                    bundle.materials.forEachIndexed { idx, m ->
                        allMaterials.add(m.copy(index = matOffset + idx))
                    }
                }
                txdAccumulator(bundle.embeddedTxd)
                allSubMeshes.addAll(bundle.subMeshes)
            }
        }
    }

    private data class FragChildSpec(
        val index: Int,
        val childPtr: Long,
        val groupIndex: Int,
        val childBoneId: Int,
        val undamagedPtr: Long,
        val targetName: String,
        val lowTarget: String,
        val semanticKey: String,
        val boneMatrix: FloatArray?
    )

    private fun countValidFragChildrenPrefix(
        reader: ResourceDataReader,
        childrenPtr: Long,
        maxCandidate: Int
    ): Int {
        if (maxCandidate <= 0 || !reader.isValidPointer(childrenPtr)) return 0
        val probe = runCatching { reader.readPointerArrayAt(childrenPtr, maxCandidate) }.getOrElse { return 0 }
        var valid = 0
        for (p in probe) {
            if (!reader.isValidPointer(p) || p >= ResourceDataReader.GRAPHICS_BASE) break
            val ok = runCatching {
                reader.seek(p + 0xA0)
                val undam = reader.readPointer()
                val dam = reader.readPointer()
                (undam == 0L || (reader.isValidPointer(undam) && undam < ResourceDataReader.GRAPHICS_BASE)) &&
                    (dam == 0L || (reader.isValidPointer(dam) && dam < ResourceDataReader.GRAPHICS_BASE))
            }.getOrDefault(false)
            if (!ok) break
            valid++
        }
        return valid
    }

    private fun countValidFragGroupsPrefix(
        reader: ResourceDataReader,
        groupsPtr: Long,
        maxCandidate: Int
    ): Int {
        if (maxCandidate <= 0 || !reader.isValidPointer(groupsPtr)) return 0
        val probe = runCatching { reader.readPointerArrayAt(groupsPtr, maxCandidate) }.getOrElse { return 0 }
        var valid = 0
        for (p in probe) {
            if (!reader.isValidPointer(p) || p >= ResourceDataReader.GRAPHICS_BASE) break
            valid++
        }
        return valid
    }

    private fun readPrintableAsciiAt(reader: ResourceDataReader, ptr: Long): String {
        if (!reader.isValidPointer(ptr) || ptr >= ResourceDataReader.GRAPHICS_BASE) return ""
        val s = runCatching { reader.readStringAt(ptr).trim() }.getOrDefault("")
        if (s.isBlank() || s.length > 96) return ""
        return if (s.all { ch -> ch.code in 0x20..0x7E }) s else ""
    }

    private fun decodeFragChildren(
        reader: ResourceDataReader,
        bones: List<VehicleBone>,
        baseMaterials: List<VehicleMaterial>,
        baseMaterialIndexOffset: Int,
        allMaterials: MutableList<VehicleMaterial>,
        allSubMeshes: MutableList<DecodedSubMesh>,
        decodedChildKeys: MutableSet<String>,
        deferredFailures: MutableMap<String, String>,
        wheelTemplates: MutableList<WheelTemplateCandidate>,
        txdAccumulator: (DecodedTextureDictionary?) -> Unit,
        stats: DecodeStats,
        warnings: MutableList<String>,
        isFallbackPass: Boolean
    ): Int {
        return try {
            reader.seek(ResourceDataReader.SYSTEM_BASE + 0xF0)
            val physicsLodGroupPtr = reader.readPointer()
            if (!reader.isValidPointer(physicsLodGroupPtr)) return 0

            // Try PhysicsLOD1 (+0x10), fallback to PhysicsLOD2 (+0x18) or PhysicsLOD3 (+0x20)
            var activeLodPtr = 0L
            var childrenPtr = 0L
            var groupsPtr = 0L
            var groupNamesPtr = 0L
            var groupNamesAltPtr = 0L
            var childrenCount = 0
            var groupsCount = 0

            for (lodOff in longArrayOf(0x10L, 0x18L, 0x20L)) {
                reader.seek(physicsLodGroupPtr + lodOff)
                val lodPtr = reader.readPointer()
                if (!reader.isValidPointer(lodPtr)) continue

                reader.seek(lodPtr + 0xC8)
                val gPtr = reader.readPointer()
                val cPtr = reader.readPointer()
                reader.seek(lodPtr + 0xF0)
                val gnPtrF0 = reader.readPointer()
                reader.seek(lodPtr + 0x108)
                val gnPtr108 = reader.readPointer()

                reader.seek(lodPtr + 0x114)
                val b114 = reader.readUByte()
                val b115 = reader.readUByte()
                val b116 = reader.readUByte()
                val b117 = reader.readUByte()

                val validGroups = countValidFragGroupsPrefix(
                    reader,
                    gPtr,
                    maxOf(b114, b115, b116, b117).coerceIn(0, 255)
                )
                val gCount = listOf(b116, b114, b117, b115)
                    .filter { it in 1..validGroups }
                    .maxOrNull()
                    ?: validGroups

                // Inspect FragTypeGroup (+0x66 ChildIndex, +0x67 ChildrenCount) BEFORE probing child array
                var maxGroupChildEnd = 0
                if (gCount in 1..255 && reader.isValidPointer(gPtr)) {
                    val gProbePtrs = runCatching { reader.readPointerArrayAt(gPtr, gCount) }.getOrElse { LongArray(0) }
                    for (gp in gProbePtrs) {
                        if (!reader.isValidPointer(gp) || gp >= ResourceDataReader.GRAPHICS_BASE) continue
                        runCatching {
                            reader.seek(gp + 0x66)
                            val firstChild = reader.readUByte()
                            val numChildren = reader.readUByte()
                            val endIdx = firstChild + numChildren
                            if (numChildren in 1..255 && endIdx <= 255 && endIdx > maxGroupChildEnd) {
                                maxGroupChildEnd = endIdx
                            }
                        }
                    }
                }

                val probeChildMax = maxOf(b114, b115, b116, b117, maxGroupChildEnd).coerceIn(0, 255)
                val validChildren = countValidFragChildrenPrefix(reader, cPtr, probeChildMax)

                val cCountFromHeader = listOf(b117, b115, b114, b116)
                    .filter { it in 1..validChildren }
                    .maxOrNull()
                    ?: validChildren
                val cCount = maxOf(cCountFromHeader, maxGroupChildEnd.coerceAtMost(validChildren))

                if (cCount > 0 && reader.isValidPointer(cPtr)) {
                    activeLodPtr = lodPtr
                    groupsPtr = gPtr
                    childrenPtr = cPtr
                    groupNamesPtr = gnPtrF0
                    groupNamesAltPtr = gnPtr108
                    childrenCount = cCount
                    groupsCount = gCount
                    break
                }
            }

            if (activeLodPtr == 0L || childrenCount <= 0 || !reader.isValidPointer(childrenPtr)) return 0

            fun parseGroupNamesAt(gnPtr: Long): Pair<LongArray, List<String>> {
                if (groupsCount !in 1..255 || !reader.isValidPointer(gnPtr)) {
                    return LongArray(0) to emptyList()
                }
                val ptrs = runCatching { reader.readPointerArrayAt(gnPtr, groupsCount) }.getOrElse { LongArray(0) }
                val packed = if (ptrs.none { reader.isValidPointer(it) }) {
                    runCatching {
                        val rawBlock = reader.readBytesAt(gnPtr, groupsCount * 40)
                        val parsedNames = ArrayList<String>(groupsCount)
                        var cur = 0
                        while (parsedNames.size < groupsCount && cur < rawBlock.size) {
                            var end = cur
                            while (end < rawBlock.size && rawBlock[end] != 0.toByte()) end++
                            val s = if (end > cur) {
                                val ok = (cur until end).all { idx ->
                                    val c = rawBlock[idx].toInt() and 0xFF
                                    c in 0x20..0x7E
                                }
                                if (ok) String(rawBlock, cur, end - cur, Charsets.US_ASCII).trim() else ""
                            } else ""
                            if (s.isNotBlank()) parsedNames.add(s)
                            cur = end + 1
                            while (cur < rawBlock.size && rawBlock[cur] == 0.toByte()) cur++
                        }
                        parsedNames
                    }.getOrDefault(emptyList())
                } else emptyList()
                return ptrs to packed
            }

            val (gnPtrsF0, packedF0) = parseGroupNamesAt(groupNamesPtr)
            val (gnPtrs108, packed108) = parseGroupNamesAt(groupNamesAltPtr)

            val groupPtrs = if (groupsCount in 1..255 && reader.isValidPointer(groupsPtr)) {
                runCatching { reader.readPointerArrayAt(groupsPtr, groupsCount) }.getOrElse { LongArray(0) }
            } else LongArray(0)

            val groupNames = List(groupsCount) { gIdx ->
                val gp = groupPtrs.getOrNull(gIdx) ?: 0L
                val fromStruct = if (reader.isValidPointer(gp)) {
                    readInlineAscii(reader, gp + 0x70, 32)
                        .ifBlank { readInlineAscii(reader, gp + 0x80, 32) }
                        .ifBlank { readInlineAscii(reader, gp + 0x90, 32) }
                        .ifBlank { readInlineAscii(reader, gp + 0x68, 32) }
                        .ifBlank { readInlineAscii(reader, gp + 0x60, 32) }
                        .ifBlank { readInlineAscii(reader, gp, 40) }
                } else ""
                fromStruct.ifBlank {
                    val pF0 = gnPtrsF0.getOrNull(gIdx) ?: 0L
                    val fromPtrF0 = readPrintableAsciiAt(reader, pF0)
                    fromPtrF0.ifBlank { packedF0.getOrNull(gIdx).orEmpty() }
                }.ifBlank {
                    val p108 = gnPtrs108.getOrNull(gIdx) ?: 0L
                    val fromPtr108 = readPrintableAsciiAt(reader, p108)
                    fromPtr108.ifBlank { packed108.getOrNull(gIdx).orEmpty() }
                }
            }

            // Build fallback group-index map by child range (+0x66 ChildIndex, +0x67 ChildrenCount) in FragTypeGroup
            val childIdxToGroupName = HashMap<Int, String>()
            val childIdxToGroupIdx = HashMap<Int, Int>()
            for (gIdx in groupPtrs.indices) {
                val gp = groupPtrs[gIdx]
                val gName = groupNames.getOrNull(gIdx).orEmpty()
                if (!reader.isValidPointer(gp)) continue
                runCatching {
                    reader.seek(gp + 0x66)
                    val firstChild = reader.readUByte()
                    val numChildren = reader.readUByte()
                    if (numChildren in 1..childrenCount && firstChild + numChildren <= childrenCount) {
                        for (k in firstChild until (firstChild + numChildren)) {
                            childIdxToGroupIdx.putIfAbsent(k, gIdx)
                            if (gName.isNotBlank()) childIdxToGroupName.putIfAbsent(k, gName)
                        }
                    }
                }
            }

            val childPtrs = reader.readPointerArrayAt(childrenPtr, childrenCount)

            // Auto-detect whether FragTypeChild stores (0x18=GroupIndex, 0x1A=BoneID) or (0x18=BoneID, 0x1A=GroupIndex)
            val boneIdsSet = bones.mapTo(HashSet()) { it.boneId }
            var scoreLayoutA = 0
            var scoreLayoutB = 0
            for ((cIdx, childPtr) in childPtrs.withIndex()) {
                if (!reader.isValidPointer(childPtr)) continue
                runCatching {
                    reader.seek(childPtr + 0x18)
                    val u18 = reader.readUShort()
                    val u1A = reader.readUShort()
                    if (u18 in 0 until groupsCount) scoreLayoutA++ else if (groupsCount > 0) scoreLayoutA -= 3
                    if (childIdxToGroupIdx[cIdx] == u18) scoreLayoutA += 4
                    if (u1A != 0 && u1A in boneIdsSet) scoreLayoutA += 3

                    if (u1A in 0 until groupsCount) scoreLayoutB++ else if (groupsCount > 0) scoreLayoutB -= 3
                    if (childIdxToGroupIdx[cIdx] == u1A) scoreLayoutB += 4
                    if (u18 != 0 && u18 in boneIdsSet) scoreLayoutB += 3
                }
            }
            val swappedGroupBone = scoreLayoutB > scoreLayoutA

            val specs = ArrayList<FragChildSpec>(childPtrs.size)
            val occurrenceCounter = HashMap<String, Int>()
            var anyWheelTemplatePtr = 0L
            var anyWheelTemplateName = ""
            var frontWheelTemplatePtr = 0L
            var frontWheelTemplateName = ""
            var rearWheelTemplatePtr = 0L
            var rearWheelTemplateName = ""

            // Pass 1: Gather all child metadata and discover valid wheel drawable templates regardless of ordering
            for ((cIdx, childPtr) in childPtrs.withIndex()) {
                if (!reader.isValidPointer(childPtr)) {
                    val key = "invalid_child_$cIdx"
                    if (!isFallbackPass && key !in decodedChildKeys) {
                        if (key !in deferredFailures) stats.discoveredParts++
                        deferredFailures[key] = "frag_child_$cIdx: invalid child pointer"
                    }
                    continue
                }
                val parsed = runCatching {
                    reader.seek(childPtr + 0x18)
                    val u18 = reader.readUShort()
                    val u1A = reader.readUShort()
                    val groupIndex = if (swappedGroupBone) u1A else u18
                    val childBoneId = if (swappedGroupBone) u18 else u1A

                    reader.seek(childPtr + 0xA0)
                    val undamagedPtr = reader.readPointer()

                    val groupName = groupNames.getOrNull(groupIndex).orEmpty()
                        .ifBlank { childIdxToGroupName[cIdx].orEmpty() }
                    val drawableName = if (reader.isValidPointer(undamagedPtr)) {
                        runCatching {
                            reader.seek(undamagedPtr + 0xE8)
                            val nPtrE8 = reader.readPointer()
                            readPrintableAsciiAt(reader, nPtrE8).ifBlank {
                                reader.seek(undamagedPtr + 0xA8)
                                val nPtrA8 = reader.readPointer()
                                readPrintableAsciiAt(reader, nPtrA8)
                            }
                        }.getOrDefault("")
                    } else ""

                    val boneObj = findChildBone(bones, groupName.ifBlank { drawableName }, childBoneId)
                    val targetName = groupName
                        .ifBlank { boneObj?.name.orEmpty() }
                        .ifBlank { drawableName }
                        .ifBlank { "child_$cIdx" }
                    stats.fragmentPartNames.add(targetName)
                    val lowTarget = targetName.lowercase()
                    val baseSemantic = if (lowTarget.startsWith("child_") && childBoneId != 0) {
                        "bone_${childBoneId}_c$cIdx"
                    } else {
                        "${lowTarget}_b${childBoneId}"
                    }
                    // Occurrence index guarantees intra-file children sharing the same group+bone are NEVER dropped,
                    // while cross-file fallback (_hi.yft + base .yft) still aligns per slot cleanly.
                    val occ = occurrenceCounter.getOrDefault(baseSemantic, 0)
                    occurrenceCounter[baseSemantic] = occ + 1
                    val semanticKey = "$baseSemantic#$occ"
                    val boneMatrix = boneObj?.worldMatrixZUp ?: resolveChildBoneMatrix(bones, targetName, childBoneId)

                    val isWheelChild = isWheelName(lowTarget) ||
                        (boneObj?.name?.let { isWheelName(it) } == true)
                    if (reader.isValidPointer(undamagedPtr) && isWheelChild) {
                        wheelTemplates.add(WheelTemplateCandidate(reader, undamagedPtr, lowTarget))
                        if (anyWheelTemplatePtr == 0L) {
                            anyWheelTemplatePtr = undamagedPtr
                            anyWheelTemplateName = lowTarget
                        }
                        if (frontWheelTemplatePtr == 0L && isFrontWheelName(lowTarget)) {
                            frontWheelTemplatePtr = undamagedPtr
                            frontWheelTemplateName = lowTarget
                        }
                        if (rearWheelTemplatePtr == 0L && isRearWheelName(lowTarget)) {
                            rearWheelTemplatePtr = undamagedPtr
                            rearWheelTemplateName = lowTarget
                        }
                    }

                    FragChildSpec(
                        index = cIdx,
                        childPtr = childPtr,
                        groupIndex = groupIndex,
                        childBoneId = childBoneId,
                        undamagedPtr = undamagedPtr,
                        targetName = targetName,
                        lowTarget = lowTarget,
                        semanticKey = semanticKey,
                        boneMatrix = boneMatrix
                    )
                }.onFailure { e ->
                    val key = "frag_child_$cIdx"
                    if (!isFallbackPass && key !in decodedChildKeys) {
                        if (key !in deferredFailures) stats.discoveredParts++
                        deferredFailures[key] = "$key: ${e.message}"
                    }
                    warnings.add("Skipped frag child #$cIdx: ${e.message}")
                }.getOrNull()

                if (parsed != null) specs.add(parsed)
            }

            // Pass 2: Decode every child slot, instantiating missing wheel drawables from matching axle template
            var loadedParts = 0
            for (spec in specs) {
                if (spec.semanticKey in decodedChildKeys) continue
                try {
                    val templatePair: Pair<Long, String> = when {
                        isRearWheelName(spec.lowTarget) ->
                            if (rearWheelTemplatePtr != 0L) rearWheelTemplatePtr to rearWheelTemplateName
                            else if (frontWheelTemplatePtr != 0L) frontWheelTemplatePtr to frontWheelTemplateName
                            else anyWheelTemplatePtr to anyWheelTemplateName
                        isFrontWheelName(spec.lowTarget) ->
                            if (frontWheelTemplatePtr != 0L) frontWheelTemplatePtr to frontWheelTemplateName
                            else anyWheelTemplatePtr to anyWheelTemplateName
                        else ->
                            if (frontWheelTemplatePtr != 0L) frontWheelTemplatePtr to frontWheelTemplateName
                            else anyWheelTemplatePtr to anyWheelTemplateName
                    }

                    val usingTemplate = !reader.isValidPointer(spec.undamagedPtr) &&
                        isWheelName(spec.lowTarget) &&
                        reader.isValidPointer(templatePair.first)

                    val effectiveDrawablePtr = when {
                        reader.isValidPointer(spec.undamagedPtr) -> spec.undamagedPtr
                        usingTemplate -> templatePair.first
                        else -> 0L
                    }

                    if (!reader.isValidPointer(effectiveDrawablePtr)) {
                        if (spec.semanticKey !in deferredFailures) {
                            stats.discoveredParts++
                        }
                        deferredFailures[spec.semanticKey] = "${spec.targetName}: null UndamagedEntity (boneId=${spec.childBoneId})"
                        continue
                    }

                    // Mirror left->right car wheel ONLY if the target right-wheel bone is not already 180-deg rotated around Z
                    val isRightTarget = isRightWheelName(spec.lowTarget)
                    val needsXMirror = usingTemplate &&
                        isRightTarget &&
                        !isRightWheelName(templatePair.second) &&
                        (spec.boneMatrix == null || spec.boneMatrix[0] >= 0f)
                    val effectiveTransform = if (needsXMirror && spec.boneMatrix != null) {
                        val m = spec.boneMatrix.copyOf()
                        m[0] = -m[0]; m[1] = -m[1]; m[2] = -m[2]
                        m
                    } else {
                        spec.boneMatrix
                    }

                    val matOffset = allMaterials.size
                    val childBundle = decodeDrawableParts(
                        reader = reader,
                        drawableAddress = effectiveDrawablePtr,
                        partPrefix = spec.targetName,
                        fallbackMaterials = baseMaterials,
                        fallbackMaterialIndexOffset = baseMaterialIndexOffset,
                        boneTransformZUp = effectiveTransform,
                        bones = if (effectiveTransform == null) bones else emptyList(),
                        stats = stats,
                        warnings = warnings,
                        materialIndexOffset = matOffset
                    )

                    if (childBundle.materials.isNotEmpty()) {
                        childBundle.materials.forEachIndexed { idx, m ->
                            allMaterials.add(m.copy(index = matOffset + idx))
                        }
                    }
                    txdAccumulator(childBundle.embeddedTxd)
                    if (childBundle.subMeshes.isNotEmpty()) {
                        val finalMeshes = if (needsXMirror) {
                            childBundle.subMeshes.map { sm -> flipWinding(sm) }
                        } else {
                            childBundle.subMeshes
                        }
                        allSubMeshes.addAll(finalMeshes)
                        decodedChildKeys.add(spec.semanticKey)
                        deferredFailures.remove(spec.semanticKey)
                        loadedParts++
                    } else {
                        if (spec.semanticKey !in deferredFailures) {
                            stats.discoveredParts++
                        }
                        deferredFailures.putIfAbsent(
                            spec.semanticKey,
                            "${spec.targetName}: FragDrawable had no valid LOD geometry"
                        )
                    }
                } catch (e: Exception) {
                    if (spec.semanticKey !in deferredFailures) stats.discoveredParts++
                    deferredFailures[spec.semanticKey] = "${spec.targetName}: ${e.message}"
                    warnings.add("Skipped frag child #${spec.index}: ${e.message}")
                }
            }
            loadedParts
        } catch (e: Exception) {
            warnings.add("FragPhysicsLOD warning: ${e.message}")
            0
        }
    }

    private fun flipWinding(sm: DecodedSubMesh): DecodedSubMesh {
        val idx = sm.indices.copyOf()
        var t = 0
        while (t + 2 < idx.size) {
            val tmp = idx[t + 1]
            idx[t + 1] = idx[t + 2]
            idx[t + 2] = tmp
            t += 3
        }
        return sm.copy(indices = idx)
    }

    private fun readInlineAscii(reader: ResourceDataReader, address: Long, maxLen: Int): String {
        return try {
            val raw = reader.readBytesAt(address, maxLen)
            val end = raw.indexOf(0.toByte()).let { if (it < 0) raw.size else it }
            if (end <= 0) return ""
            for (i in 0 until end) {
                val b = raw[i].toInt() and 0xFF
                if (b < 0x20 || b > 0x7E) return ""
            }
            String(raw, 0, end, Charsets.US_ASCII).trim()
        } catch (_: Exception) {
            ""
        }
    }

    private fun findChildBone(
        bones: List<VehicleBone>,
        partName: String,
        childBoneId: Int
    ): VehicleBone? {
        if (bones.isEmpty()) return null
        if (childBoneId != 0) {
            bones.firstOrNull { it.boneId == childBoneId }?.let { return it }
        }
        val cleanName = partName.lowercase().substringBeforeLast("_col")
        if (cleanName.isNotBlank() && !cleanName.startsWith("child_")) {
            bones.firstOrNull { it.name.equals(cleanName, ignoreCase = true) }?.let { return it }
        }
        if (childBoneId in bones.indices) {
            return bones[childBoneId]
        }
        return null
    }

    private fun resolveChildBoneMatrix(
        bones: List<VehicleBone>,
        partName: String,
        childBoneId: Int
    ): FloatArray? = findChildBone(bones, partName, childBoneId)?.worldMatrixZUp

    private fun readShaderGroup(
        reader: ResourceDataReader,
        address: Long,
        warnings: MutableList<String>
    ): Pair<List<VehicleMaterial>, DecodedTextureDictionary?> {
        reader.seek(address + 0x08)
        val txdPtr = reader.readPointer() // +0x08
        val shadersList = reader.readResourceList64() // +0x10

        var embeddedTxd = if (reader.isValidPointer(txdPtr)) {
            runCatching { YtdDecoder.decodeAt(reader, txdPtr) }
                .onFailure { warnings.add("Embedded TXD warning: ${it.message}") }
                .getOrNull()
        } else null

        val inlineTextures = LinkedHashMap<String, DecodedTexture>()
        val inlineByHash = LinkedHashMap<UInt, DecodedTexture>()

        val shaderPtrs = if (shadersList.count in 1..512 && reader.isValidPointer(shadersList.pointer)) {
            reader.readPointerArrayAt(shadersList.pointer, shadersList.count)
        } else LongArray(0)

        val materials = ArrayList<VehicleMaterial>(shaderPtrs.size)
        for (i in shaderPtrs.indices) {
            val sPtr = shaderPtrs[i]
            if (!reader.isValidPointer(sPtr)) {
                materials.add(
                    VehicleMaterial(i, "default", null, null, null, VehicleMaterialType.STANDARD)
                )
                continue
            }
            val (mat, foundInline) = readShaderFx(reader, sPtr, i)
            materials.add(mat)
            for (tex in foundInline) {
                val key = DecodedTextureDictionary.normalizeKey(tex.name)
                if (key.isNotEmpty()) inlineTextures[key] = tex
                inlineByHash[tex.nameHash] = tex
            }
        }

        if (inlineTextures.isNotEmpty()) {
            val inlineDict = DecodedTextureDictionary(inlineTextures, inlineByHash)
            embeddedTxd = mergeOptionalTxd(embeddedTxd, inlineDict)
        }

        return materials to embeddedTxd
    }

    private fun readShaderFx(
        reader: ResourceDataReader,
        address: Long,
        index: Int
    ): Pair<VehicleMaterial, List<DecodedTexture>> {
        reader.seek(address)
        val paramsPtr = reader.readPointer()   // +0x00
        val nameHash = reader.readUInt()       // +0x08
        val paramCount = reader.readUByte()    // +0x0C
        val drawBucket = reader.readUByte()    // +0x0D
        reader.skip(2)                         // +0x0E flags
        val paramSize16 = reader.readUShort()  // +0x10 ParameterSize
        val paramData16 = reader.readUShort()  // +0x12 ParameterDataSize
        val unknown14 = reader.readUInt()      // +0x14
        val fileHash = reader.readUInt()       // +0x18 FileNameHash (.sps)
        val bucketMask = reader.readUInt()     // +0x1C

        var primaryDiffuseTex: String? = null
        var detailTex: String? = null
        var fallbackTex: String? = null
        var normalTex: String? = null
        var specTex: String? = null
        var primaryTint: FloatArray? = null
        var secondaryTint: FloatArray? = null
        var fallbackTint: FloatArray? = null
        var detailTileUv = floatArrayOf(1f, 1f)
        var specularFactor = 1.0f
        var specularFalloff = 1.0f
        var emissiveMultiplier = 0.0f
        var bumpiness = 0.65f
        val allDiffuseCandidates = LinkedHashSet<String>()
        val inlineDecoded = mutableListOf<DecodedTexture>()

        if (paramCount in 1..64 && reader.isValidPointer(paramsPtr)) {
            val rawParams = ArrayList<Pair<Int, Long>>(paramCount)
            var vecDataBytes = 0L
            for (p in 0 until paramCount) {
                val entryOffset = paramsPtr + p * 16L
                val parsed = runCatching {
                    reader.seek(entryOffset)
                    val dt = reader.readUByte()
                    reader.skip(7)
                    val ptr = reader.readPointer()
                    dt to ptr
                }.getOrElse { 255 to 0L }
                rawParams.add(parsed)
                if (parsed.first in 1..32) {
                    vecDataBytes += parsed.first * 16L
                }
            }

            // Resolve ParameterHashes table offset cleanly (after ShaderParameter[] + Vector4 data)
            val hashOffsetCandidates = linkedSetOf<Long>()
            if (paramData16 >= paramCount * 16 && paramData16 < 8192) {
                hashOffsetCandidates.add(paramsPtr + paramData16.toLong())
            }
            if (paramSize16 >= paramCount * 20 && paramSize16 < 8192) {
                hashOffsetCandidates.add(paramsPtr + paramSize16.toLong() - paramCount * 4L)
            }
            if (paramSize16 >= paramCount * 21 && paramSize16 < 8192) {
                hashOffsetCandidates.add(paramsPtr + paramSize16.toLong() - paramCount * 5L)
            }
            hashOffsetCandidates.add(paramsPtr + paramCount * 16L + vecDataBytes)
            hashOffsetCandidates.add(paramsPtr + paramCount * 16L)

            var bestHashes = UIntArray(0)
            var bestScore = -1
            for (candidateBase in hashOffsetCandidates) {
                if (!reader.isValidPointer(candidateBase)) continue
                val arr = runCatching { reader.readUIntArrayAt(candidateBase, paramCount) }.getOrNull() ?: continue
                if (arr.size < paramCount) continue
                val score = arr.count { it in ALL_KNOWN_PARAM_HASHES }
                if (score > bestScore) {
                    bestScore = score
                    bestHashes = arr
                }
            }
            if (bestScore <= 0) {
                val scanStart = paramsPtr + paramCount * 16L
                var off = 0L
                while (off <= 1024L) {
                    val candidateBase = scanStart + off
                    if (!reader.isValidPointer(candidateBase)) break
                    val arr = runCatching { reader.readUIntArrayAt(candidateBase, paramCount) }.getOrNull()
                    if (arr != null && arr.size == paramCount) {
                        val score = arr.count { it in ALL_KNOWN_PARAM_HASHES }
                        if (score > bestScore) {
                            bestScore = score
                            bestHashes = arr
                        }
                    }
                    off += 4L
                }
            }

            for (p in 0 until paramCount) {
                val (dataType, valPtr) = rawParams[p]
                val pHash = bestHashes.getOrNull(p) ?: 0u

                if (dataType == 0 && reader.isValidPointer(valPtr)) {
                    val texName = runCatching {
                        reader.seek(valPtr + 0x28)
                        val nPtr = reader.readPointer()
                        reader.readStringAt(nPtr).ifBlank {
                            reader.seek(valPtr + 0x20)
                            val nPtrAlt = reader.readPointer()
                            reader.readStringAt(nPtrAlt)
                        }
                    }.getOrNull()?.takeIf { it.isNotBlank() }

                    val texHashFallback = runCatching {
                        reader.seek(valPtr + 0x38)
                        reader.readUInt()
                    }.getOrDefault(0u)

                    val inlineTex = YtdDecoder.tryReadTextureDx11(reader, valPtr)
                    if (inlineTex != null) {
                        inlineDecoded.add(inlineTex)
                    }

                    val resolvedName = texName
                        ?: inlineTex?.name
                        ?: if (texHashFallback != 0u) "hash_0x${texHashFallback.toString(16)}" else null
                    if (resolvedName != null) {
                        val low = resolvedName.lowercase()
                        val isGenericPlaceholder = isGenericTextureName(resolvedName)
                        when (pHash) {
                            in HASH_DIFFUSE_PARAMS -> {
                                if (primaryDiffuseTex == null || (isGenericTextureName(primaryDiffuseTex) && !isGenericPlaceholder)) {
                                    primaryDiffuseTex = resolvedName
                                }
                                allDiffuseCandidates.add(resolvedName)
                            }
                            in HASH_DETAIL_PARAMS -> {
                                if (detailTex == null) detailTex = resolvedName
                                allDiffuseCandidates.add(resolvedName)
                            }
                            in HASH_BUMP_PARAMS -> {
                                if (normalTex == null) normalTex = resolvedName
                            }
                            in HASH_SPEC_PARAMS -> {
                                if (specTex == null) specTex = resolvedName
                            }
                            in HASH_IGNORED_OVERLAY_PARAMS -> Unit
                            else -> when {
                                low.contains("dirt") || low.contains("mud") || low.contains("env") ||
                                    low.contains("reflect") || low.contains("burnout") -> Unit
                                low.endsWith("_n") || (low.contains("bump") && !low.contains("diff")) ||
                                    low.contains("normal") -> {
                                    if (normalTex == null) normalTex = resolvedName
                                }
                                low.endsWith("_s") || (low.contains("spec") && !low.contains("diff")) -> {
                                    if (specTex == null) specTex = resolvedName
                                }
                                low.contains("generic_detail") || low.contains("_detail") || low.contains("carbon") -> {
                                    if (detailTex == null) detailTex = resolvedName
                                    allDiffuseCandidates.add(resolvedName)
                                }
                                else -> {
                                    if (fallbackTex == null || (isGenericTextureName(fallbackTex) && !isGenericPlaceholder)) {
                                        fallbackTex = resolvedName
                                    }
                                    allDiffuseCandidates.add(resolvedName)
                                }
                            }
                        }
                    }
                } else if (dataType >= 1 && reader.isValidPointer(valPtr)) {
                    val rgba = runCatching {
                        reader.seek(valPtr)
                        floatArrayOf(reader.readFloat(), reader.readFloat(), reader.readFloat(), reader.readFloat())
                    }.getOrNull()
                    if (rgba != null && rgba.all { it.isFinite() }) {
                        when (pHash) {
                            in HASH_PRIMARY_COLOR_PARAMS, in HASH_SECONDARY_COLOR_PARAMS -> {
                                if (rgba.all { it in 0f..4f }) {
                                    val clamped = floatArrayOf(
                                        rgba[0].coerceIn(0f, 1f),
                                        rgba[1].coerceIn(0f, 1f),
                                        rgba[2].coerceIn(0f, 1f),
                                        if (rgba[3] < 0.05f) 1.0f else rgba[3].coerceIn(0f, 1f)
                                    )
                                    if (pHash in HASH_PRIMARY_COLOR_PARAMS && primaryTint == null) {
                                        primaryTint = clamped
                                    } else if (pHash in HASH_SECONDARY_COLOR_PARAMS && secondaryTint == null) {
                                        secondaryTint = clamped
                                    }
                                }
                            }
                            in HASH_COLOR_PARAMS -> {
                                if (rgba.all { it in 0f..4f } && fallbackTint == null) {
                                    fallbackTint = floatArrayOf(
                                        rgba[0].coerceIn(0f, 1f),
                                        rgba[1].coerceIn(0f, 1f),
                                        rgba[2].coerceIn(0f, 1f),
                                        if (rgba[3] < 0.05f) 1.0f else rgba[3].coerceIn(0f, 1f)
                                    )
                                }
                            }
                            in HASH_SPEC_FACTOR_PARAMS -> if (rgba[0] in 0f..10f) specularFactor = rgba[0]
                            in HASH_SPEC_FALLOFF_PARAMS -> if (rgba[0] in 0.01f..500f) specularFalloff = rgba[0]
                            in HASH_EMISSIVE_MULT_PARAMS -> if (rgba[0] in 0f..100f) emissiveMultiplier = rgba[0]
                            in HASH_BUMPINESS_PARAMS -> if (rgba[0] in 0f..5f) bumpiness = rgba[0]
                            in HASH_DETAIL_TILE_PARAMS -> {
                                if (rgba[0] in 0.1f..128f && rgba[1] in 0.1f..128f) {
                                    detailTileUv = floatArrayOf(rgba[0], rgba[1])
                                }
                            }
                            0u -> {
                                if (rgba.all { it in 0f..4f } && rgba[3] in 0.05f..1.05f && fallbackTint == null) {
                                    fallbackTint = floatArrayOf(
                                        rgba[0].coerceIn(0f, 1f),
                                        rgba[1].coerceIn(0f, 1f),
                                        rgba[2].coerceIn(0f, 1f),
                                        rgba[3].coerceIn(0f, 1f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        val shaderDiffuseTint = primaryTint ?: secondaryTint ?: fallbackTint

        val orderedCandidates = allDiffuseCandidates
            .sortedBy { if (isGenericTextureName(it)) 1 else 0 }
        val finalDiffuseTex = listOfNotNull(primaryDiffuseTex, fallbackTex, detailTex)
            .sortedBy { if (isGenericTextureName(it)) 1 else 0 }
            .firstOrNull()
            ?: orderedCandidates.firstOrNull()
        val effectiveDetailTex = detailTex?.takeIf { !it.equals(finalDiffuseTex, ignoreCase = true) }
        val candidateHashes = listOf(nameHash, fileHash, bucketMask, unknown14)
        val (matType, paintLayer) = classifyMaterial(
            hashes = candidateHashes,
            drawBucket = drawBucket,
            texName = finalDiffuseTex,
            detailTex = effectiveDetailTex,
            emissiveMult = emissiveMultiplier
        )

        val defaultColor = when (matType) {
            VehicleMaterialType.GLASS -> floatArrayOf(0.08f, 0.11f, 0.15f, 0.42f)
            VehicleMaterialType.TIRE_RUBBER -> floatArrayOf(0.09f, 0.09f, 0.10f, 1.0f)
            VehicleMaterialType.CHROME -> floatArrayOf(0.84f, 0.86f, 0.90f, 1.0f)
            VehicleMaterialType.EMISSIVE_LIGHT -> floatArrayOf(0.96f, 0.93f, 0.84f, 1.0f)
            VehicleMaterialType.INTERIOR -> floatArrayOf(0.14f, 0.15f, 0.17f, 1.0f)
            VehicleMaterialType.DARK_TRIM -> floatArrayOf(0.10f, 0.11f, 0.13f, 1.0f)
            VehicleMaterialType.CAR_PAINT -> when (paintLayer) {
                2 -> floatArrayOf(0.14f, 0.15f, 0.18f, 1.0f)
                3 -> floatArrayOf(0.20f, 0.21f, 0.24f, 1.0f)
                4 -> floatArrayOf(0.50f, 0.51f, 0.50f, 1.0f)
                else -> floatArrayOf(0.86f, 0.88f, 0.90f, 1.0f)
            }
            VehicleMaterialType.STANDARD -> floatArrayOf(0.22f, 0.24f, 0.27f, 1.0f)
        }

        val shaderLabel = resolveKnownShaderLabel(candidateHashes)
        val lowLabel = shaderLabel.lowercase()
        val isCutout = (drawBucket == 1) || (drawBucket == 2) ||
            lowLabel.contains("decal") || lowLabel.contains("badge") ||
            lowLabel.contains("alpha") || lowLabel.contains("emissive_alpha")
        val isAlpha = (matType == VehicleMaterialType.GLASS) || (drawBucket == 1) || (drawBucket == 3)
        val isLivery = lowLabel.contains("livery") ||
            (finalDiffuseTex?.lowercase()?.contains("livery") == true) ||
            (finalDiffuseTex?.lowercase()?.contains("sign") == true)

        return VehicleMaterial(
            index = index,
            shaderName = shaderLabel,
            diffuseTextureName = finalDiffuseTex,
            normalTextureName = normalTex,
            specularTextureName = specTex,
            materialType = matType,
            baseColorRgba = defaultColor,
            paintLayer = paintLayer,
            shaderDiffuseTint = shaderDiffuseTint,
            isAlphaBlend = isAlpha,
            isCutoutAlpha = isCutout,
            candidateDiffuseTextures = orderedCandidates,
            detailTextureName = effectiveDetailTex,
            detailTileUv = detailTileUv,
            specularFactor = specularFactor,
            specularFalloff = specularFalloff,
            emissiveMultiplier = emissiveMultiplier,
            bumpiness = bumpiness,
            isLivery = isLivery
        ) to inlineDecoded
    }

    private fun isGenericTextureName(name: String?): Boolean {
        val low = name?.lowercase().orEmpty()
        if (low.isEmpty()) return true
        return low.contains("vehicle_generic_smallspec") ||
            low.contains("vehicle_generic_detail") ||
            low.contains("vehicle_genericmud") ||
            low == "white" || low == "blank" || low == "grey" || low == "gray"
    }

    private fun resolveKnownShaderLabel(hashes: List<UInt>): String {
        for (h in hashes) {
            SHADER_LABELS[h]?.let { return it }
        }
        val primary = hashes.firstOrNull { it != 0u } ?: 0u
        return "shader_0x${primary.toString(16)}"
    }

    private fun classifyMaterial(
        hashes: List<UInt>,
        drawBucket: Int,
        texName: String?,
        detailTex: String? = null,
        emissiveMult: Float = 0f
    ): Pair<VehicleMaterialType, Int> {
        for (h in hashes) {
            val found = SHADER_TYPE_MAP[h]
            if (found != null) {
                val layer = SHADER_PAINT_LAYER[h] ?: 0
                return found to layer
            }
        }

        if (emissiveMult > 0.25f) {
            return VehicleMaterialType.EMISSIVE_LIGHT to 0
        }

        val t = listOfNotNull(texName, detailTex).joinToString(" ").lowercase()
        return when {
            t.contains("glass") || t.contains("window") || t.contains("windshield") || drawBucket == 3 ->
                VehicleMaterialType.GLASS to 0
            t.contains("tire") || t.contains("tyre") || t.contains("rubber") || t.contains("tread") ->
                VehicleMaterialType.TIRE_RUBBER to 0
            t.contains("chrome") || t.contains("alloy") || t.contains("rim") || t.contains("exhaust") ||
                t.contains("disc") || t.contains("brake") || t.contains("spoke") ->
                VehicleMaterialType.CHROME to 0
            t.contains("light") || t.contains("lamp") || t.contains("emissive") ||
                t.contains("headlight") || t.contains("taillight") ->
                VehicleMaterialType.EMISSIVE_LIGHT to 0
            t.contains("interior") || t.contains("dash") || t.contains("seat") ||
                t.contains("leather") || t.contains("stitch") || t.contains("carpet") ->
                VehicleMaterialType.INTERIOR to 0
            t.contains("carbon") || t.contains("shut") || t.contains("grill") || t.contains("grille") ||
                t.contains("trim") || t.contains("chassis") || t.contains("underbody") || t.contains("plastic") ||
                t.contains("mesh_black") ->
                VehicleMaterialType.DARK_TRIM to 0
            t.contains("paint") || t.contains("body") || t.contains("livery") || t.contains("sign") ->
                VehicleMaterialType.CAR_PAINT to 1
            else -> VehicleMaterialType.STANDARD to 0
        }
    }

    private fun readSkeleton(reader: ResourceDataReader, address: Long): List<VehicleBone> {
        return try {
            reader.seek(address + 0x20)
            val bonesPtr = reader.readPointer()          // +0x20 BoneData*
            val transformsInvPtr = reader.readPointer()  // +0x28
            val transformsPtr = reader.readPointer()     // +0x30 Matrix4x4*
            val parentIndicesPtr = reader.readPointer()  // +0x38 int16*

            reader.seek(address + 0x5E)
            val boneCount = reader.readUShort().coerceAtMost(512)
            if (boneCount <= 0) return emptyList()

            val fallbackParents = if (reader.isValidPointer(parentIndicesPtr)) {
                val rawP = reader.readBytesAt(parentIndicesPtr, boneCount * 2)
                val bb = ByteBuffer.wrap(rawP).order(ByteOrder.LITTLE_ENDIAN)
                IntArray(boneCount) { if (bb.remaining() >= 2) bb.short.toInt() else -1 }
            } else null

            val directTransforms = if (reader.isValidPointer(transformsPtr)) {
                val rawT = reader.readBytesAt(transformsPtr, boneCount * 64)
                val bb = ByteBuffer.wrap(rawT).order(ByteOrder.LITTLE_ENDIAN)
                Array(boneCount) {
                    if (bb.remaining() >= 64) FloatArray(16) { bb.float } else identityMatrix()
                }
            } else null

            if (!reader.isValidPointer(bonesPtr)) {
                return List(boneCount) { i ->
                    VehicleBone(
                        name = "bone_$i",
                        index = i,
                        parentIndex = fallbackParents?.getOrElse(i) { -1 } ?: -1,
                        boneId = i,
                        worldMatrixZUp = directTransforms?.getOrNull(i) ?: identityMatrix()
                    )
                }
            }

            // Detect crBoneData stride: 0x50 (80 bytes in GTA V PC) vs 0x40 (64 bytes)
            val boneStride = if (boneCount >= 2) {
                val valid80 = runCatching {
                    reader.seek(bonesPtr + 0x50L + 0x38L)
                    val np = reader.readPointer()
                    reader.isValidPointer(np) && reader.readStringAt(np).isNotBlank()
                }.getOrDefault(false)
                val valid64 = if (!valid80) runCatching {
                    reader.seek(bonesPtr + 0x40L + 0x38L)
                    val np = reader.readPointer()
                    reader.isValidPointer(np) && reader.readStringAt(np).isNotBlank()
                }.getOrDefault(false) else false
                if (valid64 && !valid80) 64L else 80L
            } else {
                80L
            }

            val localMatrices = Array(boneCount) { identityMatrix() }
            val parentIndices = IntArray(boneCount) { -1 }
            val boneIds = IntArray(boneCount)
            val names = Array(boneCount) { "" }

            for (i in 0 until boneCount) {
                val bAddr = bonesPtr + i * boneStride
                reader.seek(bAddr)
                val qx = reader.readFloat()
                val qy = reader.readFloat()
                val qz = reader.readFloat()
                val qw = reader.readFloat()

                val tx = reader.readFloat()
                val ty = reader.readFloat()
                val tz = reader.readFloat()
                reader.readFloat() // tw

                val rawSx = reader.readFloat()
                val rawSy = reader.readFloat()
                val rawSz = reader.readFloat()
                val sx = if (!rawSx.isFinite() || abs(rawSx) < 0.01f || abs(rawSx) > 100f) 1f else rawSx
                val sy = if (!rawSy.isFinite() || abs(rawSy) < 0.01f || abs(rawSy) > 100f) 1f else rawSy
                val sz = if (!rawSz.isFinite() || abs(rawSz) < 0.01f || abs(rawSz) > 100f) 1f else rawSz
                reader.readFloat() // sw

                reader.readShort() // nextSibling (+0x30)
                val pIdx = reader.readShort().toInt() // +0x32
                val legacyFlags = reader.readUShort() // +0x34
                val legacyId = reader.readUShort()    // +0x36
                val namePtr = reader.readPointer()    // +0x38
                val bId = if (boneStride >= 80L) {
                    reader.readUShort() // +0x40 flags
                    reader.readUShort() // +0x42 Id
                } else {
                    legacyId
                }

                parentIndices[i] = if (pIdx in -1 until boneCount) pIdx else (fallbackParents?.getOrElse(i) { -1 } ?: -1)
                boneIds[i] = bId
                names[i] = reader.readStringAt(namePtr).ifBlank { "bone_$i" }
                localMatrices[i] = composeTrsMatrix(tx, ty, tz, qx, qy, qz, qw, sx, sy, sz)
            }

            val worldMatrices = Array<FloatArray?>(boneCount) { null }
            val visiting = BooleanArray(boneCount)

            fun resolveWorld(idx: Int): FloatArray {
                worldMatrices[idx]?.let { return it }
                if (visiting[idx]) return directTransforms?.getOrNull(idx) ?: localMatrices[idx]
                visiting[idx] = true
                val parent = parentIndices[idx]
                val res = if (parent in 0 until boneCount && parent != idx) {
                    mulMatrix(resolveWorld(parent), localMatrices[idx])
                } else {
                    localMatrices[idx]
                }
                visiting[idx] = false
                worldMatrices[idx] = res
                return res
            }

            List(boneCount) { i ->
                val computed = resolveWorld(i)
                val dt = directTransforms?.getOrNull(i)
                val localIsNearZero = abs(localMatrices[i][12]) < 1e-4f &&
                    abs(localMatrices[i][13]) < 1e-4f &&
                    abs(localMatrices[i][14]) < 1e-4f
                val chosenMatrix = if (
                    dt != null &&
                    isValidTransformMatrix(dt) &&
                    localIsNearZero &&
                    (abs(dt[12]) > 1e-3f || abs(dt[13]) > 1e-3f || abs(dt[14]) > 1e-3f)
                ) {
                    dt
                } else {
                    computed
                }
                VehicleBone(
                    name = names[i],
                    index = i,
                    parentIndex = parentIndices[i],
                    boneId = boneIds[i],
                    worldMatrixZUp = chosenMatrix
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun isValidTransformMatrix(m: FloatArray): Boolean {
        if (m.size < 16 || !m.all { it.isFinite() }) return false
        val lenSq = m[0] * m[0] + m[1] * m[1] + m[2] * m[2]
        val transMag = abs(m[12]) + abs(m[13]) + abs(m[14])
        return lenSq > 1e-4f && lenSq < 1e4f && transMag < 200f
    }

    private fun readLodModelList(
        reader: ResourceDataReader,
        lodAddress: Long,
        partPrefix: String,
        materialsCount: Int,
        materialIndexOffset: Int,
        transformZUp: FloatArray?,
        bones: List<VehicleBone>,
        stats: DecodeStats,
        warnings: MutableList<String>
    ): List<DecodedSubMesh> {
        reader.seek(lodAddress)
        val modelsList = reader.readResourceList64()
        val modelPtrs = if (modelsList.count in 1..1024 && reader.isValidPointer(modelsList.pointer)) {
            reader.readPointerArrayAt(modelsList.pointer, modelsList.count)
        } else {
            longArrayOf(lodAddress)
        }

        val out = mutableListOf<DecodedSubMesh>()
        for ((mIdx, modelPtr) in modelPtrs.withIndex()) {
            if (!reader.isValidPointer(modelPtr)) continue
            reader.seek(modelPtr + 0x08)
            val geometriesList = reader.readResourceList64() // +0x08
            reader.seek(modelPtr + 0x20)
            val shaderMappingPtr = reader.readPointer() // +0x20
            reader.skip(6) // +0x28..+0x2D
            val hasSkin = reader.readUByte() // +0x2E
            val boneIndex = reader.readUByte() // +0x2F

            val modelTransformZUp = when {
                transformZUp != null -> transformZUp
                hasSkin == 0 && boneIndex in bones.indices -> bones[boneIndex].worldMatrixZUp
                else -> null
            }

            if (geometriesList.count <= 0 || geometriesList.count > 2048 || !reader.isValidPointer(geometriesList.pointer)) {
                continue
            }

            val geomPtrs = reader.readPointerArrayAt(geometriesList.pointer, geometriesList.count)
            val shaderIndices = if (reader.isValidPointer(shaderMappingPtr)) {
                val rawMap = reader.readBytesAt(shaderMappingPtr, geometriesList.count * 2)
                val bb = ByteBuffer.wrap(rawMap).order(ByteOrder.LITTLE_ENDIAN)
                IntArray(geometriesList.count) { if (bb.remaining() >= 2) bb.short.toInt() and 0xFFFF else 0 }
            } else {
                IntArray(geometriesList.count) { 0 }
            }

            for ((gIdx, geomPtr) in geomPtrs.withIndex()) {
                stats.discoveredParts++
                if (!reader.isValidPointer(geomPtr)) {
                    stats.recordFailure("${partPrefix}_${mIdx}_$gIdx: invalid geometry pointer")
                    continue
                }
                try {
                    val localMatIdx = shaderIndices.getOrElse(gIdx) { 0 }
                        .coerceIn(0, (materialsCount - 1).coerceAtLeast(0))
                    val matIdx = materialIndexOffset + localMatIdx
                    val sm = readGeometry(
                        reader = reader,
                        geomAddress = geomPtr,
                        name = "${partPrefix}_${mIdx}_$gIdx",
                        materialIndex = matIdx,
                        transformZUp = modelTransformZUp
                    )
                    if (sm != null) {
                        out.add(sm)
                        stats.decodedParts++
                    } else {
                        stats.recordFailure("${partPrefix}_${mIdx}_$gIdx: missing VB/IB or empty triangles")
                    }
                } catch (e: Exception) {
                    stats.recordFailure("${partPrefix}_${mIdx}_$gIdx: ${e.message}")
                    warnings.add("Skipped geometry $partPrefix $mIdx/$gIdx: ${e.message}")
                }
            }
        }
        return out
    }

    private fun readGeometry(
        reader: ResourceDataReader,
        geomAddress: Long,
        name: String,
        materialIndex: Int,
        transformZUp: FloatArray?
    ): DecodedSubMesh? {
        reader.seek(geomAddress + 0x18)
        val vb0Ptr = reader.readPointer() // +0x18
        val vb1Ptr = reader.readPointer() // +0x20
        reader.seek(geomAddress + 0x38)
        val ib0Ptr = reader.readPointer() // +0x38
        val ib1Ptr = reader.readPointer() // +0x40
        reader.seek(geomAddress + 0x58)
        val indicesCount = reader.readUInt().toInt()
        reader.readUInt() // trianglesCount
        val verticesCount = reader.readUShort()
        reader.skip(14) // +0x62..+0x6F
        val geomStride = reader.readUShort()
        reader.skip(6)
        val geomVertexDataPtr = reader.readPointer() // +0x78
        val geomIndexDataPtr = reader.readPointer()  // +0x80

        val vbPtr = if (reader.isValidPointer(vb0Ptr)) vb0Ptr else vb1Ptr
        val ibPtr = if (reader.isValidPointer(ib0Ptr)) ib0Ptr else ib1Ptr
        if (!reader.isValidPointer(vbPtr)) return null

        // Read VertexBuffer
        reader.seek(vbPtr + 0x08)
        val vbStride = reader.readUShort()
        reader.skip(6)
        val data1Ptr = reader.readPointer() // +0x10
        val vbVertexCount = reader.readUInt().toInt()
        reader.skip(4)                      // +0x1C..+0x1F
        val data2Ptr = reader.readPointer() // +0x20
        reader.skip(8)                      // +0x28
        val infoPtr = reader.readPointer()  // +0x30

        // Read VertexDeclaration
        var declFlags = 0x49u // Default Pos + Norm + TexCoord0
        var declStride = 0
        var declTypes = 0L
        if (reader.isValidPointer(infoPtr)) {
            reader.seek(infoPtr)
            declFlags = reader.readUInt()
            declStride = reader.readUShort()
            reader.skip(2) // unk + count
            declTypes = reader.readLong()
        }

        val actualVertCount = vbVertexCount.takeIf { it > 0 } ?: verticesCount
        val actualStride = vbStride.takeIf { it > 0 }
            ?: geomStride.takeIf { it > 0 }
            ?: declStride
        val actualDataPtr = when {
            reader.isValidPointer(data1Ptr) -> data1Ptr
            reader.isValidPointer(data2Ptr) -> data2Ptr
            else -> geomVertexDataPtr
        }

        if (actualVertCount <= 0 || actualStride <= 0 || !reader.isValidPointer(actualDataPtr)) return null

        // Read IndexBuffer (or fallback to Geometry +0x80 IndexDataPointer)
        var ibCount = 0
        var ibDataPtr = 0L
        if (reader.isValidPointer(ibPtr)) {
            reader.seek(ibPtr + 0x08)
            ibCount = reader.readUInt().toInt()
            reader.skip(4)
            ibDataPtr = reader.readPointer()
        }
        if (!reader.isValidPointer(ibDataPtr) && reader.isValidPointer(geomIndexDataPtr)) {
            ibDataPtr = geomIndexDataPtr
        }

        val actualIndexCount = ibCount.takeIf { it > 0 } ?: indicesCount
        if (actualIndexCount < 3 || !reader.isValidPointer(ibDataPtr)) return null

        val use32BitIndices = actualVertCount > 65535
        val indexBytesNeeded = actualIndexCount * (if (use32BitIndices) 4 else 2)
        val rawIndices = reader.readBytesAt(ibDataPtr, indexBytesNeeded)
        val indices = unpackIndices(rawIndices, actualIndexCount, actualVertCount, use32BitIndices)
        if (indices.size < 3) return null

        val rawVertices = reader.readBytesAt(actualDataPtr, actualVertCount * actualStride)
        val interleaved = unpackVertices(
            raw = rawVertices,
            vertexCount = actualVertCount,
            stride = actualStride,
            flags = declFlags,
            types = declTypes,
            transformZUp = transformZUp
        )

        return DecodedSubMesh(
            name = name,
            materialIndex = materialIndex,
            vertexCount = actualVertCount,
            triangleCount = indices.size / 3,
            interleavedVertices = interleaved,
            indices = indices
        )
    }

    private fun unpackIndices(
        raw: ByteArray,
        expectedCount: Int,
        vertexCount: Int,
        use32Bit: Boolean
    ): IntArray {
        val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        val count = if (use32Bit) min(expectedCount, raw.size / 4) else min(expectedCount, raw.size / 2)
        val out = IntArray(count)
        for (i in 0 until count) {
            val idx = if (use32Bit) bb.int else (bb.short.toInt() and 0xFFFF)
            out[i] = idx.coerceIn(0, (vertexCount - 1).coerceAtLeast(0))
        }
        return out
    }

    private fun unpackVertices(
        raw: ByteArray,
        vertexCount: Int,
        stride: Int,
        flags: UInt,
        types: Long,
        transformZUp: FloatArray?
    ): FloatArray {
        val safeCount = min(vertexCount, raw.size / stride)
        val out = FloatArray(safeCount * 12) // px, py, pz, nx, ny, nz, u, v, r, g, b, a
        val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        val layout = resolveVertexLayout(stride, flags, types)
        val m = transformZUp

        for (i in 0 until safeCount) {
            val base = i * stride
            val d = i * 12

            var px = readComp(bb, base + layout.posOffset, layout.posType, 0)
            var py = readComp(bb, base + layout.posOffset, layout.posType, 1)
            var pz = readComp(bb, base + layout.posOffset, layout.posType, 2)

            if (m != null) {
                val tx = m[0] * px + m[4] * py + m[8] * pz + m[12]
                val ty = m[1] * px + m[5] * py + m[9] * pz + m[13]
                val tz = m[2] * px + m[6] * py + m[10] * pz + m[14]
                px = tx; py = ty; pz = tz
            }

            // Convert GTA V Z-up -> OpenGL Y-up: (x, y, z) -> (x, z, -y)
            out[d] = px
            out[d + 1] = pz
            out[d + 2] = -py

            if (layout.normOffset >= 0 && base + layout.normOffset + 4 <= raw.size) {
                var nx = readComp(bb, base + layout.normOffset, layout.normType, 0, signedByte = true)
                var ny = readComp(bb, base + layout.normOffset, layout.normType, 1, signedByte = true)
                var nz = readComp(bb, base + layout.normOffset, layout.normType, 2, signedByte = true)
                if (m != null) {
                    val rnx = m[0] * nx + m[4] * ny + m[8] * nz
                    val rny = m[1] * nx + m[5] * ny + m[9] * nz
                    val rnz = m[2] * nx + m[6] * ny + m[10] * nz
                    nx = rnx; ny = rny; nz = rnz
                }
                val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-5f)
                out[d + 3] = nx / len
                out[d + 4] = nz / len
                out[d + 5] = -(ny / len)
            } else {
                out[d + 3] = 0f; out[d + 4] = 1f; out[d + 5] = 0f
            }

            if (layout.uvOffset >= 0 && base + layout.uvOffset + 4 <= raw.size) {
                out[d + 6] = readComp(bb, base + layout.uvOffset, layout.uvType, 0)
                out[d + 7] = readComp(bb, base + layout.uvOffset, layout.uvType, 1)
            } else {
                out[d + 6] = 0f; out[d + 7] = 0f
            }

            if (layout.colorOffset >= 0 && base + layout.colorOffset + 4 <= raw.size) {
                if (layout.colorType == TYPE_COLOR) {
                    // DirectX D3DCOLOR in little-endian memory is B, G, R, A
                    val b = (bb.get(base + layout.colorOffset).toInt() and 0xFF) / 255f
                    val g = (bb.get(base + layout.colorOffset + 1).toInt() and 0xFF) / 255f
                    val r = (bb.get(base + layout.colorOffset + 2).toInt() and 0xFF) / 255f
                    val a = (bb.get(base + layout.colorOffset + 3).toInt() and 0xFF) / 255f
                    out[d + 8] = r; out[d + 9] = g; out[d + 10] = b; out[d + 11] = a
                } else {
                    out[d + 8] = readComp(bb, base + layout.colorOffset, layout.colorType, 0).coerceIn(0f, 1f)
                    out[d + 9] = readComp(bb, base + layout.colorOffset, layout.colorType, 1).coerceIn(0f, 1f)
                    out[d + 10] = readComp(bb, base + layout.colorOffset, layout.colorType, 2).coerceIn(0f, 1f)
                    out[d + 11] = readComp(bb, base + layout.colorOffset, layout.colorType, 3).coerceIn(0f, 1f)
                }
            } else {
                out[d + 8] = 1f; out[d + 9] = 1f; out[d + 10] = 1f; out[d + 11] = 1f
            }
        }
        return out
    }

    private data class VertexLayout(
        val posOffset: Int,
        val posType: Int,
        val normOffset: Int,
        val normType: Int,
        val uvOffset: Int,
        val uvType: Int,
        val colorOffset: Int,
        val colorType: Int
    )

    private fun resolveVertexLayout(stride: Int, flags: UInt, types: Long): VertexLayout {
        var offset = 0
        var posOff = 0
        var posType = TYPE_FLOAT3
        var normOff = -1
        var normType = TYPE_FLOAT3
        var uvOff = -1
        var uvType = TYPE_FLOAT2
        var fallbackUvOff = -1
        var fallbackUvType = TYPE_FLOAT2
        var colorOff = -1
        var colorType = TYPE_COLOR

        for (slot in 0..15) {
            if (((flags shr slot) and 1u) == 0u) continue
            val t = ((types ushr (slot * 4)) and 0xFL).toInt()
            val elemSize = vertexTypeByteSize(t, slot)
            when (slot) {
                0 -> { posOff = offset; posType = if (t == 0) TYPE_FLOAT3 else t }
                3 -> { normOff = offset; normType = if (t == 0) TYPE_FLOAT3 else t }
                4 -> { colorOff = offset; colorType = if (t == 0) TYPE_COLOR else t }
                6 -> { uvOff = offset; uvType = if (t == 0) TYPE_FLOAT2 else t }
                in 7..13 -> if (fallbackUvOff < 0) {
                    fallbackUvOff = offset
                    fallbackUvType = if (t == 0) TYPE_FLOAT2 else t
                }
            }
            offset += elemSize
        }

        if (uvOff < 0 && fallbackUvOff >= 0) {
            uvOff = fallbackUvOff
            uvType = fallbackUvType
        }

        // Fallback heuristics if declaration doesn't match stride
        if (offset != stride && stride >= 24) {
            posOff = 0; posType = TYPE_FLOAT3
            val hasSkinWeights = (flags and 0x6u) != 0u
            val hasColor0 = (flags and 0x10u) != 0u
            if (stride >= 36) {
                normOff = if (hasSkinWeights && stride >= 44) 20 else 12
                normType = TYPE_FLOAT3
                if (hasColor0) {
                    colorOff = normOff + 12
                    colorType = TYPE_COLOR
                    uvOff = colorOff + 4
                } else {
                    colorOff = -1
                    uvOff = normOff + 16
                }
                if (uvOff + 8 > stride) uvOff = stride - 8
                uvType = TYPE_FLOAT2
            } else if (stride == 32) {
                normOff = 12; normType = TYPE_FLOAT3
                uvOff = 24; uvType = TYPE_FLOAT2
            } else if (stride == 24) {
                normOff = 12; normType = TYPE_HALF4
                uvOff = 20; uvType = TYPE_HALF2
            }
        }
        return VertexLayout(posOff, posType, normOff, normType, uvOff, uvType, colorOff, colorType)
    }

    private fun vertexTypeByteSize(type: Int, slot: Int): Int {
        return when (type) {
            TYPE_FLOAT1 -> 4
            TYPE_FLOAT2 -> 8
            TYPE_FLOAT3 -> 12
            TYPE_FLOAT4 -> 16
            TYPE_UBYTE4, TYPE_COLOR, TYPE_DEC3N, TYPE_SHORT2N, TYPE_USHORT2N -> 4
            TYPE_HALF2 -> 4
            TYPE_HALF3 -> 6
            TYPE_HALF4, TYPE_SHORT4N, TYPE_USHORT4N -> 8
            else -> when (slot) {
                0, 3 -> 12
                1, 2, 4, 5 -> 4
                6, 7, 8, 9, 10, 11, 12, 13 -> 8
                14, 15 -> 16
                else -> 4
            }
        }
    }

    private fun readComp(
        bb: ByteBuffer,
        offset: Int,
        type: Int,
        component: Int,
        signedByte: Boolean = false
    ): Float {
        if (offset < 0 || offset + 4 > bb.limit()) return 0f
        return when (type) {
            TYPE_HALF2, TYPE_HALF3, TYPE_HALF4 -> {
                val p = offset + component * 2
                if (p + 2 <= bb.limit()) ResourceDataReader.halfToFloat(bb.getShort(p).toInt()) else 0f
            }
            TYPE_SHORT2N, TYPE_SHORT4N -> {
                val p = offset + component * 2
                if (p + 2 <= bb.limit()) (bb.getShort(p).toFloat() / 32767f).coerceIn(-1f, 1f) else 0f
            }
            TYPE_USHORT2N, TYPE_USHORT4N -> {
                val p = offset + component * 2
                if (p + 2 <= bb.limit()) ((bb.getShort(p).toInt() and 0xFFFF).toFloat() / 65535f) else 0f
            }
            TYPE_DEC3N -> {
                val packed = bb.getInt(offset)
                val shift = component * 10
                var v = (packed ushr shift) and 0x3FF
                if ((v and 0x200) != 0) v = v or 0xFFFFFC00.toInt()
                v / 511f
            }
            TYPE_COLOR, TYPE_UBYTE4 -> {
                val p = offset + component
                if (p < bb.limit()) {
                    val b = bb.get(p).toInt() and 0xFF
                    if (signedByte) (b / 127.5f) - 1f else (b / 255f)
                } else 0f
            }
            else -> {
                val p = offset + component * 4
                if (p + 4 <= bb.limit()) bb.getFloat(p) else 0f
            }
        }
    }

    // --- 4x4 Column-Major Matrix Helpers (matching RAGE memory layout) ---

    private fun identityMatrix(): FloatArray = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f
    )

    private fun composeTrsMatrix(
        tx: Float, ty: Float, tz: Float,
        qx: Float, qy: Float, qz: Float, qw: Float,
        sx: Float, sy: Float, sz: Float
    ): FloatArray {
        val lenSq = qx * qx + qy * qy + qz * qz + qw * qw
        val inv = if (lenSq > 1e-8f) 1f / sqrt(lenSq) else 1f
        val x = if (lenSq > 1e-8f) qx * inv else 0f
        val y = if (lenSq > 1e-8f) qy * inv else 0f
        val z = if (lenSq > 1e-8f) qz * inv else 0f
        val w = if (lenSq > 1e-8f) qw * inv else 1f

        val xx = x * x; val yy = y * y; val zz = z * z
        val xy = x * y; val xz = x * z; val yz = y * z
        val wx = w * x; val wy = w * y; val wz = w * z

        val stx = if (tx.isFinite() && abs(tx) < 100f) tx else 0f
        val sty = if (ty.isFinite() && abs(ty) < 100f) ty else 0f
        val stz = if (tz.isFinite() && abs(tz) < 100f) tz else 0f

        return floatArrayOf(
            (1f - 2f * (yy + zz)) * sx, (2f * (xy + wz)) * sx, (2f * (xz - wy)) * sx, 0f,
            (2f * (xy - wz)) * sy, (1f - 2f * (xx + zz)) * sy, (2f * (yz + wx)) * sy, 0f,
            (2f * (xz + wy)) * sz, (2f * (yz - wx)) * sz, (1f - 2f * (xx + yy)) * sz, 0f,
            stx, sty, stz, 1f
        )
    }

    private fun mulMatrix(a: FloatArray, b: FloatArray): FloatArray {
        val r = FloatArray(16)
        for (col in 0 until 4) {
            val b0 = b[col * 4]
            val b1 = b[col * 4 + 1]
            val b2 = b[col * 4 + 2]
            val b3 = b[col * 4 + 3]
            for (row in 0 until 4) {
                r[col * 4 + row] =
                    a[row] * b0 +
                    a[4 + row] * b1 +
                    a[8 + row] * b2 +
                    a[12 + row] * b3
            }
        }
        return r
    }

    private const val TYPE_HALF2 = 1
    private const val TYPE_HALF3 = 2
    private const val TYPE_HALF4 = 3
    private const val TYPE_FLOAT1 = 4
    private const val TYPE_FLOAT2 = 5
    private const val TYPE_FLOAT3 = 6
    private const val TYPE_FLOAT4 = 7
    private const val TYPE_UBYTE4 = 8
    private const val TYPE_COLOR = 9
    private const val TYPE_DEC3N = 10
    private const val TYPE_SHORT2N = 11
    private const val TYPE_SHORT4N = 12
    private const val TYPE_USHORT2N = 13
    private const val TYPE_USHORT4N = 14

    // --- Jenkins Hash Dictionaries for GTA V Vehicle Shader Parameters & Shaders ---

    private fun hashesFor(vararg names: String): Set<UInt> {
        val set = HashSet<UInt>(names.size * 2)
        for (n in names) {
            set.add(JenkinsHash.hash(n))
            set.add(JenkinsHash.hash(n.lowercase()))
        }
        return set
    }

    private val HASH_DIFFUSE_PARAMS = hashesFor(
        "DiffuseSampler", "DiffuseSampler1", "TextureSampler", "DiffuseSampler2", "DiffuseSampler3",
        "DiffuseExtraSampler", "DiffuseExtraSampler2", "LiverySampler", "OverlaySampler",
        "BaseMap", "DiffuseMap", "TextureSampler2", "DiffuseTex", "decalSampler", "decalSampler2",
        "plateBgSampler", "EmissiveSampler", "emissiveSampler", "albedoSampler", "AlbedoMap", "ColorMap",
        "tireSampler"
    )
    private val HASH_DETAIL_PARAMS = hashesFor("DetailSampler", "detailSampler", "DetailSampler2")
    private val HASH_BUMP_PARAMS = hashesFor("BumpSampler", "NormalSampler", "BumpSampler2", "plateBgBumpSampler", "NormalMap")
    private val HASH_SPEC_PARAMS = hashesFor("SpecSampler", "SpecSampler2", "SpecSampler3", "SpecularMap")
    private val HASH_IGNORED_OVERLAY_PARAMS = hashesFor(
        "DirtSampler", "DirtBumpSampler", "EnvironmentSampler", "ReflectionSampler", "EnvSampler", "envEffTex"
    )
    private val HASH_PRIMARY_COLOR_PARAMS = hashesFor("matDiffuseColor", "matDiffuseColor1", "DiffuseColor")
    private val HASH_SECONDARY_COLOR_PARAMS = hashesFor("matDiffuseColor2", "envEffColorMod")
    private val HASH_COLOR_PARAMS = HASH_PRIMARY_COLOR_PARAMS + HASH_SECONDARY_COLOR_PARAMS +
        hashesFor("matMaterialColorScale", "EmissiveColor", "decalColor", "badgeColor")
    private val HASH_SPEC_FACTOR_PARAMS = hashesFor("specularFactor", "specularIntensityMult")
    private val HASH_SPEC_FALLOFF_PARAMS = hashesFor("specularFalloffMult")
    private val HASH_EMISSIVE_MULT_PARAMS = hashesFor("emissiveMultiplier")
    private val HASH_BUMPINESS_PARAMS = hashesFor("bumpiness", "bumpiness2")
    private val HASH_DETAIL_TILE_PARAMS = hashesFor("detailSettings", "detailTileUV", "envEffTexTileUV")
    private val HASH_MISC_PARAMS = HASH_SPEC_FACTOR_PARAMS + HASH_SPEC_FALLOFF_PARAMS +
        HASH_EMISSIVE_MULT_PARAMS + HASH_BUMPINESS_PARAMS + HASH_DETAIL_TILE_PARAMS + hashesFor(
        "reflectivePower", "dirtLevelMod", "specMapIntMask", "fresnelSelector", "hardAlphaBlend",
        "useTessellation", "WetnessMultiplier", "matDiffuseSpecularRampEnabled", "dimmerSet",
        "dimmerSet2", "specularFresnel", "tireDirtColor"
    )
    private val ALL_KNOWN_PARAM_HASHES: Set<UInt> = (
        HASH_DIFFUSE_PARAMS + HASH_DETAIL_PARAMS + HASH_BUMP_PARAMS +
            HASH_SPEC_PARAMS + HASH_IGNORED_OVERLAY_PARAMS + HASH_COLOR_PARAMS + HASH_MISC_PARAMS
        )

    private val SHADER_TYPE_MAP = HashMap<UInt, VehicleMaterialType>()
    private val SHADER_PAINT_LAYER = HashMap<UInt, Int>()
    private val SHADER_LABELS = HashMap<UInt, String>()

    init {
        fun reg(name: String, type: VehicleMaterialType, paintLayer: Int = 0) {
            for (variant in listOf(name, "$name.sps")) {
                val h = JenkinsHash.hash(variant)
                SHADER_TYPE_MAP[h] = type
                SHADER_LABELS[h] = name
                if (paintLayer > 0) SHADER_PAINT_LAYER[h] = paintLayer
            }
        }

        // Vehicle paint shaders (1/3=primary, 2=secondary, 4=wheel, 6/7=interior/trim)
        for (i in 1..10) {
            val layer = when (i) {
                1, 3 -> 1
                2 -> 2
                4 -> 4
                6, 7 -> 3
                else -> if (i % 2 == 0) 2 else 1
            }
            reg("vehicle_paint$i", VehicleMaterialType.CAR_PAINT, layer)
            reg("vehicle_paint${i}_enveff", VehicleMaterialType.CAR_PAINT, layer)
            reg("vehicle_paint${i}_enveff2", VehicleMaterialType.CAR_PAINT, layer)
            reg("vehicle_paint${i}_livery", VehicleMaterialType.CAR_PAINT, layer)
            reg("vehicle_paint${i}_livery2", VehicleMaterialType.CAR_PAINT, layer)
            reg("vehicle_paint${i}_enveff_livery", VehicleMaterialType.CAR_PAINT, layer)
            reg("vehicle_paint${i}_alpha", VehicleMaterialType.CAR_PAINT, layer)
            reg("vehicle_paint${i}_normal", VehicleMaterialType.CAR_PAINT, layer)
            reg("vehicle_paint${i}_spec", VehicleMaterialType.CAR_PAINT, layer)
            reg("vehicle_paint${i}_metallic", VehicleMaterialType.CAR_PAINT, layer)
            reg("vehicle_paint${i}_s", VehicleMaterialType.CAR_PAINT, layer)
        }
        reg("vehicle_paint_badge", VehicleMaterialType.CAR_PAINT, 1)
        reg("vehicle_paint_emissive", VehicleMaterialType.CAR_PAINT, 1)
        reg("vehicle_paint1_carbon", VehicleMaterialType.DARK_TRIM)
        reg("vehicle_paint2_carbon", VehicleMaterialType.DARK_TRIM)
        reg("vehicle_paint3_carbon", VehicleMaterialType.DARK_TRIM)
        reg("vehicle_paint1_carbon_enveff", VehicleMaterialType.DARK_TRIM)
        reg("vehicle_paint2_carbon_enveff", VehicleMaterialType.DARK_TRIM)

        // Glass & windows
        reg("vehicle_vehglass", VehicleMaterialType.GLASS)
        reg("vehicle_vehglass_inner", VehicleMaterialType.GLASS)
        reg("vehicle_vehglass_crack", VehicleMaterialType.GLASS)
        reg("vehicle_vehglass_alpha", VehicleMaterialType.GLASS)
        reg("vehicle_vehglass_enveff", VehicleMaterialType.GLASS)
        reg("vehicle_mesh_glass", VehicleMaterialType.GLASS)
        reg("vehicle_glass", VehicleMaterialType.GLASS)
        reg("vehicle_glass_inner", VehicleMaterialType.GLASS)
        reg("vehicle_glass_crack", VehicleMaterialType.GLASS)
        reg("glass", VehicleMaterialType.GLASS)
        reg("glass_pv", VehicleMaterialType.GLASS)
        reg("glass_emissive", VehicleMaterialType.GLASS)
        reg("glass_normal", VehicleMaterialType.GLASS)

        // Chrome & metallic wheels
        reg("vehicle_chrome", VehicleMaterialType.CHROME)
        reg("vehicle_chrome2", VehicleMaterialType.CHROME)
        reg("vehicle_chrome_enveff", VehicleMaterialType.CHROME)
        reg("vehicle_mesh_chrome", VehicleMaterialType.CHROME)
        reg("vehicle_generic_alloy", VehicleMaterialType.CHROME)
        reg("vehicle_rim", VehicleMaterialType.CHROME)
        reg("vehicle_rims", VehicleMaterialType.CHROME)
        reg("vehicle_alloy", VehicleMaterialType.CHROME)
        reg("vehicle_wheel", VehicleMaterialType.CHROME)
        reg("vehicle_wheels", VehicleMaterialType.CHROME)
        reg("vehicle_wheel_enveff", VehicleMaterialType.CHROME)

        // Tires & tracks
        reg("vehicle_tire", VehicleMaterialType.TIRE_RUBBER)
        reg("vehicle_tire2", VehicleMaterialType.TIRE_RUBBER)
        reg("vehicle_tire_s", VehicleMaterialType.TIRE_RUBBER)
        reg("vehicle_tire_enveff", VehicleMaterialType.TIRE_RUBBER)
        reg("vehicle_tire_livery", VehicleMaterialType.TIRE_RUBBER)
        reg("vehicle_tire_emissive", VehicleMaterialType.TIRE_RUBBER)
        reg("vehicle_tire_normal", VehicleMaterialType.TIRE_RUBBER)
        reg("vehicle_mesh_tire", VehicleMaterialType.TIRE_RUBBER)
        reg("vehicle_track", VehicleMaterialType.TIRE_RUBBER)
        reg("vehicle_track2", VehicleMaterialType.TIRE_RUBBER)
        reg("vehicle_rubber", VehicleMaterialType.TIRE_RUBBER)

        // Emissive headlights, taillights, dials
        reg("vehicle_lightsemissive", VehicleMaterialType.EMISSIVE_LIGHT)
        reg("vehicle_lightsemissive_on", VehicleMaterialType.EMISSIVE_LIGHT)
        reg("vehicle_lightsemissive_livery", VehicleMaterialType.EMISSIVE_LIGHT)
        reg("vehicle_lightsemissive_enveff", VehicleMaterialType.EMISSIVE_LIGHT)
        reg("vehicle_lightsemissive_alpha", VehicleMaterialType.EMISSIVE_LIGHT)
        reg("vehicle_lights", VehicleMaterialType.EMISSIVE_LIGHT)
        reg("vehicle_lights_on", VehicleMaterialType.EMISSIVE_LIGHT)
        reg("vehicle_lights_emissive", VehicleMaterialType.EMISSIVE_LIGHT)
        reg("vehicle_dash_emissive", VehicleMaterialType.EMISSIVE_LIGHT)
        reg("vehicle_dash_emissive_opaque", VehicleMaterialType.EMISSIVE_LIGHT)
        reg("vehicle_dash_emissive_alpha", VehicleMaterialType.EMISSIVE_LIGHT)
        reg("vehicle_emissive", VehicleMaterialType.EMISSIVE_LIGHT)
        reg("vehicle_emissive_opaque", VehicleMaterialType.EMISSIVE_LIGHT)
        reg("vehicle_emissive_alpha", VehicleMaterialType.EMISSIVE_LIGHT)
        reg("vehicle_emissive_enveff", VehicleMaterialType.EMISSIVE_LIGHT)
        reg("vehicle_emissive_livery", VehicleMaterialType.EMISSIVE_LIGHT)
        reg("vehicle_emissive_normal", VehicleMaterialType.EMISSIVE_LIGHT)
        reg("vehicle_mesh_emissive", VehicleMaterialType.EMISSIVE_LIGHT)
        reg("vehicle_blurredrotor_emissive", VehicleMaterialType.EMISSIVE_LIGHT)
        reg("emissive", VehicleMaterialType.EMISSIVE_LIGHT)
        reg("emissive_clip", VehicleMaterialType.EMISSIVE_LIGHT)

        // Interior & cloth
        reg("vehicle_interior", VehicleMaterialType.INTERIOR)
        reg("vehicle_interior2", VehicleMaterialType.INTERIOR)
        reg("vehicle_interior_s", VehicleMaterialType.INTERIOR)
        reg("vehicle_interior2_s", VehicleMaterialType.INTERIOR)
        reg("vehicle_interior_normal", VehicleMaterialType.INTERIOR)
        reg("vehicle_interior_enveff", VehicleMaterialType.INTERIOR)
        reg("vehicle_interior2_enveff", VehicleMaterialType.INTERIOR)
        reg("vehicle_interior_livery", VehicleMaterialType.INTERIOR)
        reg("vehicle_mesh_interior", VehicleMaterialType.INTERIOR)
        reg("vehicle_cloth", VehicleMaterialType.INTERIOR)
        reg("vehicle_cloth2", VehicleMaterialType.INTERIOR)
        reg("vehicle_leather", VehicleMaterialType.INTERIOR)
        reg("vehicle_leather_enveff", VehicleMaterialType.INTERIOR)
        reg("vehicle_carpet", VehicleMaterialType.INTERIOR)

        // Dark shut lines, vents, grilles, carbon, plastic
        reg("vehicle_shuts", VehicleMaterialType.DARK_TRIM)
        reg("vehicle_shuts2", VehicleMaterialType.DARK_TRIM)
        reg("vehicle_shuts_s", VehicleMaterialType.DARK_TRIM)
        reg("vehicle_shuts_enveff", VehicleMaterialType.DARK_TRIM)
        reg("vehicle_plastic", VehicleMaterialType.DARK_TRIM)
        reg("vehicle_plastic2", VehicleMaterialType.DARK_TRIM)
        reg("vehicle_plastic_s", VehicleMaterialType.DARK_TRIM)
        reg("vehicle_plastic_enveff", VehicleMaterialType.DARK_TRIM)
        reg("vehicle_carbon", VehicleMaterialType.DARK_TRIM)
        reg("vehicle_carbon2", VehicleMaterialType.DARK_TRIM)
        reg("vehicle_carbon_s", VehicleMaterialType.DARK_TRIM)
        reg("vehicle_carbon_alpha", VehicleMaterialType.DARK_TRIM)
        reg("vehicle_carbon_normal", VehicleMaterialType.DARK_TRIM)
        reg("vehicle_carbon_spec", VehicleMaterialType.DARK_TRIM)
        reg("vehicle_carbon_enveff", VehicleMaterialType.DARK_TRIM)
        reg("vehicle_generic_carbon", VehicleMaterialType.DARK_TRIM)
        reg("vehicle_mesh_carbon", VehicleMaterialType.DARK_TRIM)
        reg("vehicle_trim", VehicleMaterialType.DARK_TRIM)
        reg("vehicle_trim_enveff", VehicleMaterialType.DARK_TRIM)
        reg("vehicle_grille", VehicleMaterialType.DARK_TRIM)
        reg("vehicle_grill", VehicleMaterialType.DARK_TRIM)
        reg("vehicle_black", VehicleMaterialType.DARK_TRIM)
        reg("vehicle_matte", VehicleMaterialType.DARK_TRIM)
        reg("vehicle_dark", VehicleMaterialType.DARK_TRIM)

        // Mechanical mesh, badges, decals, plates
        reg("vehicle_mesh", VehicleMaterialType.STANDARD)
        reg("vehicle_mesh2", VehicleMaterialType.STANDARD)
        reg("vehicle_mesh3", VehicleMaterialType.STANDARD)
        reg("vehicle_mesh_s", VehicleMaterialType.STANDARD)
        reg("vehicle_mesh_normal", VehicleMaterialType.STANDARD)
        reg("vehicle_mesh_spec", VehicleMaterialType.STANDARD)
        reg("vehicle_mesh_enveff", VehicleMaterialType.STANDARD)
        reg("vehicle_mesh_enveff2", VehicleMaterialType.STANDARD)
        reg("vehicle_mesh2_enveff", VehicleMaterialType.STANDARD)
        reg("vehicle_mesh3_enveff", VehicleMaterialType.STANDARD)
        reg("vehicle_mesh_livery", VehicleMaterialType.STANDARD)
        reg("vehicle_mesh_alpha", VehicleMaterialType.STANDARD)
        reg("vehicle_badges", VehicleMaterialType.STANDARD)
        reg("vehicle_badges_enveff", VehicleMaterialType.STANDARD)
        reg("vehicle_badges_alpha", VehicleMaterialType.STANDARD)
        reg("vehicle_decal", VehicleMaterialType.STANDARD)
        reg("vehicle_decal2", VehicleMaterialType.STANDARD)
        reg("vehicle_decal_enveff", VehicleMaterialType.STANDARD)
        reg("vehicle_decal2_enveff", VehicleMaterialType.STANDARD)
        reg("vehicle_licenseplate", VehicleMaterialType.STANDARD)
        reg("vehicle_generic", VehicleMaterialType.STANDARD)
        reg("vehicle_genericmud_car", VehicleMaterialType.STANDARD)
        reg("vehicle_generic_smallspec", VehicleMaterialType.STANDARD)
        reg("vehicle_generic_detail", VehicleMaterialType.STANDARD)
        reg("vehicle_generic_detail2", VehicleMaterialType.STANDARD)
        reg("default", VehicleMaterialType.STANDARD)
        reg("normal", VehicleMaterialType.STANDARD)
        reg("normal_spec", VehicleMaterialType.STANDARD)
        reg("spec", VehicleMaterialType.STANDARD)
    }
}
