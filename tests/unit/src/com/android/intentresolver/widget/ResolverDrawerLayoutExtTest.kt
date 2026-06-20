/*
 * Copyright 2025 The Android Open Source Project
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

package com.android.intentresolver.widget

import android.graphics.Rect
import android.platform.test.annotations.DisableFlags
import android.platform.test.annotations.EnableFlags
import android.platform.test.flag.junit.SetFlagsRule
import android.view.View
import android.view.View.GONE
import android.view.View.INVISIBLE
import android.view.View.VISIBLE
import com.android.intentresolver.Flags.FLAG_FIX_REPORTED_BOUNDS_RECT
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.stub
import org.mockito.kotlin.verify

class ResolverDrawerLayoutExtTest {
    @get:Rule val flagRule = SetFlagsRule()

    private val rootView = mock<View>()
    private val drawer =
        mock<ResolverDrawerLayout> {
            on { rootView } doReturn this@ResolverDrawerLayoutExtTest.rootView
            on { translationY } doReturn 0f
        }

    @Test
    @EnableFlags(FLAG_FIX_REPORTED_BOUNDS_RECT)
    fun test_getVisibleBoundsTest_fixBoundsFlagOn() = test_getVisibleBoundsTest()

    @Test
    @DisableFlags(FLAG_FIX_REPORTED_BOUNDS_RECT)
    fun test_getVisibleBoundsTest_fixBoundsFlagOff() {
        test_getVisibleBoundsTest()
        verify(drawer) { 0 * { rootView } }
    }

    fun test_getVisibleBoundsTest() {
        val viewBounds = HashMap<View, Rect>()
        val views =
            arrayOf(
                mock<View> { on { visibility } doReturn VISIBLE }
                    .also { viewBounds[it] = Rect(110, 100, 190, 200) },
                mock<View> { on { visibility } doReturn INVISIBLE }
                    .also { viewBounds[it] = Rect(100, 200, 200, 300) },
                mock<View> { on { visibility } doReturn VISIBLE }
                    .also { viewBounds[it] = Rect(100, 300, 200, 500) },
                mock<View> { on { visibility } doReturn GONE }
                    .also { viewBounds[it] = Rect(50, 50, 250, 600) },
            )
        drawer.stub {
            on { childCount } doReturn views.size
            on { getChildAt(any()) } doAnswer
                { invocation ->
                    views[invocation.arguments[0] as Int]
                }
            on { getBoundsInWindow(any(), any()) } doAnswer
                { invocation ->
                    val rect = invocation.arguments[0] as Rect
                    rect.set(50, 50, 350, 450)
                }
            on { isLaidOut } doReturn true
            on { collapsedTop } doReturn 150
        }
        rootView.stub {
            on { getBoundsInWindow(any(), any()) } doAnswer
                { invocation ->
                    val rect = invocation.arguments[0] as Rect
                    rect.set(0, 0, 400, 450)
                }
        }

        val bounds = Rect()
        val collapsedBounds = Rect()
        drawer.getVisibleAndCollapsedBoundsInWindow(bounds, collapsedBounds) { bounds ->
            bounds.set(requireNotNull(viewBounds[this]))
        }

        assertThat(bounds).isEqualTo(Rect(150, 150, 250, 450))
        assertThat(collapsedBounds).isEqualTo(Rect(150, 200, 250, 450))
    }

    @Test
    @EnableFlags(FLAG_FIX_REPORTED_BOUNDS_RECT)
    fun test_getVisibleBounds_drawerPartlyOffscreen_contentNotVisible() {
        val viewBounds = HashMap<View, Rect>()
        val views =
            arrayOf(
                mock<View> { on { visibility } doReturn VISIBLE }
                    .also { viewBounds[it] = Rect(0, 400, 250, 500) }
            )
        drawer.stub {
            on { childCount } doReturn views.size
            on { getChildAt(any()) } doAnswer
                { invocation ->
                    views[invocation.arguments[0] as Int]
                }
            on { getBoundsInWindow(any(), eq(false)) } doAnswer
                { invocation ->
                    val rect = invocation.arguments[0] as Rect
                    rect.set(50, 400, 250, 900)
                }
            on { getBoundsInWindow(any(), eq(true)) } doAnswer
                { invocation ->
                    val rect = invocation.arguments[0] as Rect
                    rect.set(50, 400, 250, 500)
                }
            on { isLaidOut } doReturn true
            on { collapsedTop } doReturn 400
            on { translationY } doReturn 400f
        }
        rootView.stub {
            on { getBoundsInWindow(any(), any()) } doAnswer
                { invocation ->
                    val rect = invocation.arguments[0] as Rect
                    rect.set(0, 0, 300, 500)
                }
        }

        val bounds = Rect(1, 2, 3, 4)
        val collapsedBounds = Rect(5, 6, 7, 8)
        drawer.getVisibleAndCollapsedBoundsInWindow(bounds, collapsedBounds) { outBounds ->
            outBounds.set(requireNotNull(viewBounds[this]))
        }

        assertThat(bounds).isEqualTo(Rect(50, 500, 250, 500))
        assertThat(collapsedBounds).isEqualTo(Rect(50, 400, 250, 500))
    }

    @Test
    @EnableFlags(FLAG_FIX_REPORTED_BOUNDS_RECT)
    fun test_getVisibleBounds_noVisibleChildren() {
        val drawer =
            mock<ResolverDrawerLayout> {
                on { childCount } doReturn 0
                on { isLaidOut } doReturn true
            }

        val bounds = Rect(1, 2, 3, 4)
        val collapsedBounds = Rect(5, 6, 7, 8)
        drawer.getVisibleAndCollapsedBoundsInWindow(bounds, collapsedBounds)

        assertThat(bounds).isEqualTo(Rect(0, 0, 0, 0))
        assertThat(collapsedBounds).isEqualTo(Rect(0, 0, 0, 0))
    }
}
