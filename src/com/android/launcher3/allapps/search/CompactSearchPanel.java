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
package com.android.launcher3.allapps.search;

import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.android.launcher3.Launcher;
import com.android.launcher3.R;
import com.android.launcher3.allapps.BaseAllAppsAdapter.AdapterItem;
import com.android.launcher3.search.SearchCallback;

import java.util.ArrayList;
import java.util.List;

/**
 * Compact universal search shown above the home search pill. Typing runs the same universal search
 * as the app drawer (apps, settings, contacts, web suggestions). Results open directly; the
 * "All apps" row keeps the pill's original behavior of opening the drawer.
 */
public final class CompactSearchPanel {

    private static final int MAX_RESULTS = 6;

    private final Launcher mLauncher;
    private final ViewGroup mHost;
    private final Runnable mOpenAllApps;
    private final UniversalSearchAlgorithm mAlgorithm;
    private final LinearLayout mPanel;
    private final EditText mQuery;
    private final LinearLayout mRows;
    private final View mScrim;
    private final float mDensity;
    private boolean mShowing;

    public CompactSearchPanel(Launcher launcher, ViewGroup host, Runnable openAllApps) {
        mLauncher = launcher;
        mHost = host;
        mOpenAllApps = openAllApps;
        mAlgorithm = new UniversalSearchAlgorithm(launcher, launcher.getUiExecutor(), true);
        Context context = launcher;
        mDensity = context.getResources().getDisplayMetrics().density;
        int pad = Math.round(12 * mDensity);

        // Full-screen transparent layer under the panel: tapping outside the panel closes it.
        mScrim = new View(context);
        mScrim.setVisibility(View.GONE);
        mScrim.setOnClickListener(v -> hide());
        mHost.addView(mScrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        mPanel = new LinearLayout(context);
        mPanel.setOrientation(LinearLayout.VERTICAL);
        mPanel.setPadding(pad, pad, pad, pad);
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(20 * mDensity);
        background.setColor(resolveAttrColor(context, android.R.attr.colorBackgroundFloating));
        mPanel.setBackground(background);
        mPanel.setElevation(8 * mDensity);
        mPanel.setClickable(true);
        mPanel.setVisibility(View.GONE);

        mQuery = new EditText(context);
        mQuery.setHint(R.string.compact_search_hint);
        mQuery.setSingleLine(true);
        mQuery.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        mQuery.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                search(s.toString().trim());
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        mPanel.addView(mQuery, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        mRows = new LinearLayout(context);
        mRows.setOrientation(LinearLayout.VERTICAL);
        mPanel.addView(mRows, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        mHost.addView(mPanel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
    }

    public boolean isShowing() {
        return mShowing;
    }

    /** Shows the panel just above {@code anchor}, which is the home search pill. */
    public void show(View anchor) {
        int gap = Math.round(8 * mDensity);
        int margin = Math.round(16 * mDensity);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) mPanel.getLayoutParams();
        lp.bottomMargin = Math.max(0, mHost.getHeight() - anchor.getTop() + gap);
        lp.width = Math.min(Math.round(340 * mDensity), mHost.getWidth() - 2 * margin);
        mPanel.setLayoutParams(lp);
        mScrim.setVisibility(View.VISIBLE);
        mPanel.setVisibility(View.VISIBLE);
        mShowing = true;
        mQuery.setText("");
        renderRows(new ArrayList<>());
        mQuery.requestFocus();
        InputMethodManager imm = mLauncher.getSystemService(InputMethodManager.class);
        if (imm != null) {
            imm.showSoftInput(mQuery, 0);
        }
    }

    /** Hides the panel and the keyboard. */
    public void hide() {
        mShowing = false;
        mScrim.setVisibility(View.GONE);
        mPanel.setVisibility(View.GONE);
        InputMethodManager imm = mLauncher.getSystemService(InputMethodManager.class);
        if (imm != null) {
            imm.hideSoftInputFromWindow(mQuery.getWindowToken(), 0);
        }
        mAlgorithm.cancel(true);
    }

    private void search(String query) {
        if (query.isEmpty()) {
            mAlgorithm.cancel(true);
            renderRows(new ArrayList<>());
            return;
        }
        mAlgorithm.doSearch(query, new SearchCallback<AdapterItem>() {
            @Override
            public void onSearchResult(String resultQuery, ArrayList<AdapterItem> items) {
                if (mShowing && resultQuery.equals(mQuery.getText().toString().trim())) {
                    renderRows(items);
                }
            }

            @Override
            public void clearSearchResult() {
                mRows.removeAllViews();
            }
        });
    }

    private void renderRows(List<AdapterItem> items) {
        mRows.removeAllViews();
        int shown = 0;
        for (AdapterItem item : items) {
            if (shown++ >= MAX_RESULTS) {
                break;
            }
            CharSequence title;
            CharSequence subtitle = null;
            Drawable icon;
            if (item.itemInfo != null) {
                title = item.itemInfo.title;
                icon = item.itemInfo.bitmap.getBadgeDrawable(mLauncher, false);
            } else if (item.searchResult != null) {
                title = item.searchResult.title;
                subtitle = item.searchResult.subtitle;
                icon = item.searchResult.icon;
            } else {
                continue;
            }
            String label = (subtitle == null || subtitle.length() == 0)
                    ? String.valueOf(title) : title + " · " + subtitle;
            addRow(label, icon, () -> launch(item));
        }
        addRow(mLauncher.getString(R.string.compact_search_all_apps),
                mLauncher.getDrawable(R.drawable.ic_allapps_search), () -> {
            hide();
            mOpenAllApps.run();
        });
    }

    private void addRow(CharSequence label, Drawable icon, Runnable onClick) {
        Context context = mLauncher;
        int pad = Math.round(12 * mDensity);
        int iconSize = Math.round(28 * mDensity);
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(pad, pad, pad, pad);
        TypedValue ripple = new TypedValue();
        context.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
        row.setBackgroundResource(ripple.resourceId);
        if (icon != null) {
            ImageView image = new ImageView(context);
            image.setImageDrawable(icon);
            image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.addView(image, new LinearLayout.LayoutParams(iconSize, iconSize));
        }
        TextView text = new TextView(context);
        text.setText(label);
        text.setSingleLine(true);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        textLp.setMarginStart(icon != null ? Math.round(12 * mDensity) : 0);
        row.addView(text, textLp);
        row.setOnClickListener(v -> onClick.run());
        mRows.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void launch(AdapterItem item) {
        if (item.itemInfo != null && item.itemInfo.intent != null) {
            mLauncher.startActivity(new Intent(item.itemInfo.intent)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } else if (item.searchResult != null) {
            item.searchResult.launch(mLauncher);
        }
        hide();
    }

    private static int resolveAttrColor(Context context, int attr) {
        TypedValue value = new TypedValue();
        context.getTheme().resolveAttribute(attr, value, true);
        return value.data;
    }
}
