package com.example

import com.example.rpf.ByteArraySeekableSource
import com.example.rpf.JenkinsHash
import com.example.rpf.Rpf7Archive
import com.example.rpf.RpfEncryption
import com.example.rpf.RpfEntry
import com.example.rpf.RpfException
import com.example.scanner.CarVariationsParser
import com.example.scanner.DlcPackageInspector
import com.example.scanner.VehiclePaintColors
import com.example.scanner.VehicleStatus
import com.example.yft.VehicleMaterialType
import com.example.yft.YftDecoder
import com.example.ytd.BcnDecoder
import com.example.ytd.DecodedTexture
import com.example.ytd.DecodedTextureDictionary
import com.example.ytd.RageTextureFormat
import com.example.ytd.YtdDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.Deflater

/**
 * End-to-end binary format tests constructing spec-compliant GTA V RPF7 archives,
 * nested vehicles.rpf containers, RSC7 TextureDictionary (.ytd) and FragType (.yft)
 * payloads (with 16-byte ShaderParameter tables, Skeleton hierarchy, FragTypeChildren),
 * and verifying full decoding + error handling across 50-package batches.
 */
class RagePipelineTest {

    @Test
    fun `end to end dlc rpf extraction decodes real yft geometry, frag children, bones, shaders, and ytd textures`() {
        val yftRsc7 = buildSampleVehicleYftRsc7(
            texName = "car_body_diff",
            normalName = "car_body_n",
            specName = "car_body_s",
            includeWheelChild = true
        )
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
                    assertFalse("Solid red texture should not be flagged neutral grayscale", tex.isNeutralOrGrayscale)

                    val decodedModel = YftDecoder.decode(inner.extractResource(yftEntry), "s18gt")
                    assertEquals(0, decodedModel.activeLod)
                    assertEquals(1, decodedModel.fragmentChildCount)
                    assertEquals(2, decodedModel.subMeshes.size) // primary body + wheel_lf FragTypeChild
                    assertEquals(6, decodedModel.totalVertices)
                    assertEquals(2, decodedModel.totalTriangles)
                    assertEquals(2, decodedModel.bones.size)
                    assertEquals(1, decodedModel.materials.size)

                    val mat = decodedModel.materials[0]
                    assertEquals(VehicleMaterialType.CAR_PAINT, mat.materialType)
                    assertEquals("car_body_diff", mat.diffuseTextureName)
                    assertEquals("car_body_n", mat.normalTextureName)
                    assertEquals("car_body_s", mat.specularTextureName)
                    assertNotNull(mat.shaderDiffuseTint)
                    val tint = mat.shaderDiffuseTint!!
                    assertEquals(0.2f, tint[0], 0.01f)
                    assertEquals(0.55f, tint[1], 0.01f)
                    assertEquals(0.9f, tint[2], 0.01f)

                    // Verify ModelDiagnostics
                    assertEquals(2, decodedModel.diagnostics.discoveredParts)
                    assertEquals(2, decodedModel.diagnostics.decodedParts)
                    assertEquals(2, decodedModel.diagnostics.visibleParts)
                    assertEquals(0, decodedModel.diagnostics.failedOrUnsupportedParts)
                    assertEquals(0, decodedModel.diagnostics.selectedLod)

                    // Verify wheel_lf FragTypeChild was placed at Z-up (0.85, 1.35, 0.35) -> Y-up (0.85, 0.35, -1.35)
                    val wheelSubMesh = decodedModel.subMeshes[1]
                    assertTrue(wheelSubMesh.name.startsWith("wheel_lf"))
                    assertEquals(0.85f, wheelSubMesh.interleavedVertices[0] + 1f, 0.02f) // first vert local (-1,0,0) -> -0.15
                    assertEquals(0.35f, wheelSubMesh.interleavedVertices[1], 0.02f)
                    assertEquals(-1.35f, wheelSubMesh.interleavedVertices[2], 0.02f)
                }
            }
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `yft decoder handles 80-byte skeleton stride, shader filename hash at 0x18, and vector4-padded parameter hashes`() {
        val sys = ByteBuffer.allocate(0x1000).order(ByteOrder.LITTLE_ENDIAN)
        val sysBase = 0x50000000L
        val gfxBase = 0x60000000L

        // FragType root: Drawable at +0x30, PhysicsLODGroup at +0xF0
        sys.position(0x30); sys.putLong(sysBase + 0x100)
        sys.position(0xF0); sys.putLong(sysBase + 0x700)

        // Drawable at 0x100: ShaderGroup +0x10, Skeleton +0x18, Lod0 +0x50
        sys.position(0x100 + 0x10)
        sys.putLong(sysBase + 0x180)
        sys.putLong(sysBase + 0x500)
        sys.position(0x100 + 0x50)
        sys.putLong(sysBase + 0x380)

        // ShaderGroup at 0x180 with 1 ShaderFX at 0x1C0
        sys.position(0x180 + 0x08)
        sys.putLong(0L)
        sys.putLong(sysBase + 0x1A0)
        sys.putShort(1); sys.putShort(1); sys.putInt(0)
        sys.position(0x1A0); sys.putLong(sysBase + 0x1C0)

        // ShaderFX at 0x1C0: NameHash = 0 (at +0x08), FileNameHash = "vehicle_tire.sps" (at +0x18!)
        // Inline Vector4 (16 bytes) sits between ShaderParameter[2] (32 bytes) and ParameterHashes[2] (8 bytes)
        val paramCount = 2
        val paramDataSize = paramCount * 16 + 16 // 48 bytes to ParameterHashes
        val paramSize = paramDataSize + paramCount * 4
        sys.position(0x1C0)
        sys.putLong(sysBase + 0x200) // paramsPtr
        sys.putInt(0)                // +0x08 NameHash intentionally 0
        sys.put(paramCount.toByte()) // +0x0C paramCount
        sys.put(0)                   // +0x0D drawBucket
        sys.putShort(0)              // +0x0E flags
        sys.putShort(paramSize.toShort())     // +0x10 ParameterSize
        sys.putShort(paramDataSize.toShort()) // +0x12 ParameterDataSize
        sys.putInt(0)                         // +0x14 unknown14
        sys.putInt(JenkinsHash.hash("vehicle_tire.sps").toInt()) // +0x18 FileNameHash

        // Param 0: DiffuseSampler (type 0 -> TextureRef at 0x2A0)
        sys.position(0x200)
        sys.put(0); sys.put(0); sys.putShort(0); sys.putInt(0); sys.putLong(sysBase + 0x2A0)
        // Param 1: specularFactor (type 1 -> inline Vector4 at 0x220)
        sys.position(0x210)
        sys.put(1); sys.put(1); sys.putShort(0); sys.putInt(0); sys.putLong(sysBase + 0x220)
        // Inline Vector4 at 0x220
        sys.position(0x220)
        sys.putFloat(0.25f); sys.putFloat(0f); sys.putFloat(0f); sys.putFloat(0f)
        // ParameterHashes after inline Vector4 at 0x230
        sys.position(0x230)
        sys.putInt(JenkinsHash.hash("DiffuseSampler").toInt())
        sys.putInt(JenkinsHash.hash("specularFactor").toInt())

        // TextureRef at 0x2A0 -> "tire_diff" at 0x2E0
        sys.position(0x2A0 + 0x28); sys.putLong(sysBase + 0x2E0)
        sys.position(0x2E0); sys.put("tire_diff".toByteArray(Charsets.US_ASCII)); sys.put(0)

        fun writeSimpleModel(lodOff: Int, modelOff: Int, geomOff: Int, vbOff: Int, ibOff: Int, declOff: Int) {
            sys.position(lodOff); sys.putLong(sysBase + lodOff + 0x10); sys.putShort(1); sys.putShort(1); sys.putInt(0)
            sys.position(lodOff + 0x10); sys.putLong(sysBase + modelOff)
            sys.position(modelOff + 0x08); sys.putLong(sysBase + modelOff + 0x30); sys.putShort(1); sys.putShort(1); sys.putInt(0)
            sys.position(modelOff + 0x20); sys.putLong(sysBase + modelOff + 0x38)
            sys.position(modelOff + 0x30); sys.putLong(sysBase + geomOff)
            sys.position(modelOff + 0x38); sys.putShort(0)
            sys.position(geomOff + 0x18); sys.putLong(sysBase + vbOff)
            sys.position(geomOff + 0x38); sys.putLong(sysBase + ibOff)
            sys.position(geomOff + 0x58); sys.putInt(3); sys.putInt(1); sys.putShort(3)
            sys.position(vbOff + 0x08); sys.putShort(32)
            sys.position(vbOff + 0x10); sys.putLong(gfxBase)
            sys.position(vbOff + 0x18); sys.putInt(3)
            sys.position(vbOff + 0x30); sys.putLong(sysBase + declOff)
            sys.position(declOff); sys.putInt(0x49); sys.putShort(32); sys.put(0); sys.put(3)
            sys.putLong((6L shl 0) or (6L shl 12) or (5L shl 24))
            sys.position(ibOff + 0x08); sys.putInt(3)
            sys.position(ibOff + 0x10); sys.putLong(gfxBase + 0x100)
        }
        writeSimpleModel(0x380, 0x3A0, 0x3E0, 0x460, 0x4A0, 0x4D0)

        // Skeleton at 0x500 with 2 bones at 80-byte (0x50) stride: Bone 0 at 0x570, Bone 1 at 0x5C0
        sys.position(0x500 + 0x20); sys.putLong(sysBase + 0x570)
        sys.position(0x500 + 0x5E); sys.putShort(2)

        fun writeBone80(off: Int, tx: Float, ty: Float, tz: Float, parent: Int, boneId: Int, nameOff: Int, name: String) {
            sys.position(off)
            sys.putFloat(0f); sys.putFloat(0f); sys.putFloat(0f); sys.putFloat(1f)
            sys.putFloat(tx); sys.putFloat(ty); sys.putFloat(tz); sys.putFloat(1f)
            sys.putFloat(1f); sys.putFloat(1f); sys.putFloat(1f); sys.putFloat(1f)
            sys.putShort(-1); sys.putShort(parent.toShort())
            sys.putShort(0); sys.putShort(0) // +0x34..+0x37
            sys.putLong(sysBase + nameOff)  // +0x38 NamePtr
            sys.putShort(0); sys.putShort(boneId.toShort()) // +0x40 flags, +0x42 Id
            sys.position(nameOff); sys.put(name.toByteArray(Charsets.US_ASCII)); sys.put(0)
        }
        writeBone80(0x570, 0f, 0f, 0f, -1, 0, 0x640, "chassis")
        writeBone80(0x5C0, 0.0f, -0.68f, 0.28f, 0, 142, 0x650, "wheel_r")

        // PhysicsLODGroup -> PhysicsLOD1 -> 1 Group ("wheel_r") + 1 Child (BoneID = 142)
        sys.position(0x700 + 0x10); sys.putLong(sysBase + 0x720)
        sys.position(0x720 + 0xC8); sys.putLong(sysBase + 0x850); sys.putLong(sysBase + 0x860)
        sys.position(0x720 + 0x114); sys.put(1); sys.put(1); sys.put(1)
        sys.position(0x850); sys.putLong(sysBase + 0x870)
        sys.position(0x870 + 0x70); sys.put("wheel_r".toByteArray(Charsets.US_ASCII)); sys.put(0)
        sys.position(0x860); sys.putLong(sysBase + 0x900)
        sys.position(0x900 + 0x18); sys.putShort(0); sys.putShort(142) // BoneID 142 matches Bone 1 (+0x42)!
        sys.position(0x900 + 0xA0); sys.putLong(sysBase + 0x9C0)
        sys.position(0x9C0 + 0x50); sys.putLong(sysBase + 0xA50)
        writeSimpleModel(0xA50, 0xA70, 0xAB0, 0xB30, 0xB70, 0xBA0)

        val gfx = ByteBuffer.allocate(0x200).order(ByteOrder.LITTLE_ENDIAN)
        val verts = arrayOf(
            floatArrayOf(0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f),
            floatArrayOf(0.5f, 0f, 0f, 0f, 0f, 1f, 1f, 0f),
            floatArrayOf(0f, 0.5f, 0f, 0f, 0f, 1f, 0f, 1f)
        )
        for (v in verts) v.forEach { gfx.putFloat(it) }
        gfx.position(0x100); gfx.putShort(0); gfx.putShort(1); gfx.putShort(2)

        val decoded = YftDecoder.decode(Rsc7Bytes(162, sys.array(), gfx.array()).let {
            val payload = com.example.rpf.Rsc7Header(
                com.example.rpf.Rpf7Archive.RSC7_MAGIC, 162, it.sysFlags, it.gfxFlags, sys.capacity(), gfx.capacity()
            )
            com.example.rpf.Rsc7Payload(payload, sys.array(), gfx.array())
        }, "110i2019")

        assertEquals(1, decoded.materials.size)
        assertEquals(VehicleMaterialType.TIRE_RUBBER, decoded.materials[0].materialType)
        assertEquals("tire_diff", decoded.materials[0].diffuseTextureName)
        assertEquals(2, decoded.bones.size)
        assertEquals("wheel_r", decoded.bones[1].name)
        assertEquals(142, decoded.bones[1].boneId)
        assertEquals(2, decoded.subMeshes.size)
        val wheelRear = decoded.subMeshes[1]
        assertTrue(wheelRear.name.startsWith("wheel_r"))
        // Local (0,0,0) -> Bone 1 Z-up (0, -0.68, 0.28) -> Y-up (0, 0.28, 0.68)
        assertEquals(0f, wheelRear.interleavedVertices[0], 0.01f)
        assertEquals(0.28f, wheelRear.interleavedVertices[1], 0.01f)
        assertEquals(0.68f, wheelRear.interleavedVertices[2], 0.01f)
    }

    @Test
    fun `batch scan of 50 dlc rpf packages skips corrupted and encrypted archives safely`() {
        val yftRsc7 = buildSampleVehicleYftRsc7("paint_diff", includeWheelChild = false)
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
    fun `bcn decoder and texture dictionary merge handle multi-ytd priority and dxgi vs d3dfmt disambiguation`() {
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

        // Code 28 disambiguation: stride <= width*2 => A8 (1 bpp), stride >= width*4 => R8G8B8A8
        assertEquals(RageTextureFormat.A8, RageTextureFormat.fromCode(28u, width = 64, stride = 64))
        assertEquals(RageTextureFormat.R8G8B8A8, RageTextureFormat.fromCode(28u, width = 64, stride = 256))

        // Merge prefers higher-resolution +hi override
        val lowRes = DecodedTexture("body_diff", JenkinsHash.hash("body_diff"), 256, 256, 1, RageTextureFormat.DXT1, ByteArray(16))
        val hiRes = DecodedTexture("body_diff", JenkinsHash.hash("body_diff"), 1024, 1024, 1, RageTextureFormat.DXT5, ByteArray(16))
        val d1 = DecodedTextureDictionary(mapOf("body_diff" to lowRes), mapOf(lowRes.nameHash to lowRes))
        val d2 = DecodedTextureDictionary(mapOf("body_diff" to hiRes), mapOf(hiRes.nameHash to hiRes))
        val merged = d1.mergeWith(d2)
        assertEquals(1024, merged.find("body_diff.dds")?.width)
    }

    @Test(expected = RpfException.InvalidMagic::class)
    fun `rpf7 rejects invalid archive magic`() {
        Rpf7Archive.open(ByteArraySeekableSource(ByteArray(64)))
    }

    @Test
    fun `two-pass wheel instancing and base yft supplementation recover wheels even when wheel_r precedes wheel_f or hi yft has non-wheel children`() {
        // Construct base .yft having wheel_r (null UndamagedEntity) BEFORE wheel_f (valid UndamagedEntity)
        fun buildBikeYft(includeWheelDrawableInF: Boolean): com.example.rpf.Rsc7Payload {
            val sys = ByteBuffer.allocate(0x1400).order(ByteOrder.LITTLE_ENDIAN)
            val sysBase = 0x50000000L
            val gfxBase = 0x60000000L

            sys.position(0x30); sys.putLong(sysBase + 0x100)
            sys.position(0xF0); sys.putLong(sysBase + 0x700)

            sys.position(0x100 + 0x10); sys.putLong(sysBase + 0x180); sys.putLong(sysBase + 0x500)
            sys.position(0x100 + 0x50); sys.putLong(sysBase + 0x380)

            sys.position(0x180 + 0x08); sys.putLong(0L); sys.putLong(sysBase + 0x1A0); sys.putShort(1); sys.putShort(1); sys.putInt(0)
            sys.position(0x1A0); sys.putLong(sysBase + 0x1C0)
            sys.position(0x1C0); sys.putLong(0L); sys.putInt(JenkinsHash.hash("vehicle_tire").toInt())

            fun writeModelAt(lodOff: Int, modelOff: Int, geomOff: Int, vbOff: Int, ibOff: Int, declOff: Int, boneIdx: Int = 0) {
                sys.position(lodOff); sys.putLong(sysBase + lodOff + 0x10); sys.putShort(1); sys.putShort(1); sys.putInt(0)
                sys.position(lodOff + 0x10); sys.putLong(sysBase + modelOff)
                sys.position(modelOff + 0x08); sys.putLong(sysBase + modelOff + 0x30); sys.putShort(1); sys.putShort(1); sys.putInt(0)
                sys.position(modelOff + 0x20); sys.putLong(sysBase + modelOff + 0x38)
                sys.position(modelOff + 0x2E); sys.put(0); sys.put(boneIdx.toByte())
                sys.position(modelOff + 0x30); sys.putLong(sysBase + geomOff)
                sys.position(modelOff + 0x38); sys.putShort(0)
                sys.position(geomOff + 0x18); sys.putLong(sysBase + vbOff)
                sys.position(geomOff + 0x38); sys.putLong(sysBase + ibOff)
                sys.position(geomOff + 0x58); sys.putInt(3); sys.putInt(1); sys.putShort(3)
                sys.position(vbOff + 0x08); sys.putShort(32)
                sys.position(vbOff + 0x10); sys.putLong(gfxBase)
                sys.position(vbOff + 0x18); sys.putInt(3)
                sys.position(vbOff + 0x30); sys.putLong(sysBase + declOff)
                sys.position(declOff); sys.putInt(0x49); sys.putShort(32); sys.put(0); sys.put(3)
                sys.putLong((6L shl 0) or (6L shl 12) or (5L shl 24))
                sys.position(ibOff + 0x08); sys.putInt(3)
                sys.position(ibOff + 0x10); sys.putLong(gfxBase + 0x100)
            }
            // Primary Drawable uses rigid BoneIndex = 3 (swingarm at Y = -0.5, Z = 0.2)!
            writeModelAt(0x380, 0x3A0, 0x3E0, 0x460, 0x4A0, 0x4D0, boneIdx = 3)

            // Skeleton at 0x500 with 4 bones (80-byte stride): chassis, wheel_r, wheel_f, swingarm
            sys.position(0x500 + 0x20); sys.putLong(sysBase + 0x570)
            sys.position(0x500 + 0x5E); sys.putShort(4)
            fun writeBone80(off: Int, tx: Float, ty: Float, tz: Float, parent: Int, boneId: Int, nameOff: Int, name: String) {
                sys.position(off)
                sys.putFloat(0f); sys.putFloat(0f); sys.putFloat(0f); sys.putFloat(1f)
                sys.putFloat(tx); sys.putFloat(ty); sys.putFloat(tz); sys.putFloat(1f)
                sys.putFloat(1f); sys.putFloat(1f); sys.putFloat(1f); sys.putFloat(1f)
                sys.putShort(-1); sys.putShort(parent.toShort())
                sys.putShort(0); sys.putShort(0)
                sys.putLong(sysBase + nameOff)
                sys.putShort(0); sys.putShort(boneId.toShort())
                sys.position(nameOff); sys.put(name.toByteArray(Charsets.US_ASCII)); sys.put(0)
            }
            writeBone80(0x570, 0f, 0f, 0f, -1, 0, 0x6B0, "chassis")
            writeBone80(0x5C0, 0f, -0.75f, 0.25f, 0, 101, 0x6C0, "wheel_r")
            writeBone80(0x610, 0f, 0.75f, 0.25f, 0, 102, 0x6D0, "wheel_f")
            writeBone80(0x660, 0f, -0.50f, 0.20f, 0, 103, 0x6E0, "swingarm")

            // PhysicsLODGroup -> PhysicsLOD1 -> 3 groups (forks, wheel_r, wheel_f)
            sys.position(0x700 + 0x10); sys.putLong(sysBase + 0x720)
            sys.position(0x720 + 0xC8); sys.putLong(sysBase + 0x850); sys.putLong(sysBase + 0x870)
            sys.position(0x720 + 0x114); sys.put(3); sys.put(3); sys.put(3)

            // Group ptrs + structs
            sys.position(0x850); sys.putLong(sysBase + 0x900); sys.putLong(sysBase + 0x990); sys.putLong(sysBase + 0xA20)
            sys.position(0x900 + 0x70); sys.put("forks".toByteArray(Charsets.US_ASCII)); sys.put(0)
            sys.position(0x990 + 0x70); sys.put("wheel_r".toByteArray(Charsets.US_ASCII)); sys.put(0)
            sys.position(0xA20 + 0x70); sys.put("wheel_f".toByteArray(Charsets.US_ASCII)); sys.put(0)

            // Child ptrs: [0]=forks (valid drawable), [1]=wheel_r (null UndamagedEntity), [2]=wheel_f (valid in base, null in _hi)
            sys.position(0x870); sys.putLong(sysBase + 0xB00); sys.putLong(sysBase + 0xBC0); sys.putLong(sysBase + 0xC80)

            sys.position(0xB00 + 0x18); sys.putShort(0); sys.putShort(103)
            sys.position(0xB00 + 0xA0); sys.putLong(sysBase + 0xE00) // forks drawable
            sys.position(0xE00 + 0x50); sys.putLong(sysBase + 0xEA0)
            writeModelAt(0xEA0, 0xEC0, 0xF00, 0xF80, 0xFC0, 0xFF0)

            sys.position(0xBC0 + 0x18); sys.putShort(1); sys.putShort(101)
            sys.position(0xBC0 + 0xA0); sys.putLong(0L) // wheel_r BEFORE wheel_f and null!

            sys.position(0xC80 + 0x18); sys.putShort(2); sys.putShort(102)
            sys.position(0xC80 + 0xA0); sys.putLong(if (includeWheelDrawableInF) sysBase + 0x1080 else 0L)
            if (includeWheelDrawableInF) {
                sys.position(0x1080 + 0x50); sys.putLong(sysBase + 0x1120)
                writeModelAt(0x1120, 0x1140, 0x1180, 0x1200, 0x1240, 0x1270)
            }

            val gfx = ByteBuffer.allocate(0x200).order(ByteOrder.LITTLE_ENDIAN)
            repeat(3) { idx ->
                gfx.putFloat(idx * 0.1f); gfx.putFloat(0f); gfx.putFloat(0f)
                gfx.putFloat(0f); gfx.putFloat(0f); gfx.putFloat(1f)
                gfx.putFloat(0f); gfx.putFloat(0f)
            }
            gfx.position(0x100); gfx.putShort(0); gfx.putShort(1); gfx.putShort(2)

            val built = Rsc7Bytes(162, sys.array(), gfx.array())
            return com.example.rpf.Rsc7Payload(
                com.example.rpf.Rsc7Header(
                    Rpf7Archive.RSC7_MAGIC, 162, built.sysFlags, built.gfxFlags, sys.capacity(), gfx.capacity()
                ),
                sys.array(),
                gfx.array()
            )
        }

        val hiPayload = buildBikeYft(includeWheelDrawableInF = false)
        val basePayload = buildBikeYft(includeWheelDrawableInF = true)
        val decoded = YftDecoder.decode(hiPayload, "110i2019", fallbackBasePayload = basePayload)

        // Body (rigid bone 3) + forks + wheel_r (instanced from base's wheel_f!) + wheel_f = 4 submeshes, 0 failed!
        assertEquals(4, decoded.subMeshes.size)
        assertEquals(0, decoded.diagnostics.failedOrUnsupportedParts)
        assertTrue(decoded.subMeshes.any { it.name.startsWith("wheel_r") })
        assertTrue(decoded.subMeshes.any { it.name.startsWith("wheel_f") })

        // Verify Primary rigid BoneIndex = 3 placed vertex 0 at swingarm (0, -0.5, 0.2) Z-up -> (0, 0.2, 0.5) Y-up
        val body = decoded.subMeshes[0]
        assertEquals(0.20f, body.interleavedVertices[1], 0.01f)
        assertEquals(0.50f, body.interleavedVertices[2], 0.01f)

        // Verify wheel_r placed at Z-up (0, -0.75, 0.25) -> Y-up (0, 0.25, 0.75)
        val wheelR = decoded.subMeshes.first { it.name.startsWith("wheel_r") }
        assertEquals(0.25f, wheelR.interleavedVertices[1], 0.01f)
        assertEquals(0.75f, wheelR.interleavedVertices[2], 0.01f)
    }

    @Test
    fun `uncompressed rsc7 resource extraction and extended formats b5g6r5 and bc7 typeless decode cleanly`() {
        // 1. Test B5G6R5_UNORM (pure green 0x07E0 in little-endian: 0xE0, 0x07)
        val rgb565 = BcnDecoder.decodeToRgba8(byteArrayOf(0xE0.toByte(), 0x07), 0, 1, 1, RageTextureFormat.DXGI_B5G6R5_UNORM)
        assertEquals(0, rgb565[0].toInt() and 0xFF)
        assertEquals(255, rgb565[1].toInt() and 0xFF)
        assertEquals(0, rgb565[2].toInt() and 0xFF)

        // 2. Test BC7_TYPELESS (97) decoding
        val bc7 = ByteArray(16).apply { this[0] = 0x40 }
        val bc7Rgba = BcnDecoder.decodeToRgba8(bc7, 0, 4, 4, RageTextureFormat.DXGI_BC7_TYPELESS)
        assertEquals(4 * 4 * 4, bc7Rgba.size)

        // 3. Test Rpf7Archive extractResource fallback when RSC7 body is uncompressed (raw sys+gfx bytes)
        val ytd = buildSampleYtdRsc7("uncompressed_tex", 4, 4)
        val rawBody = ByteArray(16 + ytd.systemData.size + ytd.graphicsData.size)
        val bb = ByteBuffer.wrap(rawBody).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RSC7".toByteArray(Charsets.US_ASCII))
        bb.putInt(13)
        bb.putInt(ytd.sysFlags.toInt())
        bb.putInt(ytd.gfxFlags.toInt())
        bb.put(ytd.systemData)
        bb.put(ytd.graphicsData)

        val rpfBytes = buildRpf7Archive(
            encryption = RpfEncryption.OPEN.code,
            rootFiles = listOf(
                RpfBuildFile("raw.ytd", isResource = true, payload = RpfRawBytes(rawBody), sysFlags = ytd.sysFlags, gfxFlags = ytd.gfxFlags)
            )
        )
        Rpf7Archive.open(ByteArraySeekableSource(rpfBytes)).use { arch ->
            val entry = arch.findByName("raw.ytd").single() as RpfEntry.ResourceFile
            val extracted = arch.extractResource(entry)
            val dict = YtdDecoder.decode(extracted)
            assertNotNull(dict.find("uncompressed_tex"))
        }
    }

    @Test
    fun `frag decoder recovers children when b115 exceeds b114, packed GroupNames, duplicate groups, wheel mirror, dark tint, and placeholder deprioritization`() {
        val sys = ByteBuffer.allocate(0x2000).order(ByteOrder.LITTLE_ENDIAN)
        val sysBase = 0x50000000L
        val gfxBase = 0x60000000L

        // FragType root -> Drawable at +0x30, PhysicsLODGroup at +0xF0
        sys.position(0x30); sys.putLong(sysBase + 0x100)
        sys.position(0xF0); sys.putLong(sysBase + 0x800)

        // Drawable at 0x100 -> ShaderGroup +0x10, Skeleton +0x18, Lod0 +0x50
        sys.position(0x100 + 0x10); sys.putLong(sysBase + 0x180); sys.putLong(sysBase + 0x600)
        sys.position(0x100 + 0x50); sys.putLong(sysBase + 0x480)

        // ShaderGroup at 0x180 with 1 ShaderFX at 0x1C0
        sys.position(0x180 + 0x08); sys.putLong(0L); sys.putLong(sysBase + 0x1A0); sys.putShort(1); sys.putShort(1); sys.putInt(0)
        sys.position(0x1A0); sys.putLong(sysBase + 0x1C0)

        // ShaderFX: DiffuseSampler -> "vehicle_generic_smallspec", LiverySampler -> "wave_fairing_diff", matDiffuseColor -> dark black (0.01,0.01,0.01,1)
        val paramCount = 3
        val paramDataSize = paramCount * 16 + 16
        val paramSize = paramDataSize + paramCount * 4
        sys.position(0x1C0)
        sys.putLong(sysBase + 0x200)
        sys.putInt(JenkinsHash.hash("vehicle_paint1_enveff_livery").toInt())
        sys.put(paramCount.toByte())
        sys.put(0)
        sys.putShort(0)
        sys.putShort(paramSize.toShort())
        sys.putShort(paramDataSize.toShort())
        sys.putInt(0)
        sys.putInt(JenkinsHash.hash("vehicle_paint1_enveff_livery.sps").toInt())

        // Param 0: DiffuseSampler (placeholder smallspec)
        sys.position(0x200); sys.put(0); sys.put(0); sys.putShort(0); sys.putInt(0); sys.putLong(sysBase + 0x2B0)
        // Param 1: LiverySampler (real diffuse livery)
        sys.position(0x210); sys.put(0); sys.put(0); sys.putShort(0); sys.putInt(0); sys.putLong(sysBase + 0x300)
        // Param 2: matDiffuseColor -> inline Vector4 at 0x230
        sys.position(0x220); sys.put(1); sys.put(0); sys.putShort(0); sys.putInt(0); sys.putLong(sysBase + 0x230)
        sys.position(0x230); sys.putFloat(0.01f); sys.putFloat(0.01f); sys.putFloat(0.01f); sys.putFloat(1.0f)
        // ParameterHashes at 0x240
        sys.position(0x240)
        sys.putInt(JenkinsHash.hash("DiffuseSampler").toInt())
        sys.putInt(JenkinsHash.hash("LiverySampler").toInt())
        sys.putInt(JenkinsHash.hash("matDiffuseColor").toInt())

        // TextureRef 0: +0x20 NamePointer fallback -> "vehicle_generic_smallspec"
        sys.position(0x2B0 + 0x20); sys.putLong(sysBase + 0x360)
        sys.position(0x360); sys.put("vehicle_generic_smallspec".toByteArray(Charsets.US_ASCII)); sys.put(0)
        // TextureRef 1: +0x28 NamePointer -> "wave_fairing_diff"
        sys.position(0x300 + 0x28); sys.putLong(sysBase + 0x390)
        sys.position(0x390); sys.put("wave_fairing_diff".toByteArray(Charsets.US_ASCII)); sys.put(0)

        fun writeModel(lodOff: Int, modelOff: Int, geomOff: Int, vbOff: Int, ibOff: Int, declOff: Int) {
            sys.position(lodOff); sys.putLong(sysBase + lodOff + 0x10); sys.putShort(1); sys.putShort(1); sys.putInt(0)
            sys.position(lodOff + 0x10); sys.putLong(sysBase + modelOff)
            sys.position(modelOff + 0x08); sys.putLong(sysBase + modelOff + 0x30); sys.putShort(1); sys.putShort(1); sys.putInt(0)
            sys.position(modelOff + 0x20); sys.putLong(sysBase + modelOff + 0x38)
            sys.position(modelOff + 0x30); sys.putLong(sysBase + geomOff)
            sys.position(modelOff + 0x38); sys.putShort(0)
            sys.position(geomOff + 0x18); sys.putLong(sysBase + vbOff)
            sys.position(geomOff + 0x38); sys.putLong(sysBase + ibOff)
            sys.position(geomOff + 0x58); sys.putInt(3); sys.putInt(1); sys.putShort(3)
            sys.position(vbOff + 0x08); sys.putShort(32)
            sys.position(vbOff + 0x10); sys.putLong(gfxBase)
            sys.position(vbOff + 0x18); sys.putInt(3)
            sys.position(vbOff + 0x30); sys.putLong(sysBase + declOff)
            sys.position(declOff); sys.putInt(0x49); sys.putShort(32); sys.put(0); sys.put(3)
            sys.putLong((6L shl 0) or (6L shl 12) or (5L shl 24))
            sys.position(ibOff + 0x08); sys.putInt(3)
            sys.position(ibOff + 0x10); sys.putLong(gfxBase + 0x100)
        }
        writeModel(0x480, 0x4A0, 0x4E0, 0x560, 0x5A0, 0x5D0)

        // Skeleton at 0x600 (0x60 bytes): 4 bones at 0x660 (chassis, forks, wheel_lf, wheel_rf)
        sys.position(0x600 + 0x20); sys.putLong(sysBase + 0x660)
        sys.position(0x600 + 0x5E); sys.putShort(4)
        fun writeBone80(off: Int, tx: Float, ty: Float, tz: Float, parent: Int, boneId: Int, nameOff: Int, name: String) {
            sys.position(off)
            sys.putFloat(0f); sys.putFloat(0f); sys.putFloat(0f); sys.putFloat(1f)
            sys.putFloat(tx); sys.putFloat(ty); sys.putFloat(tz); sys.putFloat(1f)
            sys.putFloat(1f); sys.putFloat(1f); sys.putFloat(1f); sys.putFloat(1f)
            sys.putShort(-1); sys.putShort(parent.toShort()); sys.putShort(0); sys.putShort(0)
            sys.putLong(sysBase + nameOff)
            sys.putShort(0); sys.putShort(boneId.toShort())
            sys.position(nameOff); sys.put(name.toByteArray(Charsets.US_ASCII)); sys.put(0)
        }
        writeBone80(0x660, 0f, 0f, 0f, -1, 0, 0x7A0, "chassis")
        writeBone80(0x6B0, 0f, 0.5f, 0.3f, 0, 10, 0x7B0, "forks")
        writeBone80(0x700, -0.8f, 1.2f, 0.3f, 0, 20, 0x7C0, "wheel_lf")
        writeBone80(0x750, 0.8f, 1.2f, 0.3f, 0, 21, 0x7D0, "wheel_rf")

        // PhysicsLODGroup at 0x800 -> PhysicsLOD1 at 0x820
        sys.position(0x800 + 0x10); sys.putLong(sysBase + 0x820)
        sys.position(0x820 + 0xC8); sys.putLong(sysBase + 0x950); sys.putLong(sysBase + 0x970) // GroupsPtr, ChildrenPtr
        sys.position(0x820 + 0xF0); sys.putLong(sysBase + 0xA00) // GroupNamesPointer -> packed contiguous strings!
        // Put +0x114 = 1 (smaller!) and +0x115 = 3 (actual ChildrenCount!) and +0x116 = 3 (GroupsCount!)
        sys.position(0x820 + 0x114); sys.put(1); sys.put(3); sys.put(3)

        // Packed null-terminated GroupNames at 0xA00 (not char**!)
        sys.position(0xA00)
        sys.put("extra_part".toByteArray(Charsets.US_ASCII)); sys.put(0)
        sys.put("wheel_lf".toByteArray(Charsets.US_ASCII)); sys.put(0)
        sys.put("wheel_rf".toByteArray(Charsets.US_ASCII)); sys.put(0)

        // Groups array at 0x950 (empty inline strings so packed GroupNamesPointer at +0xF0 is exercised)
        sys.position(0x950); sys.putLong(sysBase + 0xA80); sys.putLong(sysBase + 0xB00); sys.putLong(sysBase + 0xB80)

        // Children array at 0x970 (3 children: [0]=group 0 bone 10, [1]=group 1 bone 20 wheel_lf, [2]=group 2 bone 21 wheel_rf null drawable)
        sys.position(0x970); sys.putLong(sysBase + 0xC00); sys.putLong(sysBase + 0xCE0); sys.putLong(sysBase + 0xDC0)

        sys.position(0xC00 + 0x18); sys.putShort(0); sys.putShort(10)
        sys.position(0xC00 + 0xA0); sys.putLong(sysBase + 0xE80)
        sys.position(0xE80 + 0x50); sys.putLong(sysBase + 0xF20)
        writeModel(0xF20, 0xF40, 0xF80, 0x1000, 0x1040, 0x1070)

        sys.position(0xCE0 + 0x18); sys.putShort(1); sys.putShort(20)
        sys.position(0xCE0 + 0xA0); sys.putLong(sysBase + 0x1100)
        sys.position(0x1100 + 0x50); sys.putLong(sysBase + 0x11A0)
        writeModel(0x11A0, 0x11C0, 0x1200, 0x1280, 0x12C0, 0x12F0)

        // Child 2: wheel_rf with null UndamagedEntity -> instanced from wheel_lf and X-mirrored + winding flipped!
        sys.position(0xDC0 + 0x18); sys.putShort(2); sys.putShort(21)
        sys.position(0xDC0 + 0xA0); sys.putLong(0L)

        // GFX buffer: first vertex at local (0.2, 0, 0) -> on wheel_lf X = -0.6, on wheel_rf mirrored X = +0.6 (not +1.0!)
        val gfx = ByteBuffer.allocate(0x200).order(ByteOrder.LITTLE_ENDIAN)
        val verts = arrayOf(
            floatArrayOf(0.2f, 0f, 0f, 1f, 0f, 0f, 0f, 0f),
            floatArrayOf(0.5f, 0f, 0f, 1f, 0f, 0f, 1f, 0f),
            floatArrayOf(0.2f, 0.5f, 0f, 1f, 0f, 0f, 0f, 1f)
        )
        for (v in verts) v.forEach { gfx.putFloat(it) }
        gfx.position(0x100); gfx.putShort(0); gfx.putShort(1); gfx.putShort(2)

        val built = Rsc7Bytes(162, sys.array(), gfx.array())
        val payload = com.example.rpf.Rsc7Payload(
            com.example.rpf.Rsc7Header(Rpf7Archive.RSC7_MAGIC, 162, built.sysFlags, built.gfxFlags, sys.capacity(), gfx.capacity()),
            sys.array(),
            gfx.array()
        )
        val decoded = YftDecoder.decode(payload, "110i2019")

        // All 3 frag children + primary body decoded even though b114 == 1 and b115 == 3
        assertEquals(4, decoded.subMeshes.size)
        assertEquals(0, decoded.diagnostics.failedOrUnsupportedParts)
        assertTrue(decoded.diagnostics.fragmentPartNames.contains("extra_part"))
        assertTrue(decoded.diagnostics.fragmentPartNames.contains("wheel_lf"))
        assertTrue(decoded.diagnostics.fragmentPartNames.contains("wheel_rf"))

        // Generic placeholder smallspec deprioritized behind real LiverySampler texture, and dark black tint retained
        val mat = decoded.materials[0]
        assertEquals(VehicleMaterialType.CAR_PAINT, mat.materialType)
        assertEquals("wave_fairing_diff", mat.diffuseTextureName)
        assertNotNull(mat.shaderDiffuseTint)
        assertEquals(0.01f, mat.shaderDiffuseTint!![0], 0.001f)

        // wheel_rf X mirrored: -0.2 + 0.8 = 0.6, and triangle winding flipped (0, 2, 1)
        val wheelRf = decoded.subMeshes.first { it.name.startsWith("wheel_rf") }
        assertEquals(0.6f, wheelRf.interleavedVertices[0], 0.01f)
        assertEquals(0, wheelRf.indices[0])
        assertEquals(2, wheelRf.indices[1])
        assertEquals(1, wheelRf.indices[2])

        // Verify R8G8B8 (20) 3-byte BGR -> RGBA8 decoding
        val bgr = byteArrayOf(0x11, 0x22, 0x33)
        val rgba = BcnDecoder.decodeToRgba8(bgr, 0, 1, 1, RageTextureFormat.R8G8B8)
        assertEquals(0x33, rgba[0].toInt() and 0xFF)
        assertEquals(0x22, rgba[1].toInt() and 0xFF)
        assertEquals(0x11, rgba[2].toInt() and 0xFF)
        assertEquals(0xFF, rgba[3].toInt() and 0xFF)
    }

    @Test
    fun `carcols and carvariations parser resolves authentic black spawn paint and custom palette indices`() {
        val carcolsXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <CVehicleModelInfoVarGlobal>
              <Colors>
                <Item><color value="0xFF102030"/></Item>
              </Colors>
            </CVehicleModelInfoVarGlobal>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val carvarsXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <CVehicleModelInfoVariation>
              <variationData>
                <Item>
                  <modelName>bc</modelName>
                  <colors>
                    <Item>
                      <indices content="char_array">0 161 0 156 12</indices>
                    </Item>
                  </colors>
                </Item>
              </variationData>
            </CVehicleModelInfoVariation>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val customCols = CarVariationsParser.parseCarCols(carcolsXml)
        assertEquals(1, customCols.size)
        val parsedVars = CarVariationsParser.parseCarVariations(carvarsXml, customCols)
        val bcColors = parsedVars["bc"]
        assertNotNull(bcColors)
        // Index 0 = 0x0D1116 (dark metallic black)
        assertEquals(0x0D / 255f, bcColors!!.primaryRgb[0], 0.01f)
        assertEquals(0x11 / 255f, bcColors.primaryRgb[1], 0.01f)
        assertEquals(0x16 / 255f, bcColors.primaryRgb[2], 0.01f)
        // Index 161 = custom 0x102030
        assertEquals(0x10 / 255f, bcColors.secondaryRgb[0], 0.01f)
        assertEquals(0x20 / 255f, bcColors.secondaryRgb[1], 0.01f)
        assertEquals(0x30 / 255f, bcColors.secondaryRgb[2], 0.01f)

        val roundTrip = VehiclePaintColors.fromCacheString(bcColors.toCacheString())
        assertNotNull(roundTrip)
        assertEquals(bcColors.primaryRgb[0], roundTrip!!.primaryRgb[0], 0.001f)
        assertNotNull(roundTrip.interiorRgb)
    }

    @Test
    fun `multi child FragTypeGroup sharing group and bone preserves every child submesh`() {
        val sys = ByteBuffer.allocate(0x1800).order(ByteOrder.LITTLE_ENDIAN)
        val sysBase = 0x50000000L
        val gfxBase = 0x60000000L

        // FragType at 0x000 -> Primary Drawable at 0x100, PhysicsLODGroup at 0x800
        sys.position(0x30); sys.putLong(sysBase + 0x100)
        sys.position(0xF0); sys.putLong(sysBase + 0x800)

        // Drawable at 0x100 -> ShaderGroup at 0x180, Skeleton at 0x600, LOD0 at 0x480
        sys.position(0x100 + 0x10); sys.putLong(sysBase + 0x180)
        sys.putLong(sysBase + 0x600)
        sys.position(0x100 + 0x50); sys.putLong(sysBase + 0x480)

        // ShaderGroup at 0x180 -> 1 shader
        sys.position(0x180 + 0x08); sys.putLong(0L)
        sys.putLong(sysBase + 0x1A0); sys.putShort(1); sys.putShort(1); sys.putInt(0)
        sys.position(0x1A0); sys.putLong(sysBase + 0x1C0)
        sys.position(0x1C0); sys.putLong(sysBase + 0x200); sys.putInt(JenkinsHash.hash("vehicle_mesh").toInt())
        sys.put(1); sys.put(0); sys.putShort(0); sys.putShort(20); sys.putShort(16); sys.putInt(0)
        sys.putInt(JenkinsHash.hash("vehicle_mesh.sps").toInt())
        sys.position(0x200); sys.put(0); sys.put(0); sys.putShort(0); sys.putInt(0); sys.putLong(sysBase + 0x280)
        sys.position(0x210); sys.putInt(JenkinsHash.hash("DiffuseSampler").toInt())
        sys.position(0x280 + 0x28); sys.putLong(sysBase + 0x2D0)
        sys.position(0x2D0); sys.put("engine_diff".toByteArray(Charsets.US_ASCII)); sys.put(0)

        fun writeModel(lodOff: Int, modelOff: Int, geomOff: Int, vbOff: Int, ibOff: Int, declOff: Int) {
            sys.position(lodOff); sys.putLong(sysBase + lodOff + 0x10); sys.putShort(1); sys.putShort(1); sys.putInt(0)
            sys.position(lodOff + 0x10); sys.putLong(sysBase + modelOff)
            sys.position(modelOff + 0x08); sys.putLong(sysBase + modelOff + 0x30); sys.putShort(1); sys.putShort(1); sys.putInt(0)
            sys.position(modelOff + 0x20); sys.putLong(sysBase + modelOff + 0x38)
            sys.position(modelOff + 0x30); sys.putLong(sysBase + geomOff)
            sys.position(modelOff + 0x38); sys.putShort(0)
            sys.position(geomOff + 0x18); sys.putLong(sysBase + vbOff)
            sys.position(geomOff + 0x38); sys.putLong(sysBase + ibOff)
            sys.position(geomOff + 0x58); sys.putInt(3); sys.putInt(1); sys.putShort(3)
            sys.position(vbOff + 0x08); sys.putShort(32)
            sys.position(vbOff + 0x10); sys.putLong(gfxBase)
            sys.position(vbOff + 0x18); sys.putInt(3)
            sys.position(vbOff + 0x30); sys.putLong(sysBase + declOff)
            sys.position(declOff); sys.putInt(0x49); sys.putShort(32); sys.put(0); sys.put(3)
            sys.putLong((6L shl 0) or (6L shl 12) or (5L shl 24))
            sys.position(ibOff + 0x08); sys.putInt(3)
            sys.position(ibOff + 0x10); sys.putLong(gfxBase + 0x100)
        }
        writeModel(0x480, 0x4A0, 0x4E0, 0x560, 0x5A0, 0x5D0)

        // Skeleton: 1 bone ("chassis")
        sys.position(0x600 + 0x20); sys.putLong(sysBase + 0x660)
        sys.position(0x600 + 0x5E); sys.putShort(1)
        sys.position(0x660)
        sys.putFloat(0f); sys.putFloat(0f); sys.putFloat(0f); sys.putFloat(1f)
        sys.putFloat(0f); sys.putFloat(0f); sys.putFloat(0f); sys.putFloat(1f)
        sys.putFloat(1f); sys.putFloat(1f); sys.putFloat(1f); sys.putFloat(1f)
        sys.putShort(-1); sys.putShort(-1); sys.putShort(0); sys.putShort(0)
        sys.putLong(sysBase + 0x6D0); sys.putShort(0); sys.putShort(0)
        sys.position(0x6D0); sys.put("chassis".toByteArray(Charsets.US_ASCII)); sys.put(0)

        // PhysicsLODGroup at 0x800 -> PhysicsLOD1 at 0x820
        sys.position(0x800 + 0x10); sys.putLong(sysBase + 0x820)
        sys.position(0x820 + 0xC8); sys.putLong(sysBase + 0x950); sys.putLong(sysBase + 0x970)
        // Set b114=1, b115=1, b116=1 (groups), b117=2 (2 children sharing the SAME group 0 and bone 0!)
        sys.position(0x820 + 0x114); sys.put(1); sys.put(1); sys.put(1); sys.put(2)

        // Group 0 at 0xA00
        sys.position(0x950); sys.putLong(sysBase + 0xA00)
        sys.position(0xA00 + 0x66); sys.put(0); sys.put(2) // childIndex=0, childrenCount=2
        sys.position(0xA00 + 0x70); sys.put("chassis".toByteArray(Charsets.US_ASCII)); sys.put(0)

        // Children array: Child 0 at 0xB00, Child 1 at 0xBE0 — both share groupIndex=0 and boneIndex=0!
        sys.position(0x970); sys.putLong(sysBase + 0xB00); sys.putLong(sysBase + 0xBE0)

        sys.position(0xB00 + 0x18); sys.putShort(0); sys.putShort(0)
        sys.position(0xB00 + 0xA0); sys.putLong(sysBase + 0xD00)
        sys.position(0xD00 + 0x50); sys.putLong(sysBase + 0xD80)
        writeModel(0xD80, 0xDA0, 0xDE0, 0xE60, 0xEA0, 0xED0)

        sys.position(0xBE0 + 0x18); sys.putShort(0); sys.putShort(0)
        sys.position(0xBE0 + 0xA0); sys.putLong(sysBase + 0x1000)
        sys.position(0x1000 + 0x50); sys.putLong(sysBase + 0x1080)
        writeModel(0x1080, 0x10A0, 0x10E0, 0x1160, 0x11A0, 0x11D0)

        val gfx = ByteBuffer.allocate(0x200).order(ByteOrder.LITTLE_ENDIAN)
        repeat(3) {
            gfx.putFloat(0f); gfx.putFloat(0f); gfx.putFloat(0f)
            gfx.putFloat(0f); gfx.putFloat(0f); gfx.putFloat(1f)
            gfx.putFloat(0f); gfx.putFloat(0f)
        }
        gfx.position(0x100); gfx.putShort(0); gfx.putShort(1); gfx.putShort(2)

        val built = Rsc7Bytes(162, sys.array(), gfx.array())
        val payload = com.example.rpf.Rsc7Payload(
            com.example.rpf.Rsc7Header(Rpf7Archive.RSC7_MAGIC, 162, built.sysFlags, built.gfxFlags, sys.capacity(), gfx.capacity()),
            sys.array(),
            gfx.array()
        )
        val decoded = YftDecoder.decode(payload, "bc")
        // 1 primary + 2 children in the same group = 3 submeshes (nothing dropped due to semanticKey collision!)
        assertEquals(3, decoded.subMeshes.size)
        assertEquals(0, decoded.diagnostics.failedOrUnsupportedParts)
    }

    @Test
    fun `colour0 vertex attribute unpacking, detail sampler capture, and padded uncompressed ytd stride`() {
        val sys = ByteBuffer.allocate(0xA00).order(ByteOrder.LITTLE_ENDIAN)
        val sysBase = 0x50000000L
        val gfxBase = 0x60000000L

        // Drawable v165 directly
        sys.position(0x10); sys.putLong(sysBase + 0x100)
        sys.position(0x50); sys.putLong(sysBase + 0x380)

        // ShaderGroup with DetailSampler + DiffuseSampler
        sys.position(0x100 + 0x08); sys.putLong(0L)
        sys.putLong(sysBase + 0x120); sys.putShort(1); sys.putShort(1); sys.putInt(0)
        sys.position(0x120); sys.putLong(sysBase + 0x140)
        sys.position(0x140); sys.putLong(sysBase + 0x180); sys.putInt(JenkinsHash.hash("vehicle_carbon").toInt())
        sys.put(2); sys.put(0); sys.putShort(0); sys.putShort(40); sys.putShort(32); sys.putInt(0)
        sys.putInt(JenkinsHash.hash("vehicle_carbon.sps").toInt())

        sys.position(0x180); sys.put(0); sys.put(0); sys.putShort(0); sys.putInt(0); sys.putLong(sysBase + 0x220)
        sys.position(0x190); sys.put(0); sys.put(0); sys.putShort(0); sys.putInt(0); sys.putLong(sysBase + 0x260)
        sys.position(0x1A0)
        sys.putInt(JenkinsHash.hash("DiffuseSampler").toInt())
        sys.putInt(JenkinsHash.hash("DetailSampler").toInt())
        sys.position(0x220 + 0x28); sys.putLong(sysBase + 0x2B0)
        sys.position(0x2B0); sys.put("carbon_diff".toByteArray(Charsets.US_ASCII)); sys.put(0)
        sys.position(0x260 + 0x28); sys.putLong(sysBase + 0x2D0)
        sys.position(0x2D0); sys.put("carbon_weave_d".toByteArray(Charsets.US_ASCII)); sys.put(0)

        // DrawableModel LOD0 with 36-byte vertex: Position(bit0,F3=6), Normal(bit3,F3=6), Colour0(bit4,Color=4), TexCoord0(bit6,F2=5)
        sys.position(0x380); sys.putLong(sysBase + 0x390); sys.putShort(1); sys.putShort(1); sys.putInt(0)
        sys.position(0x390); sys.putLong(sysBase + 0x3B0)
        sys.position(0x3B0 + 0x08); sys.putLong(sysBase + 0x3E0); sys.putShort(1); sys.putShort(1); sys.putInt(0)
        sys.position(0x3B0 + 0x20); sys.putLong(sysBase + 0x3E8)
        sys.position(0x3E0); sys.putLong(sysBase + 0x400)
        sys.position(0x3E8); sys.putShort(0)

        sys.position(0x400 + 0x18); sys.putLong(sysBase + 0x480)
        sys.position(0x400 + 0x38); sys.putLong(sysBase + 0x4C0)
        sys.position(0x400 + 0x58); sys.putInt(3); sys.putInt(1); sys.putShort(3)

        sys.position(0x480 + 0x08); sys.putShort(36)
        sys.position(0x480 + 0x10); sys.putLong(gfxBase)
        sys.position(0x480 + 0x18); sys.putInt(3)
        sys.position(0x480 + 0x30); sys.putLong(sysBase + 0x500)

        // Flags = (1<<0) | (1<<3) | (1<<4) | (1<<6) = 0x59
        sys.position(0x500); sys.putInt(0x59); sys.putShort(36); sys.put(0); sys.put(4)
        // Packed nibbles: bit0=6(Float3), bit3=6(Float3), bit4=9(Color BGRA), bit6=5(Float2)
        sys.putLong((6L shl 0) or (6L shl 12) or (9L shl 16) or (5L shl 24))

        sys.position(0x4C0 + 0x08); sys.putInt(3)
        sys.position(0x4C0 + 0x10); sys.putLong(gfxBase + 0x100)

        val gfx = ByteBuffer.allocate(0x200).order(ByteOrder.LITTLE_ENDIAN)
        repeat(3) {
            gfx.putFloat(0f); gfx.putFloat(0f); gfx.putFloat(0f) // pos
            gfx.putFloat(0f); gfx.putFloat(0f); gfx.putFloat(1f) // norm
            // BGRA bytes -> B=0x20, G=0x40, R=0x80, A=0xFF
            gfx.put(0x20.toByte()); gfx.put(0x40.toByte()); gfx.put(0x80.toByte()); gfx.put(0xFF.toByte())
            gfx.putFloat(0.25f); gfx.putFloat(0.75f) // uv
        }
        gfx.position(0x100); gfx.putShort(0); gfx.putShort(1); gfx.putShort(2)

        val built = Rsc7Bytes(165, sys.array(), gfx.array())
        val payload = com.example.rpf.Rsc7Payload(
            com.example.rpf.Rsc7Header(Rpf7Archive.RSC7_MAGIC, 165, built.sysFlags, built.gfxFlags, sys.capacity(), gfx.capacity()),
            sys.array(),
            gfx.array()
        )
        val decoded = YftDecoder.decode(payload, "bc")
        val mat = decoded.materials[0]
        assertEquals(VehicleMaterialType.DARK_TRIM, mat.materialType)
        assertEquals("carbon_weave_d", mat.detailTextureName)
        val sm = decoded.subMeshes[0]
        assertEquals(36, sm.interleavedVertices.size) // 3 verts * 12 floats
        assertEquals(0x80 / 255f, sm.interleavedVertices[8], 0.01f)
        assertEquals(0x40 / 255f, sm.interleavedVertices[9], 0.01f)
        assertEquals(0x20 / 255f, sm.interleavedVertices[10], 0.01f)
        assertEquals(1.0f, sm.interleavedVertices[11], 0.01f)

        // Verify padded rowStride=16 on 2x2 A8R8G8B8 (row 0 = blue, 8 bytes pad, row 1 = red)
        val padded = ByteArray(32)
        // row 0 px 0,1: BGRA = FF,00,00,FF
        for (px in 0..1) {
            padded[px * 4 + 0] = 0xFF.toByte(); padded[px * 4 + 3] = 0xFF.toByte()
        }
        // row 1 starts at byte 16: BGRA = 00,00,FF,FF (red)
        for (px in 0..1) {
            padded[16 + px * 4 + 2] = 0xFF.toByte(); padded[16 + px * 4 + 3] = 0xFF.toByte()
        }
        val rgba = BcnDecoder.decodeToRgba8(padded, 0, 2, 2, RageTextureFormat.A8R8G8B8, rowStride = 16)
        assertEquals(0xFF, rgba[2 * 4 + 0].toInt() and 0xFF) // row 1 px 0 R == 255
        assertEquals(0x00, rgba[2 * 4 + 2].toInt() and 0xFF) // row 1 px 0 B == 0
    }

    @Test
    fun `frag children with swapped BoneID ge 512 at 0x18 and orphan wheel bones are all decoded`() {
        val sys = ByteBuffer.allocate(0x1600).order(ByteOrder.LITTLE_ENDIAN)
        val sysBase = 0x50000000L
        val gfxBase = 0x60000000L

        fun writeModel(lodListOff: Int, modelOff: Int, geomOff: Int, vbOff: Int, ibOff: Int, declOff: Int) {
            sys.position(lodListOff)
            sys.putLong(sysBase + lodListOff + 0x10); sys.putShort(1); sys.putShort(1); sys.putInt(0)
            sys.position(lodListOff + 0x10); sys.putLong(sysBase + modelOff)
            sys.position(modelOff + 0x08); sys.putLong(sysBase + modelOff + 0x30); sys.putShort(1); sys.putShort(1); sys.putInt(0)
            sys.position(modelOff + 0x20); sys.putLong(sysBase + modelOff + 0x38)
            sys.position(modelOff + 0x30); sys.putLong(sysBase + geomOff)
            sys.position(modelOff + 0x38); sys.putShort(0)
            sys.position(geomOff + 0x18); sys.putLong(sysBase + vbOff)
            sys.position(geomOff + 0x38); sys.putLong(sysBase + ibOff)
            sys.position(geomOff + 0x58); sys.putInt(3); sys.putInt(1); sys.putShort(3)
            sys.position(vbOff + 0x08); sys.putShort(32)
            sys.position(vbOff + 0x10); sys.putLong(gfxBase)
            sys.position(vbOff + 0x18); sys.putInt(3)
            sys.position(vbOff + 0x30); sys.putLong(sysBase + declOff)
            sys.position(declOff)
            sys.putInt(0x49); sys.putShort(32); sys.put(0); sys.put(3)
            sys.putLong((6L shl 0) or (6L shl 12) or (5L shl 24))
            sys.position(ibOff + 0x08); sys.putInt(3)
            sys.position(ibOff + 0x10); sys.putLong(gfxBase + 0x100)
        }

        // FragType -> Drawable at 0x100, PhysicsLODGroup at 0x900
        sys.position(0x30); sys.putLong(sysBase + 0x100)
        sys.position(0xF0); sys.putLong(sysBase + 0x900)

        // Drawable at 0x100 -> ShaderGroup 0x180, Skeleton 0x600, LOD0 0x480
        sys.position(0x100 + 0x10); sys.putLong(sysBase + 0x180); sys.putLong(sysBase + 0x600)
        sys.position(0x100 + 0x50); sys.putLong(sysBase + 0x480)

        // ShaderGroup with 2 shaders: vehicle_paint3 (Primary) and vehicle_paint1_carbon_enveff (DARK_TRIM)
        sys.position(0x180 + 0x08); sys.putLong(0L)
        sys.putLong(sysBase + 0x1A0); sys.putShort(2); sys.putShort(2); sys.putInt(0)
        sys.position(0x1A0); sys.putLong(sysBase + 0x1C0); sys.putLong(sysBase + 0x200)
        sys.position(0x1C0); sys.putLong(0L); sys.putInt(JenkinsHash.hash("vehicle_paint3").toInt())
        sys.put(0); sys.put(0); sys.putShort(0); sys.putShort(0); sys.putShort(0); sys.putInt(0)
        sys.putInt(JenkinsHash.hash("vehicle_paint3.sps").toInt())
        sys.position(0x200); sys.putLong(0L); sys.putInt(JenkinsHash.hash("vehicle_paint1_carbon_enveff").toInt())
        sys.put(0); sys.put(0); sys.putShort(0); sys.putShort(0); sys.putShort(0); sys.putInt(0)
        sys.putInt(JenkinsHash.hash("vehicle_paint1_carbon_enveff.sps").toInt())

        writeModel(0x480, 0x4A0, 0x4E0, 0x560, 0x5A0, 0x5D0)

        // Skeleton at 0x600 with 5 80-byte bones: chassis (id=1495), wheel_lf (id=24818), wheel_rf (id=24819), wheel_lr (id=24820), wheel_rr (id=24821)
        sys.position(0x600 + 0x20); sys.putLong(sysBase + 0x670)
        sys.position(0x600 + 0x5E); sys.putShort(5)
        fun writeBone80(slot: Int, tx: Float, ty: Float, tz: Float, bId: Int, name: String) {
            val off = 0x670 + slot * 80
            val nameOff = 0x820 + slot * 16
            sys.position(off)
            sys.putFloat(0f); sys.putFloat(0f); sys.putFloat(0f); sys.putFloat(1f)
            sys.putFloat(tx); sys.putFloat(ty); sys.putFloat(tz); sys.putFloat(1f)
            sys.putFloat(1f); sys.putFloat(1f); sys.putFloat(1f); sys.putFloat(1f)
            sys.putShort(-1); sys.putShort(if (slot == 0) -1 else 0); sys.putShort(0); sys.putShort(0)
            sys.putLong(sysBase + nameOff); sys.putShort(0); sys.putShort(bId.toShort())
            sys.position(nameOff); sys.put(name.toByteArray(Charsets.US_ASCII)); sys.put(0)
        }
        writeBone80(0, 0f, 0f, 0f, 1495, "chassis")
        writeBone80(1, -0.85f, 1.35f, 0.35f, 24818, "wheel_lf")
        writeBone80(2, 0.85f, 1.35f, 0.35f, 24819, "wheel_rf")
        writeBone80(3, -0.85f, -1.35f, 0.35f, 24820, "wheel_lr")
        writeBone80(4, 0.85f, -1.35f, 0.35f, 24821, "wheel_rr")

        // PhysicsLODGroup at 0x900 -> PhysicsLOD1 at 0x920
        sys.position(0x900 + 0x10); sys.putLong(sysBase + 0x920)
        sys.position(0x920 + 0xC8); sys.putLong(sysBase + 0xA60); sys.putLong(sysBase + 0xA80)
        sys.position(0x920 + 0x114); sys.put(2); sys.put(2); sys.put(2); sys.put(2) // 2 groups, 2 children

        // Groups 0 ("chassis") & 1 ("wheel_lf")
        sys.position(0xA60); sys.putLong(sysBase + 0xB00); sys.putLong(sysBase + 0xB80)
        sys.position(0xB00 + 0x66); sys.put(0); sys.put(1)
        sys.position(0xB00 + 0x70); sys.put("chassis".toByteArray(Charsets.US_ASCII)); sys.put(0)
        sys.position(0xB80 + 0x66); sys.put(1); sys.put(1)
        sys.position(0xB80 + 0x70); sys.put("wheel_lf".toByteArray(Charsets.US_ASCII)); sys.put(0)

        // Children 0 & 1 stored with SWAPPED layout: +0x18 = BoneID (>= 512!), +0x1A = GroupIndex!
        sys.position(0xA80); sys.putLong(sysBase + 0xC00); sys.putLong(sysBase + 0xCC0)
        sys.position(0xC00 + 0x18); sys.putShort(1495.toShort()); sys.putShort(0) // BoneID=1495 >= 512!
        sys.position(0xC00 + 0xA0); sys.putLong(sysBase + 0xE00)
        sys.position(0xE00 + 0x50); sys.putLong(sysBase + 0xE80)
        writeModel(0xE80, 0xEA0, 0xEE0, 0xF60, 0xFA0, 0xFD0)

        sys.position(0xCC0 + 0x18); sys.putShort(24818.toShort()); sys.putShort(1) // BoneID=24818 >= 512!
        sys.position(0xCC0 + 0xA0); sys.putLong(sysBase + 0x1100)
        sys.position(0x1100 + 0x50); sys.putLong(sysBase + 0x1180)
        writeModel(0x1180, 0x11A0, 0x11E0, 0x1260, 0x12A0, 0x12D0)

        val gfx = ByteBuffer.allocate(0x200).order(ByteOrder.LITTLE_ENDIAN)
        repeat(3) {
            gfx.putFloat(0f); gfx.putFloat(0f); gfx.putFloat(0f)
            gfx.putFloat(0f); gfx.putFloat(0f); gfx.putFloat(1f)
            gfx.putFloat(0f); gfx.putFloat(0f)
        }
        gfx.position(0x100); gfx.putShort(0); gfx.putShort(1); gfx.putShort(2)

        val built = Rsc7Bytes(162, sys.array(), gfx.array())
        val payload = com.example.rpf.Rsc7Payload(
            com.example.rpf.Rsc7Header(Rpf7Archive.RSC7_MAGIC, 162, built.sysFlags, built.gfxFlags, sys.capacity(), gfx.capacity()),
            sys.array(),
            gfx.array()
        )
        val decoded = YftDecoder.decode(payload, "bmwm8")

        // Verify vehicle_paint3 maps to primary layer 1 and vehicle_paint1_carbon_enveff maps to DARK_TRIM
        assertEquals(VehicleMaterialType.CAR_PAINT, decoded.materials[0].materialType)
        assertEquals(1, decoded.materials[0].paintLayer)
        assertEquals(VehicleMaterialType.DARK_TRIM, decoded.materials[1].materialType)

        // Primary body + 2 FragChildren (chassis + wheel_lf) + 3 orphan wheel skeleton bones (wheel_rf, wheel_lr, wheel_rr) = 6 submeshes
        assertEquals(6, decoded.subMeshes.size)
        assertTrue(decoded.subMeshes.any { it.name.startsWith("wheel_lf_") })
        assertTrue(decoded.subMeshes.any { it.name.startsWith("wheel_rf_") })
        assertTrue(decoded.subMeshes.any { it.name.startsWith("wheel_lr_") })
        assertTrue(decoded.subMeshes.any { it.name.startsWith("wheel_rr_") })
        assertEquals(0, decoded.diagnostics.failedOrUnsupportedParts)
    }

    @Test
    fun `rbf0 binary carvariations, item value indices, and ytd format 60 disambiguation work`() {
        // 1. YTD code 60u disambiguation
        assertEquals(RageTextureFormat.R8, RageTextureFormat.fromCode(60u, width = 64, stride = 64))
        assertEquals(RageTextureFormat.V8U8, RageTextureFormat.fromCode(60u, width = 64, stride = 128))

        // 2. CarVariations XML with <Item value="..."/> children and -1 sentinel
        val itemXml = """
            <CVehicleModelInfoVariation>
              <variationData>
                <Item>
                  <modelName>bmwm8</modelName>
                  <colors>
                    <Item>
                      <indices>
                        <Item value="73"/>
                        <Item value="0"/>
                        <Item value="-1"/>
                        <Item value="156"/>
                        <Item value="-1"/>
                      </indices>
                    </Item>
                  </colors>
                </Item>
              </variationData>
            </CVehicleModelInfoVariation>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val parsedXmlVars = com.example.scanner.CarVariationsParser.parseCarVariations(itemXml)
        val bmwm8Colors = parsedXmlVars["bmwm8"]
        assertNotNull(bmwm8Colors)
        assertEquals(0x23 / 255f, bmwm8Colors!!.primaryRgb[0], 0.01f)
        assertEquals(0x54 / 255f, bmwm8Colors.primaryRgb[1], 0.01f)
        assertEquals(0xA1 / 255f, bmwm8Colors.primaryRgb[2], 0.01f)
        assertTrue(bmwm8Colors.interiorRgb == null)

        // 3. Binary RBF0 carvariations stream
        val rbf = ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN)
        fun writeDesc(idx: Int, type: Int, name: String) {
            rbf.put(idx.toByte())
            rbf.put(type.toByte())
            val b = name.toByteArray(Charsets.UTF_8)
            rbf.putShort(b.size.toShort())
            rbf.put(b)
        }
        fun writeStructHdr(pendingAttrs: Int = 0) {
            rbf.putShort(pendingAttrs.toShort()); rbf.putShort(0); rbf.putShort(0)
        }
        fun writeClose() { rbf.put(0xFF.toByte()); rbf.put(0xFF.toByte()) }

        rbf.put("RBF0".toByteArray(Charsets.US_ASCII))
        writeDesc(0, 0x00, "CVehicleModelInfoVariation"); writeStructHdr()
        writeDesc(1, 0x00, "variationData"); writeStructHdr()
        writeDesc(2, 0x00, "Item"); writeStructHdr()
        writeDesc(3, 0x60, "modelName"); rbf.putShort(5); rbf.put("bmwm8".toByteArray(Charsets.US_ASCII))
        writeDesc(4, 0x00, "colors"); writeStructHdr()
        rbf.put(2); rbf.put(0); writeStructHdr() // reuse Item
        writeDesc(5, 0x00, "indices"); writeStructHdr(1)
        writeDesc(6, 0x60, "content"); rbf.putShort(10); rbf.put("char_array".toByteArray(Charsets.US_ASCII))
        rbf.put(0xFD.toByte()); rbf.put(0xFF.toByte()); rbf.putInt(4)
        rbf.put(73); rbf.put(0); rbf.put(0); rbf.put(156.toByte())
        writeClose() // indices
        writeClose() // colors Item
        writeClose() // colors
        writeClose() // variation Item
        writeClose() // variationData
        writeClose() // root

        val rbfBytes = rbf.array().copyOfRange(0, rbf.position())
        val parsedRbfVars = com.example.scanner.CarVariationsParser.parseCarVariations(rbfBytes)
        val rbfBmwm8 = parsedRbfVars["bmwm8"]
        assertNotNull(rbfBmwm8)
        assertEquals(0x23 / 255f, rbfBmwm8!!.primaryRgb[0], 0.01f)
        assertEquals(0xA1 / 255f, rbfBmwm8.primaryRgb[2], 0.01f)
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

    private fun buildSampleVehicleYftRsc7(
        texName: String,
        normalName: String? = null,
        specName: String? = null,
        includeWheelChild: Boolean = false
    ): Rsc7Bytes {
        val sys = ByteBuffer.allocate(0xC00).order(ByteOrder.LITTLE_ENDIAN)
        val sysBase = 0x50000000L
        val gfxBase = 0x60000000L

        // FragType at 0x000 -> DrawablePointer at +0x30, PhysicsLODGroup at +0xF0
        sys.position(0x30)
        sys.putLong(sysBase + 0x100)
        if (includeWheelChild) {
            sys.position(0xF0)
            sys.putLong(sysBase + 0x700)
        }

        // Drawable at 0x100 -> ShaderGroup at +0x10, Skeleton at +0x18, Lod0 at +0x50
        val drawOff = 0x100
        sys.position(drawOff + 0x10)
        sys.putLong(sysBase + 0x180) // ShaderGroup
        if (includeWheelChild) {
            sys.putLong(sysBase + 0x500) // Skeleton
        }
        sys.position(drawOff + 0x50)
        sys.putLong(sysBase + 0x380) // Lod0 DrawableModels list

        // ShaderGroup at 0x180
        sys.position(0x180 + 0x08)
        sys.putLong(0L) // no embedded TXD
        sys.putLong(sysBase + 0x1A0) // Shaders list ptr
        sys.putShort(1); sys.putShort(1); sys.putInt(0)
        sys.position(0x1A0)
        sys.putLong(sysBase + 0x1C0) // ShaderFX 0

        // Build 4 parameters: DiffuseSampler (0), BumpSampler (0), SpecSampler (0), matDiffuseColor (1)
        data class ParamSpec(val hash: UInt, val type: Int, val dataOff: Int)
        val params = mutableListOf(
            ParamSpec(JenkinsHash.hash("DiffuseSampler"), 0, 0x280)
        )
        if (normalName != null) params.add(ParamSpec(JenkinsHash.hash("BumpSampler"), 0, 0x2C0))
        if (specName != null) params.add(ParamSpec(JenkinsHash.hash("SpecSampler"), 0, 0x300))
        params.add(ParamSpec(JenkinsHash.hash("matDiffuseColor"), 1, 0x340))

        // ShaderFX at 0x1C0
        sys.position(0x1C0)
        sys.putLong(sysBase + 0x200) // paramsPtr
        sys.putInt(JenkinsHash.hash("vehicle_paint1").toInt())
        sys.put(params.size.toByte()) // paramCount
        sys.put(0) // drawBucket
        sys.putShort(0) // flags
        sys.putShort((params.size * 20).toShort()) // +0x10 ParameterSize
        sys.putShort((params.size * 16).toShort()) // +0x12 ParameterDataSize
        sys.putInt(0) // +0x14 unknown14
        sys.putInt(JenkinsHash.hash("vehicle_paint1.sps").toInt()) // +0x18 FileNameHash

        // 16-byte ShaderParameters at 0x200 + uint32 hashes immediately after
        for ((idx, p) in params.withIndex()) {
            sys.position(0x200 + idx * 16)
            sys.put(p.type.toByte())
            sys.put(0); sys.putShort(0); sys.putInt(0) // 7 pad bytes
            sys.putLong(sysBase + p.dataOff)
        }
        val hashesOff = 0x200 + params.size * 16
        sys.position(hashesOff)
        for (p in params) {
            sys.putInt(p.hash.toInt())
        }

        // Write TextureRef structs (NamePointer at +0x28)
        fun writeTexRef(refOff: Int, nameOff: Int, str: String) {
            sys.position(refOff + 0x28)
            sys.putLong(sysBase + nameOff)
            sys.position(nameOff)
            sys.put(str.toByteArray(Charsets.UTF_8))
            sys.put(0)
        }
        writeTexRef(0x280, 0x350, texName)
        if (normalName != null) writeTexRef(0x2C0, 0x364, normalName)
        if (specName != null) writeTexRef(0x300, 0x374, specName)

        // matDiffuseColor Vector4 at 0x340
        sys.position(0x340)
        sys.putFloat(0.20f); sys.putFloat(0.55f); sys.putFloat(0.90f); sys.putFloat(1.0f)

        // Helper to write a DrawableModel + Geometry sharing GFX buffer
        fun writeDrawableModel(
            lodListOff: Int,
            modelOff: Int,
            geomOff: Int,
            vbOff: Int,
            ibOff: Int,
            declOff: Int
        ) {
            sys.position(lodListOff)
            sys.putLong(sysBase + lodListOff + 0x10)
            sys.putShort(1); sys.putShort(1); sys.putInt(0)
            sys.position(lodListOff + 0x10)
            sys.putLong(sysBase + modelOff)

            sys.position(modelOff + 0x08)
            sys.putLong(sysBase + modelOff + 0x30)
            sys.putShort(1); sys.putShort(1); sys.putInt(0)
            sys.position(modelOff + 0x20)
            sys.putLong(sysBase + modelOff + 0x38)
            sys.position(modelOff + 0x30)
            sys.putLong(sysBase + geomOff)
            sys.position(modelOff + 0x38)
            sys.putShort(0) // shader 0

            sys.position(geomOff + 0x18); sys.putLong(sysBase + vbOff)
            sys.position(geomOff + 0x38); sys.putLong(sysBase + ibOff)
            sys.position(geomOff + 0x58); sys.putInt(3); sys.putInt(1); sys.putShort(3)

            sys.position(vbOff + 0x08); sys.putShort(32)
            sys.position(vbOff + 0x10); sys.putLong(gfxBase)
            sys.position(vbOff + 0x18); sys.putInt(3)
            sys.position(vbOff + 0x30); sys.putLong(sysBase + declOff)

            sys.position(declOff)
            sys.putInt(0x49)
            sys.putShort(32)
            sys.put(0); sys.put(3)
            val types = (6L shl 0) or (6L shl 12) or (5L shl 24)
            sys.putLong(types)

            sys.position(ibOff + 0x08); sys.putInt(3)
            sys.position(ibOff + 0x10); sys.putLong(gfxBase + 0x100)
        }

        // Primary LOD0 model at 0x380..0x4F0
        writeDrawableModel(
            lodListOff = 0x380,
            modelOff = 0x3A0,
            geomOff = 0x3E0,
            vbOff = 0x460,
            ibOff = 0x4A0,
            declOff = 0x4D0
        )

        if (includeWheelChild) {
            // Skeleton at 0x500: BonesPointer at +0x20, BonesCount at +0x5E
            sys.position(0x500 + 0x20)
            sys.putLong(sysBase + 0x570)
            sys.position(0x500 + 0x5E)
            sys.putShort(2)

            // Bone 0 ("chassis") at 0x570 (64 bytes)
            fun writeBone(off: Int, tx: Float, ty: Float, tz: Float, parentIdx: Int, boneId: Int, nameOff: Int, name: String) {
                sys.position(off)
                sys.putFloat(0f); sys.putFloat(0f); sys.putFloat(0f); sys.putFloat(1f) // quat identity
                sys.putFloat(tx); sys.putFloat(ty); sys.putFloat(tz); sys.putFloat(1f)
                sys.putFloat(1f); sys.putFloat(1f); sys.putFloat(1f); sys.putFloat(1f)
                sys.putShort(-1) // nextSibling
                sys.putShort(parentIdx.toShort())
                sys.putShort(0) // flags
                sys.putShort(boneId.toShort())
                sys.putLong(sysBase + nameOff)
                sys.position(nameOff)
                sys.put(name.toByteArray(Charsets.US_ASCII)); sys.put(0)
            }
            writeBone(0x570, 0f, 0f, 0f, -1, 0, 0x600, "chassis")
            writeBone(0x5B0, 0.85f, 1.35f, 0.35f, 0, 42, 0x610, "wheel_lf")

            // PhysicsLODGroup at 0x700 -> PhysicsLOD1 at 0x720
            sys.position(0x700 + 0x10)
            sys.putLong(sysBase + 0x720)

            // PhysicsLOD1 at 0x720 -> GroupsPtr at +0xC8, ChildrenPtr at +0xD0, counts at +0x114
            sys.position(0x720 + 0xC8)
            sys.putLong(sysBase + 0x850)
            sys.putLong(sysBase + 0x860)
            sys.position(0x720 + 0x114)
            sys.put(1); sys.put(1); sys.put(1)

            // Group array & Group 0 at 0x870 (inline ASCII name "wheel_lf")
            sys.position(0x850); sys.putLong(sysBase + 0x870)
            sys.position(0x870); sys.put("wheel_lf".toByteArray(Charsets.US_ASCII)); sys.put(0)

            // Child array & FragTypeChild at 0x8A0 -> UndamagedEntity Drawable at 0x960
            sys.position(0x860); sys.putLong(sysBase + 0x8A0)
            sys.position(0x8A0 + 0x18)
            sys.putShort(0) // groupIndex
            sys.putShort(1) // boneIndex
            sys.position(0x8A0 + 0xA0)
            sys.putLong(sysBase + 0x960)

            // Child Drawable at 0x960 (no ShaderGroup -> inherits parent material!) -> LOD0 at 0xA50
            sys.position(0x960 + 0x50)
            sys.putLong(sysBase + 0xA50)
            writeDrawableModel(
                lodListOff = 0xA50,
                modelOff = 0xA70,
                geomOff = 0xAB0,
                vbOff = 0xB30,
                ibOff = 0xB70,
                declOff = 0xBA0
            )
        }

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
