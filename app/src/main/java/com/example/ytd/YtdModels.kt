package com.example.ytd

enum class RageTextureFormat(val code: UInt, val label: String) {
    DXT1(0x31545844u, "DXT1 (BC1)"),
    DXT3(0x33545844u, "DXT3 (BC2)"),
    DXT5(0x35545844u, "DXT5 (BC3)"),
    ATI1(0x31495441u, "ATI1 (BC4)"),
    ATI2(0x32495441u, "ATI2 (BC5)"),
    BC4U(0x55344342u, "BC4U"),
    BC5U(0x55354342u, "BC5U"),
    BC7(0x37435844u, "BC7 (BPTC)"),
    DX10(0x30315844u, "DX10"),
    DXGI_BC7_UNORM(98u, "BC7_UNORM"),
    DXGI_BC7_SRGB(99u, "BC7_SRGB"),
    A8R8G8B8(21u, "A8R8G8B8"),
    X8R8G8B8(22u, "X8R8G8B8"),
    R8G8B8A8(28u, "R8G8B8A8"),
    R8G8B8A8_SRGB(29u, "R8G8B8A8_SRGB"),
    A8(65u, "A8"),
    L8(50u, "L8"),
    UNKNOWN(0u, "Unsupported");

    companion object {
        fun fromCode(code: UInt): RageTextureFormat =
            entries.firstOrNull { it.code == code } ?: UNKNOWN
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
    val ddsBytes: ByteArray? = null
)

data class DecodedTextureDictionary(
    val textures: Map<String, DecodedTexture>,
    val texturesByHash: Map<UInt, DecodedTexture>,
    val warnings: List<String> = emptyList()
) {
    fun find(nameOrHash: String): DecodedTexture? {
        val clean = nameOrHash.lowercase().substringBeforeLast('.')
        return textures[clean]
    }
}

sealed class YtdException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class UnsupportedFormat(formatCode: UInt, texName: String) :
        YtdException("Unsupported texture format 0x${formatCode.toString(16)} in $texName")

    class DecodeFailure(detail: String, cause: Throwable? = null) :
        YtdException("Failed to decode YTD texture dictionary: $detail", cause)
}
