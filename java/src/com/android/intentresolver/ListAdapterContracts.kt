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

package com.android.intentresolver

import android.app.prediction.AppTarget
import android.content.Intent
import android.content.pm.ResolveInfo
import android.content.pm.ShortcutInfo
import android.os.UserHandle
import android.service.chooser.ChooserTarget
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import com.android.intentresolver.chooser.DisplayResolveInfo
import com.android.intentresolver.chooser.TargetInfo
import com.google.common.collect.ImmutableList
import java.util.function.Predicate
import kotlin.collections.List

interface ResolverAppTargetLoaderCallback {
    /** Invoked while the app targets are being loaded. */
    fun onTargetsLoading()

    /** Invoked when the set of targets has been resolved but has not yet been processed. */
    fun onTargetsResolved(
        targetCount: Int,
        unfilteredResolveList: List<ResolvedComponentInfo>?,
        lastChosen: ResolveInfo?,
        otherProfile: DisplayResolveInfo?,
        doPostProcessing: Boolean,
    )

    /** Invoked once the set of targets has been processed. */
    fun onTargetsReady(
        displayList: List<@JvmSuppressWildcards DisplayResolveInfo>,
        unfilteredResolveList: List<ResolvedComponentInfo>?,
        lastChosen: ResolveInfo?,
        otherProfile: DisplayResolveInfo?,
        lastChosenPosition: Int,
        doPostProcessing: Boolean,
    )
}

/**
 * Transient interface to support refactoring of ResolverListAdapter. Captures the existing
 * functionality of resolving application targets.
 */
interface ResolverAppTargetLoader {
    fun getScore(target: DisplayResolveInfo): Float

    fun updateModel(targetInfo: TargetInfo)

    fun updateChooserCounts(packageName: String, action: String, userHandle: UserHandle)

    fun rebuildList(doPostProcessing: Boolean): Boolean

    fun destroy()

    fun setAppTargetPredicate(predicate: Predicate<DisplayResolveInfo>)

    val listController: ResolverListController

    fun setCallback(callback: ResolverAppTargetLoaderCallback)

    fun resetCallback()
}

/** Transient interface to support refactoring of ResolverListAdapter. */
interface ResolverListAdapterContract {
    val filteredItem: DisplayResolveInfo?
    val filteredPosition: Int
    val otherProfile: DisplayResolveInfo?
    val placeholderCount: Int
    val unfilteredResolveList: List<@JvmSuppressWildcards ResolvedComponentInfo>?
    val displayResolveInfoCount: Int
    val unfilteredCount: Int
    val userHandle: UserHandle
    val intents: List<Intent>
    val isTabLoaded: Boolean

    fun getFirstDisplayResolveInfo(): DisplayResolveInfo

    fun getTargetsInCurrentDisplayList(): ImmutableList<DisplayResolveInfo>

    fun hasFilteredItem(): Boolean

    fun postListReadyRunnable(doPostProcessing: Boolean, rebuildCompleted: Boolean)

    fun resolveInfoForPosition(position: Int, filtered: Boolean): ResolveInfo?

    fun targetInfoForPosition(position: Int, filtered: Boolean): TargetInfo?

    fun allResolveInfosHandleAllWebDataUri(): Boolean

    fun getDisplayResolveInfo(index: Int): DisplayResolveInfo

    fun createView(parent: ViewGroup): View

    fun bindView(position: Int, view: View)

    fun onDestroy()

    fun isDestroyed(): Boolean

    fun loadFilteredItemIconTaskAsync(iconView: ImageView)

    fun markTabLoaded()

    fun getAppTargetLoader(): ResolverAppTargetLoader
}

interface ChooserAppTargetLoader : ResolverAppTargetLoader

/** Transient interface to support refactoring of ChooserListAdapter. */
interface ChooserListAdapterContract : ResolverListAdapterContract {
    fun areAppTargetsReady(): Boolean

    fun isInitialAppTargetLoad(): Boolean

    fun setTargetsEnabled(isEnabled: Boolean)

    fun setDirectTargetsEnabled(isEnabled: Boolean)

    fun setAnimateItems(animateItems: Boolean)

    fun updateAlphabeticalList(rebuildComplete: Boolean, onCompleted: Runnable)

    fun getCallerTargetCount(): Int

    fun getSelectableServiceTargetCount(): Int

    fun getServiceTargetCount(): Int

    fun getAlphaTargetCount(): Int

    fun getRankedTargetCount(): Int

    fun getDisplayResolveInfos(): Array<DisplayResolveInfo>

    fun getPositionTargetType(position: Int): Int

    fun getSurfacedTargetInfo(): List<@JvmSuppressWildcards TargetInfo>

    fun addServiceResults(
        origTarget: DisplayResolveInfo?,
        targets: List<@JvmSuppressWildcards ChooserTarget>,
        isShortcutResult: Boolean,
        directShareToShortcutInfos: Map<ChooserTarget, ShortcutInfo>,
        directShareToAppTargets: Map<ChooserTarget, AppTarget>,
    ): Int

    fun copyDirectTargetsFrom(adapter: ChooserListAdapter)

    fun resetDirectTargets()

    fun getBaseScore(target: DisplayResolveInfo?, isShortcutResult: Boolean): Float

    fun completeServiceTargetLoading()

    override fun getAppTargetLoader(): ChooserAppTargetLoader
}
