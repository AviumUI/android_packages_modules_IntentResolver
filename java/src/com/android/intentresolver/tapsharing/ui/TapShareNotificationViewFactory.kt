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

package com.android.intentresolver.tapsharing.ui

import android.app.Activity
import android.util.Log
import android.view.View
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.android.intentresolver.tapsharing.ui.TapShareNotificationViewModel.Companion.TAG
import dagger.hilt.android.scopes.ActivityScoped
import javax.inject.Inject

@ActivityScoped
class TapShareNotificationViewFactory
@Inject
constructor(private val activity: Activity, private val viewModel: TapShareNotificationViewModel) {
    fun create(): View =
        ComposeView(activity).apply {
            setContent {
                val educationActivityIntent by
                    viewModel.educationActivityIntent.collectAsStateWithLifecycle(null)
                if (educationActivityIntent != null) {
                    SideEffect { viewModel.onShown() }
                    val currentActivity = LocalActivity.current
                    MaterialTheme(
                        colorScheme =
                            if (isSystemInDarkTheme()) {
                                dynamicDarkColorScheme(LocalContext.current)
                            } else {
                                dynamicLightColorScheme(LocalContext.current)
                            }
                    ) {
                        TapShareNotification(
                            onCloseClick = viewModel::onCloseClicked,
                            onHowToLinkClicked = {
                                if (currentActivity != null) {
                                    runCatching {
                                            currentActivity.startActivity(educationActivityIntent)
                                        }
                                        .onFailure {
                                            Log.e(TAG, "Failed to start education activity", it)
                                        }
                                }
                                viewModel.onHowToClicked()
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
}
