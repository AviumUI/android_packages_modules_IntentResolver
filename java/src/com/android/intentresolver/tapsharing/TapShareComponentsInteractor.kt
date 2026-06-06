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
import android.content.Context
import android.content.pm.ComponentInfo
import android.content.pm.PackageManager
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
import android.provider.Settings.Secure.TAP_EVENT_SERVICE_COMPONENT
import android.provider.Settings.Secure.TAP_SHARE_FULFILLMENT_ACTIVITY_COMPONENT
import android.util.Log
import androidx.annotation.OpenForTesting
import com.android.intentresolver.domain.interactor.UserInteractor
import com.android.intentresolver.inject.Background
import com.android.intentresolver.platform.SecureSettings
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.android.scopes.ActivityRetainedScoped
import javax.inject.Inject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// TODO: make it a private API as the other component keys
private const val TAP_SHARE_EDUCATION_ACTIVITY_COMPONENT = "tap_share_education_activity_component"

/** Resolves and caches the TapShare components once, lazily. */
@OpenForTesting
@ActivityRetainedScoped
open class TapShareComponentsInteractor
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
    @param:ActivityRetainedScoped private val scope: CoroutineScope,
    @param:Background private val bgDispatcher: CoroutineDispatcher,
    private val settings: SecureSettings,
    private val userInteractor: UserInteractor,
) {
    private val eventServiceDeferred = CompletableDeferred<ComponentName?>()
    private val fulfillmentActivityDeferred = CompletableDeferred<ComponentName?>()
    private val educationActivityDeferred = CompletableDeferred<ComponentName?>()

    private val eventServiceMutex = Mutex()
    private val fulfillmentActivityMutex = Mutex()
    private val educationActivityMutex = Mutex()

    @OpenForTesting
    open suspend fun getEventService(): ComponentName? {
        readAndValidateComponentName(
            eventServiceDeferred,
            eventServiceMutex,
            TAP_EVENT_SERVICE_COMPONENT,
            ::validateService,
        )
        return eventServiceDeferred.await()
    }

    @OpenForTesting
    open suspend fun getFulfillmentActivity(): ComponentName? {
        readAndValidateComponentName(
            fulfillmentActivityDeferred,
            fulfillmentActivityMutex,
            TAP_SHARE_FULFILLMENT_ACTIVITY_COMPONENT,
            ::validateActivity,
        )
        return fulfillmentActivityDeferred.await()
    }

    @OpenForTesting
    open suspend fun getEducationActivity(): ComponentName? {
        readAndValidateComponentName(
            educationActivityDeferred,
            educationActivityMutex,
            TAP_SHARE_EDUCATION_ACTIVITY_COMPONENT,
            ::validateActivity,
        )
        return educationActivityDeferred.await()
    }

    private fun readAndValidateComponentName(
        deferred: CompletableDeferred<ComponentName?>,
        mutex: Mutex,
        key: String,
        validator: (Context, ComponentName) -> Boolean,
    ) {
        if (!deferred.isCompleted) {
            scope.launch(bgDispatcher) {
                mutex.withLock {
                    if (!deferred.isCompleted) {
                        deferred.complete(readAndValidateComponent(key, validator))
                    }
                }
            }
        }
    }

    private suspend fun readAndValidateComponent(
        key: String,
        validator: (Context, ComponentName) -> Boolean,
    ): ComponentName? =
        settings
            .getStringOrNull(key)
            ?.let { ComponentName.unflattenFromString(it) }
            ?.let { comp ->
                getUserContext()?.let { userContext ->
                    if (validator(userContext, comp)) comp else null
                }
            }

    private fun validateService(context: Context, component: ComponentName): Boolean =
        isComponentEnabled(context, component) {
            context.packageManager.getServiceInfo(
                component,
                PackageManager.ComponentInfoFlags.of(0),
            )
        }

    private fun validateActivity(context: Context, component: ComponentName): Boolean =
        isComponentEnabled(context, component) {
            context.packageManager.getActivityInfo(
                component,
                PackageManager.ComponentInfoFlags.of(0),
            )
        }

    private inline fun isComponentEnabled(
        context: Context,
        component: ComponentName,
        componentInfoProvider: () -> ComponentInfo,
    ): Boolean =
        runCatching {
                when (context.packageManager.getComponentEnabledSetting(component)) {
                    COMPONENT_ENABLED_STATE_ENABLED -> true
                    COMPONENT_ENABLED_STATE_DISABLED -> false
                    COMPONENT_ENABLED_STATE_DEFAULT ->
                        // If the state is DEFAULT, fall back to the manifest value.
                        componentInfoProvider().isEnabled
                    else -> false
                }
            }
            .onFailure { Log.e(TAG, "Failed to get component info for $component", it) }
            .getOrDefault(false)

    private suspend fun getUserContext(): Context? {
        val currentUser = userInteractor.launchedAsProfile.first().primary.handle
        return runCatching {
                context.createPackageContextAsUser(context.packageName, 0, currentUser)
            }
            .onFailure { Log.e(TAG, "Failed to create user context", it) }
            .getOrNull()
    }

    companion object {
        private const val TAG = "TapShareComponentsRepository"
    }
}
