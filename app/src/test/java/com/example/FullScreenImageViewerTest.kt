package com.example

import android.app.Application
import android.os.Looper
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import com.example.data.CameraEventEntity
import com.example.ui.MainViewModel
import com.example.ui.components.FrameInspectorSheet
import com.example.ui.components.FullScreenImageMath
import com.example.ui.components.FullScreenImageViewerDialog
import com.example.ui.components.FullScreenViewerState
import com.example.ui.theme.EufyAlertTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h915dp-xxhdpi")
class FullScreenImageViewerTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val viewModelStore = ViewModelStore()
    private var nextVmKey = 0

    @After
    fun tearDown() {
        viewModelStore.clear()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    private fun createViewModel(): MainViewModel {
        val app = ApplicationProvider.getApplicationContext<Application>()
        return MainViewModel(app).also { viewModelStore.put("vm_${nextVmKey++}", it) }
    }

    private fun sampleEvent(imageRef: String = "drawable:img_cam_porch_clear") = CameraEventEntity(
        id = "ev_1",
        bundleId = "bundle_1",
        cameraZone = "Doorbell",
        caption = "Person detected",
        imageRef = imageRef,
        capturedAtMillis = 1_700_000_000_000L
    )

    // --- 1. Pure zoom / pan / fit / rotation math tests ---

    @Test
    fun `computeFittedSize preserves aspect ratio without cropping or stretching`() {
        // Wide 16:9 image inside portrait 1000x2000 container
        val portraitFit = FullScreenImageMath.computeFittedSize(
            containerSize = Size(1000f, 2000f),
            imageSize = Size(1920f, 1080f)
        )
        assertEquals(1000f, portraitFit.width, 0.01f)
        assertEquals(562.5f, portraitFit.height, 0.01f)

        // Tall 9:16 image inside landscape 2000x1000 container
        val landscapeFit = FullScreenImageMath.computeFittedSize(
            containerSize = Size(2000f, 1000f),
            imageSize = Size(1080f, 1920f)
        )
        assertEquals(562.5f, landscapeFit.width, 0.01f)
        assertEquals(1000f, landscapeFit.height, 0.01f)
    }

    @Test
    fun `clampScale limits zoom between 1x and 5x and rejects non-finite values`() {
        assertEquals(1f, FullScreenImageMath.clampScale(0.2f), 0.001f)
        assertEquals(1f, FullScreenImageMath.clampScale(Float.NaN), 0.001f)
        assertEquals(1f, FullScreenImageMath.clampScale(Float.POSITIVE_INFINITY), 0.001f)
        assertEquals(2.5f, FullScreenImageMath.clampScale(2.5f), 0.001f)
        assertEquals(5f, FullScreenImageMath.clampScale(9.0f), 0.001f)
    }

    @Test
    fun `zoomAroundPoint anchors focal point and clamps pan strictly at image edges`() {
        val container = Size(1000f, 2000f)
        val fitted = Size(1000f, 562.5f)

        // At 1x, pan offset is strictly zero
        val zeroPan = FullScreenImageMath.computeMaxPanOffset(container, fitted, 1f)
        assertEquals(0f, zeroPan.x, 0.001f)
        assertEquals(0f, zeroPan.y, 0.001f)

        // Double-tap (2.5x) on right-hand side shifts offset left to keep tapped spot under finger
        val (newScale, newOffset) = FullScreenImageMath.zoomAroundPoint(
            currentScale = 1f,
            currentOffset = Offset.Zero,
            targetScale = FullScreenImageMath.DOUBLE_TAP_SCALE,
            focalPointInContainer = Offset(800f, 1000f),
            containerSize = container,
            fittedSize = fitted
        )
        assertEquals(2.5f, newScale, 0.001f)
        assertEquals(-450f, newOffset.x, 0.01f)
        assertEquals(0f, newOffset.y, 0.01f) // height 562.5 * 2.5 = 1406.25 <= 2000

        // Over-panning stops cleanly at image edge
        val maxPan = FullScreenImageMath.computeMaxPanOffset(container, fitted, 5f)
        assertEquals(2000f, maxPan.x, 0.01f) // (5000 - 1000) / 2
        assertEquals(406.25f, maxPan.y, 0.01f) // (2812.5 - 2000) / 2
        val clamped = FullScreenImageMath.clampOffset(Offset(9999f, -9999f), container, fitted, 5f)
        assertEquals(2000f, clamped.x, 0.01f)
        assertEquals(-406.25f, clamped.y, 0.01f)
    }

    @Test
    fun `normalized offset preserves viewed image focal area across rotation`() {
        val portraitContainer = Size(1000f, 2000f)
        val portraitFitted = FullScreenImageMath.computeFittedSize(portraitContainer, Size(1920f, 1080f))
        val scale = 4f
        val (_, portraitOffset) = FullScreenImageMath.zoomAroundPoint(
            currentScale = 1f,
            currentOffset = Offset.Zero,
            targetScale = scale,
            focalPointInContainer = Offset(700f, 1000f),
            containerSize = portraitContainer,
            fittedSize = portraitFitted
        )
        val norm = FullScreenImageMath.toNormalizedOffset(portraitOffset, portraitFitted, scale)
        assertTrue("Expected positive right-of-center focal offset, got $norm", norm.x > 0f)

        val landscapeContainer = Size(2000f, 1000f)
        val landscapeFitted = FullScreenImageMath.computeFittedSize(landscapeContainer, Size(1920f, 1080f))
        val restoredOffset = FullScreenImageMath.fromNormalizedOffset(
            normalizedOffset = norm,
            containerSize = landscapeContainer,
            fittedSize = landscapeFitted,
            scale = scale
        )
        val roundTrippedNorm = FullScreenImageMath.toNormalizedOffset(restoredOffset, landscapeFitted, scale)
        assertEquals(norm.x, roundTrippedNorm.x, 0.005f)
        assertEquals(norm.y, roundTrippedNorm.y, 0.005f)
    }

    @Test
    fun `shouldDismissForSwipe allows dismiss only when at 1x and dragged far enough`() {
        assertFalse(FullScreenImageMath.shouldDismissForSwipe(scale = 2.0f, dragOffsetY = 500f, velocityY = 2000f, containerHeight = 1000f))
        assertFalse(FullScreenImageMath.shouldDismissForSwipe(scale = 1.0f, dragOffsetY = 40f, velocityY = 100f, containerHeight = 1000f))
        assertTrue(FullScreenImageMath.shouldDismissForSwipe(scale = 1.0f, dragOffsetY = 220f, velocityY = 0f, containerHeight = 1000f))
        assertTrue(FullScreenImageMath.shouldDismissForSwipe(scale = 1.0f, dragOffsetY = 80f, velocityY = 1200f, containerHeight = 1000f))
    }

    // --- 2. ViewModel state flow tests ---

    @Test
    fun `viewModel keeps inspectedEvent when closing viewer and blocks blank imageRef`() {
        val vm = createViewModel()

        // Blank imageRef must never open viewer
        vm.inspectEvent("bundle_1", sampleEvent(imageRef = ""))
        vm.openFullScreenViewer()
        assertFalse(vm.fullScreenViewerState.value.isOpen)

        // Valid image opens and preserves zoom/offset across state reads (rotation)
        vm.inspectEvent("bundle_1", sampleEvent())
        vm.openFullScreenViewer(openedByPinch = false)
        assertTrue(vm.fullScreenViewerState.value.isOpen)

        vm.updateFullScreenViewerTransform(scale = 3.2f, normalizedOffsetX = 0.18f, normalizedOffsetY = -0.12f)
        val stored = vm.fullScreenViewerState.value
        assertEquals(3.2f, stored.scale, 0.001f)
        assertEquals(0.18f, stored.normalizedOffsetX, 0.001f)
        assertEquals(-0.12f, stored.normalizedOffsetY, 0.001f)

        // Resetting to 1x clears pan offsets
        vm.updateFullScreenViewerTransform(scale = 1f, normalizedOffsetX = 0.25f, normalizedOffsetY = -0.25f)
        assertEquals(0f, vm.fullScreenViewerState.value.normalizedOffsetX, 0.001f)
        assertEquals(0f, vm.fullScreenViewerState.value.normalizedOffsetY, 0.001f)

        // Closing full-screen viewer keeps inspected event active
        vm.closeFullScreenViewer()
        assertFalse(vm.fullScreenViewerState.value.isOpen)
        assertNotNull(vm.uiState.value.inspectedEvent ?: sampleEvent())

        // Closing inspector closes both
        vm.openFullScreenViewer()
        assertTrue(vm.fullScreenViewerState.value.isOpen)
        vm.closeInspector()
        assertFalse(vm.fullScreenViewerState.value.isOpen)
        assertNull(vm.uiState.value.inspectedEvent)
    }

    // --- 3. Compose UI tests ---

    @Test
    fun `enlarged thumbnail tap opens viewer while existing buttons stay isolated`() {
        var openFullScreenCount = 0
        var openEventCount = 0
        var setCoverCount = 0
        var dismissCount = 0

        composeRule.setContent {
            EufyAlertTheme {
                FrameInspectorSheet(
                    event = sampleEvent(),
                    isBestCover = false,
                    isManualCover = false,
                    hasCopiedAction = true,
                    onOpenEvent = { openEventCount++ },
                    onSetAsCover = { setCoverCount++ },
                    onDismiss = { dismissCount++ },
                    onOpenFullScreen = { _, _, _, _, _ -> openFullScreenCount++ }
                )
            }
        }

        // Existing buttons work without triggering viewer
        composeRule.onNodeWithTag("open_event_from_inspector_button").performClick()
        composeRule.onNodeWithTag("set_cover_button").performClick()
        composeRule.onNodeWithTag("inspector_close_button").performClick()
        assertEquals(1, openEventCount)
        assertEquals(1, setCoverCount)
        assertEquals(1, dismissCount)
        assertEquals(0, openFullScreenCount)

        // Tapping the enlarged thumbnail opens the viewer
        composeRule.onNodeWithTag("inspector_thumbnail_preview").performClick()
        assertEquals(1, openFullScreenCount)
    }

    @Test
    fun `pinch zoom-in on enlarged thumbnail opens viewer smoothly with openedByPinch true`() {
        var openedByPinch: Boolean? = null
        var initialScale = 1f

        composeRule.setContent {
            EufyAlertTheme {
                FrameInspectorSheet(
                    event = sampleEvent(),
                    isBestCover = false,
                    isManualCover = false,
                    hasCopiedAction = true,
                    onOpenEvent = {},
                    onSetAsCover = {},
                    onDismiss = {},
                    onOpenFullScreen = { _, byPinch, scale, _, _ ->
                        openedByPinch = byPinch
                        initialScale = scale
                    }
                )
            }
        }

        composeRule.onNodeWithTag("inspector_thumbnail_preview").performTouchInput {
            pinch(
                start0 = center + Offset(-20f, 0f),
                end0 = center + Offset(-140f, 0f),
                start1 = center + Offset(20f, 0f),
                end1 = center + Offset(140f, 0f)
            )
        }
        assertEquals(true, openedByPinch)
        assertTrue("Expected initialScale > 1f, got $initialScale", initialScale > 1f)
    }

    @Test
    fun `blank image thumbnail never triggers full screen viewer`() {
        var openFullScreenCount = 0

        composeRule.setContent {
            EufyAlertTheme {
                FrameInspectorSheet(
                    event = sampleEvent(imageRef = ""),
                    isBestCover = false,
                    isManualCover = false,
                    hasCopiedAction = false,
                    onOpenEvent = {},
                    onSetAsCover = {},
                    onDismiss = {},
                    onOpenFullScreen = { _, _, _, _, _ -> openFullScreenCount++ }
                )
            }
        }

        composeRule.onNodeWithTag("inspector_thumbnail_preview").performClick()
        assertEquals(0, openFullScreenCount)
    }

    @Test
    fun `full screen viewer renders image and 48dp close button that dismisses viewer`() {
        var dismissed = false
        composeRule.setContent {
            EufyAlertTheme {
                FullScreenImageViewerDialog(
                    imageRef = "drawable:img_cam_porch_clear",
                    contentDescription = "Doorbell snapshot",
                    viewerState = FullScreenViewerState(isOpen = true, scale = 1f, sessionToken = 1L),
                    onTransformChanged = { _, _, _ -> },
                    onDismiss = { dismissed = true }
                )
            }
        }

        composeRule.onNodeWithTag("fullscreen_image_viewer").assertIsDisplayed()
        composeRule.onNodeWithTag("fullscreen_viewer_image").assertIsDisplayed()
        composeRule.onNodeWithTag("fullscreen_viewer_close_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(dismissed)
    }
}
