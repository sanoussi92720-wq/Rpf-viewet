package com.example.ytd

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure Kotlin block-compression (BC1/DXT1, BC2/DXT3, BC3/DXT5, BC4/ATI1, BC5/ATI2, BC7)
 * and uncompressed pixel decoder + DDS container generator for GTA V YTD textures.
 */
object BcnDecoder {

    fun buildDdsContainer(
        width: Int,
        height: Int,
        mipCount: Int,
        format: RageTextureFormat,
        rawData: ByteArray
    ): ByteArray {
        val isDx10 = format == RageTextureFormat.BC7 ||
            format == RageTextureFormat.BC7_FOURCC ||
            format == RageTextureFormat.DXT7 ||
            format == RageTextureFormat.DXGI_BC7_TYPELESS ||
            format == RageTextureFormat.DXGI_BC7_UNORM ||
            format == RageTextureFormat.DXGI_BC7_SRGB
        val headerSize = if (isDx10) 148 else 128
        val bb = ByteBuffer.allocate(headerSize + rawData.size).order(ByteOrder.LITTLE_ENDIAN)

        // Magic "DDS "
        bb.putInt(0x20534444)
        bb.putInt(124) // dwSize
        bb.putInt(0x00021007) // CAPS | HEIGHT | WIDTH | PIXELFORMAT | MIPMAPCOUNT
        bb.putInt(height)
        bb.putInt(width)
        bb.putInt(rawData.size)
        bb.putInt(1) // depth
        bb.putInt(mipCount.coerceAtLeast(1))
        repeat(11) { bb.putInt(0) } // reserved1

        // DDS_PIXELFORMAT (32 bytes)
        bb.putInt(32)
        val fourCc = when (format) {
            RageTextureFormat.DXT1, RageTextureFormat.DXGI_BC1_TYPELESS, RageTextureFormat.DXGI_BC1_UNORM, RageTextureFormat.DXGI_BC1_SRGB -> 0x31545844
            RageTextureFormat.DXT2, RageTextureFormat.DXT3, RageTextureFormat.DXGI_BC2_TYPELESS, RageTextureFormat.DXGI_BC2_UNORM, RageTextureFormat.DXGI_BC2_SRGB -> 0x33545844
            RageTextureFormat.DXT4, RageTextureFormat.DXT5, RageTextureFormat.DXGI_BC3_TYPELESS, RageTextureFormat.DXGI_BC3_UNORM, RageTextureFormat.DXGI_BC3_SRGB -> 0x35545844
            RageTextureFormat.ATI1, RageTextureFormat.BC4U, RageTextureFormat.BC4S, RageTextureFormat.DXGI_BC4_TYPELESS, RageTextureFormat.DXGI_BC4_UNORM, RageTextureFormat.DXGI_BC4_SNORM -> 0x31495441
            RageTextureFormat.ATI2, RageTextureFormat.BC5U, RageTextureFormat.BC5S, RageTextureFormat.DXGI_BC5_TYPELESS, RageTextureFormat.DXGI_BC5_UNORM, RageTextureFormat.DXGI_BC5_SNORM -> 0x32495441
            RageTextureFormat.BC7, RageTextureFormat.BC7_FOURCC, RageTextureFormat.DXT7,
            RageTextureFormat.DXGI_BC7_TYPELESS, RageTextureFormat.DXGI_BC7_UNORM, RageTextureFormat.DXGI_BC7_SRGB, RageTextureFormat.DX10 -> 0x30315844
            else -> 0
        }
        if (fourCc != 0) {
            bb.putInt(0x4) // DDPF_FOURCC
            bb.putInt(fourCc)
            bb.putInt(0)
            bb.putInt(0)
            bb.putInt(0)
            bb.putInt(0)
            bb.putInt(0)
        } else {
            bb.putInt(0x41) // DDPF_RGB | DDPF_ALPHAPIXELS
            bb.putInt(0)
            bb.putInt(32)
            bb.putInt(0x00FF0000)
            bb.putInt(0x0000FF00)
            bb.putInt(0x000000FF)
            bb.putInt(0xFF000000.toInt())
        }

        bb.putInt(0x401008) // caps1: COMPLEX | TEXTURE | MIPMAP
        bb.putInt(0)
        bb.putInt(0)
        bb.putInt(0)
        bb.putInt(0)

        if (isDx10) {
            bb.putInt(98) // DXGI_FORMAT_BC7_UNORM
            bb.putInt(3)  // D3D10_RESOURCE_DIMENSION_TEXTURE2D
            bb.putInt(0)
            bb.putInt(1)
            bb.putInt(0)
        }

        bb.put(rawData)
        return bb.array()
    }

    fun calculateMipSizeBytes(
        width: Int,
        height: Int,
        format: RageTextureFormat,
        rowStride: Int = 0
    ): Int {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        val bx = (w + 3) / 4
        val by = (h + 3) / 4
        return when (format) {
            RageTextureFormat.DXT1, RageTextureFormat.DXGI_BC1_TYPELESS, RageTextureFormat.DXGI_BC1_UNORM, RageTextureFormat.DXGI_BC1_SRGB,
            RageTextureFormat.ATI1, RageTextureFormat.BC4U, RageTextureFormat.BC4S,
            RageTextureFormat.DXGI_BC4_TYPELESS, RageTextureFormat.DXGI_BC4_UNORM, RageTextureFormat.DXGI_BC4_SNORM -> bx * by * 8

            RageTextureFormat.DXT2, RageTextureFormat.DXT3, RageTextureFormat.DXGI_BC2_TYPELESS, RageTextureFormat.DXGI_BC2_UNORM, RageTextureFormat.DXGI_BC2_SRGB,
            RageTextureFormat.DXT4, RageTextureFormat.DXT5, RageTextureFormat.DXGI_BC3_TYPELESS, RageTextureFormat.DXGI_BC3_UNORM, RageTextureFormat.DXGI_BC3_SRGB,
            RageTextureFormat.ATI2, RageTextureFormat.BC5U, RageTextureFormat.BC5S,
            RageTextureFormat.DXGI_BC5_TYPELESS, RageTextureFormat.DXGI_BC5_UNORM, RageTextureFormat.DXGI_BC5_SNORM,
            RageTextureFormat.BC7, RageTextureFormat.BC7_FOURCC, RageTextureFormat.DXT7,
            RageTextureFormat.DXGI_BC7_TYPELESS, RageTextureFormat.DXGI_BC7_UNORM, RageTextureFormat.DXGI_BC7_SRGB, RageTextureFormat.DX10 -> bx * by * 16

            RageTextureFormat.A8R8G8B8, RageTextureFormat.X8R8G8B8,
            RageTextureFormat.DXGI_B8G8R8A8_TYPELESS, RageTextureFormat.DXGI_B8G8R8A8_UNORM,
            RageTextureFormat.DXGI_B8G8R8X8_TYPELESS, RageTextureFormat.DXGI_B8G8R8X8_UNORM,
            RageTextureFormat.DXGI_B8G8R8A8_SRGB, RageTextureFormat.DXGI_B8G8R8X8_SRGB,
            RageTextureFormat.A8B8G8R8, RageTextureFormat.X8B8G8R8,
            RageTextureFormat.R8G8B8A8_TYPELESS, RageTextureFormat.R8G8B8A8,
            RageTextureFormat.R8G8B8A8_SRGB, RageTextureFormat.R8G8B8A8_SNORM -> maxOf(rowStride, w * 4) * h

            RageTextureFormat.R5G6B5, RageTextureFormat.DXGI_B5G6R5_UNORM,
            RageTextureFormat.X1R5G5B5, RageTextureFormat.A1R5G5B5, RageTextureFormat.DXGI_B5G5R5A1_UNORM,
            RageTextureFormat.A4R4G4B4, RageTextureFormat.A8L8, RageTextureFormat.V8U8 -> maxOf(rowStride, w * 2) * h
            RageTextureFormat.R8G8B8 -> maxOf(rowStride, w * 3) * h
            RageTextureFormat.A8, RageTextureFormat.R8, RageTextureFormat.L8 -> maxOf(rowStride, w) * h
            RageTextureFormat.UNKNOWN -> 0
        }
    }

    fun decodeToRgba8(
        data: ByteArray,
        offset: Int,
        width: Int,
        height: Int,
        format: RageTextureFormat,
        rowStride: Int = 0
    ): ByteArray {
        val out = ByteArray(width * height * 4)
        when (format) {
            RageTextureFormat.DXT1, RageTextureFormat.DXGI_BC1_TYPELESS, RageTextureFormat.DXGI_BC1_UNORM, RageTextureFormat.DXGI_BC1_SRGB ->
                decodeBc1(data, offset, width, height, out)
            RageTextureFormat.DXT2, RageTextureFormat.DXT3, RageTextureFormat.DXGI_BC2_TYPELESS, RageTextureFormat.DXGI_BC2_UNORM, RageTextureFormat.DXGI_BC2_SRGB ->
                decodeBc2(data, offset, width, height, out)
            RageTextureFormat.DXT4, RageTextureFormat.DXT5, RageTextureFormat.DXGI_BC3_TYPELESS, RageTextureFormat.DXGI_BC3_UNORM, RageTextureFormat.DXGI_BC3_SRGB ->
                decodeBc3(data, offset, width, height, out)
            RageTextureFormat.ATI1, RageTextureFormat.BC4U, RageTextureFormat.BC4S,
            RageTextureFormat.DXGI_BC4_TYPELESS, RageTextureFormat.DXGI_BC4_UNORM, RageTextureFormat.DXGI_BC4_SNORM ->
                decodeBc4(data, offset, width, height, out)
            RageTextureFormat.ATI2, RageTextureFormat.BC5U, RageTextureFormat.BC5S,
            RageTextureFormat.DXGI_BC5_TYPELESS, RageTextureFormat.DXGI_BC5_UNORM, RageTextureFormat.DXGI_BC5_SNORM ->
                decodeBc5(data, offset, width, height, out)
            RageTextureFormat.BC7, RageTextureFormat.BC7_FOURCC, RageTextureFormat.DXT7,
            RageTextureFormat.DXGI_BC7_TYPELESS, RageTextureFormat.DXGI_BC7_UNORM, RageTextureFormat.DXGI_BC7_SRGB, RageTextureFormat.DX10 ->
                decodeBc7(data, offset, width, height, out)

            RageTextureFormat.A8R8G8B8, RageTextureFormat.X8R8G8B8,
            RageTextureFormat.DXGI_B8G8R8A8_TYPELESS, RageTextureFormat.DXGI_B8G8R8A8_UNORM,
            RageTextureFormat.DXGI_B8G8R8X8_TYPELESS, RageTextureFormat.DXGI_B8G8R8X8_UNORM,
            RageTextureFormat.DXGI_B8G8R8A8_SRGB, RageTextureFormat.DXGI_B8G8R8X8_SRGB -> {
                val stride = if (rowStride >= width * 4) rowStride else width * 4
                val opaque = format == RageTextureFormat.X8R8G8B8 ||
                    format == RageTextureFormat.DXGI_B8G8R8X8_TYPELESS ||
                    format == RageTextureFormat.DXGI_B8G8R8X8_UNORM ||
                    format == RageTextureFormat.DXGI_B8G8R8X8_SRGB
                for (y in 0 until height) {
                    val rowOff = offset + y * stride
                    for (x in 0 until width) {
                        val s = rowOff + x * 4
                        if (s + 4 > data.size) break
                        val d = (y * width + x) * 4
                        out[d] = data[s + 2]
                        out[d + 1] = data[s + 1]
                        out[d + 2] = data[s]
                        out[d + 3] = if (opaque) 0xFF.toByte() else data[s + 3]
                    }
                }
            }

            RageTextureFormat.R8G8B8 -> {
                val stride = if (rowStride >= width * 3) rowStride else width * 3
                for (y in 0 until height) {
                    val rowOff = offset + y * stride
                    for (x in 0 until width) {
                        val s = rowOff + x * 3
                        if (s + 3 > data.size) break
                        val d = (y * width + x) * 4
                        out[d] = data[s + 2]
                        out[d + 1] = data[s + 1]
                        out[d + 2] = data[s]
                        out[d + 3] = 0xFF.toByte()
                    }
                }
            }

            RageTextureFormat.A8B8G8R8, RageTextureFormat.X8B8G8R8,
            RageTextureFormat.R8G8B8A8_TYPELESS, RageTextureFormat.R8G8B8A8, RageTextureFormat.R8G8B8A8_SRGB -> {
                val stride = if (rowStride >= width * 4) rowStride else width * 4
                val opaque = format == RageTextureFormat.X8B8G8R8
                for (y in 0 until height) {
                    val rowOff = offset + y * stride
                    for (x in 0 until width) {
                        val s = rowOff + x * 4
                        if (s + 4 > data.size) break
                        val d = (y * width + x) * 4
                        out[d] = data[s]
                        out[d + 1] = data[s + 1]
                        out[d + 2] = data[s + 2]
                        out[d + 3] = if (opaque) 0xFF.toByte() else data[s + 3]
                    }
                }
            }

            RageTextureFormat.R8G8B8A8_SNORM -> {
                val stride = if (rowStride >= width * 4) rowStride else width * 4
                for (y in 0 until height) {
                    val rowOff = offset + y * stride
                    for (x in 0 until width) {
                        val s = rowOff + x * 4
                        if (s + 4 > data.size) break
                        val d = (y * width + x) * 4
                        out[d] = (data[s].toInt() + 128).coerceIn(0, 255).toByte()
                        out[d + 1] = (data[s + 1].toInt() + 128).coerceIn(0, 255).toByte()
                        out[d + 2] = (data[s + 2].toInt() + 128).coerceIn(0, 255).toByte()
                        out[d + 3] = (data[s + 3].toInt() + 128).coerceIn(0, 255).toByte()
                    }
                }
            }

            RageTextureFormat.A8L8 -> {
                val stride = if (rowStride >= width * 2) rowStride else width * 2
                for (y in 0 until height) {
                    val rowOff = offset + y * stride
                    for (x in 0 until width) {
                        val s = rowOff + x * 2
                        if (s + 2 > data.size) break
                        val l = data[s]
                        val a = data[s + 1]
                        val d = (y * width + x) * 4
                        out[d] = l; out[d + 1] = l; out[d + 2] = l; out[d + 3] = a
                    }
                }
            }

            RageTextureFormat.V8U8 -> {
                val stride = if (rowStride >= width * 2) rowStride else width * 2
                for (y in 0 until height) {
                    val rowOff = offset + y * stride
                    for (x in 0 until width) {
                        val s = rowOff + x * 2
                        if (s + 2 > data.size) break
                        val u = (data[s].toInt() + 128).coerceIn(0, 255).toByte()
                        val v = (data[s + 1].toInt() + 128).coerceIn(0, 255).toByte()
                        val d = (y * width + x) * 4
                        out[d] = u; out[d + 1] = v; out[d + 2] = 0xFF.toByte(); out[d + 3] = 0xFF.toByte()
                    }
                }
            }

            RageTextureFormat.R5G6B5, RageTextureFormat.DXGI_B5G6R5_UNORM -> {
                val stride = if (rowStride >= width * 2) rowStride else width * 2
                for (y in 0 until height) {
                    val rowOff = offset + y * stride
                    for (x in 0 until width) {
                        val s = rowOff + x * 2
                        if (s + 2 > data.size) break
                        val v = (data[s].toInt() and 0xFF) or ((data[s + 1].toInt() and 0xFF) shl 8)
                        val d = (y * width + x) * 4
                        out[d] = (((v ushr 11) and 0x1F) * 255 / 31).toByte()
                        out[d + 1] = (((v ushr 5) and 0x3F) * 255 / 63).toByte()
                        out[d + 2] = ((v and 0x1F) * 255 / 31).toByte()
                        out[d + 3] = 0xFF.toByte()
                    }
                }
            }

            RageTextureFormat.X1R5G5B5, RageTextureFormat.A1R5G5B5, RageTextureFormat.DXGI_B5G5R5A1_UNORM -> {
                val stride = if (rowStride >= width * 2) rowStride else width * 2
                val opaque = format == RageTextureFormat.X1R5G5B5
                for (y in 0 until height) {
                    val rowOff = offset + y * stride
                    for (x in 0 until width) {
                        val s = rowOff + x * 2
                        if (s + 2 > data.size) break
                        val v = (data[s].toInt() and 0xFF) or ((data[s + 1].toInt() and 0xFF) shl 8)
                        val d = (y * width + x) * 4
                        out[d] = (((v ushr 10) and 0x1F) * 255 / 31).toByte()
                        out[d + 1] = (((v ushr 5) and 0x1F) * 255 / 31).toByte()
                        out[d + 2] = ((v and 0x1F) * 255 / 31).toByte()
                        out[d + 3] = if (opaque || (v and 0x8000) != 0) 0xFF.toByte() else 0
                    }
                }
            }

            RageTextureFormat.A4R4G4B4 -> {
                val stride = if (rowStride >= width * 2) rowStride else width * 2
                for (y in 0 until height) {
                    val rowOff = offset + y * stride
                    for (x in 0 until width) {
                        val s = rowOff + x * 2
                        if (s + 2 > data.size) break
                        val v = (data[s].toInt() and 0xFF) or ((data[s + 1].toInt() and 0xFF) shl 8)
                        val d = (y * width + x) * 4
                        out[d] = (((v ushr 8) and 0xF) * 17).toByte()
                        out[d + 1] = (((v ushr 4) and 0xF) * 17).toByte()
                        out[d + 2] = ((v and 0xF) * 17).toByte()
                        out[d + 3] = (((v ushr 12) and 0xF) * 17).toByte()
                    }
                }
            }

            RageTextureFormat.A8, RageTextureFormat.R8, RageTextureFormat.L8 -> {
                val stride = if (rowStride >= width) rowStride else width
                for (y in 0 until height) {
                    val rowOff = offset + y * stride
                    for (x in 0 until width) {
                        val s = rowOff + x
                        if (s >= data.size) break
                        val v = data[s]
                        val d = (y * width + x) * 4
                        if (format == RageTextureFormat.L8 || format == RageTextureFormat.R8) {
                            out[d] = v; out[d + 1] = v; out[d + 2] = v; out[d + 3] = 0xFF.toByte()
                        } else {
                            out[d] = 0xFF.toByte(); out[d + 1] = 0xFF.toByte(); out[d + 2] = 0xFF.toByte(); out[d + 3] = v
                        }
                    }
                }
            }
            RageTextureFormat.UNKNOWN -> Unit
        }
        return out
    }

    fun downsampleRgba2x(src: ByteArray, width: Int, height: Int): Triple<ByteArray, Int, Int> {
        val nw = (width / 2).coerceAtLeast(1)
        val nh = (height / 2).coerceAtLeast(1)
        val dst = ByteArray(nw * nh * 4)
        for (y in 0 until nh) {
            val sy = (y * 2).coerceAtMost(height - 1)
            for (x in 0 until nw) {
                val sx = (x * 2).coerceAtMost(width - 1)
                val sIdx = (sy * width + sx) * 4
                val dIdx = (y * nw + x) * 4
                dst[dIdx] = src[sIdx]
                dst[dIdx + 1] = src[sIdx + 1]
                dst[dIdx + 2] = src[sIdx + 2]
                dst[dIdx + 3] = src[sIdx + 3]
            }
        }
        return Triple(dst, nw, nh)
    }

    private fun decodeBc1(src: ByteArray, baseOffset: Int, width: Int, height: Int, dst: ByteArray) {
        val bx = (width + 3) / 4
        val by = (height + 3) / 4
        val colors = IntArray(16)
        var pos = baseOffset
        for (y in 0 until by) {
            for (x in 0 until bx) {
                if (pos + 8 > src.size) return
                val c0 = (src[pos].toInt() and 0xFF) or ((src[pos + 1].toInt() and 0xFF) shl 8)
                val c1 = (src[pos + 2].toInt() and 0xFF) or ((src[pos + 3].toInt() and 0xFF) shl 8)
                val bits = (src[pos + 4].toInt() and 0xFF) or
                    ((src[pos + 5].toInt() and 0xFF) shl 8) or
                    ((src[pos + 6].toInt() and 0xFF) shl 16) or
                    ((src[pos + 7].toInt() and 0xFF) shl 24)
                pos += 8

                val r0 = ((c0 ushr 11) and 0x1F) * 255 / 31
                val g0 = ((c0 ushr 5) and 0x3F) * 255 / 63
                val b0 = (c0 and 0x1F) * 255 / 31
                val r1 = ((c1 ushr 11) and 0x1F) * 255 / 31
                val g1 = ((c1 ushr 5) and 0x3F) * 255 / 63
                val b1 = (c1 and 0x1F) * 255 / 31

                colors[0] = r0; colors[1] = g0; colors[2] = b0; colors[3] = 255
                colors[4] = r1; colors[5] = g1; colors[6] = b1; colors[7] = 255
                if (c0 > c1) {
                    colors[8] = (2 * r0 + r1) / 3; colors[9] = (2 * g0 + g1) / 3; colors[10] = (2 * b0 + b1) / 3; colors[11] = 255
                    colors[12] = (r0 + 2 * r1) / 3; colors[13] = (g0 + 2 * g1) / 3; colors[14] = (b0 + 2 * b1) / 3; colors[15] = 255
                } else {
                    colors[8] = (r0 + r1) / 2; colors[9] = (g0 + g1) / 2; colors[10] = (b0 + b1) / 2; colors[11] = 255
                    colors[12] = 0; colors[13] = 0; colors[14] = 0; colors[15] = 0
                }

                for (py in 0 until 4) {
                    val ty = y * 4 + py
                    if (ty >= height) continue
                    for (px in 0 until 4) {
                        val tx = x * 4 + px
                        if (tx >= width) continue
                        val idx = ((bits ushr ((py * 4 + px) * 2)) and 0x3) * 4
                        val d = (ty * width + tx) * 4
                        dst[d] = colors[idx].toByte()
                        dst[d + 1] = colors[idx + 1].toByte()
                        dst[d + 2] = colors[idx + 2].toByte()
                        dst[d + 3] = colors[idx + 3].toByte()
                    }
                }
            }
        }
    }

    private fun decodeBc2(src: ByteArray, baseOffset: Int, width: Int, height: Int, dst: ByteArray) {
        val bx = (width + 3) / 4
        val by = (height + 3) / 4
        var pos = baseOffset
        val colors = IntArray(16)
        for (y in 0 until by) {
            for (x in 0 until bx) {
                if (pos + 16 > src.size) return
                val alphaOff = pos
                val cPos = pos + 8
                val c0 = (src[cPos].toInt() and 0xFF) or ((src[cPos + 1].toInt() and 0xFF) shl 8)
                val c1 = (src[cPos + 2].toInt() and 0xFF) or ((src[cPos + 3].toInt() and 0xFF) shl 8)
                val bits = (src[cPos + 4].toInt() and 0xFF) or
                    ((src[cPos + 5].toInt() and 0xFF) shl 8) or
                    ((src[cPos + 6].toInt() and 0xFF) shl 16) or
                    ((src[cPos + 7].toInt() and 0xFF) shl 24)
                pos += 16

                val r0 = ((c0 ushr 11) and 0x1F) * 255 / 31
                val g0 = ((c0 ushr 5) and 0x3F) * 255 / 63
                val b0 = (c0 and 0x1F) * 255 / 31
                val r1 = ((c1 ushr 11) and 0x1F) * 255 / 31
                val g1 = ((c1 ushr 5) and 0x3F) * 255 / 63
                val b1 = (c1 and 0x1F) * 255 / 31

                colors[0] = r0; colors[1] = g0; colors[2] = b0
                colors[4] = r1; colors[5] = g1; colors[6] = b1
                colors[8] = (2 * r0 + r1) / 3; colors[9] = (2 * g0 + g1) / 3; colors[10] = (2 * b0 + b1) / 3
                colors[12] = (r0 + 2 * r1) / 3; colors[13] = (g0 + 2 * g1) / 3; colors[14] = (b0 + 2 * b1) / 3

                for (py in 0 until 4) {
                    val ty = y * 4 + py
                    if (ty >= height) continue
                    val rowAlpha = (src[alphaOff + py * 2].toInt() and 0xFF) or
                        ((src[alphaOff + py * 2 + 1].toInt() and 0xFF) shl 8)
                    for (px in 0 until 4) {
                        val tx = x * 4 + px
                        if (tx >= width) continue
                        val idx = ((bits ushr ((py * 4 + px) * 2)) and 0x3) * 4
                        val a4 = (rowAlpha ushr (px * 4)) and 0xF
                        val d = (ty * width + tx) * 4
                        dst[d] = colors[idx].toByte()
                        dst[d + 1] = colors[idx + 1].toByte()
                        dst[d + 2] = colors[idx + 2].toByte()
                        dst[d + 3] = ((a4 shl 4) or a4).toByte()
                    }
                }
            }
        }
    }

    private fun decodeBc3(src: ByteArray, baseOffset: Int, width: Int, height: Int, dst: ByteArray) {
        val bx = (width + 3) / 4
        val by = (height + 3) / 4
        var pos = baseOffset
        val colors = IntArray(16)
        val alphas = IntArray(8)
        for (y in 0 until by) {
            for (x in 0 until bx) {
                if (pos + 16 > src.size) return
                val a0 = src[pos].toInt() and 0xFF
                val a1 = src[pos + 1].toInt() and 0xFF
                var aBits = 0L
                for (i in 0 until 6) {
                    aBits = aBits or ((src[pos + 2 + i].toLong() and 0xFFL) shl (8 * i))
                }
                alphas[0] = a0; alphas[1] = a1
                if (a0 > a1) {
                    for (i in 1..6) alphas[i + 1] = ((7 - i) * a0 + i * a1) / 7
                } else {
                    for (i in 1..4) alphas[i + 1] = ((5 - i) * a0 + i * a1) / 5
                    alphas[6] = 0; alphas[7] = 255
                }

                val cPos = pos + 8
                val c0 = (src[cPos].toInt() and 0xFF) or ((src[cPos + 1].toInt() and 0xFF) shl 8)
                val c1 = (src[cPos + 2].toInt() and 0xFF) or ((src[cPos + 3].toInt() and 0xFF) shl 8)
                val bits = (src[cPos + 4].toInt() and 0xFF) or
                    ((src[cPos + 5].toInt() and 0xFF) shl 8) or
                    ((src[cPos + 6].toInt() and 0xFF) shl 16) or
                    ((src[cPos + 7].toInt() and 0xFF) shl 24)
                pos += 16

                val r0 = ((c0 ushr 11) and 0x1F) * 255 / 31
                val g0 = ((c0 ushr 5) and 0x3F) * 255 / 63
                val b0 = (c0 and 0x1F) * 255 / 31
                val r1 = ((c1 ushr 11) and 0x1F) * 255 / 31
                val g1 = ((c1 ushr 5) and 0x3F) * 255 / 63
                val b1 = (c1 and 0x1F) * 255 / 31

                colors[0] = r0; colors[1] = g0; colors[2] = b0
                colors[4] = r1; colors[5] = g1; colors[6] = b1
                colors[8] = (2 * r0 + r1) / 3; colors[9] = (2 * g0 + g1) / 3; colors[10] = (2 * b0 + b1) / 3
                colors[12] = (r0 + 2 * r1) / 3; colors[13] = (g0 + 2 * g1) / 3; colors[14] = (b0 + 2 * b1) / 3

                for (py in 0 until 4) {
                    val ty = y * 4 + py
                    if (ty >= height) continue
                    for (px in 0 until 4) {
                        val tx = x * 4 + px
                        if (tx >= width) continue
                        val pIdx = py * 4 + px
                        val cIdx = ((bits ushr (pIdx * 2)) and 0x3) * 4
                        val aIdx = ((aBits ushr (pIdx * 3)) and 0x7L).toInt()
                        val d = (ty * width + tx) * 4
                        dst[d] = colors[cIdx].toByte()
                        dst[d + 1] = colors[cIdx + 1].toByte()
                        dst[d + 2] = colors[cIdx + 2].toByte()
                        dst[d + 3] = alphas[aIdx].toByte()
                    }
                }
            }
        }
    }

    private fun decodeBc4(src: ByteArray, baseOffset: Int, width: Int, height: Int, dst: ByteArray) {
        val bx = (width + 3) / 4
        val by = (height + 3) / 4
        var pos = baseOffset
        val values = IntArray(8)
        for (y in 0 until by) {
            for (x in 0 until bx) {
                if (pos + 8 > src.size) return
                decodeBc4Block(src, pos, values)
                var bits = 0L
                for (i in 0 until 6) bits = bits or ((src[pos + 2 + i].toLong() and 0xFFL) shl (8 * i))
                pos += 8
                for (py in 0 until 4) {
                    val ty = y * 4 + py
                    if (ty >= height) continue
                    for (px in 0 until 4) {
                        val tx = x * 4 + px
                        if (tx >= width) continue
                        val v = values[((bits ushr ((py * 4 + px) * 3)) and 0x7L).toInt()]
                        val d = (ty * width + tx) * 4
                        dst[d] = v.toByte(); dst[d + 1] = v.toByte(); dst[d + 2] = v.toByte(); dst[d + 3] = 0xFF.toByte()
                    }
                }
            }
        }
    }

    private fun decodeBc5(src: ByteArray, baseOffset: Int, width: Int, height: Int, dst: ByteArray) {
        val bx = (width + 3) / 4
        val by = (height + 3) / 4
        var pos = baseOffset
        val rVals = IntArray(8)
        val gVals = IntArray(8)
        for (y in 0 until by) {
            for (x in 0 until bx) {
                if (pos + 16 > src.size) return
                decodeBc4Block(src, pos, rVals)
                decodeBc4Block(src, pos + 8, gVals)
                var rBits = 0L
                var gBits = 0L
                for (i in 0 until 6) {
                    rBits = rBits or ((src[pos + 2 + i].toLong() and 0xFFL) shl (8 * i))
                    gBits = gBits or ((src[pos + 10 + i].toLong() and 0xFFL) shl (8 * i))
                }
                pos += 16
                for (py in 0 until 4) {
                    val ty = y * 4 + py
                    if (ty >= height) continue
                    for (px in 0 until 4) {
                        val tx = x * 4 + px
                        if (tx >= width) continue
                        val pIdx = py * 4 + px
                        val r = rVals[((rBits ushr (pIdx * 3)) and 0x7L).toInt()]
                        val g = gVals[((gBits ushr (pIdx * 3)) and 0x7L).toInt()]
                        val nx = (r / 127.5f) - 1f
                        val ny = (g / 127.5f) - 1f
                        val nz = kotlin.math.sqrt((1f - nx * nx - ny * ny).coerceAtLeast(0f))
                        val b = ((nz * 0.5f + 0.5f) * 255f).toInt().coerceIn(0, 255)
                        val d = (ty * width + tx) * 4
                        dst[d] = r.toByte(); dst[d + 1] = g.toByte(); dst[d + 2] = b.toByte(); dst[d + 3] = 0xFF.toByte()
                    }
                }
            }
        }
    }

    private fun decodeBc4Block(src: ByteArray, pos: Int, out: IntArray) {
        val c0 = src[pos].toInt() and 0xFF
        val c1 = src[pos + 1].toInt() and 0xFF
        out[0] = c0; out[1] = c1
        if (c0 > c1) {
            for (i in 1..6) out[i + 1] = ((7 - i) * c0 + i * c1) / 7
        } else {
            for (i in 1..4) out[i + 1] = ((5 - i) * c0 + i * c1) / 5
            out[6] = 0; out[7] = 255
        }
    }

    // Full 8-mode BC7 (BPTC) decoder
    private fun decodeBc7(src: ByteArray, baseOffset: Int, width: Int, height: Int, dst: ByteArray) {
        val bx = (width + 3) / 4
        val by = (height + 3) / 4
        var pos = baseOffset
        val br = BitReader(src)
        for (y in 0 until by) {
            for (x in 0 until bx) {
                if (pos + 16 > src.size) return
                br.reset(pos)
                pos += 16
                var mode = 0
                while (mode < 8 && br.readBit() == 0) mode++
                if (mode >= 8) continue

                val ns = BC7_NUM_SUBSETS[mode]
                val pBits = BC7_PARTITION_BITS[mode]
                val part = if (pBits > 0) br.readBits(pBits) else 0
                val rot = if (BC7_ROTATION_BITS[mode] > 0) br.readBits(BC7_ROTATION_BITS[mode]) else 0
                val idxMode = if (mode == 4) br.readBit() else 0

                val epR = IntArray(6)
                val epG = IntArray(6)
                val epB = IntArray(6)
                val epA = IntArray(6)
                val epCount = ns * 2
                val cBits = BC7_COLOR_BITS[mode]
                val aBits = BC7_ALPHA_BITS[mode]

                for (i in 0 until epCount) epR[i] = br.readBits(cBits)
                for (i in 0 until epCount) epG[i] = br.readBits(cBits)
                for (i in 0 until epCount) epB[i] = br.readBits(cBits)
                if (aBits > 0) {
                    for (i in 0 until epCount) epA[i] = br.readBits(aBits)
                } else {
                    for (i in 0 until epCount) epA[i] = 255
                }

                if (BC7_HAS_PBIT[mode]) {
                    val pCount = if (BC7_SHARED_PBIT[mode]) ns else epCount
                    val pArr = IntArray(pCount) { br.readBit() }
                    for (i in 0 until epCount) {
                        val pb = if (BC7_SHARED_PBIT[mode]) pArr[i / 2] else pArr[i]
                        epR[i] = (epR[i] shl 1) or pb
                        epG[i] = (epG[i] shl 1) or pb
                        epB[i] = (epB[i] shl 1) or pb
                        if (aBits > 0) epA[i] = (epA[i] shl 1) or pb
                    }
                }

                val totalCBits = cBits + if (BC7_HAS_PBIT[mode]) 1 else 0
                val totalABits = aBits + if (BC7_HAS_PBIT[mode] && aBits > 0) 1 else 0
                for (i in 0 until epCount) {
                    epR[i] = unquantize(epR[i], totalCBits)
                    epG[i] = unquantize(epG[i], totalCBits)
                    epB[i] = unquantize(epB[i], totalCBits)
                    if (aBits > 0) epA[i] = unquantize(epA[i], totalABits)
                }

                val cIdxBits = if (mode == 4) (if (idxMode == 0) 2 else 3) else BC7_INDEX_BITS[mode]
                val aIdxBits = if (mode == 4) (if (idxMode == 0) 3 else 2) else BC7_INDEX_BITS2[mode]

                val cIndices = IntArray(16)
                val aIndices = IntArray(16)
                for (p in 0 until 16) {
                    val subset = getBc7Subset(ns, part, p)
                    val anchor = isBc7Anchor(ns, part, p)
                    val bitsToRead = if (anchor) cIdxBits - 1 else cIdxBits
                    cIndices[p] = br.readBits(bitsToRead)
                    if (aIdxBits == 0) aIndices[p] = cIndices[p]
                    letUnused(subset)
                }
                if (aIdxBits > 0) {
                    for (p in 0 until 16) {
                        val bitsToRead = if (p == 0) aIdxBits - 1 else aIdxBits
                        aIndices[p] = br.readBits(bitsToRead)
                    }
                }

                for (py in 0 until 4) {
                    val ty = y * 4 + py
                    if (ty >= height) continue
                    for (px in 0 until 4) {
                        val tx = x * 4 + px
                        if (tx >= width) continue
                        val p = py * 4 + px
                        val subset = getBc7Subset(ns, part, p)
                        val e0 = subset * 2
                        val e1 = e0 + 1
                        val cw = bc7Weight(cIdxBits, cIndices[p])
                        val aw = if (aIdxBits > 0) bc7Weight(aIdxBits, aIndices[p]) else cw
                        var r = ((64 - cw) * epR[e0] + cw * epR[e1] + 32) shr 6
                        var g = ((64 - cw) * epG[e0] + cw * epG[e1] + 32) shr 6
                        var b = ((64 - cw) * epB[e0] + cw * epB[e1] + 32) shr 6
                        var a = if (aBits > 0) ((64 - aw) * epA[e0] + aw * epA[e1] + 32) shr 6 else 255
                        when (rot) {
                            1 -> { val t = a; a = r; r = t }
                            2 -> { val t = a; a = g; g = t }
                            3 -> { val t = a; a = b; b = t }
                        }
                        val d = (ty * width + tx) * 4
                        dst[d] = r.coerceIn(0, 255).toByte()
                        dst[d + 1] = g.coerceIn(0, 255).toByte()
                        dst[d + 2] = b.coerceIn(0, 255).toByte()
                        dst[d + 3] = a.coerceIn(0, 255).toByte()
                    }
                }
            }
        }
    }

    private fun letUnused(v: Int) = Unit

    private fun unquantize(value: Int, bits: Int): Int {
        if (bits >= 8) return value and 0xFF
        val shifted = value shl (8 - bits)
        return shifted or (shifted ushr bits)
    }

    private fun bc7Weight(bits: Int, idx: Int): Int = when (bits) {
        2 -> BC7_WEIGHTS_2[idx.coerceIn(0, 3)]
        3 -> BC7_WEIGHTS_3[idx.coerceIn(0, 7)]
        4 -> BC7_WEIGHTS_4[idx.coerceIn(0, 15)]
        else -> 0
    }

    private fun getBc7Subset(ns: Int, part: Int, pixel: Int): Int = when (ns) {
        2 -> (BC7_PARTITIONS_2[part and 63] ushr pixel) and 1
        3 -> ((BC7_PARTITIONS_3[part and 63] ushr (pixel * 2)) and 3L).toInt().coerceAtMost(2)
        else -> 0
    }

    private fun isBc7Anchor(ns: Int, part: Int, pixel: Int): Boolean {
        if (pixel == 0) return true
        return when (ns) {
            2 -> pixel == BC7_ANCHOR_2[part and 63]
            3 -> pixel == BC7_ANCHOR_3A[part and 63] || pixel == BC7_ANCHOR_3B[part and 63]
            else -> false
        }
    }

    private class BitReader(private val data: ByteArray) {
        private var byteOffset = 0
        private var bitPos = 0

        fun reset(offset: Int) {
            byteOffset = offset
            bitPos = 0
        }

        fun readBit(): Int {
            val b = data[byteOffset + (bitPos ushr 3)].toInt() and 0xFF
            val bit = (b ushr (bitPos and 7)) and 1
            bitPos++
            return bit
        }

        fun readBits(count: Int): Int {
            var res = 0
            for (i in 0 until count) {
                res = res or (readBit() shl i)
            }
            return res
        }
    }

    private val BC7_NUM_SUBSETS = intArrayOf(3, 2, 3, 2, 1, 1, 1, 2)
    private val BC7_PARTITION_BITS = intArrayOf(4, 6, 6, 6, 0, 0, 0, 6)
    private val BC7_ROTATION_BITS = intArrayOf(0, 0, 0, 0, 2, 2, 0, 0)
    private val BC7_COLOR_BITS = intArrayOf(4, 6, 5, 7, 5, 7, 7, 5)
    private val BC7_ALPHA_BITS = intArrayOf(0, 0, 0, 0, 6, 8, 7, 5)
    private val BC7_HAS_PBIT = booleanArrayOf(true, true, false, true, false, false, true, true)
    private val BC7_SHARED_PBIT = booleanArrayOf(false, true, false, false, false, false, false, false)
    private val BC7_INDEX_BITS = intArrayOf(3, 3, 2, 2, 2, 2, 4, 2)
    private val BC7_INDEX_BITS2 = intArrayOf(0, 0, 0, 0, 3, 2, 0, 0)

    private val BC7_WEIGHTS_2 = intArrayOf(0, 21, 43, 64)
    private val BC7_WEIGHTS_3 = intArrayOf(0, 9, 18, 27, 37, 46, 55, 64)
    private val BC7_WEIGHTS_4 = intArrayOf(0, 4, 9, 13, 17, 21, 26, 30, 34, 38, 43, 47, 51, 55, 60, 64)

    private val BC7_PARTITIONS_2 = intArrayOf(
        0xCCCC, 0x8888, 0xEEEE, 0xECC8, 0xC880, 0xFEEC, 0xFEC8, 0xEC80,
        0xC800, 0xFFEC, 0xFE80, 0xE800, 0xFFE8, 0xFF00, 0xFFF0, 0xF000,
        0xF710, 0x008E, 0x7100, 0x08EC, 0x00EC, 0x7310, 0x3100, 0x8CEF,
        0x00CE, 0x137F, 0x0017, 0x013F, 0x00F8, 0x00F0, 0x001F, 0x00FF,
        0xFCCC, 0xF888, 0xFEEE, 0xFECC, 0xCC80, 0xFFFE, 0xFFF8, 0xFF80,
        0xF800, 0xECCC, 0xC888, 0xEEEE, 0xAA00, 0xFFAA, 0x5500, 0xFF55,
        0xF550, 0xFA00, 0x0F55, 0x00FA, 0x5A5A, 0xA5A5, 0x3C3C, 0xC3C3,
        0x9999, 0x6666, 0x0FF0, 0xF00F, 0x55AA, 0xAA55, 0x33CC, 0xCC33
    )

    private val BC7_PARTITIONS_3 = longArrayOf(
        0xAA685050, 0x6A5A5040, 0x5A5A4200, 0x5450A0A8, 0xA5A50000, 0xA0A05050, 0x5555A0A0, 0x5A5A5050,
        0xAA550000, 0xAA555500, 0xAAAA5500, 0x90909090, 0x94949494, 0xA4A4A4A4, 0xA9A59450, 0x2A0A4250,
        0xA5945040, 0x0A425054, 0xA5A5A500, 0x55A0A0A0, 0xA8A85454, 0x6A6A4040, 0xA4A45000, 0x1A1A0500,
        0x0050A4A4, 0xAAA59090, 0x14696914, 0x69691400, 0xA08585A0, 0xAA821414, 0x50A4A450, 0x6A5A0200,
        0xA9A58000, 0x5090A0A8, 0xA8A09050, 0x24242424, 0x00AA5500, 0x24924924, 0x24499224, 0x50A50A50,
        0x500AA550, 0xAAAA4444, 0x66660000, 0xA5A0A5A0, 0x50A050A0, 0x69286928, 0x44AAAA44, 0x66666600,
        0xAA444444, 0x54A854A8, 0x95809580, 0x96969600, 0xA85454A8, 0x80959580, 0xAA141414, 0x96960000,
        0xAAAA1414, 0xA05050A0, 0xA0A5A5A0, 0x96000000, 0x40804080, 0xA9A8A9A8, 0xAAAAAA44, 0x2A4A5254
    )

    private val BC7_ANCHOR_2 = intArrayOf(
        15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15,
        15, 2, 8, 2, 2, 8, 8, 15, 2, 8, 2, 2, 8, 8, 2, 2,
        15, 15, 6, 8, 2, 8, 15, 15, 2, 8, 2, 2, 2, 15, 15, 6,
        6, 2, 6, 8, 15, 15, 2, 2, 15, 15, 15, 15, 15, 2, 2, 15
    )

    private val BC7_ANCHOR_3A = intArrayOf(
        3, 3, 15, 15, 8, 3, 15, 15, 8, 8, 6, 6, 6, 5, 3, 3,
        3, 3, 8, 15, 3, 3, 6, 10, 5, 8, 8, 6, 8, 5, 15, 15,
        8, 15, 3, 5, 6, 10, 8, 15, 15, 3, 15, 5, 15, 15, 15, 15,
        3, 15, 5, 5, 5, 8, 5, 10, 5, 10, 8, 13, 15, 12, 3, 3
    )

    private val BC7_ANCHOR_3B = intArrayOf(
        15, 8, 8, 3, 15, 15, 3, 8, 15, 15, 15, 15, 15, 15, 15, 8,
        15, 8, 15, 3, 15, 8, 15, 8, 3, 15, 6, 10, 15, 15, 10, 8,
        15, 3, 15, 10, 10, 8, 9, 10, 6, 15, 8, 15, 3, 6, 6, 8,
        15, 3, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 3, 15, 15, 8
    )
}
