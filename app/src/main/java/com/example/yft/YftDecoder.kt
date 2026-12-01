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
            warnings = warnings
        )

        val allMaterials = primary.materials.toMutableList()
        var mergedEmbeddedTxd = primary.embeddedTxd
        val allSubMeshes = primary.subMeshes.toMutableList()
        var childCount = 0

        // 2. Decode FragType PhysicsLOD1 Children (UndamagedEntity: doors, hood, trunk, wheels, bumpers, lights, glass)
        if (!isDrawableOnly) {
            childCount = decodeFragChildren(
                reader = reader,
                bones = primary.bones,
                baseMaterials = primary.materials,
                allMaterials = allMaterials,
                allSubMeshes = allSubMeshes,
                txdAccumulator = { extraTxd ->
                    mergedEmbeddedTxd = mergeOptionalTxd(mergedEmbeddedTxd, extraTxd)
                },
                warnings = warnings
            )
        }

        // 3. If _hi.yft had 0 FragTypeChildren (Rockstar split _hi.yft), supplement missing child parts from base .yft
        if (!isDrawableOnly && childCount == 0 && fallbackBasePayload != null) {
            runCatching {
                val baseReader = ResourceDataReader(fallbackBasePayload)
                val baseDrawablePtr = resolveFragTypeDrawable(baseReader, mutableListOf())
                if (baseReader.isValidPointer(baseDrawablePtr)) {
                    val baseDrawableInfo = decodeDrawableMetadataOnly(baseReader, baseDrawablePtr)
                    val baseChildren = decodeFragChildren(
                        reader = baseReader,
                        bones = if (primary.bones.isNotEmpty()) primary.bones else baseDrawableInfo.first,
                        baseMaterials = if (allMaterials.isNotEmpty()) allMaterials else baseDrawableInfo.second,
                        allMaterials = allMaterials,
                        allSubMeshes = allSubMeshes,
                        txdAccumulator = { extraTxd ->
                            mergedEmbeddedTxd = mergeOptionalTxd(mergedEmbeddedTxd, extraTxd)
                        },
                        warnings = warnings
                    )
                    if (baseChildren > 0) {
                        childCount += baseChildren
                        mergedEmbeddedTxd = mergeOptionalTxd(mergedEmbeddedTxd, baseDrawableInfo.third)
                        warnings.add("Supplemented $baseChildren fragment parts from base .yft")
                    }
                }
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

        for (sm in allSubMeshes) {
            totalVerts += sm.vertexCount
            totalTris += sm.triangleCount
            val v = sm.interleavedVertices
            var i = 0
            while (i + 2 < v.size) {
                val x = v[i]
                val y = v[i + 1]
                val z = v[i + 2]
                minX = min(minX, x); minY = min(minY, y); minZ = min(minZ, z)
                maxX = max(maxX, x); maxY = max(maxY, y); maxZ = max(maxZ, z)
                i += 8
            }
        }

        if (!minX.isFinite()) {
            minX = -1f; minY = 0f; minZ = -2f; maxX = 1f; maxY = 1.5f; maxZ = 2f
        }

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
            fragmentChildCount = childCount
        )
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
            val lod0 = reader.readPointer()
            (sg == 0L || reader.isValidPointer(sg)) && reader.isValidPointer(lod0)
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
        boneTransformZUp: FloatArray?,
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
        val effectiveMatOffset = if (ownMaterials.isNotEmpty()) materialIndexOffset else 0

        val bones = if (reader.isValidPointer(skeletonPtr)) {
            readSkeleton(reader, skeletonPtr)
        } else {
            emptyList()
        }

        val availableLods = lodPtrs.indices.filter { reader.isValidPointer(lodPtrs[it]) }
        if (availableLods.isEmpty()) {
            return DrawableDecodeBundle(-1, emptyList(), emptyList(), ownMaterials, embeddedTxd, bones)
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

        return DrawableDecodeBundle(chosenLod, availableLods, subMeshes, ownMaterials, embeddedTxd, bones)
    }

    private fun decodeFragChildren(
        reader: ResourceDataReader,
        bones: List<VehicleBone>,
        baseMaterials: List<VehicleMaterial>,
        allMaterials: MutableList<VehicleMaterial>,
        allSubMeshes: MutableList<DecodedSubMesh>,
        txdAccumulator: (DecodedTextureDictionary?) -> Unit,
        warnings: MutableList<String>
    ): Int {
        return try {
            reader.seek(ResourceDataReader.SYSTEM_BASE + 0xF0)
            val physicsLodGroupPtr = reader.readPointer()
            if (!reader.isValidPointer(physicsLodGroupPtr)) return 0

            reader.seek(physicsLodGroupPtr + 0x10)
            val physicsLod1Ptr = reader.readPointer()
            if (!reader.isValidPointer(physicsLod1Ptr)) return 0

            reader.seek(physicsLod1Ptr + 0xC8)
            val groupsPtr = reader.readPointer()
            val childrenPtr = reader.readPointer() // +0xD0

            reader.seek(physicsLod1Ptr + 0x114)
            val childrenCount = reader.readUByte()
            reader.readUByte() // childrenCount2
            val groupsCount = reader.readUByte()

            if (childrenCount <= 0 || !reader.isValidPointer(childrenPtr)) return 0

            // Read FragTypeGroup names (+0x00 inline ASCII up to 40 bytes)
            val groupNames = if (groupsCount in 1..255 && reader.isValidPointer(groupsPtr)) {
                val gPtrs = reader.readPointerArrayAt(groupsPtr, groupsCount)
                gPtrs.map { gp ->
                    if (reader.isValidPointer(gp)) readInlineAscii(reader, gp, 40) else ""
                }
            } else emptyList()

            val childPtrs = reader.readPointerArrayAt(childrenPtr, childrenCount)
            var loadedParts = 0

            for ((cIdx, childPtr) in childPtrs.withIndex()) {
                if (!reader.isValidPointer(childPtr)) continue
                try {
                    reader.seek(childPtr + 0x18)
                    val groupIndex = reader.readUShort()
                    val boneIndex = reader.readUShort()

                    reader.seek(childPtr + 0xA0)
                    val undamagedPtr = reader.readPointer()
                    if (!reader.isValidPointer(undamagedPtr)) continue

                    val groupName = groupNames.getOrNull(groupIndex).orEmpty()
                    val drawableName = runCatching {
                        reader.seek(undamagedPtr + 0xE8)
                        val nPtr = reader.readPointer()
                        reader.readStringAt(nPtr)
                    }.getOrDefault("")

                    val targetName = groupName.ifBlank { drawableName }.ifBlank { "child_$cIdx" }
                    val boneMatrix = resolveChildBoneMatrix(bones, targetName, boneIndex)

                    val matOffset = allMaterials.size
                    val childBundle = decodeDrawableParts(
                        reader = reader,
                        drawableAddress = undamagedPtr,
                        partPrefix = targetName,
                        fallbackMaterials = baseMaterials,
                        boneTransformZUp = boneMatrix,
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
                        allSubMeshes.addAll(childBundle.subMeshes)
                        loadedParts++
                    }
                } catch (e: Exception) {
                    warnings.add("Skipped frag child #$cIdx: ${e.message}")
                }
            }
            loadedParts
        } catch (e: Exception) {
            warnings.add("FragPhysicsLOD warning: ${e.message}")
            0
        }
    }

    private fun readInlineAscii(reader: ResourceDataReader, address: Long, maxLen: Int): String {
        val raw = reader.readBytesAt(address, maxLen)
        val end = raw.indexOf(0.toByte()).let { if (it < 0) raw.size else it }
        if (end <= 0) return ""
        for (i in 0 until end) {
            val b = raw[i].toInt() and 0xFF
            if (b < 0x20 || b > 0x7E) return ""
        }
        return String(raw, 0, end, Charsets.US_ASCII).trim()
    }

    private fun resolveChildBoneMatrix(
        bones: List<VehicleBone>,
        partName: String,
        boneIndex: Int
    ): FloatArray? {
        if (bones.isEmpty()) return null
        val cleanName = partName.lowercase().substringBeforeLast("_col")
        val byName = if (cleanName.isNotBlank()) {
            bones.firstOrNull { it.name.equals(cleanName, ignoreCase = true) }
        } else null
        if (byName != null) return byName.worldMatrixZUp

        if (boneIndex in bones.indices) {
            return bones[boneIndex].worldMatrixZUp
        }
        val byId = bones.firstOrNull { it.boneId == boneIndex }
        return byId?.worldMatrixZUp
    }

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
        val paramsPtr = reader.readPointer() // +0x00
        val nameHash = reader.readUInt()     // +0x08
        val paramCount = reader.readUByte()  // +0x0C
        val drawBucket = reader.readUByte()  // +0x0D
        reader.skip(2)                       // +0x0E flags
        reader.skip(4)                       // +0x10 paramSize + paramDataCount
        val fileHash = reader.readUInt()     // +0x14

        var primaryDiffuseTex: String? = null
        var detailTex: String? = null
        var fallbackTex: String? = null
        var normalTex: String? = null
        var specTex: String? = null
        var shaderDiffuseTint: FloatArray? = null
        val inlineDecoded = mutableListOf<DecodedTexture>()

        if (paramCount in 1..64 && reader.isValidPointer(paramsPtr)) {
            val hashesBase = paramsPtr + paramCount * 16L
            val paramHashes = runCatching {
                reader.readUIntArrayAt(hashesBase, paramCount)
            }.getOrElse { UIntArray(0) }

            for (p in 0 until paramCount) {
                val entryOffset = paramsPtr + p * 16L
                val (dataType, valPtr) = runCatching {
                    reader.seek(entryOffset)
                    val dt = reader.readUByte()
                    reader.skip(7)
                    val ptr = reader.readPointer()
                    dt to ptr
                }.getOrElse { continue }

                val pHash = paramHashes.getOrNull(p) ?: 0u

                if (dataType == 0 && reader.isValidPointer(valPtr)) {
                    val texName = runCatching {
                        reader.seek(valPtr + 0x28)
                        val nPtr = reader.readPointer()
                        reader.readStringAt(nPtr)
                    }.getOrNull()?.takeIf { it.isNotBlank() }

                    // Attempt inline TextureDX11 decode if this texture carries its own pixel data
                    val inlineTex = YtdDecoder.tryReadTextureDx11(reader, valPtr)
                    if (inlineTex != null) {
                        inlineDecoded.add(inlineTex)
                    }

                    val resolvedName = texName ?: inlineTex?.name
                    if (resolvedName != null) {
                        val low = resolvedName.lowercase()
                        when (pHash) {
                            in HASH_DIFFUSE_PARAMS -> {
                                if (primaryDiffuseTex == null) primaryDiffuseTex = resolvedName
                            }
                            in HASH_DETAIL_PARAMS -> {
                                if (detailTex == null) detailTex = resolvedName
                            }
                            in HASH_BUMP_PARAMS -> {
                                if (normalTex == null) normalTex = resolvedName
                            }
                            in HASH_SPEC_PARAMS -> {
                                if (specTex == null) specTex = resolvedName
                            }
                            in HASH_IGNORED_OVERLAY_PARAMS -> Unit // Skip DirtSampler & EnvSampler for albedo
                            else -> when {
                                low.contains("dirt") || low.contains("mud") || low.contains("env") || low.contains("reflect") -> Unit
                                low.contains("_n") || low.endsWith("n") && low.contains("bump") || low.contains("normal") || low.contains("bump") -> {
                                    if (normalTex == null) normalTex = resolvedName
                                }
                                low.contains("_s") || low.contains("spec") -> {
                                    if (specTex == null) specTex = resolvedName
                                }
                                low.contains("detail") || low.contains("generic_detail") -> {
                                    if (detailTex == null) detailTex = resolvedName
                                }
                                else -> {
                                    if (fallbackTex == null) fallbackTex = resolvedName
                                }
                            }
                        }
                    }
                } else if (dataType == 1 && reader.isValidPointer(valPtr)) {
                    // Vector4 shader parameter (e.g. matDiffuseColor, DiffuseColor, envEffColorMod)
                    if (pHash in HASH_COLOR_PARAMS && shaderDiffuseTint == null) {
                        val rgba = runCatching {
                            reader.seek(valPtr)
                            floatArrayOf(reader.readFloat(), reader.readFloat(), reader.readFloat(), reader.readFloat())
                        }.getOrNull()
                        if (rgba != null && rgba.all { it.isFinite() && it in 0f..4f }) {
                            shaderDiffuseTint = floatArrayOf(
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

        val finalDiffuseTex = primaryDiffuseTex ?: fallbackTex ?: detailTex
        val (matType, paintLayer) = classifyMaterial(nameHash, fileHash, drawBucket, finalDiffuseTex)

        val defaultColor = when (matType) {
            VehicleMaterialType.GLASS -> floatArrayOf(0.11f, 0.15f, 0.21f, 0.44f)
            VehicleMaterialType.TIRE_RUBBER -> floatArrayOf(0.11f, 0.11f, 0.12f, 1.0f)
            VehicleMaterialType.CHROME -> floatArrayOf(0.86f, 0.88f, 0.92f, 1.0f)
            VehicleMaterialType.EMISSIVE_LIGHT -> floatArrayOf(0.96f, 0.93f, 0.84f, 1.0f)
            VehicleMaterialType.INTERIOR -> floatArrayOf(0.20f, 0.21f, 0.23f, 1.0f)
            VehicleMaterialType.DARK_TRIM -> floatArrayOf(0.13f, 0.14f, 0.16f, 1.0f)
            VehicleMaterialType.CAR_PAINT -> when (paintLayer) {
                2 -> floatArrayOf(0.16f, 0.18f, 0.22f, 1.0f) // Dark metallic secondary/trim
                3 -> floatArrayOf(0.76f, 0.56f, 0.22f, 1.0f) // Accent / caliper
                else -> floatArrayOf(0.74f, 0.14f, 0.17f, 1.0f) // Rich factory showroom metallic
            }
            VehicleMaterialType.STANDARD -> floatArrayOf(0.78f, 0.80f, 0.83f, 1.0f)
        }

        val isAlpha = (matType == VehicleMaterialType.GLASS) || (drawBucket == 1) || (drawBucket == 3)

        return VehicleMaterial(
            index = index,
            shaderName = resolveKnownShaderLabel(nameHash, fileHash),
            diffuseTextureName = finalDiffuseTex,
            normalTextureName = normalTex,
            specularTextureName = specTex,
            materialType = matType,
            baseColorRgba = defaultColor,
            paintLayer = paintLayer,
            shaderDiffuseTint = shaderDiffuseTint,
            isAlphaBlend = isAlpha
        ) to inlineDecoded
    }

    private fun resolveKnownShaderLabel(nameHash: UInt, fileHash: UInt): String {
        return SHADER_LABELS[nameHash] ?: SHADER_LABELS[fileHash] ?: "shader_0x${nameHash.toString(16)}"
    }

    private fun classifyMaterial(
        nameHash: UInt,
        fileHash: UInt,
        drawBucket: Int,
        texName: String?
    ): Pair<VehicleMaterialType, Int> {
        val byHash = SHADER_TYPE_MAP[nameHash] ?: SHADER_TYPE_MAP[fileHash]
        val paintLayer = SHADER_PAINT_LAYER[nameHash] ?: SHADER_PAINT_LAYER[fileHash] ?: 0
        if (byHash != null) {
            return byHash to paintLayer
        }

        val t = texName?.lowercase().orEmpty()
        return when {
            t.contains("glass") || t.contains("window") || t.contains("windshield") || drawBucket == 3 ->
                VehicleMaterialType.GLASS to 0
            t.contains("tire") || t.contains("tyre") || t.contains("rubber") || t.contains("tread") ->
                VehicleMaterialType.TIRE_RUBBER to 0
            t.contains("chrome") || t.contains("alloy") || t.contains("rim") || t.contains("exhaust") || t.contains("disc") ->
                VehicleMaterialType.CHROME to 0
            t.contains("light") || t.contains("lamp") || t.contains("emissive") || t.contains("headlight") || t.contains("taillight") ->
                VehicleMaterialType.EMISSIVE_LIGHT to 0
            t.contains("interior") || t.contains("dash") || t.contains("seat") || t.contains("leather") || t.contains("stitch") || t.contains("carpet") ->
                VehicleMaterialType.INTERIOR to 0
            t.contains("shut") || t.contains("grill") || t.contains("trim") || t.contains("chassis") || t.contains("underbody") ->
                VehicleMaterialType.DARK_TRIM to 0
            t.contains("paint") || t.contains("body") || t.contains("livery") || t.contains("sign") || t.contains("detail2") ->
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

            val localMatrices = Array(boneCount) { identityMatrix() }
            val parentIndices = IntArray(boneCount) { -1 }
            val boneIds = IntArray(boneCount)
            val names = Array(boneCount) { "" }

            for (i in 0 until boneCount) {
                val bAddr = bonesPtr + i * 64L
                reader.seek(bAddr)
                val qx = reader.readFloat()
                val qy = reader.readFloat()
                val qz = reader.readFloat()
                val qw = reader.readFloat()

                val tx = reader.readFloat()
                val ty = reader.readFloat()
                val tz = reader.readFloat()
                reader.readFloat() // tw

                val sx = reader.readFloat().let { if (it == 0f || !it.isFinite()) 1f else it }
                val sy = reader.readFloat().let { if (it == 0f || !it.isFinite()) 1f else it }
                val sz = reader.readFloat().let { if (it == 0f || !it.isFinite()) 1f else it }
                reader.readFloat() // sw

                reader.readShort() // nextSibling
                val pIdx = reader.readShort().toInt()
                reader.readUShort() // flags
                val bId = reader.readUShort()
                val namePtr = reader.readPointer()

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
                VehicleBone(
                    name = names[i],
                    index = i,
                    parentIndex = parentIndices[i],
                    boneId = boneIds[i],
                    worldMatrixZUp = computed
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun readLodModelList(
        reader: ResourceDataReader,
        lodAddress: Long,
        partPrefix: String,
        materialsCount: Int,
        materialIndexOffset: Int,
        transformZUp: FloatArray?,
        warnings: MutableList<String>
    ): List<DecodedSubMesh> {
        reader.seek(lodAddress)
        val modelsList = reader.readResourceList64()
        val modelPtrs = if (modelsList.count in 1..64 && reader.isValidPointer(modelsList.pointer)) {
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

            if (geometriesList.count <= 0 || geometriesList.count > 256 || !reader.isValidPointer(geometriesList.pointer)) {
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
                if (!reader.isValidPointer(geomPtr)) continue
                try {
                    val localMatIdx = shaderIndices.getOrElse(gIdx) { 0 }
                        .coerceIn(0, (materialsCount - 1).coerceAtLeast(0))
                    val matIdx = materialIndexOffset + localMatIdx
                    val sm = readGeometry(
                        reader = reader,
                        geomAddress = geomPtr,
                        name = "${partPrefix}_${mIdx}_$gIdx",
                        materialIndex = matIdx,
                        transformZUp = transformZUp
                    )
                    if (sm != null) out.add(sm)
                } catch (e: Exception) {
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
        val vbPtr = reader.readPointer() // +0x18
        reader.seek(geomAddress + 0x38)
        val ibPtr = reader.readPointer() // +0x38
        reader.seek(geomAddress + 0x58)
        val indicesCount = reader.readUInt().toInt()
        reader.readUInt() // trianglesCount
        val verticesCount = reader.readUShort()
        reader.skip(14) // +0x62..+0x6F
        val geomStride = reader.readUShort()
        reader.skip(6)
        val geomVertexDataPtr = reader.readPointer()

        if (!reader.isValidPointer(vbPtr) || !reader.isValidPointer(ibPtr)) return null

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

        // Read IndexBuffer
        reader.seek(ibPtr + 0x08)
        val ibCount = reader.readUInt().toInt()
        reader.skip(4)
        val ibDataPtr = reader.readPointer() // +0x10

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
        val out = FloatArray(safeCount * 8) // px, py, pz, nx, ny, nz, u, v
        val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        val layout = resolveVertexLayout(stride, flags, types)
        val m = transformZUp

        for (i in 0 until safeCount) {
            val base = i * stride
            val d = i * 8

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
                var nx = readComp(bb, base + layout.normOffset, layout.normType, 0)
                var ny = readComp(bb, base + layout.normOffset, layout.normType, 1)
                var nz = readComp(bb, base + layout.normOffset, layout.normType, 2)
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
        }
        return out
    }

    private data class VertexLayout(
        val posOffset: Int,
        val posType: Int,
        val normOffset: Int,
        val normType: Int,
        val uvOffset: Int,
        val uvType: Int
    )

    private fun resolveVertexLayout(stride: Int, flags: UInt, types: Long): VertexLayout {
        var offset = 0
        var posOff = 0
        var posType = TYPE_FLOAT3
        var normOff = -1
        var normType = TYPE_FLOAT3
        var uvOff = -1
        var uvType = TYPE_FLOAT2
        var uv1Off = -1
        var uv1Type = TYPE_FLOAT2

        for (slot in 0..15) {
            if (((flags shr slot) and 1u) == 0u) continue
            val t = ((types ushr (slot * 4)) and 0xFL).toInt()
            val elemSize = vertexTypeByteSize(t, slot)
            when (slot) {
                0 -> { posOff = offset; posType = if (t == 0) TYPE_FLOAT3 else t }
                3 -> { normOff = offset; normType = if (t == 0) TYPE_FLOAT3 else t }
                6 -> { uvOff = offset; uvType = if (t == 0) TYPE_FLOAT2 else t }
                7 -> { uv1Off = offset; uv1Type = if (t == 0) TYPE_FLOAT2 else t }
            }
            offset += elemSize
        }

        if (uvOff < 0 && uv1Off >= 0) {
            uvOff = uv1Off
            uvType = uv1Type
        }

        // Fallback heuristics if declaration doesn't match stride
        if (offset != stride && stride >= 24) {
            posOff = 0; posType = TYPE_FLOAT3
            if (stride >= 36) {
                if (stride >= 44 && ((flags and 0x6u) != 0u)) {
                    normOff = 20; normType = TYPE_FLOAT3
                    uvOff = 36; uvType = TYPE_FLOAT2
                } else {
                    normOff = 12; normType = TYPE_FLOAT3
                    uvOff = 28; uvType = TYPE_FLOAT2
                }
            } else if (stride == 32) {
                normOff = 12; normType = TYPE_FLOAT3
                uvOff = 24; uvType = TYPE_FLOAT2
            } else if (stride == 24) {
                normOff = 12; normType = TYPE_HALF4
                uvOff = 20; uvType = TYPE_HALF2
            }
        }
        return VertexLayout(posOff, posType, normOff, normType, uvOff, uvType)
    }

    private fun vertexTypeByteSize(type: Int, slot: Int): Int {
        return when (type) {
            TYPE_FLOAT1 -> 4
            TYPE_FLOAT2 -> 8
            TYPE_FLOAT3 -> 12
            TYPE_FLOAT4 -> 16
            TYPE_UBYTE4, TYPE_COLOR, TYPE_DEC3N -> 4
            TYPE_HALF2 -> 4
            TYPE_HALF4 -> 8
            else -> when (slot) {
                0, 3 -> 12
                1, 2, 4, 5 -> 4
                6, 7, 8, 9, 10, 11, 12, 13 -> 8
                14, 15 -> 16
                else -> 4
            }
        }
    }

    private fun readComp(bb: ByteBuffer, offset: Int, type: Int, component: Int): Float {
        if (offset < 0 || offset + 4 > bb.limit()) return 0f
        return when (type) {
            TYPE_HALF2, TYPE_HALF4 -> {
                val p = offset + component * 2
                if (p + 2 <= bb.limit()) ResourceDataReader.halfToFloat(bb.getShort(p).toInt()) else 0f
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
                if (p < bb.limit()) ((bb.get(p).toInt() and 0xFF) / 127.5f) - 1f else 0f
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
    private const val TYPE_HALF4 = 3
    private const val TYPE_FLOAT1 = 4
    private const val TYPE_FLOAT2 = 5
    private const val TYPE_FLOAT3 = 6
    private const val TYPE_FLOAT4 = 7
    private const val TYPE_UBYTE4 = 8
    private const val TYPE_COLOR = 9
    private const val TYPE_DEC3N = 10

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
        "DiffuseSampler", "TextureSampler", "DiffuseSampler2",
        "DiffuseExtraSampler", "LiverySampler", "OverlaySampler", "BaseMap"
    )
    private val HASH_DETAIL_PARAMS = hashesFor("DetailSampler", "detailSampler")
    private val HASH_BUMP_PARAMS = hashesFor("BumpSampler", "NormalSampler", "BumpSampler2")
    private val HASH_SPEC_PARAMS = hashesFor("SpecSampler", "SpecSampler2")
    private val HASH_IGNORED_OVERLAY_PARAMS = hashesFor(
        "DirtSampler", "EnvironmentSampler", "ReflectionSampler", "EnvSampler"
    )
    private val HASH_COLOR_PARAMS = hashesFor(
        "matDiffuseColor", "DiffuseColor", "matMaterialColorScale", "envEffColorMod"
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

        // Vehicle paint shaders (primary, secondary, trim, etc.)
        reg("vehicle_paint1", VehicleMaterialType.CAR_PAINT, 1)
        reg("vehicle_paint1_enveff", VehicleMaterialType.CAR_PAINT, 1)
        reg("vehicle_paint2", VehicleMaterialType.CAR_PAINT, 2)
        reg("vehicle_paint2_enveff", VehicleMaterialType.CAR_PAINT, 2)
        for (i in 3..9) {
            val layer = if (i % 2 == 0) 2 else 1
            reg("vehicle_paint$i", VehicleMaterialType.CAR_PAINT, layer)
            reg("vehicle_paint${i}_enveff", VehicleMaterialType.CAR_PAINT, layer)
        }
        reg("vehicle_paint_badge", VehicleMaterialType.CAR_PAINT, 1)

        // Glass & windows
        reg("vehicle_vehglass", VehicleMaterialType.GLASS)
        reg("vehicle_vehglass_inner", VehicleMaterialType.GLASS)
        reg("vehicle_vehglass_crack", VehicleMaterialType.GLASS)
        reg("vehicle_glass", VehicleMaterialType.GLASS)
        reg("glass", VehicleMaterialType.GLASS)
        reg("glass_pv", VehicleMaterialType.GLASS)

        // Chrome & metallic wheels
        reg("vehicle_chrome", VehicleMaterialType.CHROME)
        reg("vehicle_chrome2", VehicleMaterialType.CHROME)
        reg("vehicle_mesh_chrome", VehicleMaterialType.CHROME)

        // Tires & tracks
        reg("vehicle_tire", VehicleMaterialType.TIRE_RUBBER)
        reg("vehicle_tire_emissive", VehicleMaterialType.TIRE_RUBBER)
        reg("vehicle_track", VehicleMaterialType.TIRE_RUBBER)
        reg("vehicle_track2", VehicleMaterialType.TIRE_RUBBER)

        // Emissive headlights, taillights, dials
        reg("vehicle_lightsemissive", VehicleMaterialType.EMISSIVE_LIGHT)
        reg("vehicle_lights", VehicleMaterialType.EMISSIVE_LIGHT)
        reg("vehicle_dash_emissive", VehicleMaterialType.EMISSIVE_LIGHT)
        reg("vehicle_dash_emissive_opaque", VehicleMaterialType.EMISSIVE_LIGHT)
        reg("vehicle_emissive_opaque", VehicleMaterialType.EMISSIVE_LIGHT)
        reg("vehicle_emissive_alpha", VehicleMaterialType.EMISSIVE_LIGHT)
        reg("vehicle_blurredrotor_emissive", VehicleMaterialType.EMISSIVE_LIGHT)

        // Interior & cloth
        reg("vehicle_interior", VehicleMaterialType.INTERIOR)
        reg("vehicle_interior2", VehicleMaterialType.INTERIOR)
        reg("vehicle_cloth", VehicleMaterialType.INTERIOR)
        reg("vehicle_cloth2", VehicleMaterialType.INTERIOR)

        // Dark shut lines, vents, grilles, badges, decals, mesh
        reg("vehicle_shuts", VehicleMaterialType.DARK_TRIM)
        reg("vehicle_mesh", VehicleMaterialType.STANDARD)
        reg("vehicle_mesh_enveff", VehicleMaterialType.STANDARD)
        reg("vehicle_mesh2_enveff", VehicleMaterialType.STANDARD)
        reg("vehicle_mesh_alpha", VehicleMaterialType.STANDARD)
        reg("vehicle_badges", VehicleMaterialType.STANDARD)
        reg("vehicle_decal", VehicleMaterialType.STANDARD)
        reg("vehicle_decal2", VehicleMaterialType.STANDARD)
        reg("vehicle_licenseplate", VehicleMaterialType.STANDARD)
        reg("vehicle_generic", VehicleMaterialType.STANDARD)
    }
}
