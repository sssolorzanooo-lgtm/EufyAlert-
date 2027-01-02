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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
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
import androidx.compose.runtime.snapshotFlow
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
import com.example.data.ImageUtils
import kotlinx.coroutines.flow.distinctUntilChanged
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
    val singleItem = remember(imageRef, contentDescription) {
        if (imageRef.isBlank()) emptyList()
        else listOf(
            FullScreenGalleryItem(
                eventId = "__single__",
                imageRef = imageRef,
                contentDescription = contentDescription
            )
        )
    }
    FullScreenImageViewerDialog(
        items = singleItem,
        currentEventId = "__single__",
        viewerState = viewerState,
        onPageSelected = {},
        onTransformChanged = onTransformChanged,
        onDismiss = onDismiss
    )
}

@Composable
fun FullScreenImageViewerDialog(
    items: List<FullScreenGalleryItem>,
    currentEventId: String,
    viewerState: FullScreenViewerState,
    onPageSelected: (eventId: String) -> Unit,
    onTransformChanged: (scale: Float, normalizedOffsetX: Float, normalizedOffsetY: Float) -> Unit,
    onDismiss: () -> Unit
) {
    val latestOnDismiss by rememberUpdatedState(onDismiss)
    if (items.isEmpty()) {
        LaunchedEffect(Unit) { latestOnDismiss() }
        return
    }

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

        val density = LocalDensity.current
        val scope = rememberCoroutineScope()

        val isLooping = items.size > 1
        val loopCount = if (isLooping) items.size * LOOP_PAGE_MULTIPLIER else items.size
        val initialRealIndex = remember(viewerState.sessionToken) {
            items.indexOfFirst { it.eventId == currentEventId }.coerceAtLeast(0)
        }
        val initialVirtualPage = remember(viewerState.sessionToken, loopCount) {
            if (isLooping) {
                val center = loopCount / 2
                (center - (center % items.size)) + initialRealIndex
            } else {
                0
            }
        }
        val pagerState = rememberPagerState(
            initialPage = initialVirtualPage,
            pageCount = { loopCount }
        )

        var isCurrentPageZoomed by remember(viewerState.sessionToken) {
            mutableStateOf(
                FullScreenImageMath.clampScale(viewerState.scale) >
                    FullScreenImageMath.SWIPE_DISMISS_SCALE_TOLERANCE
            )
        }
        var isCurrentPagePinching by remember { mutableStateOf(false) }
        var isDismissing by remember { mutableStateOf(false) }

        val dismissOffsetY = remember { Animatable(0f) }
        val entryProgress = remember(viewerState.sessionToken) { Animatable(0f) }

        val latestItems by rememberUpdatedState(items)
        val latestCurrentEventId by rememberUpdatedState(currentEventId)
        val latestOnPageSelected by rememberUpdatedState(onPageSelected)
        val latestViewerState by rememberUpdatedState(viewerState)
        val latestOnTransformChanged by rememberUpdatedState(onTransformChanged)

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

        // Sync settled page changes back to the ViewModel so closing returns to the viewed event.
        LaunchedEffect(pagerState, viewerState.sessionToken) {
            snapshotFlow { pagerState.settledPage }
                .distinctUntilChanged()
                .collect { page ->
                    val currentItems = latestItems
                    if (currentItems.isNotEmpty()) {
                        val realIdx = wrapIndex(page, currentItems.size)
                        val selectedId = currentItems[realIdx].eventId
                        if (selectedId != latestCurrentEventId) {
                            isCurrentPageZoomed = false
                            latestOnPageSelected(selectedId)
                        }
                    }
                }
        }

        // Safely align pager if the underlying bundle list shrinks/changes while the viewer is open.
        LaunchedEffect(items, currentEventId) {
            if (items.isEmpty()) return@LaunchedEffect
            val targetIdx = items.indexOfFirst { it.eventId == currentEventId }
            val curRealIdx = wrapIndex(pagerState.currentPage, items.size)
            if (targetIdx >= 0 && targetIdx != curRealIdx && !pagerState.isScrollInProgress) {
                if (items.size > 1) {
                    val forwardDelta = wrapIndex(targetIdx - curRealIdx, items.size)
                    val backwardDelta = forwardDelta - items.size
                    val delta = if (abs(backwardDelta) < forwardDelta) backwardDelta else forwardDelta
                    val candidate = (pagerState.currentPage + delta).coerceIn(0, loopCount - 1)
                    pagerState.scrollToPage(candidate)
                } else {
                    pagerState.scrollToPage(0)
                }
            } else if (pagerState.currentPage >= loopCount) {
                pagerState.scrollToPage((loopCount - 1).coerceAtLeast(0))
            }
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

            // Compute subtle backdrop fade when entering or dragging down to dismiss.
            val dragProgress = if (containerHeightPx > 0f) {
                (dismissOffsetY.value / (containerHeightPx * 0.42f)).coerceIn(0f, 1f)
            } else {
                0f
            }
            val backdropAlpha = entryProgress.value * (1f - dragProgress * 0.72f)
            val swipeScale = 1f - dragProgress * 0.12f

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = backdropAlpha))
            ) {
                HorizontalPager(
                    state = pagerState,
                    pageSpacing = 12.dp,
                    beyondViewportPageCount = 1,
                    userScrollEnabled = items.size > 1 &&
                        !isCurrentPageZoomed &&
                        !isDismissing &&
                        !isCurrentPagePinching,
                    key = { page -> "${items[wrapIndex(page, items.size)].eventId}_$page" },
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("fullscreen_gallery_pager")
                ) { pageIndex ->
                    val item = items[wrapIndex(pageIndex, items.size)]
                    val isCurrentPage = pagerState.currentPage == pageIndex
                    val applyEntryTransform = pageIndex == initialVirtualPage &&
                        pagerState.settledPage == pageIndex &&
                        !pagerState.isScrollInProgress

                    GalleryZoomablePage(
                        item = item,
                        isCurrentPage = isCurrentPage,
                        containerSize = containerSize,
                        viewerState = latestViewerState,
                        entryProgress = if (applyEntryTransform) entryProgress.value else 1f,
                        applyOriginTransform = applyEntryTransform,
                        dismissOffsetY = if (isCurrentPage) dismissOffsetY.value else 0f,
                        swipeScale = if (isCurrentPage) swipeScale else 1f,
                        isDismissing = isDismissing,
                        onZoomStateChanged = { zoomed ->
                            if (isCurrentPage) {
                                isCurrentPageZoomed = zoomed
                            }
                        },
                        onPinchStateChanged = { pinching ->
                            if (isCurrentPage) {
                                isCurrentPagePinching = pinching
                            }
                        },
                        onTransformChanged = { newScale, normX, normY ->
                            if (isCurrentPage) {
                                isCurrentPageZoomed =
                                    newScale > FullScreenImageMath.SWIPE_DISMISS_SCALE_TOLERANCE
                                latestOnTransformChanged(newScale, normX, normY)
                            }
                        },
                        onSwipeDismissUpdate = { nextY ->
                            scope.launch { dismissOffsetY.snapTo(nextY) }
                        },
                        onSwipeDismissReset = {
                            scope.launch {
                                dismissOffsetY.animateTo(
                                    targetValue = 0f,
                                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
                                )
                            }
                        },
                        onSwipeDismissComplete = {
                            if (!isDismissing) {
                                isDismissing = true
                                scope.launch {
                                    dismissOffsetY.animateTo(
                                        targetValue = containerHeightPx.coerceAtLeast(400f),
                                        animationSpec = tween(180, easing = FastOutSlowInEasing)
                                    )
                                    latestOnDismiss()
                                }
                            }
                        },
                        onResetDismissDrag = {
                            if (dismissOffsetY.value != 0f) {
                                scope.launch { dismissOffsetY.snapTo(0f) }
                            }
                        },
                        getDismissDragOffsetY = { dismissOffsetY.value }
                    )
                }
            }
        }
    }
}

@Composable
private fun GalleryZoomablePage(
    item: FullScreenGalleryItem,
    isCurrentPage: Boolean,
    containerSize: Size,
    viewerState: FullScreenViewerState,
    entryProgress: Float,
    applyOriginTransform: Boolean,
    dismissOffsetY: Float,
    swipeScale: Float,
    isDismissing: Boolean,
    onZoomStateChanged: (Boolean) -> Unit,
    onPinchStateChanged: (Boolean) -> Unit,
    onTransformChanged: (scale: Float, normalizedOffsetX: Float, normalizedOffsetY: Float) -> Unit,
    onSwipeDismissUpdate: (Float) -> Unit,
    onSwipeDismissReset: () -> Unit,
    onSwipeDismissComplete: () -> Unit,
    onResetDismissDrag: () -> Unit,
    getDismissDragOffsetY: () -> Float
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var scale by remember(viewerState.sessionToken, item.eventId) {
        mutableFloatStateOf(
            if (isCurrentPage) FullScreenImageMath.clampScale(viewerState.scale)
            else FullScreenImageMath.MIN_SCALE
        )
    }
    var offset by remember(viewerState.sessionToken, item.eventId) { mutableStateOf(Offset.Zero) }
    var imageSize by remember(item.imageRef) { mutableStateOf(Size.Zero) }
    var isLocallyInteracting by remember(item.eventId) { mutableStateOf(false) }

    val animScale = remember(item.eventId) { Animatable(1f) }
    val animOffsetX = remember(item.eventId) { Animatable(0f) }
    val animOffsetY = remember(item.eventId) { Animatable(0f) }

    val fittedSize = remember(containerSize, imageSize) {
        FullScreenImageMath.computeFittedSize(containerSize, imageSize)
    }

    val latestContainerSize by rememberUpdatedState(containerSize)
    val latestFittedSize by rememberUpdatedState(fittedSize)
    val latestViewerState by rememberUpdatedState(viewerState)
    val latestOnZoomStateChanged by rememberUpdatedState(onZoomStateChanged)
    val latestOnPinchStateChanged by rememberUpdatedState(onPinchStateChanged)
    val latestOnTransformChanged by rememberUpdatedState(onTransformChanged)
    val latestOnSwipeDismissUpdate by rememberUpdatedState(onSwipeDismissUpdate)
    val latestOnSwipeDismissReset by rememberUpdatedState(onSwipeDismissReset)
    val latestOnSwipeDismissComplete by rememberUpdatedState(onSwipeDismissComplete)
    val latestOnResetDismissDrag by rememberUpdatedState(onResetDismissDrag)
    val latestGetDismissDragOffsetY by rememberUpdatedState(getDismissDragOffsetY)

    // Reset off-screen pages back to 1x center so revisiting always starts clean.
    LaunchedEffect(isCurrentPage) {
        if (!isCurrentPage) {
            scale = FullScreenImageMath.MIN_SCALE
            offset = Offset.Zero
            isLocallyInteracting = false
        }
    }

    // Sync active page from ViewModel state when opening, rotating, or receiving live pinch updates.
    LaunchedEffect(
        isCurrentPage,
        viewerState.sessionToken,
        viewerState.scale,
        viewerState.normalizedOffsetX,
        viewerState.normalizedOffsetY,
        containerSize,
        fittedSize
    ) {
        if (isCurrentPage && !isLocallyInteracting && !isDismissing && !animScale.isRunning) {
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
            latestOnZoomStateChanged(syncedScale > FullScreenImageMath.SWIPE_DISMISS_SCALE_TOLERANCE)
        }
    }

    // Entry expansion delta from thumbnail bounds applies only to the originally opened page.
    val originRect = viewerState.originBoundsInRoot
    val entryFraction = if (!applyOriginTransform || viewerState.openedByPinch) 1f else entryProgress
    val entryStartScale = if (applyOriginTransform && !viewerState.openedByPinch &&
        originRect != null && fittedSize.width > 0f && fittedSize.height > 0f
    ) {
        minOf(
            originRect.width / fittedSize.width,
            originRect.height / fittedSize.height
        ).coerceIn(0.2f, 1f)
    } else {
        1f
    }
    val entryTx = if (applyOriginTransform && !viewerState.openedByPinch && originRect != null) {
        (originRect.center.x - containerSize.width / 2f) * (1f - entryFraction)
    } else {
        0f
    }
    val entryTy = if (applyOriginTransform && !viewerState.openedByPinch && originRect != null) {
        (originRect.center.y - containerSize.height / 2f) * (1f - entryFraction)
    } else {
        0f
    }
    val combinedEntryScale = entryStartScale + (1f - entryStartScale) * entryFraction

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .testTag("fullscreen_viewer_page_${item.eventId}")
            .then(
                if (isCurrentPage) {
                    Modifier
                        .pointerInput(viewerState.sessionToken, item.eventId) {
                            detectTapGestures(
                                onDoubleTap = { tapPos ->
                                    if (isDismissing) return@detectTapGestures
                                    val curContainer = latestContainerSize
                                    val curFitted = latestFittedSize
                                    val startScale = scale
                                    val startOffset = offset
                                    val isZoomedIn =
                                        startScale > FullScreenImageMath.SWIPE_DISMISS_SCALE_TOLERANCE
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
                                    latestOnZoomStateChanged(
                                        targetScale > FullScreenImageMath.SWIPE_DISMISS_SCALE_TOLERANCE
                                    )
                                    scope.launch {
                                        animScale.snapTo(startScale)
                                        animOffsetX.snapTo(startOffset.x)
                                        animOffsetY.snapTo(startOffset.y)
                                        val jobScale = launch {
                                            animScale.animateTo(
                                                targetValue = targetScale,
                                                animationSpec = tween(
                                                    220,
                                                    easing = FastOutSlowInEasing
                                                )
                                            ) {
                                                scale = value
                                            }
                                        }
                                        val jobX = launch {
                                            animOffsetX.animateTo(
                                                targetValue = targetOffset.x,
                                                animationSpec = tween(
                                                    220,
                                                    easing = FastOutSlowInEasing
                                                )
                                            ) {
                                                offset = Offset(value, offset.y)
                                            }
                                        }
                                        val jobY = launch {
                                            animOffsetY.animateTo(
                                                targetValue = targetOffset.y,
                                                animationSpec = tween(
                                                    220,
                                                    easing = FastOutSlowInEasing
                                                )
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
                        .pointerInput(viewerState.sessionToken, item.eventId) {
                            val touchSlop = viewConfiguration.touchSlop
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                if (isDismissing) return@awaitEachGesture
                                val velocityTracker = VelocityTracker()
                                var activeMultiTouch = false
                                var activePan = false
                                var activeSwipeDismiss = false
                                var yieldedToPager = false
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
                                            yieldedToPager = false
                                            isLocallyInteracting = true
                                            latestOnPinchStateChanged(true)
                                            latestOnResetDismissDrag()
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
                                            latestOnZoomStateChanged(
                                                newScale > FullScreenImageMath.SWIPE_DISMISS_SCALE_TOLERANCE
                                            )
                                        }
                                        event.changes.forEach { change ->
                                            if (change.positionChanged()) change.consume()
                                        }
                                    } else if (!activeMultiTouch && !yieldedToPager) {
                                        // Single finger drag: pan when zoomed in, swipe down to dismiss at 1x,
                                        // or yield unconsumed horizontal drags to HorizontalPager.
                                        val single = pressedChanges.first()
                                        val panChange = event.calculatePan()
                                        accumulatedDrag += panChange
                                        val isZoomedIn =
                                            scale > FullScreenImageMath.SWIPE_DISMISS_SCALE_TOLERANCE

                                        if (!activePan && !activeSwipeDismiss) {
                                            if (isZoomedIn && accumulatedDrag.getDistance() > touchSlop) {
                                                activePan = true
                                                isLocallyInteracting = true
                                            } else if (!isZoomedIn &&
                                                accumulatedDrag.y > touchSlop &&
                                                abs(accumulatedDrag.y) > abs(accumulatedDrag.x) * 1.1f
                                            ) {
                                                activeSwipeDismiss = true
                                                isLocallyInteracting = true
                                            } else if (!isZoomedIn &&
                                                abs(accumulatedDrag.x) > touchSlop &&
                                                abs(accumulatedDrag.x) >= abs(accumulatedDrag.y)
                                            ) {
                                                yieldedToPager = true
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
                                            velocityTracker.addPosition(
                                                single.uptimeMillis,
                                                single.position
                                            )
                                            val nextY =
                                                (latestGetDismissDragOffsetY() + panChange.y)
                                                    .coerceAtLeast(0f)
                                            latestOnSwipeDismissUpdate(nextY)
                                            single.consume()
                                        }
                                    }
                                } while (event.changes.any { it.pressed })

                                if (activeMultiTouch) {
                                    latestOnPinchStateChanged(false)
                                }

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
                                    latestOnZoomStateChanged(
                                        clampedScale > FullScreenImageMath.SWIPE_DISMISS_SCALE_TOLERANCE
                                    )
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
                                        dragOffsetY = latestGetDismissDragOffsetY(),
                                        velocityY = velocityY,
                                        containerHeight = latestContainerSize.height
                                    )
                                    if (shouldDismiss) {
                                        latestOnSwipeDismissComplete()
                                    } else {
                                        latestOnSwipeDismissReset()
                                    }
                                } else if (latestViewerState.scale != scale) {
                                    isLocallyInteracting = false
                                }
                            }
                        }
                } else {
                    Modifier
                }
            )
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
                    translationY = offset.y + entryTy + dismissOffsetY
                }
        ) {
            val imageTag = if (isCurrentPage) {
                "fullscreen_viewer_image"
            } else {
                "fullscreen_viewer_image_${item.eventId}"
            }
            val drawableId = ImageUtils.resolveDrawableId(item.imageRef)
            if (drawableId != null) {
                val painter = painterResource(id = drawableId)
                LaunchedEffect(painter.intrinsicSize) {
                    if (painter.intrinsicSize.width > 0f && painter.intrinsicSize.height > 0f) {
                        imageSize = painter.intrinsicSize
                    }
                }
                Image(
                    painter = painter,
                    contentDescription = item.contentDescription,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag(imageTag)
                )
            } else if (item.imageRef.isNotBlank()) {
                val request = remember(context, item.imageRef) {
                    val parsedUri = Uri.parse(item.imageRef)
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
                    contentDescription = item.contentDescription,
                    contentScale = ContentScale.Fit,
                    onSuccess = { state ->
                        val intrinsic = state.painter.intrinsicSize
                        if (intrinsic.width > 0f && intrinsic.height > 0f) {
                            imageSize = intrinsic
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag(imageTag)
                )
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

private const val LOOP_PAGE_MULTIPLIER = 2000

private fun wrapIndex(page: Int, count: Int): Int {
    if (count <= 0) return 0
    return ((page % count) + count) % count
}
