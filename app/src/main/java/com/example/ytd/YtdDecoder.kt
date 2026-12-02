package com.example.ytd

import com.example.rpf.JenkinsHash
import com.example.rpf.ResourceDataReader
import com.example.rpf.Rsc7Payload

/**
 * Decodes GTA V PC .ytd (RSC7 TextureDictionary) and embedded ShaderGroup TextureDictionaries.
 */
object YtdDecoder {

    private const val MAX_TEXTURE_DIM = 1024

    fun decode(payload: Rsc7Payload): DecodedTextureDictionary {
        val reader = ResourceDataReader(payload)
        return decodeAt(reader, ResourceDataReader.SYSTEM_BASE)
    }

    fun decodeAt(reader: ResourceDataReader, dictAddress: Long): DecodedTextureDictionary {
        if (!reader.isValidPointer(dictAddress)) {
            throw YtdException.DecodeFailure("Invalid TextureDictionary pointer 0x${dictAddress.toString(16)}")
        }

        reader.seek(dictAddress)
        // pgBase: vft (8) + blockMap (8) + parentPtr (8) + usageCount (4) + pad (4) = 32 bytes (0x20)
        reader.skip(32)
        val hashesList = reader.readResourceList64()
        val texturesList = reader.readResourceList64()

        val hashes = if (hashesList.count > 0 && reader.isValidPointer(hashesList.pointer)) {
            reader.readUIntArrayAt(hashesList.pointer, hashesList.count)
        } else {
            UIntArray(0)
        }

        val texPtrs = if (texturesList.count > 0 && reader.isValidPointer(texturesList.pointer)) {
            reader.readPointerArrayAt(texturesList.pointer, texturesList.count)
        } else {
            LongArray(0)
        }

        val byName = LinkedHashMap<String, DecodedTexture>()
        val byHash = LinkedHashMap<UInt, DecodedTexture>()
        val warnings = mutableListOf<String>()

        for (i in texPtrs.indices) {
            val ptr = texPtrs[i]
            if (!reader.isValidPointer(ptr)) continue
            try {
                val tex = readTextureDx11(reader, ptr, hashes.getOrNull(i))
                val key = DecodedTextureDictionary.normalizeKey(tex.name)
                if (key.isNotEmpty()) {
                    byName[key] = tex
                    byHash[JenkinsHash.hash(key)] = tex
                }
                byHash[tex.nameHash] = tex
                hashes.getOrNull(i)?.let { h -> byHash[h] = tex }
            } catch (e: Exception) {
                warnings.add(e.message ?: "Skipped malformed texture #$i")
            }
        }

        return DecodedTextureDictionary(byName, byHash, warnings)
    }

    fun tryReadTextureDx11(reader: ResourceDataReader, address: Long): DecodedTexture? {
        return runCatching { readTextureDx11(reader, address, null) }.getOrNull()
    }

    private fun readTextureDx11(
        reader: ResourceDataReader,
        address: Long,
        fallbackHash: UInt?
    ): DecodedTexture {
        reader.seek(address)
        // Base grcTexture (40 bytes) -> NamePointer at +0x28
        reader.skip(0x28)
        val namePtr = reader.readPointer()
        // +0x30..+0x4F = 32 bytes
        reader.skip(0x20)
        // +0x50
        val width = reader.readUShort()
        val height = reader.readUShort()
        val depth = reader.readUShort()
        val stride = reader.readUShort()
        val rawFormat = reader.readUInt()
        val format = RageTextureFormat.fromCode(rawFormat, width, stride)
        reader.skip(1) // Unknown_5Ch
        val levels = reader.readUByte().coerceAtLeast(1)
        reader.skip(18) // +0x5E..+0x6F
        val dataPointer = reader.readPointer() // +0x70

        val name = reader.readStringAt(namePtr).ifBlank { "texture_${address.toString(16)}" }
        val cleanKey = DecodedTextureDictionary.normalizeKey(name)
        val hash = fallbackHash ?: JenkinsHash.hash(cleanKey.ifBlank { name })

        if (width <= 0 || height <= 0 || width > 8192 || height > 8192) {
            throw YtdException.DecodeFailure("Invalid dimensions ${width}x${height} for $name")
        }
        if (format == RageTextureFormat.UNKNOWN) {
            throw YtdException.UnsupportedFormat(rawFormat, name)
        }
        if (!reader.isValidPointer(dataPointer)) {
            throw YtdException.DecodeFailure("Missing graphics data pointer for $name")
        }

        // Select optimal mip level (<= 1024px) to protect mobile GPU & RAM budgets
        var mipW = width
        var mipH = height
        var mipOffset = 0
        var chosenMip = 0
        val mip0Size = BcnDecoder.calculateMipSizeBytes(width, height, format, stride)

        while (chosenMip + 1 < levels && (mipW > MAX_TEXTURE_DIM || mipH > MAX_TEXTURE_DIM)) {
            val levelStride = if (chosenMip == 0) stride else 0
            mipOffset += BcnDecoder.calculateMipSizeBytes(mipW, mipH, format, levelStride)
            mipW = (mipW / 2).coerceAtLeast(1)
            mipH = (mipH / 2).coerceAtLeast(1)
            chosenMip++
        }

        val chosenStride = if (chosenMip == 0) stride else 0
        val chosenSize = BcnDecoder.calculateMipSizeBytes(mipW, mipH, format, chosenStride)
        val totalRead = mipOffset + chosenSize
        val rawBytes = reader.readBytesAt(dataPointer, totalRead)
        if (rawBytes.size < totalRead) {
            // Fallback to mip 0 if mip offset exceeded buffer
            val mip0Bytes = reader.readBytesAt(dataPointer, mip0Size)
            if (mip0Bytes.isEmpty()) {
                throw YtdException.DecodeFailure("Empty pixel buffer for $name")
            }
            var rgba = BcnDecoder.decodeToRgba8(mip0Bytes, 0, width, height, format, stride)
            var outW = width
            var outH = height
            while (outW > MAX_TEXTURE_DIM || outH > MAX_TEXTURE_DIM) {
                val (down, nw, nh) = BcnDecoder.downsampleRgba2x(rgba, outW, outH)
                rgba = down; outW = nw; outH = nh
            }
            return DecodedTexture(
                name = name,
                nameHash = hash,
                width = outW,
                height = outH,
                mipLevels = levels,
                format = format,
                rgbaPixels = rgba,
                ddsBytes = null,
                isNeutralOrGrayscale = computeIsNeutralGrayscale(rgba)
            )
        }

        var rgba = BcnDecoder.decodeToRgba8(rawBytes, mipOffset, mipW, mipH, format, chosenStride)
        var outW = mipW
        var outH = mipH
        while (outW > MAX_TEXTURE_DIM || outH > MAX_TEXTURE_DIM) {
            val (down, nw, nh) = BcnDecoder.downsampleRgba2x(rgba, outW, outH)
            rgba = down; outW = nw; outH = nh
        }

        val dds = if (mipOffset == 0 && rawBytes.size <= 4 * 1024 * 1024) {
            BcnDecoder.buildDdsContainer(outW, outH, 1, format, rawBytes)
        } else null

        return DecodedTexture(
            name = name,
            nameHash = hash,
            width = outW,
            height = outH,
            mipLevels = levels,
            format = format,
            rgbaPixels = rgba,
            ddsBytes = dds,
            isNeutralOrGrayscale = computeIsNeutralGrayscale(rgba)
        )
    }

    private fun computeIsNeutralGrayscale(rgba: ByteArray): Boolean {
        val pixelCount = rgba.size / 4
        if (pixelCount <= 0) return true
        val step = (pixelCount / 256).coerceAtLeast(1)
        var maxChroma = 0
        var sumLum = 0L
        var samples = 0
        var i = 0
        while (i < pixelCount) {
            val idx = i * 4
            val r = rgba[idx].toInt() and 0xFF
            val g = rgba[idx + 1].toInt() and 0xFF
            val b = rgba[idx + 2].toInt() and 0xFF
            val a = rgba[idx + 3].toInt() and 0xFF
            if (a > 16) {
                val hi = maxOf(r, g, b)
                val lo = minOf(r, g, b)
                val chroma = hi - lo
                if (chroma > maxChroma) maxChroma = chroma
                sumLum += (r + g + b) / 3
                samples++
            }
            i += step
        }
        if (samples == 0) return true
        val avgLum = sumLum / samples
        return maxChroma < 20 && avgLum > 120
    }
}
