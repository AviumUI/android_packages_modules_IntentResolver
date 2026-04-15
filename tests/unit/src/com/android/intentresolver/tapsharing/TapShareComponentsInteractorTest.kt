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
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
import android.content.pm.ServiceInfo
import android.os.UserHandle
import android.provider.Settings
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.intentresolver.data.repository.FakeUserRepository
import com.android.intentresolver.domain.interactor.UserInteractor
import com.android.intentresolver.platform.SecureSettings
import com.android.intentresolver.shared.model.User
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.stub
import org.mockito.kotlin.verify

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class TapShareComponentsInteractorTest {

    private val eventServiceComponent = ComponentName("com.example", "com.example.TapEventService")
    private val fulfillmentActivityComponent =
        ComponentName("com.example", "com.example.FulfillmentActivity")

    private val mockSettings =
        mock<SecureSettings> {
            on { getStringOrNull(Settings.Secure.TAP_EVENT_SERVICE_COMPONENT) } doReturn
                eventServiceComponent.flattenToString()
            on {
                getStringOrNull(Settings.Secure.TAP_SHARE_FULFILLMENT_ACTIVITY_COMPONENT)
            } doReturn fulfillmentActivityComponent.flattenToString()
        }
    private val mockPackageManager =
        mock<PackageManager> {
            on { getComponentEnabledSetting(any()) } doReturn COMPONENT_ENABLED_STATE_DEFAULT
        }
    private val mockUserContext =
        mock<Context> { on { packageManager } doReturn mockPackageManager }

    private val testUser = UserHandle.of(0)
    private val userInteractor =
        UserInteractor(
            FakeUserRepository(listOf(User(testUser.identifier, User.Role.PERSONAL))),
            testUser,
        )
    private val mockContext =
        mock<Context>() {
            on { packageName } doReturn "com.android.intentresolver"
            on { createPackageContextAsUser(any(), eq(0), eq(testUser)) } doReturn mockUserContext
        }

    val testDispatcher = StandardTestDispatcher()
    private val testScope = TestScope(testDispatcher)
    private val appInfo = ApplicationInfo().apply { enabled = true }

    private val testSubject =
        TapShareComponentsInteractor(
            mockContext,
            testScope,
            testDispatcher,
            mockSettings,
            userInteractor,
        )

    @Test
    fun getEventService_isLazy_doesNotReadSettingsOnCreation() =
        testScope.runTest {
            testScope.testScheduler.runCurrent()
            verify(mockSettings) { 0 * { getStringOrNull(any()) } }
        }

    @Test
    fun getEventService_success_returnsComponent() =
        testScope.runTest {
            mockPackageManager.stub {
                on {
                    getServiceInfo(
                        eq(eventServiceComponent),
                        any<PackageManager.ComponentInfoFlags>(),
                    )
                } doReturn
                    ServiceInfo().apply {
                        enabled = true
                        applicationInfo = appInfo
                    }
            }

            val result = testSubject.getEventService()

            assertThat(result).isEqualTo(eventServiceComponent)
        }

    @Test
    fun getFulfillmentActivity_success_returnsComponent() =
        testScope.runTest {
            mockPackageManager.stub {
                on {
                    getActivityInfo(
                        eq(fulfillmentActivityComponent),
                        any<PackageManager.ComponentInfoFlags>(),
                    )
                } doReturn
                    ActivityInfo().apply {
                        enabled = true
                        applicationInfo = appInfo
                    }
            }

            val result = testSubject.getFulfillmentActivity()

            assertThat(result).isEqualTo(fulfillmentActivityComponent)
        }

    @Test
    fun getEventService_missingSettings_returnsNull() =
        testScope.runTest {
            mockSettings.stub { on { getStringOrNull(any()) } doReturn null }

            val result = testSubject.getEventService()

            assertThat(result).isNull()
        }

    @Test
    fun getEventService_getServiceInfoThrows_returnsNull() =
        testScope.runTest {
            mockPackageManager.stub {
                on {
                    getServiceInfo(
                        eq(eventServiceComponent),
                        any<PackageManager.ComponentInfoFlags>(),
                    )
                } doThrow PackageManager.NameNotFoundException()
            }

            val result = testSubject.getEventService()

            assertThat(result).isNull()
        }

    @Test
    fun getFulfillmentActivity_getActivityInfoThrows_returnsNull() =
        testScope.runTest {
            mockPackageManager.stub {
                on {
                    getActivityInfo(
                        eq(fulfillmentActivityComponent),
                        any<PackageManager.ComponentInfoFlags>(),
                    )
                } doThrow PackageManager.NameNotFoundException()
            }

            val result = testSubject.getFulfillmentActivity()

            assertThat(result).isNull()
        }

    @Test
    fun getEventService_cachesResult_readsOnce() = runTest {
        mockPackageManager.stub {
            on {
                getServiceInfo(eq(eventServiceComponent), any<PackageManager.ComponentInfoFlags>())
            } doReturn
                ServiceInfo().apply {
                    enabled = true
                    applicationInfo = appInfo
                }
        }

        val result1 = async { testSubject.getEventService() }
        val result2 = async { testSubject.getEventService() }
        testScheduler.runCurrent()
        testScope.testScheduler.runCurrent()

        assertThat(result1.await()).isEqualTo(result2.await())
        verify(mockSettings) {
            1 * { getStringOrNull(Settings.Secure.TAP_EVENT_SERVICE_COMPONENT) }
        }
    }
}
