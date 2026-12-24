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

import static android.content.pm.ApplicationInfo.CATEGORY_ACCESSIBILITY;
import static android.content.pm.ApplicationInfo.CATEGORY_AUDIO;
import static android.content.pm.ApplicationInfo.CATEGORY_GAME;
import static android.content.pm.ApplicationInfo.CATEGORY_IMAGE;
import static android.content.pm.ApplicationInfo.CATEGORY_MAPS;
import static android.content.pm.ApplicationInfo.CATEGORY_NEWS;
import static android.content.pm.ApplicationInfo.CATEGORY_PRODUCTIVITY;
import static android.content.pm.ApplicationInfo.CATEGORY_SOCIAL;
import static android.content.pm.ApplicationInfo.CATEGORY_UNDEFINED;
import static android.content.pm.ApplicationInfo.CATEGORY_VIDEO;

import android.os.UserHandle;

import androidx.annotation.StringRes;

import com.android.launcher3.R;
import com.android.launcher3.model.data.AppInfo;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Groups the personal apps shown in the "Categories" view of the app drawer.
 *
 * <p>Declaration order is the display order. An app is placed in the first category (in this
 * order) whose keyword list matches its package name or label. If no keyword matches, the
 * platform {@link android.content.pm.ApplicationInfo#category} is used, and anything still
 * unmatched lands in {@link #OTHER}.
 */
public enum AppCategory {
    SOCIAL(R.string.all_apps_category_social, CATEGORY_SOCIAL,
            "whatsapp", "telegram", "messenger", "instagram", "facebook", "snapchat",
            "pinterest", "twitter", "discord", "reddit", "linkedin", "dialer", "messages",
            "contacts", "gmail"),
    TOOLS(R.string.all_apps_category_tools, CATEGORY_ACCESSIBILITY,
            "settings", "calculator", "clock", "files", "recorder", "compass", "weather",
            "chrome", "play store", "vending", "calendar", "gemini", "chatgpt", "phone manager",
            "game assist", "ir remote", "theme store", "app picks", "scanner", "flashlight"),
    PHOTOGRAPHY(R.string.all_apps_category_photography, CATEGORY_IMAGE,
            "photos", "photo", "camera", "gallery", "lens", "snapseed", "picsart", "vsco"),
    ENTERTAINMENT(R.string.all_apps_category_entertainment, CATEGORY_VIDEO,
            "youtube", "videos", "music", "netflix", "spotify", "hotstar", "prime video",
            "movie", "kids"),
    SHOPPING_FOOD(R.string.all_apps_category_shopping_food, CATEGORY_UNDEFINED,
            "flipkart", "amazon", "myntra", "swiggy", "zomato", "blinkit", "meesho", "ajio",
            "instamart", "shop", "food", "grocer"),
    TRAVEL(R.string.all_apps_category_travel, CATEGORY_MAPS,
            "maps", "uber", "ola", "irctc", "makemytrip", "travel", "airbnb", "booking",
            "goibibo", "yatra", "rail", "metro"),
    OFFICE(R.string.all_apps_category_office, CATEGORY_PRODUCTIVITY,
            "docs", "sheets", "slides", "drive", "office", "meet", "notes", "keep", "claude",
            "assistant", "pdf", "wps"),
    FINANCE(R.string.all_apps_category_finance, CATEGORY_UNDEFINED,
            "phonepe", "paytm", "gpay", "paisa", "bhim", "bank", "wallet", "zerodha", "groww",
            "upi", "finance"),
    EDUCATION(R.string.all_apps_category_education, CATEGORY_UNDEFINED,
            "translate", "duolingo", "khan", "byju", "learn", "dictionary", "unacademy",
            "coursera", "study", "edu"),
    OTHER(R.string.all_apps_category_other, CATEGORY_UNDEFINED);

    /** Apps installed within this window are listed under "Recently installed". */
    public static final long RECENT_WINDOW_MS = 7L * 24 * 60 * 60 * 1000;

    private static final Comparator<AppInfo> BY_TITLE = Comparator.comparing(
            AppCategory::titleOf, String.CASE_INSENSITIVE_ORDER);

    @StringRes
    public final int titleRes;
    private final int platformCategory;
    private final String[] keywords;

    AppCategory(@StringRes int titleRes, int platformCategory, String... keywords) {
        this.titleRes = titleRes;
        this.platformCategory = platformCategory;
        this.keywords = keywords;
    }

    /** Returns the category an app belongs to. Never null. */
    public static AppCategory resolve(AppInfo app) {
        String haystack = (packageOf(app) + " " + titleOf(app)).toLowerCase(Locale.ROOT);
        for (AppCategory category : values()) {
            for (String keyword : category.keywords) {
                if (haystack.contains(keyword)) {
                    return category;
                }
            }
        }
        if (app.appCategory != CATEGORY_UNDEFINED) {
            for (AppCategory category : values()) {
                if (category != OTHER && category.platformCategory == app.appCategory) {
                    return category;
                }
            }
        }
        // Platform categories without an exact match (for example NEWS, GAME) map to the closest
        // group so that they are not lost in "Other".
        switch (app.appCategory) {
            case CATEGORY_GAME:
            case CATEGORY_AUDIO:
            case CATEGORY_NEWS:
                return ENTERTAINMENT;
            default:
                return OTHER;
        }
    }

    /**
     * Groups apps by category, in display order. Apps within each group are sorted by label.
     * Empty categories are omitted.
     */
    public static Map<AppCategory, List<AppInfo>> group(AppInfo[] apps) {
        Map<AppCategory, List<AppInfo>> groups = new EnumMap<>(AppCategory.class);
        for (AppInfo app : apps) {
            groups.computeIfAbsent(resolve(app), k -> new ArrayList<>()).add(app);
        }
        for (List<AppInfo> list : groups.values()) {
            list.sort(BY_TITLE);
        }
        return groups;
    }

    /**
     * Returns up to {@code max} personal apps installed within {@link #RECENT_WINDOW_MS} of
     * {@code nowMillis}, newest first.
     */
    public static List<AppInfo> recentlyInstalled(AppInfo[] apps, long nowMillis, int max) {
        List<AppInfo> recent = new ArrayList<>();
        for (AppInfo app : apps) {
            if (app.firstInstallTime > 0
                    && nowMillis - app.firstInstallTime <= RECENT_WINDOW_MS) {
                recent.add(app);
            }
        }
        recent.sort(Comparator.comparingLong((AppInfo a) -> a.firstInstallTime).reversed());
        return recent.size() > max ? new ArrayList<>(recent.subList(0, max)) : recent;
    }

    /**
     * Returns only apps that belong to the personal profile, which is what the categories view
     * shows. Work and private-space apps stay in their own tabs.
     */
    public static AppInfo[] personalApps(AppInfo[] apps, UserHandle personalUser) {
        List<AppInfo> personal = new ArrayList<>();
        for (AppInfo app : apps) {
            if (personalUser == null || personalUser.equals(app.user)) {
                personal.add(app);
            }
        }
        return personal.toArray(AppInfo.EMPTY_ARRAY);
    }

    private static String packageOf(AppInfo app) {
        return app.componentName == null ? "" : app.componentName.getPackageName();
    }

    private static String titleOf(AppInfo app) {
        return app.title == null ? "" : app.title.toString();
    }
}
