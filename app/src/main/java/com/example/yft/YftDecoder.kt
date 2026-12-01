package com.example.yft

import com.example.rpf.ResourceDataReader
import com.example.rpf.Rsc7Payload
import com.example.ytd.DecodedTextureDictionary
import com.example.ytd.YtdDecoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

/**
 * Decodes GTA V PC .yft (RSC7 FragType v162) and .ydr (RSC7 Drawable v165) vehicle models:
 * - FragType -> Drawable -> ShaderGroup + Skeleton + LODs (0..3)
 * - DrawableModel -> DrawableGeometry -> VertexBuffer + VertexDeclaration + IndexBuffer
 * - Converts GTA V Z-up coordinates to OpenGL Y-up coordinates
 * - Selects highest available LOD with automatic fallback to lower LODs
 */
object YftDecoder {

    private const val RSC7_VERSION_YFT = 162
    private const val RSC7_VERSION_YDR = 165

    fun decode(payload: Rsc7Payload, modelName: String): DecodedVehicleModel {
        val version = payload.header.version
        if (version != RSC7_VERSION_YFT && version != RSC7_VERSION_YDR && version != 0) {
            // Allow standard PC versions 162/165, and reject genuinely incompatible versions (e.g., console/IV/RDR2)
            if (version < 100 || version > 200) {
                throw YftException.UnsupportedVersion(version)
            }
        }

        val reader = ResourceDataReader(payload)
        val warnings = mutableListOf<String>()

        val drawablePtr = if (version == RSC7_VERSION_YDR) {
            ResourceDataReader.SYSTEM_BASE
        } else {
            resolveFragTypeDrawable(reader, warnings)
        }

        if (!reader.isValidPointer(drawablePtr)) {
            throw YftException.DecodeFailure("FragType does not contain a valid Drawable pointer")
        }

        return decodeDrawable(reader, drawablePtr, modelName, warnings)
    }

    private fun resolveFragTypeDrawable(
        reader: ResourceDataReader,
        warnings: MutableList<String>
    ): Long {
        // FragType: 0x00 pgBase(16), 0x10..0x2F flags & bounding sphere, 0x30 DrawablePointer
        reader.seek(ResourceDataReader.SYSTEM_BASE + 0x30)
        val primaryDrawablePtr = reader.readPointer()
        if (reader.isValidPointer(primaryDrawablePtr)) {
            return primaryDrawablePtr
        }

        // Fallback scan in FragType header area (0x20..0x60) for valid Drawable pointer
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

    private fun decodeDrawable(
        reader: ResourceDataReader,
        drawableAddress: Long,
        modelName: String,
        warnings: MutableList<String>
    ): DecodedVehicleModel {
        reader.seek(drawableAddress + 0x10)
        val shaderGroupPtr = reader.readPointer() // +0x10
        val skeletonPtr = reader.readPointer()    // +0x18

        // Read LOD model pointers (+0x50 High, +0x58 Med, +0x60 Low, +0x68 VLow)
        reader.seek(drawableAddress + 0x50)
        val lodPtrs = LongArray(4) { reader.readPointer() }

        val (materials, embeddedTxd) = if (reader.isValidPointer(shaderGroupPtr)) {
            readShaderGroup(reader, shaderGroupPtr, warnings)
        } else {
            emptyList<VehicleMaterial>() to null
        }

        val bones = if (reader.isValidPointer(skeletonPtr)) {
            readSkeleton(reader, skeletonPtr)
        } else {
            emptyList()
        }

        val availableLods = lodPtrs.indices.filter { reader.isValidPointer(lodPtrs[it]) }
        if (availableLods.isEmpty()) {
            throw YftException.DecodeFailure("No LOD models found in Drawable")
        }

        var chosenLod = -1
        var subMeshes: List<DecodedSubMesh> = emptyList()

        for (lodIdx in availableLods) {
            try {
                val decoded = readLodModelList(reader, lodPtrs[lodIdx], materials, warnings)
                if (decoded.isNotEmpty()) {
                    chosenLod = lodIdx
                    subMeshes = decoded
                    break
                }
            } catch (e: Exception) {
                warnings.add("LOD $lodIdx fallback triggered: ${e.message}")
            }
        }

        if (subMeshes.isEmpty()) {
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

        for (sm in subMeshes) {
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
            activeLod = chosenLod,
            availableLods = availableLods,
            subMeshes = subMeshes,
            materials = materials,
            embeddedTextures = embeddedTxd,
            bones = bones,
            boundsMin = floatArrayOf(minX, minY, minZ),
            boundsMax = floatArrayOf(maxX, maxY, maxZ),
            totalVertices = totalVerts,
            totalTriangles = totalTris,
            warnings = warnings
        )
    }

    private fun readShaderGroup(
        reader: ResourceDataReader,
        address: Long,
        warnings: MutableList<String>
    ): Pair<List<VehicleMaterial>, DecodedTextureDictionary?> {
        reader.seek(address + 0x08)
        val txdPtr = reader.readPointer() // +0x08
        val shadersList = reader.readResourceList64() // +0x10

        val embeddedTxd = if (reader.isValidPointer(txdPtr)) {
            runCatching { YtdDecoder.decodeAt(reader, txdPtr) }
                .onFailure { warnings.add("Embedded TXD warning: ${it.message}") }
                .getOrNull()
        } else null

        val shaderPtrs = if (shadersList.count > 0 && reader.isValidPointer(shadersList.pointer)) {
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
            materials.add(readShaderFx(reader, sPtr, i))
        }
        return materials to embeddedTxd
    }

    private fun readShaderFx(reader: ResourceDataReader, address: Long, index: Int): VehicleMaterial {
        reader.seek(address)
        val paramsPtr = reader.readPointer() // +0x00
        val nameHash = reader.readUInt()     // +0x08
        val paramCount = reader.readUByte()  // +0x0C
        reader.skip(3)                       // +0x0D renderBucket + flags
        reader.skip(4)                       // +0x10 paramDataSize + count
        val fileHash = reader.readUInt()     // +0x14

        // Read parameter hashes/pointers to find texture names (TextureDX11 or external name ref)
        var diffuseTex: String? = null
        var normalTex: String? = null
        var specTex: String? = null

        if (paramCount in 1..64 && reader.isValidPointer(paramsPtr)) {
            // Parameter entries: value pointers array [paramCount] followed by type array + hash array
            val paramValues = reader.readPointerArrayAt(paramsPtr, paramCount)
            val typesOffset = paramsPtr + paramCount * 8L
            for (p in 0 until paramCount) {
                val valPtr = paramValues.getOrNull(p) ?: 0L
                val isTexture = try {
                    reader.seek(typesOffset + p)
                    reader.readUByte() == 0
                } catch (_: Exception) {
                    false
                }
                if (isTexture && reader.isValidPointer(valPtr)) {
                    // External texture reference or TextureDX11: NamePointer is at +0x28
                    val texName = runCatching {
                        reader.seek(valPtr + 0x28)
                        val nPtr = reader.readPointer()
                        reader.readStringAt(nPtr)
                    }.getOrNull()?.takeIf { it.isNotBlank() }

                    if (texName != null) {
                        val low = texName.lowercase()
                        when {
                            low.contains("_n") || low.contains("normal") || low.contains("bump") -> {
                                if (normalTex == null) normalTex = texName
                            }
                            low.contains("_s") || low.contains("spec") -> {
                                if (specTex == null) specTex = texName
                            }
                            else -> {
                                if (diffuseTex == null) diffuseTex = texName
                            }
                        }
                    }
                }
            }
        }

        val matType = classifyMaterial(nameHash, fileHash, diffuseTex)
        val defaultColor = when (matType) {
            VehicleMaterialType.GLASS -> floatArrayOf(0.12f, 0.16f, 0.22f, 0.42f)
            VehicleMaterialType.TIRE_RUBBER -> floatArrayOf(0.10f, 0.10f, 0.11f, 1.0f)
            VehicleMaterialType.CHROME -> floatArrayOf(0.86f, 0.88f, 0.92f, 1.0f)
            VehicleMaterialType.EMISSIVE_LIGHT -> floatArrayOf(0.95f, 0.92f, 0.84f, 1.0f)
            VehicleMaterialType.INTERIOR -> floatArrayOf(0.18f, 0.19f, 0.21f, 1.0f)
            VehicleMaterialType.CAR_PAINT -> floatArrayOf(0.76f, 0.16f, 0.18f, 1.0f)
            VehicleMaterialType.STANDARD -> floatArrayOf(0.70f, 0.72f, 0.76f, 1.0f)
        }

        return VehicleMaterial(
            index = index,
            shaderName = "shader_0x${nameHash.toString(16)}",
            diffuseTextureName = diffuseTex,
            normalTextureName = normalTex,
            specularTextureName = specTex,
            materialType = matType,
            baseColorRgba = defaultColor
        )
    }

    private fun classifyMaterial(nameHash: UInt, fileHash: UInt, texName: String?): VehicleMaterialType {
        val t = texName?.lowercase().orEmpty()
        return when {
            t.contains("glass") || t.contains("window") || t.contains("windshield") -> VehicleMaterialType.GLASS
            t.contains("tire") || t.contains("tyre") || t.contains("rubber") -> VehicleMaterialType.TIRE_RUBBER
            t.contains("chrome") || t.contains("rim") || t.contains("wheel") || t.contains("exhaust") -> VehicleMaterialType.CHROME
            t.contains("light") || t.contains("lamp") || t.contains("emissive") -> VehicleMaterialType.EMISSIVE_LIGHT
            t.contains("interior") || t.contains("dash") || t.contains("seat") || t.contains("leather") -> VehicleMaterialType.INTERIOR
            t.contains("paint") || t.contains("body") || t.contains("livery") || t.contains("sign") -> VehicleMaterialType.CAR_PAINT
            else -> VehicleMaterialType.STANDARD
        }
    }

    private fun readSkeleton(reader: ResourceDataReader, address: Long): List<VehicleBone> {
        return try {
            reader.seek(address + 0x10)
            val bonesPtr = reader.readPointer() // +0x10
            reader.seek(address + 0x5E)
            val boneCount = reader.readUShort().coerceAtMost(512)
            if (!reader.isValidPointer(bonesPtr) || boneCount <= 0) return emptyList()

            val list = ArrayList<VehicleBone>(boneCount)
            for (i in 0 until boneCount) {
                val bAddr = bonesPtr + i * 64L
                reader.seek(bAddr + 0x30)
                val parentIdx = reader.readShort().toInt()
                reader.seek(bAddr + 0x38)
                val namePtr = reader.readPointer()
                val name = reader.readStringAt(namePtr).ifBlank { "bone_$i" }
                list.add(VehicleBone(name, i, parentIdx))
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun readLodModelList(
        reader: ResourceDataReader,
        lodAddress: Long,
        materials: List<VehicleMaterial>,
        warnings: MutableList<String>
    ): List<DecodedSubMesh> {
        // LOD points to DrawableModelsBlock (ResourcePointerList64 at +0x00)
        reader.seek(lodAddress)
        val modelsList = reader.readResourceList64()
        val modelPtrs = if (modelsList.count in 1..64 && reader.isValidPointer(modelsList.pointer)) {
            reader.readPointerArrayAt(modelsList.pointer, modelsList.count)
        } else {
            // Fallback: treat lodAddress directly as a single DrawableModel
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
                    val matIdx = shaderIndices.getOrElse(gIdx) { 0 }.coerceIn(0, (materials.size - 1).coerceAtLeast(0))
                    val sm = readGeometry(reader, geomPtr, "part_${mIdx}_$gIdx", matIdx)
                    if (sm != null) out.add(sm)
                } catch (e: Exception) {
                    warnings.add("Skipped geometry $mIdx/$gIdx: ${e.message}")
                }
            }
        }
        return out
    }

    private fun readGeometry(
        reader: ResourceDataReader,
        geomAddress: Long,
        name: String,
        materialIndex: Int
    ): DecodedSubMesh? {
        reader.seek(geomAddress + 0x18)
        val vbPtr = reader.readPointer() // +0x18
        reader.seek(geomAddress + 0x38)
        val ibPtr = reader.readPointer() // +0x38
        reader.seek(geomAddress + 0x58)
        val indicesCount = reader.readUInt().toInt()
        val trianglesCount = reader.readUInt().toInt()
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
        reader.skip(12) // +0x1C..+0x27
        reader.skip(8)  // +0x28
        val infoPtr = reader.readPointer()  // +0x30

        val actualVertCount = vbVertexCount.takeIf { it > 0 } ?: verticesCount
        val actualStride = vbStride.takeIf { it > 0 } ?: geomStride
        val actualDataPtr = if (reader.isValidPointer(data1Ptr)) data1Ptr else geomVertexDataPtr

        if (actualVertCount <= 0 || actualStride <= 0 || !reader.isValidPointer(actualDataPtr)) return null

        // Read VertexDeclaration
        var declFlags = 0x59u // Default Pos + Norm + TexCoord0
        var declTypes = 0L
        if (reader.isValidPointer(infoPtr)) {
            reader.seek(infoPtr)
            declFlags = reader.readUInt()
            reader.skip(4) // stride + unk + count
            declTypes = reader.readLong()
        }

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
        val interleaved = unpackVertices(rawVertices, actualVertCount, actualStride, declFlags, declTypes)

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
        types: Long
    ): FloatArray {
        val safeCount = min(vertexCount, raw.size / stride)
        val out = FloatArray(safeCount * 8) // px, py, pz, nx, ny, nz, u, v
        val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)

        // Compute attribute offsets inside vertex stride from RAGE VertexDeclaration flags & types
        val layout = resolveVertexLayout(stride, flags, types)

        for (i in 0 until safeCount) {
            val base = i * stride
            val d = i * 8

            // Position (convert GTA V Z-up -> OpenGL Y-up: x, z, -y)
            val px = readComp(bb, base + layout.posOffset, layout.posType, 0)
            val py = readComp(bb, base + layout.posOffset, layout.posType, 1)
            val pz = readComp(bb, base + layout.posOffset, layout.posType, 2)
            out[d] = px
            out[d + 1] = pz
            out[d + 2] = -py

            // Normal (convert Z-up -> Y-up)
            if (layout.normOffset >= 0 && base + layout.normOffset + 4 <= raw.size) {
                val nx = readComp(bb, base + layout.normOffset, layout.normType, 0)
                val ny = readComp(bb, base + layout.normOffset, layout.normType, 1)
                val nz = readComp(bb, base + layout.normOffset, layout.normType, 2)
                val len = kotlin.math.sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-5f)
                out[d + 3] = nx / len
                out[d + 4] = nz / len
                out[d + 5] = -(ny / len)
            } else {
                out[d + 3] = 0f; out[d + 4] = 1f; out[d + 5] = 0f
            }

            // TexCoord0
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

        for (slot in 0..14) {
            if (((flags shr slot) and 1u) == 0u) continue
            val t = ((types ushr (slot * 4)) and 0xFL).toInt()
            val elemSize = vertexTypeByteSize(t, slot)
            when (slot) {
                0 -> { posOff = offset; posType = if (t == 0) TYPE_FLOAT3 else t }
                3 -> { normOff = offset; normType = if (t == 0) TYPE_FLOAT3 else t }
                6 -> { uvOff = offset; uvType = if (t == 0) TYPE_FLOAT2 else t }
            }
            offset += elemSize
        }

        // If declaration didn't match stride cleanly, apply standard PC vehicle layout heuristics
        if (offset != stride && stride >= 24) {
            posOff = 0; posType = TYPE_FLOAT3
            if (stride >= 36) {
                // Standard GTA V vehicle PNCT (Pos12 + Norm12 + Color4 + UV8 = 36) or PBBWNCT
                if (stride >= 44 && ((flags and 0x6u) != 0u)) {
                    // Skinned: Pos(12) + BlendW(4) + BlendI(4) + Norm(12) + Color(4) + UV(8)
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
                14 -> 16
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

    private const val TYPE_HALF2 = 1
    private const val TYPE_HALF4 = 3
    private const val TYPE_FLOAT1 = 4
    private const val TYPE_FLOAT2 = 5
    private const val TYPE_FLOAT3 = 6
    private const val TYPE_FLOAT4 = 7
    private const val TYPE_UBYTE4 = 8
    private const val TYPE_COLOR = 9
    private const val TYPE_DEC3N = 10
}
