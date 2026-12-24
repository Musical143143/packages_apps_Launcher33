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

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;

import com.android.launcher3.R;
import com.android.launcher3.util.Themes;

/** The "All | Categories" segmented control shown under the app drawer search bar. */
public class AllAppsModeToggle extends LinearLayout {

    /** Receives user-initiated mode changes. Not called for programmatic updates. */
    public interface OnModeChangedListener {
        void onModeChanged(boolean showCategories);
    }

    private final TextView mAllSegment;
    private final TextView mCategoriesSegment;
    private final int mTextColor;
    private final float mCornerRadius;
    private OnModeChangedListener mListener;
    private boolean mShowCategories;

    public AllAppsModeToggle(Context context, AttributeSet attrs) {
        super(context, attrs);
        float density = getResources().getDisplayMetrics().density;
        mCornerRadius = AllAppsSurfaceStyle.CORNER_RADIUS_DP * density;
        int padding = Math.round(4 * density);
        mTextColor = Themes.getAttrColor(context, android.R.attr.textColorPrimary);

        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setPadding(padding, padding, padding, padding);
        setBackground(roundRect(
                ColorUtils.setAlphaComponent(mTextColor, AllAppsSurfaceStyle.FILL_ALPHA)));

        mAllSegment = createSegment(R.string.all_apps_mode_all, Math.round(36 * density));
        mCategoriesSegment = createSegment(R.string.all_apps_mode_categories,
                Math.round(36 * density));
        mAllSegment.setOnClickListener(v -> select(false, true));
        mCategoriesSegment.setOnClickListener(v -> select(true, true));
        addView(mAllSegment);
        addView(mCategoriesSegment);
        styleSegments(false);
    }

    public void setOnModeChangedListener(OnModeChangedListener listener) {
        mListener = listener;
    }

    /** Updates the selected segment without notifying the listener. */
    public void setShowCategories(boolean showCategories) {
        if (mShowCategories != showCategories) {
            mShowCategories = showCategories;
            styleSegments(showCategories);
        }
    }

    public boolean isShowingCategories() {
        return mShowCategories;
    }

    private void select(boolean showCategories, boolean notify) {
        if (mShowCategories == showCategories) {
            return;
        }
        setShowCategories(showCategories);
        if (notify && mListener != null) {
            mListener.onModeChanged(showCategories);
        }
    }

    private TextView createSegment(int textRes, int heightPx) {
        TextView segment = new TextView(getContext());
        segment.setText(textRes);
        segment.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        segment.setTextColor(mTextColor);
        segment.setGravity(Gravity.CENTER);
        segment.setClickable(true);
        segment.setFocusable(true);
        segment.setLayoutParams(new LayoutParams(0, heightPx, 1f));
        return segment;
    }

    private void styleSegments(boolean showCategories) {
        styleSegment(mAllSegment, !showCategories);
        styleSegment(mCategoriesSegment, showCategories);
    }

    private void styleSegment(TextView segment, boolean selected) {
        segment.setSelected(selected);
        segment.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
        segment.setBackground(selected
                ? roundRect(ColorUtils.setAlphaComponent(mTextColor, AllAppsSurfaceStyle.SELECTED_ALPHA))
                : null);
    }

    private GradientDrawable roundRect(int color) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(mCornerRadius);
        return drawable;
    }
}
