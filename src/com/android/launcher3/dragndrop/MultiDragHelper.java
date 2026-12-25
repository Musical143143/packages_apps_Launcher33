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
package com.android.launcher3.dragndrop;

import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;

import com.android.app.animation.Interpolators;
import com.android.launcher3.BubbleTextView;
import com.android.launcher3.CellLayout;
import com.android.launcher3.DropTarget;
import com.android.launcher3.Launcher;
import com.android.launcher3.LauncherSettings;
import com.android.launcher3.Workspace;
import com.android.launcher3.model.data.ItemInfo;
import com.android.launcher3.model.data.WorkspaceItemInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * Gestures from a second finger while an item is being dragged.
 *
 * - A second finger swiping sideways turns the home workspace one page. An empty page is added at
 *   the end when the drag moves past the last page, and the drop target is looked up again.
 * - A second finger tapping an app icon on the home screen or in the hotseat stacks that icon onto
 *   the drag. It flies to the drag view with a haptic tap, and the drag view shows up to two peeking
 *   icons and a count badge.
 *
 * The drag always stays with the first finger. Icons that are still stacked when the drag ends
 * return to their places.
 */
class MultiDragHelper {

    private static final int MAX_PEEK_ICONS = 2;
    private static final int FLY_IN_DURATION_MS = 220;

    private final Launcher mLauncher;
    private final LauncherDragController mController;
    private final int mTouchSlop;
    private final List<StackedItem> mStacked = new ArrayList<>();

    private int mSecondaryPointerId = MotionEvent.INVALID_POINTER_ID;
    private float mStartX;
    private float mStartY;
    private boolean mPageTurnedThisGesture;
    private boolean mTapCandidate;

    MultiDragHelper(Launcher launcher, LauncherDragController controller) {
        mLauncher = launcher;
        mController = controller;
        mTouchSlop = ViewConfiguration.get(launcher).getScaledTouchSlop();
    }

    /** Receives every motion event of the drag, from all pointers. */
    void onMotionEvent(MotionEvent ev) {
        if (!mController.isDragging()) {
            reset();
            return;
        }
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_POINTER_DOWN: {
                int index = ev.getActionIndex();
                int pointerId = ev.getPointerId(index);
                if (pointerId != mController.getActivePointerId()
                        && mSecondaryPointerId == MotionEvent.INVALID_POINTER_ID) {
                    mSecondaryPointerId = pointerId;
                    mStartX = ev.getX(index);
                    mStartY = ev.getY(index);
                    mPageTurnedThisGesture = false;
                    mTapCandidate = true;
                }
                break;
            }
            case MotionEvent.ACTION_MOVE: {
                if (mSecondaryPointerId == MotionEvent.INVALID_POINTER_ID) {
                    break;
                }
                int index = ev.findPointerIndex(mSecondaryPointerId);
                if (index < 0) {
                    break;
                }
                float dx = ev.getX(index) - mStartX;
                float dy = ev.getY(index) - mStartY;
                if (Math.abs(dx) > mTouchSlop || Math.abs(dy) > mTouchSlop) {
                    mTapCandidate = false;
                }
                if (!mPageTurnedThisGesture
                        && Math.abs(dx) > mTouchSlop
                        && Math.abs(dx) > Math.abs(dy) * 1.3f) {
                    // Swiping left moves to the next page, swiping right to the previous one.
                    turnPage(dx < 0 ? 1 : -1);
                    mPageTurnedThisGesture = true;
                }
                break;
            }
            case MotionEvent.ACTION_POINTER_UP:
                if (ev.getPointerId(ev.getActionIndex()) == mSecondaryPointerId) {
                    if (mTapCandidate) {
                        stackIconAt(mStartX, mStartY);
                    }
                    reset();
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                reset();
                break;
            default:
                break;
        }
    }

    /**
     * Whether the stacked icons can all be placed. The drop must land on the home workspace, and
     * there must be enough vacant cells from the current page on, counting the dragged item too.
     * Folders and other targets are not valid for a stack, so the drop is refused and everything
     * returns to where it was.
     */
    boolean canDropStackOn(DropTarget dropTarget) {
        if (mStacked.isEmpty()) {
            return true;
        }
        Workspace workspace = mLauncher.getWorkspace();
        if (dropTarget != workspace) {
            return false;
        }
        int free = 0;
        for (int p = workspace.getCurrentPage(); p < workspace.getPageCount(); p++) {
            CellLayout layout = (CellLayout) workspace.getPageAt(p);
            for (int y = 0; y < layout.getCountY(); y++) {
                for (int x = 0; x < layout.getCountX(); x++) {
                    if (layout.isRegionVacant(x, y, 1, 1)) {
                        free++;
                    }
                }
            }
        }
        return free >= mStacked.size() + 1;
    }

    /**
     * Places the stacked icons on vacant cells after the dragged item has been dropped, starting
     * on the current page and moving to later pages as each one fills. Each icon is moved out of
     * its old cell and written to the database. If no cell is left for an icon, it returns to its
     * old place.
     */
    void placeStackAfterDrop() {
        if (mStacked.isEmpty()) {
            return;
        }
        Workspace workspace = mLauncher.getWorkspace();
        int startPage = workspace.getCurrentPage();
        int[] cell = new int[2];
        for (StackedItem item : mStacked) {
            ItemInfo info = (ItemInfo) item.view.getTag();
            CellLayout layout = findVacantCell(workspace, startPage, info.spanX, info.spanY, cell);
            if (layout == null) {
                item.view.setVisibility(item.originalVisibility);
                continue;
            }
            CellLayout origin = workspace.getParentCellLayoutForView(item.view);
            if (origin != null) {
                origin.markCellsAsUnoccupiedForView(item.view);
            }
            if (item.view.getParent() instanceof ViewGroup parent) {
                parent.removeView(item.view);
            }
            item.view.setVisibility(View.VISIBLE);
            int screenId = workspace.getCellLayoutId(layout);
            workspace.addInScreen(item.view, LauncherSettings.Favorites.CONTAINER_DESKTOP,
                    screenId, cell[0], cell[1], info.spanX, info.spanY);
            layout.markCellsAsOccupiedForView(item.view);
            info.container = LauncherSettings.Favorites.CONTAINER_DESKTOP;
            info.screenId = screenId;
            info.cellX = cell[0];
            info.cellY = cell[1];
            mLauncher.getModelWriter().modifyItemInDatabase(info,
                    LauncherSettings.Favorites.CONTAINER_DESKTOP, screenId, cell[0], cell[1],
                    info.spanX, info.spanY);
        }
        mStacked.clear();
        reset();
    }

    /** First vacant spot for a [spanX] x [spanY] item from [startPage] on, or null if none. */
    private static CellLayout findVacantCell(Workspace workspace, int startPage,
            int spanX, int spanY, int[] cellOut) {
        for (int p = startPage; p < workspace.getPageCount(); p++) {
            CellLayout layout = (CellLayout) workspace.getPageAt(p);
            for (int y = 0; y + spanY <= layout.getCountY(); y++) {
                for (int x = 0; x + spanX <= layout.getCountX(); x++) {
                    if (layout.isRegionVacant(x, y, spanX, spanY)) {
                        cellOut[0] = x;
                        cellOut[1] = y;
                        return layout;
                    }
                }
            }
        }
        return null;
    }

    /** Called when the drag ends, by drop or cancel. Stacked icons return to their places. */
    void onDragFinished() {
        for (StackedItem item : mStacked) {
            item.view.setVisibility(item.originalVisibility);
        }
        mStacked.clear();
        reset();
    }

    private void turnPage(int direction) {
        Workspace workspace = mLauncher.getWorkspace();
        int target = workspace.getCurrentPage() + direction;
        if (target < 0) {
            return;
        }
        if (target >= workspace.getPageCount()) {
            // Past the last page: add the empty page at the end, then move onto it.
            workspace.addExtraEmptyScreens();
        }
        if (target >= workspace.getPageCount()) {
            return;
        }
        workspace.snapToPage(target);
        mController.refreshDropTarget();
    }

    private void stackIconAt(float x, float y) {
        if (!mController.isDragging()) {
            return;
        }
        View icon = findIconAt(x, y);
        if (icon == null) {
            return;
        }
        Drawable drawable = icon instanceof BubbleTextView
                ? ((BubbleTextView) icon).getIcon()
                : null;
        mStacked.add(new StackedItem(icon, icon.getVisibility(), drawable));
        icon.setVisibility(View.INVISIBLE);
        flyIn(icon, drawable);
        icon.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
        updateDragPreview();
    }

    /** The app icon under ([x], [y]) on the current home page or in the hotseat, if any. */
    private View findIconAt(float x, float y) {
        Workspace workspace = mLauncher.getWorkspace();
        List<View> candidates = new ArrayList<>();
        CellLayout page = (CellLayout) workspace.getPageAt(workspace.getCurrentPage());
        collectIcons(page.getShortcutsAndWidgets(), candidates);
        collectIcons(workspace.getHotseat().getShortcutsAndWidgets(), candidates);
        Rect rect = new Rect();
        for (View candidate : candidates) {
            mLauncher.getDragLayer().getDescendantRectRelativeToSelf(candidate, rect);
            if (rect.contains((int) x, (int) y)) {
                return candidate;
            }
        }
        return null;
    }

    private void collectIcons(ViewGroup group, List<View> out) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child instanceof BubbleTextView
                    && child.getTag() instanceof WorkspaceItemInfo
                    && child.getVisibility() == View.VISIBLE
                    && !isStacked(child)) {
                out.add(child);
            }
        }
    }

    private boolean isStacked(View view) {
        for (StackedItem item : mStacked) {
            if (item.view == view) {
                return true;
            }
        }
        return false;
    }

    /** Animates a copy of [drawable] from [source] to the current drag position. */
    private void flyIn(View source, Drawable drawable) {
        if (drawable == null) {
            return;
        }
        Rect from = new Rect();
        mLauncher.getDragLayer().getDescendantRectRelativeToSelf(source, from);
        ImageView flying = new ImageView(mLauncher);
        flying.setImageDrawable(drawable);
        flying.setScaleType(ImageView.ScaleType.FIT_XY);
        mLauncher.getDragLayer().addView(
                flying, new FrameLayout.LayoutParams(from.width(), from.height()));
        flying.setX(from.left);
        flying.setY(from.top);
        float toX = mController.mLastTouch.x - from.width() / 2f;
        float toY = mController.mLastTouch.y - from.height() / 2f;
        flying.animate()
                .x(toX)
                .y(toY)
                .scaleX(0.5f)
                .scaleY(0.5f)
                .alpha(0f)
                .setDuration(FLY_IN_DURATION_MS)
                .setInterpolator(Interpolators.DECELERATE_1_5)
                .withEndAction(() -> mLauncher.getDragLayer().removeView(flying))
                .start();
    }

    private void updateDragPreview() {
        DragView dragView = mController.getActiveDragView();
        if (dragView == null) {
            return;
        }
        List<Drawable> peeks = new ArrayList<>();
        for (StackedItem item : mStacked) {
            if (peeks.size() >= MAX_PEEK_ICONS) {
                break;
            }
            if (item.icon != null) {
                peeks.add(item.icon);
            }
        }
        dragView.setStackPreview(peeks, mStacked.isEmpty() ? 0 : mStacked.size() + 1);
    }

    private void reset() {
        mSecondaryPointerId = MotionEvent.INVALID_POINTER_ID;
        mPageTurnedThisGesture = false;
        mTapCandidate = false;
    }

    private static final class StackedItem {
        final View view;
        final int originalVisibility;
        final Drawable icon;

        StackedItem(View view, int originalVisibility, Drawable icon) {
            this.view = view;
            this.originalVisibility = originalVisibility;
            this.icon = icon;
        }
    }
}
