package com.example

import com.example.rpf.ByteArraySeekableSource
import com.example.rpf.JenkinsHash
import com.example.rpf.Rpf7Archive
import com.example.rpf.RpfEncryption
import com.example.rpf.RpfEntry
import com.example.rpf.RpfException
import com.example.rpf.Rsc7Flags
import com.example.scanner.DlcPackageInspector
import com.example.scanner.VehicleStatus
import com.example.yft.YftDecoder
import com.example.ytd.BcnDecoder
import com.example.ytd.RageTextureFormat
import com.example.ytd.YtdDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.Deflater

/**
 * End-to-end binary format tests constructing spec-compliant GTA V RPF7 archives,
 * nested vehicles.rpf containers, RSC7 TextureDictionary (.ytd) and FragType (.yft)
 * payloads, and verifying full decoding + error handling across 50-package batches.
 */
class RagePipelineTest {

    @Test
    fun `end to end dlc rpf extraction decodes real yft geometry and ytd textures`() {
        val yftRsc7 = buildSampleVehicleYftRsc7(texName = "car_body_diff")
        val ytdRsc7 = buildSampleYtdRsc7(texName = "car_body_diff", width = 8, height = 8)

        val vehiclesRpf = buildRpf7Archive(
            encryption = RpfEncryption.OPEN.code,
            rootFiles = listOf(
                RpfBuildFile("s18gt_hi.yft", isResource = true, payload = yftRsc7, sysFlags = yftRsc7.sysFlags, gfxFlags = yftRsc7.gfxFlags),
                RpfBuildFile("s18gt.ytd", isResource = true, payload = ytdRsc7, sysFlags = ytdRsc7.sysFlags, gfxFlags = ytdRsc7.gfxFlags)
            )
        )

        val dlcRpf = buildRpf7Archive(
            encryption = RpfEncryption.OPEN.code,
            rootFiles = listOf(
                RpfBuildFile("vehicles.rpf", isResource = false, payload = RpfRawBytes(vehiclesRpf))
            )
        )

        val tmpDir = Files.createTempDirectory("s18_test").toFile()
        try {
            val candidates = DlcPackageInspector.inspectDlc(
                source = ByteArraySeekableSource(dlcRpf),
                dlcFileName = "dlc.rpf",
                dlcFolderPath = "Car01",
                dlcUriString = "content://test/Car01/dlc.rpf",
                tempCacheDir = tmpDir
            )
            assertEquals(1, candidates.size)
            val c = candidates[0]
            assertEquals("s18gt", c.modelName)
            assertEquals(VehicleStatus.READY, c.status)
            assertNotNull(c.yftHiEntryPath)
            assertNotNull(c.ytdEntryPath)

            // Now extract and decode YFT + YTD directly from the nested RPF7
            Rpf7Archive.open(ByteArraySeekableSource(dlcRpf)).use { outer ->
                val nestedEntry = outer.findByName("vehicles.rpf").single() as RpfEntry.BinaryFile
                outer.openNestedRpf(nestedEntry, tmpDir).use { inner ->
                    val yftEntry = inner.findByName("s18gt_hi.yft").single() as RpfEntry.ResourceFile
                    val ytdEntry = inner.findByName("s18gt.ytd").single() as RpfEntry.ResourceFile

                    val decodedTxd = YtdDecoder.decode(inner.extractResource(ytdEntry))
                    val tex = decodedTxd.find("car_body_diff")
                    assertNotNull(tex)
                    assertEquals(8, tex!!.width)
                    assertEquals(8, tex.height)
                    assertEquals(8 * 8 * 4, tex.rgbaPixels.size)
                    assertNotNull(tex.ddsBytes)

                    val decodedModel = YftDecoder.decode(inner.extractResource(yftEntry), "s18gt")
                    assertEquals(0, decodedModel.activeLod)
                    assertEquals(1, decodedModel.subMeshes.size)
                    assertEquals(3, decodedModel.totalVertices)
                    assertEquals(1, decodedModel.totalTriangles)
                    assertEquals(1, decodedModel.materials.size)
                    assertEquals("car_body_diff", decodedModel.materials[0].diffuseTextureName)
                }
            }
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `batch scan of 50 dlc rpf packages skips corrupted and encrypted archives safely`() {
        val yftRsc7 = buildSampleVehicleYftRsc7("paint_diff")
        val ytdRsc7 = buildSampleYtdRsc7("paint_diff", 4, 4)
        val validVehiclesRpf = buildRpf7Archive(
            encryption = RpfEncryption.OPEN.code,
            rootFiles = listOf(
                RpfBuildFile("car.yft", true, yftRsc7, yftRsc7.sysFlags, yftRsc7.gfxFlags),
                RpfBuildFile("car.ytd", true, ytdRsc7, ytdRsc7.sysFlags, ytdRsc7.gfxFlags)
            )
        )
        val validDlc = buildRpf7Archive(
            encryption = RpfEncryption.OPEN.code,
            rootFiles = listOf(RpfBuildFile("vehicles.rpf", false, RpfRawBytes(validVehiclesRpf)))
        )
        val ngEncryptedDlc = buildRpf7Archive(
            encryption = RpfEncryption.NG.code,
            rootFiles = listOf(RpfBuildFile("vehicles.rpf", false, RpfRawBytes(ByteArray(32))))
        )
        val invalidDlc = "NOT_AN_RPF_FILE_DATA".toByteArray()

        val tmpDir = Files.createTempDirectory("s18_batch50").toFile()
        try {
            var readyCount = 0
            var errorCount = 0
            for (i in 1..50) {
                val bytes = when {
                    i == 17 -> invalidDlc
                    i == 33 -> ngEncryptedDlc
                    else -> validDlc
                }
                val res = DlcPackageInspector.inspectDlc(
                    source = ByteArraySeekableSource(bytes),
                    dlcFileName = "dlc.rpf",
                    dlcFolderPath = "Car%02d".format(i),
                    dlcUriString = "content://test/Car%02d/dlc.rpf".format(i),
                    tempCacheDir = tmpDir
                )
                assertTrue(res.isNotEmpty())
                if (res[0].status.isPreviewAvailable) readyCount++ else errorCount++
            }
            assertEquals(48, readyCount)
            assertEquals(2, errorCount)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `bcn decoder decodes dxt1 dxt5 and bc7 blocks to valid rgba8`() {
        // DXT1 solid red 4x4 block: c0 = 0xF800 (red), c1 = 0x0000, all indices = 0
        val dxt1 = byteArrayOf(0x00, 0xF8.toByte(), 0x00, 0x00, 0x00, 0x00, 0x00, 0x00)
        val rgba1 = BcnDecoder.decodeToRgba8(dxt1, 0, 4, 4, RageTextureFormat.DXT1)
        assertEquals(4 * 4 * 4, rgba1.size)
        assertEquals(255, rgba1[0].toInt() and 0xFF)
        assertEquals(0, rgba1[1].toInt() and 0xFF)
        assertEquals(0, rgba1[2].toInt() and 0xFF)
        assertEquals(255, rgba1[3].toInt() and 0xFF)

        // DXT5 4x4 block with alpha0 = 128
        val dxt5 = ByteArray(16).apply {
            this[0] = 0x80.toByte()
            this[8] = 0xFF.toByte(); this[9] = 0xFF.toByte()
        }
        val rgba5 = BcnDecoder.decodeToRgba8(dxt5, 0, 4, 4, RageTextureFormat.DXT5)
        assertEquals(128, rgba5[3].toInt() and 0xFF)

        // BC7 Mode 6 (leading 0000001 -> byte0 = 0x40) 4x4 block
        val bc7 = ByteArray(16).apply { this[0] = 0x40 }
        val rgba7 = BcnDecoder.decodeToRgba8(bc7, 0, 4, 4, RageTextureFormat.BC7)
        assertEquals(4 * 4 * 4, rgba7.size)
    }

    @Test(expected = RpfException.InvalidMagic::class)
    fun `rpf7 rejects invalid archive magic`() {
        Rpf7Archive.open(ByteArraySeekableSource(ByteArray(64)))
    }

    // --- Test Binary Builders for Spec-Compliant RPF7 / RSC7 ---

    private sealed class RpfPayload {
        abstract val rawBytes: ByteArray
        open val sysFlags: UInt = 0u
        open val gfxFlags: UInt = 0u
    }

    private class RpfRawBytes(override val rawBytes: ByteArray) : RpfPayload()

    private class Rsc7Bytes(
        val version: Int,
        val systemData: ByteArray,
        val graphicsData: ByteArray
    ) : RpfPayload() {
        override val sysFlags: UInt = encodeFlags(version shr 4, systemData.size)
        override val gfxFlags: UInt = encodeFlags(version and 0xF, graphicsData.size)
        override val rawBytes: ByteArray = buildRsc7Container()

        private fun buildRsc7Container(): ByteArray {
            val combined = ByteArray(systemData.size + graphicsData.size)
            System.arraycopy(systemData, 0, combined, 0, systemData.size)
            System.arraycopy(graphicsData, 0, combined, systemData.size, graphicsData.size)
            val compressed = deflateRaw(combined)
            val bb = ByteBuffer.allocate(16 + compressed.size).order(ByteOrder.LITTLE_ENDIAN)
            bb.put("RSC7".toByteArray(Charsets.US_ASCII))
            bb.putInt(version)
            bb.putInt(sysFlags.toInt())
            bb.putInt(gfxFlags.toInt())
            bb.put(compressed)
            return bb.array()
        }
    }

    private data class RpfBuildFile(
        val name: String,
        val isResource: Boolean,
        val payload: RpfPayload,
        val sysFlags: UInt = 0u,
        val gfxFlags: UInt = 0u
    )

    private fun buildRpf7Archive(encryption: UInt, rootFiles: List<RpfBuildFile>): ByteArray {
        val entryCount = 1 + rootFiles.size
        val namesOut = ByteArrayOutputStream()
        val nameOffsets = IntArray(entryCount)
        nameOffsets[0] = 0
        namesOut.write(0) // root empty name
        for ((idx, f) in rootFiles.withIndex()) {
            nameOffsets[idx + 1] = namesOut.size()
            namesOut.write(f.name.toByteArray(Charsets.UTF_8))
            namesOut.write(0)
        }
        val namesBytes = namesOut.toByteArray()
        val headerAndTocSize = 16 + entryCount * 16 + namesBytes.size
        val dataStart = ((headerAndTocSize + 511) / 512) * 512

        val dataOut = ByteArrayOutputStream()
        val fileSectorOffsets = IntArray(rootFiles.size)
        for ((idx, f) in rootFiles.withIndex()) {
            val currentPos = dataStart + dataOut.size()
            fileSectorOffsets[idx] = currentPos / 512
            val bytes = f.payload.rawBytes
            dataOut.write(bytes)
            val rem = bytes.size % 512
            if (rem != 0) dataOut.write(ByteArray(512 - rem))
        }

        val totalSize = dataStart + dataOut.size()
        val bb = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
        // Header
        bb.put("RPF7".toByteArray(Charsets.US_ASCII))
        bb.putInt(entryCount)
        bb.putInt(namesBytes.size)
        bb.putInt(encryption.toInt())

        // Root directory entry
        bb.putShort(0)
        bb.putShort(0)
        bb.putInt(0x7FFFFF00)
        bb.putInt(1)
        bb.putInt(rootFiles.size)

        // Child entries
        for ((idx, f) in rootFiles.withIndex()) {
            val payloadBytes = f.payload.rawBytes
            bb.putShort(nameOffsets[idx + 1].toShort())
            if (f.isResource) {
                val sz = payloadBytes.size
                bb.put((sz and 0xFF).toByte())
                bb.put(((sz ushr 8) and 0xFF).toByte())
                bb.put(((sz ushr 16) and 0xFF).toByte())
                val off = fileSectorOffsets[idx] or 0x800000
                bb.put((off and 0xFF).toByte())
                bb.put(((off ushr 8) and 0xFF).toByte())
                bb.put(((off ushr 16) and 0xFF).toByte())
                bb.putInt(f.sysFlags.toInt())
                bb.putInt(f.gfxFlags.toInt())
            } else {
                // Binary uncompressed
                bb.put(0); bb.put(0); bb.put(0)
                val off = fileSectorOffsets[idx]
                bb.put((off and 0xFF).toByte())
                bb.put(((off ushr 8) and 0xFF).toByte())
                bb.put(((off ushr 16) and 0xFF).toByte())
                bb.putInt(payloadBytes.size)
                bb.putInt(0)
            }
        }

        bb.put(namesBytes)
        bb.position(dataStart)
        bb.put(dataOut.toByteArray())
        return bb.array()
    }

    private fun buildSampleYtdRsc7(texName: String, width: Int, height: Int): Rsc7Bytes {
        val sys = ByteBuffer.allocate(0x200).order(ByteOrder.LITTLE_ENDIAN)
        val sysBase = 0x50000000L
        val gfxBase = 0x60000000L

        // TextureDictionary at 0x000
        sys.position(0x20)
        sys.putLong(sysBase + 0x50) // hashes ptr
        sys.putShort(1); sys.putShort(1); sys.putInt(0)
        sys.putLong(sysBase + 0x60) // textures ptr list
        sys.putShort(1); sys.putShort(1); sys.putInt(0)

        sys.position(0x50)
        sys.putInt(JenkinsHash.hash(texName).toInt())
        sys.position(0x60)
        sys.putLong(sysBase + 0x80) // TextureDX11 ptr

        // TextureDX11 at 0x80
        sys.position(0x80 + 0x28)
        sys.putLong(sysBase + 0x140) // NamePointer
        sys.position(0x80 + 0x50)
        sys.putShort(width.toShort())
        sys.putShort(height.toShort())
        sys.putShort(1)
        sys.putShort((width * 2).toShort())
        sys.putInt(RageTextureFormat.DXT1.code.toInt())
        sys.put(0)
        sys.put(1) // 1 mip level
        sys.position(0x80 + 0x70)
        sys.putLong(gfxBase) // DataPointer

        sys.position(0x140)
        sys.put(texName.toByteArray(Charsets.UTF_8))
        sys.put(0)

        val dxt1Size = ((width + 3) / 4) * ((height + 3) / 4) * 8
        val gfx = ByteArray(0x200)
        for (b in 0 until dxt1Size step 8) {
            gfx[b] = 0x00
            gfx[b + 1] = 0xF8.toByte()
        }
        return Rsc7Bytes(13, sys.array(), gfx)
    }

    private fun buildSampleVehicleYftRsc7(texName: String): Rsc7Bytes {
        val sys = ByteBuffer.allocate(0x600).order(ByteOrder.LITTLE_ENDIAN)
        val sysBase = 0x50000000L
        val gfxBase = 0x60000000L

        // FragType at 0x000 -> DrawablePointer at 0x30
        sys.position(0x30)
        sys.putLong(sysBase + 0x60)

        // Drawable at 0x60 -> ShaderGroup at +0x10, Lod0 at +0x50
        val drawOff = 0x60
        sys.position(drawOff + 0x10)
        sys.putLong(sysBase + 0x120) // ShaderGroup
        sys.position(drawOff + 0x50)
        sys.putLong(sysBase + 0x220) // Lod0 DrawableModels list

        // ShaderGroup at 0x120
        val sgOff = 0x120
        sys.position(sgOff + 0x08)
        sys.putLong(0L) // no embedded TXD
        sys.putLong(sysBase + 0x150) // Shaders list ptr
        sys.putShort(1); sys.putShort(1); sys.putInt(0)
        sys.position(0x150)
        sys.putLong(sysBase + 0x160) // ShaderFX 0

        // ShaderFX at 0x160 -> paramsPtr at +0x00, paramCount=1 at +0x0C
        sys.position(0x160)
        sys.putLong(sysBase + 0x190) // paramsPtr
        sys.putInt(0x11223344)       // nameHash
        sys.put(1)                   // paramCount
        // Param values at 0x190: [valPtr = 0x1A0], types at 0x198: [0 = texture]
        sys.position(0x190)
        sys.putLong(sysBase + 0x1A0)
        sys.put(0)
        // Texture ref at 0x1A0 -> NamePointer at +0x28
        sys.position(0x1A0 + 0x28)
        sys.putLong(sysBase + 0x1E0)
        sys.position(0x1E0)
        sys.put(texName.toByteArray(Charsets.UTF_8))
        sys.put(0)

        // LodModelsList at 0x220
        sys.position(0x220)
        sys.putLong(sysBase + 0x230)
        sys.putShort(1); sys.putShort(1); sys.putInt(0)
        sys.position(0x230)
        sys.putLong(sysBase + 0x240) // DrawableModel 0

        // DrawableModel at 0x240
        sys.position(0x240 + 0x08)
        sys.putLong(sysBase + 0x270) // Geometries ptrs
        sys.putShort(1); sys.putShort(1); sys.putInt(0)
        sys.position(0x240 + 0x20)
        sys.putLong(sysBase + 0x280) // ShaderMapping
        sys.position(0x270)
        sys.putLong(sysBase + 0x2A0) // Geometry 0
        sys.position(0x280)
        sys.putShort(0)

        // DrawableGeometry at 0x2A0
        val gOff = 0x2A0
        sys.position(gOff + 0x18); sys.putLong(sysBase + 0x340) // VertexBuffer
        sys.position(gOff + 0x38); sys.putLong(sysBase + 0x3A0) // IndexBuffer
        sys.position(gOff + 0x58); sys.putInt(3); sys.putInt(1); sys.putShort(3)

        // VertexBuffer at 0x340 (stride=32, 3 vertices)
        val vbOff = 0x340
        sys.position(vbOff + 0x08); sys.putShort(32)
        sys.position(vbOff + 0x10); sys.putLong(gfxBase) // Data1Pointer
        sys.position(vbOff + 0x18); sys.putInt(3)
        sys.position(vbOff + 0x30); sys.putLong(sysBase + 0x3D0) // VertexDeclaration

        // VertexDeclaration at 0x3D0: Pos(0) + Normal(3) + TexCoord0(6) => flags = 0x49
        sys.position(0x3D0)
        sys.putInt(0x49)
        sys.putShort(32)
        sys.put(0); sys.put(3)
        // Types nibbles: slot0=6(Float3), slot3=6(Float3), slot6=5(Float2)
        val types = (6L shl 0) or (6L shl 12) or (5L shl 24)
        sys.putLong(types)

        // IndexBuffer at 0x3A0
        val ibOff = 0x3A0
        sys.position(ibOff + 0x08); sys.putInt(3)
        sys.position(ibOff + 0x10); sys.putLong(gfxBase + 0x100) // IndicesPointer

        // Graphics buffer: 3 vertices (3 * 32 = 96 bytes) + 3 u16 indices at +0x100
        val gfx = ByteBuffer.allocate(0x200).order(ByteOrder.LITTLE_ENDIAN)
        val verts = arrayOf(
            floatArrayOf(-1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f),
            floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 1f, 0f),
            floatArrayOf(0f, 2f, 1f, 0f, 0f, 1f, 0.5f, 1f)
        )
        for (v in verts) {
            v.forEach { gfx.putFloat(it) }
        }
        gfx.position(0x100)
        gfx.putShort(0); gfx.putShort(1); gfx.putShort(2)

        return Rsc7Bytes(162, sys.array(), gfx.array())
    }

    companion object {
        private fun encodeFlags(versionNibble: Int, byteSize: Int): UInt {
            val ss = 0
            val baseSize = 0x200 shl ss
            val pages = ((byteSize + baseSize - 1) / baseSize).coerceAtLeast(1)
            val s0 = (pages and 0x1).toUInt()
            val s1 = ((pages ushr 1) and 0x1).toUInt()
            val s2 = ((pages ushr 2) and 0x1).toUInt()
            val s3 = ((pages ushr 3) and 0x1).toUInt()
            val s4 = ((pages ushr 4) and 0x7F).toUInt()
            return ((versionNibble.toUInt() and 0xFu) shl 28) or
                (s0 shl 27) or (s1 shl 26) or (s2 shl 25) or (s3 shl 24) or (s4 shl 17) or ss.toUInt()
        }

        private fun deflateRaw(data: ByteArray): ByteArray {
            val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
            deflater.setInput(data)
            deflater.finish()
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (!deflater.finished()) {
                val c = deflater.deflate(buf)
                if (c > 0) out.write(buf, 0, c)
            }
            deflater.end()
            return out.toByteArray()
        }
    }
}
