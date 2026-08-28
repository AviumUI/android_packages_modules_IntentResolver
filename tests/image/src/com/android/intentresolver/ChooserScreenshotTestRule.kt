/*
 * Copyright 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.intentresolver

import android.app.WindowConfiguration
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.android.intentresolver.widget.getVisibleAndCollapsedBoundsInWindow
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.junit.Assume
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import platform.test.screenshot.BitmapDiffer
import platform.test.screenshot.DeviceEmulationRule
import platform.test.screenshot.DeviceEmulationSpec
import platform.test.screenshot.GoldenPathManager
import platform.test.screenshot.PathConfig
import platform.test.screenshot.PathElementNoContext
import platform.test.screenshot.ScreenshotTestRule
import platform.test.screenshot.matchers.BitmapMatcher
import platform.test.screenshot.matchers.MSSIMMatcher

private const val TAG = "ChooserScreenshotTestRule"
private const val ASSETS_PATH = "packages/modules/IntentResolver/tests/image/assets"

/** Creates a [PathConfig] for IntentResolver screenshot tests based on [emulationSpec]. */
fun createChooserPathConfig(
    emulationSpec: DeviceEmulationSpec,
    isPhone: Boolean = true,
): PathConfig {
    val subfolder = if (isPhone) "phone" else "desktop"
    return PathConfig(
        PathElementNoContext("subfolder", isDir = true) { subfolder },
        PathElementNoContext("display", isDir = true) {
            "${emulationSpec.display.name}_${emulationSpec.display.densityDpi}"
        },
        PathElementNoContext("orientation", isDir = true) {
            if (emulationSpec.isLandscape) "land" else "port"
        },
        PathElementNoContext("theme", isDir = true) {
            if (emulationSpec.isDarkTheme) "dark" else "light"
        },
    )
}

/**
 * Test rule and harness for IntentResolver screenshot tests. Manages golden comparison, activity
 * launching, synchronization, and capturing the visible region of
 * [com.android.intentresolver.widget.ResolverDrawerLayout].
 */
class ChooserScreenshotTestRule(
    private val emulationSpec: DeviceEmulationSpec,
    private val isPhone: Boolean = true,
    private val goldenPathManager: GoldenPathManager =
        GoldenPathManager(
            appContext = InstrumentationRegistry.getInstrumentation().context,
            assetsPathRelativeToBuildRoot = ASSETS_PATH,
            pathConfig = createChooserPathConfig(emulationSpec, isPhone),
        ),
    private val matcher: BitmapMatcher = MSSIMMatcher(threshold = 0.98),
) : TestRule {

    private var currentDescription: Description? = null
    private val screenshotRule = ScreenshotTestRule(goldenPathManager)
    private val deviceEmulationRule = DeviceEmulationRule(emulationSpec)

    private val differ: BitmapDiffer
        get() = screenshotRule

    override fun apply(base: Statement, description: Description): Statement {
        currentDescription = description
        val ruleChain = RuleChain.outerRule(deviceEmulationRule).around(screenshotRule)
        val innerStatement = ruleChain.apply(base, description)
        return object : Statement() {
            override fun evaluate() {
                currentDescription = description
                innerStatement.evaluate()
            }
        }
    }

    /** Launches [ChooserScreenshotWrapperActivity] with [ChooserTestOverrides] attached. */
    fun launchActivity(
        intent: Intent,
        overrides: ChooserTestOverrides = ChooserTestOverrides(),
    ): ActivityScenario<ChooserScreenshotWrapperActivity> {
        intent.setTestOverrides(overrides)
        intent.setClass(
            InstrumentationRegistry.getInstrumentation().targetContext,
            ChooserScreenshotWrapperActivity::class.java,
        )
        return ActivityScenario.launch(intent)
    }

    /**
     * Captures only the visible portion of [ChooserScreenshotWrapperActivity.resolverDrawerLayout]
     * into a [Bitmap].
     */
    fun captureVisibleDrawer(activity: ChooserScreenshotWrapperActivity): Bitmap {
        val drawer =
            requireNotNull(activity.resolverDrawerLayout) {
                "ResolverDrawerLayout was not initialized in ChooserScreenshotWrapperActivity"
            }
        val visibleBounds = Rect()
        drawer.getVisibleAndCollapsedBoundsInWindow(visibleBounds)

        val width = if (visibleBounds.width() > 0) visibleBounds.width() else drawer.width
        val height = if (visibleBounds.height() > 0) visibleBounds.height() else drawer.height
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        if (visibleBounds.width() > 0 && visibleBounds.height() > 0) {
            val drawerLocation = IntArray(2)
            drawer.getLocationInWindow(drawerLocation)
            val offsetX = visibleBounds.left - drawerLocation[0]
            val offsetY = visibleBounds.top - drawerLocation[1]
            canvas.translate(-offsetX.toFloat(), -offsetY.toFloat())
        }

        drawer.draw(canvas)
        return bitmap
    }

    /** Captures the visible drawer bitmap and asserts against the specified golden image. */
    fun assertVisibleDrawerAgainstGolden(
        activity: ChooserScreenshotWrapperActivity,
        goldenIdentifier: String,
        matcher: BitmapMatcher = this.matcher,
    ) {
        val bitmap = captureVisibleDrawer(activity)
        val bitmapFile = saveBitmap(bitmap, goldenIdentifier)
        differ.assertBitmapAgainstGolden(bitmap, goldenIdentifier, matcher)
        runCatching {
                if (bitmapFile != null && !bitmapFile.delete()) {
                    Log.w(TAG, "Failed to delete bitmap file: ${bitmapFile.absolutePath}")
                }
            }
            .onFailure {
                Log.w(TAG, "Failed to delete bitmap file: ${bitmapFile?.absolutePath}", it)
            }
    }

    private fun saveBitmap(bitmap: Bitmap, goldenIdentifier: String): File? {
        if (bitmap.isRecycled) {
            Log.w(TAG, "Cannot save recycled bitmap for golden: $goldenIdentifier")
            return null
        }
        return try {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val dir = instrumentation.targetContext.externalCacheDir
            if (dir == null || !(dir.exists() || dir.mkdirs())) {
                Log.e(TAG, "Failed to create directory: $dir")
                return null
            }

            val testName =
                currentDescription?.let {
                    val className =
                        it.testClass?.simpleName ?: it.className?.substringAfterLast('.') ?: "Test"
                    val methodName = it.methodName ?: "test"
                    "${className}_${methodName}"
                } ?: "unknown_test"

            val sanitizedTestName = testName.replace("[^a-zA-Z0-9._-]".toRegex(), "_")
            val timestamp =
                LocalDateTime.now(ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss-SSS", Locale.US))

            val fileName = "${sanitizedTestName}_${goldenIdentifier}_failed_${timestamp}.png"
            val file = File(dir, fileName)
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            Log.i(TAG, "Saved failed golden comparison bitmap to ${file.absolutePath}")
            file
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to save failed bitmap for golden: $goldenIdentifier", t)
            null
        }
    }

    /**
     * Helper to run an interactive screenshot test: launches the activity, allows the test to
     * perform UI/state setup, waits for idle, and captures the visible drawer screenshot.
     */
    fun runScreenshotTest(
        intent: Intent,
        overrides: ChooserTestOverrides = ChooserTestOverrides(),
        goldenIdentifier: String,
        matcher: BitmapMatcher = this.matcher,
        action: (ChooserScreenshotWrapperActivity) -> Unit = {},
    ) {
        launchActivity(intent, overrides).use { scenario ->
            scenario.onActivity { activity ->
                if (isPhone) {
                    Assume.assumeFalse(
                        "Phone screenshot tests only run in non-desktop environments",
                        isDesktopEnvironment(activity),
                    )
                }
                action(activity)
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                assertVisibleDrawerAgainstGolden(activity, goldenIdentifier, matcher)
            }
        }
    }
}

/**
 * Checks whether [context] (such as an Activity) is running in a desktop (freeform) environment.
 */
private fun isDesktopEnvironment(context: Context): Boolean {
    val config = context.resources.configuration
    val winConfig = config?.windowConfiguration
    return winConfig != null &&
        winConfig.windowingMode == WindowConfiguration.WINDOWING_MODE_FREEFORM
}
