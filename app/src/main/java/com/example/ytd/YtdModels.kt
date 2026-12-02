package com.example.ytd

import com.example.rpf.JenkinsHash

enum class RageTextureFormat(val code: UInt, val label: String) {
    DXT1(0x31545844u, "DXT1 (BC1)"),
    DXT2(0x32545844u, "DXT2 (BC2)"),
    DXT3(0x33545844u, "DXT3 (BC2)"),
    DXT4(0x34545844u, "DXT4 (BC3)"),
    DXT5(0x35545844u, "DXT5 (BC3)"),
    ATI1(0x31495441u, "ATI1 (BC4)"),
    ATI2(0x32495441u, "ATI2 (BC5)"),
    BC4U(0x55344342u, "BC4U"),
    BC4S(0x53344342u, "BC4S"),
    BC5U(0x55354342u, "BC5U"),
    BC5S(0x53354342u, "BC5S"),
    BC7(0x37435844u, "BC7 (BPTC)"),
    BC7_FOURCC(0x20374342u, "BC7 (BPTC)"),
    DXT7(0x37545844u, "DXT7 (BC7)"),
    DX10(0x30315844u, "DX10"),
    DXGI_BC1_TYPELESS(70u, "BC1_TYPELESS"),
    DXGI_BC1_UNORM(71u, "BC1_UNORM"),
    DXGI_BC1_SRGB(72u, "BC1_SRGB"),
    DXGI_BC2_TYPELESS(73u, "BC2_TYPELESS"),
    DXGI_BC2_UNORM(74u, "BC2_UNORM"),
    DXGI_BC2_SRGB(75u, "BC2_SRGB"),
    DXGI_BC3_TYPELESS(76u, "BC3_TYPELESS"),
    DXGI_BC3_UNORM(77u, "BC3_UNORM"),
    DXGI_BC3_SRGB(78u, "BC3_SRGB"),
    DXGI_BC4_TYPELESS(79u, "BC4_TYPELESS"),
    DXGI_BC4_UNORM(80u, "BC4_UNORM"),
    DXGI_BC4_SNORM(81u, "BC4_SNORM"),
    DXGI_BC5_TYPELESS(82u, "BC5_TYPELESS"),
    DXGI_BC5_UNORM(83u, "BC5_UNORM"),
    DXGI_BC5_SNORM(84u, "BC5_SNORM"),
    DXGI_B5G6R5_UNORM(85u, "B5G6R5_UNORM"),
    DXGI_B5G5R5A1_UNORM(86u, "B5G5R5A1_UNORM"),
    DXGI_BC7_TYPELESS(97u, "BC7_TYPELESS"),
    DXGI_BC7_UNORM(98u, "BC7_UNORM"),
    DXGI_BC7_SRGB(99u, "BC7_SRGB"),
    R8G8B8(20u, "R8G8B8"),
    A8R8G8B8(21u, "A8R8G8B8"),
    X8R8G8B8(22u, "X8R8G8B8"),
    R5G6B5(23u, "R5G6B5"),
    X1R5G5B5(24u, "X1R5G5B5"),
    A1R5G5B5(25u, "A1R5G5B5"),
    A4R4G4B4(26u, "A4R4G4B4"),
    A8B8G8R8(32u, "A8B8G8R8"),
    X8B8G8R8(33u, "X8B8G8R8"),
    DXGI_B8G8R8A8_UNORM(87u, "B8G8R8A8_UNORM"),
    DXGI_B8G8R8X8_UNORM(88u, "B8G8R8X8_UNORM"),
    DXGI_B8G8R8A8_TYPELESS(90u, "B8G8R8A8_TYPELESS"),
    DXGI_B8G8R8A8_SRGB(91u, "B8G8R8A8_SRGB"),
    DXGI_B8G8R8X8_TYPELESS(92u, "B8G8R8X8_TYPELESS"),
    DXGI_B8G8R8X8_SRGB(93u, "B8G8R8X8_SRGB"),
    R8G8B8A8_TYPELESS(27u, "R8G8B8A8_TYPELESS"),
    R8G8B8A8(28u, "R8G8B8A8"),
    R8G8B8A8_SRGB(29u, "R8G8B8A8_SRGB"),
    R8G8B8A8_SNORM(31u, "R8G8B8A8_SNORM"),
    A8(65u, "A8"),
    R8(61u, "R8"),
    L8(50u, "L8"),
    A8L8(51u, "A8L8"),
    V8U8(60u, "V8U8"),
    UNKNOWN(0u, "Unsupported");

    companion object {
        fun fromCode(code: UInt, width: Int = 0, stride: Int = 0): RageTextureFormat {
            // Disambiguate code 28: D3DFMT_A8 (1 bpp) vs DXGI_FORMAT_R8G8B8A8_UNORM (4 bpp)
            if (code == 28u && width > 0 && stride > 0 && stride <= width * 2) {
                return A8
            }
            // Disambiguate code 60: D3DFMT_V8U8 (2 bpp) vs DXGI_FORMAT_R8_TYPELESS (1 bpp)
            if (code == 60u && width > 0 && stride in 1..width) {
                return R8
            }
            return entries.firstOrNull { it.code == code } ?: UNKNOWN
        }
    }
}

data class DecodedTexture(
    val name: String,
    val nameHash: UInt,
    val width: Int,
    val height: Int,
    val mipLevels: Int,
    val format: RageTextureFormat,
    val rgbaPixels: ByteArray,
    val ddsBytes: ByteArray? = null,
    val isNeutralOrGrayscale: Boolean = false
)

data class DecodedTextureDictionary(
    val textures: Map<String, DecodedTexture>,
    val texturesByHash: Map<UInt, DecodedTexture>,
    val warnings: List<String> = emptyList()
) {
    fun find(nameOrHash: String): DecodedTexture? {
        val clean = normalizeKey(nameOrHash)
        if (clean.isEmpty()) return null
        if (clean.startsWith("hash_0x")) {
            val h = clean.removePrefix("hash_0x").toUIntOrNull(16)
            if (h != null) return texturesByHash[h]
        }
        return textures[clean] ?: texturesByHash[JenkinsHash.hash(clean)]
    }

    fun findByHash(hash: UInt): DecodedTexture? = texturesByHash[hash]

    fun mergeWith(overrideDict: DecodedTextureDictionary): DecodedTextureDictionary {
        val mergedByName = LinkedHashMap<String, DecodedTexture>(textures)
        val mergedByHash = LinkedHashMap<UInt, DecodedTexture>(texturesByHash)
        for ((k, tex) in overrideDict.textures) {
            val existing = mergedByName[k]
            if (existing == null || (tex.width * tex.height >= existing.width * existing.height)) {
                mergedByName[k] = tex
                mergedByHash[tex.nameHash] = tex
            }
        }
        for ((h, tex) in overrideDict.texturesByHash) {
            val existing = mergedByHash[h]
            if (existing == null || (tex.width * tex.height >= existing.width * existing.height)) {
                mergedByHash[h] = tex
            }
        }
        return DecodedTextureDictionary(
            textures = mergedByName,
            texturesByHash = mergedByHash,
            warnings = (warnings + overrideDict.warnings).distinct()
        )
    }

    companion object {
        fun normalizeKey(raw: String): String {
            return raw.trim()
                .substringAfterLast('/')
                .substringAfterLast('\\')
                .substringAfterLast(':')
                .substringBeforeLast('.')
                .lowercase()
        }
    }
}

sealed class YtdException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class UnsupportedFormat(formatCode: UInt, texName: String) :
        YtdException("Unsupported texture format 0x${formatCode.toString(16)} in $texName")

    class DecodeFailure(detail: String, cause: Throwable? = null) :
        YtdException("Failed to decode YTD texture dictionary: $detail", cause)
}
