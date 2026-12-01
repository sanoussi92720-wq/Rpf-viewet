package com.example.rpf

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Virtual-address-aware binary reader for GTA V PC RSC7 resource files (.yft, .ytd, .ydr).
 * Translates 0x50000000 (System/Virtual) and 0x60000000 (Graphics/Physical) RAGE pointers.
 */
class ResourceDataReader(private val payload: Rsc7Payload) {
    private val sys = payload.systemData
    private val gfx = payload.graphicsData
    private val posStack = ArrayDeque<Long>()

    var currentAddress: Long = SYSTEM_BASE
        private set

    fun isValidPointer(ptr: Long): Boolean {
        return when {
            ptr in SYSTEM_BASE until (SYSTEM_BASE + sys.size) -> true
            ptr in GRAPHICS_BASE until (GRAPHICS_BASE + gfx.size) -> true
            else -> false
        }
    }

    fun seek(address: Long) {
        currentAddress = address
    }

    fun pushSeek(address: Long) {
        posStack.addLast(currentAddress)
        currentAddress = address
    }

    fun pop() {
        if (posStack.isNotEmpty()) {
            currentAddress = posStack.removeLast()
        }
    }

    fun skip(bytes: Long) {
        currentAddress += bytes
    }

    fun readBytes(count: Int): ByteArray {
        val (arr, offset) = resolve(currentAddress, count)
        val out = arr.copyOfRange(offset, offset + count)
        currentAddress += count
        return out
    }

    fun readByte(): Byte {
        val (arr, offset) = resolve(currentAddress, 1)
        currentAddress += 1
        return arr[offset]
    }

    fun readUByte(): Int = readByte().toInt() and 0xFF

    fun readShort(): Short {
        val (arr, offset) = resolve(currentAddress, 2)
        currentAddress += 2
        return ByteBuffer.wrap(arr, offset, 2).order(ByteOrder.LITTLE_ENDIAN).short
    }

    fun readUShort(): Int = readShort().toInt() and 0xFFFF

    fun readInt(): Int {
        val (arr, offset) = resolve(currentAddress, 4)
        currentAddress += 4
        return ByteBuffer.wrap(arr, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int
    }

    fun readUInt(): UInt = readInt().toUInt()

    fun readLong(): Long {
        val (arr, offset) = resolve(currentAddress, 8)
        currentAddress += 8
        return ByteBuffer.wrap(arr, offset, 8).order(ByteOrder.LITTLE_ENDIAN).long
    }

    fun readPointer(): Long = readLong()

    fun readFloat(): Float {
        val (arr, offset) = resolve(currentAddress, 4)
        currentAddress += 4
        return ByteBuffer.wrap(arr, offset, 4).order(ByteOrder.LITTLE_ENDIAN).float
    }

    fun readStringAt(ptr: Long): String {
        if (!isValidPointer(ptr)) return ""
        val (arr, start) = resolve(ptr, 1)
        var end = start
        while (end < arr.size && arr[end] != 0.toByte() && (end - start) < 512) {
            end++
        }
        return String(arr, start, end - start, Charsets.UTF_8)
    }

    fun readBytesAt(ptr: Long, count: Int): ByteArray {
        if (count <= 0 || !isValidPointer(ptr)) return ByteArray(0)
        val (arr, start) = resolve(ptr, count)
        val safeEnd = (start + count).coerceAtMost(arr.size)
        return arr.copyOfRange(start, safeEnd)
    }

    fun readUIntArrayAt(ptr: Long, count: Int): UIntArray {
        if (count <= 0 || !isValidPointer(ptr)) return UIntArray(0)
        val (arr, start) = resolve(ptr, count * 4)
        val bb = ByteBuffer.wrap(arr, start, (count * 4).coerceAtMost(arr.size - start))
            .order(ByteOrder.LITTLE_ENDIAN)
        val actualCount = bb.remaining() / 4
        return UIntArray(actualCount) { bb.int.toUInt() }
    }

    fun readPointerArrayAt(ptr: Long, count: Int): LongArray {
        if (count <= 0 || !isValidPointer(ptr)) return LongArray(0)
        val (arr, start) = resolve(ptr, count * 8)
        val bb = ByteBuffer.wrap(arr, start, (count * 8).coerceAtMost(arr.size - start))
            .order(ByteOrder.LITTLE_ENDIAN)
        val actualCount = bb.remaining() / 8
        return LongArray(actualCount) { bb.long }
    }

    data class ResourceList64(val pointer: Long, val count: Int, val size: Int)

    fun readResourceList64(): ResourceList64 {
        val ptr = readPointer()
        val count = readUShort()
        val size = readUShort()
        skip(4) // 8-byte alignment padding in 64-bit RAGE pgArray/ResourceSimpleList64
        return ResourceList64(ptr, count, size)
    }

    private fun resolve(address: Long, minBytes: Int): Pair<ByteArray, Int> {
        return when {
            address >= GRAPHICS_BASE -> {
                val off = (address - GRAPHICS_BASE).toInt()
                if (off < 0 || off >= gfx.size) {
                    throw RpfException.CorruptedArchive("Graphics pointer out of bounds: 0x${address.toString(16)}")
                }
                gfx to off
            }
            address >= SYSTEM_BASE -> {
                val off = (address - SYSTEM_BASE).toInt()
                if (off < 0 || off >= sys.size) {
                    throw RpfException.CorruptedArchive("System pointer out of bounds: 0x${address.toString(16)}")
                }
                sys to off
            }
            else -> throw RpfException.CorruptedArchive("Invalid RAGE virtual address: 0x${address.toString(16)}")
        }
    }

    companion object {
        const val SYSTEM_BASE = 0x50000000L
        const val GRAPHICS_BASE = 0x60000000L

        fun halfToFloat(bits: Int): Float {
            val h = bits and 0xFFFF
            val sign = (h and 0x8000) shl 16
            var exp = (h ushr 10) and 0x1F
            var mant = h and 0x3FF

            if (exp == 0) {
                if (mant == 0) {
                    return java.lang.Float.intBitsToFloat(sign)
                }
                while ((mant and 0x400) == 0) {
                    mant = mant shl 1
                    exp--
                }
                exp++
                mant = mant and 0x3FF.inv()
            } else if (exp == 31) {
                return if (mant == 0) {
                    java.lang.Float.intBitsToFloat(sign or 0x7F800000)
                } else {
                    java.lang.Float.intBitsToFloat(sign or 0x7FC00000 or (mant shl 13))
                }
            }
            exp += 127 - 15
            return java.lang.Float.intBitsToFloat(sign or (exp shl 23) or (mant shl 13))
        }
    }
}
