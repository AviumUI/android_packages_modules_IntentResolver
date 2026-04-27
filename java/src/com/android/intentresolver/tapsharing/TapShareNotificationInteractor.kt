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

import com.android.intentresolver.Flags.tapShareNotification
import com.android.intentresolver.inject.Background
import com.android.intentresolver.logging.EventLog
import dagger.hilt.android.scopes.ActivityRetainedScoped
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch

@ActivityRetainedScoped
class TapShareNotificationInteractor
@Inject
constructor(
    @param:ActivityRetainedScoped val scope: CoroutineScope,
    @param:Background private val bgDispatcher: CoroutineDispatcher,
    private val componentsInteractor: TapShareComponentsInteractor,
    private val repository: TapShareNotificationRepository,
    private val eventLog: EventLog,
) {
    private val isDismissed = MutableStateFlow(Tribool.Unknown)
    private val isShownLogged = AtomicBoolean(false)

    init {
        if (tapShareNotification()) {
            scope.launch(bgDispatcher) {
                isDismissed.tryEmit(
                    treatDismissed(repository.lastDismissedTimestamp, repository.lastUsedTimestamp)
                        .toTribool()
                )
            }
        } else {
            isDismissed.tryEmit(Tribool.True)
        }
    }

    private val allComponentsAvailable =
        flow { emit(readServiceStatus().toTribool()) }
            // read the value once per launch
            .take(1)
            .flowOn(bgDispatcher)
            .stateIn(scope, SharingStarted.Lazily, Tribool.Unknown)

    @OptIn(ExperimentalCoroutinesApi::class)
    val isServiceEnabled =
        isDismissed
            .filter { it != Tribool.Unknown }
            .flatMapLatest { isDismissed ->
                if (isDismissed == Tribool.True) {
                    flow { emit(false) }
                } else {
                    allComponentsAvailable
                        .filter { it != Tribool.Unknown }
                        .map { it == Tribool.True }
                }
            }

    fun onDismissed() {
        eventLog.logTapShareNotificationDismissed()
        dismiss()
    }

    fun onHowToClicked() {
        eventLog.logTapShareNotificationHowToClicked()
        dismiss()
    }

    fun onShown() {
        if (isShownLogged.compareAndSet(false, true)) {
            eventLog.logTapShareNotificationShown()
        }
    }

    private fun dismiss() {
        isDismissed.tryEmit(Tribool.True)
        scope.launch(bgDispatcher) {
            repository.lastDismissedTimestamp = System.currentTimeMillis()
        }
    }

    private fun treatDismissed(lastDismissed: Long, lastUsed: Long): Boolean =
        lastDismissed >= 0 || lastUsed >= 0

    private suspend fun readServiceStatus(): Boolean {
        // TODO: replace with an actual logic
        return componentsInteractor.getEventService() != null &&
            componentsInteractor.getFulfillmentActivity() != null &&
            componentsInteractor.getEducationActivity() != null
    }

    private enum class Tribool {
        Unknown,
        True,
        False,
    }

    private fun Boolean.toTribool() = if (this) Tribool.True else Tribool.False
}
