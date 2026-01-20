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

import static com.android.intentresolver.ResolveInfoHelpers.resolveInfoMatch;
import static com.android.intentresolver.util.graphics.SuspendedMatrixColorFilter.getSuspendedColorMatrix;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.LabeledIntent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.os.AsyncTask;
import android.os.RemoteException;
import android.os.Trace;
import android.os.UserHandle;
import android.os.UserManager;
import android.text.TextUtils;
import android.util.Log;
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
import androidx.annotation.WorkerThread;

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
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

public class ResolverListAdapter extends BaseAdapter implements ResolverListAdapterContract {
    private static final String TAG = "ResolverListAdapter";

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
                runnable -> context.getMainThreadHandler().post(runnable));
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

    private static class AppTargetLoader implements ResolverAppTargetLoader {
        @NonNull
        private final Context mContext;
        @NonNull
        private final ResolverListController mResolverListController;
        @NonNull
        private final PackageManager mPm;
        @Nullable
        private final List<ResolveInfo> mBaseResolveList;
        @NonNull
        private final Intent mTargetIntent;
        @NonNull
        private final UserHandle mUserHandle;
        @NonNull
        private final List<Intent> mIntents;
        @NonNull
        private final Executor mBgExecutor;
        @NonNull
        private final Executor mCallbackExecutor;
        @Nullable
        private final Intent[] mInitialIntents;
        private final boolean mFilterLastUsed;
        // Represents the UserSpace in which the Initial Intents should be resolved.
        @Nullable
        private final UserHandle mInitialIntentsUserSpace;
        private final AtomicBoolean mIsDestroyed = new AtomicBoolean(false);
        private final AtomicReference<Data> mActiveRequest = new AtomicReference<>();

        private Predicate<DisplayResolveInfo> mAppTargetPredicate = (target) -> true;

        // TODO: this, eventually, can be changed to an observable or a list of callbacks. Starting
        //  with a single callback for simplicity.
        @Nullable
        private ResolverAppTargetLoaderCallback mCallback;

        private AppTargetLoader(
                @NonNull Context context,
                @NonNull List<Intent> intents,
                @Nullable Intent[] initialIntents,
                @Nullable List<ResolveInfo> baseResolveList,
                boolean filterLastUsed,
                @NonNull ResolverListController resolverListController,
                @NonNull UserHandle userHandle,
                @NonNull Intent targetIntent,
                @Nullable UserHandle initialIntentsUserSpace,
                @NonNull Executor bgExecutor,
                @NonNull Executor callbackExecutor) {
            mContext = context;
            mResolverListController = resolverListController;
            mPm = context.getPackageManager();
            mBaseResolveList = baseResolveList;
            mTargetIntent = targetIntent;
            mUserHandle = userHandle;
            mIntents = intents;
            mBgExecutor = bgExecutor;
            mCallbackExecutor = callbackExecutor;
            mInitialIntents = initialIntents;
            mInitialIntentsUserSpace = initialIntentsUserSpace;
            mFilterLastUsed = filterLastUsed;
        }

        @Override
        public float getScore(DisplayResolveInfo target) {
            return mResolverListController.getScore(target);
        }

        /**
         * Updates the model about the chosen {@code targetInfo}.
         */
        @Override
        public void updateModel(TargetInfo targetInfo) {
            mResolverListController.updateModel(targetInfo);
        }

        @Override
        @NonNull
        public ResolverListController getListController() {
            return mResolverListController;
        }

        /**
         * Updates the model about Chooser Activity selection.
         */
        @Override
        public void updateChooserCounts(String packageName, String action, UserHandle userHandle) {
            mResolverListController.updateChooserCounts(packageName, userHandle, action);
        }

        @Override
        public final void setAppTargetPredicate(Predicate<DisplayResolveInfo> predicate) {
            mAppTargetPredicate = predicate;
        }

        @Override
        public void setCallback(@NonNull ResolverAppTargetLoaderCallback callback) {
            mCallback = callback;
        }

        @Override
        public void resetCallback() {
            mCallback = null;
        }

        /**
         * Rebuild the list of resolvers. When rebuilding is complete, queue the {@code
         * onPostListReady} callback on the callback executor with {@code rebuildCompleted} true.
         * <p>
         * In some cases some parts will need some asynchronous work to complete. Then this will
         * first immediately queue {@code onPostListReady} (on the callback executor) with
         * {@code rebuildCompleted} false; only when the asynchronous work completes will this then
         * go on to queue another {@code onPostListReady} callback with {@code rebuildCompleted}
         * true. The {@code doPostProcessing} parameter is used to specify whether to update the UI
         * and load additional targets (e.g. direct share) after the list has been rebuilt. We may
         * choose to skip that step if we're only loading the inactive profile's resolved apps to
         * know the number of targets.
         * </p><p>
         * @return Whether the list building was completed synchronously. If not, we'll queue the
         * {@code onPostListReady} callback first with {@code rebuildCompleted} false, and then
         * again with {@code rebuildCompleted} true at the end of some newly-launched asynchronous
         * work. Otherwise, the callback is only queued once, with {@code rebuildCompleted} true.
         * </p>
         */
        @Override
        public boolean rebuildList(boolean doPostProcessing) {
            if (mIsDestroyed.get()) {
                return false;
            }
            Data data = new Data(doPostProcessing);
            mActiveRequest.getAndSet(data);

            Trace.beginSection("ResolverListAdapter#rebuildListInternal");
            onTargetsLoading();

            List<ResolvedComponentInfo> currentResolveList = getInitialRebuiltResolveList();

            //TODO: this seems like unnecessary extra complexity; why do we need to do this
            // "primary" (i.e. "eligibility") filtering before evaluating the "other profile"
            // special-treatment, but the "secondary" (i.e. "priority") filtering after? Are there
            // in fact cases where the eligibility conditions will filter out a result that would've
            // otherwise gotten the "other profile" treatment? Or, are there cases where the
            // priority conditions *would* filter out a result, but we *want* that result to get the
            // "other profile" treatment, so we only filter *after* evaluating the special-treatment
            // conditions? If the answer to either is "no," then the filtering steps can be
            // consolidated. (And that also makes the "unfiltered list" bookkeeping a little
            // cleaner.)
            data.mUnfilteredResolveList = performPrimaryResolveListFiltering(currentResolveList);

            // So far we only support a single other profile at a time.
            // The first one we see gets special treatment.
            ResolvedComponentInfo otherProfileInfo =
                    getFirstNonCurrentUserResolvedComponentInfo(currentResolveList);
            updateOtherProfileTreatment(data, otherProfileInfo);
            if (otherProfileInfo != null) {
                currentResolveList.remove(otherProfileInfo);
                //TODO: the previous line removed the "other profile info" item from
                // mUnfilteredResolveList *ONLY IF* that variable is an alias for the same List
                // instance as currentResolveList (i.e., if no items were filtered out as the result
                // of the earlier "primary" filtering). It seems wrong for our behavior to depend on
                // that.
                // Should we:
                //  A. replicate the above removal to mUnfilteredResolveList (which is idempotent,
                //  so we don't even have to check whether they're aliases); or
                //  B. break the alias relationship by copying currentResolveList to a new
                //  mUnfilteredResolveList instance if necessary before removing otherProfileInfo?
                // In other words: do we *want* otherProfileInfo in the "unfiltered" results? Either
                // way, we'll need one of the changes suggested above.
            }

            // If no results have yet been filtered, mUnfilteredResolveList is an alias for the same
            // List instance as currentResolveList. Then we need to make a copy to store as the
            // mUnfilteredResolveList if we go on to filter any more items. Otherwise we've already
            // copied the original unfiltered items to a separate List instance and can now filter
            // the remainder in-place without any further bookkeeping.
            boolean needsCopyOfUnfiltered = (data.mUnfilteredResolveList == currentResolveList);
            List<ResolvedComponentInfo> originalList = performSecondaryResolveListFiltering(
                    currentResolveList, needsCopyOfUnfiltered);
            if (originalList != null) {
                // Only need the originalList value if there was a modification (otherwise it's null
                // and shouldn't overwrite mUnfilteredResolveList).
                data.mUnfilteredResolveList = originalList;
            }

            boolean result = finishRebuildingListWithFilteredResults(data, currentResolveList);
            Trace.endSection();
            return result;
        }

        @Override
        public void destroy() {
            resetCallback();
            if (mIsDestroyed.compareAndSet(false, true)) {
                mResolverListController.destroy();
            }
        }

        /**
         * Get the full (unfiltered) set of {@code ResolvedComponentInfo} records for all resolvers
         * to be considered in a newly-rebuilt list. This list will be filtered and ranked before
         * the rebuild is complete.
         */
        private List<ResolvedComponentInfo> getInitialRebuiltResolveList() {
            if (mBaseResolveList != null) {
                List<ResolvedComponentInfo> currentResolveList = new ArrayList<>();
                mResolverListController.addResolveListDedupe(
                        currentResolveList,
                        mTargetIntent,
                        mBaseResolveList);
                return currentResolveList;
            } else {
                return getResolversForUser(mUserHandle);
            }
        }

        /**
         * Remove ineligible activities from {@code currentResolveList} (if non-null), in-place.
         * More broadly, filtering logic should apply in the "primary" stage if it should preclude
         * items from receiving the "other profile" special-treatment described in {@code
         * rebuildList()}.
         * @return A copy of the original {@code currentResolveList}, if any items were removed, or
         * a (possibly null) reference to the original list otherwise. (That is, this always returns
         * a list of all the unfiltered items, but if no items were filtered, it's just an alias for
         * the same list that was passed in).
         */
        @Nullable
        private List<ResolvedComponentInfo> performPrimaryResolveListFiltering(
                @Nullable List<ResolvedComponentInfo> currentResolveList) {
            /* TODO: mBaseResolveList appears to be(?) some kind of configured mode. Why is it not
             * subject to filterIneligibleActivities, even though all the other logic still applies
             * (including "secondary" filtering)? (This also relates to the earlier question; do we
             * believe there's an item that would be eligible for "other profile" special treatment,
             * except we want to filter it out as ineligible... but only if we're not in
             * "mBaseResolveList mode"? */
            if ((mBaseResolveList != null) || (currentResolveList == null)) {
                return currentResolveList;
            }

            List<ResolvedComponentInfo> originalList =
                    mResolverListController.filterIneligibleActivities(currentResolveList, true);
            return (originalList == null) ? currentResolveList : originalList;
        }

        /**
         * Find the first element in a list of {@code ResolvedComponentInfo} objects whose
         * {@code ResolveInfo} specifies a {@code targetUserId} other than the current user.
         * @return the first ResolvedComponentInfo targeting a non-current user, or null if there
         * are none (or if the list itself is null).
         */
        private static ResolvedComponentInfo getFirstNonCurrentUserResolvedComponentInfo(
                @Nullable List<ResolvedComponentInfo> resolveList) {
            if (resolveList == null) {
                return null;
            }

            for (ResolvedComponentInfo info : resolveList) {
                ResolveInfo resolveInfo = info.getResolveInfoAt(0);
                if (resolveInfo.targetUserId != UserHandle.USER_CURRENT) {
                    return info;
                }
            }
            return null;
        }

        /**
         * Update the special "other profile" UI treatment based on the components resolved for a
         * newly-built list.
         *
         * @param otherProfileInfo the first {@code ResolvedComponentInfo} specifying a
         * {@code targetUserId} other than {@code USER_CURRENT}, or null if no such component info
         * was found in the process of rebuilding the list (or if any such candidates were already
         * removed due to "primary filtering").
         */
        private void updateOtherProfileTreatment(
                Data data, @Nullable ResolvedComponentInfo otherProfileInfo) {
            data.mLastChosen = null;

            if (otherProfileInfo != null) {
                data.mOtherProfile = makeOtherProfileDisplayResolveInfo(
                        otherProfileInfo,
                        mPm,
                        mTargetIntent,
                        mResolverListController
                );
            } else {
                data.mOtherProfile = null;
                // If `mFilterLastUsed` is (`final`) false, we'll never read `mLastChosen`, so don't
                // bother making the system query.
                if (mFilterLastUsed) {
                    try {
                        data.mLastChosen = mResolverListController.getLastChosen();
                        // TODO: does this also somehow need to update mLastChosenPosition? If so,
                        //  maybe the current method should also take responsibility for
                        //  re-initializing mLastChosenPosition, where it's currently done at the
                        //  start of rebuildList()? (Why is this related to the presence of
                        //  mOtherProfile in fhe first place?)
                    } catch (RemoteException re) {
                        Log.d(TAG, "Error calling getLastChosenActivity\n" + re);
                    }
                }
            }
        }

        private List<ResolvedComponentInfo> getResolversForUser(UserHandle userHandle) {
            return mResolverListController.getResolversForIntentAsUser(
                    /* shouldGetResolvedFilter= */ true,
                    mIntents,
                    userHandle);
        }

        /**
         * Set up a {@code DisplayResolveInfo} to provide "special treatment" for the first "other"
         * profile in the resolve list (i.e., the first non-current profile to appear as the target
         * user of an element in the resolve list).
         */
        private static DisplayResolveInfo makeOtherProfileDisplayResolveInfo(
                ResolvedComponentInfo resolvedComponentInfo,
                PackageManager pm,
                Intent targetIntent,
                ResolverListController resolverListController) {
            ResolveInfo resolveInfo = resolvedComponentInfo.getResolveInfoAt(0);

            Intent pOrigIntent = resolverListController.getReplacementIntent(
                    resolveInfo.activityInfo,
                    resolvedComponentInfo.getIntentAt(0));
            Intent replacementIntent = resolverListController.getReplacementIntent(
                    resolveInfo.activityInfo, targetIntent);

            return DisplayResolveInfo.newDisplayResolveInfo(
                    resolvedComponentInfo.getIntentAt(0),
                    resolveInfo,
                    resolveInfo.loadLabel(pm),
                    resolveInfo.loadLabel(pm),
                    pOrigIntent != null ? pOrigIntent : replacementIntent);
        }

        /**
         * Remove low-priority activities from {@code currentResolveList} (if non-null), in place.
         * More broadly, filtering logic should apply in the "secondary" stage to prevent items from
         * appearing in the rebuilt-list results, while still considering those items for the "other
         * profile" special-treatment described in {@code rebuildList()}.
         *
         * @return the same (possibly null) List reference as {@code currentResolveList} if the list
         * is unmodified as a result of filtering; or, if some item(s) were removed, then either a
         * copy of the original {@code currentResolveList} (if {@code
         * returnCopyOfOriginalListIfModified} is true), or null (otherwise).
         */
        @Nullable
        private List<ResolvedComponentInfo> performSecondaryResolveListFiltering(
                @Nullable List<ResolvedComponentInfo> currentResolveList,
                boolean returnCopyOfOriginalListIfModified) {
            if ((currentResolveList == null) || currentResolveList.isEmpty()) {
                return currentResolveList;
            }
            return mResolverListController.filterLowPriority(
                    currentResolveList, returnCopyOfOriginalListIfModified);
        }

        /**
         * Prepare the appropriate placeholders to eventually display the final set of resolved
         * components in a newly-rebuilt list, and spawn an asynchronous sorting task if necessary.
         * This eventually results in a {@code onPostListReady} callback with {@code
         * rebuildCompleted} true; if any asynchronous work is required, that will first be preceded
         * by a separate occurrence of the callback with {@code rebuildCompleted} false (once there
         * are placeholders set up to represent the pending asynchronous results).
         * @return Whether we were able to do all the work to prepare the list for display
         * synchronously; if false, there will eventually be two separate {@code onPostListReady}
         * callbacks, first with placeholders to represent pending asynchronous results, then later
         * when the results are ready for presentation.
         */
        private boolean finishRebuildingListWithFilteredResults(
                Data data, @Nullable List<ResolvedComponentInfo> filteredResolveList) {
            if (filteredResolveList == null || filteredResolveList.size() < 2) {
                // No asynchronous work to do.
                processSortedList(data, filteredResolveList);
                onTargetsReady(data);
                return true;
            }

            onTargetsResolved(filteredResolveList.size(), data);

            mBgExecutor.execute(() -> {
                if (mIsDestroyed.get()) {
                    return;
                }
                List<ResolvedComponentInfo> sortedComponents = null;
                //TODO: the try-catch logic here is to formally match the AsyncTask's behavior.
                // Empirically, we don't need it as in the case on an exception, the app will crash
                // and `onComponentsSorted` won't be invoked.
                try {
                    sortComponents(filteredResolveList);
                    sortedComponents = filteredResolveList;
                } catch (Throwable t) {
                    Log.e(TAG, "Failed to sort components", t);
                    throw t;
                } finally {
                    final List<ResolvedComponentInfo> result = sortedComponents;
                    mCallbackExecutor.execute(() -> {
                        processSortedList(data, result);
                        onTargetsReady(data);
                    });
                }
            });
            return false;
        }

        private void processSortedList(
                Data data, @Nullable List<ResolvedComponentInfo> sortedComponents) {
            final int n = sortedComponents != null ? sortedComponents.size() : 0;
            Trace.beginSection("ResolverListAdapter#processSortedList:" + n);
            if (n != 0) {
                // First put the initial items at the top.
                if (mInitialIntents != null) {
                    for (int i = 0; i < mInitialIntents.length; i++) {
                        Intent ii = mInitialIntents[i];
                        if (ii == null) {
                            continue;
                        }
                        // Because of AIDL bug, resolveActivityInfo can't accept subclasses of
                        // Intent.
                        final Intent rii = (ii.getClass() == Intent.class) ? ii : new Intent(ii);
                        ActivityInfo ai = rii.resolveActivityInfo(mPm, 0);
                        if (ai == null) {
                            Log.w(TAG, "No activity found for " + ii);
                            continue;
                        }
                        ResolveInfo ri = new ResolveInfo();
                        ri.activityInfo = ai;
                        UserManager userManager =
                                (UserManager) mContext.getSystemService(Context.USER_SERVICE);
                        if (ii instanceof LabeledIntent) {
                            LabeledIntent li = (LabeledIntent) ii;
                            ri.resolvePackageName = li.getSourcePackage();
                            ri.labelRes = li.getLabelResource();
                            ri.nonLocalizedLabel = li.getNonLocalizedLabel();
                            ri.icon = li.getIconResource();
                            ri.iconResourceId = ri.icon;
                        }
                        if (userManager.isManagedProfile()) {
                            ri.noResourceId = true;
                            ri.icon = 0;
                        }

                        ri.userHandle = mInitialIntentsUserSpace;
                        addResolveInfo(
                                data,
                                DisplayResolveInfo.newDisplayResolveInfo(
                                        /*originalIntent = */ ii,
                                        /*resolveInfo = */ ri,
                                        /*displayLabel = */ ri.loadLabel(mPm),
                                        /*extendedInfo = */ null,
                                        /*replacementIntent = */ ii));
                    }
                }

                for (ResolvedComponentInfo rci : sortedComponents) {
                    final ResolveInfo ri = rci.getResolveInfoAt(0);
                    if (ri != null) {
                        addResolveInfoWithAlternates(data, rci);
                    }
                }
            }

            Trace.endSection();
        }

        private void addResolveInfoWithAlternates(Data data, ResolvedComponentInfo rci) {
            final int count = rci.getCount();
            final Intent intent = rci.getIntentAt(0);
            final ResolveInfo add = rci.getResolveInfoAt(0);
            final Intent replaceIntent =
                    mResolverListController.getReplacementIntent(add.activityInfo, intent);
            final Intent defaultIntent = mResolverListController.getReplacementIntent(
                    add.activityInfo, mTargetIntent);
            final DisplayResolveInfo dri = DisplayResolveInfo.newDisplayResolveInfo(
                    intent,
                    add,
                    (replaceIntent != null) ? replaceIntent : defaultIntent);
            dri.setPinned(rci.isPinned());
            if (rci.isPinned()) {
                Log.i(TAG, "Pinned item: " + rci.name);
            }
            addResolveInfo(data, dri);
            if (replaceIntent == intent) {
                // Only add alternates if we didn't get a specific replacement from
                // the caller. If we have one it trumps potential alternates.
                for (int i = 1, n = count; i < n; i++) {
                    final Intent altIntent = rci.getIntentAt(i);
                    dri.addAlternateSourceIntent(altIntent);
                }
            }
            updateLastChosenPosition(data, add);
        }

        // We assume that at this point we've already filtered out the only intent for a different
        // targetUserId which we're going to use.
        private void addResolveInfo(Data data, DisplayResolveInfo dri) {
            if (dri != null && dri.getResolveInfo() != null
                    && dri.getResolveInfo().targetUserId == UserHandle.USER_CURRENT) {
                if (shouldAddResolveInfo(data, dri)) {
                    data.mDisplayList.add(dri);
                    Log.i(TAG, "Add DisplayResolveInfo component: " + dri.getResolvedComponentName()
                            + ", intent component: " + dri.getResolvedIntent().getComponent());
                }
            }
        }

        private void updateLastChosenPosition(Data data, ResolveInfo info) {
            // If another profile is present, ignore the last chosen entry.
            if (data.mOtherProfile != null) {
                data.mLastChosenPosition = -1;
                return;
            }
            if (data.mLastChosen != null
                    && data.mLastChosen.activityInfo.packageName.equals(
                            info.activityInfo.packageName)
                    && data.mLastChosen.activityInfo.name.equals(info.activityInfo.name)) {
                data.mLastChosenPosition = data.mDisplayList.size() - 1;
            }
        }

        // Check whether {@code dri} should be added into mDisplayList.
        private boolean shouldAddResolveInfo(Data data, DisplayResolveInfo dri) {
            if (!mAppTargetPredicate.test(dri)) {
                return false;
            }
            // Checks if this info is already listed in display.
            for (DisplayResolveInfo existingInfo : data.mDisplayList) {
                if (resolveInfoMatch(dri.getResolveInfo(), existingInfo.getResolveInfo())) {
                    return false;
                }
            }
            return true;
        }

        @WorkerThread
        private void sortComponents(List<ResolvedComponentInfo> components) {
            mResolverListController.sort(components);
        }

        private void onTargetsLoading() {
            ResolverAppTargetLoaderCallback callback = mCallback;
            if (callback != null) {
                callback.onTargetsLoading();
            }
        }

        private void onTargetsReady(Data data) {
            ResolverAppTargetLoaderCallback callback = mCallback;
            if (callback != null && mActiveRequest.compareAndSet(data, null)) {
                callback.onTargetsReady(
                        data.mDisplayList,
                        data.mUnfilteredResolveList,
                        data.mLastChosen,
                        data.mOtherProfile,
                        data.mLastChosenPosition,
                        data.mDoPostProcessing);
            }
        }

        private void onTargetsResolved(int targetCount, Data data) {
            ResolverAppTargetLoaderCallback callback = mCallback;
            if (callback != null && mActiveRequest.get() == data) {
                callback.onTargetsResolved(
                        targetCount,
                        data.mUnfilteredResolveList,
                        data.mLastChosen,
                        data.mOtherProfile,
                        data.mDoPostProcessing);
            }
        }

        private static class Data {
            final boolean mDoPostProcessing;
            @Nullable
            List<ResolvedComponentInfo> mUnfilteredResolveList;
            @NonNull
            final List<DisplayResolveInfo> mDisplayList = new ArrayList<>();
            @Nullable
            ResolveInfo mLastChosen;
            @Nullable DisplayResolveInfo mOtherProfile;
            int mLastChosenPosition = -1;

            Data(boolean doPostProcessing) {
                mDoPostProcessing = doPostProcessing;
            }
        }
    }
}
