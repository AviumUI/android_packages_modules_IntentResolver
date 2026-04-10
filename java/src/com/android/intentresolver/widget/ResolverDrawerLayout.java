/*
 * Copyright (C) 2014 The Android Open Source Project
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


package com.android.intentresolver.widget;

import static android.content.res.Resources.ID_NULL;
import static android.service.chooser.Flags.interactiveChooser;

import static com.android.intentresolver.Flags.desktopUi;
import static com.android.intentresolver.Flags.fixResolverDrawerLayoutDismiss;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.metrics.LogMaker;
import android.os.Bundle;
import android.os.Parcel;
import android.os.Parcelable;
import android.util.AttributeSet;
import android.util.Log;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction;
import android.view.animation.AnimationUtils;
import android.widget.AbsListView;
import android.widget.OverScroller;

import androidx.annotation.IdRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.recyclerview.widget.RecyclerView;

import com.android.intentresolver.R;
import com.android.internal.logging.MetricsLogger;
import com.android.internal.logging.nano.MetricsProto.MetricsEvent;

public class ResolverDrawerLayout extends ViewGroup {
    private static final String TAG = "ResolverDrawerLayout";
    private static final int NOT_SET = -1;
    private MetricsLogger mMetricsLogger;

    /**
     * Max width of the whole drawer layout
     */
    private int mMaxWidth;

    /**
     * Max total visible height of views not marked always-show when in the closed/initial state
     */
    private int mMaxCollapsedHeight;

    private int mReservedCollapsedTopSpace;

    /**
     * Move views down from the top by this much in px.
     * The value is in range [0, {@link #mCollapsibleHeight}] where 0 means that no content is
     * pushed off-screen (the drawer is expanded) and {link #mCollapsibleHeight} means that the
     * maximum amount of allowed space is pushed off the screen (the drawer is collapsed).
     */
    private float mCollapseOffset;

    /**
     * Track fractions of pixels from drag calculations. Without this, the view offsets get
     * out of sync due to frequently dropping fractions of a pixel from '(int) dy' casts.
     */
    private float mDragRemainder = 0.0f;
    /** The total height of the drawer (not the view! i.e. the visible drawer) */
    private int mHeightUsed;
    /** A portion of the drawer total height {@link #mHeightUsed} that can be pushed off-screen. */
    private int mCollapsibleHeight;
    /**
     * A portion of the drawer total height {@link #mHeightUsed} that can not be pushed off-screen.
     */
    private int mAlwaysShowHeight;

    /**
     * A portion of the drawer height that should remain visible when the drawer is collapsed. Note
     * that this is one of several values that determine what the visible height should be. The
     * others are {@link #mAlwaysShowHeight} and {@link #mMaxCollapsedHeight}.
     * Depending on the available vertical space, this value can be reduced by
     * the value of {@link #mReservedCollapsedTopSpace}.
     */
    private int mCollapsibleHeightReserved;

    private boolean mShowAtTop;
    @IdRes
    private int mIgnoreOffsetTopLimitViewId = ID_NULL;

    private boolean mIsDragging;
    private boolean mOpenOnClick;
    private boolean mOpenOnLayout;
    private boolean mDismissOnScrollerFinished;
    private final int mTouchSlop;
    private final float mMinFlingVelocity;
    private final OverScroller mScroller;
    private final VelocityTracker mVelocityTracker;

    private Drawable mScrollIndicatorDrawable;

    private OnDismissedListener mOnDismissedListener;
    private RunOnDismissedListener mRunOnDismissedListener;
    private OnExpandedChangedListener mOnExpandedChangedListener;

    private boolean mDismissLocked;

    private float mInitialTouchX;
    private float mInitialTouchY;
    private float mLastTouchY;
    private int mActivePointerId = MotionEvent.INVALID_POINTER_ID;

    private final Rect mTempRect = new Rect();

    private AbsListView mNestedListChild;
    private RecyclerView mNestedRecyclerChild;

    @Nullable
    private Runnable mOnInteractedListener;

    @Nullable
    private final ScrollablePreviewFlingLogicDelegate mFlingLogicDelegate;

    private static final CollapsibleHeightReservedDelegate
            sDefaultCollapsibleHeightReservedDelegate =
                    (drawer, l, t, r, b, offset) -> offset;

    private CollapsibleHeightReservedDelegate mCollapsibleHeightReservedDelegate =
            sDefaultCollapsibleHeightReservedDelegate;

    private final ViewTreeObserver.OnTouchModeChangeListener mTouchModeChangeListener =
            isInTouchMode -> {
                if (!isInTouchMode && hasFocus() && isDescendantClipped(getFocusedChild())) {
                    smoothScrollTo(0, 0);
                }
            };

    public ResolverDrawerLayout(Context context) {
        this(context, null);
    }

    public ResolverDrawerLayout(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public ResolverDrawerLayout(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);

        final TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.ResolverDrawerLayout,
                defStyleAttr, 0);
        mMaxWidth = a.getDimensionPixelSize(R.styleable.ResolverDrawerLayout_android_maxWidth, -1);
        mMaxCollapsedHeight = a.getDimensionPixelSize(
                R.styleable.ResolverDrawerLayout_maxCollapsedHeight, 0);
        mShowAtTop = a.getBoolean(R.styleable.ResolverDrawerLayout_showAtTop, false);
        if (a.hasValue(R.styleable.ResolverDrawerLayout_ignoreOffsetTopLimit)) {
            mIgnoreOffsetTopLimitViewId = a.getResourceId(
                    R.styleable.ResolverDrawerLayout_ignoreOffsetTopLimit, ID_NULL);
        }
        mFlingLogicDelegate =
                a.getBoolean(
                        R.styleable.ResolverDrawerLayout_useScrollablePreviewNestedFlingLogic,
                        false)
                    ? new ScrollablePreviewFlingLogicDelegate() {}
                    : null;
        a.recycle();

        mScrollIndicatorDrawable = mContext.getDrawable(
                com.android.internal.R.drawable.scroll_indicator_material);

        mScroller = new OverScroller(context, AnimationUtils.loadInterpolator(context,
                android.R.interpolator.decelerate_quint));
        mVelocityTracker = VelocityTracker.obtain();

        final ViewConfiguration vc = ViewConfiguration.get(context);
        mTouchSlop = vc.getScaledTouchSlop();
        mMinFlingVelocity = vc.getScaledMinimumFlingVelocity();

        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    /**
     * Dynamically set the max collapsed height. Note this also updates the small collapsed
     * height if it wasn't specified explicitly.
     */
    public void setMaxCollapsedHeight(int heightInPixels) {
        if (heightInPixels == mMaxCollapsedHeight) {
            return;
        }
        mMaxCollapsedHeight = heightInPixels;
        requestLayout();
    }

    /**
     * Reserved space above the top of the drawer for a collapsed drawer. Setting this value may
     * reduce the effect of {@link #mCollapsibleHeightReserved} when the view doesn't have
     * enough vertical space to satisfy both this restriction and that of
     * {@link #mCollapsibleHeight}.
     */
    public void setReservedCollapsedTopSpace(int reservedCollapsedTopSpace) {
        if (reservedCollapsedTopSpace < 0) {
            Log.wtf(TAG,
                    "setReservedCollapsedTopSpace; unsupported value: "
                            + reservedCollapsedTopSpace);
            reservedCollapsedTopSpace = 0;
        }
        if (mReservedCollapsedTopSpace != reservedCollapsedTopSpace) {
            mReservedCollapsedTopSpace = reservedCollapsedTopSpace;
            requestLayout();
        }
    }

    public boolean isExpanded() {
        return mCollapseOffset == 0;
    }

    private boolean isCollapsed() {
        return mCollapseOffset == mCollapsibleHeight;
    }

    /**
     * @return The drawer's top coordinate when it is collapsed.
     */
    public int getCollapsedTop() {
        return calculateDrawerTop(getHeight(), mHeightUsed, mCollapsibleHeight);
    }

    public void setShowAtTop(boolean showOnTop) {
        if (mShowAtTop != showOnTop) {
            mShowAtTop = showOnTop;
            requestLayout();
        }
    }

    public boolean getShowAtTop() {
        return mShowAtTop;
    }

    /** Expand the drawer **/
    public void expand(boolean animate) {
        setCollapsed(false, animate);
    }

    /** Collapse the drawer */
    public void collapse(boolean animate) {
        setCollapsed(true, animate);
    }

    private void setCollapsed(boolean collapsed, boolean animate) {
        if (!isLaidOut()) {
            mOpenOnLayout = !collapsed;
        } else if (!isDragging()) {
            if (animate) {
                smoothScrollTo(collapsed ? mCollapsibleHeight : 0, 0);
            } else {
                performDrag(collapsed ? mCollapsibleHeight - mCollapseOffset : -mCollapseOffset);
            }
        }
    }

    /**
     * Set collapsible height calculation delegate. The delegate will be invoked on layout pass
     * and the returned value will be used as the collapsible height reserved value
     * ({@link #setCollapsibleHeightReserved(int)}).
     */
    public void setCollapsibleHeightReservedDelegate(
            @Nullable CollapsibleHeightReservedDelegate delegate) {
        mCollapsibleHeightReservedDelegate = delegate == null
                ? sDefaultCollapsibleHeightReservedDelegate
                : delegate;
    }

    public void setOnInteractedListener(@Nullable Runnable listener) {
        mOnInteractedListener = listener;
    }

    private void notifyInteracted() {
        if (mOnInteractedListener != null) {
            mOnInteractedListener.run();
        }
    }

    public void setCollapsibleHeightReserved(int heightPixels) {
        final int oldReserved = mCollapsibleHeightReserved;
        if (heightPixels < 0) {
            Log.wtf(
                    TAG,
                    "setCollapsibleHeightReserved; unsupported value: " + heightPixels);
            heightPixels = 0;
        }
        mCollapsibleHeightReserved = heightPixels;
        if (oldReserved != mCollapsibleHeightReserved) {
            if (!isInLayout()) {
                requestLayout();
            }
        }

        final boolean wasCollapsed = isCollapsed();
        final int oldCollapsibleHeight = updateCollapsibleHeight();
        if (interactiveChooser()) {
            if (!isDragging() && oldCollapsibleHeight != mCollapsibleHeight) {
                final boolean isExpandedOld = isExpanded();
                float newCollapseOffset = constrainCollapseOffset(mCollapseOffset, wasCollapsed);
                final boolean isExpandedNew = isExpanded();
                if (isExpandedOld != isExpandedNew) {
                    if (isInLayout()) {
                        post(() -> onExpandedChanged(isExpandedNew));
                    } else {
                        onExpandedChanged(isExpandedNew);
                    }
                }
                if (newCollapseOffset == mCollapseOffset) {
                    return;
                }
                if (isInLayout()) {
                    mCollapseOffset = newCollapseOffset;
                } else {
                    smoothScrollTo((int) newCollapseOffset, 0);
                }
            }
        } else {
            final int dReserved = mCollapsibleHeightReserved - oldReserved;
            if (dReserved != 0 && mIsDragging) {
                mLastTouchY -= dReserved;
            }

            if (updateCollapseOffset(oldCollapsibleHeight, !isDragging())) {
                return;
            }
        }

        if (!isInLayout()) {
            invalidate();
        }
    }

    /**
     * Sets max drawer width.
     */
    public void setMaxWidth(int maxWidth) {
        if (mMaxWidth != maxWidth) {
            mMaxWidth = maxWidth;
            requestLayout();
        }
    }

    public void setDismissLocked(boolean locked) {
        mDismissLocked = locked;
    }

    private boolean isMoving() {
        return mIsDragging || !mScroller.isFinished();
    }

    public boolean isDragging() {
        return mIsDragging || getNestedScrollAxes() == SCROLL_AXIS_VERTICAL;
    }

    private boolean updateCollapseOffset(int oldCollapsibleHeight, boolean remainClosed) {
        if (oldCollapsibleHeight == mCollapsibleHeight) {
            return false;
        }

        if (getShowAtTop()) {
            // Keep the drawer fully open.
            setCollapseOffset(0);
            return false;
        }

        if (isLaidOut()) {
            final boolean isExpandedOld = isExpanded();
            if (remainClosed && (oldCollapsibleHeight < mCollapsibleHeight
                    && mCollapseOffset == oldCollapsibleHeight)) {
                // Stay closed even at the new height.
                setCollapseOffset(mCollapsibleHeight);
            } else {
                setCollapseOffset(Math.min(mCollapseOffset, mCollapsibleHeight));
            }
            final boolean isExpandedNew = isExpanded();
            if (isExpandedOld != isExpandedNew) {
                if (isInLayout()) {
                    post(() -> onExpandedChanged(isExpandedNew));
                } else {
                    onExpandedChanged(isExpandedNew);
                }
            }
        } else {
            // Start out collapsed at first unless we restored state for otherwise
            setCollapseOffset(mOpenOnLayout ? 0 : mCollapsibleHeight);
        }
        return true;
    }

    private void setCollapseOffset(float collapseOffset) {
        if (mCollapseOffset != collapseOffset) {
            mCollapseOffset = collapseOffset;
            if (!isInLayout()) {
                requestLayout();
            }
        }
    }

    private float constrainCollapseOffset(float collapseOffset, boolean wasCollapsed) {
        if (getShowAtTop()) {
            // Keep the drawer fully open.
            return 0f;
        }

        float newCollapseOffset;
        if (isLaidOut()) {
            if (wasCollapsed) {
                // Stay closed even at the new height.
                newCollapseOffset = mCollapsibleHeight;
            } else {
                newCollapseOffset = Math.min(collapseOffset, mCollapsibleHeight);
            }
        } else {
            // Start out collapsed at first unless we restored state for otherwise
            newCollapseOffset = mOpenOnLayout ? 0 : mCollapsibleHeight;
        }
        return newCollapseOffset;
    }

    private int getMaxCollapsedHeight() {
        return mMaxCollapsedHeight + mCollapsibleHeightReserved;
    }

    public void setOnDismissedListener(OnDismissedListener listener) {
        mOnDismissedListener = listener;
    }

    private boolean isDismissable() {
        return mOnDismissedListener != null && !mDismissLocked;
    }

    public void setOnExpandedChangedListener(OnExpandedChangedListener listener) {
        mOnExpandedChangedListener = listener;
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        final int action = ev.getActionMasked();

        if (action == MotionEvent.ACTION_DOWN) {
            mVelocityTracker.clear();
        }

        mVelocityTracker.addMovement(ev);

        switch (action) {
            case MotionEvent.ACTION_DOWN: {
                final float x = ev.getX();
                final float y = ev.getY();
                mInitialTouchX = x;
                mInitialTouchY = mLastTouchY = y;
                mOpenOnClick = isListChildUnderClipped(x, y) && mCollapseOffset > 0;
            }
            break;

            case MotionEvent.ACTION_MOVE: {
                final float x = ev.getX();
                final float y = ev.getY();
                final float dy = y - mInitialTouchY;
                if (Math.abs(dy) > mTouchSlop && findChildUnder(x, y) != null &&
                        (getNestedScrollAxes() & SCROLL_AXIS_VERTICAL) == 0) {
                    mActivePointerId = ev.getPointerId(0);
                    mIsDragging = true;
                    mLastTouchY = Math.max(mLastTouchY - mTouchSlop,
                            Math.min(mLastTouchY + dy, mLastTouchY + mTouchSlop));
                }
            }
            break;

            case MotionEvent.ACTION_POINTER_UP: {
                onSecondaryPointerUp(ev);
            }
            break;

            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_UP: {
                resetTouch();
            }
            break;
        }

        if (mIsDragging) {
            abortAnimation();
        }
        return mIsDragging || mOpenOnClick;
    }

    private boolean isNestedListChildScrolled() {
        return  mNestedListChild != null
                && mNestedListChild.getChildCount() > 0
                && (mNestedListChild.getFirstVisiblePosition() > 0
                        || mNestedListChild.getChildAt(0).getTop() < 0);
    }

    private boolean isNestedRecyclerChildScrolled() {
        if (mNestedRecyclerChild != null && mNestedRecyclerChild.getChildCount() > 0) {
            final RecyclerView.ViewHolder vh =
                    mNestedRecyclerChild.findViewHolderForAdapterPosition(0);
            return vh == null || vh.itemView.getTop() < 0;
        }
        return false;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        final int action = ev.getActionMasked();

        mVelocityTracker.addMovement(ev);

        boolean handled = false;
        switch (action) {
            case MotionEvent.ACTION_DOWN: {
                final float x = ev.getX();
                final float y = ev.getY();
                mInitialTouchX = x;
                mInitialTouchY = mLastTouchY = y;
                mActivePointerId = ev.getPointerId(0);
                final boolean hitView = findChildUnder(mInitialTouchX, mInitialTouchY) != null;
                handled = isDismissable() || mCollapsibleHeight > 0;
                mIsDragging = hitView && handled;
                abortAnimation();
            }
            break;

            case MotionEvent.ACTION_MOVE: {
                int index = ev.findPointerIndex(mActivePointerId);
                if (index < 0) {
                    Log.e(TAG, "Bad pointer id " + mActivePointerId + ", resetting");
                    index = 0;
                    mActivePointerId = ev.getPointerId(0);
                    mInitialTouchX = ev.getX();
                    mInitialTouchY = mLastTouchY = ev.getY();
                }
                final float x = ev.getX(index);
                final float y = ev.getY(index);
                if (!mIsDragging) {
                    final float dy = y - mInitialTouchY;
                    if (Math.abs(dy) > mTouchSlop && findChildUnder(x, y) != null) {
                        handled = true;
                        mIsDragging = true;
                        mLastTouchY = Math.max(
                                mLastTouchY - mTouchSlop,
                                Math.min(mLastTouchY + dy, mLastTouchY + mTouchSlop));
                    }
                }
                if (mIsDragging) {
                    final float dy = y - mLastTouchY;
                    if (dy > 0 && isNestedListChildScrolled()) {
                        mNestedListChild.smoothScrollBy((int) -dy, 0);
                    } else if (dy > 0 && isNestedRecyclerChildScrolled()) {
                        mNestedRecyclerChild.scrollBy(0, (int) -dy);
                    } else {
                        performDrag(dy);
                    }
                }
                mLastTouchY = y;
            }
            break;

            case MotionEvent.ACTION_POINTER_DOWN: {
                final int pointerIndex = ev.getActionIndex();
                mActivePointerId = ev.getPointerId(pointerIndex);
                mInitialTouchX = ev.getX(pointerIndex);
                mInitialTouchY = mLastTouchY = ev.getY(pointerIndex);
            }
            break;

            case MotionEvent.ACTION_POINTER_UP: {
                onSecondaryPointerUp(ev);
            }
            break;

            case MotionEvent.ACTION_UP: {
                final boolean wasDragging = mIsDragging;
                mIsDragging = false;
                if (!wasDragging && findChildUnder(mInitialTouchX, mInitialTouchY) == null &&
                        findChildUnder(ev.getX(), ev.getY()) == null) {
                    if (isDismissable()) {
                        dispatchOnDismissed();
                        resetTouch();
                        return true;
                    }
                }
                if (mOpenOnClick && Math.abs(ev.getX() - mInitialTouchX) < mTouchSlop &&
                        Math.abs(ev.getY() - mInitialTouchY) < mTouchSlop) {
                    smoothScrollTo(0, 0);
                    return true;
                }
                mVelocityTracker.computeCurrentVelocity(1000);
                final float yvel = mVelocityTracker.getYVelocity(mActivePointerId);
                if (Math.abs(yvel) > mMinFlingVelocity) {
                    if (getShowAtTop()) {
                        if (isDismissable() && yvel < 0) {
                            abortAnimation();
                            postOnDismissed();
                        } else {
                            smoothScrollTo(yvel < 0 ? 0 : mCollapsibleHeight, yvel);
                        }
                    } else {
                        if (isDismissable()
                                && yvel > 0 && mCollapseOffset > mCollapsibleHeight) {
                            dismiss(yvel);
                        } else {
                            scrollNestedScrollableChildBackToTop();
                            smoothScrollTo(yvel < 0 ? 0 : mCollapsibleHeight, yvel);
                        }
                    }
                } else {
                    smoothScrollTo(
                            mCollapseOffset < mCollapsibleHeight / 2 ? 0 : mCollapsibleHeight, 0);
                }
                resetTouch();
            }
            break;

            case MotionEvent.ACTION_CANCEL: {
                if (mIsDragging) {
                    smoothScrollTo(
                            mCollapseOffset < mCollapsibleHeight / 2 ? 0 : mCollapsibleHeight, 0);
                }
                resetTouch();
                return true;
            }
        }

        return handled;
    }

    /**
     * Scroll nested scrollable child back to top if it has been scrolled.
     */
    public void scrollNestedScrollableChildBackToTop() {
        if (isNestedListChildScrolled()) {
            mNestedListChild.smoothScrollToPosition(0);
        } else if (isNestedRecyclerChildScrolled()) {
            mNestedRecyclerChild.smoothScrollToPosition(0);
        }
    }

    private void onSecondaryPointerUp(MotionEvent ev) {
        final int pointerIndex = ev.getActionIndex();
        final int pointerId = ev.getPointerId(pointerIndex);
        if (pointerId == mActivePointerId) {
            // This was our active pointer going up. Choose a new
            // active pointer and adjust accordingly.
            final int newPointerIndex = pointerIndex == 0 ? 1 : 0;
            mInitialTouchX = ev.getX(newPointerIndex);
            mInitialTouchY = mLastTouchY = ev.getY(newPointerIndex);
            mActivePointerId = ev.getPointerId(newPointerIndex);
        }
    }

    private void resetTouch() {
        mActivePointerId = MotionEvent.INVALID_POINTER_ID;
        mIsDragging = false;
        mOpenOnClick = false;
        mInitialTouchX = mInitialTouchY = mLastTouchY = 0;
        mVelocityTracker.clear();
    }

    /**
     * Starts the drawer slide-out animation. The on dismissed listener, if set, will be called when
     * the animation is complete.
     * @see #setOnDismissedListener
     */
    public void dismiss() {
        dismiss(0f);
    }

    private void dismiss(float velocityY) {
        boolean isScrolling = smoothScrollTo(mHeightUsed, velocityY, 200);
        mDismissOnScrollerFinished = true;
        if (fixResolverDrawerLayoutDismiss() && !isScrolling) {
            postOnDismissed();
        }
    }

    private void postOnDismissed() {
        mRunOnDismissedListener = new RunOnDismissedListener();
        post(mRunOnDismissedListener);
    }

    @Override
    public void computeScroll() {
        super.computeScroll();
        if (mScroller.computeScrollOffset()) {
            final boolean keepGoing = !mScroller.isFinished();
            performDrag(mScroller.getCurrY() - mCollapseOffset);
            if (keepGoing) {
                postInvalidateOnAnimation();
            } else if (mDismissOnScrollerFinished && mOnDismissedListener != null) {
                postOnDismissed();
            }
        }
    }

    private void abortAnimation() {
        mScroller.abortAnimation();
        mRunOnDismissedListener = null;
        mDismissOnScrollerFinished = false;
    }

    private float performDrag(float dy) {
        if (getShowAtTop()) {
            return 0;
        }
        if (isDragging()) {
            notifyInteracted();
        }

        float newPos = Math.max(0, Math.min(mCollapseOffset + dy, mHeightUsed));
        if (interactiveChooser() && !isDragging() && !mDismissOnScrollerFinished) {
            // If not dragging and not dismissing, watch out for changed constraints
            newPos = constrainCollapseOffset(newPos, false);
        }
        if (newPos != mCollapseOffset) {
            dy = newPos - mCollapseOffset;

            mDragRemainder += dy - (int) dy;
            if (mDragRemainder >= 1.0f) {
                mDragRemainder -= 1.0f;
                dy += 1.0f;
            } else if (mDragRemainder <= -1.0f) {
                mDragRemainder += 1.0f;
                dy -= 1.0f;
            }

            boolean isIgnoreOffsetLimitSet = false;
            int ignoreOffsetLimit = 0;
            View ignoreOffsetLimitView = findIgnoreOffsetLimitView();
            if (ignoreOffsetLimitView != null) {
                LayoutParams lp = (LayoutParams) ignoreOffsetLimitView.getLayoutParams();
                ignoreOffsetLimit = ignoreOffsetLimitView.getBottom() + lp.bottomMargin;
                isIgnoreOffsetLimitSet = true;
            }
            final int childCount = getChildCount();
            for (int i = 0; i < childCount; i++) {
                final View child = getChildAt(i);
                if (child.getVisibility() == View.GONE) {
                    continue;
                }
                final LayoutParams lp = (LayoutParams) child.getLayoutParams();
                if (!lp.ignoreOffset) {
                    child.offsetTopAndBottom((int) dy);
                } else if (isIgnoreOffsetLimitSet) {
                    int top = child.getTop();
                    int targetTop = Math.max(
                            (int) (ignoreOffsetLimit + lp.topMargin + dy),
                            lp.mFixedTop);
                    if (top != targetTop) {
                        child.offsetTopAndBottom(targetTop - top);
                    }
                    ignoreOffsetLimit = child.getBottom() + lp.bottomMargin;
                }
            }
            final boolean isExpandedOld = isExpanded();
            mCollapseOffset = newPos;
            final boolean isExpandedNew = isExpanded();
            if (isExpandedOld != isExpandedNew) {
                onExpandedChanged(isExpandedNew);
                getMetricsLogger().write(
                        new LogMaker(MetricsEvent.ACTION_SHARESHEET_COLLAPSED_CHANGED)
                        .setSubtype(isExpandedNew ? 0 : 1));
            }
            onScrollChanged(0, (int) newPos, 0, (int) (newPos - dy));
            postInvalidateOnAnimation();
            return dy;
        }
        return 0;
    }

    private void onExpandedChanged(boolean isExpanded) {
        notifyViewAccessibilityStateChangedIfNeeded(
                AccessibilityEvent.CONTENT_CHANGE_TYPE_UNDEFINED);

        if (mScrollIndicatorDrawable != null) {
            setWillNotDraw(isExpanded);
        }

        if (mOnExpandedChangedListener != null) {
            mOnExpandedChangedListener.onExpandedChanged(isExpanded);
        }
    }

    void dispatchOnDismissed() {
        if (mOnDismissedListener != null) {
            mOnDismissedListener.onDismissed();
        }
        if (mRunOnDismissedListener != null) {
            removeCallbacks(mRunOnDismissedListener);
            mRunOnDismissedListener = null;
        }
    }

    private boolean smoothScrollTo(int yOffset, float velocity) {
        return smoothScrollTo(yOffset, velocity, NOT_SET);
    }

    private boolean smoothScrollTo(int yOffset, float velocity, int durationMs) {
        abortAnimation();
        final int sy = (int) mCollapseOffset;
        int dy = yOffset - sy;
        if (dy == 0) {
            return false;
        }

        if (durationMs == NOT_SET) {
            durationMs = computeScrollDurationMs(dy, velocity);
        }

        mScroller.startScroll(0, sy, 0, dy, durationMs);
        postInvalidateOnAnimation();
        return true;
    }

    private int computeScrollDurationMs(int dy, float velocity) {
        final int height = getHeight();
        final int halfHeight = height / 2;
        final float distanceRatio = Math.min(1f, ((float) Math.abs(dy)) / height);
        final float distance = halfHeight + halfHeight *
                distanceInfluenceForSnapDuration(distanceRatio);
        velocity = Math.abs(velocity);
        int durationMs = 0;
        if (velocity > 0) {
            durationMs = 4 * Math.round(1000 * Math.abs(distance / velocity));
        } else {
            final float pageDelta = (float) Math.abs(dy) / height;
            durationMs = (int) ((pageDelta + 1) * 100);
        }
        durationMs = Math.min(durationMs, 300);
        return durationMs;
    }

    private float distanceInfluenceForSnapDuration(float f) {
        f -= 0.5f; // center the values about 0.
        f *= 0.3f * Math.PI / 2.0f;
        return (float) Math.sin(f);
    }

    /**
     * Note: this method doesn't take Z into account for overlapping views
     * since it is only used in contexts where this doesn't affect the outcome.
     */
    private View findChildUnder(float x, float y) {
        return findChildUnder(this, x, y);
    }

    private static View findChildUnder(ViewGroup parent, float x, float y) {
        final int childCount = parent.getChildCount();
        for (int i = childCount - 1; i >= 0; i--) {
            final View child = parent.getChildAt(i);
            if (isChildUnder(child, x, y)) {
                return child;
            }
        }
        return null;
    }

    private View findListChildUnder(float x, float y) {
        View v = findChildUnder(x, y);
        while (v != null) {
            x -= v.getX();
            y -= v.getY();
            if (v instanceof AbsListView) {
                // One more after this.
                return findChildUnder((ViewGroup) v, x, y);
            }
            v = v instanceof ViewGroup ? findChildUnder((ViewGroup) v, x, y) : null;
        }
        return v;
    }

    /**
     * This only checks clipping along the bottom edge.
     */
    private boolean isListChildUnderClipped(float x, float y) {
        final View listChild = findListChildUnder(x, y);
        return listChild != null && isDescendantClipped(listChild);
    }

    private boolean isDescendantClipped(View child) {
        mTempRect.set(0, 0, child.getWidth(), child.getHeight());
        offsetDescendantRectToMyCoords(child, mTempRect);
        View directChild;
        if (child.getParent() == this) {
            directChild = child;
        } else {
            View v = child;
            ViewParent p = child.getParent();
            while (p != this) {
                v = (View) p;
                p = v.getParent();
            }
            directChild = v;
        }

        // ResolverDrawerLayout lays out vertically in child order;
        // the next view and forward is what to check against.
        int clipEdge = getHeight() - getPaddingBottom();
        final int childCount = getChildCount();
        for (int i = indexOfChild(directChild) + 1; i < childCount; i++) {
            final View nextChild = getChildAt(i);
            if (nextChild.getVisibility() == GONE) {
                continue;
            }
            clipEdge = Math.min(clipEdge, nextChild.getTop());
        }
        return mTempRect.bottom > clipEdge;
    }

    private static boolean isChildUnder(View child, float x, float y) {
        final float left = child.getX();
        final float top = child.getY();
        final float right = left + child.getWidth();
        final float bottom = top + child.getHeight();
        return x >= left && y >= top && x < right && y < bottom;
    }

    @Override
    public void requestChildFocus(View child, View focused) {
        super.requestChildFocus(child, focused);
        if (!isInTouchMode() && isDescendantClipped(focused)) {
            smoothScrollTo(0, 0);
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnTouchModeChangeListener(mTouchModeChangeListener);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        getViewTreeObserver().removeOnTouchModeChangeListener(mTouchModeChangeListener);
        abortAnimation();
    }

    @Override
    public boolean onStartNestedScroll(View child, View target, int nestedScrollAxes) {
        if ((nestedScrollAxes & View.SCROLL_AXIS_VERTICAL) != 0) {
            if (target instanceof AbsListView) {
                mNestedListChild = (AbsListView) target;
            }
            if (target instanceof RecyclerView) {
                mNestedRecyclerChild = (RecyclerView) target;
            }
            abortAnimation();
            return true;
        }
        return false;
    }

    @Override
    public void onNestedScrollAccepted(View child, View target, int axes) {
        super.onNestedScrollAccepted(child, target, axes);
    }

    @Override
    public void onStopNestedScroll(View child) {
        super.onStopNestedScroll(child);
        if (mScroller.isFinished()) {
            smoothScrollTo(mCollapseOffset < mCollapsibleHeight / 2 ? 0 : mCollapsibleHeight, 0);
        }
    }

    @Override
    public void onNestedScroll(View target, int dxConsumed, int dyConsumed,
            int dxUnconsumed, int dyUnconsumed) {
        if (dyUnconsumed < 0) {
            performDrag(-dyUnconsumed);
        }
    }

    @Override
    public void onNestedPreScroll(View target, int dx, int dy, int[] consumed) {
        if (dy > 0) {
            consumed[1] = (int) -performDrag(-dy);
        }
    }

    @Override
    public boolean onNestedPreFling(View target, float velocityX, float velocityY) {
        if (mFlingLogicDelegate != null) {
            return mFlingLogicDelegate.onNestedPreFling(this, target, velocityX, velocityY);
        }
        if (!getShowAtTop() && velocityY > mMinFlingVelocity && !isExpanded()) {
            smoothScrollTo(0, velocityY);
            return true;
        }
        return false;
    }

    @Override
    public boolean onNestedFling(View target, float velocityX, float velocityY, boolean consumed) {
        if (mFlingLogicDelegate != null) {
            return mFlingLogicDelegate.onNestedFling(this, target, velocityX, velocityY, consumed);
        }
        // TODO: find a more suitable way to fix it.
        //  RecyclerView started reporting `consumed` as true whenever a scrolling is enabled,
        //  previously the value was based on whether the fling can be performed in given direction
        //  i.e. whether it is at the top or at the bottom. isRecyclerViewAtTheTop method is a
        //  workaround that restores the legacy functionality.
        boolean shouldConsume = (Math.abs(velocityY) > mMinFlingVelocity)
                && (!consumed || (velocityY < 0 && isRecyclerViewAtTheTop(target)));
        if (shouldConsume) {
            if (getShowAtTop()) {
                if (isDismissable() && velocityY > 0) {
                    abortAnimation();
                    postOnDismissed();
                } else {
                    smoothScrollTo(velocityY < 0 ? mCollapsibleHeight : 0, velocityY);
                }
            } else {
                if (isDismissable()
                        && velocityY < 0 && mCollapseOffset > mCollapsibleHeight) {
                    dismiss(velocityY);
                } else {
                    smoothScrollTo(velocityY > 0 ? 0 : mCollapsibleHeight, velocityY);
                }
            }
            return true;
        }
        return false;
    }

    private static boolean isRecyclerViewAtTheTop(View target) {
        // TODO: there's a very similar functionality in #isNestedRecyclerChildScrolled(),
        //  consolidate the two.
        if (!(target instanceof RecyclerView)) {
            return false;
        }
        RecyclerView recyclerView = (RecyclerView) target;
        if (recyclerView.getChildCount() == 0) {
            return true;
        }
        View firstChild = recyclerView.getChildAt(0);
        return recyclerView.getChildAdapterPosition(firstChild) == 0
                && firstChild.getTop() >= recyclerView.getPaddingTop();
    }

    private static boolean isFlingTargetAtTop(View target) {
        if (target instanceof TargetListScrollStateQuery targetListParent) {
            return targetListParent.isAtTop();
        }
        return false;
    }

    private boolean performAccessibilityActionCommon(int action) {
        switch (action) {
            case AccessibilityNodeInfo.ACTION_SCROLL_FORWARD:
            case AccessibilityNodeInfo.ACTION_EXPAND:
            case android.R.id.accessibilityActionScrollDown:
                if (mCollapseOffset != 0) {
                    smoothScrollTo(0, 0);
                    return true;
                }
                break;
            case AccessibilityNodeInfo.ACTION_COLLAPSE:
                if (mCollapseOffset < mCollapsibleHeight) {
                    smoothScrollTo(mCollapsibleHeight, 0);
                    return true;
                }
                break;
            case AccessibilityNodeInfo.ACTION_DISMISS:
                if ((mCollapseOffset < mHeightUsed) && isDismissable()) {
                    dismiss();
                    return true;
                }
                break;
        }

        return false;
    }

    @Override
    public boolean onNestedPrePerformAccessibilityAction(View target, int action, Bundle args) {
        if (super.onNestedPrePerformAccessibilityAction(target, action, args)) {
            return true;
        }

        return performAccessibilityActionCommon(action);
    }

    @Override
    public CharSequence getAccessibilityClassName() {
        // Since we support scrolling, make this ViewGroup look like a
        // ScrollView. This is kind of a hack until we have support for
        // specifying auto-scroll behavior.
        return android.widget.ScrollView.class.getName();
    }

    @Override
    public void onInitializeAccessibilityNodeInfoInternal(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfoInternal(info);

        if (isEnabled()) {
            if (mCollapseOffset != 0) {
                info.addAction(AccessibilityAction.ACTION_SCROLL_FORWARD);
                info.addAction(AccessibilityAction.ACTION_EXPAND);
                info.addAction(AccessibilityAction.ACTION_SCROLL_DOWN);
                info.setScrollable(true);
            }
            if ((mCollapseOffset < mHeightUsed)
                    && ((mCollapseOffset < mCollapsibleHeight) || isDismissable())) {
                info.addAction(AccessibilityAction.ACTION_SCROLL_UP);
                info.setScrollable(true);
            }
            if (mCollapseOffset < mCollapsibleHeight) {
                info.addAction(AccessibilityAction.ACTION_COLLAPSE);
            }
            if (mCollapseOffset < mHeightUsed && isDismissable()) {
                info.addAction(AccessibilityAction.ACTION_DISMISS);
            }
        }

        // This view should never get accessibility focus, but it's interactive
        // via nested scrolling, so we can't hide it completely.
        info.removeAction(AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS);
    }

    @Override
    public boolean performAccessibilityActionInternal(int action, Bundle arguments) {
        if (action == AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS.getId()) {
            // This view should never get accessibility focus.
            return false;
        }

        if (super.performAccessibilityActionInternal(action, arguments)) {
            return true;
        }

        return performAccessibilityActionCommon(action);
    }

    @Override
    public void onDrawForeground(@NonNull Canvas canvas) {
        if (mScrollIndicatorDrawable != null) {
            mScrollIndicatorDrawable.draw(canvas);
        }

        super.onDrawForeground(canvas);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        final int sourceWidth = MeasureSpec.getSize(widthMeasureSpec);
        int widthSize = sourceWidth;
        final int heightSize = MeasureSpec.getSize(heightMeasureSpec);

        // Single-use layout; just ignore the mode and use available space.
        // Clamp to maxWidth.
        if (mMaxWidth >= 0) {
            widthSize = Math.min(widthSize, mMaxWidth + getPaddingLeft() + getPaddingRight());
        }

        final int widthSpec = MeasureSpec.makeMeasureSpec(widthSize, MeasureSpec.EXACTLY);
        final int heightSpec = MeasureSpec.makeMeasureSpec(heightSize, MeasureSpec.EXACTLY);

        // Currently we allot more height than is really needed so that the entirety of the
        // sheet may be pulled up.
        // TODO: Restrict the height here to be the right value.
        int heightUsed = 0;

        // Measure always-show children first.
        final int childCount = getChildCount();
        for (int i = 0; i < childCount; i++) {
            final View child = getChildAt(i);
            final LayoutParams lp = (LayoutParams) child.getLayoutParams();
            if (lp.alwaysShow && child.getVisibility() != GONE) {
                if (lp.maxHeight != -1) {
                    final int remainingHeight = heightSize - heightUsed;
                    measureChildWithMargins(child, widthSpec, 0,
                            MeasureSpec.makeMeasureSpec(lp.maxHeight, MeasureSpec.AT_MOST),
                            lp.maxHeight > remainingHeight ? lp.maxHeight - remainingHeight : 0);
                } else {
                    measureChildWithMargins(child, widthSpec, 0, heightSpec, heightUsed);
                }
                heightUsed += child.getMeasuredHeight();
            }
        }

        mAlwaysShowHeight = heightUsed;

        // And now the rest.
        for (int i = 0; i < childCount; i++) {
            final View child = getChildAt(i);

            final LayoutParams lp = (LayoutParams) child.getLayoutParams();
            if (!lp.alwaysShow && child.getVisibility() != GONE) {
                if (lp.maxHeight != -1) {
                    final int remainingHeight = heightSize - heightUsed;
                    measureChildWithMargins(child, widthSpec, 0,
                            MeasureSpec.makeMeasureSpec(lp.maxHeight, MeasureSpec.AT_MOST),
                            lp.maxHeight > remainingHeight ? lp.maxHeight - remainingHeight : 0);
                } else {
                    measureChildWithMargins(child, widthSpec, 0, heightSpec, heightUsed);
                }
                heightUsed += child.getMeasuredHeight();
            }
        }

        mHeightUsed = heightUsed;

        int measuredHeight = heightSize;
        if (desktopUi() && MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.AT_MOST) {
            measuredHeight =
                    Math.min(mHeightUsed + getPaddingTop() + getPaddingBottom(), heightSize);
        }
        setMeasuredDimension(sourceWidth, measuredHeight);
    }

    private int updateCollapsibleHeight() {
        final int oldCollapsibleHeight = mCollapsibleHeight;
        mCollapsibleHeight = calculateCollapsibleHeight(
                getMeasuredHeight(),
                getPaddingTop(),
                mReservedCollapsedTopSpace,
                mHeightUsed,
                mAlwaysShowHeight,
                mMaxCollapsedHeight,
                mCollapsibleHeightReserved
        );
        return oldCollapsibleHeight;
    }

    /** Calculates collapsible height value. */
    @VisibleForTesting
    public static int calculateCollapsibleHeight(
            int viewHeight,
            int paddingTop,
            int reservedCollapsedTopSpace, int drawerHeight,
            int alwaysShowHeight,
            int maxCollapsedHeight,
            int collapsibleHeightReserved) {
        int collapsibleHeight = Math.max(
                0,
                drawerHeight - alwaysShowHeight - maxCollapsedHeight - collapsibleHeightReserved);
        if (interactiveChooser()) {
            int collapsedTopOffset = calculateDrawerTop(
                    viewHeight, drawerHeight, collapsibleHeight);
            final int minCollapsedTop = reservedCollapsedTopSpace + paddingTop;
            if (collapsedTopOffset < minCollapsedTop) {
                int dy = Math.min(
                        minCollapsedTop - collapsedTopOffset,
                        collapsibleHeightReserved);
                collapsibleHeight += dy;
            }
        }
        return collapsibleHeight;
    }

    /**
      * @return The space reserved by views with 'alwaysShow=true'
      */
    public int getAlwaysShowHeight() {
        return mAlwaysShowHeight;
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        onLayoutInternal();
        int collapsibleHeightReserved = mCollapsibleHeightReservedDelegate.onLayout(
                this, l, t, r, b, mCollapsibleHeightReserved);
        if (collapsibleHeightReserved != mCollapsibleHeightReserved) {
            setCollapsibleHeightReserved(collapsibleHeightReserved);
            onLayoutInternal();
        }
    }

    private void onLayoutInternal() {
        // It is possible for the drawer to be both collapsed and expanded. This happens
        // when the mCollapsibleHeight is 0, e.g., when it has not been set yet.
        // In this case, we bias toward the collapsed state, except when mOpenOnLayout is true.
        final boolean isCollapsed = isCollapsed() && !(isExpanded() && mOpenOnLayout);
        int oldCollapsibleHeight = updateCollapsibleHeight();
        if (interactiveChooser()) {
            if (!isDragging() && oldCollapsibleHeight != mCollapsibleHeight) {
                final boolean isExpandedOld = isExpanded();
                float newCollapseOffset = constrainCollapseOffset(mCollapseOffset, isCollapsed);
                final boolean isExpandedNew = isExpanded();
                if (isExpandedOld != isExpandedNew) {
                    post(() -> onExpandedChanged(isExpandedNew));
                }
                mCollapseOffset = newCollapseOffset;
            } else if (isDragging() && !getShowAtTop() && isLaidOut()) {
                // keep the drawer position intact after a layout while dragging
                for (int i = 0, childCount = getChildCount(); i < childCount; i++) {
                    View child = getChildAt(i);
                    if (child.getVisibility() == View.GONE) {
                        continue;
                    }
                    int oldTop = child.getTop();
                    int newTop =
                            calculateDrawerTop(getMeasuredHeight(), mHeightUsed, mCollapseOffset);
                    int d = oldTop - newTop;
                    mCollapseOffset += d;
                    break;
                }
            }
        } else {
            updateCollapseOffset(oldCollapsibleHeight, !isDragging());
        }

        int topOffset;
        if (getShowAtTop()) {
            topOffset = 0;
        } else {
            topOffset = calculateDrawerTop(getMeasuredHeight(), mHeightUsed, mCollapseOffset);
        }

        final int width = getWidth();

        View indicatorHost = null;

        int ypos = topOffset;
        final int leftEdge = getPaddingLeft();
        final int rightEdge = width - getPaddingRight();
        final int widthAvailable = rightEdge - leftEdge;

        boolean isIgnoreOffsetLimitSet = false;
        int ignoreOffsetLimit = 0;
        final int childCount = getChildCount();
        for (int i = 0; i < childCount; i++) {
            final View child = getChildAt(i);
            final LayoutParams lp = (LayoutParams) child.getLayoutParams();
            if (lp.hasNestedScrollIndicator) {
                indicatorHost = child;
            }

            if (child.getVisibility() == GONE) {
                continue;
            }

            if (mIgnoreOffsetTopLimitViewId != ID_NULL && !isIgnoreOffsetLimitSet) {
                if (mIgnoreOffsetTopLimitViewId == child.getId()) {
                    ignoreOffsetLimit = child.getBottom() + lp.bottomMargin;
                    isIgnoreOffsetLimitSet = true;
                }
            }

            int top = ypos + lp.topMargin;
            if (lp.ignoreOffset) {
                if (!isDragging()) {
                    lp.mFixedTop = (int) (top - mCollapseOffset);
                }
                if (isIgnoreOffsetLimitSet) {
                    top = Math.max(ignoreOffsetLimit + lp.topMargin, (int) (top - mCollapseOffset));
                    ignoreOffsetLimit = top + child.getMeasuredHeight() + lp.bottomMargin;
                } else {
                    top -= mCollapseOffset;
                }
            }
            final int bottom = top + child.getMeasuredHeight();

            final int childWidth = child.getMeasuredWidth();
            final int left = leftEdge + (widthAvailable - childWidth) / 2;
            final int right = left + childWidth;

            child.layout(left, top, right, bottom);

            ypos = bottom + lp.bottomMargin;
        }

        if (mScrollIndicatorDrawable != null) {
            if (indicatorHost != null) {
                final int left = indicatorHost.getLeft();
                final int right = indicatorHost.getRight();
                final int bottom = indicatorHost.getTop();
                final int top = bottom - mScrollIndicatorDrawable.getIntrinsicHeight();
                mScrollIndicatorDrawable.setBounds(left, top, right, bottom);
                setWillNotDraw(isExpanded());
            } else {
                mScrollIndicatorDrawable = null;
                setWillNotDraw(true);
            }
        }
    }

    private static int calculateDrawerTop(int viewHeight, int drawerHeight, float offset) {
        return Math.max(0, viewHeight - drawerHeight) + (int) offset;
    }

    @Override
    public ViewGroup.LayoutParams generateLayoutParams(AttributeSet attrs) {
        return new LayoutParams(getContext(), attrs);
    }

    @Override
    protected ViewGroup.LayoutParams generateLayoutParams(ViewGroup.LayoutParams p) {
        if (p instanceof LayoutParams) {
            return new LayoutParams((LayoutParams) p);
        } else if (p instanceof MarginLayoutParams) {
            return new LayoutParams((MarginLayoutParams) p);
        }
        return new LayoutParams(p);
    }

    @Override
    protected ViewGroup.LayoutParams generateDefaultLayoutParams() {
        return new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
    }

    @Override
    protected Parcelable onSaveInstanceState() {
        final SavedState ss = new SavedState(super.onSaveInstanceState());
        ss.open = mCollapsibleHeight > 0 && isExpanded();
        ss.mCollapsibleHeightReserved = mCollapsibleHeightReserved;
        return ss;
    }

    @Override
    protected void onRestoreInstanceState(Parcelable state) {
        if (!(state instanceof SavedState ss)) {
            super.onRestoreInstanceState(state);
            return;
        }
        super.onRestoreInstanceState(ss.getSuperState());
        mOpenOnLayout = ss.open;
        mCollapsibleHeightReserved = ss.mCollapsibleHeightReserved;
    }

    private View findIgnoreOffsetLimitView() {
        if (mIgnoreOffsetTopLimitViewId == ID_NULL) {
            return null;
        }
        View v = findViewById(mIgnoreOffsetTopLimitViewId);
        if (v != null && v != this && v.getParent() == this && v.getVisibility() != View.GONE) {
            return v;
        }
        return null;
    }

    public static class LayoutParams extends MarginLayoutParams {
        public boolean alwaysShow;
        public boolean ignoreOffset;
        public boolean hasNestedScrollIndicator;
        public int maxHeight;
        int mFixedTop;

        public LayoutParams(Context c, AttributeSet attrs) {
            super(c, attrs);

            final TypedArray a = c.obtainStyledAttributes(attrs,
                    R.styleable.ResolverDrawerLayout_LayoutParams);
            alwaysShow = a.getBoolean(
                    R.styleable.ResolverDrawerLayout_LayoutParams_layout_alwaysShow,
                    false);
            ignoreOffset = a.getBoolean(
                    R.styleable.ResolverDrawerLayout_LayoutParams_layout_ignoreOffset,
                    false);
            hasNestedScrollIndicator = a.getBoolean(
                    R.styleable.ResolverDrawerLayout_LayoutParams_layout_hasNestedScrollIndicator,
                    false);
            maxHeight = a.getDimensionPixelSize(
                    R.styleable.ResolverDrawerLayout_LayoutParams_layout_maxHeight, -1);
            a.recycle();
        }

        public LayoutParams(int width, int height) {
            super(width, height);
        }

        public LayoutParams(LayoutParams source) {
            super(source);
            this.alwaysShow = source.alwaysShow;
            this.ignoreOffset = source.ignoreOffset;
            this.hasNestedScrollIndicator = source.hasNestedScrollIndicator;
            this.maxHeight = source.maxHeight;
        }

        public LayoutParams(MarginLayoutParams source) {
            super(source);
        }

        public LayoutParams(ViewGroup.LayoutParams source) {
            super(source);
        }
    }

    static class SavedState extends BaseSavedState {
        boolean open;
        private int mCollapsibleHeightReserved;

        SavedState(Parcelable superState) {
            super(superState);
        }

        private SavedState(Parcel in) {
            super(in);
            open = in.readInt() != 0;
            mCollapsibleHeightReserved = in.readInt();
        }

        @Override
        public void writeToParcel(Parcel out, int flags) {
            super.writeToParcel(out, flags);
            out.writeInt(open ? 1 : 0);
            out.writeInt(mCollapsibleHeightReserved);
        }

        public static final Parcelable.Creator<SavedState> CREATOR =
                new Parcelable.Creator<SavedState>() {
            @Override
            public SavedState createFromParcel(Parcel in) {
                return new SavedState(in);
            }

            @Override
            public SavedState[] newArray(int size) {
                return new SavedState[size];
            }
        };
    }

    /**
     * Listener for sheet dismissed events.
     */
    public interface OnDismissedListener {
        /**
         * Callback when the sheet is dismissed by the user.
         */
        void onDismissed();
    }

    /**
     * Listener for sheet collapsed / expanded events.
     */
    public interface OnExpandedChangedListener {
        // TODO: generalize this to report all 4 states (i.e. a combination of isExpanded and
        //  isCollapsed)
        /**
         * Callback when the sheet is either gets or stop being fully expanded.
         * @param isExpanded true when the drawer is fully expanded.
         */
        void onExpandedChanged(boolean isExpanded);
    }

    /**
     * A delegate for a synchronous offset calculation.
     */
    public interface CollapsibleHeightReservedDelegate {
        /**
         * A delegate for a synchronous offset calculation. This method will be called from the
         * view's onLayout method and is expected to provide the drawer offset value.
         */
        int onLayout(ResolverDrawerLayout drawer, int l, int t, int r, int b, int offset);
    }

    private class RunOnDismissedListener implements Runnable {
        @Override
        public void run() {
            dispatchOnDismissed();
        }
    }

    private MetricsLogger getMetricsLogger() {
        if (mMetricsLogger == null) {
            mMetricsLogger = new MetricsLogger();
        }
        return mMetricsLogger;
    }

    private interface ScrollablePreviewFlingLogicDelegate {
        default boolean onNestedPreFling(
                ResolverDrawerLayout drawer, View target, float velocityX, float velocityY) {
            boolean shouldScroll = !drawer.getShowAtTop() && velocityY > drawer.mMinFlingVelocity
                    && !drawer.isExpanded();
            if (shouldScroll) {
                drawer.smoothScrollTo(0, velocityY);
                return true;
            }
            boolean shouldDismiss = (Math.abs(velocityY) > drawer.mMinFlingVelocity)
                    && velocityY < 0
                    && isFlingTargetAtTop(target);
            if (shouldDismiss) {
                if (drawer.getShowAtTop()) {
                    drawer.smoothScrollTo(drawer.mCollapsibleHeight, velocityY);
                } else {
                    if (drawer.isDismissable()
                            && drawer.mCollapseOffset > drawer.mCollapsibleHeight) {
                        drawer.dismiss(velocityY);
                    } else {
                        drawer.smoothScrollTo(drawer.mCollapsibleHeight, velocityY);
                    }
                }
                return true;
            }
            return false;
        }

        default boolean onNestedFling(
                ResolverDrawerLayout drawer,
                View target,
                float velocityX,
                float velocityY,
                boolean consumed) {
            // TODO: find a more suitable way to fix it.
            //  RecyclerView started reporting `consumed` as true whenever a scrolling is enabled,
            //  previously the value was based on whether the fling can be performed in given
            //  direction i.e. whether it is at the top or at the bottom. isRecyclerViewAtTheTop
            //  method is a workaround that restores the legacy functionality.
            boolean shouldConsume = (Math.abs(velocityY) > drawer.mMinFlingVelocity) && !consumed;
            if (shouldConsume) {
                if (drawer.getShowAtTop()) {
                    if (drawer.isDismissable() && velocityY > 0) {
                        drawer.abortAnimation();
                        drawer.postOnDismissed();
                    } else {
                        drawer.smoothScrollTo(
                                velocityY < 0 ? drawer.mCollapsibleHeight : 0, velocityY);
                    }
                } else {
                    if (drawer.isDismissable()
                            && velocityY < 0
                            && drawer.mCollapseOffset > drawer.mCollapsibleHeight) {
                        drawer.dismiss(velocityY);
                    } else {
                        drawer.smoothScrollTo(
                                velocityY > 0 ? 0 : drawer.mCollapsibleHeight, velocityY);
                    }
                }
            }
            return shouldConsume;
        }
    }
}
