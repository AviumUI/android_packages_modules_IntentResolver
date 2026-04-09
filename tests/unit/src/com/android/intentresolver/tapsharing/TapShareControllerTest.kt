/*
 * Copyright (C) 2025 The Android Open Source Project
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

package com.android.intentresolver.tapsharing

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.UserHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.intentresolver.data.model.ChooserRequest
import com.android.intentresolver.data.repository.ActivityModelRepository
import com.android.intentresolver.data.repository.ChooserRequestRepository
import com.android.intentresolver.data.repository.FakeUserRepository
import com.android.intentresolver.domain.interactor.UserInteractor
import com.android.intentresolver.shared.model.ActivityModel
import com.android.intentresolver.shared.model.User
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.argThat
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class TapShareControllerTest {

    private val mockPackageManager = mock<PackageManager>()
    private val mockContext = mock<Context>()
    private val mockConnector = mock<TapEventServiceConnector>()

    private val subjectScope = TestScope(StandardTestDispatcher())

    private val tapShareFulfillmentActivity =
        ComponentName("com.example", "com.example.FulfillmentActivity")
    private val tapEventServiceComponent =
        ComponentName("com.example", "com.example.TapEventService")
    private val targetIntent =
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "Hello")
        }
    private val launchedFromPackage = "com.example.app"
    private val referrer = Uri.parse("android-app://$launchedFromPackage")
    private val testRequest =
        ChooserRequest(
            targetIntent = targetIntent,
            refinementIntentSender = null,
            launchedFromPackage = launchedFromPackage,
        )
    private val activityModelRepository =
        ActivityModelRepository().apply {
            initialize {
                ActivityModel(
                    intent = Intent(Intent.ACTION_CHOOSER),
                    launchedFromUid = 0,
                    launchedFromPackage = launchedFromPackage,
                    referrer = referrer,
                    isTaskRoot = false,
                )
            }
        }
    private val chooserRequestRepository = ChooserRequestRepository(testRequest, emptyList())

    private val testUser = UserHandle.of(0)
    private val userInteractor =
        UserInteractor(
            FakeUserRepository(listOf(User(testUser.identifier, User.Role.PERSONAL))),
            testUser,
        )
    private val resolveInfo =
        ResolveInfo().apply {
            activityInfo =
                ActivityInfo().apply {
                    applicationInfo =
                        ApplicationInfo().apply {
                            packageName = tapShareFulfillmentActivity.packageName
                        }
                    packageName = tapShareFulfillmentActivity.packageName
                    name = tapShareFulfillmentActivity.className
                }
        }
    private val serviceInfo =
        ServiceInfo().apply {
            enabled = true
            applicationInfo = ApplicationInfo()
        }

    private val testSubject =
        TapShareController(
            mockContext,
            subjectScope,
            tapShareFulfillmentActivity,
            tapEventServiceComponent,
            mockConnector,
            activityModelRepository,
            chooserRequestRepository,
            userInteractor,
        )

    @Before
    fun setup() {
        whenever(mockContext.createPackageContextAsUser(any(), eq(0), eq(testUser))) doReturn
            mockContext
        whenever(mockContext.packageName) doReturn tapShareFulfillmentActivity.packageName
        whenever(mockContext.packageManager) doReturn mockPackageManager
        whenever(
            mockPackageManager.getServiceInfo(
                eq(tapEventServiceComponent),
                any<PackageManager.ComponentInfoFlags>(),
            )
        ) doReturn serviceInfo
    }

    @Test
    fun setup_componentNotEnabled_doesNothing() = runTest {
        // Arrange
        whenever(mockPackageManager.getComponentEnabledSetting(tapEventServiceComponent))
            .doReturn(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
        serviceInfo.enabled = false

        // Act
        subjectScope.testScheduler.runCurrent()

        // Assert
        verify(mockConnector, never()).awaitNearbyDeviceSelection(any(), any())
    }

    @Test
    fun setup_componentExplicitlyEnabled_awaitsDeviceSelection() = runTest {
        // Arrange
        whenever(mockPackageManager.getComponentEnabledSetting(tapEventServiceComponent))
            .doReturn(PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
        whenever(mockConnector.awaitNearbyDeviceSelection(any(), any())) doReturn Unit
        whenever(
            mockPackageManager.resolveActivity(
                argThat { intent ->
                    intent != null && intent.component == tapShareFulfillmentActivity
                },
                eq(0),
            )
        ) doReturn resolveInfo

        // Act
        subjectScope.testScheduler.runCurrent()

        // Assert
        verify(mockConnector).awaitNearbyDeviceSelection(eq(referrer), eq(mockContext))
    }

    @Test
    fun setup_componentExplicitlyDisabled_doesNothing() = runTest {
        // Arrange
        whenever(mockPackageManager.getComponentEnabledSetting(tapEventServiceComponent))
            .doReturn(PackageManager.COMPONENT_ENABLED_STATE_DISABLED)

        // Act
        subjectScope.testScheduler.runCurrent()

        // Assert
        verify(mockConnector, never()).awaitNearbyDeviceSelection(any(), any())
    }

    @Test
    fun setup_getServiceInfoFails_doesNothing() = runTest {
        // Arrange
        whenever(
            mockPackageManager.getServiceInfo(
                eq(tapEventServiceComponent),
                any<PackageManager.ComponentInfoFlags>(),
            )
        ) doThrow PackageManager.NameNotFoundException()

        // Act
        subjectScope.testScheduler.runCurrent()

        // Assert
        verify(mockConnector, never()).awaitNearbyDeviceSelection(any(), any())
    }

    @Test
    fun setup_fulfillmentActivityNotResolved_doesNothing() = runTest {
        // Arrange
        whenever(
            mockPackageManager.resolveActivity(
                argThat { intent ->
                    intent != null &&
                        intent.component == tapShareFulfillmentActivity &&
                        !intent.hasCategory(Intent.CATEGORY_DEFAULT)
                },
                any<Int>(),
            )
        ) doReturn null
        val tapShareResults = mutableListOf<TapShareSelectionResult>()

        // Act
        val job = launch { testSubject.nearbyDeviceSelection.toList(tapShareResults) }
        subjectScope.testScheduler.runCurrent()
        testScheduler.runCurrent()
        job.cancel()

        // Assert
        val intentCaptor = argumentCaptor<Intent>()
        verify(mockPackageManager).resolveActivity(intentCaptor.capture(), eq(0))
        val capturedIntent = intentCaptor.firstValue
        assertThat(capturedIntent.component).isEqualTo(tapShareFulfillmentActivity)
        assertThat(capturedIntent.hasCategory(Intent.CATEGORY_DEFAULT)).isFalse()

        verify(mockConnector, never()).awaitNearbyDeviceSelection(any(), any())
        assertThat(tapShareResults).isEmpty()
    }

    @Test
    fun setup_createContextFails_doesNothing() = runTest {
        // Arrange
        doThrow(PackageManager.NameNotFoundException())
            .whenever(mockContext)
            .createPackageContextAsUser(any(), eq(0), eq(testUser))

        // Act
        subjectScope.testScheduler.runCurrent()

        // Assert
        verify(mockConnector, never()).awaitNearbyDeviceSelection(any(), any())
    }

    @Test
    fun setup_fulfillmentActivityResolved_awaitsDeviceSelection() = runTest {
        // Arrange
        whenever(mockConnector.awaitNearbyDeviceSelection(any(), any())) doReturn Unit
        whenever(
            mockPackageManager.resolveActivity(
                argThat { intent ->
                    intent != null && intent.component == tapShareFulfillmentActivity
                },
                eq(0),
            )
        ) doReturn resolveInfo

        // Act
        subjectScope.testScheduler.runCurrent()

        // Assert
        verify(mockConnector).awaitNearbyDeviceSelection(eq(referrer), eq(mockContext))
    }

    @Test
    fun setup_onNearbyDeviceSelected_finalIntentResolved_callbacks() = runTest {
        // Arrange
        whenever(mockConnector.awaitNearbyDeviceSelection(any(), any())) doReturn Unit
        whenever(
            mockPackageManager.resolveActivity(
                argThat { intent ->
                    intent != null && intent.component == tapShareFulfillmentActivity
                },
                any<Int>(),
            )
        ) doReturn resolveInfo
        val tapShareResults = mutableListOf<TapShareSelectionResult>()

        // Act
        val job = launch { testSubject.nearbyDeviceSelection.toList(tapShareResults) }
        subjectScope.testScheduler.runCurrent()
        testScheduler.runCurrent()
        job.cancel()

        // Assert
        assertThat(tapShareResults).hasSize(1)
        val tapShareResult = tapShareResults[0]
        assertThat(tapShareResult.resolveInfo).isEqualTo(resolveInfo)
        assertThat(tapShareResult.targetIntent.component).isEqualTo(tapShareFulfillmentActivity)
        assertThat(tapShareResult.targetIntent.action).isEqualTo(Intent.ACTION_SEND)
        assertThat(tapShareResult.targetIntent.type).isEqualTo("text/plain")
        assertThat(tapShareResult.targetIntent.getStringExtra(Intent.EXTRA_TEXT)).isEqualTo("Hello")
    }
}
