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

import android.view.MotionEvent;
import android.view.ViewConfiguration;

import com.android.launcher3.Launcher;
import com.android.launcher3.Workspace;

/**
 * Gestures from a second finger while an item is being dragged.
 *
 * A second finger swiping sideways turns the home workspace one page in that direction. An empty
 * page is added at the end when the drag moves past the last page, and the drop target under the
 * dragged item is looked up again on the new page. The drag itself always stays with the first
 * finger.
 */
class MultiDragHelper {

    private final Launcher mLauncher;
    private final LauncherDragController mController;
    private final int mTouchSlop;

    private int mSecondaryPointerId = MotionEvent.INVALID_POINTER_ID;
    private float mStartX;
    private float mStartY;
    private boolean mPageTurnedThisGesture;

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

    private void reset() {
        mSecondaryPointerId = MotionEvent.INVALID_POINTER_ID;
        mPageTurnedThisGesture = false;
    }
}
