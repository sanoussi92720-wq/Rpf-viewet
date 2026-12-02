package com.example.scanner

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/**
 * Decodes GTA V Rockstar Binary Format (RBF0, magic "RBF0") metadata files into UTF-8 XML bytes
 * so standard XML parsers ([CarVariationsParser], [VehiclesMetaParser]) work identically for both
 * plain XML and binary RBF0 .meta files inside RPF7 DLC archives.
 */
object Rbf0Parser {

    private const val RBF0_MAGIC = 0x30464252 // "RBF0" LE

    private data class RbfDesc(val name: String, val type: Int)

    private sealed class RbfNode {
        data class Attr(val name: String, val value: String)
        data class Structure(
            val name: String,
            var pendingAttributes: Int = 0,
            val attributes: MutableList<Attr> = mutableListOf(),
            val children: MutableList<RbfNode> = mutableListOf()
        ) : RbfNode()

        data class Primitive(val name: String, val tag: String, val valueAttr: String) : RbfNode()
        data class StrVal(val name: String, val text: String) : RbfNode()
        data class BytesVal(val data: ByteArray) : RbfNode()
    }

    fun isRbf0(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        return bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'B'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == '0'.code.toByte()
    }

    fun toXmlBytesIfRbf0(bytes: ByteArray): ByteArray {
        if (!isRbf0(bytes)) return bytes
        val root = decodeRoot(bytes) ?: return bytes
        val sb = StringBuilder(bytes.size * 2)
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        appendXml(root, sb, 0)
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    private fun decodeRoot(bytes: ByteArray): RbfNode.Structure? {
        return try {
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            if (bb.int != RBF0_MAGIC) return null

            val descriptors = mutableListOf<RbfDesc>()
            val stack = ArrayDeque<RbfNode.Structure>()
            var root: RbfNode.Structure? = null

            while (bb.hasRemaining()) {
                val descIndex = bb.get().toInt() and 0xFF
                if (descIndex == 0xFF) {
                    if (!bb.hasRemaining()) break
                    val marker = bb.get().toInt() and 0xFF
                    if (marker != 0xFF) break
                    if (stack.isNotEmpty()) {
                        stack.removeLast()
                        if (stack.isEmpty()) break
                    } else {
                        break
                    }
                    continue
                }
                if (descIndex == 0xFD) {
                    if (!bb.hasRemaining()) break
                    val marker = bb.get().toInt() and 0xFF
                    if (marker != 0xFF || bb.remaining() < 4) break
                    val dataLen = bb.int
                    if (dataLen < 0 || dataLen > bb.remaining()) break
                    val raw = ByteArray(dataLen)
                    bb.get(raw)
                    stack.lastOrNull()?.children?.add(RbfNode.BytesVal(raw))
                    continue
                }

                if (!bb.hasRemaining()) break
                val dataType = bb.get().toInt() and 0xFF
                val desc = if (descIndex == descriptors.size) {
                    if (bb.remaining() < 2) break
                    val nameLen = bb.short.toInt() and 0xFFFF
                    if (nameLen > bb.remaining()) break
                    val nameBytes = ByteArray(nameLen)
                    bb.get(nameBytes)
                    val d = RbfDesc(String(nameBytes, Charsets.UTF_8), dataType)
                    descriptors.add(d)
                    d
                } else if (descIndex < descriptors.size) {
                    descriptors[descIndex]
                } else {
                    break
                }

                val current = stack.lastOrNull()
                when (dataType) {
                    0x00 -> {
                        if (bb.remaining() < 6) break
                        val pending = bb.short.toInt() and 0xFFFF
                        bb.short // unknown1
                        bb.short // unknown2
                        val s = RbfNode.Structure(name = desc.name, pendingAttributes = pending)
                        if (root == null) root = s
                        current?.children?.add(s)
                        stack.addLast(s)
                    }
                    0x10 -> {
                        if (bb.remaining() < 4) break
                        val v = bb.int
                        if (current != null && current.pendingAttributes > 0) {
                            current.pendingAttributes--
                            current.attributes.add(RbfNode.Attr(desc.name, v.toString()))
                        } else {
                            current?.children?.add(RbfNode.Primitive(desc.name, "int", v.toString()))
                        }
                    }
                    0x20 -> {
                        if (current != null && current.pendingAttributes > 0) {
                            current.pendingAttributes--
                            current.attributes.add(RbfNode.Attr(desc.name, "true"))
                        } else {
                            current?.children?.add(RbfNode.Primitive(desc.name, "bool", "true"))
                        }
                    }
                    0x30 -> {
                        if (current != null && current.pendingAttributes > 0) {
                            current.pendingAttributes--
                            current.attributes.add(RbfNode.Attr(desc.name, "false"))
                        } else {
                            current?.children?.add(RbfNode.Primitive(desc.name, "bool", "false"))
                        }
                    }
                    0x40 -> {
                        if (bb.remaining() < 4) break
                        val f = bb.float
                        val fStr = String.format(Locale.US, "%.6f", f)
                        if (current != null && current.pendingAttributes > 0) {
                            current.pendingAttributes--
                            current.attributes.add(RbfNode.Attr(desc.name, fStr))
                        } else {
                            current?.children?.add(RbfNode.Primitive(desc.name, "float", fStr))
                        }
                    }
                    0x50 -> {
                        if (bb.remaining() < 12) break
                        val x = bb.float
                        val y = bb.float
                        val z = bb.float
                        val valStr = String.format(Locale.US, "%.6f %.6f %.6f", x, y, z)
                        if (current != null && current.pendingAttributes > 0) {
                            current.pendingAttributes--
                            current.attributes.add(RbfNode.Attr(desc.name, valStr))
                        } else {
                            current?.children?.add(
                                RbfNode.Structure(
                                    name = desc.name,
                                    attributes = mutableListOf(
                                        RbfNode.Attr("x", String.format(Locale.US, "%.6f", x)),
                                        RbfNode.Attr("y", String.format(Locale.US, "%.6f", y)),
                                        RbfNode.Attr("z", String.format(Locale.US, "%.6f", z))
                                    )
                                )
                            )
                        }
                    }
                    0x60 -> {
                        if (bb.remaining() < 2) break
                        val len = bb.short.toInt() and 0xFFFF
                        if (len > bb.remaining()) break
                        val rawStr = ByteArray(len)
                        bb.get(rawStr)
                        val str = String(rawStr, Charsets.UTF_8)
                        if (current != null && current.pendingAttributes > 0) {
                            current.pendingAttributes--
                            current.attributes.add(RbfNode.Attr(desc.name, str))
                        } else {
                            current?.children?.add(RbfNode.StrVal(desc.name, str))
                        }
                    }
                    else -> break
                }
            }
            root
        } catch (_: Exception) {
            null
        }
    }

    private fun appendXml(node: RbfNode.Structure, sb: StringBuilder, indent: Int) {
        val pad = "  ".repeat(indent)
        val safeName = sanitizeTag(node.name)
        sb.append(pad).append('<').append(safeName)
        for (attr in node.attributes) {
            sb.append(' ').append(sanitizeTag(attr.name)).append("=\"").append(escapeXml(attr.value)).append('"')
        }
        val contentType = node.attributes.firstOrNull { it.name.equals("content", ignoreCase = true) }?.value.orEmpty()
        if (node.children.isEmpty()) {
            sb.append("/>\n")
            return
        }
        if (node.children.size == 1 && node.children[0] is RbfNode.BytesVal) {
            val bv = node.children[0] as RbfNode.BytesVal
            sb.append('>')
            if (contentType.equals("char_array", ignoreCase = true) || !isPrintableAscii(bv.data)) {
                sb.append(bv.data.joinToString(" ") { (it.toInt() and 0xFF).toString() })
            } else {
                val trimmed = bv.data.dropLastWhile { it == 0.toByte() }.toByteArray()
                sb.append(escapeXml(String(trimmed, Charsets.UTF_8)))
            }
            sb.append("</").append(safeName).append(">\n")
            return
        }
        sb.append(">\n")
        for (child in node.children) {
            when (child) {
                is RbfNode.Structure -> appendXml(child, sb, indent + 1)
                is RbfNode.Primitive -> {
                    sb.append(pad).append("  <").append(sanitizeTag(child.name))
                        .append(" value=\"").append(escapeXml(child.valueAttr)).append("\"/>\n")
                }
                is RbfNode.StrVal -> {
                    sb.append(pad).append("  <").append(sanitizeTag(child.name)).append('>')
                        .append(escapeXml(child.text))
                        .append("</").append(sanitizeTag(child.name)).append(">\n")
                }
                is RbfNode.BytesVal -> {
                    if (isPrintableAscii(child.data)) {
                        val trimmed = child.data.dropLastWhile { it == 0.toByte() }.toByteArray()
                        sb.append(escapeXml(String(trimmed, Charsets.UTF_8)))
                    } else {
                        sb.append(child.data.joinToString(" ") { (it.toInt() and 0xFF).toString() })
                    }
                }
            }
        }
        sb.append(pad).append("</").append(safeName).append(">\n")
    }

    private fun isPrintableAscii(data: ByteArray): Boolean {
        if (data.isEmpty()) return true
        for (b in data) {
            val c = b.toInt() and 0xFF
            if (c == 0) continue
            if (c != 9 && c != 10 && c != 13 && (c < 0x20 || c > 0x7E)) return false
        }
        return true
    }

    private fun sanitizeTag(raw: String): String {
        val clean = raw.trim().replace(Regex("[^A-Za-z0-9_.:-]"), "_")
        return if (clean.isEmpty() || clean[0].isDigit()) "_$clean" else clean
    }

    private fun escapeXml(raw: String): String {
        return buildString(raw.length) {
            for (ch in raw) {
                when (ch) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    '\'' -> append("&apos;")
                    else -> append(ch)
                }
            }
        }
    }
}
