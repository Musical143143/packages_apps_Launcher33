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
package com.android.launcher3.allapps;

import android.animation.TimeInterpolator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.os.Process;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;


import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import com.android.launcher3.BubbleTextView;
import com.android.launcher3.R;
import com.android.launcher3.model.data.AppInfo;
import com.android.launcher3.util.Themes;
import com.android.launcher3.views.ActivityContext;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * The "Categories" page of the app drawer. Shows a "Recently installed" card followed by one
 * folder-style tile per category. Tapping a tile opens that category's apps over this page;
 * tapping the empty area of that page closes it again.
 */
public class AllAppsCategoriesView extends FrameLayout {

    private static final int RECENT_MAX = 4;
    private static final int TILE_MINI_ICONS = 4;

    // Motion: a fast-start, slow-end curve for opening and a quicker accelerating curve for
    // closing, so the page leaves promptly without snapping.
    private static final TimeInterpolator EMPHASIZED_DECELERATE =
            new PathInterpolator(0.05f, 0.7f, 0.1f, 1f);
    private static final TimeInterpolator EMPHASIZED_ACCELERATE =
            new PathInterpolator(0.3f, 0f, 0.8f, 0.15f);
    private static final long OPEN_DURATION_MS = 340;
    private static final long CLOSE_DURATION_MS = 220;
    private static final long ICON_DURATION_MS = 280;
    private static final long ICON_STAGGER_MS = 22;
    private static final long PRESS_DURATION_MS = 120;
    private static final float OPEN_START_SCALE = 0.90f;
    private static final float CLOSE_END_SCALE = 0.94f;
    private static final float PRESS_SCALE = 0.96f;

    private final ActivityContext mActivityContext;
    private final float mDensity;
    private final int mTextColor;
    private final LinearLayout mContent;
    private final FrameLayout mDetail;
    private final TextView mDetailTitle;
    private final GridLayout mDetailGrid;

    private AppInfo[] mPersonalApps = AppInfo.EMPTY_ARRAY;
    private AppCategory mOpenCategory;
    private boolean mDetailClosing;

    public AllAppsCategoriesView(Context context, AttributeSet attrs) {
        super(context, attrs);
        mActivityContext = ActivityContext.lookupContext(context);
        mDensity = getResources().getDisplayMetrics().density;
        mTextColor = Themes.getAttrColor(context, android.R.attr.textColorPrimary);
        int baseColor = Themes.getAttrColor(context, android.R.attr.colorBackground);

        mContent = new LinearLayout(context);
        mContent.setOrientation(LinearLayout.VERTICAL);
        int side = dp(16);
        mContent.setPadding(side, dp(8), side, dp(32));

        ScrollView scroll = new ScrollView(context);
        scroll.addView(mContent, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        addView(scroll, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // Category page: covers the tile grid and closes when its empty area is tapped.
        mDetail = new FrameLayout(context);
        mDetail.setBackgroundColor(ColorUtils.setAlphaComponent(baseColor, 0xE6));
        mDetail.setVisibility(GONE);
        mDetail.setClickable(true);
        mDetail.setOnClickListener(v -> hideCategory());

        LinearLayout detailColumn = new LinearLayout(context);
        detailColumn.setOrientation(LinearLayout.VERTICAL);
        detailColumn.setPadding(side, dp(24), side, dp(32));

        mDetailTitle = new TextView(context);
        mDetailTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        mDetailTitle.setTextColor(mTextColor);
        mDetailTitle.setGravity(Gravity.START);
        detailColumn.addView(mDetailTitle, new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        ScrollView detailScroll = new ScrollView(context);
        mDetailGrid = new GridLayout(context);
        // While the page is closing, swallow touches so icons can't be launched mid-fade.
        mDetailGrid.setOnTouchListener((v, event) -> mDetailClosing);
        detailScroll.addView(mDetailGrid, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        detailColumn.addView(detailScroll, new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, 0, 1f));
        mDetail.addView(detailColumn, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        addView(mDetail, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    /** Replaces the app list. Work and private-space apps are filtered out. */
    public void setApps(AppInfo[] apps) {
        mPersonalApps = AppCategory.personalApps(apps, Process.myUserHandle());
        rebuild();
    }

    /** Opens the apps of one category over this page. */
    public void showCategory(AppCategory category) {
        showCategory(category, null);
    }

    /**
     * Opens the apps of one category over this page. The page grows out of {@code origin}, the
     * tile that was tapped, when it is given.
     */
    public void showCategory(AppCategory category, @Nullable View origin) {
        if (mOpenCategory == category && !mDetailClosing
                && mDetail.getVisibility() == VISIBLE) {
            return;
        }
        mOpenCategory = category;
        mDetailClosing = false;
        renderCategoryPage(category);

        // Cancel any close or open still running so the new one starts from a clean state.
        mDetail.animate().cancel();
        mDetailGrid.setAlpha(1f);
        mDetail.setVisibility(VISIBLE);
        if (!ValueAnimator.areAnimatorsEnabled()) {
            resetDetailMotion();
            return;
        }

        setDetailPivot(origin);
        mDetail.setAlpha(0f);
        mDetail.setScaleX(OPEN_START_SCALE);
        mDetail.setScaleY(OPEN_START_SCALE);
        mDetail.setLayerType(LAYER_TYPE_HARDWARE, null);
        mDetail.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(OPEN_DURATION_MS)
                .setInterpolator(EMPHASIZED_DECELERATE)
                .withEndAction(() -> mDetail.setLayerType(LAYER_TYPE_NONE, null))
                .start();
        animateDetailContents();
    }

    /** Closes the open category page. Returns true if one was open. */
    public boolean hideCategory() {
        if (mOpenCategory == null) {
            return false;
        }
        mOpenCategory = null;
        mDetail.animate().cancel();
        if (!ValueAnimator.areAnimatorsEnabled() || mDetail.getVisibility() != VISIBLE) {
            mDetail.setVisibility(GONE);
            resetDetailMotion();
            return true;
        }

        mDetailClosing = true;
        mDetail.setLayerType(LAYER_TYPE_HARDWARE, null);
        mDetail.animate()
                .alpha(0f)
                .scaleX(CLOSE_END_SCALE)
                .scaleY(CLOSE_END_SCALE)
                .setDuration(CLOSE_DURATION_MS)
                .setInterpolator(EMPHASIZED_ACCELERATE)
                .withEndAction(() -> {
                    mDetail.setVisibility(GONE);
                    mDetail.setLayerType(LAYER_TYPE_NONE, null);
                    resetDetailMotion();
                    mDetailClosing = false;
                })
                .start();
        return true;
    }

    /** Pivots the page on the tapped tile, or on the centre if no tile is known. */
    private void setDetailPivot(@Nullable View origin) {
        if (origin == null || origin.getWidth() == 0) {
            mDetail.setPivotX(getWidth() / 2f);
            mDetail.setPivotY(getHeight() / 2f);
            return;
        }
        int[] originXY = new int[2];
        int[] rootXY = new int[2];
        origin.getLocationOnScreen(originXY);
        getLocationOnScreen(rootXY);
        mDetail.setPivotX(originXY[0] - rootXY[0] + origin.getWidth() / 2f);
        mDetail.setPivotY(originXY[1] - rootXY[1] + origin.getHeight() / 2f);
    }

    /** Title and icons rise in one after another, so the page feels assembled, not dropped. */
    private void animateDetailContents() {
        mDetailTitle.animate().cancel();
        mDetailTitle.setAlpha(0f);
        mDetailTitle.setTranslationY(dp(-8));
        mDetailTitle.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(40)
                .setDuration(ICON_DURATION_MS)
                .setInterpolator(EMPHASIZED_DECELERATE)
                .start();
        for (int i = 0; i < mDetailGrid.getChildCount(); i++) {
            View icon = mDetailGrid.getChildAt(i);
            icon.animate().cancel();
            icon.setAlpha(0f);
            icon.setTranslationY(dp(14));
            icon.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setStartDelay(60 + Math.min(i, 12) * ICON_STAGGER_MS)
                    .setDuration(ICON_DURATION_MS)
                    .setInterpolator(EMPHASIZED_DECELERATE)
                    .start();
        }
    }

    /** Puts the page and its contents back to rest, ready for the next open. */
    private void resetDetailMotion() {
        mDetail.setAlpha(1f);
        mDetail.setScaleX(1f);
        mDetail.setScaleY(1f);
        mDetailTitle.animate().cancel();
        mDetailTitle.setAlpha(1f);
        mDetailTitle.setTranslationY(0f);
        for (int i = 0; i < mDetailGrid.getChildCount(); i++) {
            View icon = mDetailGrid.getChildAt(i);
            icon.animate().cancel();
            icon.setAlpha(1f);
            icon.setTranslationY(0f);
        }
    }

    public boolean isCategoryOpen() {
        return mOpenCategory != null;
    }

    private void rebuild() {
        mContent.removeAllViews();
        List<AppInfo> recent = AppCategory.recentlyInstalled(
                mPersonalApps, System.currentTimeMillis(), RECENT_MAX);
        if (!recent.isEmpty()) {
            LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            cardParams.bottomMargin = dp(16);
            mContent.addView(createRecentCard(recent), cardParams);
        }

        GridLayout tiles = new GridLayout(getContext());
        tiles.setColumnCount(2);
        Map<AppCategory, List<AppInfo>> groups = AppCategory.group(mPersonalApps);
        for (Map.Entry<AppCategory, List<AppInfo>> entry : groups.entrySet()) {
            tiles.addView(createTile(entry.getKey(), entry.getValue()), cellParams(dp(6)));
        }
        mContent.addView(tiles, new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        if (mOpenCategory != null) {
            if (groups.containsKey(mOpenCategory)) {
                renderCategoryPage(mOpenCategory);
            } else {
                hideCategory();
            }
        }
    }

    private View createRecentCard(List<AppInfo> recent) {
        LinearLayout card = new LinearLayout(getContext());
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(12), dp(12), dp(12));
        card.setBackground(roundRect(ColorUtils.setAlphaComponent(mTextColor, 0x1F), 20));

        TextView label = sectionLabel(R.string.all_apps_recently_installed);
        card.addView(label, new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (AppInfo app : recent) {
            row.addView(createIcon(app), new LinearLayout.LayoutParams(0,
                    LayoutParams.WRAP_CONTENT, 1f));
        }
        card.addView(row, new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        return card;
    }

    private View createTile(AppCategory category, List<AppInfo> apps) {
        LinearLayout tile = new LinearLayout(getContext());
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER_HORIZONTAL);
        tile.setPadding(dp(12), dp(12), dp(12), dp(12));
        tile.setBackground(roundRect(ColorUtils.setAlphaComponent(mTextColor, 0x1F), 20));
        tile.setClickable(true);
        tile.setFocusable(true);
        tile.setOnClickListener(v -> showCategory(category, v));
        // Press feedback: the tile eases down while pressed and springs back on release.
        tile.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    v.animate().cancel();
                    v.animate().scaleX(PRESS_SCALE).scaleY(PRESS_SCALE)
                            .setDuration(PRESS_DURATION_MS)
                            .setInterpolator(EMPHASIZED_DECELERATE).start();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    v.animate().cancel();
                    v.animate().scaleX(1f).scaleY(1f)
                            .setDuration(PRESS_DURATION_MS)
                            .setInterpolator(EMPHASIZED_DECELERATE).start();
                    break;
                default:
                    break;
            }
            return false;
        });

        GridLayout mini = new GridLayout(getContext());
        mini.setColumnCount(2);
        int miniSize = dp(22);
        for (int i = 0; i < Math.min(TILE_MINI_ICONS, apps.size()); i++) {
            ImageView icon = new ImageView(getContext());
            icon.setImageDrawable(apps.get(i).newIcon(getContext()));
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.width = miniSize;
            lp.height = miniSize;
            lp.setMargins(dp(3), dp(3), dp(3), dp(3));
            mini.addView(icon, lp);
        }
        tile.addView(mini, new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        TextView label = new TextView(getContext());
        label.setText(category.titleRes);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        label.setTextColor(mTextColor);
        label.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        labelParams.topMargin = dp(10);
        tile.addView(label, labelParams);
        return tile;
    }

    private void renderCategoryPage(AppCategory category) {
        mDetailTitle.setText(category.titleRes);
        mDetailGrid.removeAllViews();
        List<AppInfo> apps = AppCategory.group(mPersonalApps)
                .getOrDefault(category, Collections.emptyList());
        int columns = Math.max(1, mActivityContext.getDeviceProfile().inv.numAllAppsColumns);
        mDetailGrid.setColumnCount(columns);
        for (AppInfo app : apps) {
            mDetailGrid.addView(createIcon(app), cellParams(dp(4)));
        }
    }

    private BubbleTextView createIcon(AppInfo app) {
        BubbleTextView icon = (BubbleTextView) LayoutInflater.from(getContext())
                .inflate(R.layout.all_apps_icon, this, false);
        icon.applyFromApplicationInfo(app);
        icon.setTag(app);
        icon.setOnClickListener(mActivityContext.getItemOnClickListener());
        icon.setOnLongClickListener(mActivityContext.getAllAppsItemLongClickListener());
        return icon;
    }

    private TextView sectionLabel(int textRes) {
        TextView label = new TextView(getContext());
        label.setText(textRes);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        label.setTextColor(mTextColor);
        label.setAlpha(0.8f);
        label.setPadding(dp(4), 0, 0, dp(8));
        return label;
    }

    private GridLayout.LayoutParams cellParams(int margin) {
        GridLayout.LayoutParams params = new GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED, GridLayout.FILL, 1f),
                GridLayout.spec(GridLayout.UNDEFINED, GridLayout.FILL, 1f));
        params.setMargins(margin, margin, margin, margin);
        return params;
    }

    private GradientDrawable roundRect(int color, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radiusDp));
        return drawable;
    }

    private int dp(int value) {
        return Math.round(value * mDensity);
    }
}
