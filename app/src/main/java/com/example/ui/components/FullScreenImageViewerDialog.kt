package com.example.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil.compose.AsyncImage
import coil.imageLoader
import coil.memory.MemoryCache
import coil.request.ImageRequest
import com.example.R
import com.example.data.ImageUtils
import kotlinx.coroutines.launch
import kotlin.math.abs

@Composable
fun FullScreenImageViewerDialog(
    imageRef: String,
    contentDescription: String,
    viewerState: FullScreenViewerState,
    onTransformChanged: (scale: Float, normalizedOffsetX: Float, normalizedOffsetY: Float) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false
        )
    ) {
        ImmersiveDialogSystemBars()
        BackHandler(onBack = onDismiss)

        val context = LocalContext.current
        val density = LocalDensity.current
        val scope = rememberCoroutineScope()

        var scale by remember(viewerState.sessionToken) {
            mutableFloatStateOf(FullScreenImageMath.clampScale(viewerState.scale))
        }
        var offset by remember(viewerState.sessionToken) { mutableStateOf(Offset.Zero) }
        var imageSize by remember(imageRef) { mutableStateOf(Size.Zero) }
        var isLocallyInteracting by remember { mutableStateOf(false) }
        var isDismissing by remember { mutableStateOf(false) }

        val dismissOffsetY = remember { Animatable(0f) }
        val entryProgress = remember(viewerState.sessionToken) { Animatable(0f) }
        val animScale = remember { Animatable(1f) }
        val animOffsetX = remember { Animatable(0f) }
        val animOffsetY = remember { Animatable(0f) }

        val latestViewerState by rememberUpdatedState(viewerState)
        val latestOnTransformChanged by rememberUpdatedState(onTransformChanged)
        val latestOnDismiss by rememberUpdatedState(onDismiss)

        LaunchedEffect(viewerState.sessionToken) {
            entryProgress.snapTo(0f)
            entryProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = if (viewerState.openedByPinch) 120 else 240,
                    easing = FastOutSlowInEasing
                )
            )
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .testTag("fullscreen_image_viewer")
        ) {
            val containerWidthPx = with(density) { maxWidth.toPx() }
            val containerHeightPx = with(density) { maxHeight.toPx() }
            val containerSize = remember(containerWidthPx, containerHeightPx) {
                Size(containerWidthPx, containerHeightPx)
            }
            val fittedSize = remember(containerSize, imageSize) {
                FullScreenImageMath.computeFittedSize(containerSize, imageSize)
            }
            val latestContainerSize by rememberUpdatedState(containerSize)
            val latestFittedSize by rememberUpdatedState(fittedSize)

            // Sync from ViewModel state when opening, rotating, or receiving live pinch-to-open updates.
            LaunchedEffect(
                viewerState.sessionToken,
                viewerState.scale,
                viewerState.normalizedOffsetX,
                viewerState.normalizedOffsetY,
                containerSize,
                fittedSize
            ) {
                if (!isLocallyInteracting && !isDismissing && !animScale.isRunning) {
                    val syncedScale = FullScreenImageMath.clampScale(viewerState.scale)
                    val syncedOffset = FullScreenImageMath.fromNormalizedOffset(
                        normalizedOffset = Offset(
                            viewerState.normalizedOffsetX,
                            viewerState.normalizedOffsetY
                        ),
                        containerSize = containerSize,
                        fittedSize = fittedSize,
                        scale = syncedScale
                    )
                    scale = syncedScale
                    offset = syncedOffset
                }
            }

            // Compute subtle backdrop fade when entering or dragging down to dismiss.
            val dragProgress = if (containerHeightPx > 0f) {
                (dismissOffsetY.value / (containerHeightPx * 0.42f)).coerceIn(0f, 1f)
            } else {
                0f
            }
            val backdropAlpha = entryProgress.value * (1f - dragProgress * 0.72f)

            // Compute tap-to-open expansion delta from thumbnail bounds in root coordinates.
            val originRect = viewerState.originBoundsInRoot
            val entryFraction = if (viewerState.openedByPinch) 1f else entryProgress.value
            val entryStartScale = if (!viewerState.openedByPinch && originRect != null &&
                fittedSize.width > 0f && fittedSize.height > 0f
            ) {
                minOf(
                    originRect.width / fittedSize.width,
                    originRect.height / fittedSize.height
                ).coerceIn(0.2f, 1f)
            } else {
                1f
            }
            val entryTx = if (!viewerState.openedByPinch && originRect != null) {
                (originRect.center.x - containerSize.width / 2f) * (1f - entryFraction)
            } else {
                0f
            }
            val entryTy = if (!viewerState.openedByPinch && originRect != null) {
                (originRect.center.y - containerSize.height / 2f) * (1f - entryFraction)
            } else {
                0f
            }
            val combinedEntryScale = entryStartScale + (1f - entryStartScale) * entryFraction
            val swipeScale = 1f - dragProgress * 0.12f

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = backdropAlpha))
                    .pointerInput(viewerState.sessionToken) {
                        detectTapGestures(
                            onDoubleTap = { tapPos ->
                                if (isDismissing) return@detectTapGestures
                                val curContainer = latestContainerSize
                                val curFitted = latestFittedSize
                                val startScale = scale
                                val startOffset = offset
                                val isZoomedIn = startScale > FullScreenImageMath.SWIPE_DISMISS_SCALE_TOLERANCE
                                val (targetScale, targetOffset) = if (isZoomedIn) {
                                    FullScreenImageMath.MIN_SCALE to Offset.Zero
                                } else {
                                    FullScreenImageMath.zoomAroundPoint(
                                        currentScale = startScale,
                                        currentOffset = startOffset,
                                        targetScale = FullScreenImageMath.DOUBLE_TAP_SCALE,
                                        focalPointInContainer = tapPos,
                                        containerSize = curContainer,
                                        fittedSize = curFitted
                                    )
                                }
                                scope.launch {
                                    animScale.snapTo(startScale)
                                    animOffsetX.snapTo(startOffset.x)
                                    animOffsetY.snapTo(startOffset.y)
                                    val jobScale = launch {
                                        animScale.animateTo(
                                            targetValue = targetScale,
                                            animationSpec = tween(220, easing = FastOutSlowInEasing)
                                        ) {
                                            scale = value
                                        }
                                    }
                                    val jobX = launch {
                                        animOffsetX.animateTo(
                                            targetValue = targetOffset.x,
                                            animationSpec = tween(220, easing = FastOutSlowInEasing)
                                        ) {
                                            offset = Offset(value, offset.y)
                                        }
                                    }
                                    val jobY = launch {
                                        animOffsetY.animateTo(
                                            targetValue = targetOffset.y,
                                            animationSpec = tween(220, easing = FastOutSlowInEasing)
                                        ) {
                                            offset = Offset(offset.x, value)
                                        }
                                    }
                                    jobScale.join()
                                    jobX.join()
                                    jobY.join()
                                    scale = targetScale
                                    offset = targetOffset
                                    val norm = FullScreenImageMath.toNormalizedOffset(
                                        offset = targetOffset,
                                        fittedSize = latestFittedSize,
                                        scale = targetScale
                                    )
                                    latestOnTransformChanged(targetScale, norm.x, norm.y)
                                }
                            }
                        )
                    }
                    .pointerInput(viewerState.sessionToken) {
                        val touchSlop = viewConfiguration.touchSlop
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            if (isDismissing) return@awaitEachGesture
                            val velocityTracker = VelocityTracker()
                            var activeMultiTouch = false
                            var activePan = false
                            var activeSwipeDismiss = false
                            var accumulatedDrag = Offset.Zero

                            do {
                                val event = awaitPointerEvent()
                                val pressedChanges = event.changes.filter { it.pressed }
                                if (pressedChanges.isEmpty()) break

                                if (pressedChanges.size >= 2) {
                                    // Two or more fingers: pinch zoom centered on midpoint & pan.
                                    if (!activeMultiTouch) {
                                        activeMultiTouch = true
                                        activeSwipeDismiss = false
                                        isLocallyInteracting = true
                                        if (dismissOffsetY.value != 0f) {
                                            scope.launch { dismissOffsetY.snapTo(0f) }
                                        }
                                    }
                                    val zoomChange = event.calculateZoom()
                                    val panChange = event.calculatePan()
                                    val centroid = event.calculateCentroid(useCurrent = true)
                                    if (zoomChange != 1f || panChange != Offset.Zero) {
                                        val (newScale, newOffset) = FullScreenImageMath.zoomAroundPoint(
                                            currentScale = scale,
                                            currentOffset = offset,
                                            targetScale = scale * zoomChange,
                                            focalPointInContainer = centroid,
                                            containerSize = latestContainerSize,
                                            fittedSize = latestFittedSize,
                                            panDelta = panChange
                                        )
                                        scale = newScale
                                        offset = newOffset
                                    }
                                    event.changes.forEach { change ->
                                        if (change.positionChanged()) change.consume()
                                    }
                                } else if (!activeMultiTouch) {
                                    // Single finger drag: pan when zoomed in, or swipe down to dismiss at 1x.
                                    val single = pressedChanges.first()
                                    val panChange = event.calculatePan()
                                    accumulatedDrag += panChange
                                    val isZoomedIn = scale > FullScreenImageMath.SWIPE_DISMISS_SCALE_TOLERANCE

                                    if (!activePan && !activeSwipeDismiss) {
                                        if (isZoomedIn && accumulatedDrag.getDistance() > touchSlop) {
                                            activePan = true
                                            isLocallyInteracting = true
                                        } else if (!isZoomedIn &&
                                            accumulatedDrag.y > touchSlop &&
                                            abs(accumulatedDrag.y) > abs(accumulatedDrag.x)
                                        ) {
                                            activeSwipeDismiss = true
                                            isLocallyInteracting = true
                                        }
                                    }

                                    if (activePan) {
                                        offset = FullScreenImageMath.clampOffset(
                                            offset = offset + panChange,
                                            containerSize = latestContainerSize,
                                            fittedSize = latestFittedSize,
                                            scale = scale
                                        )
                                        single.consume()
                                    } else if (activeSwipeDismiss) {
                                        velocityTracker.addPosition(single.uptimeMillis, single.position)
                                        val nextY = (dismissOffsetY.value + panChange.y).coerceAtLeast(0f)
                                        scope.launch { dismissOffsetY.snapTo(nextY) }
                                        single.consume()
                                    }
                                }
                            } while (event.changes.any { it.pressed })

                            if (activeMultiTouch || activePan) {
                                isLocallyInteracting = false
                                val clampedScale = FullScreenImageMath.clampScale(scale)
                                val clampedOffset = FullScreenImageMath.clampOffset(
                                    offset = offset,
                                    containerSize = latestContainerSize,
                                    fittedSize = latestFittedSize,
                                    scale = clampedScale
                                )
                                scale = clampedScale
                                offset = clampedOffset
                                val norm = FullScreenImageMath.toNormalizedOffset(
                                    offset = clampedOffset,
                                    fittedSize = latestFittedSize,
                                    scale = clampedScale
                                )
                                latestOnTransformChanged(clampedScale, norm.x, norm.y)
                            } else if (activeSwipeDismiss) {
                                isLocallyInteracting = false
                                val velocityY = velocityTracker.calculateVelocity().y
                                val shouldDismiss = FullScreenImageMath.shouldDismissForSwipe(
                                    scale = scale,
                                    dragOffsetY = dismissOffsetY.value,
                                    velocityY = velocityY,
                                    containerHeight = latestContainerSize.height
                                )
                                if (shouldDismiss) {
                                    isDismissing = true
                                    scope.launch {
                                        dismissOffsetY.animateTo(
                                            targetValue = latestContainerSize.height.coerceAtLeast(400f),
                                            animationSpec = tween(180, easing = FastOutSlowInEasing)
                                        )
                                        latestOnDismiss()
                                    }
                                } else {
                                    scope.launch {
                                        dismissOffsetY.animateTo(
                                            targetValue = 0f,
                                            animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
                                        )
                                    }
                                }
                            } else if (latestViewerState.scale != scale) {
                                isLocallyInteracting = false
                            }
                        }
                    }
            ) {
                // Full-resolution fitted image layer.
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val effectiveScale = scale * combinedEntryScale * swipeScale
                            scaleX = effectiveScale
                            scaleY = effectiveScale
                            translationX = offset.x + entryTx
                            translationY = offset.y + entryTy + dismissOffsetY.value
                        }
                ) {
                    val drawableId = ImageUtils.resolveDrawableId(imageRef)
                    if (drawableId != null) {
                        val painter = painterResource(id = drawableId)
                        LaunchedEffect(painter.intrinsicSize) {
                            if (painter.intrinsicSize.width > 0f && painter.intrinsicSize.height > 0f) {
                                imageSize = painter.intrinsicSize
                            }
                        }
                        Image(
                            painter = painter,
                            contentDescription = contentDescription,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("fullscreen_viewer_image")
                        )
                    } else if (imageRef.isNotBlank()) {
                        val request = remember(context, imageRef) {
                            val parsedUri = Uri.parse(imageRef)
                            val cachedKey = findCachedKeyForUri(context, parsedUri)
                            ImageRequest.Builder(context)
                                .data(parsedUri)
                                .size(coil.size.Size.ORIGINAL)
                                .allowHardware(false)
                                .crossfade(false)
                                .apply {
                                    if (cachedKey != null) {
                                        placeholderMemoryCacheKey(cachedKey)
                                    }
                                }
                                .build()
                        }
                        AsyncImage(
                            model = request,
                            contentDescription = contentDescription,
                            contentScale = ContentScale.Fit,
                            onSuccess = { state ->
                                val intrinsic = state.painter.intrinsicSize
                                if (intrinsic.width > 0f && intrinsic.height > 0f) {
                                    imageSize = intrinsic
                                }
                            },
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("fullscreen_viewer_image")
                        )
                    }
                }

                // Close (X) button anchored in top-end safe area with 48.dp touch target.
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(12.dp)
                        .size(48.dp)
                        .background(Color.Black.copy(alpha = 0.52f), CircleShape)
                        .testTag("fullscreen_viewer_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.viewer_close_cd),
                        tint = Color.White,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }
    }
}

private fun findCachedKeyForUri(context: Context, uri: Uri): MemoryCache.Key? {
    val memoryCache = context.imageLoader.memoryCache ?: return null
    val uriString = uri.toString()
    return memoryCache.keys.firstOrNull { key ->
        key.key == uriString
    }
}

@Composable
private fun ImmersiveDialogSystemBars() {
    val view = LocalView.current
    val dialogWindow = (view.parent as? DialogWindowProvider)?.window
    val activityWindow = remember(view) { view.context.findActivity()?.window }

    DisposableEffect(dialogWindow, activityWindow) {
        val targetWindow = dialogWindow ?: return@DisposableEffect onDispose {}
        WindowCompat.setDecorFitsSystemWindows(targetWindow, false)
        @Suppress("DEPRECATION")
        targetWindow.statusBarColor = android.graphics.Color.TRANSPARENT
        @Suppress("DEPRECATION")
        targetWindow.navigationBarColor = android.graphics.Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            targetWindow.attributes = targetWindow.attributes.apply {
                layoutInDisplayCutoutMode =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    } else {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
            }
        }
        val controller = WindowCompat.getInsetsController(targetWindow, targetWindow.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())

        onDispose {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
