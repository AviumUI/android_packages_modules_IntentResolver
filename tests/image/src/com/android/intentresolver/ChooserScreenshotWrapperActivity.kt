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

package com.android.intentresolver

import android.app.prediction.AppPredictor
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.UserHandle
import com.android.intentresolver.shortcuts.ShortcutLoader
import com.android.intentresolver.widget.ResolverDrawerLayout
import java.util.function.Consumer

/**
 * Wrapper around [ChooserActivity] used for screenshot tests. Receives test overrides via a
 * [android.os.Binder] extra in the launch Intent.
 */
class ChooserScreenshotWrapperActivity : ChooserActivity() {

    private val overrides: ChooserTestOverrides by lazy {
        intent.getTestOverrides() ?: ChooserTestOverrides()
    }

    private var usageStatsManager: UsageStatsManager? = null

    val resolverDrawerLayout: ResolverDrawerLayout?
        get() = mResolverDrawerLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mResolverDrawerLayout?.let { drawerLayout ->
            overrides.onDrawerLayoutReady?.invoke(drawerLayout)
        }
    }

    override fun createChooserListAdapter(
        context: Context,
        payloadIntents: List<Intent>,
        initialIntents: Array<Intent>?,
        resolverListController: ResolverListController,
        userHandle: UserHandle,
        targetIntent: Intent,
        referrerFillInIntent: Intent,
        maxTargetsPerRow: Int,
    ): ChooserListAdapter {
        return ChooserListAdapter(
            context,
            payloadIntents,
            initialIntents,
            resolverListController,
            userHandle,
            targetIntent,
            referrerFillInIntent,
            this,
            mPackageManager,
            eventLog,
            maxTargetsPerRow,
            userHandle,
            mTargetDataLoader,
        )
    }

    override fun createListController(userHandle: UserHandle): ChooserListController {
        return overrides.listControllers[userHandle] ?: super.createListController(userHandle)
    }

    override fun createContextAsUser(user: UserHandle, flags: Int): Context {
        // Return this context as a work profile doesn't really exist in these tests
        return this
    }

    override fun createShortcutLoader(
        context: Context,
        appPredictor: AppPredictor?,
        userHandle: UserHandle,
        targetIntentFilter: IntentFilter?,
        callback: Consumer<ShortcutLoader.Result>,
    ): ShortcutLoader {
        val loader = overrides.shortcutLoaderFactory?.invoke(userHandle, callback)
        if (loader != null) {
            return loader
        }
        return super.createShortcutLoader(
            context,
            appPredictor,
            userHandle,
            targetIntentFilter,
            callback,
        )
    }
}
