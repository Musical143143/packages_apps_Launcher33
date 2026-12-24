/*
 * Copyright (C) 2021 The Android Open Source Project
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
package com.android.launcher3.folder;

import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_FOLDER_CONVERTED_TO_ICON;

import android.view.MotionEvent;
import android.view.animation.OvershootInterpolator;
import android.view.View;

import androidx.annotation.Nullable;

import com.android.launcher3.CellLayout;
import com.android.launcher3.DragSource;
import com.android.launcher3.Launcher;
import com.android.launcher3.dragndrop.DragOptions;
import com.android.launcher3.logging.StatsLogManager.StatsLogger;
import com.android.launcher3.model.data.FolderInfo;
import com.android.launcher3.model.data.ItemInfo;
import com.android.launcher3.views.ActivityContext;
import com.android.launcher3.views.BaseDragLayer;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Wrapper around Launcher methods to allow folders in non-launcher context
 */
public class LauncherDelegate {

    private final Launcher mLauncher;

    private LauncherDelegate(Launcher launcher) {
        mLauncher = launcher;
    }

    boolean isDraggingEnabled() {
        return mLauncher.isDraggingEnabled();
    }

    void beginDragShared(View child, DragSource source, DragOptions options) {
        mLauncher.getWorkspace().beginDragShared(child, source, options);
    }

    void forEachVisibleWorkspacePage(Consumer<View> callback) {
        mLauncher.getWorkspace().forEachVisiblePage(callback);
    }

    @Nullable
    Launcher getLauncher() {
        return mLauncher;
    }

    /**
     * Resizes the folder on the home screen to [size] x [size] cells. Refused (returns false)
     * if the new footprint would run off the screen or overlap another item.
     */
    boolean resizeFolder(Folder folder, int size) {
        FolderInfo info = folder.mInfo;
        if (size < 1) {
            return false;
        }
        if (info.spanX == size && info.spanY == size) {
            return true;
        }
        CellLayout cellLayout = mLauncher.getCellLayout(info.container,
                mLauncher.getCellPosMapper().mapModelToPresenter(info).screenId);
        if (info.cellX + size > cellLayout.getCountX()
                || info.cellY + size > cellLayout.getCountY()) {
            return false;
        }
        for (int i = info.cellX; i < info.cellX + size; i++) {
            for (int j = info.cellY; j < info.cellY + size; j++) {
                boolean inOldFootprint = i < info.cellX + info.spanX && j < info.cellY + info.spanY;
                if (!inOldFootprint && cellLayout.isOccupied(i, j)) {
                    return false;
                }
            }
        }

        if (Folder.getOpen(mLauncher) == folder) {
            folder.close(false);
        }
        info.spanX = size;
        info.spanY = size;
        mLauncher.getModelWriter().updateItemInDatabase(info);

        // Swap the old folder view for one drawn at the new size, then animate it in.
        mLauncher.getActivityComponent().getItemDeleteHandler().removeItem(
                info, false /* deleteFromDb */, "folder resized");
        View icon = mLauncher.getItemInflater().inflateItem(info, cellLayout);
        mLauncher.getWorkspace().addInScreenFromBind(icon, info);
        icon.setScaleX(0.8f);
        icon.setScaleY(0.8f);
        icon.setAlpha(0f);
        icon.animate()
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(280)
                .setInterpolator(new OvershootInterpolator(0.6f))
                .start();
        return true;
    }

    /**
     * Places every item of the folder on free home-screen cells and removes the folder. Does
     * nothing (returns false) if not every item fits on the current screen.
     */
    boolean ungroupFolder(Folder folder) {
        FolderInfo info = folder.mInfo;
        if (info.getContents().isEmpty()) {
            return false;
        }
        if (Folder.getOpen(mLauncher) == folder) {
            folder.close(false);
        }
        CellLayout cellLayout = mLauncher.getCellLayout(info.container,
                mLauncher.getCellPosMapper().mapModelToPresenter(info).screenId);
        List<ItemInfo> items = new ArrayList<>(info.getContents());
        Map<ItemInfo, int[]> spots = new LinkedHashMap<>();
        Set<Long> taken = new HashSet<>();
        for (ItemInfo item : items) {
            int[] spot = findFreeSpot(cellLayout, info, item, taken);
            if (spot == null) {
                return false; // not enough room: keep the folder as it is
            }
            spots.put(item, spot);
            taken.add(cellKey(spot[0], spot[1]));
        }

        // Move each item out of the folder to its new cell.
        for (Map.Entry<ItemInfo, int[]> entry : spots.entrySet()) {
            ItemInfo item = entry.getKey();
            int[] spot = entry.getValue();
            info.getContents().remove(item);
            mLauncher.getModelWriter().addOrMoveItemInDatabase(
                    item, info.container, info.screenId, spot[0], spot[1]);
        }

        // Remove the now-empty folder, then place the moved items where the folder was.
        mLauncher.getActivityComponent().getItemDeleteHandler().removeItem(
                info, true /* deleteFromDb */, "folder ungrouped");
        for (Map.Entry<ItemInfo, int[]> entry : spots.entrySet()) {
            View icon = mLauncher.getItemInflater().inflateItem(entry.getKey(), cellLayout);
            mLauncher.getWorkspace().addInScreenFromBind(icon, entry.getKey());
        }
        return true;
    }

    private static long cellKey(int x, int y) {
        return ((long) x << 32) | (y & 0xffffffffL);
    }

    /** Finds a free top-left cell for [item], treating the folder's own cell as free. */
    @Nullable
    private static int[] findFreeSpot(CellLayout cellLayout, FolderInfo folderInfo,
            ItemInfo item, Set<Long> taken) {
        int spanX = Math.max(1, item.spanX);
        int spanY = Math.max(1, item.spanY);
        for (int y = 0; y + spanY <= cellLayout.getCountY(); y++) {
            for (int x = 0; x + spanX <= cellLayout.getCountX(); x++) {
                boolean free = true;
                for (int i = x; i < x + spanX && free; i++) {
                    for (int j = y; j < y + spanY && free; j++) {
                        boolean isFolderCell = i == folderInfo.cellX && j == folderInfo.cellY;
                        free = !taken.contains(cellKey(i, j))
                                && (isFolderCell || !cellLayout.isOccupied(i, j));
                    }
                }
                if (free) {
                    return new int[] {x, y};
                }
            }
        }
        return null;
    }

    boolean replaceFolderWithFinalItem(Folder folder) {
        // Add the last remaining child to the workspace in place of the folder
        Runnable onCompleteRunnable = new Runnable() {
            @Override
            public void run() {
                int itemCount = folder.getItemCount();
                FolderInfo info = folder.mInfo;
                if (itemCount <= 1) {
                    View newIcon = null;
                    ItemInfo finalItem = null;

                    if (itemCount == 1) {
                        // Move the item from the folder to the workspace, in the position of the
                        // folder
                        CellLayout cellLayout = mLauncher.getCellLayout(info.container,
                                mLauncher.getCellPosMapper().mapModelToPresenter(info).screenId);
                        finalItem =  info.getContents().remove(0);
                        newIcon = mLauncher.getItemInflater().inflateItem(finalItem, cellLayout);
                        mLauncher.getModelWriter().addOrMoveItemInDatabase(finalItem,
                                info.container, info.screenId, info.cellX, info.cellY);
                    }

                    // Remove the folder
                    mLauncher.getActivityComponent().getItemDeleteHandler().removeItem(
                            info,
                            true /* deleteFromDb */,
                            "folder removed because there's only 1 item in it");

                    if (newIcon != null) {
                        // We add the child after removing the folder to prevent both from existing
                        // at the same time in the CellLayout.  We need to add the new item with
                        // addInScreenFromBind() to ensure that hotseat items are placed correctly.
                        mLauncher.getWorkspace().addInScreenFromBind(newIcon, info);

                        // Focus the newly created child
                        newIcon.requestFocus();
                    }
                    if (finalItem != null) {
                        StatsLogger logger = mLauncher.getStatsLogManager().logger()
                                .withItemInfo(finalItem);
                        mLauncher.getDragController().getLogInstanceId()
                                .map(logger::withInstanceId)
                                .orElse(logger)
                                .log(LAUNCHER_FOLDER_CONVERTED_TO_ICON);
                    }
                }
            }
        };
        View finalChild = folder.mContent.getLastItem();
        if (finalChild != null) {
            folder.mFolderIcon.performDestroyAnimation(onCompleteRunnable);
        } else {
            onCompleteRunnable.run();
        }
        return true;
    }

    boolean interceptOutsideTouch(MotionEvent ev, BaseDragLayer dl, Folder folder) {
        if (mLauncher.getAccessibilityDelegate().isInAccessibleDrag()) {
            // Do not close the container if in drag and drop.
            if (!dl.isEventOverView(mLauncher.getDropTargetBar(), ev)) {
                return true;
            }
        } else {
            // TODO: add ww log if need to gather tap outside to close folder
            folder.close(true);
            return true;
        }
        return false;
    }

    private static class FallbackDelegate extends LauncherDelegate {

        private final ActivityContext mContext;

        FallbackDelegate(ActivityContext context) {
            super(null);
            mContext = context;
        }

        @Override
        boolean isDraggingEnabled() {
            return false;
        }

        @Override
        void beginDragShared(View child, DragSource source, DragOptions options) { }

        @Override
        void forEachVisibleWorkspacePage(Consumer<View> callback) { }

        @Override
        Launcher getLauncher() {
            return null;
        }

        @Override
        boolean replaceFolderWithFinalItem(Folder folder) {
            return false;
        }

        @Override
        boolean ungroupFolder(Folder folder) {
            return false;
        }

        @Override
        boolean resizeFolder(Folder folder, int size) {
            return false;
        }

        @Override
        boolean interceptOutsideTouch(MotionEvent ev, BaseDragLayer dl, Folder folder) {
            folder.close(true);
            return true;
        }
    }

    static LauncherDelegate from(ActivityContext context) {
        return context instanceof Launcher l
                ? new LauncherDelegate(l)
                : new FallbackDelegate(context);
    }
}
