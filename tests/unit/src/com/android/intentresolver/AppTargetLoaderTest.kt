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

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.UserHandle
import android.os.UserManager
import com.android.intentresolver.ResolverDataProvider.createActivityInfo
import com.android.intentresolver.chooser.DisplayResolveInfo
import com.android.intentresolver.util.concurrent.TestExecutor
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.eq
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.stub
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

private const val PKG_NAME = "org.pkg.app"
private const val PKG_NAME_TWO = "org.pkg.two.app"
private const val PKG_NAME_THREE = "org.pkg.three.app"
private const val CLASS_NAME = "org.pkg.app.TheClass"

class AppTargetLoaderTest {
    private val packageManager = mock<PackageManager>()
    private val userManager = mock<UserManager> { on { isManagedProfile } doReturn false }
    private val context =
        mock<Context> {
            on { getSystemService(Context.USER_SERVICE) } doReturn userManager
            on { packageManager } doReturn this@AppTargetLoaderTest.packageManager
        }
    private val targetIntent = Intent(Intent.ACTION_SEND)
    private val payloadIntents = listOf(targetIntent)
    private val userHandle = UserHandle.of(UserHandle.USER_CURRENT)
    private val backgroundExecutor = TestExecutor()
    private val immediateExecutor = TestExecutor(immediate = true)
    private val resolverListController =
        mock<ResolverListController> {
            on { filterIneligibleActivities(any(), any()) } doReturn null
            on { filterLowPriority(any(), any()) } doReturn null
            on { getReplacementIntent(any(), any()) } doAnswer { it.arguments[1] as Intent }
        }
    private val mockCallback = mock<ResolverAppTargetLoaderCallback>()

    private fun createAppTargetLoader(
        initialIntents: Array<Intent>? = null,
        rList: List<ResolveInfo>? = null,
        fetchLastChosen: Boolean = true,
        callbackExecutor: TestExecutor = immediateExecutor,
    ): AppTargetLoader {
        return AppTargetLoader(
                context,
                payloadIntents,
                initialIntents,
                rList,
                fetchLastChosen,
                resolverListController,
                userHandle,
                targetIntent,
                userHandle,
                backgroundExecutor,
                callbackExecutor,
            )
            .apply { setCallback(mockCallback) }
    }

    @Test
    fun test_oneTargetNoLastChosen() {
        val resolvedTargets = createResolvedComponents(ComponentName(PKG_NAME, CLASS_NAME))
        resolverListController.stub {
            on { getResolversForIntentAsUser(true, payloadIntents, userHandle) } doReturn
                ArrayList(resolvedTargets)
        }
        val testSubject = createAppTargetLoader()
        val doPostProcessing = true

        val isLoaded = testSubject.rebuildList(doPostProcessing)

        assertThat(isLoaded).isTrue()
        verify(mockCallback).onTargetsLoading()
        // no callback for onTargetsResolved as targets there's only one target
        verify(mockCallback) {
            0 * { onTargetsResolved(any(), anyOrNull(), anyOrNull(), anyOrNull(), any()) }
        }
        val displayListCaptor = argumentCaptor<List<DisplayResolveInfo>>()
        verify(mockCallback)
            .onTargetsReady(
                displayListCaptor.capture(),
                eq(resolvedTargets),
                eq(null),
                eq(null),
                eq(-1),
                eq(doPostProcessing),
            )
        assertThat(displayListCaptor.firstValue).hasSize(resolvedTargets.size)
        assertThat(backgroundExecutor.pendingCommandCount).isEqualTo(0)
    }

    @Test
    fun test_oneTargetThatWasLastChosen() {
        val resolvedTargets = createResolvedComponents(ComponentName(PKG_NAME, CLASS_NAME))
        val lastChosen = resolvedTargets[0].getResolveInfoAt(0)
        resolverListController.stub {
            on {
                getResolversForIntentAsUser(eq(true), eq(payloadIntents), eq(userHandle))
            } doReturn ArrayList(resolvedTargets)
            on { getLastChosen() } doReturn lastChosen
        }
        val testSubject = createAppTargetLoader(fetchLastChosen = true)
        val doPostProcessing = true

        val isLoaded = testSubject.rebuildList(doPostProcessing)

        assertThat(isLoaded).isTrue()
        verify(mockCallback).onTargetsLoading()
        // no callback for onTargetsResolved as targets there's only one target
        verify(mockCallback) {
            0 * { onTargetsResolved(any(), anyOrNull(), anyOrNull(), anyOrNull(), any()) }
        }
        val displayListCaptor = argumentCaptor<List<DisplayResolveInfo>>()
        verify(mockCallback)
            .onTargetsReady(
                displayListCaptor.capture(),
                eq(resolvedTargets),
                eq(lastChosen),
                eq(null),
                eq(0),
                eq(doPostProcessing),
            )
        assertThat(displayListCaptor.firstValue).hasSize(1)
        assertThat(backgroundExecutor.pendingCommandCount).isEqualTo(0)
    }

    @Test
    fun test_oneTargetLastChosenNotInTheList() {
        val resolvedTargets = createResolvedComponents(ComponentName(PKG_NAME, CLASS_NAME))
        val lastChosen = createResolveInfo(PKG_NAME_TWO, CLASS_NAME, userHandle)
        resolverListController.stub {
            on {
                getResolversForIntentAsUser(eq(true), eq(payloadIntents), eq(userHandle))
            } doReturn ArrayList(resolvedTargets)
            on { getLastChosen() } doReturn lastChosen
        }
        val testSubject = createAppTargetLoader(fetchLastChosen = true)
        val doPostProcessing = true

        val isLoaded = testSubject.rebuildList(doPostProcessing)

        assertThat(isLoaded).isTrue()
        verify(mockCallback).onTargetsLoading()
        // no callback for onTargetsResolved as targets there's only one target
        verify(mockCallback) {
            0 * { onTargetsResolved(any(), anyOrNull(), anyOrNull(), anyOrNull(), any()) }
        }
        val displayListCaptor = argumentCaptor<List<DisplayResolveInfo>>()
        verify(mockCallback)
            .onTargetsReady(
                displayListCaptor.capture(),
                eq(resolvedTargets),
                eq(lastChosen),
                eq(null),
                eq(-1),
                eq(doPostProcessing),
            )
        assertThat(displayListCaptor.firstValue).hasSize(1)
        assertThat(backgroundExecutor.pendingCommandCount).isEqualTo(0)
    }

    @Test
    fun test_oneTargetThatWasLastChosenFilteringDisabled() {
        val resolvedTargets = createResolvedComponents(ComponentName(PKG_NAME, CLASS_NAME))
        val lastChosen = resolvedTargets[0].getResolveInfoAt(0)
        resolverListController.stub {
            on {
                getResolversForIntentAsUser(eq(true), eq(payloadIntents), eq(userHandle))
            } doReturn ArrayList(resolvedTargets)
            on { getLastChosen() } doReturn lastChosen
        }
        val testSubject = createAppTargetLoader(fetchLastChosen = false)
        val doPostProcessing = true

        val isLoaded = testSubject.rebuildList(doPostProcessing)

        assertThat(isLoaded).isTrue()
        verify(mockCallback).onTargetsLoading()
        // no callback for onTargetsResolved as targets there's only one target
        verify(mockCallback) {
            0 * { onTargetsResolved(any(), anyOrNull(), anyOrNull(), anyOrNull(), any()) }
        }
        val displayListCaptor = argumentCaptor<List<DisplayResolveInfo>>()
        verify(mockCallback)
            .onTargetsReady(
                displayListCaptor.capture(),
                eq(resolvedTargets),
                eq(null), // lastChosen is not fetched
                eq(null),
                eq(-1),
                eq(doPostProcessing),
            )
        assertThat(displayListCaptor.firstValue).hasSize(1)
        assertThat(backgroundExecutor.pendingCommandCount).isEqualTo(0)
    }

    @Test
    fun test_twoTargetsNoLastChosen() {
        testTwoTargets(hasLastChosen = false)
    }

    @Test
    fun test_twoTargetsWithLastChosen() {
        testTwoTargets(hasLastChosen = true)
    }

    private fun testTwoTargets(hasLastChosen: Boolean) {
        val resolvedTargets =
            createResolvedComponents(
                ComponentName(PKG_NAME, CLASS_NAME),
                ComponentName(PKG_NAME_TWO, CLASS_NAME),
            )
        val lastChosen = if (hasLastChosen) resolvedTargets[0].getResolveInfoAt(0) else null
        resolverListController.stub {
            on {
                getResolversForIntentAsUser(eq(true), eq(payloadIntents), eq(userHandle))
            } doReturn ArrayList(resolvedTargets)
            if (hasLastChosen) {
                on { getLastChosen() } doReturn lastChosen
            }
        }
        val testSubject = createAppTargetLoader(fetchLastChosen = true)
        val doPostProcessing = true

        val isLoaded = testSubject.rebuildList(doPostProcessing)

        assertThat(isLoaded).isFalse()
        verify(mockCallback).onTargetsLoading()

        backgroundExecutor.runUntilIdle()

        verify(mockCallback)
            .onTargetsResolved(
                eq(2),
                eq(resolvedTargets),
                eq(lastChosen),
                eq(null),
                eq(doPostProcessing),
            )
        val displayListCaptor = argumentCaptor<List<DisplayResolveInfo>>()
        val expectedLastChosenPos = if (hasLastChosen) 0 else -1
        verify(mockCallback)
            .onTargetsReady(
                displayListCaptor.capture(),
                eq(resolvedTargets),
                eq(lastChosen),
                eq(null),
                eq(expectedLastChosenPos),
                eq(doPostProcessing),
            )
        assertThat(displayListCaptor.firstValue).hasSize(2)
    }

    @Test
    fun test_twoTargetsLastChosenNotInTheList() {
        val resolvedTargets =
            createResolvedComponents(
                ComponentName(PKG_NAME, CLASS_NAME),
                ComponentName(PKG_NAME_TWO, CLASS_NAME),
            )
        val lastChosen = createResolveInfo(PKG_NAME, CLASS_NAME + "2", userHandle)
        resolverListController.stub {
            on {
                getResolversForIntentAsUser(eq(true), eq(payloadIntents), eq(userHandle))
            } doReturn ArrayList(resolvedTargets)
            on { getLastChosen() } doReturn lastChosen
        }
        val testSubject = createAppTargetLoader(fetchLastChosen = true)
        val doPostProcessing = false

        val isLoaded = testSubject.rebuildList(doPostProcessing)

        assertThat(isLoaded).isFalse()
        verify(mockCallback).onTargetsLoading()

        backgroundExecutor.runUntilIdle()

        verify(mockCallback)
            .onTargetsResolved(
                eq(2),
                eq(resolvedTargets),
                eq(lastChosen),
                eq(null),
                eq(doPostProcessing),
            )
        val displayListCaptor = argumentCaptor<List<DisplayResolveInfo>>()
        verify(mockCallback)
            .onTargetsReady(
                displayListCaptor.capture(),
                eq(resolvedTargets),
                eq(lastChosen),
                eq(null),
                eq(-1),
                eq(doPostProcessing),
            )
        assertThat(displayListCaptor.firstValue).hasSize(2)
    }

    @Test
    fun test_twoTargetsWithOtherProfileAndLastChosen() {
        val resolvedTargets =
            createResolvedComponents(
                ComponentName(PKG_NAME, CLASS_NAME),
                ComponentName(PKG_NAME_TWO, CLASS_NAME),
            )
        resolvedTargets[1].getResolveInfoAt(0).targetUserId = 10
        val lastChosen = resolvedTargets[0].getResolveInfoAt(0)
        resolverListController.stub {
            on {
                getResolversForIntentAsUser(eq(true), eq(payloadIntents), eq(userHandle))
            } doReturn ArrayList(resolvedTargets)
            on { getLastChosen() } doReturn lastChosen
        }
        val testSubject = createAppTargetLoader(fetchLastChosen = true)
        val doPostProcessing = true

        val isLoaded = testSubject.rebuildList(doPostProcessing)

        assertThat(isLoaded).isTrue()
        verify(mockCallback).onTargetsLoading()

        backgroundExecutor.runUntilIdle()

        verify(mockCallback) {
            0 * { onTargetsResolved(any(), anyOrNull(), anyOrNull(), any(), any()) }
        }
        val displayListCaptor = argumentCaptor<List<DisplayResolveInfo>>()
        val otherProfileCaptor = argumentCaptor<DisplayResolveInfo>()
        verify(mockCallback)
            .onTargetsReady(
                displayListCaptor.capture(),
                any(), // Unfiltered list varies based on implementation details
                eq(null), // lastChosen is nulled out when otherProfile is present
                otherProfileCaptor.capture(),
                eq(-1),
                eq(doPostProcessing),
            )
        assertThat(displayListCaptor.firstValue).hasSize(1)
        assertThat(displayListCaptor.firstValue[0].resolveInfo.activityInfo.packageName)
            .isEqualTo(PKG_NAME)
        assertThat(otherProfileCaptor.firstValue).isNotNull()
        assertThat(otherProfileCaptor.firstValue.resolveInfo.activityInfo.packageName)
            .isEqualTo(PKG_NAME_TWO)
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun test_resultsSorted_appearInSortedOrder() {
        val resolvedTargets =
            createResolvedComponents(
                ComponentName(PKG_NAME, CLASS_NAME),
                ComponentName(PKG_NAME_TWO, CLASS_NAME),
            )
        resolverListController.stub {
            on { getResolversForIntentAsUser(true, payloadIntents, userHandle) } doReturn
                ArrayList(resolvedTargets)
            on { sort(any()) } doAnswer
                {
                    val components = it.arguments[0] as MutableList<ResolvedComponentInfo>
                    components.reverse()
                    null
                }
        }
        val testSubject = createAppTargetLoader()
        val doPostProcessing = true

        val isLoaded = testSubject.rebuildList(doPostProcessing)
        backgroundExecutor.runUntilIdle()

        assertThat(isLoaded).isFalse()
        verify(mockCallback).onTargetsLoading()
        verify(mockCallback)
            .onTargetsResolved(eq(2), any(), eq(null), eq(null), eq(doPostProcessing))
        val displayListCaptor = argumentCaptor<List<DisplayResolveInfo>>()
        verify(mockCallback)
            .onTargetsReady(
                displayListCaptor.capture(),
                any(),
                eq(null),
                eq(null),
                eq(-1),
                eq(doPostProcessing),
            )
        assertThat(displayListCaptor.firstValue).hasSize(2)
        assertThat(displayListCaptor.firstValue[0].resolveInfo.activityInfo.packageName)
            .isEqualTo(PKG_NAME_TWO)
        assertThat(displayListCaptor.firstValue[1].resolveInfo.activityInfo.packageName)
            .isEqualTo(PKG_NAME)
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun test_ineligibleActivityGetsFilteredOut() {
        val resolvedTargets =
            createResolvedComponents(
                ComponentName(PKG_NAME, CLASS_NAME),
                ComponentName(PKG_NAME_TWO, CLASS_NAME),
            )
        val originalList = ArrayList(resolvedTargets)
        resolverListController.stub {
            on { getResolversForIntentAsUser(true, payloadIntents, userHandle) } doReturn
                ArrayList(resolvedTargets)
            on { filterIneligibleActivities(any(), any()) } doAnswer
                {
                    val components = it.arguments[0] as MutableList<ResolvedComponentInfo>
                    components.removeAt(1)
                    originalList
                }
            on { filterLowPriority(any(), any()) } doReturn null
        }
        val testSubject = createAppTargetLoader()
        val doPostProcessing = true

        val isLoaded = testSubject.rebuildList(doPostProcessing)
        backgroundExecutor.runUntilIdle()

        assertThat(isLoaded).isTrue()
        verify(mockCallback) { 1 * { onTargetsLoading() } }
        verify(mockCallback) {
            0 * { onTargetsResolved(any(), anyOrNull(), anyOrNull(), anyOrNull(), any()) }
        }
        val displayListCaptor = argumentCaptor<List<DisplayResolveInfo>>()
        val unfilteredListCaptor = argumentCaptor<List<ResolvedComponentInfo>>()
        verify(mockCallback)
            .onTargetsReady(
                displayListCaptor.capture(),
                unfilteredListCaptor.capture(),
                eq(null),
                eq(null),
                eq(-1),
                eq(doPostProcessing),
            )
        assertThat(displayListCaptor.firstValue).hasSize(1)
        assertThat(displayListCaptor.firstValue[0].resolveInfo.activityInfo.packageName)
            .isEqualTo(PKG_NAME)
        assertThat(unfilteredListCaptor.firstValue).containsExactlyElementsIn(originalList)
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun test_baseResolveList_excludedFromIneligibleActivityFiltering() {
        val rList = listOf(createResolveInfo(PKG_NAME, CLASS_NAME, userHandle))
        val resolvedTargets =
            createResolvedComponents(
                ComponentName(PKG_NAME, CLASS_NAME),
                ComponentName(PKG_NAME_TWO, CLASS_NAME),
            )
        resolverListController.stub {
            on { filterLowPriority(any(), any()) } doReturn null
            on { addResolveListDedupe(any(), eq(targetIntent), eq(rList)) } doAnswer
                {
                    val result = it.arguments[0] as MutableList<ResolvedComponentInfo>
                    result.addAll(resolvedTargets)
                    null
                }
            on { filterIneligibleActivities(any(), any()) } doAnswer
                {
                    // Should not be called
                    throw IllegalStateException("Should not filter ineligible for baseResolveList")
                }
        }
        val testSubject = createAppTargetLoader(rList = rList)
        val doPostProcessing = true

        val isLoaded = testSubject.rebuildList(doPostProcessing)
        backgroundExecutor.runUntilIdle()

        assertThat(isLoaded).isFalse()
        verify(mockCallback) { 1 * { onTargetsLoading() } }
        verify(mockCallback) {
            1 * { onTargetsResolved(eq(2), any(), eq(null), eq(null), eq(doPostProcessing)) }
        }
        val displayListCaptor = argumentCaptor<List<DisplayResolveInfo>>()
        verify(mockCallback)
            .onTargetsReady(
                displayListCaptor.capture(),
                any(),
                eq(null),
                eq(null),
                eq(-1),
                eq(doPostProcessing),
            )
        assertThat(displayListCaptor.firstValue).hasSize(2)
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun test_lowPriorityComponentFilteredOut_filteredComponentNotPresent() {
        val resolvedTargets =
            createResolvedComponents(
                ComponentName(PKG_NAME, CLASS_NAME),
                ComponentName(PKG_NAME_TWO, CLASS_NAME),
            )
        val originalList = ArrayList(resolvedTargets)
        resolverListController.stub {
            on { filterIneligibleActivities(any(), any()) } doReturn null
            on { getResolversForIntentAsUser(true, payloadIntents, userHandle) } doReturn
                ArrayList(resolvedTargets)
            on { filterLowPriority(any(), any()) } doAnswer
                {
                    val components = it.arguments[0] as MutableList<ResolvedComponentInfo>
                    components.removeAt(1)
                    originalList
                }
        }
        val testSubject = createAppTargetLoader()
        val doPostProcessing = true

        val isLoaded = testSubject.rebuildList(doPostProcessing)
        backgroundExecutor.runUntilIdle()

        assertThat(isLoaded).isTrue()
        verify(mockCallback) { 1 * { onTargetsLoading() } }
        val displayListCaptor = argumentCaptor<List<DisplayResolveInfo>>()
        val unfilteredListCaptor = argumentCaptor<List<ResolvedComponentInfo>>()
        verify(mockCallback)
            .onTargetsReady(
                displayListCaptor.capture(),
                unfilteredListCaptor.capture(),
                eq(null),
                eq(null),
                eq(-1),
                eq(doPostProcessing),
            )
        assertThat(displayListCaptor.firstValue).hasSize(1)
        assertThat(displayListCaptor.firstValue[0].resolveInfo.activityInfo.packageName)
            .isEqualTo(PKG_NAME)
        assertThat(unfilteredListCaptor.firstValue).containsExactlyElementsIn(originalList)
    }

    @Test
    fun test_twoTargetsWithNonOverlappingInitialIntent_threeTargetsInList() {
        val resolvedTargets =
            createResolvedComponents(
                ComponentName(PKG_NAME, CLASS_NAME),
                ComponentName(PKG_NAME_TWO, CLASS_NAME),
            )
        val initialComponent = ComponentName(PKG_NAME_THREE, CLASS_NAME)
        val initialIntents =
            arrayOf(Intent(Intent.ACTION_SEND).apply { component = initialComponent })
        resolverListController.stub {
            on { getResolversForIntentAsUser(true, payloadIntents, userHandle) } doReturn
                ArrayList(resolvedTargets)
        }
        whenever(packageManager.getActivityInfo(eq(initialComponent), eq(0)))
            .thenReturn(createActivityInfo(initialComponent))
        val testSubject = createAppTargetLoader(initialIntents = initialIntents)
        val doPostProcessing = true

        val isLoaded = testSubject.rebuildList(doPostProcessing)
        backgroundExecutor.runUntilIdle()

        assertThat(isLoaded).isFalse()
        verify(mockCallback).onTargetsLoading()
        verify(mockCallback)
            .onTargetsResolved(
                eq(2), // we probably should change the logic to report 3 placeholders here
                any(),
                eq(null),
                eq(null),
                eq(doPostProcessing),
            )
        val displayListCaptor = argumentCaptor<List<DisplayResolveInfo>>()
        verify(mockCallback)
            .onTargetsReady(
                displayListCaptor.capture(),
                any(),
                eq(null),
                eq(null),
                eq(-1),
                eq(doPostProcessing),
            )
        assertThat(displayListCaptor.firstValue).hasSize(3)
        assertThat(displayListCaptor.firstValue[0].targetIntent?.component)
            .isEqualTo(initialComponent)
    }

    @Test
    fun test_twoTargetsWithOverlappingInitialIntent_twoTargetsInList() {
        val resolvedTargets =
            createResolvedComponents(
                ComponentName(PKG_NAME, CLASS_NAME),
                ComponentName(PKG_NAME_TWO, CLASS_NAME),
            )
        val initialComponent = ComponentName(PKG_NAME_TWO, CLASS_NAME)
        val initialIntents =
            arrayOf(Intent(Intent.ACTION_SEND).apply { component = initialComponent })
        resolverListController.stub {
            on { getResolversForIntentAsUser(true, payloadIntents, userHandle) } doReturn
                ArrayList(resolvedTargets)
        }
        whenever(packageManager.getActivityInfo(eq(initialComponent), eq(0)))
            .thenReturn(createActivityInfo(initialComponent))
        val testSubject = createAppTargetLoader(initialIntents = initialIntents)
        val doPostProcessing = true

        val isLoaded = testSubject.rebuildList(doPostProcessing)
        backgroundExecutor.runUntilIdle()

        assertThat(isLoaded).isFalse()
        verify(mockCallback) { 1 * { onTargetsLoading() } }
        verify(mockCallback) {
            1 * { onTargetsResolved(eq(2), any(), eq(null), eq(null), eq(doPostProcessing)) }
        }
        val displayListCaptor = argumentCaptor<List<DisplayResolveInfo>>()
        verify(mockCallback)
            .onTargetsReady(
                displayListCaptor.capture(),
                any(),
                eq(null),
                eq(null),
                eq(-1),
                eq(doPostProcessing),
            )
        assertThat(displayListCaptor.firstValue).hasSize(2)
        assertThat(displayListCaptor.firstValue[0].targetIntent?.component)
            .isEqualTo(initialComponent)
    }

    @Test
    fun testCallbacks_synchronous() {
        val testSubject = createAppTargetLoader()
        val doPostProcessing = false

        testSubject.rebuildList(doPostProcessing)

        inOrder(mockCallback) {
            verify(mockCallback).onTargetsLoading()
            verify(mockCallback)
                .onTargetsReady(any(), any(), eq(null), eq(null), eq(-1), eq(doPostProcessing))
            verify(mockCallback, never()).onTargetsResolved(any(), any(), any(), any(), any())
        }
    }

    @Test
    fun testCallbacks_stages() {
        val resolvedTargets =
            createResolvedComponents(
                ComponentName(PKG_NAME, CLASS_NAME),
                ComponentName(PKG_NAME_TWO, CLASS_NAME),
            )
        resolverListController.stub {
            on { getResolversForIntentAsUser(any(), any(), any()) } doReturn
                ArrayList(resolvedTargets)
        }
        val testSubject = createAppTargetLoader()
        val doPostProcessing = false

        testSubject.rebuildList(doPostProcessing)
        backgroundExecutor.runUntilIdle()

        inOrder(mockCallback) {
            verify(mockCallback).onTargetsLoading()
            verify(mockCallback)
                .onTargetsResolved(eq(2), any(), eq(null), eq(null), eq(doPostProcessing))
            verify(mockCallback)
                .onTargetsReady(any(), any(), eq(null), eq(null), eq(-1), eq(doPostProcessing))
        }
    }

    @Test
    fun testCallbacks_skippedIfStillQueuedOnDestroy() {
        val queuedCallbacksExecutor = TestExecutor()
        val resolvedTargets =
            createResolvedComponents(
                ComponentName(PKG_NAME, CLASS_NAME),
                ComponentName(PKG_NAME_TWO, CLASS_NAME),
            )
        resolverListController.stub {
            on { getResolversForIntentAsUser(any(), any(), any()) } doReturn
                ArrayList(resolvedTargets)
        }
        val testSubject = createAppTargetLoader(callbackExecutor = queuedCallbacksExecutor)
        val doPostProcessing = false

        testSubject.rebuildList(doPostProcessing)
        backgroundExecutor.runUntilIdle()
        testSubject.destroy()
        queuedCallbacksExecutor.runUntilIdle()

        verify(mockCallback).onTargetsLoading()
        verify(mockCallback)
            .onTargetsResolved(eq(2), any(), eq(null), eq(null), eq(doPostProcessing))
        verify(mockCallback, never()).onTargetsReady(any(), any(), any(), any(), any(), any())
    }

    @Test
    fun testCallbacks_overlappingRequests() {
        val resolvedTargets =
            createResolvedComponents(
                ComponentName(PKG_NAME, CLASS_NAME),
                ComponentName(PKG_NAME_TWO, CLASS_NAME),
            )
        resolverListController.stub {
            on { getResolversForIntentAsUser(any(), any(), any()) } doReturn
                ArrayList(resolvedTargets)
        }
        val testSubject = createAppTargetLoader()

        testSubject.rebuildList(false)
        verify(mockCallback) { 1 * { onTargetsLoading() } }
        verify(mockCallback) { 0 * { onTargetsReady(any(), any(), any(), any(), any(), any()) } }

        testSubject.rebuildList(true)
        backgroundExecutor.runUntilIdle()

        verify(mockCallback) { 2 * { onTargetsLoading() } }
        verify(mockCallback) {
            1 * { onTargetsReady(any(), any(), eq(null), eq(null), any(), eq(true)) }
        }
    }

    @Test
    fun test_appTargetPredicate_filtersTarget() {
        val resolvedTargets =
            createResolvedComponents(
                ComponentName(PKG_NAME, CLASS_NAME),
                ComponentName(PKG_NAME_TWO, CLASS_NAME),
            )
        resolverListController.stub {
            on { getResolversForIntentAsUser(true, payloadIntents, userHandle) } doReturn
                ArrayList(resolvedTargets)
        }
        val testSubject = createAppTargetLoader()
        testSubject.setAppTargetPredicate { dri ->
            dri.resolveInfo.activityInfo.packageName == PKG_NAME
        }
        val doPostProcessing = true

        val isLoaded = testSubject.rebuildList(doPostProcessing)

        assertThat(isLoaded).isFalse()
        verify(mockCallback) { 1 * { onTargetsLoading() } }

        backgroundExecutor.runUntilIdle()

        verify(mockCallback) {
            1 * { onTargetsResolved(eq(2), any(), eq(null), eq(null), eq(doPostProcessing)) }
        }
        val displayListCaptor = argumentCaptor<List<DisplayResolveInfo>>()
        verify(mockCallback)
            .onTargetsReady(
                displayListCaptor.capture(),
                any(),
                eq(null),
                eq(null),
                eq(-1),
                eq(doPostProcessing),
            )
        assertThat(displayListCaptor.firstValue).hasSize(1)
        assertThat(displayListCaptor.firstValue[0].resolveInfo.activityInfo.packageName)
            .isEqualTo(PKG_NAME)
    }

    @Test
    fun test_getScore_delegatesToController() {
        val testSubject = createAppTargetLoader()
        val dri = mock<DisplayResolveInfo>()
        val expectedScore = 1.23f
        whenever(resolverListController.getScore(dri)) doReturn expectedScore

        val score = testSubject.getScore(dri)

        assertThat(score).isEqualTo(expectedScore)
        verify(resolverListController).getScore(dri)
    }

    @Test
    fun test_updateModel_delegatesToController() {
        val testSubject = createAppTargetLoader()
        val targetInfo = mock<com.android.intentresolver.chooser.TargetInfo>()

        testSubject.updateModel(targetInfo)

        verify(resolverListController).updateModel(targetInfo)
    }

    @Test
    fun test_updateChooserCounts_delegatesToController() {
        val testSubject = createAppTargetLoader()
        val packageName = "test.package"
        val action = Intent.ACTION_SEND
        val userHandle = UserHandle.of(0)

        testSubject.updateChooserCounts(packageName, action, userHandle)

        verify(resolverListController).updateChooserCounts(packageName, userHandle, action)
    }

    private fun createResolvedComponents(
        vararg components: ComponentName
    ): List<ResolvedComponentInfo> {
        val result = ArrayList<ResolvedComponentInfo>(components.size)
        for (component in components) {
            val resolvedComponentInfo =
                ResolvedComponentInfo(
                    component,
                    targetIntent,
                    createResolveInfo(component.packageName, component.className, userHandle),
                )
            result.add(resolvedComponentInfo)
        }
        return result
    }

    private fun createResolveInfo(
        packageName: String,
        className: String,
        handle: UserHandle,
        label: String? = null,
    ): ResolveInfo =
        ResolveInfo().apply {
            activityInfo = createActivityInfo(ComponentName(packageName, className))
            targetUserId = handle.identifier
            userHandle = handle
            nonLocalizedLabel = label
        }
}
