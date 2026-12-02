package com.example.renderer

enum class CameraPreset(val label: String, val yawDeg: Float, val pitchDeg: Float) {
    HERO_3_4("3/4 Hero", 142f, 18f),
    FRONT("Front", 180f, 10f),
    REAR("Rear", 0f, 12f),
    SIDE("Side", 90f, 8f),
    TOP("Top", 180f, 82f)
}

enum class ShowroomPaintFinish(
    val label: String,
    val primaryRgb: FloatArray,
    val secondaryRgb: FloatArray
) {
    ORIGINAL(
        label = "Original",
        primaryRgb = floatArrayOf(0.92f, 0.93f, 0.95f),
        secondaryRgb = floatArrayOf(0.14f, 0.15f, 0.18f)
    ),
    ROSSO_CORSA(
        label = "Rosso",
        primaryRgb = floatArrayOf(0.76f, 0.09f, 0.12f),
        secondaryRgb = floatArrayOf(0.14f, 0.15f, 0.18f)
    ),
    TITANIUM_SILVER(
        label = "Silver",
        primaryRgb = floatArrayOf(0.70f, 0.74f, 0.80f),
        secondaryRgb = floatArrayOf(0.16f, 0.17f, 0.20f)
    ),
    OBSIDIAN_BLACK(
        label = "Obsidian",
        primaryRgb = floatArrayOf(0.08f, 0.09f, 0.11f),
        secondaryRgb = floatArrayOf(0.22f, 0.24f, 0.28f)
    ),
    COBALT_METALLIC(
        label = "Cobalt",
        primaryRgb = floatArrayOf(0.09f, 0.28f, 0.68f),
        secondaryRgb = floatArrayOf(0.14f, 0.15f, 0.18f)
    ),
    CHAMPAGNE_GOLD(
        label = "Champagne",
        primaryRgb = floatArrayOf(0.78f, 0.62f, 0.30f),
        secondaryRgb = floatArrayOf(0.15f, 0.15f, 0.17f)
    ),
    BRITISH_RACING(
        label = "Emerald",
        primaryRgb = floatArrayOf(0.07f, 0.34f, 0.21f),
        secondaryRgb = floatArrayOf(0.74f, 0.60f, 0.32f)
    ),
    PEARL_WHITE(
        label = "Pearl",
        primaryRgb = floatArrayOf(0.90f, 0.91f, 0.93f),
        secondaryRgb = floatArrayOf(0.14f, 0.15f, 0.18f)
    )
}

enum class ShowroomBackdrop(
    val label: String,
    val skyTop: FloatArray,
    val skyBottom: FloatArray,
    val floorColor: FloatArray,
    val ringColor: FloatArray
) {
    OBSIDIAN_STUDIO(
        label = "Obsidian Studio",
        skyTop = floatArrayOf(0.035f, 0.040f, 0.052f),
        skyBottom = floatArrayOf(0.075f, 0.082f, 0.100f),
        floorColor = floatArrayOf(0.055f, 0.060f, 0.072f),
        ringColor = floatArrayOf(0.83f, 0.66f, 0.33f) // Champagne gold
    ),
    CARBON_GARAGE(
        label = "Carbon Garage",
        skyTop = floatArrayOf(0.06f, 0.065f, 0.075f),
        skyBottom = floatArrayOf(0.11f, 0.115f, 0.13f),
        floorColor = floatArrayOf(0.085f, 0.09f, 0.10f),
        ringColor = floatArrayOf(0.88f, 0.18f, 0.22f) // Rosso crimson
    ),
    TITANIUM_CYCLORAMA(
        label = "Titanium Bay",
        skyTop = floatArrayOf(0.14f, 0.155f, 0.18f),
        skyBottom = floatArrayOf(0.24f, 0.26f, 0.30f),
        floorColor = floatArrayOf(0.18f, 0.195f, 0.22f),
        ringColor = floatArrayOf(0.82f, 0.86f, 0.92f) // Titanium silver
    ),
    DAYLIGHT_LOFT(
        label = "Daylight Loft",
        skyTop = floatArrayOf(0.68f, 0.72f, 0.78f),
        skyBottom = floatArrayOf(0.86f, 0.88f, 0.91f),
        floorColor = floatArrayOf(0.76f, 0.78f, 0.82f),
        ringColor = floatArrayOf(0.18f, 0.20f, 0.24f)
    )
}

data class CameraState(
    val yawDeg: Float = CameraPreset.HERO_3_4.yawDeg,
    val pitchDeg: Float = CameraPreset.HERO_3_4.pitchDeg,
    val distance: Float = 5.5f,
    val targetX: Float = 0f,
    val targetY: Float = 0.65f,
    val targetZ: Float = 0f,
    val autoRotate: Boolean = false
)
