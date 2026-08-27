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

@file:JvmName("TestUtils")
@file:JvmMultifileClass

package com.android.intentresolver

import android.content.ClipData
import android.content.Intent
import android.net.Uri

@JvmOverloads
fun createSendImageIntent(imageThumbnail: Uri?, mimeType: String = "image/png"): Intent =
    Intent().apply {
        setAction(Intent.ACTION_SEND)
        putExtra(Intent.EXTRA_STREAM, imageThumbnail)
        setType(mimeType)
        if (imageThumbnail != null) {
            val clipItem = ClipData.Item(imageThumbnail)
            clipData = ClipData("Clip Label", arrayOf<String>(mimeType), clipItem)
        }
    }

@JvmOverloads
fun createSendTextIntent(
    text: CharSequence = "testing intent sending",
    mimeType: String = "text/plain",
): Intent =
    Intent().apply {
        setAction(Intent.ACTION_SEND)
        putExtra(Intent.EXTRA_TEXT, text)
        setType(mimeType)
    }

@JvmOverloads
fun createSendTextIntentWithPreview(
    previewTitle: CharSequence? = null,
    previewThumbnail: Uri? = null,
    text: CharSequence = "testing intent sending",
): Intent =
    Intent().apply {
        setAction(Intent.ACTION_SEND)
        putExtra(Intent.EXTRA_TEXT, text)
        putExtra(Intent.EXTRA_TITLE, previewTitle)
        if (previewThumbnail != null) {
            val clipItem = ClipData.Item(previewThumbnail)
            clipData = ClipData("Clip Label", arrayOf("image/png"), clipItem)
        }
    }
