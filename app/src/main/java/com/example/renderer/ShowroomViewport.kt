package com.example.renderer

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLSurfaceView
import android.view.MotionEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.example.yft.DecodedVehicleModel
import com.example.ytd.DecodedTextureDictionary
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Interactive 3D Showroom Surface supporting:
 * - One-finger orbit rotation
 * - Two-finger pinch-to-zoom
 * - Two-finger pan camera
 */
class ShowroomGlSurfaceView(
    context: Context,
    val renderer: VehicleGlRenderer
) : GLSurfaceView(context) {

    private var prevX = 0f
    private var prevY = 0f
    private var prevPinchDist = 0f
    private var prevMidX = 0f
    private var prevMidY = 0f

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(8, 8, 8, 8, 24, 0)
        setRenderer(renderer)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                prevX = event.x
                prevY = event.y
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.pointerCount >= 2) {
                    prevPinchDist = spacing(event)
                    prevMidX = (event.getX(0) + event.getX(1)) * 0.5f
                    prevMidY = (event.getY(0) + event.getY(1)) * 0.5f
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount == 1) {
                    val dx = event.x - prevX
                    val dy = event.y - prevY
                    prevX = event.x
                    prevY = event.y
                    val cam = renderer.cameraState
                    renderer.cameraState = cam.copy(
                        yawDeg = (cam.yawDeg - dx * 0.35f) % 360f,
                        pitchDeg = (cam.pitchDeg + dy * 0.30f).coerceIn(3f, 86f)
                    )
                } else if (event.pointerCount >= 2) {
                    val dist = spacing(event)
                    val midX = (event.getX(0) + event.getX(1)) * 0.5f
                    val midY = (event.getY(0) + event.getY(1)) * 0.5f

                    val cam = renderer.cameraState
                    var newDist = cam.distance
                    if (prevPinchDist > 10f && dist > 10f) {
                        val scale = prevPinchDist / dist
                        newDist = (cam.distance * scale).coerceIn(1.6f, 30f)
                    }
                    val panDx = midX - prevMidX
                    val panDy = midY - prevMidY
                    val yawRad = Math.toRadians(cam.yawDeg.toDouble())
                    val panSpeed = newDist * 0.0014f
                    val rightX = cos(yawRad).toFloat()
                    val rightZ = -sin(yawRad).toFloat()

                    renderer.cameraState = cam.copy(
                        distance = newDist,
                        targetX = (cam.targetX - rightX * panDx * panSpeed).coerceIn(-6f, 6f),
                        targetY = (cam.targetY + panDy * panSpeed).coerceIn(-1f, 5f),
                        targetZ = (cam.targetZ - rightZ * panDx * panSpeed).coerceIn(-6f, 6f)
                    )
                    prevPinchDist = dist
                    prevMidX = midX
                    prevMidY = midY
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val remainingIdx = if (event.actionIndex == 0) 1 else 0
                if (remainingIdx < event.pointerCount) {
                    prevX = event.getX(remainingIdx)
                    prevY = event.getY(remainingIdx)
                }
            }
        }
        return true
    }

    private fun spacing(event: MotionEvent): Float {
        val x = event.getX(0) - event.getX(1)
        val y = event.getY(0) - event.getY(1)
        return sqrt(x * x + y * y)
    }
}

@Composable
fun Vehicle3DViewport(
    model: DecodedVehicleModel,
    textures: DecodedTextureDictionary?,
    backdrop: ShowroomBackdrop,
    paintFinish: ShowroomPaintFinish,
    autoRotate: Boolean,
    rendererHolder: (VehicleGlRenderer) -> Unit,
    onThumbnailCaptured: (Bitmap) -> Unit,
    modifier: Modifier = Modifier
) {
    val renderer = remember {
        VehicleGlRenderer(onFirstFrameThumbnail = onThumbnailCaptured)
    }

    LaunchedEffect(renderer) {
        rendererHolder(renderer)
    }

    LaunchedEffect(model, textures) {
        renderer.setVehicle(model, textures)
        renderer.cameraState = renderer.computeFitCamera().copy(autoRotate = autoRotate)
    }

    LaunchedEffect(backdrop) {
        renderer.backdrop = backdrop
    }

    LaunchedEffect(paintFinish) {
        renderer.paintFinish = paintFinish
    }

    LaunchedEffect(autoRotate) {
        renderer.cameraState = renderer.cameraState.copy(autoRotate = autoRotate)
    }

    AndroidView(
        factory = { ctx -> ShowroomGlSurfaceView(ctx, renderer) },
        modifier = modifier
    )
}
