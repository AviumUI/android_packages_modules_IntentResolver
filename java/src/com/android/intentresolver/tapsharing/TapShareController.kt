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
import android.content.pm.PackageManager
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
import android.content.pm.ResolveInfo
import android.os.Looper
import android.os.UserHandle
import android.util.Log
import androidx.annotation.WorkerThread
import com.android.intentresolver.data.repository.ActivityModelRepository
import com.android.intentresolver.data.repository.ChooserRequestRepository
import com.android.intentresolver.domain.interactor.UserInteractor
import com.android.intentresolver.inject.ActivityOwned
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch

data class TapShareSelectionResult(val resolveInfo: ResolveInfo, val targetIntent: Intent)

/** Controller for tap-to-share logic. */
interface ITapShareController {
    val nearbyDeviceSelection: Flow<TapShareSelectionResult>
}

/** A no-op implementation of [ITapShareController] for when the feature is disabled. */
object NoOpTapShareController : ITapShareController {
    override val nearbyDeviceSelection: Flow<TapShareSelectionResult>
        get() = flow {}
}

/** Implementation of the tap-to-share controller logic, extracted from ChooserActivity. */
class TapShareController(
    private val context: Context,
    @param:ActivityOwned private val scope: CoroutineScope,
    @param:TapShareFulfillmentActivity private val tapShareFulfillmentActivity: ComponentName,
    @param:TapEventService private val tapEventServiceComponent: ComponentName,
    private val connector: TapEventServiceConnector,
    private val activityModelRepository: ActivityModelRepository,
    private val chooserRequestRepository: ChooserRequestRepository,
    private val userInteractor: UserInteractor,
) : ITapShareController {
    private val _nearbyDeviceSelection = MutableStateFlow<TapShareSelectionResult?>(null)

    override val nearbyDeviceSelection: Flow<TapShareSelectionResult>
        get() = _nearbyDeviceSelection.filterNotNull()

    init {
        scope.launch {
            assertOnBackgroundThread()
            val userContext = getValidatedUserContext() ?: return@launch

            connector.awaitNearbyDeviceSelection(
                activityModelRepository.value.referrer,
                userContext,
            )
            onNearbyDeviceSelected(userContext.packageManager)
        }
    }

    private suspend fun getValidatedUserContext(): Context? {
        // Tap share fulfillment activity intentionally omits the DEFAULT category in its
        // intent-filter. To check if it supports the current share intent, we must use a
        // "probe" intent that is identical to the original, but without the DEFAULT category.
        val probeIntent =
            Intent(chooserRequestRepository.chooserRequest.value.targetIntent).apply {
                component = tapShareFulfillmentActivity
                removeCategory(Intent.CATEGORY_DEFAULT)
            }
        val currentUser = userInteractor.launchedAsProfile.first().primary.handle
        val context = createUserContext(currentUser) ?: return null

        if (!isComponentEnabled(context.packageManager)) {
            Log.d(TAG, "Tap share component not enabled, skipping.")
            return null
        }

        return context.takeIf { it.packageManager.resolveActivity(probeIntent, 0) != null }
    }

    @WorkerThread
    private fun onNearbyDeviceSelected(packageManager: PackageManager) {
        // Prepare the final send intent based on the original request.
        // TODO: the target intent we used to build the `probeIntent` in `getValidateUserContext
        //  might be different from the current targetIntent (it has been updated). Fix it.
        val sendIntent = Intent(chooserRequestRepository.chooserRequest.value.targetIntent)
        sendIntent.component = tapShareFulfillmentActivity

        val ri = packageManager.resolveActivity(sendIntent, /* flags= */ 0) ?: return

        _nearbyDeviceSelection.tryEmit(TapShareSelectionResult(ri, sendIntent))
    }

    private fun createUserContext(currentUser: UserHandle): Context? =
        runCatching { context.createPackageContextAsUser(context.packageName, 0, currentUser) }
            .onFailure { Log.e(TAG, "Failed to create user context", it) }
            .getOrNull()

    private fun isComponentEnabled(packageManager: PackageManager): Boolean =
        runCatching {
                when (packageManager.getComponentEnabledSetting(tapEventServiceComponent)) {
                    COMPONENT_ENABLED_STATE_ENABLED -> true
                    COMPONENT_ENABLED_STATE_DISABLED -> false
                    COMPONENT_ENABLED_STATE_DEFAULT ->
                        // If the state is DEFAULT, fall back to the manifest value.
                        packageManager
                            .getServiceInfo(
                                tapEventServiceComponent,
                                PackageManager.ComponentInfoFlags.of(0L),
                            )
                            .isEnabled
                    else -> false
                }
            }
            .onFailure { Log.e(TAG, "isComponentEnabled failed", it) }
            .getOrDefault(false)

    companion object {
        private const val TAG = "TapShareController"

        private fun assertOnBackgroundThread() {
            if (Looper.getMainLooper() == Looper.myLooper()) {
                Log.wtf(TAG, "A background thread is expected")
            }
        }
    }
}
