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

import android.app.ActivityManager;
import android.app.prediction.AppTarget;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.LabeledIntent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ShortcutInfo;
import android.graphics.drawable.Drawable;
import android.os.AsyncTask;
import android.os.Trace;
import android.os.UserHandle;
import android.os.UserManager;
import android.provider.DeviceConfig;
import android.service.chooser.ChooserTarget;
import android.text.Layout;
import android.text.TextUtils;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.MainThread;
import androidx.annotation.Nullable;

import com.android.intentresolver.chooser.DisplayResolveInfo;
import com.android.intentresolver.chooser.DisplayResolveInfoAzInfoComparator;
import com.android.intentresolver.chooser.MultiDisplayResolveInfo;
import com.android.intentresolver.chooser.NotSelectableTargetInfo;
import com.android.intentresolver.chooser.SelectableTargetInfo;
import com.android.intentresolver.chooser.TargetInfo;
import com.android.intentresolver.icons.TargetDataLoader;
import com.android.intentresolver.logging.EventLog;
import com.android.intentresolver.widget.BadgeTextView;
import com.android.internal.annotations.VisibleForTesting;
import com.android.internal.config.sysui.SystemUiDeviceConfigFlags;

import com.google.common.collect.ImmutableList;

import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.Predicate;
import java.util.stream.Collectors;

public class ChooserListAdapter extends ResolverListAdapter implements ChooserListAdapterContract {

    private static final String TAG = "ChooserListAdapter";

    public static final int NO_POSITION = -1;
    public static final int TARGET_BAD = -1;
    public static final int TARGET_CALLER = 0;
    public static final int TARGET_SERVICE = 1;
    public static final int TARGET_STANDARD = 2;
    public static final int TARGET_STANDARD_AZ = 3;

    private static final int MAX_SUGGESTED_APP_TARGETS = 4;

    /** {@link #getBaseScore} */
    public static final float CALLER_TARGET_SCORE_BOOST = 900.f;
    /** {@link #getBaseScore} */
    public static final float SHORTCUT_TARGET_SCORE_BOOST = 90.f;

    private final Intent mReferrerFillInIntent;

    private final int mMaxRankedTargets;

    private final EventLog mEventLog;

    private final Set<TargetInfo> mRequestedIcons = new HashSet<>();

    // Reserve spots for incoming direct share targets by adding placeholders
    private final TargetInfo mPlaceHolderTargetInfo;
    private final TargetDataLoader mTargetDataLoader;
    private final List<TargetInfo> mServiceTargets = new ArrayList<>();
    private final List<DisplayResolveInfo> mCallerTargets = new ArrayList<>();

    private final ShortcutSelectionLogic mShortcutSelectionLogic;

    // Sorted list of DisplayResolveInfos for the alphabetical app section.
    private final List<DisplayResolveInfo> mSortedList = new ArrayList<>();

    private final ItemRevealAnimationTracker mAnimationTracker = new ItemRevealAnimationTracker();
    private final Executor mBgExecutor;
    private final Executor mMainExecutor;
    private final AppTargetLoader mAppTargetLoader =
            new AppTargetLoader(super.getAppTargetLoader());

    /**
     * Indicates whether the app targets are ready. The flag is reset in
     * {@link #rebuildList(boolean)} and set to true in {@link #updateAlphabeticalList(Runnable)}'s
     * onPostExecute.
     * There's one nuance though, {@link #updateAlphabeticalList(Runnable)} is called by the
     * {@link ChooserActivity} only when {@link #rebuildList(boolean)} was called with {@code true}
     * It is called with {@code false} only for inactive tabs in the
     * MultiProfilePagerAdapter.rebuildTabs which, in turn, is called from either
     * {@link ChooserActivity#recreatePagerAdapter} or {@link ChooserActivity#configureContentView}
     * and, in both cases, there are no inactive pages in the MultiProfilePagerAdapter and
     * {@link #rebuildList(boolean)} will be called with true upon navigation to the missing page.
     * Yeah.
     */
    private boolean mAppTargetsReady = false;
    private boolean mIsInitialAppTargetLoad = true;

    // For pinned direct share labels, if the text spans multiple lines, the TextView will consume
    // the full width, even if the characters actually take up less than that. Measure the actual
    // line widths and constrain the View's width based upon that so that the pin doesn't end up
    // very far from the text.
    private final View.OnLayoutChangeListener mPinTextSpacingListener =
            new View.OnLayoutChangeListener() {
                @Override
                public void onLayoutChange(View v, int left, int top, int right, int bottom,
                        int oldLeft, int oldTop, int oldRight, int oldBottom) {
                    TextView textView = (TextView) v;
                    Layout layout = textView.getLayout();
                    if (layout != null) {
                        int textWidth = 0;
                        for (int line = 0; line < layout.getLineCount(); line++) {
                            textWidth = Math.max((int) Math.ceil(layout.getLineMax(line)),
                                    textWidth);
                        }
                        int desiredWidth = textWidth + textView.getPaddingLeft()
                                + textView.getPaddingRight();
                        if (textView.getWidth() > desiredWidth) {
                            ViewGroup.LayoutParams params = textView.getLayoutParams();
                            params.width = desiredWidth;
                            textView.setLayoutParams(params);
                            // Need to wait until layout pass is over before requesting layout.
                            textView.post(() -> textView.requestLayout());
                        }
                        textView.removeOnLayoutChangeListener(this);
                    }
                }
            };

    private boolean mAnimateItems = true;
    private boolean mTargetsEnabled = true;
    private boolean mDirectTargetsEnabled = true;

    public ChooserListAdapter(
            Context context,
            List<Intent> payloadIntents,
            Intent[] initialIntents,
            ResolverListController resolverListController,
            UserHandle userHandle,
            Intent targetIntent,
            Intent referrerFillInIntent,
            ResolverListCommunicator resolverListCommunicator,
            PackageManager packageManager,
            EventLog eventLog,
            int maxRankedTargets,
            UserHandle initialIntentsUserSpace,
            TargetDataLoader targetDataLoader) {
        this(
                context,
                payloadIntents,
                initialIntents,
                resolverListController,
                userHandle,
                targetIntent,
                referrerFillInIntent,
                resolverListCommunicator,
                packageManager,
                eventLog,
                maxRankedTargets,
                initialIntentsUserSpace,
                targetDataLoader,
                AsyncTask.SERIAL_EXECUTOR,
                context.getMainExecutor()
        );
    }

    @VisibleForTesting
    public ChooserListAdapter(
            Context context,
            List<Intent> payloadIntents,
            Intent[] initialIntents,
            ResolverListController resolverListController,
            UserHandle userHandle,
            Intent targetIntent,
            Intent referrerFillInIntent,
            ResolverListCommunicator resolverListCommunicator,
            PackageManager packageManager,
            EventLog eventLog,
            int maxRankedTargets,
            UserHandle initialIntentsUserSpace,
            TargetDataLoader targetDataLoader,
            Executor bgExecutor,
            Executor mainExecutor) {
        // Don't send the initial intents through the shared ResolverActivity path,
        // we want to separate them into a different section.
        super(
                context,
                payloadIntents,
                /*initialIntents = */ null,
                /*rList = */ null,
                /*filterLastUsed = */ false,
                resolverListController,
                userHandle,
                targetIntent,
                resolverListCommunicator,
                initialIntentsUserSpace,
                targetDataLoader,
                bgExecutor,
                mainExecutor);
        mAppTargetLoader.setAppTargetPredicate(this::shouldAddResolveInfo);
        mMaxRankedTargets = maxRankedTargets;
        mReferrerFillInIntent = referrerFillInIntent;

        mPlaceHolderTargetInfo = NotSelectableTargetInfo.newPlaceHolderTargetInfo(context);
        mTargetDataLoader = targetDataLoader;
        mBgExecutor = bgExecutor;
        mMainExecutor = mainExecutor;
        createPlaceHolders();
        mEventLog = eventLog;
        mShortcutSelectionLogic = new ShortcutSelectionLogic(
                context.getResources().getInteger(R.integer.config_maxShortcutTargetsPerApp),
                DeviceConfig.getBoolean(
                        DeviceConfig.NAMESPACE_SYSTEMUI,
                        SystemUiDeviceConfigFlags.APPLY_SHARING_APP_LIMITS_IN_SYSUI,
                        true)
        );

        if (initialIntents != null) {
            for (int i = 0; i < initialIntents.length; i++) {
                final Intent ii = initialIntents[i];
                if (ii == null) {
                    continue;
                }

                // We reimplement Intent#resolveActivityInfo here because if we have an
                // implicit intent, we want the ResolveInfo returned by PackageManager
                // instead of one we reconstruct ourselves. The ResolveInfo returned might
                // have extra metadata and resolvePackageName set and we want to respect that.
                ResolveInfo ri = null;
                ActivityInfo ai = null;
                final ComponentName cn = ii.getComponent();
                if (cn != null) {
                    try {
                        ai = packageManager.getActivityInfo(
                                ii.getComponent(),
                                PackageManager.ComponentInfoFlags.of(PackageManager.GET_META_DATA));
                        ri = new ResolveInfo();
                        ri.activityInfo = ai;
                    } catch (PackageManager.NameNotFoundException ignored) {
                        // ai will == null below
                    }
                }
                if (ai == null) {
                    // Because of AIDL bug, resolveActivity can't accept subclasses of Intent.
                    final Intent rii = (ii.getClass() == Intent.class) ? ii : new Intent(ii);
                    ri = packageManager.resolveActivity(
                            rii,
                            PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY));
                    ai = ri != null ? ri.activityInfo : null;
                }
                if (ai == null) {
                    Log.w(TAG, "No activity found for " + ii);
                    continue;
                }
                UserManager userManager =
                        (UserManager) context.getSystemService(Context.USER_SERVICE);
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
                ri.userHandle = initialIntentsUserSpace;
                DisplayResolveInfo displayResolveInfo =
                        DisplayResolveInfo.newDisplayResolveInfo(ii, ri, ii);
                mCallerTargets.add(displayResolveInfo);
                if (mCallerTargets.size() == MAX_SUGGESTED_APP_TARGETS) break;
            }
        }
    }

    /**
     * @return {@code true} if the app targets are ready.
     */
    @Override
    public final boolean areAppTargetsReady() {
        return mAppTargetsReady;
    }

    @Override
    public final boolean isInitialAppTargetLoad() {
        return mIsInitialAppTargetLoad;
    }

    /**
     * Returns whether there are targets to load in alpha targets row.
     */
    public boolean hasAlphaTargets() {
        return (getCallerTargetCount() + getDisplayResolveInfoCount()) > mMaxRankedTargets;
    }

    private void markAppTargetsLoaded() {
        mAppTargetsReady = true;
        mIsInitialAppTargetLoad = false;
    }

    /**
     * Set the enabled state for all targets.
     */
    @Override
    public void setTargetsEnabled(boolean isEnabled) {
        if (mTargetsEnabled != isEnabled) {
            mTargetsEnabled = isEnabled;
            notifyDataSetChanged();
        }
    }

    /**
     * Set the enabled state for direct targets.
     */
    @Override
    public void setDirectTargetsEnabled(boolean isEnabled) {
        if (mDirectTargetsEnabled != isEnabled) {
            mDirectTargetsEnabled = isEnabled;
            if (!mServiceTargets.isEmpty() && !isDirectTargetRowEmptyState()) {
                notifyDataSetChanged();
            }
        }
    }

    @Override
    public void setAnimateItems(boolean animateItems) {
        mAnimateItems = animateItems;
    }

    private void createPlaceHolders() {
        mServiceTargets.clear();
        for (int i = 0; i < mMaxRankedTargets; ++i) {
            mServiceTargets.add(mPlaceHolderTargetInfo);
        }
    }

    @Override
    protected View onCreateView(ViewGroup parent) {
        return mInflater.inflate(R.layout.chooser_grid_item_hover, parent, false);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        notifyDataSetChanged();
    }

    @VisibleForTesting
    @Override
    public void onBindView(View view, TargetInfo info, int position) {
        final boolean isEnabled = !isDestroyed() && mTargetsEnabled;
        view.setEnabled(isEnabled);
        final ViewHolder holder = (ViewHolder) view.getTag();

        resetViewHolder(holder);

        if (info == null) {
            holder.icon.setImageDrawable(loadIconPlaceholder());
            return;
        }

        final CharSequence displayLabel = Objects.requireNonNullElse(info.getDisplayLabel(), "");
        final CharSequence extendedInfo = Objects.requireNonNullElse(info.getExtendedInfo(), "");
        holder.bindLabel(displayLabel, extendedInfo);
        if (mAnimateItems && !TextUtils.isEmpty(displayLabel)) {
            mAnimationTracker.animateLabel(holder.text, info);
        }
        if (mAnimateItems
                && !TextUtils.isEmpty(extendedInfo)
                && holder.text2.getVisibility() == View.VISIBLE) {
            mAnimationTracker.animateLabel(holder.text2, info);
        }

        if (info.isSelectableTargetInfo()) {
            view.setEnabled(isEnabled && mDirectTargetsEnabled);
            // direct share targets should append the application name for a better readout
            DisplayResolveInfo rInfo = info.getDisplayResolveInfo();
            CharSequence appName =
                    Objects.requireNonNullElse(rInfo == null ? null : rInfo.getDisplayLabel(), "");
            String contentDescription =
                    String.join(" ", info.getDisplayLabel(), extendedInfo, appName);
            if (info.isPinned()) {
                contentDescription = String.join(
                    ". ",
                    contentDescription,
                    mContext.getResources().getString(R.string.pinned));
            }
            updateContentDescription(holder, contentDescription);
            if (!info.hasDisplayIcon()) {
                loadDirectShareIcon((SelectableTargetInfo) info);
            }
        } else if (info.isDisplayResolveInfo()) {
            if (info.isPinned()) {
                updateContentDescription(
                        holder,
                        String.join(
                                ". ",
                                info.getDisplayLabel(),
                                mContext.getResources().getString(R.string.pinned)));
            }
            DisplayResolveInfo dri = (DisplayResolveInfo) info;
            if (!dri.hasDisplayIcon()) {
                loadIcon(dri);
            }
            if (!dri.hasDisplayLabel()) {
                loadLabel(dri);
            }
        }

        holder.bindIcon(info, mTargetsEnabled);
        if (mAnimateItems && info.hasDisplayIcon()) {
            mAnimationTracker.animateIcon(holder.icon, info);
        }

        if (info.isPlaceHolderTargetInfo()) {
            bindPlaceholder(holder);
        }

        if (info.isMultiDisplayResolveInfo()) {
            // If the target is grouped show an indicator
            bindGroupIndicator(
                    holder,
                    mContext.getDrawable(R.drawable.chooser_group_background));
        } else if (info.isPinned() && (getPositionTargetType(position) == TARGET_STANDARD
                || getPositionTargetType(position) == TARGET_SERVICE)) {
            // If the appShare or directShare target is pinned and in the suggested row show a
            // pinned indicator
            bindPinnedIndicator(holder, mContext.getDrawable(R.drawable.chooser_pinned_background));
            holder.text.addOnLayoutChangeListener(mPinTextSpacingListener);
        }
    }

    private void resetViewHolder(ViewHolder holder) {
        holder.reset();
        holder.itemView.setBackground(holder.defaultItemViewBackground);

        ((BadgeTextView) holder.text).setBadgeDrawable(null);
        holder.text.setBackground(null);
        holder.text.setPaddingRelative(0, 0, 0, 0);
        // Always remove the spacing listener and reset layout params.
        holder.text.removeOnLayoutChangeListener(mPinTextSpacingListener);
        ViewGroup.LayoutParams lp = holder.text.getLayoutParams();
        if (lp != null) {
            lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
            holder.text.setLayoutParams(lp);
        }
    }

    private void updateContentDescription(ViewHolder holder, String description) {
        holder.itemView.setContentDescription(description);
    }

    private void bindPlaceholder(ViewHolder holder) {
        holder.itemView.setBackground(null);
    }

    private void bindGroupIndicator(ViewHolder holder, Drawable indicator) {
        ((BadgeTextView) holder.text).setBadgeDrawable(indicator);
    }

    private void bindPinnedIndicator(ViewHolder holder, Drawable indicator) {
        holder.text.setPaddingRelative(/*start = */indicator.getIntrinsicWidth(), 0, 0, 0);
        holder.text.setBackground(indicator);
    }

    private void loadDirectShareIcon(SelectableTargetInfo info) {
        if (mRequestedIcons.add(info)) {
            Drawable icon = mTargetDataLoader.getOrLoadDirectShareIcon(
                    info,
                    getUserHandle(),
                    (drawable) -> onDirectShareIconLoaded(info, drawable, true));
            if (icon != null) {
                onDirectShareIconLoaded(info, icon, false);
            }
        }
    }

    private void onDirectShareIconLoaded(
            SelectableTargetInfo mTargetInfo, @Nullable Drawable icon, boolean notify) {
        if (icon != null && !mTargetInfo.hasDisplayIcon()) {
            mTargetInfo.getDisplayIconHolder().setDisplayIcon(icon);
            if (notify) {
                notifyDataSetChanged();
            }
        }
    }

    /**
     * Group application targets
     */
    @Override
    public void updateAlphabeticalList(boolean rebuildComplete, Runnable onCompleted) {
        if (getDisplayResolveInfoCount() == 0) {
            Log.d(TAG, "getDisplayResolveInfoCount() == 0");
            if (rebuildComplete) {
                markAppTargetsLoaded();
                onCompleted.run();
            }
            notifyDataSetChanged();
            return;
        }
        final ImmutableList<DisplayResolveInfo> displayList = getTargetsInCurrentDisplayList();

        mBgExecutor.execute(() -> {
            final List<DisplayResolveInfo> newList;
            try {
                Trace.beginSection("update-alphabetical-list");
                newList = updateList(displayList);
            } finally {
                Trace.endSection();
            }
            mMainExecutor.execute(() -> {
                mSortedList.clear();
                mSortedList.addAll(newList);
                markAppTargetsLoaded();
                notifyDataSetChanged();
                onCompleted.run();
            });
        });
    }

    private List<DisplayResolveInfo> updateList(List<DisplayResolveInfo> displayList) {
        final List<DisplayResolveInfo> allTargets =
                new ArrayList<>(displayList.size() + mCallerTargets.size());
        allTargets.addAll(displayList);
        allTargets.addAll(mCallerTargets);
        final DisplayResolveInfoAzInfoComparator
                comparator = new DisplayResolveInfoAzInfoComparator(mContext);
        loadMissingLabels(allTargets);

        // Consolidate multiple targets from same app.
        return allTargets
                .stream()
                .map(appTarget -> {
                    // Icon drawables are effectively cached per target info.
                    // Without cloning target infos, the same target info could be used
                    // for two different positions in the grid: once in the ranked
                    // targets row (from ResolverListAdapter#mDisplayList or
                    // #mCallerTargets, see #getItem()) and again in the all-app-target
                    // grid (copied from #mDisplayList and #mCallerTargets to
                    // #mSortedList).
                    // Using the same drawable for two list items would result in visual
                    // effects being applied to both simultaneously.
                    DisplayResolveInfo copy = appTarget.copy();
                    copy.getDisplayIconHolder().setDisplayIcon(null);
                    return copy;
                })
                .collect(Collectors.groupingBy(target ->
                        target.getResolvedComponentName().getPackageName()
                                + "#" + target.getDisplayLabel()
                                + '#' + target.getResolveInfo().userHandle.getIdentifier()
                ))
                .values()
                .stream()
                .map(appTargets ->
                        (appTargets.size() == 1)
                                ? appTargets.get(0)
                                : MultiDisplayResolveInfo.newMultiDisplayResolveInfo(
                                        appTargets))
                .sorted(comparator)
                .collect(Collectors.toList());
    }

    private void loadMissingLabels(List<DisplayResolveInfo> targets) {
        for (DisplayResolveInfo target: targets) {
            mTargetDataLoader.getOrLoadLabel(target);
        }
    }

    @Override
    public int getCount() {
        return getRankedTargetCount() + getAlphaTargetCount()
                + getSelectableServiceTargetCount() + getCallerTargetCount();
    }

    @Override
    public int getUnfilteredCount() {
        int appTargets = super.getUnfilteredCount();
        if (appTargets > mMaxRankedTargets) {
            // TODO: what does this condition mean?
            appTargets = appTargets + mMaxRankedTargets;
        }
        return appTargets + getSelectableServiceTargetCount() + getCallerTargetCount();
    }


    @Override
    public int getCallerTargetCount() {
        return mCallerTargets.size();
    }

    /**
     * Filter out placeholders and non-selectable service targets
     */
    @Override
    public int getSelectableServiceTargetCount() {
        int count = 0;
        for (TargetInfo info : mServiceTargets) {
            if (info.isSelectableTargetInfo()) {
                count++;
            }
        }
        return count;
    }

    private static boolean hasSendAction(Intent intent) {
        String action = intent.getAction();
        return Intent.ACTION_SEND.equals(action)
                || Intent.ACTION_SEND_MULTIPLE.equals(action);
    }

    @Override
    public int getServiceTargetCount() {
        if (hasSendAction(getTargetIntent()) && !ActivityManager.isLowRamDeviceStatic()) {
            return Math.min(mServiceTargets.size(), mMaxRankedTargets);
        }

        return 0;
    }

    @Override
    public int getAlphaTargetCount() {
        int groupedCount = mSortedList.size();
        int ungroupedCount = mCallerTargets.size() + getDisplayResolveInfoCount();
        return (ungroupedCount > mMaxRankedTargets) ? groupedCount : 0;
    }

    /**
     * Fetch ranked app target count
     */
    @Override
    public int getRankedTargetCount() {
        int spacesAvailable = mMaxRankedTargets - getCallerTargetCount();
        return Math.min(spacesAvailable, super.getCount());
    }

    /** Get all the {@link DisplayResolveInfo} data for our targets. */
    @Override
    public DisplayResolveInfo[] getDisplayResolveInfos() {
        int size = getDisplayResolveInfoCount();
        DisplayResolveInfo[] resolvedTargets = new DisplayResolveInfo[size];
        for (int i = 0; i < size; i++) {
            resolvedTargets[i] = getDisplayResolveInfo(i);
        }
        return resolvedTargets;
    }

    @Override
    public int getPositionTargetType(int position) {
        int offset = 0;

        final int serviceTargetCount = getServiceTargetCount();
        if (position < serviceTargetCount) {
            return TARGET_SERVICE;
        }
        offset += serviceTargetCount;

        final int callerTargetCount = getCallerTargetCount();
        if (position - offset < callerTargetCount) {
            return TARGET_CALLER;
        }
        offset += callerTargetCount;

        final int rankedTargetCount = getRankedTargetCount();
        if (position - offset < rankedTargetCount) {
            return TARGET_STANDARD;
        }
        offset += rankedTargetCount;

        final int standardTargetCount = getAlphaTargetCount();
        if (position - offset < standardTargetCount) {
            return TARGET_STANDARD_AZ;
        }

        return TARGET_BAD;
    }

    @Override
    public TargetInfo getItem(int position) {
        return targetInfoForPosition(position, true);
    }

    /**
     * Find target info for a given position.
     * Since ChooserActivity displays several sections of content, determine which
     * section provides this item.
     */
    @Override
    public TargetInfo targetInfoForPosition(int position, boolean filtered) {
        if (position == NO_POSITION) {
            return null;
        }

        int offset = 0;

        // Direct share targets
        final int serviceTargetCount = filtered ? getServiceTargetCount() :
                getSelectableServiceTargetCount();
        if (position < serviceTargetCount) {
            return mServiceTargets.get(position);
        }
        offset += serviceTargetCount;

        // Targets provided by calling app
        final int callerTargetCount = getCallerTargetCount();
        if (position - offset < callerTargetCount) {
            return mCallerTargets.get(position - offset);
        }
        offset += callerTargetCount;

        // Ranked standard app targets
        final int rankedTargetCount = getRankedTargetCount();
        if (position - offset < rankedTargetCount) {
            return filtered ? super.getItem(position - offset)
                    : getDisplayResolveInfo(position - offset);
        }
        offset += rankedTargetCount;

        // Alphabetical complete app target list.
        if (position - offset < getAlphaTargetCount() && !mSortedList.isEmpty()) {
            return mSortedList.get(position - offset);
        }

        return null;
    }

    // Check whether {@code dri} should be added into mDisplayList.
    private boolean shouldAddResolveInfo(DisplayResolveInfo dri) {
        // Checks if this info is already listed in callerTargets.
        for (TargetInfo existingInfo : mCallerTargets) {
            if (ResolveInfoHelpers.resolveInfoMatch(
                    dri.getResolveInfo(), existingInfo.getResolveInfo())) {
                return false;
            }
        }
        return true;
    }

    /**
     * Fetch surfaced direct share target info
     */
    @Override
    public List<TargetInfo> getSurfacedTargetInfo() {
        return mServiceTargets.subList(0,
                Math.min(mMaxRankedTargets, getSelectableServiceTargetCount()));
    }


    /**
     * Evaluate targets for inclusion in the direct share area. May not be included
     * if score is too low.
     */
    @Override
    public int addServiceResults(
            @Nullable DisplayResolveInfo origTarget,
            List<ChooserTarget> targets,
            boolean isShortcutResult,
            Map<ChooserTarget, ShortcutInfo> directShareToShortcutInfos,
            Map<ChooserTarget, AppTarget> directShareToAppTargets) {
        // Avoid inserting any potentially late results.
        if (isDirectTargetRowEmptyState()) {
            Log.d(TAG, "Direct target row is locked to the empty state.");
            return 0;
        }
        int addedCount = mShortcutSelectionLogic.addServiceResults(
                origTarget,
                getBaseScore(origTarget, isShortcutResult),
                targets,
                isShortcutResult,
                directShareToShortcutInfos,
                directShareToAppTargets,
                mContext.createContextAsUser(getUserHandle(), 0),
                getTargetIntent(),
                mReferrerFillInIntent,
                mMaxRankedTargets,
                mServiceTargets);
        if (addedCount > 0) {
            notifyDataSetChanged();
        }
        return addedCount;
    }

    /**
     * Copy direct targets from another ChooserListAdapter instance
     */
    @Override
    public void copyDirectTargetsFrom(ChooserListAdapter adapter) {
        if (adapter.isDirectTargetRowEmptyState()) {
            return;
        }

        mServiceTargets.clear();
        mServiceTargets.addAll(adapter.mServiceTargets);
    }

    /**
     * Reset direct targets
     */
    @Override
    public void resetDirectTargets() {
        createPlaceHolders();
        notifyDataSetChanged();
    }

    private boolean isDirectTargetRowEmptyState() {
        return (mServiceTargets.size() == 1) && mServiceTargets.get(0).isEmptyTargetInfo();
    }

    /**
     * Use the scoring system along with artificial boosts to create up to 4 distinct buckets:
     * <ol>
     *   <li>App-supplied targets
     *   <li>Shortcuts ranked via App Prediction Manager
     *   <li>Shortcuts ranked via legacy heuristics
     *   <li>Legacy direct share targets
     * </ol>
     */
    @Override
    public float getBaseScore(DisplayResolveInfo target, boolean isShortcutResult) {
        if (target == null) {
            return CALLER_TARGET_SCORE_BOOST;
        }
        float score = mAppTargetLoader.getScore(target);
        return isShortcutResult ? score * SHORTCUT_TARGET_SCORE_BOOST : score;
    }

    /**
     * Calling this marks service target loading complete, and will attempt to no longer
     * update the direct share area.
     */
    @Override
    public void completeServiceTargetLoading() {
        mServiceTargets.removeIf(o -> o.isPlaceHolderTargetInfo());
        if (mServiceTargets.isEmpty()) {
            mServiceTargets.add(NotSelectableTargetInfo.newEmptyTargetInfo());
            mEventLog.logSharesheetEmptyDirectShareRow();
        }
        notifyDataSetChanged();
    }

    @Override
    @MainThread
    protected void onComponentsSorted(boolean doPostProcessing) {
        if (doPostProcessing) {
            notifyDataSetChanged();
        }
    }

    @Override
    public ChooserAppTargetLoader getAppTargetLoader() {
        return mAppTargetLoader;
    }

    private class AppTargetLoader implements ChooserAppTargetLoader {
        private final ResolverAppTargetLoader mResolverAppTargetLoader;

        AppTargetLoader(ResolverAppTargetLoader resolverAppTargetLoader) {
            mResolverAppTargetLoader = resolverAppTargetLoader;
        }

        @Override
        public boolean rebuildList(boolean doPostProcessing) {
            mAnimationTracker.reset();
            mSortedList.clear();
            mAppTargetsReady = false;
            boolean result = mResolverAppTargetLoader.rebuildList(doPostProcessing);
            notifyDataSetChanged();
            return result;
        }

        @Override
        public float getScore(@NotNull DisplayResolveInfo target) {
            return mResolverAppTargetLoader.getScore(target);
        }

        @Override
        public void updateModel(@NotNull TargetInfo targetInfo) {
            mResolverAppTargetLoader.updateModel(targetInfo);
        }

        @Override
        public void updateChooserCounts(
                @NotNull String packageName,
                @NotNull String action,
                @NotNull UserHandle userHandle) {
            mResolverAppTargetLoader.updateChooserCounts(packageName, action, userHandle);
        }

        @Override
        public void destroy() {
            mResolverAppTargetLoader.destroy();
        }

        @Override
        @NotNull
        public ResolverListController getListController() {
            return mResolverAppTargetLoader.getListController();
        }

        @Override
        public void setAppTargetPredicate(@NotNull Predicate<DisplayResolveInfo> predicate) {
            mResolverAppTargetLoader.setAppTargetPredicate(predicate);
        }

        @Override
        public void setCallback(@NotNull ResolverAppTargetLoaderCallback callback) {
            mResolverAppTargetLoader.setCallback(callback);
        }

        @Override
        public void resetCallback() {
            mResolverAppTargetLoader.resetCallback();
        }
    }
}
