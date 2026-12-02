package com.example.rpf

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * Native GTA V RPF7 archive parser supporting header validation, directory hierarchy traversal,
 * binary entry decompression, RSC7 resource entry extraction, optional AES-256 ECB decryption,
 * and nested RPF archives.
 */
class Rpf7Archive private constructor(
    private val source: SeekableSource,
    val header: RpfHeader,
    val entries: List<RpfEntry>,
    private val aesKey: ByteArray?
) : Closeable {

    val fileEntries: List<RpfEntry> get() = entries.filter { it !is RpfEntry.Directory }

    fun findByName(fileName: String): List<RpfEntry> {
        val target = fileName.lowercase()
        return entries.filter { it.name.lowercase() == target }
    }

    fun findByExtension(extWithDot: String): List<RpfEntry> {
        val ext = extWithDot.lowercase()
        return entries.filter { it !is RpfEntry.Directory && it.name.lowercase().endsWith(ext) }
    }

    fun extractBinary(entry: RpfEntry.BinaryFile): ByteArray {
        val rawSizeOnDisk = if (entry.compressedSize == 0xFFFFFF || entry.compressedSize <= 0) {
            if (entry.isCompressed) {
                (source.size - entry.fileOffsetBytes).coerceAtMost(128L * 1024L * 1024L).toInt()
            } else {
                entry.uncompressedSize.coerceAtMost(128L * 1024L * 1024L).toInt()
            }
        } else {
            entry.compressedSize
        }

        if (entry.encryptionType != 0) {
            when (header.encryption) {
                RpfEncryption.AES -> {
                    val key = aesKey ?: throw RpfException.EncryptedArchive(RpfEncryption.AES)
                    val raw = source.readAt(entry.fileOffsetBytes, rawSizeOnDisk)
                    val decrypted = decryptAesEcb(raw, key)
                    return if (entry.isCompressed) inflateRaw(decrypted, entry.uncompressedSize.toInt()) else decrypted
                }
                RpfEncryption.NG -> throw RpfException.EncryptedArchive(RpfEncryption.NG)
                else -> Unit
            }
        }

        return if (entry.isCompressed) {
            val raw = source.readAt(entry.fileOffsetBytes, rawSizeOnDisk)
            if (raw.isEmpty()) throw RpfException.CorruptedArchive("Empty compressed payload for ${entry.path}")
            inflateRaw(raw, entry.uncompressedSize.toInt().coerceAtLeast(raw.size * 2))
        } else {
            val sizeInt = entry.uncompressedSize.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            if (sizeInt < 0 || entry.fileOffsetBytes + sizeInt > source.size) {
                throw RpfException.CorruptedArchive("Binary entry out of bounds: ${entry.path}")
            }
            source.readAt(entry.fileOffsetBytes, sizeInt)
        }
    }

    fun extractResource(entry: RpfEntry.ResourceFile): Rsc7Payload {
        val maxOnDisk = if (entry.compressedSize == 0xFFFFFF || entry.compressedSize <= 0) {
            (source.size - entry.fileOffsetBytes).coerceAtMost(64L * 1024L * 1024L).toInt()
        } else {
            entry.compressedSize
        }
        if (maxOnDisk <= 0 || entry.fileOffsetBytes < 0 || entry.fileOffsetBytes >= source.size) {
            throw RpfException.CorruptedArchive("Resource entry offset out of bounds: ${entry.path}")
        }

        var rawChunk = source.readAt(entry.fileOffsetBytes, maxOnDisk)
        if (rawChunk.size < 16) {
            throw RpfException.CorruptedArchive("Resource entry truncated (<16 bytes): ${entry.path}")
        }

        fun hasRsc7Header(buf: ByteArray): Boolean =
            buf.size >= 16 &&
                buf[0] == 'R'.code.toByte() &&
                buf[1] == 'S'.code.toByte() &&
                buf[2] == 'C'.code.toByte() &&
                buf[3] == '7'.code.toByte()

        var hasRsc7Magic = hasRsc7Header(rawChunk)
        if (!hasRsc7Magic && header.encryption == RpfEncryption.AES && aesKey != null) {
            val maybeDecrypted = decryptAesEcb(rawChunk, aesKey)
            if (hasRsc7Header(maybeDecrypted)) {
                rawChunk = maybeDecrypted
                hasRsc7Magic = true
            }
        }

        val headerBuf = ByteBuffer.wrap(rawChunk, 0, 16).order(ByteOrder.LITTLE_ENDIAN)
        val rscHeader: Rsc7Header
        val compressedOffset: Int

        if (hasRsc7Magic) {
            val magic = headerBuf.int.toUInt()
            val version = headerBuf.int
            val sysFlags = headerBuf.int.toUInt()
            val gfxFlags = headerBuf.int.toUInt()
            val sysSize = Rsc7Flags.getSizeFromFlags(sysFlags)
            val gfxSize = Rsc7Flags.getSizeFromFlags(gfxFlags)
            rscHeader = Rsc7Header(magic, version, sysFlags, gfxFlags, sysSize, gfxSize)
            compressedOffset = 16
        } else {
            rscHeader = Rsc7Header(
                magic = RSC7_MAGIC,
                version = entry.version,
                systemFlags = entry.systemFlags,
                graphicsFlags = entry.graphicsFlags,
                systemSize = entry.systemSize,
                graphicsSize = entry.graphicsSize
            )
            compressedOffset = 0
        }

        val expectedTotal = rscHeader.systemSize + rscHeader.graphicsSize
        val compressedSlice = if (compressedOffset == 0) {
            rawChunk
        } else {
            rawChunk.copyOfRange(compressedOffset, rawChunk.size)
        }

        val inflated = try {
            inflateRaw(
                compressed = compressedSlice,
                expectedSize = expectedTotal.coerceAtLeast(compressedSlice.size * 2)
            )
        } catch (inflateErr: Exception) {
            val key = aesKey
            val aesDecrypted = if (header.encryption == RpfEncryption.AES && key != null) {
                runCatching {
                    val dec = decryptAesEcb(compressedSlice, key)
                    inflateRaw(dec, expectedTotal.coerceAtLeast(dec.size * 2))
                }.getOrNull()
            } else null

            when {
                aesDecrypted != null -> aesDecrypted
                expectedTotal > 0 && compressedSlice.size >= expectedTotal -> compressedSlice
                else -> throw inflateErr
            }
        }

        val sysSize = rscHeader.systemSize.coerceAtMost(inflated.size)
        val gfxEnd = (sysSize + rscHeader.graphicsSize).coerceAtMost(inflated.size)
        val systemData = inflated.copyOfRange(0, sysSize)
        val graphicsData = if (gfxEnd > sysSize) inflated.copyOfRange(sysSize, gfxEnd) else ByteArray(0)

        return Rsc7Payload(rscHeader, systemData, graphicsData)
    }

    /**
     * Opens a nested .rpf archive (e.g., vehicles.rpf inside dlc.rpf).
     * Uncompressed nested RPFs are streamed zero-copy via SubRangeSeekableSource.
     * Compressed nested RPFs are inflated to a temp cache file to avoid holding huge buffers in RAM.
     */
    fun openNestedRpf(entry: RpfEntry.BinaryFile, cacheDir: File): Rpf7Archive {
        return if (!entry.isCompressed && entry.encryptionType == 0) {
            val sub = SubRangeSeekableSource(source, entry.fileOffsetBytes, entry.uncompressedSize)
            open(sub, aesKey)
        } else {
            val bytes = extractBinary(entry)
            if (bytes.size > 4 * 1024 * 1024) {
                cacheDir.mkdirs()
                val tmp = File.createTempFile("rpf_nested_", ".rpf", cacheDir)
                FileOutputStream(tmp).use { it.write(bytes) }
                val fileSource = FileSeekableSource(tmp)
                open(fileSource, aesKey)
            } else {
                open(ByteArraySeekableSource(bytes), aesKey)
            }
        }
    }

    override fun close() {
        source.close()
    }

    companion object {
        const val RPF7_MAGIC: UInt = 0x52504637u // ASCII 'RPF7' in big-endian, 0x37465052 in LE
        const val RPF7_MAGIC_LE: UInt = 0x37465052u
        const val RSC7_MAGIC: UInt = 0x37435352u
        private const val DIRECTORY_MARKER: UInt = 0x7FFFFF00u
        private const val MAX_ENTRIES = 500_000
        private const val MAX_NAMES_BYTES = 50 * 1024 * 1024

        fun open(source: SeekableSource, aesKey: ByteArray? = null): Rpf7Archive {
            if (source.size < 16L) {
                throw RpfException.CorruptedArchive("File too small (${source.size} bytes) to be an RPF7 archive")
            }

            val hdrBytes = source.readAt(0L, 16)
            val isRpf7Ascii = hdrBytes[0] == 'R'.code.toByte() &&
                hdrBytes[1] == 'P'.code.toByte() &&
                hdrBytes[2] == 'F'.code.toByte() &&
                hdrBytes[3] == '7'.code.toByte()
            val hdr = ByteBuffer.wrap(hdrBytes).order(ByteOrder.LITTLE_ENDIAN)
            val magic = hdr.int.toUInt()
            if (!isRpf7Ascii && magic != RPF7_MAGIC_LE && magic != RPF7_MAGIC) {
                val hex = "0x%08X".format(magic.toInt())
                throw RpfException.InvalidMagic(hex)
            }

            val entryCount = hdr.int
            val namesLength = hdr.int
            val rawEncFlag = hdr.int.toUInt()
            val encryption = RpfEncryption.fromCode(rawEncFlag)

            if (entryCount <= 0 || entryCount > MAX_ENTRIES) {
                throw RpfException.CorruptedArchive("Invalid entry count: $entryCount")
            }
            if (namesLength <= 0 || namesLength > MAX_NAMES_BYTES) {
                throw RpfException.CorruptedArchive("Invalid names table length: $namesLength")
            }

            val entriesTableBytesLen = entryCount * 16
            val tocEnd = 16L + entriesTableBytesLen + namesLength
            if (tocEnd > source.size) {
                throw RpfException.CorruptedArchive("TOC exceeds archive size ($tocEnd > ${source.size})")
            }

            var rawEntries = source.readAt(16L, entriesTableBytesLen)
            var rawNames = source.readAt(16L + entriesTableBytesLen, namesLength)

            when (encryption) {
                RpfEncryption.NONE, RpfEncryption.OPEN -> Unit
                RpfEncryption.AES -> {
                    val key = aesKey ?: throw RpfException.EncryptedArchive(RpfEncryption.AES)
                    rawEntries = decryptAesEcb(rawEntries, key)
                    rawNames = decryptAesEcb(rawNames, key)
                }
                RpfEncryption.NG -> throw RpfException.EncryptedArchive(RpfEncryption.NG)
                RpfEncryption.UNKNOWN -> throw RpfException.EncryptedArchive(RpfEncryption.UNKNOWN)
            }

            val parsedRaw = parseRawEntries(rawEntries, rawNames, entryCount)
            val resolvedEntries = buildHierarchyPaths(parsedRaw)

            return Rpf7Archive(
                source = source,
                header = RpfHeader(magic, entryCount, namesLength, encryption, rawEncFlag),
                entries = resolvedEntries,
                aesKey = aesKey
            )
        }

        private fun parseRawEntries(
            rawEntries: ByteArray,
            rawNames: ByteArray,
            entryCount: Int
        ): List<RpfEntry> {
            val list = ArrayList<RpfEntry>(entryCount)
            val bb = ByteBuffer.wrap(rawEntries).order(ByteOrder.LITTLE_ENDIAN)

            for (i in 0 until entryCount) {
                val base = i * 16
                val w0 = bb.getInt(base).toUInt()
                val w1 = bb.getInt(base + 4).toUInt()
                val w2 = bb.getInt(base + 8).toUInt()
                val w3 = bb.getInt(base + 12).toUInt()

                val nameOffset = (w0 and 0xFFFFu).toInt()
                val name = readNullTerminatedAscii(rawNames, nameOffset)

                if (w1 == DIRECTORY_MARKER) {
                    list.add(
                        RpfEntry.Directory(
                            index = i,
                            name = name,
                            path = name,
                            entriesIndex = w2.toInt(),
                            entriesCount = w3.toInt()
                        )
                    )
                } else if ((w1 and 0x80000000u) == 0u) {
                    // Binary file entry
                    val fileSize = (((rawEntries[base + 2].toInt() and 0xFF)) or
                        ((rawEntries[base + 3].toInt() and 0xFF) shl 8) or
                        ((rawEntries[base + 4].toInt() and 0xFF) shl 16))
                    val blockOffset = (((rawEntries[base + 5].toInt() and 0xFF)) or
                        ((rawEntries[base + 6].toInt() and 0xFF) shl 8) or
                        ((rawEntries[base + 7].toInt() and 0xFF) shl 16)) and 0x7FFFFF
                    list.add(
                        RpfEntry.BinaryFile(
                            index = i,
                            name = name,
                            path = name,
                            compressedSize = fileSize,
                            fileOffsetBytes = blockOffset.toLong() * 512L,
                            uncompressedSize = w2.toLong() and 0xFFFFFFFFL,
                            encryptionType = w3.toInt()
                        )
                    )
                } else {
                    // Resource file entry (RSC7)
                    val fileSize = (((rawEntries[base + 2].toInt() and 0xFF)) or
                        ((rawEntries[base + 3].toInt() and 0xFF) shl 8) or
                        ((rawEntries[base + 4].toInt() and 0xFF) shl 16))
                    val blockOffset = (((rawEntries[base + 5].toInt() and 0xFF)) or
                        ((rawEntries[base + 6].toInt() and 0xFF) shl 8) or
                        ((rawEntries[base + 7].toInt() and 0xFF) shl 16)) and 0x7FFFFF
                    val sysFlags = w2
                    val gfxFlags = w3
                    list.add(
                        RpfEntry.ResourceFile(
                            index = i,
                            name = name,
                            path = name,
                            compressedSize = fileSize,
                            fileOffsetBytes = blockOffset.toLong() * 512L,
                            systemFlags = sysFlags,
                            graphicsFlags = gfxFlags,
                            systemSize = Rsc7Flags.getSizeFromFlags(sysFlags),
                            graphicsSize = Rsc7Flags.getSizeFromFlags(gfxFlags),
                            version = Rsc7Flags.getVersionFromFlags(sysFlags, gfxFlags)
                        )
                    )
                }
            }
            return list
        }

        private fun buildHierarchyPaths(raw: List<RpfEntry>): List<RpfEntry> {
            if (raw.isEmpty()) return raw
            val resolved = raw.toMutableList()
            val visited = BooleanArray(raw.size)

            fun walk(dirIdx: Int, parentPath: String) {
                if (dirIdx < 0 || dirIdx >= raw.size || visited[dirIdx]) return
                visited[dirIdx] = true
                val dir = raw[dirIdx] as? RpfEntry.Directory ?: return
                val start = dir.entriesIndex
                val end = (start + dir.entriesCount).coerceAtMost(raw.size)
                for (childIdx in start until end) {
                    val child = raw[childIdx]
                    val childPath = if (parentPath.isEmpty()) child.name else "$parentPath/${child.name}"
                    resolved[childIdx] = when (child) {
                        is RpfEntry.Directory -> child.copy(path = childPath)
                        is RpfEntry.BinaryFile -> child.copy(path = childPath)
                        is RpfEntry.ResourceFile -> child.copy(path = childPath)
                    }
                    if (child is RpfEntry.Directory) {
                        walk(childIdx, childPath)
                    }
                }
            }

            if (raw[0] is RpfEntry.Directory) {
                resolved[0] = (raw[0] as RpfEntry.Directory).copy(path = "")
                walk(0, "")
            }
            return resolved
        }

        private fun readNullTerminatedAscii(names: ByteArray, offset: Int): String {
            if (offset < 0 || offset >= names.size) return ""
            var end = offset
            while (end < names.size && names[end] != 0.toByte()) {
                end++
            }
            return String(names, offset, end - offset, Charsets.UTF_8)
        }

        private fun decryptAesEcb(data: ByteArray, key: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/ECB/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"))
            val alignedLen = (data.size / 16) * 16
            if (alignedLen == 0) return data
            val out = data.copyOf()
            val dec = cipher.doFinal(data, 0, alignedLen)
            System.arraycopy(dec, 0, out, 0, alignedLen)
            return out
        }

        internal fun inflateRaw(compressed: ByteArray, expectedSize: Int): ByteArray {
            return try {
                inflateWith(compressed, nowrap = true, expectedSize = expectedSize)
            } catch (_: Exception) {
                // Fallback for zlib-wrapped deflate streams
                inflateWith(compressed, nowrap = false, expectedSize = expectedSize)
            }
        }

        private fun inflateWith(compressed: ByteArray, nowrap: Boolean, expectedSize: Int): ByteArray {
            val inflater = Inflater(nowrap)
            return try {
                inflater.setInput(compressed)
                val out = ByteArrayOutputStream(expectedSize.coerceIn(256, 16 * 1024 * 1024))
                val buf = ByteArray(16384)
                while (!inflater.finished()) {
                    val count = inflater.inflate(buf)
                    if (count == 0) {
                        if (inflater.needsInput() || inflater.needsDictionary()) break
                    } else {
                        out.write(buf, 0, count)
                    }
                }
                val result = out.toByteArray()
                if (result.isEmpty() && compressed.isNotEmpty()) {
                    throw RpfException.CorruptedArchive("DEFLATE produced empty output")
                }
                result
            } finally {
                inflater.end()
            }
        }
    }
}
