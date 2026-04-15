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
import android.content.Intent
import android.util.Log
import com.android.intentresolver.Flags.tapToShareNotification
import com.android.intentresolver.inject.ActivityOwned
import com.android.intentresolver.tapsharing.TapShareComponentsInteractor
import com.android.intentresolver.tapsharing.TapShareNotificationInteractor
import com.android.intentresolver.util.isTallScreen
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.components.ActivityComponent
import dagger.hilt.android.scopes.ActivityScoped
import javax.inject.Inject
import javax.inject.Qualifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@ActivityScoped
class TapShareNotificationViewModel
@Inject
constructor(
    private val interactor: TapShareNotificationInteractor,
    @ScreenSize isTallScreen: Boolean,
    @param:ActivityOwned private val scope: CoroutineScope,
    private val componentsInteractor: TapShareComponentsInteractor,
) {
    private val _educationActivityIntent = MutableStateFlow<Intent?>(null)
    val educationActivityIntent: Flow<Intent?>
        get() = _educationActivityIntent

    init {
        if (tapToShareNotification() && isTallScreen) {
            scope.launch {
                interactor.isServiceEnabled
                    .map {
                        if (it) {
                            // it is expected tha isServiceEnabled == true implies that the
                            // education component is validated and the value is cached
                            componentsInteractor.getEducationActivity()?.let { componentName ->
                                Intent(Intent.ACTION_SYSTEM_TUTORIAL).apply {
                                    component = componentName
                                }
                            }
                                ?: run {
                                    Log.wtf(
                                        TAG,
                                        "The tap-to-share education component availability" +
                                            " should have been validated at this point",
                                    )
                                    null
                                }
                        } else {
                            null
                        }
                    }
                    .collect(_educationActivityIntent)
            }
        }
    }

    fun onCloseClicked() {
        interactor.onDismissed()
    }

    fun onHowToClicked() {
        interactor.onHowToClicked()
    }

    fun onShown() {
        interactor.onShown()
    }

    companion object {
        const val TAG = "TapShareNotification"
    }
}

@Qualifier @MustBeDocumented @Retention(AnnotationRetention.BINARY) annotation class ScreenSize

@Module
@InstallIn(ActivityComponent::class)
object TapShareNotificationViewModelModule {
    @Provides @ScreenSize fun isTallScreen(activity: Activity): Boolean = activity.isTallScreen
}
