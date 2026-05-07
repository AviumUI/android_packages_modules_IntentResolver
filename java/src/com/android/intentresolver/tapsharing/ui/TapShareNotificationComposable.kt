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

package com.android.intentresolver.tapsharing.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.unit.dp
import com.airbnb.lottie.LottieProperty
import com.airbnb.lottie.compose.LottieAnimation
import com.airbnb.lottie.compose.LottieCompositionSpec
import com.airbnb.lottie.compose.rememberLottieComposition
import com.airbnb.lottie.compose.rememberLottieDynamicProperties
import com.airbnb.lottie.compose.rememberLottieDynamicProperty
import com.android.intentresolver.R

@Composable
fun TapShareNotification(
    onHowToLinkClicked: () -> Unit,
    onCloseClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier =
            modifier then
                Modifier.padding(
                    horizontal = dimensionResource(R.dimen.chooser_edge_margin_normal),
                    vertical = 8.dp,
                ),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        val spacing = 16.dp
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(spacing),
        ) {
            TapShareAnimation(
                Modifier.padding(start = spacing, top = spacing, bottom = spacing)
                    .size(56.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .align(Alignment.CenterVertically)
            )

            Column(
                modifier =
                    Modifier.weight(1f)
                        .padding(top = spacing, end = spacing, bottom = spacing)
                        .semantics(mergeDescendants = true) {}
            ) {
                Text(
                    text = stringResource(id = R.string.tap_to_share_notification_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(modifier = Modifier.size(8.dp))
                Text(
                    text =
                        AnnotatedString.fromHtml(
                            stringResource(id = R.string.tap_to_share_notification_message),
                            linkInteractionListener = { onHowToLinkClicked() },
                        ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.clickable(onClick = { onHowToLinkClicked() }),
                )
            }

            val tappableSize = 48.dp
            val iconSize = 24.dp
            val buttonSpacing = spacing - (tappableSize - iconSize) / 2
            IconButton(
                onClick = onCloseClick,
                modifier =
                    Modifier.size(tappableSize).padding(top = buttonSpacing, end = buttonSpacing),
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription =
                        stringResource(R.string.tap_to_share_notification_close_button_description),
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(iconSize),
                )
            }
        }
    }
}

@Composable
private fun TapShareAnimation(modifier: Modifier = Modifier) {
    val lottieComposition by
        rememberLottieComposition(LottieCompositionSpec.RawRes(R.raw.Tap2ShareEDU_Banner))
    val dynamicProperties =
        rememberLottieDynamicProperties(
            rememberLottieDynamicProperty(
                property = LottieProperty.COLOR,
                value = MaterialTheme.colorScheme.secondary.toArgb(),
                keyPath = arrayOf(".Secondary", "**", "Fill 1"),
            ),
            rememberLottieDynamicProperty(
                property = LottieProperty.COLOR,
                value = MaterialTheme.colorScheme.secondary.toArgb(),
                keyPath = arrayOf(".Secondary 2", "**", "Fill 1"),
            ),
            rememberLottieDynamicProperty(
                property = LottieProperty.COLOR,
                value = MaterialTheme.colorScheme.secondary.toArgb(),
                keyPath = arrayOf(".Secondary 3", "**", "Fill 1"),
            ),
            rememberLottieDynamicProperty(
                property = LottieProperty.COLOR,
                value = MaterialTheme.colorScheme.surfaceContainerHighest.toArgb(),
                keyPath = arrayOf(".sContainerHighest", "**", "Fill 1"),
            ),
            rememberLottieDynamicProperty(
                property = LottieProperty.COLOR,
                value = MaterialTheme.colorScheme.surfaceContainerHighest.toArgb(),
                keyPath = arrayOf(".sContainerHighest 2", "**", "Fill 1"),
            ),
            rememberLottieDynamicProperty(
                property = LottieProperty.COLOR,
                value = MaterialTheme.colorScheme.surfaceContainerHighest.toArgb(),
                keyPath = arrayOf(".sContainerHighest 3", "**", "Fill 1"),
            ),
        )
    LottieAnimation(
        composition = lottieComposition,
        iterations = 2,
        dynamicProperties = dynamicProperties,
        modifier = modifier,
    )
}
