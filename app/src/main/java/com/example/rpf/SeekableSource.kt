package com.example.rpf

import android.os.ParcelFileDescriptor
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/**
 * Random-access binary source so large dlc.rpf packages (50-500+ MB) can be
 * inspected and extracted slice-by-slice without loading the full archive into RAM.
 */
interface SeekableSource : Closeable {
    val size: Long
    fun readAt(offset: Long, length: Int): ByteArray
    fun readAt(offset: Long, buffer: ByteArray, dstOffset: Int, length: Int): Int
}

class ByteArraySeekableSource(private val data: ByteArray) : SeekableSource {
    override val size: Long get() = data.size.toLong()

    override fun readAt(offset: Long, length: Int): ByteArray {
        val safeLen = length.coerceAtMost((size - offset).coerceAtLeast(0L).toInt())
        val out = ByteArray(safeLen)
        if (safeLen > 0) {
            System.arraycopy(data, offset.toInt(), out, 0, safeLen)
        }
        return out
    }

    override fun readAt(offset: Long, buffer: ByteArray, dstOffset: Int, length: Int): Int {
        val safeLen = length.coerceAtMost((size - offset).coerceAtLeast(0L).toInt())
        if (safeLen > 0) {
            System.arraycopy(data, offset.toInt(), buffer, dstOffset, safeLen)
        }
        return safeLen
    }

    override fun close() = Unit
}

class FileSeekableSource(file: File) : SeekableSource {
    private val raf = RandomAccessFile(file, "r")
    private val channel: FileChannel = raf.channel
    override val size: Long = channel.size()

    override fun readAt(offset: Long, length: Int): ByteArray {
        val safeLen = length.coerceAtMost((size - offset).coerceAtLeast(0L).toInt())
        val out = ByteArray(safeLen)
        readAt(offset, out, 0, safeLen)
        return out
    }

    @Synchronized
    override fun readAt(offset: Long, buffer: ByteArray, dstOffset: Int, length: Int): Int {
        if (offset < 0 || offset >= size || length <= 0) return 0
        val safeLen = length.coerceAtMost((size - offset).toInt())
        val bb = ByteBuffer.wrap(buffer, dstOffset, safeLen)
        var pos = offset
        var total = 0
        while (total < safeLen) {
            val read = channel.read(bb, pos)
            if (read <= 0) break
            pos += read
            total += read
        }
        return total
    }

    override fun close() {
        runCatching { channel.close() }
        runCatching { raf.close() }
    }
}

class SafFileSeekableSource(private val pfd: ParcelFileDescriptor) : SeekableSource {
    private val fis = FileInputStream(pfd.fileDescriptor)
    private val channel: FileChannel = fis.channel
    override val size: Long = channel.size()

    override fun readAt(offset: Long, length: Int): ByteArray {
        val safeLen = length.coerceAtMost((size - offset).coerceAtLeast(0L).toInt())
        val out = ByteArray(safeLen)
        readAt(offset, out, 0, safeLen)
        return out
    }

    @Synchronized
    override fun readAt(offset: Long, buffer: ByteArray, dstOffset: Int, length: Int): Int {
        if (offset < 0 || offset >= size || length <= 0) return 0
        val safeLen = length.coerceAtMost((size - offset).toInt())
        val bb = ByteBuffer.wrap(buffer, dstOffset, safeLen)
        var pos = offset
        var total = 0
        while (total < safeLen) {
            val read = channel.read(bb, pos)
            if (read <= 0) break
            pos += read
            total += read
        }
        return total
    }

    override fun close() {
        runCatching { channel.close() }
        runCatching { fis.close() }
        runCatching { pfd.close() }
    }
}

class SubRangeSeekableSource(
    private val parent: SeekableSource,
    private val baseOffset: Long,
    override val size: Long
) : SeekableSource {
    override fun readAt(offset: Long, length: Int): ByteArray {
        val safeLen = length.coerceAtMost((size - offset).coerceAtLeast(0L).toInt())
        return parent.readAt(baseOffset + offset, safeLen)
    }

    override fun readAt(offset: Long, buffer: ByteArray, dstOffset: Int, length: Int): Int {
        if (offset < 0 || offset >= size || length <= 0) return 0
        val safeLen = length.coerceAtMost((size - offset).toInt())
        return parent.readAt(baseOffset + offset, buffer, dstOffset, safeLen)
    }

    override fun close() = Unit
}
