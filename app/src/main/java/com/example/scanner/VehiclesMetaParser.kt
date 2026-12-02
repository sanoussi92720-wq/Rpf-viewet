package com.example.scanner

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayInputStream

data class VehicleMetaEntry(
    val modelName: String,
    val txdName: String,
    val gameName: String,
    val makeName: String,
    val vehicleClass: String,
    val handlingId: String
) {
    fun displayTitle(): String {
        val cleanMake = makeName.trim().takeIf { it.isNotEmpty() && !it.equals("NULL", ignoreCase = true) }
        val cleanGame = gameName.trim().takeIf { it.isNotEmpty() && !it.equals("NULL", ignoreCase = true) }
        return when {
            cleanMake != null && cleanGame != null -> "$cleanMake $cleanGame"
            cleanGame != null -> cleanGame
            else -> modelName.uppercase()
        }
    }

    fun readableClass(): String {
        return vehicleClass.removePrefix("VC_")
            .lowercase()
            .replace('_', ' ')
            .replaceFirstChar { it.uppercase() }
            .ifBlank { "Vehicle" }
    }
}

object VehiclesMetaParser {
    private fun openXmlStream(rawBytes: ByteArray): ByteArrayInputStream {
        val xmlBytes = Rbf0Parser.toXmlBytesIfRbf0(rawBytes)
        // Strip UTF-8 BOM if present; XmlPullParser(..., null) handles UTF-8 / UTF-16 BOMs and <?xml encoding=...?>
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

    fun parse(xmlBytes: ByteArray): List<VehicleMetaEntry> {
        if (xmlBytes.isEmpty()) return emptyList()
        return try {
            val factory = XmlPullParserFactory.newInstance()
            val parser = factory.newPullParser()
            parser.setInput(openXmlStream(xmlBytes), null)

            val result = mutableListOf<VehicleMetaEntry>()
            var inInitDatas = false
            var inItem = false
            var itemDepth = 0

            var modelName = ""
            var txdName = ""
            var gameName = ""
            var makeName = ""
            var vehicleClass = ""
            var handlingId = ""

            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        val tag = parser.name
                        if (tag.equals("InitDatas", ignoreCase = true)) {
                            inInitDatas = true
                        } else if (inInitDatas && tag.equals("Item", ignoreCase = true) && !inItem) {
                            inItem = true
                            itemDepth = parser.depth
                            modelName = ""
                            txdName = ""
                            gameName = ""
                            makeName = ""
                            vehicleClass = ""
                            handlingId = ""
                        } else if (inItem && parser.depth == itemDepth + 1) {
                            when (tag.lowercase()) {
                                "modelname" -> modelName = parser.nextText().trim()
                                "txdname" -> txdName = parser.nextText().trim()
                                "gamename" -> gameName = parser.nextText().trim()
                                "vehiclemakename" -> makeName = parser.nextText().trim()
                                "vehicleclass" -> vehicleClass = parser.nextText().trim()
                                "handlingid" -> handlingId = parser.nextText().trim()
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val tag = parser.name
                        if (tag.equals("InitDatas", ignoreCase = true)) {
                            inInitDatas = false
                        } else if (inItem && tag.equals("Item", ignoreCase = true) && parser.depth == itemDepth) {
                            inItem = false
                            if (modelName.isNotBlank()) {
                                result.add(
                                    VehicleMetaEntry(
                                        modelName = modelName.lowercase(),
                                        txdName = txdName.ifBlank { modelName }.lowercase(),
                                        gameName = gameName,
                                        makeName = makeName,
                                        vehicleClass = vehicleClass,
                                        handlingId = handlingId
                                    )
                                )
                            }
                        }
                    }
                }
                event = parser.next()
            }
            result
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun parseTxdRelationships(xmlBytes: ByteArray): Map<String, String> {
        if (xmlBytes.isEmpty()) return emptyMap()
        return try {
            val factory = XmlPullParserFactory.newInstance()
            val parser = factory.newPullParser()
            parser.setInput(openXmlStream(xmlBytes), null)

            val map = HashMap<String, String>()
            var inRel = false
            var inItem = false
            var itemDepth = 0
            var parent = ""
            var child = ""

            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        val tag = parser.name
                        if (tag.equals("txdRelationships", ignoreCase = true)) {
                            inRel = true
                        } else if (inRel && tag.equals("Item", ignoreCase = true) && !inItem) {
                            inItem = true
                            itemDepth = parser.depth
                            parent = ""
                            child = ""
                        } else if (inItem && parser.depth == itemDepth + 1) {
                            when (tag.lowercase()) {
                                "parent" -> parent = parser.nextText().trim().lowercase()
                                "child" -> child = parser.nextText().trim().lowercase()
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val tag = parser.name
                        if (tag.equals("txdRelationships", ignoreCase = true)) {
                            inRel = false
                        } else if (inItem && tag.equals("Item", ignoreCase = true) && parser.depth == itemDepth) {
                            inItem = false
                            if (child.isNotBlank() && parent.isNotBlank()) {
                                map[child] = parent
                            }
                        }
                    }
                }
                event = parser.next()
            }
            map
        } catch (_: Exception) {
            emptyMap()
        }
    }
}
