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

import android.content.Intent
import android.os.Binder
import android.os.Bundle
import android.os.UserHandle
import com.android.intentresolver.shortcuts.ShortcutLoader
import com.android.intentresolver.widget.ResolverDrawerLayout
import java.util.function.Consumer

/**
 * Encapsulates test configurations and runtime overrides passed to
 * [ChooserScreenshotWrapperActivity] via an in-process [Binder] extra.
 */
data class ChooserTestOverrides(
    var listControllers: Map<UserHandle, ChooserListController> = emptyMap(),
    var shortcutLoaderFactory: ((UserHandle, Consumer<ShortcutLoader.Result>) -> ShortcutLoader?)? =
        null,
    var onDrawerLayoutReady: ((ResolverDrawerLayout) -> Unit)? = null,
)

/** In-process Binder object wrapping [ChooserTestOverrides]. */
class ChooserTestOverridesBinder(val overrides: ChooserTestOverrides = ChooserTestOverrides()) :
    Binder()

private const val EXTRA_TEST_OVERRIDES_BINDER =
    "com.android.intentresolver.extra.TEST_OVERRIDES_BINDER"

/** Attaches [ChooserTestOverrides] to this [Intent] using an in-process Binder extra. */
fun Intent.setTestOverrides(overrides: ChooserTestOverrides): Intent = apply {
    val bundle =
        Bundle().apply {
            putBinder(EXTRA_TEST_OVERRIDES_BINDER, ChooserTestOverridesBinder(overrides))
        }
    putExtras(bundle)
}

/** Retrieves [ChooserTestOverrides] from this [Intent], if present. */
fun Intent.getTestOverrides(): ChooserTestOverrides? {
    val binder = extras?.getBinder(EXTRA_TEST_OVERRIDES_BINDER) as? ChooserTestOverridesBinder
    return binder?.overrides
}
