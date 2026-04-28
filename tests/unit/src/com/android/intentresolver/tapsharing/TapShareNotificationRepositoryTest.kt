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

package com.android.intentresolver.tapsharing

import android.content.Context
import android.content.SharedPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import com.android.intentresolver.tapsharing.TapShareNotificationRepository.Companion.LAST_DISMISSED_TIMESTAMP_KEY
import com.android.intentresolver.tapsharing.TapShareNotificationRepository.Companion.LAST_SHOWN_TIMESTAMP_KEY
import com.android.intentresolver.tapsharing.TapShareNotificationRepository.Companion.PREFERENCE_NAME
import com.android.intentresolver.tapsharing.TapShareNotificationRepository.Companion.SHOWS_COUNT_KEY
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.stub
import org.mockito.kotlin.verify

@SmallTest
@RunWith(AndroidJUnit4::class)
class TapShareNotificationRepositoryTest {

    private val mockEditor: SharedPreferences.Editor = mock()
    private val mockPrefs: SharedPreferences = mock { on { edit() } doReturn mockEditor }
    private val mockContext: Context = mock {
        on { getSharedPreferences(PREFERENCE_NAME, Context.MODE_PRIVATE) } doReturn mockPrefs
    }
    private val testSubject = TapShareNotificationRepository(mockContext)

    @Before
    fun setUp() {
        mockEditor.stub {
            on { putLong(eq(LAST_DISMISSED_TIMESTAMP_KEY), any()) } doReturn mockEditor
            on { putInt(eq(SHOWS_COUNT_KEY), any()) } doReturn mockEditor
            on { putLong(eq(LAST_SHOWN_TIMESTAMP_KEY), any()) } doReturn mockEditor
        }
    }

    @Test
    fun saveLastDismissalTime_savesTime() {
        val dismissalTime = 12345L
        testSubject.lastDismissedTimestamp = dismissalTime

        verify(mockEditor) { 1 * { putLong(LAST_DISMISSED_TIMESTAMP_KEY, dismissalTime) } }
        verify(mockEditor).apply()
    }

    @Test
    fun getLastDismissalTime_returnsSavedTime() {
        val dismissalTime = 23456L
        mockPrefs.stub {
            on { getLong(eq(LAST_DISMISSED_TIMESTAMP_KEY), any()) } doReturn dismissalTime
        }

        assertThat(testSubject.lastDismissedTimestamp).isEqualTo(dismissalTime)
    }

    @Test
    fun saveLastShownTime_savesTime() {
        val shownTime = 12345L
        testSubject.lastShownTimestamp = shownTime

        verify(mockEditor) { 1 * { putLong(LAST_SHOWN_TIMESTAMP_KEY, shownTime) } }
        verify(mockEditor).apply()
    }

    @Test
    fun getLastShownTime_returnsSavedTime() {
        val shownTime = 23456L
        mockPrefs.stub { on { getLong(eq(LAST_SHOWN_TIMESTAMP_KEY), any()) } doReturn shownTime }

        assertThat(testSubject.lastShownTimestamp).isEqualTo(shownTime)
    }

    @Test
    fun saveShowsCount_savesCount() {
        val showsCount = 4
        testSubject.showsCount = showsCount

        verify(mockEditor) { 1 * { putInt(SHOWS_COUNT_KEY, showsCount) } }
        verify(mockEditor).apply()
    }

    @Test
    fun getShowsCount_returnsSavedCount() {
        val showsCount = 3
        mockPrefs.stub { on { getInt(eq(SHOWS_COUNT_KEY), any()) } doReturn showsCount }

        assertThat(testSubject.showsCount).isEqualTo(showsCount)
    }
}
