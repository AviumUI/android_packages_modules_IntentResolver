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

import android.content.Context
import android.service.chooser.Flags.tapToShare
import com.android.intentresolver.data.repository.ActivityModelRepository
import com.android.intentresolver.data.repository.ChooserRequestRepository
import com.android.intentresolver.domain.interactor.UserInteractor
import com.android.intentresolver.inject.Background
import com.android.intentresolver.inject.ViewModelOwned
import dagger.Lazy
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.components.ViewModelComponent
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.plus

@Module
@InstallIn(ViewModelComponent::class)
object TapShareModule {
    @Provides
    @ViewModelScoped
    fun provideTapShareController(
        @ApplicationContext context: Context,
        @ViewModelOwned scope: CoroutineScope,
        @Background bgDispatcher: CoroutineDispatcher,
        componentsInteractor: Lazy<TapShareComponentsInteractor>,
        connector: Lazy<TapEventServiceConnector>,
        activityModelRepository: Lazy<ActivityModelRepository>,
        chooserRequestRepository: Lazy<ChooserRequestRepository>,
        tapShareNotificationRepo: Lazy<TapShareNotificationRepository>,
        userInteractor: Lazy<UserInteractor>,
    ): ITapShareController =
        if (!tapToShare()) {
            NoOpTapShareController
        } else {
            TapShareController(
                context,
                scope + bgDispatcher,
                componentsInteractor.get(),
                connector.get(),
                activityModelRepository.get(),
                chooserRequestRepository.get(),
                tapShareNotificationRepo.get(),
                userInteractor.get(),
            )
        }
}
