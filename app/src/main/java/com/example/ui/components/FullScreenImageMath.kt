package com.example.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import com.example.data.BundleWithEvents
import com.example.data.CameraPriorityMatcher

data class FullScreenGalleryItem(
    val eventId: String,
    val imageRef: String,
    val contentDescription: String
)

data class FullScreenViewerState(
    val isOpen: Boolean = false,
    val scale: Float = FullScreenImageMath.MIN_SCALE,
    val normalizedOffsetX: Float = 0f,
    val normalizedOffsetY: Float = 0f,
    val openedByPinch: Boolean = false,
    val originBoundsInRoot: Rect? = null,
    val sessionToken: Long = 0L
)

/**
 * Pure geometry helpers for full-screen fit-to-screen zoom, focal-point anchoring,
 * edge-clamped panning, and rotation-safe normalized focal offsets.
 */
object FullScreenImageMath {
    const val MIN_SCALE = 1f
    const val MAX_SCALE = 5f
    const val DOUBLE_TAP_SCALE = 2.5f
    const val PINCH_OPEN_THRESHOLD = 1.05f
    const val SWIPE_DISMISS_SCALE_TOLERANCE = 1.01f

    fun clampScale(scale: Float): Float {
        if (!scale.isFinite()) return MIN_SCALE
        return scale.coerceIn(MIN_SCALE, MAX_SCALE)
    }

    /**
     * Computes the rendered image size inside [containerSize] using ContentScale.Fit
     * semantics (no cropping, no stretching).
     */
    fun computeFittedSize(containerSize: Size, imageSize: Size): Size {
        if (containerSize.width <= 0f || containerSize.height <= 0f ||
            !containerSize.width.isFinite() || !containerSize.height.isFinite()
        ) {
            return Size.Zero
        }
        if (imageSize.width <= 0f || imageSize.height <= 0f ||
            !imageSize.width.isFinite() || !imageSize.height.isFinite()
        ) {
            return containerSize
        }
        val widthRatio = containerSize.width / imageSize.width
        val heightRatio = containerSize.height / imageSize.height
        val fitScale = minOf(widthRatio, heightRatio)
        return Size(
            width = imageSize.width * fitScale,
            height = imageSize.height * fitScale
        )
    }

    /**
     * Maximum absolute translation (X, Y) in pixels from the container center so panning
     * stops strictly at the image edges. Returns 0 along any axis where the scaled image
     * still fits inside the container.
     */
    fun computeMaxPanOffset(containerSize: Size, fittedSize: Size, scale: Float): Offset {
        val safeScale = clampScale(scale)
        val scaledW = fittedSize.width * safeScale
        val scaledH = fittedSize.height * safeScale
        val maxX = ((scaledW - containerSize.width) / 2f).coerceAtLeast(0f)
        val maxY = ((scaledH - containerSize.height) / 2f).coerceAtLeast(0f)
        return Offset(maxX, maxY)
    }

    fun clampOffset(
        offset: Offset,
        containerSize: Size,
        fittedSize: Size,
        scale: Float
    ): Offset {
        val maxPan = computeMaxPanOffset(containerSize, fittedSize, scale)
        val x = if (offset.x.isFinite()) offset.x.coerceIn(-maxPan.x, maxPan.x) else 0f
        val y = if (offset.y.isFinite()) offset.y.coerceIn(-maxPan.y, maxPan.y) else 0f
        return Offset(x, y)
    }

    /**
     * Computes the new clamped translation when zooming from [currentScale] to [targetScale]
     * anchored around [focalPointInContainer] (plus optional [panDelta] for multi-touch drag).
     */
    fun zoomAroundPoint(
        currentScale: Float,
        currentOffset: Offset,
        targetScale: Float,
        focalPointInContainer: Offset,
        containerSize: Size,
        fittedSize: Size,
        panDelta: Offset = Offset.Zero
    ): Pair<Float, Offset> {
        val safeCurrentScale = clampScale(currentScale)
        val safeNewScale = clampScale(targetScale)
        val center = Offset(containerSize.width / 2f, containerSize.height / 2f)
        val focalFromCenter = focalPointInContainer - center
        val ratio = safeNewScale / safeCurrentScale
        val rawOffset = (focalFromCenter + panDelta) - (focalFromCenter - currentOffset) * ratio
        val clamped = clampOffset(rawOffset, containerSize, fittedSize, safeNewScale)
        return safeNewScale to clamped
    }

    /**
     * Converts a pixel translation from container center into a normalized focal fraction
     * of the fitted image dimensions so the exact viewed detail survives screen rotation.
     */
    fun toNormalizedOffset(
        offset: Offset,
        fittedSize: Size,
        scale: Float
    ): Offset {
        val safeScale = clampScale(scale)
        if (safeScale <= MIN_SCALE || fittedSize.width <= 0f || fittedSize.height <= 0f) {
            return Offset.Zero
        }
        val normX = (-offset.x / (fittedSize.width * safeScale)).coerceIn(-0.5f, 0.5f)
        val normY = (-offset.y / (fittedSize.height * safeScale)).coerceIn(-0.5f, 0.5f)
        return Offset(
            x = if (normX.isFinite()) normX else 0f,
            y = if (normY.isFinite()) normY else 0f
        )
    }

    /**
     * Converts a normalized focal fraction back into a clamped pixel translation for a new
     * container/fitted size (e.g. after portrait ↔ landscape rotation).
     */
    fun fromNormalizedOffset(
        normalizedOffset: Offset,
        containerSize: Size,
        fittedSize: Size,
        scale: Float
    ): Offset {
        val safeScale = clampScale(scale)
        if (safeScale <= MIN_SCALE || fittedSize.width <= 0f || fittedSize.height <= 0f) {
            return Offset.Zero
        }
        val raw = Offset(
            x = -normalizedOffset.x * fittedSize.width * safeScale,
            y = -normalizedOffset.y * fittedSize.height * safeScale
        )
        return clampOffset(raw, containerSize, fittedSize, safeScale)
    }

    /**
     * Computes a normalized focal offset when opening via a pinch gesture centered at
     * [centroidInThumbnail] inside a thumbnail box of size [thumbnailSize].
     */
    fun pinchOriginToNormalizedOffset(
        centroidInThumbnail: Offset,
        thumbnailSize: Size
    ): Offset {
        if (thumbnailSize.width <= 0f || thumbnailSize.height <= 0f) return Offset.Zero
        val normX = ((centroidInThumbnail.x / thumbnailSize.width) - 0.5f).coerceIn(-0.5f, 0.5f)
        val normY = ((centroidInThumbnail.y / thumbnailSize.height) - 0.5f).coerceIn(-0.5f, 0.5f)
        return Offset(normX, normY)
    }

    /**
     * Returns whether a single-finger downward drag should dismiss the viewer.
     */
    fun shouldDismissForSwipe(
        scale: Float,
        dragOffsetY: Float,
        velocityY: Float,
        containerHeight: Float
    ): Boolean {
        if (scale > SWIPE_DISMISS_SCALE_TOLERANCE) return false
        val distanceThreshold = (containerHeight * 0.16f).coerceIn(120f, 260f)
        return dragOffsetY > distanceThreshold || (dragOffsetY > 60f && velocityY > 900f)
    }

    /**
     * Resolves viewable gallery thumbnails in the exact wave-sorted order displayed on the
     * bundle card (latest wave by device priority on top, then earlier waves), skipping
     * blank images and expired ringing doorbell rows.
     */
    fun resolveBundleGalleryItems(
        bundle: BundleWithEvents,
        nowMillis: Long = System.currentTimeMillis()
    ): List<FullScreenGalleryItem> {
        val isRinging = bundle.resolveCoverDisplay(nowMillis).isRinging
        val isEndedRinging = isRinging && bundle.bundle.isFollowUpWindowEnded(nowMillis)
        return bundle.eventWaves()
            .flatMap { it.events }
            .filter { event ->
                event.imageRef.isNotBlank() &&
                    !(isEndedRinging && CameraPriorityMatcher.isRingingEvent(event))
            }
            .map { event ->
                FullScreenGalleryItem(
                    eventId = event.id,
                    imageRef = event.imageRef,
                    contentDescription = "${event.cameraZone} snapshot"
                )
            }
    }
}
