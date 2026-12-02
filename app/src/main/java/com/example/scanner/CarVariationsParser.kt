package com.example.scanner

import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.ByteArrayInputStream
import javax.xml.parsers.DocumentBuilderFactory

data class VehiclePaintColors(
    val primaryRgb: FloatArray,
    val secondaryRgb: FloatArray,
    val wheelRgb: FloatArray,
    val interiorRgb: FloatArray? = null
) {
    fun toCacheString(): String {
        val base = listOf(
            primaryRgb[0], primaryRgb[1], primaryRgb[2],
            secondaryRgb[0], secondaryRgb[1], secondaryRgb[2],
            wheelRgb[0], wheelRgb[1], wheelRgb[2]
        ).joinToString(",")
        return if (interiorRgb != null) {
            "$base,${interiorRgb[0]},${interiorRgb[1]},${interiorRgb[2]}"
        } else base
    }

    companion object {
        fun fromCacheString(raw: String): VehiclePaintColors? {
            val parts = raw.trim().split(',').mapNotNull { it.toFloatOrNull() }
            if (parts.size < 9) return null
            val p = floatArrayOf(parts[0], parts[1], parts[2])
            val s = floatArrayOf(parts[3], parts[4], parts[5])
            val w = floatArrayOf(parts[6], parts[7], parts[8])
            val intr = if (parts.size >= 12) floatArrayOf(parts[9], parts[10], parts[11]) else null
            return VehiclePaintColors(p, s, w, intr)
        }
    }
}

/**
 * Parses GTA V carcols.meta + carvariations.meta to resolve authentic vehicle spawn paint colors
 * (primary, secondary, pearlescent/wheel, interior) instead of falling back to un-tinted white.
 */
object CarVariationsParser {

    private fun openXmlStream(xmlBytes: ByteArray): ByteArrayInputStream {
        return if (xmlBytes.size >= 3 &&
            xmlBytes[0] == 0xEF.toByte() &&
            xmlBytes[1] == 0xBB.toByte() &&
            xmlBytes[2] == 0xBF.toByte()
        ) {
            ByteArrayInputStream(xmlBytes, 3, xmlBytes.size - 3)
        } else {
            ByteArrayInputStream(xmlBytes)
        }
    }

    private fun parseXmlDoc(xmlBytes: ByteArray) =
        DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            isValidating = false
        }.newDocumentBuilder().parse(InputSource(openXmlStream(Rbf0Parser.toXmlBytesIfRbf0(xmlBytes))))

    private fun childElements(parent: Element): List<Element> {
        val out = mutableListOf<Element>()
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node.nodeType == Node.ELEMENT_NODE && node is Element) {
                out.add(node)
            }
        }
        return out
    }

    fun parseCarCols(xmlBytes: ByteArray): Map<Int, FloatArray> {
        if (xmlBytes.isEmpty()) return emptyMap()
        return try {
            val doc = parseXmlDoc(xmlBytes)
            val custom = HashMap<Int, FloatArray>()
            val allElems = doc.getElementsByTagName("*")
            var colorIdx = 161
            for (i in 0 until allElems.length) {
                val elem = allElems.item(i) as? Element ?: continue
                if (elem.tagName.equals("Colors", ignoreCase = true)) {
                    for (item in childElements(elem)) {
                        if (!item.tagName.equals("Item", ignoreCase = true)) continue
                        val colorChild = childElements(item).firstOrNull {
                            it.tagName.equals("color", ignoreCase = true)
                        }
                        val rawVal = colorChild?.getAttribute("value")?.takeIf { it.isNotBlank() }
                            ?: colorChild?.textContent
                        parseColorInt(rawVal)?.let { custom[colorIdx] = it }
                        colorIdx++
                    }
                }
            }
            custom
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun parseCarVariations(
        xmlBytes: ByteArray,
        customColors: Map<Int, FloatArray> = emptyMap()
    ): Map<String, VehiclePaintColors> {
        if (xmlBytes.isEmpty()) return emptyMap()
        return try {
            val doc = parseXmlDoc(xmlBytes)
            val result = HashMap<String, VehiclePaintColors>()
            val allElems = doc.getElementsByTagName("*")
            for (i in 0 until allElems.length) {
                val elem = allElems.item(i) as? Element ?: continue
                if (!elem.tagName.equals("variationData", ignoreCase = true)) continue
                for (vehItem in childElements(elem)) {
                    if (!vehItem.tagName.equals("Item", ignoreCase = true)) continue
                    val vehChildren = childElements(vehItem)
                    val modelName = vehChildren
                        .firstOrNull { it.tagName.equals("modelName", ignoreCase = true) }
                        ?.textContent?.trim()?.lowercase().orEmpty()
                    if (modelName.isBlank()) continue

                    val colorsElem = vehChildren
                        .firstOrNull { it.tagName.equals("colors", ignoreCase = true) }
                        ?: continue
                    val firstColorItem = childElements(colorsElem)
                        .firstOrNull { it.tagName.equals("Item", ignoreCase = true) }
                        ?: continue
                    val indicesElem = childElements(firstColorItem)
                        .firstOrNull { it.tagName.equals("indices", ignoreCase = true) }
                        ?: continue
                    val itemValues = childElements(indicesElem)
                        .mapNotNull { child ->
                            (child.getAttribute("value").takeIf { it.isNotBlank() } ?: child.textContent)
                                ?.trim()?.toIntOrNull()
                        }
                    val nums = if (itemValues.isNotEmpty()) {
                        itemValues
                    } else {
                        Regex("-?\\d+").findAll(indicesElem.textContent ?: "")
                            .mapNotNull { it.value.toIntOrNull() }
                            .toList()
                    }
                    if (nums.isEmpty()) continue

                    val pIdx = nums.getOrNull(0)?.takeIf { it >= 0 } ?: 0
                    val sIdx = nums.getOrNull(1)?.takeIf { it >= 0 } ?: pIdx
                    val wIdx = nums.getOrNull(3)?.takeIf { it >= 0 } ?: 156
                    val iIdx = nums.getOrNull(4)?.takeIf { it >= 0 }
                    val primary = resolveColorRgb(pIdx, customColors)
                    val secondary = resolveColorRgb(sIdx, customColors)
                    val wheel = resolveColorRgb(wIdx, customColors)
                    val interior = iIdx?.let { resolveColorRgb(it, customColors) }
                    result[modelName] = VehiclePaintColors(primary, secondary, wheel, interior)
                }
            }
            result
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun resolveColorRgb(index: Int, customColors: Map<Int, FloatArray> = emptyMap()): FloatArray {
        customColors[index]?.let { return it }
        val hex = GTA_CARCOLS_HEX.getOrNull(index) ?: 0xC0C4C8
        val r = ((hex ushr 16) and 0xFF) / 255f
        val g = ((hex ushr 8) and 0xFF) / 255f
        val b = (hex and 0xFF) / 255f
        return floatArrayOf(r, g, b)
    }

    private fun parseColorInt(raw: String?): FloatArray? {
        val clean = raw?.trim() ?: return null
        val argb = if (clean.startsWith("0x", ignoreCase = true)) {
            clean.substring(2).toLongOrNull(16)
        } else {
            clean.toLongOrNull()
        } ?: return null
        val r = ((argb ushr 16) and 0xFFL).toFloat() / 255f
        val g = ((argb ushr 8) and 0xFFL).toFloat() / 255f
        val b = (argb and 0xFFL).toFloat() / 255f
        return floatArrayOf(r, g, b)
    }

    // Complete 161 standard GTA V carcols.meta color palette (indices 0..160)
    private val GTA_CARCOLS_HEX = intArrayOf(
        0x0D1116, // 0 Metallic Black
        0x1C1D21, // 1 Metallic Graphite Black
        0x32383D, // 2 Metallic Black Steel
        0x454B4F, // 3 Metallic Dark Silver
        0x999DA0, // 4 Metallic Silver
        0xC2C4C6, // 5 Metallic Blue Silver
        0x979A97, // 6 Metallic Steel Gray
        0x637380, // 7 Metallic Shadow Silver
        0x63625C, // 8 Metallic Stone Silver
        0x3C3F47, // 9 Metallic Midnight Silver
        0x444E54, // 10 Metallic Gun Metal
        0x1D2129, // 11 Metallic Anthracite Grey
        0x13181F, // 12 Matte Black
        0x26282A, // 13 Matte Gray
        0x515554, // 14 Matte Light Grey
        0x151921, // 15 Util Black
        0x1E2429, // 16 Util Black Poly
        0x333A3C, // 17 Util Dark Silver
        0x8C9095, // 18 Util Silver
        0x39434D, // 19 Util Gun Metal
        0x506272, // 20 Util Shadow Silver
        0x1E232F, // 21 Worn Black
        0x363A3F, // 22 Worn Graphite
        0xA0A199, // 23 Worn Silver Grey
        0xD3D3D3, // 24 Worn Silver
        0xB7BFCA, // 25 Worn Blue Silver
        0x778794, // 26 Worn Shadow Silver
        0xC00E1A, // 27 Metallic Red
        0xDA1918, // 28 Metallic Torino Red
        0xB6111B, // 29 Metallic Formula Red
        0xA51E23, // 30 Metallic Blaze Red
        0x7B1A22, // 31 Metallic Graceful Red
        0x8E1B1F, // 32 Metallic Garnet Red
        0x6F1818, // 33 Metallic Desert Red
        0x49111D, // 34 Metallic Cabernet Red
        0xB60F25, // 35 Metallic Candy Red
        0xD44A17, // 36 Metallic Sunrise Orange
        0xC2944F, // 37 Metallic Classic Gold
        0xF78616, // 38 Metallic Orange
        0xCF1F21, // 39 Matte Red
        0x732021, // 40 Matte Dark Red
        0xF27D20, // 41 Matte Orange
        0xFFC91F, // 42 Matte Yellow
        0x9C1016, // 43 Util Red
        0xDE0F18, // 44 Util Bright Red
        0x8F1E17, // 45 Util Garnet Red
        0xA94744, // 46 Worn Red
        0xB16C51, // 47 Worn Golden Red
        0x371C25, // 48 Worn Dark Red
        0x132428, // 49 Metallic Dark Green
        0x122E2B, // 50 Metallic Racing Green
        0x12383C, // 51 Metallic Sea Green
        0x31423F, // 52 Metallic Olive Green
        0x155C2D, // 53 Metallic Green
        0x1B6770, // 54 Metallic Gasoline Blue Green
        0x66B81F, // 55 Matte Lime Green
        0x22383E, // 56 Util Dark Green
        0x1D5A3F, // 57 Util Green
        0x2D423F, // 58 Worn Dark Green
        0x45594B, // 59 Worn Green
        0x65867F, // 60 Worn Sea Wash
        0x222E46, // 61 Metallic Midnight Blue
        0x233155, // 62 Metallic Dark Blue
        0x304C7E, // 63 Metallic Saxony Blue
        0x47578F, // 64 Metallic Blue
        0x637BA7, // 65 Metallic Mariner Blue
        0x394762, // 66 Metallic Harbor Blue
        0xD6E7F1, // 67 Metallic Diamond Blue
        0x76AFBE, // 68 Metallic Surf Blue
        0x345E72, // 69 Metallic Nautical Blue
        0x0B9CF1, // 70 Metallic Bright Blue
        0x2F2D52, // 71 Metallic Purple Blue
        0x282C4D, // 72 Metallic Spinnaker Blue
        0x2354A1, // 73 Metallic Ultra Blue
        0x6EA3C6, // 74 Metallic Bright Blue
        0x112552, // 75 Util Dark Blue
        0x1B203E, // 76 Util Midnight Blue
        0x275190, // 77 Util Blue
        0x608592, // 78 Util Sea Foam Blue
        0x2446A8, // 79 Util Lightning Blue
        0x4271E1, // 80 Util Maui Blue Poly
        0x3B39E0, // 81 Util Bright Blue
        0x1F2852, // 82 Matte Dark Blue
        0x253AA7, // 83 Matte Blue
        0x1C3551, // 84 Matte Midnight Blue
        0x4C5F81, // 85 Worn Dark Blue
        0x58688E, // 86 Worn Blue
        0x74B5D8, // 87 Worn Light Blue
        0xFFCF20, // 88 Metallic Taxi Yellow
        0xFBE212, // 89 Metallic Race Yellow
        0x916532, // 90 Metallic Bronze
        0xE0E13D, // 91 Metallic Yellow Bird
        0x98D223, // 92 Metallic Lime
        0x9B8C78, // 93 Metallic Champagne
        0x503218, // 94 Metallic Pueblo Beige
        0x473F2B, // 95 Metallic Dark Ivory
        0x221B19, // 96 Metallic Choco Brown
        0x653F23, // 97 Metallic Golden Brown
        0x775C3E, // 98 Metallic Light Brown
        0xAC9975, // 99 Metallic Straw Beige
        0x6C6B4B, // 100 Metallic Moss Brown
        0x402E2B, // 101 Metallic Biston Brown
        0xA4965F, // 102 Metallic Beechwood
        0x46231A, // 103 Metallic Dark Beechwood
        0x752B19, // 104 Metallic Choco Orange
        0xBFAB7B, // 105 Metallic Beach Sand
        0xDFD5B2, // 106 Metallic Sun Bleeched Sand
        0xF7EDD5, // 107 Metallic Cream
        0x3A2A1B, // 108 Util Brown
        0x785F33, // 109 Util Medium Brown
        0xB5A079, // 110 Util Light Brown
        0xFFFFF6, // 111 Metallic White
        0xEAEAEA, // 112 Metallic Frost White
        0xB0AB94, // 113 Worn Honey Beige
        0x453831, // 114 Worn Brown
        0x2A282B, // 115 Worn Dark Brown
        0x726C57, // 116 Worn Straw Beige
        0x6A747C, // 117 Brushed Steel
        0x354158, // 118 Brushed Black Steel
        0x9BA0A8, // 119 Brushed Aluminium
        0x5870A1, // 120 Chrome
        0xEAE6DE, // 121 Worn Off White
        0xDFDDD0, // 122 Util Off White
        0xF2AD2E, // 123 Worn Orange
        0xF9A458, // 124 Worn Light Orange
        0x83C566, // 125 Metallic Securicor Green
        0xF1CC40, // 126 Worn Taxi Yellow
        0x4CC3DA, // 127 Police Car Blue
        0x4E6443, // 128 Matte Green
        0xBCAC8F, // 129 Matte Brown
        0xF8B658, // 130 Worn Orange
        0xFCF9F1, // 131 Matte White
        0xFFFFFB, // 132 Worn White
        0x81844C, // 133 Worn Olive Army Green
        0xFFFFFF, // 134 Pure White
        0xF21F99, // 135 Hot Pink
        0xFDD6CD, // 136 Salmon Pink
        0xDF5891, // 137 Metallic Vermillion Pink
        0xF6AE20, // 138 Orange
        0xB0EE6E, // 139 Green
        0x08E9FA, // 140 Blue
        0x0A0C17, // 141 Metallic Black Blue
        0x0C0D18, // 142 Metallic Black Purple
        0x0E0D14, // 143 Metallic Black Red
        0x9F9E8A, // 144 Hunter Green
        0x621276, // 145 Metallic Purple
        0x0B1421, // 146 Metaillic V Dark Blue
        0x11141A, // 147 Modshop Black
        0x6B1F7B, // 148 Matte Purple
        0x1E1D22, // 149 Matte Dark Purple
        0xBC1917, // 150 Metallic Lava Red
        0x2D362A, // 151 Matte Forest Green
        0x696748, // 152 Matte Olive Drab
        0x7A6C55, // 153 Matte Desert Brown
        0xC3B492, // 154 Matte Desert Tan
        0x5A6352, // 155 Matte Foliage Green
        0x81827F, // 156 Default Alloy Color
        0xAFD6E4, // 157 Epsilon Blue
        0x7A6440, // 158 Pure Gold
        0x7F6A48, // 159 Brushed Gold
        0xD9E4E8  // 160 MP100 Gold/Light
    )
}
