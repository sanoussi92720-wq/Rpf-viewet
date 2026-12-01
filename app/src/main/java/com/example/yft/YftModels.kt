package com.example.yft

import com.example.ytd.DecodedTextureDictionary

enum class VehicleMaterialType {
    CAR_PAINT,
    GLASS,
    CHROME,
    TIRE_RUBBER,
    EMISSIVE_LIGHT,
    INTERIOR,
    DARK_TRIM,
    STANDARD
}

data class VehicleMaterial(
    val index: Int,
    val shaderName: String,
    val diffuseTextureName: String?,
    val normalTextureName: String?,
    val specularTextureName: String?,
    val materialType: VehicleMaterialType,
    val baseColorRgba: FloatArray = floatArrayOf(0.75f, 0.77f, 0.82f, 1.0f),
    val paintLayer: Int = 0,
    val shaderDiffuseTint: FloatArray? = null,
    val isAlphaBlend: Boolean = false
)

data class DecodedSubMesh(
    val name: String,
    val materialIndex: Int,
    val vertexCount: Int,
    val triangleCount: Int,
    /** Interleaved float array: [px, py, pz, nx, ny, nz, u, v] (8 floats per vertex), converted to Y-up. */
    val interleavedVertices: FloatArray,
    /** Triangle indices (32-bit unsigned ints stored as IntArray). */
    val indices: IntArray
)

data class VehicleBone(
    val name: String,
    val index: Int,
    val parentIndex: Int,
    val boneId: Int = 0,
    val worldMatrixZUp: FloatArray? = null
)

data class DecodedVehicleModel(
    val name: String,
    val activeLod: Int,
    val availableLods: List<Int>,
    val subMeshes: List<DecodedSubMesh>,
    val materials: List<VehicleMaterial>,
    val embeddedTextures: DecodedTextureDictionary?,
    val bones: List<VehicleBone>,
    val boundsMin: FloatArray,
    val boundsMax: FloatArray,
    val totalVertices: Int,
    val totalTriangles: Int,
    val warnings: List<String> = emptyList(),
    val fragmentChildCount: Int = 0
)

sealed class YftException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class UnsupportedVersion(version: Int) :
        YftException("Unsupported YFT RSC7 version: $version (expected GTA V PC fragment v162 or drawable v165)")

    class DecodeFailure(detail: String, cause: Throwable? = null) :
        YftException("YFT model decoding failure: $detail", cause)
}
