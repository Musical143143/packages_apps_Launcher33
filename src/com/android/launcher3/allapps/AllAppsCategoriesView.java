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
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.os.Process;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewTreeObserver;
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
 * folder-style tile per category. Tapping a tile opens that category's apps over this page:
 * the apps fly out of the tile and the page behind fades. Tapping the empty area of the
 * category page closes it, and the apps fly back into the tile.
 */
public class AllAppsCategoriesView extends FrameLayout {

    private static final int RECENT_MAX = 4;
    private static final int TILE_MINI_ICONS = 4;

    // Motion, timed to match the system folder open/close: apps travel out of or back into the
    // tile, the home content fades out or back in, and the title follows a beat behind.
    private static final TimeInterpolator EMPHASIZED_DECELERATE =
            new PathInterpolator(0.05f, 0.7f, 0.1f, 1f);
    private static final TimeInterpolator EMPHASIZED_ACCELERATE =
            new PathInterpolator(0.3f, 0f, 0.8f, 0.15f);
    private static final long OPEN_PAGE_MS = 180;
    private static final long OPEN_ICON_MS = 380;
    private static final long OPEN_ICON_STAGGER_MS = 16;
    private static final long OPEN_TITLE_DELAY_MS = 90;
    private static final long OPEN_TITLE_MS = 240;
    private static final long CLOSE_ICON_MS = 240;
    private static final long CLOSE_ICON_STAGGER_MS = 6;
    private static final long CLOSE_TITLE_MS = 120;
    private static final long CLOSE_PAGE_DELAY_MS = 60;
    private static final long CLOSE_PAGE_MS = 200;
    private static final long CONTENT_DIM_MS = 200;
    private static final long CONTENT_RESTORE_DELAY_MS = 120;
    private static final long CONTENT_RESTORE_MS = 260;
    private static final long PRESS_DURATION_MS = 120;
    private static final float ICON_START_SCALE = 0.35f;
    private static final float CONTENT_DIM_ALPHA = 0f;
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
    // The tile the category was opened from. The apps fly to and from it.
    private View mOrigin;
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
        mDetail.setBackgroundColor(
                ColorUtils.setAlphaComponent(baseColor, AllAppsSurfaceStyle.DETAIL_ALPHA));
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
     * Opens the apps of one category over this page. The apps fly out of {@code origin}, the
     * tile that was tapped, when it is given.
     */
    public void showCategory(AppCategory category, @Nullable View origin) {
        if (mOpenCategory == category && !mDetailClosing
                && mDetail.getVisibility() == VISIBLE) {
            return;
        }
        mOpenCategory = category;
        mDetailClosing = false;
        mOrigin = origin;
        renderCategoryPage(category);

        // Cancel any close or open still running so the new one starts from a clean state.
        mDetail.animate().cancel();
        mContent.animate().cancel();
        mDetail.setVisibility(VISIBLE);
        mDetail.setAlpha(0f);
        mDetail.setLayerType(LAYER_TYPE_HARDWARE, null);
        mDetail.animate()
                .alpha(1f)
                .setDuration(OPEN_PAGE_MS)
                .setInterpolator(EMPHASIZED_DECELERATE)
                .withEndAction(() -> mDetail.setLayerType(LAYER_TYPE_NONE, null))
                .start();
        mContent.animate()
                .alpha(CONTENT_DIM_ALPHA)
                .setDuration(CONTENT_DIM_MS)
                .setInterpolator(EMPHASIZED_DECELERATE)
                .start();
        animateIconsOut();
    }

    /** Closes the open category page. Returns true if one was open. */
    public boolean hideCategory() {
        if (mOpenCategory == null) {
            return false;
        }
        mOpenCategory = null;
        mDetail.animate().cancel();
        mContent.animate().cancel();
        if (mDetail.getVisibility() != VISIBLE) {
            mDetail.setVisibility(GONE);
            resetMotion();
            return true;
        }

        mDetailClosing = true;
        mDetail.setLayerType(LAYER_TYPE_HARDWARE, null);
        animateIconsBack();
        mDetailTitle.animate()
                .alpha(0f)
                .setDuration(CLOSE_TITLE_MS)
                .setInterpolator(EMPHASIZED_ACCELERATE)
                .start();
        mDetail.animate()
                .alpha(0f)
                .setStartDelay(CLOSE_PAGE_DELAY_MS)
                .setDuration(CLOSE_PAGE_MS)
                .setInterpolator(EMPHASIZED_ACCELERATE)
                .withEndAction(() -> {
                    mDetail.setVisibility(GONE);
                    mDetail.setLayerType(LAYER_TYPE_NONE, null);
                    resetMotion();
                    mDetailClosing = false;
                })
                .start();
        mContent.animate()
                .alpha(1f)
                .setStartDelay(CONTENT_RESTORE_DELAY_MS)
                .setDuration(CONTENT_RESTORE_MS)
                .setInterpolator(EMPHASIZED_DECELERATE)
                .start();
        return true;
    }

    /**
     * Once the page is laid out, moves every app from the tile's position into its grid slot,
     * scaling up and fading in. The title follows slightly later.
     */
    private void animateIconsOut() {
        mDetailTitle.animate().cancel();
        mDetailTitle.setAlpha(0f);
        mDetailTitle.setTranslationX(dp(-16));
        mDetailGrid.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                ViewTreeObserver observer = mDetailGrid.getViewTreeObserver();
                if (observer.isAlive()) {
                    observer.removeOnPreDrawListener(this);
                }
                for (int i = 0; i < mDetailGrid.getChildCount(); i++) {
                    View icon = mDetailGrid.getChildAt(i);
                    icon.animate().cancel();
                    icon.setTranslationX(0f);
                    icon.setTranslationY(0f);
                    float[] from = offsetToOrigin(icon);
                    icon.setTranslationX(from[0]);
                    icon.setTranslationY(from[1]);
                    icon.setScaleX(ICON_START_SCALE);
                    icon.setScaleY(ICON_START_SCALE);
                    icon.setAlpha(0f);
                    icon.animate()
                            .translationX(0f)
                            .translationY(0f)
                            .scaleX(1f)
                            .scaleY(1f)
                            .alpha(1f)
                            .setStartDelay(i * OPEN_ICON_STAGGER_MS)
                            .setDuration(OPEN_ICON_MS)
                            .setInterpolator(EMPHASIZED_DECELERATE)
                            .start();
                }
                mDetailTitle.animate()
                        .alpha(1f)
                        .translationX(0f)
                        .setStartDelay(OPEN_TITLE_DELAY_MS)
                        .setDuration(OPEN_TITLE_MS)
                        .setInterpolator(EMPHASIZED_DECELERATE)
                        .start();
                return true;
            }
        });
        mDetailGrid.invalidate();
    }

    /** Sends every app back into the tile it came from, shrinking and fading as it goes. */
    private void animateIconsBack() {
        for (int i = 0; i < mDetailGrid.getChildCount(); i++) {
            View icon = mDetailGrid.getChildAt(i);
            icon.animate().cancel();
            // Translation is relative, so add the travel to wherever the icon is right now.
            float[] delta = offsetToOrigin(icon);
            icon.animate()
                    .translationX(icon.getTranslationX() + delta[0])
                    .translationY(icon.getTranslationY() + delta[1])
                    .scaleX(ICON_START_SCALE)
                    .scaleY(ICON_START_SCALE)
                    .alpha(0f)
                    .setStartDelay(i * CLOSE_ICON_STAGGER_MS)
                    .setDuration(CLOSE_ICON_MS)
                    .setInterpolator(EMPHASIZED_ACCELERATE)
                    .start();
        }
    }

    /**
     * Returns how far {@code icon} must move to sit on the centre of the origin tile, or on the
     * centre of the grid when no tile is known.
     */
    private float[] offsetToOrigin(View icon) {
        int[] iconXY = new int[2];
        icon.getLocationOnScreen(iconXY);
        float iconCx = iconXY[0] + icon.getWidth() / 2f;
        float iconCy = iconXY[1] + icon.getHeight() / 2f;

        float targetCx;
        float targetCy;
        if (mOrigin != null && mOrigin.getWidth() > 0) {
            int[] originXY = new int[2];
            mOrigin.getLocationOnScreen(originXY);
            targetCx = originXY[0] + mOrigin.getWidth() / 2f;
            targetCy = originXY[1] + mOrigin.getHeight() / 2f;
        } else {
            int[] gridXY = new int[2];
            mDetailGrid.getLocationOnScreen(gridXY);
            targetCx = gridXY[0] + mDetailGrid.getWidth() / 2f;
            targetCy = gridXY[1] + mDetailGrid.getHeight() / 2f;
        }
        return new float[] {targetCx - iconCx, targetCy - iconCy};
    }

    /** Puts the page and its contents back to rest, ready for the next open. */
    private void resetMotion() {
        mDetail.setAlpha(1f);
        mContent.setAlpha(1f);
        mDetailTitle.animate().cancel();
        mDetailTitle.setAlpha(1f);
        mDetailTitle.setTranslationX(0f);
        for (int i = 0; i < mDetailGrid.getChildCount(); i++) {
            View icon = mDetailGrid.getChildAt(i);
            icon.animate().cancel();
            icon.setAlpha(1f);
            icon.setScaleX(1f);
            icon.setScaleY(1f);
            icon.setTranslationX(0f);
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
        card.setBackground(roundRect(
                ColorUtils.setAlphaComponent(mTextColor, AllAppsSurfaceStyle.FILL_ALPHA),
                AllAppsSurfaceStyle.CORNER_RADIUS_DP));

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
        tile.setBackground(roundRect(
                ColorUtils.setAlphaComponent(mTextColor, AllAppsSurfaceStyle.FILL_ALPHA),
                AllAppsSurfaceStyle.CORNER_RADIUS_DP));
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
