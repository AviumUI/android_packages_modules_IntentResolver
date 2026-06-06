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
import androidx.annotation.OpenForTesting
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import jakarta.inject.Inject

@OpenForTesting
open class TapShareNotificationRepository
@Inject
constructor(@param:ApplicationContext private val context: Context) {
    private val preferences: SharedPreferences
        get() = context.getSharedPreferences(PREFERENCE_NAME, Context.MODE_PRIVATE)

    @get:OpenForTesting
    @set:OpenForTesting
    open var lastDismissedTimestamp: Long
        get() {
            return preferences.getLong(LAST_DISMISSED_TIMESTAMP_KEY, -1)
        }
        set(value) {
            preferences.edit { putLong(LAST_DISMISSED_TIMESTAMP_KEY, value) }
        }

    @get:OpenForTesting
    @set:OpenForTesting
    open var lastUsedTimestamp: Long
        get() {
            return preferences.getLong(LAST_USED_TIMESTAMP_KEY, -1)
        }
        set(value) {
            preferences.edit { putLong(LAST_USED_TIMESTAMP_KEY, value) }
        }

    @get:OpenForTesting
    @set:OpenForTesting
    open var lastShownTimestamp: Long
        get() {
            return preferences.getLong(LAST_SHOWN_TIMESTAMP_KEY, -1)
        }
        set(value) {
            preferences.edit { putLong(LAST_SHOWN_TIMESTAMP_KEY, value) }
        }

    @get:OpenForTesting
    @set:OpenForTesting
    open var showsCount: Int
        get() {
            return preferences.getInt(SHOWS_COUNT_KEY, 0)
        }
        set(value) {
            preferences.edit { putInt(SHOWS_COUNT_KEY, value) }
        }

    companion object {
        const val PREFERENCE_NAME = "tap_to_share"
        const val LAST_DISMISSED_TIMESTAMP_KEY = "last_dismissed_ts"
        const val LAST_USED_TIMESTAMP_KEY = "last_used_ts"
        const val SHOWS_COUNT_KEY = "shows_count"
        const val LAST_SHOWN_TIMESTAMP_KEY = "last_shown_ts"
    }
}
