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

import static com.android.intentresolver.util.graphics.SuspendedMatrixColorFilter.getSuspendedColorMatrix;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.os.AsyncTask;
import android.os.UserHandle;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.MainThread;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.intentresolver.chooser.DisplayResolveInfo;
import com.android.intentresolver.chooser.TargetInfo;
import com.android.intentresolver.icons.LabelInfo;
import com.android.intentresolver.icons.TargetDataLoader;
import com.android.internal.annotations.VisibleForTesting;

import com.google.common.collect.ImmutableList;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

public class ResolverListAdapter extends BaseAdapter implements ResolverListAdapterContract {

    protected final Context mContext;
    protected final LayoutInflater mInflater;
    protected final ResolverListCommunicator mResolverListCommunicator;

    private final List<Intent> mIntents;
    private final TargetDataLoader mTargetDataLoader;
    private final UserHandle mUserHandle;
    private final Intent mTargetIntent;

    private final Set<DisplayResolveInfo> mRequestedIcons = new HashSet<>();
    private final Set<DisplayResolveInfo> mRequestedLabels = new HashSet<>();
    private final Executor mCallbackExecutor;
    private final AtomicBoolean mDestroyed = new AtomicBoolean();
    private final ResolverAppTargetLoader mAppTargetLoader;

    @Nullable
    private ResolveInfo mLastChosen;
    private DisplayResolveInfo mOtherProfile;
    private int mPlaceholderCount;

    // This one is the list that the Adapter will actually present.
    @NonNull
    private final List<DisplayResolveInfo> mDisplayList = new ArrayList<>();
    @Nullable
    private List<ResolvedComponentInfo> mUnfilteredResolveList;

    private int mLastChosenPosition = -1;
    private final boolean mFilterLastUsed;
    private boolean mIsTabLoaded;

    public ResolverListAdapter(
            Context context,
            List<Intent> payloadIntents,
            Intent[] initialIntents,
            List<ResolveInfo> rList,
            boolean filterLastUsed,
            ResolverListController resolverListController,
            UserHandle userHandle,
            Intent targetIntent,
            ResolverListCommunicator resolverListCommunicator,
            UserHandle initialIntentsUserSpace,
            TargetDataLoader targetDataLoader) {
        this(
                context,
                payloadIntents,
                initialIntents,
                rList,
                filterLastUsed,
                resolverListController,
                userHandle,
                targetIntent,
                resolverListCommunicator,
                initialIntentsUserSpace,
                targetDataLoader,
                AsyncTask.SERIAL_EXECUTOR,
                context.getMainExecutor());
    }

    @VisibleForTesting
    public ResolverListAdapter(
            Context context,
            List<Intent> payloadIntents,
            Intent[] initialIntents,
            List<ResolveInfo> rList,
            boolean filterLastUsed,
            ResolverListController resolverListController,
            UserHandle userHandle,
            Intent targetIntent,
            ResolverListCommunicator resolverListCommunicator,
            UserHandle initialIntentsUserSpace,
            TargetDataLoader targetDataLoader,
            Executor bgExecutor,
            Executor callbackExecutor) {
        mAppTargetLoader = new AppTargetLoader(
                context,
                payloadIntents,
                initialIntents,
                rList,
                filterLastUsed,
                resolverListController,
                userHandle,
                targetIntent,
                initialIntentsUserSpace,
                bgExecutor,
                callbackExecutor);
        mAppTargetLoader.setCallback(new ResolverAppTargetLoaderCallback() {
            @Override
            public void onTargetsLoading() {
                ResolverListAdapter.this.onTargetsLoading();
            }

            @Override
            public void onTargetsResolved(
                    int targetCount,
                    @Nullable List<ResolvedComponentInfo> unfilteredResolveList,
                    @Nullable ResolveInfo lastChosen,
                    @Nullable DisplayResolveInfo otherProfile,
                    boolean doPostProcessing) {
                ResolverListAdapter.this.onTargetsResolved(
                        targetCount,
                        unfilteredResolveList,
                        lastChosen,
                        otherProfile,
                        doPostProcessing);
            }

            @Override
            public void onTargetsReady(
                    @NonNull List<DisplayResolveInfo> displayList,
                    @Nullable List<ResolvedComponentInfo> unfilteredResolveList,
                    @Nullable ResolveInfo lastChosen,
                    @Nullable DisplayResolveInfo otherProfile,
                    int lastChosenPosition, boolean doPostProcessing) {
                ResolverListAdapter.this.onTargetsReady(
                        displayList,
                        unfilteredResolveList,
                        lastChosen,
                        otherProfile,
                        lastChosenPosition,
                        doPostProcessing);
            }
        });
        mContext = context;
        mIntents = payloadIntents;
        mInflater = LayoutInflater.from(context);
        mTargetDataLoader = targetDataLoader;
        mFilterLastUsed = filterLastUsed;
        mUserHandle = userHandle;
        mTargetIntent = targetIntent;
        mResolverListCommunicator = resolverListCommunicator;
        mCallbackExecutor = callbackExecutor;
    }

    protected Intent getTargetIntent() {
        return mTargetIntent;
    }

    @Override
    public final DisplayResolveInfo getFirstDisplayResolveInfo() {
        return mDisplayList.get(0);
    }

    @Override
    public final ImmutableList<DisplayResolveInfo> getTargetsInCurrentDisplayList() {
        return ImmutableList.copyOf(mDisplayList);
    }

    private void setPlaceholderCount(int count) {
        mPlaceholderCount = count;
    }

    @Override
    public int getPlaceholderCount() {
        return mPlaceholderCount;
    }

    @Nullable
    @Override
    public DisplayResolveInfo getFilteredItem() {
        if (mFilterLastUsed && mLastChosenPosition >= 0) {
            // Not using getItem since it offsets to dodge this position for the list
            return mDisplayList.get(mLastChosenPosition);
        }
        return null;
    }

    @Override
    @Nullable
    public DisplayResolveInfo getOtherProfile() {
        return mOtherProfile;
    }

    @Override
    public int getFilteredPosition() {
        if (mFilterLastUsed && mLastChosenPosition >= 0) {
            return mLastChosenPosition;
        }
        return AbsListView.INVALID_POSITION;
    }

    @Override
    public boolean hasFilteredItem() {
        return mFilterLastUsed && mLastChosen != null;
    }

    @Override
    @Nullable
    public List<ResolvedComponentInfo> getUnfilteredResolveList() {
        return mUnfilteredResolveList;
    }

    @MainThread
    protected void onComponentsSorted(boolean doPostProcessing) {
        notifyDataSetChanged();
    }

    /**
     * Some necessary methods for creating the list are initiated in onCreate and will also
     * determine the layout known. We therefore can't update the UI inline and post to the
     * callback executor to update after the current task is finished.
     * @param doPostProcessing Whether to update the UI and load additional direct share targets
     *                         after the list has been rebuilt
     * @param rebuildCompleted Whether the list has been completely rebuilt
     */
    @Override
    public void postListReadyRunnable(boolean doPostProcessing, boolean rebuildCompleted) {
        Runnable listReadyRunnable = new Runnable() {
            @Override
            public void run() {
                if (mDestroyed.get()) {
                    return;
                }
                mResolverListCommunicator.onPostListReady(ResolverListAdapter.this,
                        doPostProcessing, rebuildCompleted);
            }
        };
        mCallbackExecutor.execute(listReadyRunnable);
    }

    @Nullable
    @Override
    public ResolveInfo resolveInfoForPosition(int position, boolean filtered) {
        TargetInfo target = targetInfoForPosition(position, filtered);
        if (target != null) {
            return target.getResolveInfo();
        }
        return null;
    }

    @Nullable
    @Override
    public TargetInfo targetInfoForPosition(int position, boolean filtered) {
        if (filtered) {
            return getItem(position);
        }
        if (mDisplayList.size() > position) {
            return mDisplayList.get(position);
        }
        return null;
    }

    @Override
    public int getCount() {
        int totalSize = mDisplayList.isEmpty() ? mPlaceholderCount : mDisplayList.size();
        if (mFilterLastUsed && mLastChosenPosition >= 0) {
            totalSize--;
        }
        return totalSize;
    }

    @Override
    public int getUnfilteredCount() {
        return mDisplayList.size();
    }

    @Override
    @Nullable
    public TargetInfo getItem(int position) {
        if (mFilterLastUsed && mLastChosenPosition >= 0 && position >= mLastChosenPosition) {
            position++;
        }
        if (mDisplayList.size() > position) {
            return mDisplayList.get(position);
        } else {
            return null;
        }
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public final int getDisplayResolveInfoCount() {
        return mDisplayList.size();
    }

    @Override
    public final boolean allResolveInfosHandleAllWebDataUri() {
        return mDisplayList.stream().allMatch(t -> t.getResolveInfo().handleAllWebDataURI);
    }

    @Override
    public final DisplayResolveInfo getDisplayResolveInfo(int index) {
        // Used to query services. We only query services for primary targets, not alternates.
        return mDisplayList.get(index);
    }

    @Override
    public final View getView(int position, View convertView, ViewGroup parent) {
        View view = convertView;
        if (view == null) {
            view = createView(parent);
        }
        onBindView(view, getItem(position), position);
        return view;
    }

    public final View createView(ViewGroup parent) {
        final View view = onCreateView(parent);
        final ViewHolder holder = new ViewHolder(view);
        view.setTag(holder);
        return view;
    }

    protected View onCreateView(ViewGroup parent) {
        return mInflater.inflate(
                R.layout.resolve_list_item, parent, false);
    }

    @Override
    public final void bindView(int position, View view) {
        onBindView(view, getItem(position), position);
    }

    protected void onBindView(View view, TargetInfo info, int position) {
        final ViewHolder holder = (ViewHolder) view.getTag();
        if (info == null) {
            holder.icon.setImageDrawable(loadIconPlaceholder());
            holder.bindLabel("", "");
            return;
        }

        if (info.isDisplayResolveInfo()) {
            DisplayResolveInfo dri = (DisplayResolveInfo) info;
            if (dri.hasDisplayLabel()) {
                holder.bindLabel(
                        dri.getDisplayLabel(),
                        dri.getExtendedInfo());
            } else {
                holder.bindLabel("", "");
                loadLabel(dri);
            }
            if (!dri.hasDisplayIcon()) {
                loadIcon(dri);
            }
            holder.bindIcon(info);
        }
    }

    protected final void loadIcon(DisplayResolveInfo info) {
        if (mRequestedIcons.add(info)) {
            Drawable icon = mTargetDataLoader.getOrLoadAppTargetIcon(
                    info,
                    getUserHandle(),
                    (drawable) -> {
                        onIconLoaded(info, drawable);
                        notifyDataSetChanged();
                    });
            if (icon != null) {
                onIconLoaded(info, icon);
            }
        }
    }

    private void onIconLoaded(DisplayResolveInfo displayResolveInfo, Drawable drawable) {
        if (!displayResolveInfo.hasDisplayIcon()) {
            displayResolveInfo.getDisplayIconHolder().setDisplayIcon(drawable);
        }
    }

    protected final void loadLabel(DisplayResolveInfo info) {
        if (mRequestedLabels.add(info)) {
            mTargetDataLoader.loadLabel(info, (result) -> onLabelLoaded(info, result));
        }
    }

    protected final void onLabelLoaded(
            DisplayResolveInfo displayResolveInfo, LabelInfo result) {
        if (displayResolveInfo.hasDisplayLabel()) {
            return;
        }
        displayResolveInfo.setDisplayLabel(result.getLabel());
        displayResolveInfo.setExtendedInfo(result.getSubLabel());
        notifyDataSetChanged();
    }

    @Override
    public void onDestroy() {
        mDestroyed.set(true);

        mAppTargetLoader.destroy();
        mRequestedIcons.clear();
        mRequestedLabels.clear();
    }

    @Override
    public final boolean isDestroyed() {
        return mDestroyed.get();
    }

    protected final Drawable loadIconPlaceholder() {
        return mContext.getDrawable(R.drawable.resolver_icon_placeholder);
    }

    @Override
    public void loadFilteredItemIconTaskAsync(@NonNull ImageView iconView) {
        final DisplayResolveInfo iconInfo = getFilteredItem();
        if (iconInfo != null) {
            mTargetDataLoader.getOrLoadAppTargetIcon(
                    iconInfo, getUserHandle(), iconView::setImageDrawable);
        }
    }

    @Override
    @NonNull
    public UserHandle getUserHandle() {
        return mUserHandle;
    }

    @Override
    @NonNull
    public List<Intent> getIntents() {
        // TODO: immutable copy?
        return mIntents;
    }

    @Override
    public boolean isTabLoaded() {
        return mIsTabLoaded;
    }

    @Override
    public void markTabLoaded() {
        mIsTabLoaded = true;
    }

    @Override
    @NonNull
    public ResolverAppTargetLoader getAppTargetLoader() {
        return mAppTargetLoader;
    }

    /** Invoked while the app targets are being loaded. */
    @MainThread
    private void onTargetsLoading() {
        mDisplayList.clear();
        mIsTabLoaded = false;
        mLastChosenPosition = -1;
        setPlaceholderCount(0);
        mUnfilteredResolveList = null;
        notifyDataSetChanged();
    }

    /** Invoked when the set of targets has been resolved but has not yet been processed. */
    @MainThread
    private void onTargetsResolved(
            int targetCount,
            @Nullable List<ResolvedComponentInfo> unfilteredResolveList,
            @Nullable ResolveInfo lastChosen,
            @Nullable DisplayResolveInfo otherProfile,
            boolean doPostProcessing) {
        int placeholderCount = targetCount;
        if (mResolverListCommunicator.useLayoutWithDefault()) {
            --placeholderCount;
        }
        setPlaceholderCount(placeholderCount);
        mUnfilteredResolveList = unfilteredResolveList;
        mLastChosen = lastChosen;
        mOtherProfile = otherProfile;

        // Send an "incomplete" list-ready while the async task is running.
        postListReadyRunnable(doPostProcessing, /* rebuildCompleted */ false);
        notifyDataSetChanged();
    }

    /** Invoked once the set of targets has been processed. */
    @MainThread
    private void onTargetsReady(
            @NonNull List<DisplayResolveInfo> displayList,
            @Nullable List<ResolvedComponentInfo> unfilteredResolveList,
            @Nullable ResolveInfo lastChosen,
            @Nullable DisplayResolveInfo otherProfile,
            int lastChosenPosition,
            boolean doPostProcessing) {
        setPlaceholderCount(0);
        mDisplayList.clear();
        mDisplayList.addAll(displayList);
        mUnfilteredResolveList = unfilteredResolveList;
        mLastChosen = lastChosen;
        mOtherProfile = otherProfile;
        mLastChosenPosition = lastChosenPosition;

        mResolverListCommunicator.sendVoiceChoicesIfNeeded();
        postListReadyRunnable(doPostProcessing, /* rebuildCompleted */ true);
        mIsTabLoaded = true;
        onComponentsSorted(doPostProcessing);
    }

    /**
     * Necessary methods to communicate between {@link ResolverListAdapter}
     * and {@link ResolverActivity}.
     */
    public interface ResolverListCommunicator {

        void onPostListReady(ResolverListAdapter listAdapter, boolean updateUi,
                boolean rebuildCompleted);

        void sendVoiceChoicesIfNeeded();

        default boolean useLayoutWithDefault() {
            return false;
        }
    }

    /**
     * A view holder keeps a reference to a list view and provides functionality for managing its
     * state.
     */
    @VisibleForTesting
    public static class ViewHolder {
        public View itemView;
        public final Drawable defaultItemViewBackground;

        public TextView text;
        public TextView text2;
        public ImageView icon;

        public final void reset() {
            text.setText("");
            text.setMaxLines(2);
            text.setMaxWidth(Integer.MAX_VALUE);

            text2.setVisibility(View.GONE);
            text2.setText("");

            itemView.setContentDescription(null);
            itemView.setStateDescription(null);
            itemView.setBackground(defaultItemViewBackground);

            icon.setImageDrawable(null);
            icon.setColorFilter(null);
            icon.clearAnimation();
        }

        @VisibleForTesting
        public ViewHolder(View view) {
            itemView = view;
            defaultItemViewBackground = view.getBackground();
            text = (TextView) view.findViewById(android.R.id.text1);
            text2 = (TextView) view.findViewById(android.R.id.text2);
            icon = (ImageView) view.findViewById(android.R.id.icon);
        }

        public void bindLabel(CharSequence label, CharSequence subLabel) {
            text.setText(label);

            if (TextUtils.equals(label, subLabel)) {
                subLabel = null;
            }

            if (!TextUtils.isEmpty(subLabel)) {
                text.setMaxLines(1);
                text2.setText(subLabel);
                text2.setVisibility(View.VISIBLE);
            } else {
                text.setMaxLines(2);
                text2.setVisibility(View.GONE);
            }

            itemView.setContentDescription(null);
        }

        /**
         * Bind view holder to a TargetInfo.
         */
        public final void bindIcon(TargetInfo info) {
            bindIcon(info, true);
        }

        /**
         * Bind view holder to a TargetInfo.
         */
        public void bindIcon(TargetInfo info, boolean isEnabled) {
            Drawable displayIcon = info.getDisplayIconHolder().getDisplayIcon();
            icon.setImageDrawable(displayIcon);
            if (info.isSuspended() || !isEnabled) {
                icon.setColorFilter(getSuspendedColorMatrix());
            } else {
                icon.setColorFilter(null);
                if (displayIcon != null) {
                    // For some reason, ImageView.setColorFilter() not always propagate the call
                    // to the drawable and the icon remains grayscale when rebound; reset the filter
                    // explicitly.
                    displayIcon.setColorFilter(null);
                }
            }
        }
    }
}
