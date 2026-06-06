/*
 * Copyright (C) 2026 The Android Open Source Project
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
import android.platform.test.annotations.EnableFlags
import android.platform.test.flag.junit.SetFlagsRule
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import com.android.intentresolver.Flags.FLAG_TAP_SHARE_NOTIFICATION
import com.android.intentresolver.logging.EventLog
import com.android.intentresolver.tapsharing.TapShareNotificationInteractor.Companion.MAX_SHOWS
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.stub
import org.mockito.kotlin.times
import org.mockito.kotlin.verify

@SmallTest
@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalCoroutinesApi::class)
class TapShareNotificationInteractorTest {
    @get:Rule val flagRule = SetFlagsRule()

    private val mockEventLog = mock<EventLog>()
    private val mockRepository =
        mock<TapShareNotificationRepository>() {
            on { lastDismissedTimestamp } doReturn -1
            on { lastUsedTimestamp } doReturn -1
            on { showsCount } doReturn 0
        }

    private val componentsInteractor =
        mock<TapShareComponentsInteractor> {
            onBlocking { getEventService() } doReturn ComponentName.unflattenFromString("pkg/.Svc")
            onBlocking { getFulfillmentActivity() } doReturn
                ComponentName.unflattenFromString("pkg/.Fulfillment")
            onBlocking { getEducationActivity() } doReturn
                ComponentName.unflattenFromString("pkg/.Education")
        }

    @Test
    @EnableFlags(FLAG_TAP_SHARE_NOTIFICATION)
    fun notificationAvailability_neverDismissed_serviceEnabled_isAvailable() = runTest {
        val testSubject =
            TapShareNotificationInteractor(
                backgroundScope,
                StandardTestDispatcher(testScheduler),
                componentsInteractor,
                mockRepository,
                mockEventLog,
                SavedStateHandle(),
            )
        testScheduler.runCurrent()

        val states = testSubject.isServiceEnabled.take(1).toList()
        assertThat(states).containsExactly(true)
    }

    @Test
    @EnableFlags(FLAG_TAP_SHARE_NOTIFICATION)
    fun notificationAvailability_dismissed_isUnavailable() = runTest {
        mockRepository.stub { on { lastDismissedTimestamp } doReturn 1 }
        val testSubject =
            TapShareNotificationInteractor(
                backgroundScope,
                StandardTestDispatcher(testScheduler),
                componentsInteractor,
                mockRepository,
                mockEventLog,
                SavedStateHandle(),
            )
        testScheduler.runCurrent()

        val states = testSubject.isServiceEnabled.take(1).toList()
        assertThat(states).containsExactly(false)
    }

    @Test
    @EnableFlags(FLAG_TAP_SHARE_NOTIFICATION)
    fun notificationAvailability_tapShared_isUnavailable() = runTest {
        mockRepository.stub { on { lastUsedTimestamp } doReturn 1 }
        val testSubject =
            TapShareNotificationInteractor(
                backgroundScope,
                StandardTestDispatcher(testScheduler),
                componentsInteractor,
                mockRepository,
                mockEventLog,
                SavedStateHandle(),
            )
        testScheduler.runCurrent()

        val states = testSubject.isServiceEnabled.take(1).toList()
        assertThat(states).containsExactly(false)
    }

    @Test
    @EnableFlags(FLAG_TAP_SHARE_NOTIFICATION)
    fun notificationAvailability_showsCountExceeded_isUnavailable() = runTest {
        mockRepository.stub { on { showsCount } doReturn MAX_SHOWS }
        val testSubject =
            TapShareNotificationInteractor(
                backgroundScope,
                StandardTestDispatcher(testScheduler),
                componentsInteractor,
                mockRepository,
                mockEventLog,
                SavedStateHandle(),
            )
        testScheduler.runCurrent()

        val states = testSubject.isServiceEnabled.take(1).toList()
        assertThat(states).containsExactly(false)
    }

    @Test
    @EnableFlags(FLAG_TAP_SHARE_NOTIFICATION)
    fun notificationAvailability_neverDismissed_componentMissing_isUnavailable() = runTest {
        componentsInteractor.stub { onBlocking { getEducationActivity() } doReturn null }
        mockRepository.stub { on { lastDismissedTimestamp } doReturn -1 }
        val testSubject =
            TapShareNotificationInteractor(
                backgroundScope,
                StandardTestDispatcher(testScheduler),
                componentsInteractor,
                mockRepository,
                mockEventLog,
                SavedStateHandle(),
            )
        testScheduler.runCurrent()

        val states = testSubject.isServiceEnabled.take(1).toList()
        assertThat(states).containsExactly(false)
    }

    @Test
    @EnableFlags(FLAG_TAP_SHARE_NOTIFICATION)
    fun onDismissed_logsEvent() = runTest {
        val testSubject =
            TapShareNotificationInteractor(
                backgroundScope,
                StandardTestDispatcher(testScheduler),
                componentsInteractor,
                mockRepository,
                mockEventLog,
                SavedStateHandle(),
            )
        testScheduler.runCurrent()

        testSubject.onDismissed()

        verify(mockEventLog).logTapShareNotificationDismissed()
    }

    @Test
    @EnableFlags(FLAG_TAP_SHARE_NOTIFICATION)
    fun onHowToClicked_doesNotLogEvent() = runTest {
        val testSubject =
            TapShareNotificationInteractor(
                backgroundScope,
                StandardTestDispatcher(testScheduler),
                componentsInteractor,
                mockRepository,
                mockEventLog,
                SavedStateHandle(),
            )
        testScheduler.runCurrent()

        testSubject.onHowToClicked()

        verify(mockEventLog, never()).logTapShareNotificationDismissed()
    }

    @Test
    @EnableFlags(FLAG_TAP_SHARE_NOTIFICATION)
    fun onShown_logsEventOnlyOnce() = runTest {
        val testSubject =
            TapShareNotificationInteractor(
                backgroundScope,
                StandardTestDispatcher(testScheduler),
                componentsInteractor,
                mockRepository,
                mockEventLog,
                SavedStateHandle(),
            )
        testScheduler.runCurrent()

        testSubject.onShown()
        testSubject.onShown()

        verify(mockEventLog, times(1)).logTapShareNotificationShown()
    }

    @Test
    @EnableFlags(FLAG_TAP_SHARE_NOTIFICATION)
    fun onShown_incrementsShowsCountAndUpdatesLastShownTimestamp() = runTest {
        var showsCount = 2
        mockRepository.stub {
            on { this.showsCount } doReturn showsCount
            on { this.showsCount = any() }
                .then {
                    showsCount = it.arguments[0] as Int
                    null
                }
            on { lastShownTimestamp = any() }.then { null }
        }
        val testSubject =
            TapShareNotificationInteractor(
                backgroundScope,
                StandardTestDispatcher(testScheduler),
                componentsInteractor,
                mockRepository,
                mockEventLog,
                SavedStateHandle(),
            )
        testScheduler.runCurrent()

        testSubject.onShown()
        testScheduler.runCurrent()

        verify(mockRepository).showsCount = 3
        verify(mockRepository).lastShownTimestamp = any()
    }
}
