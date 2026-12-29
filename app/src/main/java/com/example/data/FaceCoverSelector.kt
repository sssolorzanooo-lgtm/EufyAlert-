package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.sqrt

private const val FACE_TAG = "FaceCoverSelector"

enum class FaceScanStatus {
    UNSCANNED,
    SCANNED,
    FAILED;

    companion object {
        fun fromStorage(raw: String?): FaceScanStatus =
            runCatching { valueOf(raw.orEmpty()) }.getOrDefault(UNSCANNED)
    }
}

data class DetectedFaceMetrics(
    val widthPx: Float,
    val heightPx: Float,
    val headEulerAngleX: Float = 0f,
    val headEulerAngleY: Float = 0f,
    val headEulerAngleZ: Float = 0f
)

data class FaceScanResult(
    val status: FaceScanStatus,
    val faceFound: Boolean,
    val faceCount: Int,
    val bestScore: Float,
    val errorMessage: String? = null
) {
    companion object {
        fun noFace(): FaceScanResult = FaceScanResult(
            status = FaceScanStatus.SCANNED,
            faceFound = false,
            faceCount = 0,
            bestScore = 0f
        )

        fun failed(message: String? = null): FaceScanResult = FaceScanResult(
            status = FaceScanStatus.FAILED,
            faceFound = false,
            faceCount = 0,
            bestScore = 0f,
            errorMessage = message
        )
    }
}

/**
 * Pure, deterministic face scorer shared between real alert processing and the Simulate tab.
 * Scores each detected face strictly by size (relative to the full image area) and how directly
 * it faces the camera (head yaw/roll/pitch angles). No face recognition or identity features.
 */
object FaceScorer {
    fun scoreSingleFace(
        face: DetectedFaceMetrics,
        imageWidth: Int,
        imageHeight: Int
    ): Float {
        if (imageWidth <= 0 || imageHeight <= 0) return 0f
        val safeW = face.widthPx.coerceAtLeast(0f)
        val safeH = face.heightPx.coerceAtLeast(0f)
        if (safeW <= 0f || safeH <= 0f) return 0f

        val imageArea = imageWidth.toFloat() * imageHeight.toFloat()
        val areaFraction = ((safeW * safeH) / imageArea).coerceIn(0f, 1f)
        // Monotonic size curve tailored to security camera thumbnails (strong separation from 1% to 50%+).
        val sizeScore = (sqrt(areaFraction) * 1.4f).coerceIn(0f, 1f)

        val yawPenalty = (abs(face.headEulerAngleY) / 60f).coerceIn(0f, 1f)
        val rollPenalty = (abs(face.headEulerAngleZ) / 60f).coerceIn(0f, 1f)
        val pitchPenalty = (abs(face.headEulerAngleX) / 60f).coerceIn(0f, 1f)
        val frontalScore = (1f - (0.65f * yawPenalty + 0.20f * rollPenalty + 0.15f * pitchPenalty))
            .coerceIn(0f, 1f)

        return (sizeScore * (0.35f + 0.65f * frontalScore)).coerceIn(0.01f, 1f)
    }

    fun scoreFaces(
        faces: List<DetectedFaceMetrics>,
        imageWidth: Int,
        imageHeight: Int
    ): FaceScanResult {
        if (faces.isEmpty() || imageWidth <= 0 || imageHeight <= 0) {
            return FaceScanResult.noFace()
        }
        val best = faces.maxOf { scoreSingleFace(it, imageWidth, imageHeight) }
        if (best <= 0f) return FaceScanResult.noFace()
        return FaceScanResult(
            status = FaceScanStatus.SCANNED,
            faceFound = true,
            faceCount = faces.size,
            bestScore = best
        )
    }

    fun formatScore(score: Float): String =
        String.format(Locale.US, "%.2f", score.coerceIn(0f, 1f))
}

interface FaceDetectorEngine {
    suspend fun scanImageRef(context: Context, imageRef: String): FaceScanResult
}

/**
 * On-device ML Kit Face Detection engine using the bundled static model.
 * Performs zero uploads, zero recognition, and runs entirely off the main thread.
 */
object MlKitFaceDetectorEngine : FaceDetectorEngine {
    @Volatile
    private var cachedDetector: FaceDetector? = null

    private fun detector(): FaceDetector {
        return cachedDetector ?: synchronized(this) {
            cachedDetector ?: FaceDetection.getClient(
                FaceDetectorOptions.Builder()
                    .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                    .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
                    .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
                    .build()
            ).also { cachedDetector = it }
        }
    }

    override suspend fun scanImageRef(context: Context, imageRef: String): FaceScanResult =
        withContext(Dispatchers.IO) {
            if (imageRef.isBlank()) {
                return@withContext FaceScanResult.failed("Empty image reference")
            }
            var bitmap: Bitmap? = null
            try {
                bitmap = ImageUtils.decodeFullBitmap(context.applicationContext, imageRef)
                    ?: return@withContext FaceScanResult.failed("Could not decode image")
                val inputImage = InputImage.fromBitmap(bitmap, 0)
                val faces = awaitFaces(detector(), inputImage)
                val metrics = faces.map { face ->
                    val box = face.boundingBox
                    DetectedFaceMetrics(
                        widthPx = box.width().toFloat(),
                        heightPx = box.height().toFloat(),
                        headEulerAngleX = face.headEulerAngleX,
                        headEulerAngleY = face.headEulerAngleY,
                        headEulerAngleZ = face.headEulerAngleZ
                    )
                }
                FaceScorer.scoreFaces(metrics, bitmap.width, bitmap.height)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                Log.w(FACE_TAG, "On-device face detection failed for imageRef=$imageRef", t)
                FaceScanResult.failed(t.message ?: t.javaClass.simpleName)
            } finally {
                bitmap?.takeIf { !it.isRecycled }?.recycle()
            }
        }

    private suspend fun awaitFaces(detector: FaceDetector, image: InputImage): List<Face> =
        suspendCancellableCoroutine { cont ->
            detector.process(image)
                .addOnSuccessListener { faces ->
                    if (cont.isActive) cont.resume(faces)
                }
                .addOnFailureListener { err ->
                    if (cont.isActive) cont.resumeWithException(err)
                }
                .addOnCanceledListener {
                    if (cont.isActive) cont.cancel()
                }
        }
}

/**
 * Single entry point for face detection so real alert capture and the Simulate tab always share
 * the exact same on-device detector, while tests can swap in a deterministic fake engine.
 */
object FaceDetectorProvider {
    @Volatile
    var engine: FaceDetectorEngine = MlKitFaceDetectorEngine

    fun resetToDefault() {
        engine = MlKitFaceDetectorEngine
    }
}
