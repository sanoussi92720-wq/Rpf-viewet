package com.example.rpf

enum class RpfEncryption(val code: UInt, val label: String) {
    NONE(0x00000000u, "NONE"),
    OPEN(0x4E45504Fu, "OPEN"),
    AES(0x0FFFFFF9u, "AES-256"),
    NG(0x0FEFFFFFu, "Rockstar NG"),
    UNKNOWN(0xFFFFFFFFu, "Unknown");

    companion object {
        fun fromCode(code: UInt): RpfEncryption = entries.firstOrNull { it.code == code } ?: UNKNOWN
    }
}

data class RpfHeader(
    val magic: UInt,
    val entryCount: Int,
    val namesLength: Int,
    val encryption: RpfEncryption,
    val rawEncryptionFlag: UInt
)

sealed class RpfEntry {
    abstract val index: Int
    abstract val name: String
    abstract val path: String

    data class Directory(
        override val index: Int,
        override val name: String,
        override val path: String,
        val entriesIndex: Int,
        val entriesCount: Int
    ) : RpfEntry()

    data class BinaryFile(
        override val index: Int,
        override val name: String,
        override val path: String,
        val compressedSize: Int,
        val fileOffsetBytes: Long,
        val uncompressedSize: Long,
        val encryptionType: Int
    ) : RpfEntry() {
        val isCompressed: Boolean get() = compressedSize > 0
    }

    data class ResourceFile(
        override val index: Int,
        override val name: String,
        override val path: String,
        val compressedSize: Int,
        val fileOffsetBytes: Long,
        val systemFlags: UInt,
        val graphicsFlags: UInt,
        val systemSize: Int,
        val graphicsSize: Int,
        val version: Int
    ) : RpfEntry()
}

data class Rsc7Header(
    val magic: UInt,
    val version: Int,
    val systemFlags: UInt,
    val graphicsFlags: UInt,
    val systemSize: Int,
    val graphicsSize: Int
)

data class Rsc7Payload(
    val header: Rsc7Header,
    val systemData: ByteArray,
    val graphicsData: ByteArray
)

sealed class RpfException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class InvalidMagic(foundHex: String) :
        RpfException("Invalid RPF7 archive header (expected RPF7, found $foundHex)")

    class CorruptedArchive(detail: String, cause: Throwable? = null) :
        RpfException("Corrupted RPF7 archive: $detail", cause)

    class EncryptedArchive(val encryption: RpfEncryption) :
        RpfException("Archive uses ${encryption.label} encryption. Local key or server-side processing is required.")

    class EntryNotFound(path: String) :
        RpfException("Entry not found inside RPF archive: $path")
}

object Rsc7Flags {
    fun getSizeFromFlags(flags: UInt): Int {
        val s0 = ((flags shr 27) and 0x1u).toInt() shl 0
        val s1 = ((flags shr 26) and 0x1u).toInt() shl 1
        val s2 = ((flags shr 25) and 0x1u).toInt() shl 2
        val s3 = ((flags shr 24) and 0x1u).toInt() shl 3
        val s4 = ((flags shr 17) and 0x7Fu).toInt() shl 4
        val s5 = ((flags shr 11) and 0x3Fu).toInt() shl 5
        val s6 = ((flags shr 7) and 0xFu).toInt() shl 6
        val s7 = ((flags shr 5) and 0x3u).toInt() shl 7
        val s8 = ((flags shr 4) and 0x1u).toInt() shl 8
        val ss = (flags and 0xFu).toInt()
        val baseSize = 0x200 shl ss
        return baseSize * (s0 + s1 + s2 + s3 + s4 + s5 + s6 + s7 + s8)
    }

    fun getVersionFromFlags(systemFlags: UInt, graphicsFlags: UInt): Int {
        val s = ((systemFlags shr 28) and 0xFu).toInt()
        val g = ((graphicsFlags shr 28) and 0xFu).toInt()
        return (s shl 4) or g
    }
}
