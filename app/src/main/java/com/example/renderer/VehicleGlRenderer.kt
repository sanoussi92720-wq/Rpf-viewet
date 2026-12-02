package com.example.renderer

import android.graphics.Bitmap
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import com.example.yft.DecodedSubMesh
import com.example.yft.DecodedVehicleModel
import com.example.yft.VehicleMaterial
import com.example.yft.VehicleMaterialType
import com.example.ytd.DecodedTexture
import com.example.ytd.DecodedTextureDictionary
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.IntBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

class VehicleGlRenderer(
    private val onFirstFrameThumbnail: ((Bitmap) -> Unit)? = null
) : GLSurfaceView.Renderer {

    private class GpuMesh(
        val vao: Int,
        val vbo: Int,
        val ebo: Int,
        val indexCount: Int,
        val material: VehicleMaterial,
        val textureId: Int,
        val normalTexId: Int,
        val specTexId: Int,
        val detailTexId: Int,
        val diffuseIsNeutral: Boolean
    )

    private var vehicleProg = 0
    private var depthProg = 0
    private var floorProg = 0

    private var shadowFbo = 0
    private var shadowDepthTex = 0
    private val shadowSize = 1024

    private var floorVao = 0
    private var floorVbo = 0

    private var viewportW = 1
    private var viewportH = 1

    private val gpuMeshes = mutableListOf<GpuMesh>()
    private val uploadedTextures = mutableListOf<Int>()

    @Volatile
    private var activeModel: DecodedVehicleModel? = null
    @Volatile
    private var pendingModel: DecodedVehicleModel? = null
    @Volatile
    private var pendingTxd: DecodedTextureDictionary? = null
    @Volatile
    private var modelDirty = false

    @Volatile
    var backdrop: ShowroomBackdrop = ShowroomBackdrop.OBSIDIAN_STUDIO

    @Volatile
    var paintFinish: ShowroomPaintFinish = ShowroomPaintFinish.ORIGINAL

    @Volatile
    var cameraState: CameraState = CameraState()

    private var modelOffsetX = 0f
    private var modelOffsetY = 0f
    private var modelOffsetZ = 0f
    private var modelRadius = 2.6f
    private var turntableRadius = 3.2f
    private var hasCapturedThumbnail = false

    private val viewMat = FloatArray(16)
    private val projMat = FloatArray(16)
    private val viewProjMat = FloatArray(16)
    private val modelMat = FloatArray(16)
    private val lightViewMat = FloatArray(16)
    private val lightProjMat = FloatArray(16)
    private val lightMvpMat = FloatArray(16)

    fun setVehicle(model: DecodedVehicleModel, externalTxd: DecodedTextureDictionary?) {
        pendingModel = model
        pendingTxd = externalTxd
        modelDirty = true
        hasCapturedThumbnail = false
        computeFitBounds(model)
    }

    fun computeFitCamera(): CameraState {
        val dist = (modelRadius * 2.45f).coerceIn(2.2f, 24f)
        return cameraState.copy(
            distance = dist,
            targetX = 0f,
            targetY = (modelRadius * 0.24f).coerceIn(0.3f, 2.0f),
            targetZ = 0f
        )
    }

    fun applyPreset(preset: CameraPreset) {
        val dist = (modelRadius * 2.45f).coerceIn(2.2f, 24f)
        cameraState = cameraState.copy(
            yawDeg = preset.yawDeg,
            pitchDeg = preset.pitchDeg,
            distance = if (preset == CameraPreset.TOP) dist * 1.15f else dist,
            targetX = 0f,
            targetY = (modelRadius * 0.24f).coerceIn(0.3f, 2.0f),
            targetZ = 0f
        )
    }

    private fun computeFitBounds(model: DecodedVehicleModel) {
        val min = model.boundsMin
        val max = model.boundsMax
        val cx = (min[0] + max[0]) * 0.5f
        val cz = (min[2] + max[2]) * 0.5f
        val dx = (max[0] - min[0]) * 0.5f
        val dy = (max[1] - min[1]) * 0.5f
        val dz = (max[2] - min[2]) * 0.5f
        modelOffsetX = -cx
        modelOffsetY = -min[1] // Rest tires directly on ground plane Y=0
        modelOffsetZ = -cz
        modelRadius = kotlin.math.sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1.2f)
        turntableRadius = max(dx, dz) * 1.35f + 0.6f
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        vehicleProg = ShowroomShaders.compileProgram(ShowroomShaders.VEHICLE_VERT, ShowroomShaders.VEHICLE_FRAG)
        depthProg = ShowroomShaders.compileProgram(ShowroomShaders.DEPTH_VERT, ShowroomShaders.DEPTH_FRAG)
        floorProg = ShowroomShaders.compileProgram(ShowroomShaders.FLOOR_VERT, ShowroomShaders.FLOOR_FRAG)

        initShadowMap()
        initFloorQuad()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewportW = width.coerceAtLeast(1)
        viewportH = height.coerceAtLeast(1)
        GLES30.glViewport(0, 0, viewportW, viewportH)
    }

    override fun onDrawFrame(gl: GL10?) {
        if (modelDirty) {
            uploadPendingVehicle()
            modelDirty = false
        }

        if (cameraState.autoRotate) {
            cameraState = cameraState.copy(yawDeg = (cameraState.yawDeg + 0.45f) % 360f)
        }

        val bg = backdrop
        GLES30.glClearColor(bg.skyBottom[0], bg.skyBottom[1], bg.skyBottom[2], 1f)

        Matrix.setIdentityM(modelMat, 0)
        Matrix.translateM(modelMat, 0, modelOffsetX, modelOffsetY, modelOffsetZ)

        val orthoExtent = (turntableRadius * 1.4f).coerceAtLeast(3.5f)
        Matrix.setLookAtM(lightViewMat, 0, 3.8f, 8.5f, -3.2f, 0f, 0.5f, 0f, 0f, 1f, 0f)
        Matrix.orthoM(lightProjMat, 0, -orthoExtent, orthoExtent, -orthoExtent, orthoExtent, 1.0f, 22.0f)
        Matrix.multiplyMM(lightMvpMat, 0, lightProjMat, 0, lightViewMat, 0)

        renderShadowPass()

        GLES30.glViewport(0, 0, viewportW, viewportH)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

        val aspect = viewportW.toFloat() / viewportH.toFloat()
        Matrix.perspectiveM(projMat, 0, 42f, aspect, 0.1f, 120f)

        val cam = cameraState
        val yawRad = Math.toRadians(cam.yawDeg.toDouble())
        val pitchRad = Math.toRadians(cam.pitchDeg.coerceIn(2f, 88f).toDouble())
        val camX = cam.targetX + (cam.distance * cos(pitchRad) * sin(yawRad)).toFloat()
        val camY = cam.targetY + (cam.distance * sin(pitchRad)).toFloat()
        val camZ = cam.targetZ + (cam.distance * cos(pitchRad) * cos(yawRad)).toFloat()

        Matrix.setLookAtM(viewMat, 0, camX, camY, camZ, cam.targetX, cam.targetY, cam.targetZ, 0f, 1f, 0f)
        Matrix.multiplyMM(viewProjMat, 0, projMat, 0, viewMat, 0)

        renderFloor(bg)
        renderVehicle(camX, camY, camZ, bg)

        if (!hasCapturedThumbnail && gpuMeshes.isNotEmpty() && viewportW >= 128 && viewportH >= 128) {
            hasCapturedThumbnail = true
            onFirstFrameThumbnail?.let { cb ->
                captureCenterThumbnail()?.let(cb)
            }
        }
    }

    private fun renderShadowPass() {
        if (shadowFbo == 0 || gpuMeshes.isEmpty()) return
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, shadowFbo)
        GLES30.glViewport(0, 0, shadowSize, shadowSize)
        GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT)
        GLES30.glUseProgram(depthProg)

        val mvp = FloatArray(16)
        Matrix.multiplyMM(mvp, 0, lightMvpMat, 0, modelMat, 0)
        val loc = GLES30.glGetUniformLocation(depthProg, "uLightMvp")
        GLES30.glUniformMatrix4fv(loc, 1, false, mvp, 0)

        for (mesh in gpuMeshes) {
            if (mesh.material.materialType == VehicleMaterialType.GLASS) continue
            GLES30.glBindVertexArray(mesh.vao)
            GLES30.glDrawElements(GLES30.GL_TRIANGLES, mesh.indexCount, GLES30.GL_UNSIGNED_INT, 0)
        }
        GLES30.glBindVertexArray(0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    private fun renderFloor(bg: ShowroomBackdrop) {
        GLES30.glUseProgram(floorProg)
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(floorProg, "uViewProj"), 1, false, viewProjMat, 0)
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(floorProg, "uLightMvp"), 1, false, lightMvpMat, 0)
        GLES30.glUniform3fv(GLES30.glGetUniformLocation(floorProg, "uFloorColor"), 1, bg.floorColor, 0)
        GLES30.glUniform3fv(GLES30.glGetUniformLocation(floorProg, "uRingColor"), 1, bg.ringColor, 0)
        GLES30.glUniform3fv(GLES30.glGetUniformLocation(floorProg, "uSkyBottom"), 1, bg.skyBottom, 0)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(floorProg, "uTurntableRadius"), turntableRadius)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, shadowDepthTex)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(floorProg, "uShadowMap"), 1)

        GLES30.glBindVertexArray(floorVao)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glBindVertexArray(0)
    }

    private fun renderVehicle(camX: Float, camY: Float, camZ: Float, bg: ShowroomBackdrop) {
        if (gpuMeshes.isEmpty()) return
        GLES30.glUseProgram(vehicleProg)
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(vehicleProg, "uModel"), 1, false, modelMat, 0)
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(vehicleProg, "uViewProj"), 1, false, viewProjMat, 0)
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(vehicleProg, "uLightMvp"), 1, false, lightMvpMat, 0)
        GLES30.glUniform3f(GLES30.glGetUniformLocation(vehicleProg, "uCameraPos"), camX, camY, camZ)
        GLES30.glUniform3fv(GLES30.glGetUniformLocation(vehicleProg, "uSkyTop"), 1, bg.skyTop, 0)
        GLES30.glUniform3fv(GLES30.glGetUniformLocation(vehicleProg, "uSkyBottom"), 1, bg.skyBottom, 0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, shadowDepthTex)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(vehicleProg, "uShadowMap"), 1)

        // Opaque pass first
        GLES30.glDisable(GLES30.GL_BLEND)
        for (mesh in gpuMeshes) {
            if (mesh.material.materialType == VehicleMaterialType.GLASS || mesh.material.isAlphaBlend) continue
            drawSubMesh(mesh)
        }

        // Translucent decals & glass pass second
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        for (mesh in gpuMeshes) {
            if (!mesh.material.isAlphaBlend && mesh.material.materialType != VehicleMaterialType.GLASS) continue
            if (mesh.material.materialType == VehicleMaterialType.GLASS) {
                GLES30.glDepthMask(false)
            } else {
                GLES30.glDepthMask(true)
            }
            drawSubMesh(mesh)
        }
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glBindVertexArray(0)
    }

    private fun isUsableTint(tint: FloatArray?): Boolean {
        return tint != null && tint.size >= 4 && tint[3] > 0.05f
    }

    private fun isNonIdentityTint(tint: FloatArray?): Boolean {
        if (!isUsableTint(tint) || tint == null) return false
        return tint[0] < 0.96f || tint[1] < 0.96f || tint[2] < 0.96f
    }

    private fun isGenericNeutralMapName(name: String?): Boolean {
        val low = name?.lowercase().orEmpty()
        return low.contains("vehicle_generic_smallspec") ||
            low.contains("vehicle_generic_detail") ||
            low == "white" || low == "blank" || low == "grey" || low == "gray"
    }

    private fun drawSubMesh(mesh: GpuMesh) {
        val m = mesh.material
        val paint = paintFinish
        val model = activeModel
        val hasTexture = mesh.textureId != 0
        val resolvedColor = resolveMaterialRgba(model, m, hasTexture, mesh.diffuseIsNeutral, paint)
        val isLivery = m.isLivery && hasTexture
        val modulateColor = when {
            !hasTexture -> 0
            isLivery -> 0
            m.materialType == VehicleMaterialType.CAR_PAINT && mesh.diffuseIsNeutral -> 1
            m.materialType == VehicleMaterialType.DARK_TRIM && mesh.diffuseIsNeutral -> 1
            mesh.diffuseIsNeutral && isNonIdentityTint(m.shaderDiffuseTint) -> 1
            else -> 0
        }

        GLES30.glUniform4fv(GLES30.glGetUniformLocation(vehicleProg, "uBaseColor"), 1, resolvedColor, 0)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(vehicleProg, "uModulateColor"), modulateColor)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(vehicleProg, "uAlphaCutout"), if (m.isCutoutAlpha) 1 else 0)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(vehicleProg, "uIsLivery"), if (isLivery) 1 else 0)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(vehicleProg, "uBumpiness"), m.bumpiness)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(vehicleProg, "uSpecularFactor"), m.specularFactor)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(vehicleProg, "uSpecularFalloff"), m.specularFalloff)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(vehicleProg, "uEmissiveMult"), m.emissiveMultiplier)

        val typeCode = when (m.materialType) {
            VehicleMaterialType.CAR_PAINT -> 0
            VehicleMaterialType.GLASS -> 1
            VehicleMaterialType.CHROME -> 2
            VehicleMaterialType.TIRE_RUBBER -> 3
            VehicleMaterialType.EMISSIVE_LIGHT -> 4
            VehicleMaterialType.INTERIOR -> 5
            VehicleMaterialType.STANDARD -> 6
            VehicleMaterialType.DARK_TRIM -> 7
        }
        GLES30.glUniform1i(GLES30.glGetUniformLocation(vehicleProg, "uMaterialType"), typeCode)

        if (hasTexture) {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, mesh.textureId)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(vehicleProg, "uDiffuseMap"), 0)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(vehicleProg, "uHasTexture"), 1)
        } else {
            GLES30.glUniform1i(GLES30.glGetUniformLocation(vehicleProg, "uHasTexture"), 0)
        }

        if (mesh.normalTexId != 0) {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, mesh.normalTexId)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(vehicleProg, "uNormalMap"), 2)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(vehicleProg, "uHasNormalMap"), 1)
        } else {
            GLES30.glUniform1i(GLES30.glGetUniformLocation(vehicleProg, "uHasNormalMap"), 0)
        }

        if (mesh.specTexId != 0) {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, mesh.specTexId)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(vehicleProg, "uSpecMap"), 3)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(vehicleProg, "uHasSpecMap"), 1)
        } else {
            GLES30.glUniform1i(GLES30.glGetUniformLocation(vehicleProg, "uHasSpecMap"), 0)
        }

        if (mesh.detailTexId != 0) {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE4)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, mesh.detailTexId)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(vehicleProg, "uDetailMap"), 4)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(vehicleProg, "uHasDetailMap"), 1)
            GLES30.glUniform2f(
                GLES30.glGetUniformLocation(vehicleProg, "uDetailTileUv"),
                m.detailTileUv.getOrElse(0) { 1f },
                m.detailTileUv.getOrElse(1) { 1f }
            )
        } else {
            GLES30.glUniform1i(GLES30.glGetUniformLocation(vehicleProg, "uHasDetailMap"), 0)
        }

        GLES30.glBindVertexArray(mesh.vao)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, mesh.indexCount, GLES30.GL_UNSIGNED_INT, 0)
    }

    private fun isDarkTint(tint: FloatArray?): Boolean {
        if (!isUsableTint(tint) || tint == null) return false
        val lum = 0.299f * tint[0] + 0.587f * tint[1] + 0.114f * tint[2]
        return lum < 0.45f
    }

    private fun resolveMaterialRgba(
        model: DecodedVehicleModel?,
        m: VehicleMaterial,
        hasTexture: Boolean,
        diffuseIsNeutral: Boolean,
        paint: ShowroomPaintFinish
    ): FloatArray {
        if (m.materialType == VehicleMaterialType.CAR_PAINT && (!hasTexture || diffuseIsNeutral || m.isLivery)) {
            if (paint == ShowroomPaintFinish.ORIGINAL) {
                val orig = model?.originalColors
                if (orig != null) {
                    val rgb = when (m.paintLayer) {
                        2 -> orig.secondaryRgb
                        3, 6, 7 -> orig.interiorRgb ?: orig.secondaryRgb
                        4 -> orig.wheelRgb
                        else -> orig.primaryRgb
                    }
                    return floatArrayOf(rgb[0], rgb[1], rgb[2], 1.0f)
                }
                val tint = m.shaderDiffuseTint
                if (isNonIdentityTint(tint)) return tint!!
                return if (isUsableTint(tint)) tint!! else m.baseColorRgba
            }
            val orig = model?.originalColors
            val rgb = when (m.paintLayer) {
                2 -> paint.secondaryRgb
                3, 6, 7 -> orig?.interiorRgb ?: paint.secondaryRgb
                4 -> orig?.wheelRgb ?: floatArrayOf(0.55f, 0.57f, 0.60f)
                else -> paint.primaryRgb
            }
            return floatArrayOf(rgb[0], rgb[1], rgb[2], 1.0f)
        }
        val tint = m.shaderDiffuseTint
        if (m.materialType == VehicleMaterialType.DARK_TRIM) {
            if (hasTexture && diffuseIsNeutral) {
                return if (isDarkTint(tint)) tint!! else floatArrayOf(0.22f, 0.23f, 0.26f, 1.0f)
            }
            if (!hasTexture) {
                return if (isDarkTint(tint)) tint!! else m.baseColorRgba
            }
        }
        if (hasTexture && diffuseIsNeutral && isNonIdentityTint(tint)) {
            return tint!!
        }
        if (!hasTexture && tint != null) {
            val useIdentity = when (m.materialType) {
                VehicleMaterialType.GLASS,
                VehicleMaterialType.TIRE_RUBBER,
                VehicleMaterialType.DARK_TRIM,
                VehicleMaterialType.INTERIOR -> isNonIdentityTint(tint)
                else -> isUsableTint(tint)
            }
            if (useIdentity) return tint
        }
        return m.baseColorRgba
    }

    private fun uploadPendingVehicle() {
        clearGpuResources()
        val model = pendingModel ?: return
        activeModel = model
        val extTxd = pendingTxd

        val texCache = HashMap<String, Pair<Int, Boolean>>()
        fun resolveTexture(name: String?): Pair<Int, Boolean> {
            if (name.isNullOrBlank()) return 0 to false
            val key = DecodedTextureDictionary.normalizeKey(name)
            if (key.isEmpty()) return 0 to false
            texCache[key]?.let { return it }
            val decoded: DecodedTexture = extTxd?.find(key)
                ?: model.embeddedTextures?.find(key)
                ?: return (0 to false)
            val glTex = uploadRgbaTexture(decoded)
            val neutral = decoded.isNeutralOrGrayscale || isGenericNeutralMapName(name)
            val entry = glTex to neutral
            texCache[key] = entry
            uploadedTextures.add(glTex)
            return entry
        }

        for (sm in model.subMeshes) {
            val mat = model.materials.getOrNull(sm.materialIndex)
                ?: VehicleMaterial(0, "default", null, null, null, VehicleMaterialType.STANDARD)
            var (diffId, isNeutral) = resolveTexture(mat.diffuseTextureName)
            if (diffId == 0 && mat.candidateDiffuseTextures.isNotEmpty()) {
                for (cand in mat.candidateDiffuseTextures) {
                    val (cid, cNeutral) = resolveTexture(cand)
                    if (cid != 0) {
                        diffId = cid
                        isNeutral = cNeutral
                        break
                    }
                }
            }
            val (normId, _) = resolveTexture(mat.normalTextureName)
            val (specId, _) = resolveTexture(mat.specularTextureName)
            val (detailId, _) = resolveTexture(mat.detailTextureName)
            gpuMeshes.add(uploadSubMesh(sm, mat, diffId, normId, specId, detailId, isNeutral))
        }
    }

    private fun uploadSubMesh(
        sm: DecodedSubMesh,
        mat: VehicleMaterial,
        texId: Int,
        normalTexId: Int,
        specTexId: Int,
        detailTexId: Int,
        diffuseIsNeutral: Boolean
    ): GpuMesh {
        val vaoArr = IntArray(1)
        val bufArr = IntArray(2)
        GLES30.glGenVertexArrays(1, vaoArr, 0)
        GLES30.glGenBuffers(2, bufArr, 0)
        val vao = vaoArr[0]
        val vbo = bufArr[0]
        val ebo = bufArr[1]

        val vBuf: FloatBuffer = ByteBuffer.allocateDirect(sm.interleavedVertices.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply { put(sm.interleavedVertices); position(0) }

        val iBuf: IntBuffer = ByteBuffer.allocateDirect(sm.indices.size * 4)
            .order(ByteOrder.nativeOrder())
            .asIntBuffer()
            .apply { put(sm.indices); position(0) }

        GLES30.glBindVertexArray(vao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, sm.interleavedVertices.size * 4, vBuf, GLES30.GL_STATIC_DRAW)

        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ebo)
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, sm.indices.size * 4, iBuf, GLES30.GL_STATIC_DRAW)

        val stride = 12 * 4
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, stride, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, stride, 3 * 4)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(2, 2, GLES30.GL_FLOAT, false, stride, 6 * 4)
        GLES30.glEnableVertexAttribArray(3)
        GLES30.glVertexAttribPointer(3, 4, GLES30.GL_FLOAT, false, stride, 8 * 4)

        GLES30.glBindVertexArray(0)
        return GpuMesh(vao, vbo, ebo, sm.indices.size, mat, texId, normalTexId, specTexId, detailTexId, diffuseIsNeutral)
    }

    private fun uploadRgbaTexture(tex: DecodedTexture): Int {
        val id = IntArray(1)
        GLES30.glGenTextures(1, id, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id[0])
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_REPEAT)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_REPEAT)

        val bb = ByteBuffer.allocateDirect(tex.rgbaPixels.size).apply {
            put(tex.rgbaPixels)
            position(0)
        }
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D,
            0,
            GLES30.GL_RGBA8,
            tex.width,
            tex.height,
            0,
            GLES30.GL_RGBA,
            GLES30.GL_UNSIGNED_BYTE,
            bb
        )
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        return id[0]
    }

    private fun clearGpuResources() {
        for (m in gpuMeshes) {
            GLES30.glDeleteVertexArrays(1, intArrayOf(m.vao), 0)
            GLES30.glDeleteBuffers(2, intArrayOf(m.vbo, m.ebo), 0)
        }
        gpuMeshes.clear()
        if (uploadedTextures.isNotEmpty()) {
            GLES30.glDeleteTextures(uploadedTextures.size, uploadedTextures.toIntArray(), 0)
            uploadedTextures.clear()
        }
    }

    private fun initShadowMap() {
        val fbo = IntArray(1)
        val tex = IntArray(1)
        GLES30.glGenFramebuffers(1, fbo, 0)
        GLES30.glGenTextures(1, tex, 0)
        shadowFbo = fbo[0]
        shadowDepthTex = tex[0]

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, shadowDepthTex)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_DEPTH_COMPONENT24,
            shadowSize, shadowSize, 0, GLES30.GL_DEPTH_COMPONENT, GLES30.GL_UNSIGNED_INT, null
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, shadowFbo)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_DEPTH_ATTACHMENT, GLES30.GL_TEXTURE_2D, shadowDepthTex, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    private fun initFloorQuad() {
        val size = 25f
        val verts = floatArrayOf(
            -size, 0f, -size,
            -size, 0f, size,
            size, 0f, -size,
            size, 0f, size
        )
        val vaoArr = IntArray(1)
        val vboArr = IntArray(1)
        GLES30.glGenVertexArrays(1, vaoArr, 0)
        GLES30.glGenBuffers(1, vboArr, 0)
        floorVao = vaoArr[0]
        floorVbo = vboArr[0]

        val fb = ByteBuffer.allocateDirect(verts.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        fb.put(verts).position(0)

        GLES30.glBindVertexArray(floorVao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, floorVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, verts.size * 4, fb, GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 12, 0)
        GLES30.glBindVertexArray(0)
    }

    private fun captureCenterThumbnail(): Bitmap? {
        return try {
            val w = viewportW
            val h = viewportH
            val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.LITTLE_ENDIAN)
            GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
            buf.rewind()
            val full = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            full.copyPixelsFromBuffer(buf)
            val matrix = android.graphics.Matrix().apply { preScale(1f, -1f) }
            val flipped = Bitmap.createBitmap(full, 0, 0, w, h, matrix, true)
            full.recycle()
            val targetW = 480
            val targetH = 300
            val scaled = Bitmap.createScaledBitmap(flipped, targetW, targetH, true)
            if (scaled !== flipped) flipped.recycle()
            scaled
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        fun saveThumbnail(bitmap: Bitmap, destFile: File) {
            destFile.parentFile?.mkdirs()
            FileOutputStream(destFile).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 90, fos)
            }
        }
    }
}
