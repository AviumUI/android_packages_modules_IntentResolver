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
import android.provider.Settings.Secure.TAP_EVENT_SERVICE_COMPONENT
import android.provider.Settings.Secure.TAP_SHARE_FULFILLMENT_ACTIVITY_COMPONENT
import android.service.chooser.Flags.tapToShare
import com.android.intentresolver.data.repository.ActivityModelRepository
import com.android.intentresolver.data.repository.ChooserRequestRepository
import com.android.intentresolver.domain.interactor.UserInteractor
import com.android.intentresolver.inject.Background
import com.android.intentresolver.inject.ViewModelOwned
import com.android.intentresolver.platform.SecureSettings
import dagger.Lazy
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.components.ViewModelComponent
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.android.scopes.ViewModelScoped
import javax.inject.Qualifier
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.plus

/** Dagger qualifier for identifying the tap event service ComponentName. */
@Qualifier
@MustBeDocumented
@Retention(AnnotationRetention.RUNTIME)
annotation class TapEventService

/** Dagger qualifier for identifying the fulfillment activity ComponentName. */
@Qualifier
@MustBeDocumented
@Retention(AnnotationRetention.RUNTIME)
annotation class TapShareFulfillmentActivity

@Module
@InstallIn(ViewModelComponent::class)
object TapShareModule {

    @Provides
    @ViewModelScoped
    @TapEventService
    fun provideTapEventServiceComponent(settings: SecureSettings): ComponentName? =
        settings
            .getStringOrNull(TAP_EVENT_SERVICE_COMPONENT)
            ?.let(ComponentName::unflattenFromString)

    @Provides
    @ViewModelScoped
    @TapShareFulfillmentActivity
    fun provideTapShareFulfillmentActivityComponent(settings: SecureSettings): ComponentName? =
        settings
            .getStringOrNull(TAP_SHARE_FULFILLMENT_ACTIVITY_COMPONENT)
            ?.let(ComponentName::unflattenFromString)

    @Provides
    @ViewModelScoped
    fun provideTapEventServiceConnector(
        @TapEventService tapEventService: ComponentName?
    ): TapEventServiceConnector = TapEventServiceConnector(tapEventService)

    @Provides
    @ViewModelScoped
    fun provideTapShareController(
        @ApplicationContext context: Context,
        @ViewModelOwned scope: CoroutineScope,
        @Background bgDispatcher: CoroutineDispatcher,
        @TapEventService tapEventService: ComponentName?,
        @TapShareFulfillmentActivity tapShareFulfillmentActivity: ComponentName?,
        connector: TapEventServiceConnector,
        activityModelRepository: Lazy<ActivityModelRepository>,
        chooserRequestRepository: Lazy<ChooserRequestRepository>,
        userInteractor: Lazy<UserInteractor>,
    ): ITapShareController =
        if (!tapToShare() || tapEventService == null || tapShareFulfillmentActivity == null) {
            NoOpTapShareController
        } else {
            TapShareController(
                context,
                scope + bgDispatcher,
                tapShareFulfillmentActivity,
                tapEventService,
                connector,
                activityModelRepository.get(),
                chooserRequestRepository.get(),
                userInteractor.get(),
            )
        }
}
