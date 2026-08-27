/*
 * Copyright 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.intentresolver

import android.app.PendingIntent
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Looper
import android.os.UserHandle
import android.service.chooser.ChooserAction
import android.service.chooser.ChooserTarget
import androidx.test.platform.app.InstrumentationRegistry
import com.android.intentresolver.chooser.DisplayResolveInfo
import com.android.intentresolver.contentpreview.ImageLoader
import com.android.intentresolver.contentpreview.ImageLoaderModule
import com.android.intentresolver.data.repository.FakeUserRepository
import com.android.intentresolver.data.repository.UserRepository
import com.android.intentresolver.data.repository.UserRepositoryModule
import com.android.intentresolver.inject.ApplicationUser
import com.android.intentresolver.inject.PackageManagerModule
import com.android.intentresolver.inject.ProfileParent
import com.android.intentresolver.platform.AppPredictionAvailable
import com.android.intentresolver.platform.AppPredictionModule
import com.android.intentresolver.platform.FallbackImageEditor
import com.android.intentresolver.platform.ImageEditorModule
import com.android.intentresolver.platform.PreferredImageEditor
import com.android.intentresolver.shared.model.User
import com.android.intentresolver.shortcuts.ShortcutLoader
import com.android.intentresolver.tests.image.R
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.android.testing.BindValue
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.UninstallModules
import java.util.Optional
import java.util.function.Consumer
import javax.inject.Inject
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.anyBoolean
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import platform.test.runner.parameterized.ParameterizedAndroidJunit4
import platform.test.runner.parameterized.Parameters
import platform.test.screenshot.DeviceEmulationSpec
import platform.test.screenshot.DisplaySpec

private val PERSONAL_USER = User(0, User.Role.PERSONAL)
private val PERSONAL_USER_HANDLE = UserHandle.of(0)
private val WORK_USER = User(10, User.Role.WORK)
private val WORK_USER_HANDLE = UserHandle.of(10)

@HiltAndroidTest
@RunWith(ParameterizedAndroidJunit4::class)
@UninstallModules(
    AppPredictionModule::class,
    ImageEditorModule::class,
    PackageManagerModule::class,
    ImageLoaderModule::class,
    UserRepositoryModule::class,
)
class ChooserPhoneScreenshotTest(private val emulationSpec: DeviceEmulationSpec) {
    companion object {
        val Display_720x1348 =
            DisplaySpec(
                name = "720x1348",
                naturalWidth = 720,
                naturalHeight = 1348,
                densityDpi = 240,
            )

        @Parameters(name = "{0}")
        @JvmStatic
        fun getTestSpecs(): List<DeviceEmulationSpec> =
            listOf(
                DeviceEmulationSpec(
                    display = Display_720x1348,
                    isDarkTheme = false,
                    isLandscape = false,
                )
            )
    }

    private val hiltRule = HiltAndroidRule(this)
    val screenshotTestRule = ChooserScreenshotTestRule(emulationSpec = emulationSpec)

    @get:Rule val ruleChain: RuleChain = RuleChain.outerRule(hiltRule).around(screenshotTestRule)

    @Inject @ApplicationContext lateinit var context: Context

    @BindValue lateinit var packageManager: PackageManager

    private val fakeUserRepo = FakeUserRepository(listOf(PERSONAL_USER))
    @BindValue val userRepository: UserRepository = fakeUserRepo

    @AppPredictionAvailable @BindValue val appPredictionAvailable = true

    private val fakeImageLoader = FakeImageLoader()
    @BindValue val imageLoader: ImageLoader = fakeImageLoader

    @BindValue
    @FallbackImageEditor
    val imageEditor: Optional<ComponentName> =
        Optional.ofNullable(
            ComponentName.unflattenFromString(
                "com.google.android.apps.messaging/.ui.conversationlist.ShareIntentActivity"
            )
        )

    @BindValue
    @PreferredImageEditor
    val preferredImageEditor: Optional<ComponentName> = Optional.ofNullable(null)

    @BindValue @ApplicationUser val applicationUser = PERSONAL_USER_HANDLE

    @BindValue @ProfileParent val profileParent = PERSONAL_USER_HANDLE

    @Before
    fun setUp() {
        InstrumentationRegistry.getInstrumentation().uiAutomation.adoptShellPermissionIdentity()
        hiltRule.inject()
        packageManager = context.packageManager
    }

    @Test
    fun testSimpleTextShareScreenshot() {
        fakeUserRepo.addUser(WORK_USER, true)
        val sendIntent =
            createSendTextIntent("A shared text.").apply {
                putExtra(Intent.EXTRA_TITLE, "A shared title.")
            }
        val pendingIntent =
            PendingIntent.getBroadcast(
                context,
                0,
                Intent("test-broadcast-receiver-action"),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT,
            )
        val customActions =
            arrayOf(
                ChooserAction.Builder(
                        Icon.createWithResource(context, R.drawable.testicon),
                        "Custom Action 1",
                        pendingIntent,
                    )
                    .build(),
                ChooserAction.Builder(
                        Icon.createWithResource(context, R.drawable.testicon),
                        "Custom Action 2",
                        pendingIntent,
                    )
                    .build(),
                ChooserAction.Builder(
                        Icon.createWithResource(context, R.drawable.testicon),
                        "Custom Action 3",
                        pendingIntent,
                    )
                    .build(),
            )
        val modifyShareAction =
            ChooserAction.Builder(
                    Icon.createWithBitmap(createBitmap(24, 24, Color.MAGENTA)),
                    "modify share",
                    pendingIntent,
                )
                .build()

        val chooserIntent =
            Intent.createChooser(sendIntent, null).apply {
                putExtra(Intent.EXTRA_CHOOSER_CUSTOM_ACTIONS, customActions)
                putExtra(Intent.EXTRA_CHOOSER_MODIFY_SHARE_ACTION, modifyShareAction)
            }

        val overrides =
            ChooserTestOverrides(
                listControllers =
                    mapOf(
                        PERSONAL_USER_HANDLE to
                            createMockChooserListController(
                                createResolvedComponentsForTest(2, PERSONAL_USER_HANDLE),
                                PERSONAL_USER_HANDLE,
                            ),
                        WORK_USER_HANDLE to
                            createMockChooserListController(
                                createResolvedComponentsForTest(2, WORK_USER_HANDLE),
                                WORK_USER_HANDLE,
                            ),
                    ),
                shortcutLoaderFactory =
                    createMockShortcutLoaderFactory(
                        createDirectShareTargets(),
                        PERSONAL_USER_HANDLE,
                    ),
            )

        screenshotTestRule.runScreenshotTest(
            intent = chooserIntent,
            overrides = overrides,
            goldenIdentifier = "simple_text_share",
        )
    }

    @Test
    fun testShareImageWithLinkScreenshot() {
        val uri = TestContentProvider.makeItemUri("image.png", "image/png")
        val sendIntent =
            createSendImageIntent(uri).apply {
                putExtra(Intent.EXTRA_TEXT, "https://google.com/search?q=google")
            }
        fakeImageLoader.setBitmap(uri, createBitmap(200, 200, Color.RED))
        val chooserIntent = Intent.createChooser(sendIntent, null)

        val overrides =
            ChooserTestOverrides(
                listControllers = mapOf(PERSONAL_USER_HANDLE to createMockChooserListController())
            )

        screenshotTestRule.runScreenshotTest(
            intent = chooserIntent,
            overrides = overrides,
            goldenIdentifier = "image_with_link",
        )
    }

    @Test
    fun testFilePlusTextSharingWithCheckboxScreenshot() {
        val uri = TestContentProvider.makeItemUri("image.png", "image/png")
        val sendIntent =
            createSendImageIntent(uri).apply {
                putExtra(Intent.EXTRA_TEXT, "https://google.com/search?q=google")
            }
        fakeImageLoader.setBitmap(uri, createBitmap(200, 200, Color.GREEN))

        val resolvedComponentInfos =
            listOf(
                ResolverDataProvider.createResolvedComponentInfo(
                    ComponentName("org.imageviewer", "ImageTarget"),
                    sendIntent,
                    PERSONAL_USER_HANDLE,
                ),
                ResolverDataProvider.createResolvedComponentInfo(
                    ComponentName("org.textviewer", "UriTarget"),
                    Intent("VIEW_TEXT"),
                    PERSONAL_USER_HANDLE,
                ),
            )

        val chooserIntent =
            Intent.createChooser(sendIntent, null).apply {
                putExtra(Intent.EXTRA_REFERRER, Uri.parse("android-app://com.android.systemui"))
            }

        val overrides =
            ChooserTestOverrides(
                listControllers =
                    mapOf(
                        PERSONAL_USER_HANDLE to
                            createMockChooserListController(resolvedComponentInfos)
                    ),
                shortcutLoaderFactory =
                    createMockShortcutLoaderFactory(
                        createDirectShareTargets(),
                        PERSONAL_USER_HANDLE,
                    ),
            )

        screenshotTestRule.runScreenshotTest(
            intent = chooserIntent,
            overrides = overrides,
            goldenIdentifier = "file_plus_text_sharing_with_checkbox",
        )
    }

    @Test
    fun testSingleImageShareScreenshot() {
        val uri = TestContentProvider.makeItemUri("image.png", "image/png")
        val sendIntent = createSendImageIntent(uri)
        val pendingIntent =
            PendingIntent.getBroadcast(
                context,
                0,
                Intent("test-broadcast-receiver-action"),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT,
            )
        val customActions =
            arrayOf(
                ChooserAction.Builder(
                        Icon.createWithResource(context, R.drawable.testicon),
                        "Custom Action 1",
                        pendingIntent,
                    )
                    .build(),
                ChooserAction.Builder(
                        Icon.createWithResource(context, R.drawable.testicon),
                        "Custom Action 2",
                        pendingIntent,
                    )
                    .build(),
                ChooserAction.Builder(
                        Icon.createWithResource(context, R.drawable.testicon),
                        "Custom Action 3",
                        pendingIntent,
                    )
                    .build(),
            )
        val modifyShareAction =
            ChooserAction.Builder(
                    Icon.createWithBitmap(createBitmap(24, 24, Color.MAGENTA)),
                    "modify share",
                    pendingIntent,
                )
                .build()

        fakeImageLoader.setBitmap(uri, createBitmap(200, 200, Color.RED))
        val chooserIntent =
            Intent.createChooser(sendIntent, null).apply {
                putExtra(Intent.EXTRA_CHOOSER_CUSTOM_ACTIONS, customActions)
                putExtra(Intent.EXTRA_CHOOSER_MODIFY_SHARE_ACTION, modifyShareAction)
            }

        val overrides =
            ChooserTestOverrides(
                listControllers = mapOf(PERSONAL_USER_HANDLE to createMockChooserListController())
            )

        screenshotTestRule.runScreenshotTest(
            intent = chooserIntent,
            overrides = overrides,
            goldenIdentifier = "single_image_share",
        )
    }

    @Test
    fun testThreeImagesShareScreenshot() {
        val uri1 = TestContentProvider.makeItemUri("image1.png", "image/png")
        val uri2 = TestContentProvider.makeItemUri("image2.png", "image/png")
        val uri3 = TestContentProvider.makeItemUri("image3.png", "image/png")
        val uris = arrayListOf(uri1, uri2, uri3)

        val sendIntent =
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                type = "image/png"
                val clip =
                    ClipData("Clip Label", arrayOf("image/png"), ClipData.Item(uri1)).apply {
                        addItem(ClipData.Item(uri2))
                        addItem(ClipData.Item(uri3))
                    }
                clipData = clip
            }

        fakeImageLoader.setBitmap(uri1, createBitmap(200, 200, Color.RED))
        fakeImageLoader.setBitmap(uri2, createBitmap(200, 200, Color.GREEN))
        fakeImageLoader.setBitmap(uri3, createBitmap(200, 200, Color.BLUE))

        val chooserIntent = Intent.createChooser(sendIntent, null)

        val overrides =
            ChooserTestOverrides(
                listControllers = mapOf(PERSONAL_USER_HANDLE to createMockChooserListController()),
                shortcutLoaderFactory =
                    createMockShortcutLoaderFactory(
                        createDirectShareTargets(),
                        PERSONAL_USER_HANDLE,
                    ),
            )

        screenshotTestRule.runScreenshotTest(
            intent = chooserIntent,
            overrides = overrides,
            goldenIdentifier = "three_images_share",
        )
    }

    private fun createResolvedComponentsForTest(
        numberOfResults: Int,
        userHandle: UserHandle = PERSONAL_USER_HANDLE,
    ): List<ResolvedComponentInfo> =
        List(numberOfResults) { i ->
            ResolverDataProvider.createResolvedComponentInfo(i, userHandle)
        }

    private fun createMockChooserListController(
        resolvedComponentInfos: List<ResolvedComponentInfo> = createResolvedComponentsForTest(2),
        userHandle: UserHandle = PERSONAL_USER_HANDLE,
    ): ChooserListController {
        val controller = mock<ChooserListController>()
        whenever(controller.getReplacementIntent(any(), any())).thenAnswer { invocation ->
            invocation.arguments[1] as? Intent
        }
        whenever(controller.getResolversForIntentAsUser(anyBoolean(), any(), eq(userHandle)))
            .thenReturn(ArrayList(resolvedComponentInfos))
        return controller
    }

    @Suppress("DEPRECATION")
    private fun createDirectShareTargets(
        numberOfResults: Int = 1,
        packageName: String = "",
        icon: Icon = Icon.createWithBitmap(createBitmap(200, 200, Color.RED)),
    ): List<ChooserTarget> {
        val testTitle = "testTitle"
        return List(numberOfResults) { i ->
            val componentName =
                if (packageName.isEmpty()) {
                    ResolverDataProvider.createComponentName(i)
                } else {
                    ComponentName(packageName, "$packageName.class")
                }
            ChooserTarget(testTitle + i, icon, (1f - ((i + 1) / 10f)), componentName, null)
        }
    }

    private fun createMockShortcutLoaderFactory(
        @Suppress("DEPRECATION") serviceTargets: List<ChooserTarget>,
        targetUserHandle: UserHandle = PERSONAL_USER_HANDLE,
    ): (UserHandle, Consumer<ShortcutLoader.Result>) -> ShortcutLoader? = { userHandle, callback ->
        if (userHandle == targetUserHandle) {
            val loader = mock<ShortcutLoader>()
            whenever(loader.updateAppTargets(any())).thenAnswer { invocation ->
                @Suppress("UNCHECKED_CAST")
                val appTargets = invocation.arguments[0] as Array<DisplayResolveInfo>
                val appTarget = appTargets.firstOrNull()
                val shortcutsByApp =
                    if (appTarget != null) {
                        arrayOf(ShortcutLoader.ShortcutResultInfo(appTarget, serviceTargets))
                    } else {
                        emptyArray()
                    }
                val result =
                    ShortcutLoader.Result(appTargets, shortcutsByApp, emptyMap(), emptyMap())
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    callback.accept(result)
                } else {
                    InstrumentationRegistry.getInstrumentation().runOnMainSync {
                        callback.accept(result)
                    }
                }
                null
            }
            loader
        } else {
            null
        }
    }
}
