/*
 * Copyright (C) 2019 The Android Open Source Project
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


package com.android.intentresolver;

import android.content.DialogInterface;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.os.UserHandle;

import androidx.annotation.NonNull;
import androidx.fragment.app.FragmentManager;

import com.android.intentresolver.chooser.DisplayResolveInfo;
import com.android.intentresolver.chooser.MultiDisplayResolveInfo;

/**
 * Shows individual actions for a "stacked" app target - such as an app with multiple posting
 * streams represented in the Sharesheet.
 */
public class ChooserStackedAppDialogFragment extends ChooserTargetActionsDialogFragment {

    /**
     * Display a fragment for the user to select one of the members of a target "stack."
     * @param selectionInfo a data package associated with the selection.
     * @param userHandle
     */
    public static void show(
            FragmentManager fragmentManager,
            TargetSelectionInfo selectionInfo,
            UserHandle userHandle) {
        ChooserStackedAppDialogFragment fragment = new ChooserStackedAppDialogFragment(
                selectionInfo, userHandle);
        fragment.show(fragmentManager, TARGET_DETAILS_FRAGMENT_TAG);
    }

    private final TargetSelectionInfo mSelectionInfo;

    @Override
    public void onClick(DialogInterface dialog, int which) {
        ((MultiDisplayResolveInfo) mSelectionInfo.getTargetInfo()).setSelected(which);
        ((StartsSelectedItem) getActivity()).startSelected(mSelectionInfo);
        dismiss();
    }

    @NonNull
    @Override
    protected CharSequence getItemLabel(DisplayResolveInfo dri) {
        final PackageManager pm = getContext().getPackageManager();
        return dri.getResolveInfo().loadLabel(pm);
    }

    @Override
    protected Drawable getItemIcon(DisplayResolveInfo dri) {
        // Show no icon for the group disambig dialog, null hides the imageview
        return null;
    }

    private ChooserStackedAppDialogFragment(
            TargetSelectionInfo selectionInfo,
            UserHandle userHandle) {
        super(selectionInfo.getTargetInfo().getAllDisplayTargets(), userHandle);
        mSelectionInfo = selectionInfo;
    }
}
