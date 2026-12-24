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

import static com.android.launcher3.allapps.BaseAllAppsAdapter.VIEW_TYPE_EMPTY_SEARCH;

import android.Manifest;
import android.app.Activity;
import android.content.ContentResolver;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.provider.ContactsContract;
import android.provider.Settings;
import android.util.Log;

import androidx.annotation.AnyThread;
import androidx.annotation.StringRes;

import com.android.launcher3.LauncherAppState;
import com.android.launcher3.R;
import com.android.launcher3.allapps.BaseAllAppsAdapter.AdapterItem;
import com.android.launcher3.model.data.AppInfo;
import com.android.launcher3.search.SearchAlgorithm;
import com.android.launcher3.search.SearchCallback;
import com.android.launcher3.search.StringMatcherUtility;
import com.android.launcher3.util.Executors;
import com.android.launcher3.util.LooperExecutor;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Future;

/**
 * Universal search for the app drawer. Results are, in order: matching apps (as before),
 * matching Settings screens, matching contacts (once the user grants contacts access), and
 * Google search suggestions.
 *
 * <p>Local results are shown straight away. Suggestions come from the network and are added to
 * the list when they arrive, as long as the query has not changed.
 */
public class UniversalSearchAlgorithm implements SearchAlgorithm<AdapterItem> {

    private static final String TAG = "UniversalSearchAlgorithm";

    private static final int MAX_SETTINGS = 4;
    private static final int MAX_CONTACTS = 4;
    private static final int MAX_SUGGESTIONS = 5;
    private static final int NETWORK_TIMEOUT_MS = 1500;
    private static final int REQUEST_CONTACTS_PERMISSION = 7431;

    private static final String SUGGEST_URL =
            "https://suggestqueries.google.com/complete/search?client=firefox&q=";
    private static final String WEB_SEARCH_URL = "https://www.google.com/search?q=";

    /** A Settings screen that can be found by name. */
    private static final class SettingEntry {
        @StringRes final int titleRes;
        final String action;

        SettingEntry(@StringRes int titleRes, String action) {
            this.titleRes = titleRes;
            this.action = action;
        }
    }

    private static final SettingEntry[] SETTINGS = {
            new SettingEntry(R.string.search_setting_wifi, Settings.ACTION_WIFI_SETTINGS),
            new SettingEntry(R.string.search_setting_bluetooth, Settings.ACTION_BLUETOOTH_SETTINGS),
            new SettingEntry(R.string.search_setting_display, Settings.ACTION_DISPLAY_SETTINGS),
            new SettingEntry(R.string.search_setting_sound, Settings.ACTION_SOUND_SETTINGS),
            new SettingEntry(R.string.search_setting_battery,
                    Settings.ACTION_BATTERY_SAVER_SETTINGS),
            new SettingEntry(R.string.search_setting_location,
                    Settings.ACTION_LOCATION_SOURCE_SETTINGS),
            new SettingEntry(R.string.search_setting_apps, Settings.ACTION_APPLICATION_SETTINGS),
            new SettingEntry(R.string.search_setting_storage,
                    Settings.ACTION_INTERNAL_STORAGE_SETTINGS),
            new SettingEntry(R.string.search_setting_date_time, Settings.ACTION_DATE_SETTINGS),
            new SettingEntry(R.string.search_setting_accessibility,
                    Settings.ACTION_ACCESSIBILITY_SETTINGS),
            new SettingEntry(R.string.search_setting_security, Settings.ACTION_SECURITY_SETTINGS),
            new SettingEntry(R.string.search_setting_privacy, Settings.ACTION_PRIVACY_SETTINGS),
            new SettingEntry(R.string.search_setting_language, Settings.ACTION_LOCALE_SETTINGS),
            new SettingEntry(R.string.search_setting_notifications,
                    Settings.ACTION_ALL_APPS_NOTIFICATION_SETTINGS),
            new SettingEntry(R.string.search_setting_airplane,
                    Settings.ACTION_AIRPLANE_MODE_SETTINGS),
            new SettingEntry(R.string.search_setting_accounts, Settings.ACTION_SYNC_SETTINGS),
            new SettingEntry(R.string.search_setting_about, Settings.ACTION_DEVICE_INFO_SETTINGS),
            new SettingEntry(R.string.search_setting_developer,
                    Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
            new SettingEntry(R.string.search_setting_wireless, Settings.ACTION_WIRELESS_SETTINGS),
    };

    // The most recent instance, so a permission result can re-run the search it was asked for.
    private static WeakReference<UniversalSearchAlgorithm> sLatest = new WeakReference<>(null);
    private static boolean sContactsPermissionRequested;

    private final Context mContext;
    private final LauncherAppState mAppState;
    private final Handler mResultHandler;
    private final boolean mAddNoResultsMessage;
    private volatile String mActiveQuery;
    private String mLastQuery;
    private SearchCallback<AdapterItem> mLastCallback;
    private Future<?> mSuggestionRequest;

    public UniversalSearchAlgorithm(Context context, LooperExecutor uiExecutor,
            boolean addNoResultsMessage) {
        mContext = context;
        mAppState = LauncherAppState.getInstance(context);
        mResultHandler = new Handler(uiExecutor.getLooper());
        mAddNoResultsMessage = addNoResultsMessage;
        sLatest = new WeakReference<>(this);
    }

    @Override
    public void cancel(boolean interruptActiveRequests) {
        mActiveQuery = null;
        if (interruptActiveRequests) {
            mResultHandler.removeCallbacksAndMessages(null);
            if (mSuggestionRequest != null) {
                mSuggestionRequest.cancel(true);
            }
        }
    }

    @Override
    public void doSearch(String query, SearchCallback<AdapterItem> callback) {
        mActiveQuery = query;
        mLastQuery = query;
        mLastCallback = callback;
        if (mSuggestionRequest != null) {
            mSuggestionRequest.cancel(true);
        }
        requestContactsPermissionIfNeeded();

        mAppState.getModel().enqueueModelUpdateTask((taskController, dataModel, apps) -> {
            ArrayList<AdapterItem> local = new ArrayList<>(
                    DefaultAppSearchAlgorithm.getTitleMatchResult(mContext, apps.data, query));
            for (UniversalSearchResult result : matchSettings(query)) {
                local.add(AdapterItem.asSearchResult(result));
            }
            for (UniversalSearchResult result : matchContacts(query)) {
                local.add(AdapterItem.asSearchResult(result));
            }
            postIfCurrent(query, local, callback);
            fetchSuggestions(query, local, callback);
        });
    }

    /** Called from the launcher when the user answers the contacts permission prompt. */
    public static void onPermissionResult(int requestCode) {
        if (requestCode != REQUEST_CONTACTS_PERMISSION) {
            return;
        }
        UniversalSearchAlgorithm latest = sLatest.get();
        if (latest != null && latest.mLastQuery != null && latest.mLastCallback != null) {
            latest.doSearch(latest.mLastQuery, latest.mLastCallback);
        }
    }

    /** Shows the contacts permission prompt once, the first time the user searches. */
    private void requestContactsPermissionIfNeeded() {
        if (sContactsPermissionRequested || hasContactsPermission()) {
            return;
        }
        Activity activity = findActivity(mContext);
        if (activity == null) {
            return;
        }
        sContactsPermissionRequested = true;
        activity.requestPermissions(
                new String[] {Manifest.permission.READ_CONTACTS}, REQUEST_CONTACTS_PERMISSION);
    }

    private boolean hasContactsPermission() {
        return mContext.checkSelfPermission(Manifest.permission.READ_CONTACTS)
                == PackageManager.PERMISSION_GRANTED;
    }

    @AnyThread
    private void postIfCurrent(String query, List<AdapterItem> results,
            SearchCallback<AdapterItem> callback) {
        mResultHandler.post(() -> {
            if (query.equals(mActiveQuery)) {
                callback.onSearchResult(query, new ArrayList<>(results));
            }
        });
    }

    /**
     * Fetches Google suggestions on a background thread, then delivers the full list. If the
     * network is slow or unavailable the local results are already on screen.
     */
    @AnyThread
    private void fetchSuggestions(String query, List<AdapterItem> local,
            SearchCallback<AdapterItem> callback) {
        mSuggestionRequest = Executors.THREAD_POOL_EXECUTOR.submit(() -> {
            ArrayList<AdapterItem> combined = new ArrayList<>(local);
            if (!query.isBlank()) {
                for (String suggestion : fetchGoogleSuggestions(query)) {
                    UniversalSearchResult web = new UniversalSearchResult(
                            UniversalSearchResult.Kind.WEB,
                            suggestion,
                            mContext.getString(R.string.search_result_web_subtitle),
                            mContext.getDrawable(R.drawable.ic_allapps_search),
                            new Intent(Intent.ACTION_VIEW,
                                    Uri.parse(WEB_SEARCH_URL + Uri.encode(suggestion))));
                    combined.add(AdapterItem.asSearchResult(web));
                }
            }
            if (mAddNoResultsMessage && combined.isEmpty()) {
                combined.add(emptyMessage(query));
            }
            postIfCurrent(query, combined, callback);
        });
    }

    private static AdapterItem emptyMessage(String query) {
        AdapterItem item = new AdapterItem(VIEW_TYPE_EMPTY_SEARCH);
        // Placeholder info only carries the query text, as in DefaultAppSearchAlgorithm.
        AppInfo placeholder = new AppInfo();
        placeholder.title = query;
        item.itemInfo = placeholder;
        return item;
    }

    /** Settings screens whose names match the query, resolved on this device. */
    private List<UniversalSearchResult> matchSettings(String query) {
        List<UniversalSearchResult> results = new ArrayList<>();
        PackageManager pm = mContext.getPackageManager();
        String queryLower = query.toLowerCase(Locale.ROOT);
        StringMatcherUtility.StringMatcher matcher = StringMatcherUtility.StringMatcher.getInstance();
        String subtitle = mContext.getString(R.string.search_result_settings_subtitle);
        for (SettingEntry entry : SETTINGS) {
            if (results.size() >= MAX_SETTINGS) {
                break;
            }
            String title = mContext.getString(entry.titleRes);
            if (!StringMatcherUtility.matches(queryLower, title, matcher)) {
                continue;
            }
            Intent intent = new Intent(entry.action);
            ResolveInfo info = pm.resolveActivity(intent, 0);
            if (info == null) {
                continue;
            }
            results.add(new UniversalSearchResult(UniversalSearchResult.Kind.SETTING, title,
                    subtitle, info.loadIcon(pm), intent));
        }
        return results;
    }

    /** Contacts whose display name contains the query. Empty until permission is granted. */
    private List<UniversalSearchResult> matchContacts(String query) {
        List<UniversalSearchResult> results = new ArrayList<>();
        if (!hasContactsPermission()) {
            return results;
        }
        ContentResolver resolver = mContext.getContentResolver();
        String subtitle = mContext.getString(R.string.search_result_contact_subtitle);
        try (Cursor cursor = resolver.query(ContactsContract.Contacts.CONTENT_URI,
                new String[] {
                        ContactsContract.Contacts._ID,
                        ContactsContract.Contacts.LOOKUP_KEY,
                        ContactsContract.Contacts.DISPLAY_NAME_PRIMARY},
                ContactsContract.Contacts.DISPLAY_NAME_PRIMARY + " LIKE ?",
                new String[] {"%" + query + "%"},
                ContactsContract.Contacts.DISPLAY_NAME_PRIMARY + " COLLATE NOCASE ASC LIMIT "
                        + MAX_CONTACTS)) {
            if (cursor == null) {
                return results;
            }
            while (cursor.moveToNext()) {
                Uri uri = ContactsContract.Contacts.getLookupUri(
                        cursor.getLong(0), cursor.getString(1));
                results.add(new UniversalSearchResult(UniversalSearchResult.Kind.CONTACT,
                        cursor.getString(2), subtitle,
                        mContext.getDrawable(R.drawable.ic_allapps_search),
                        new Intent(Intent.ACTION_VIEW, uri)));
            }
        } catch (SecurityException e) {
            Log.w(TAG, "Contacts unavailable", e);
        }
        return results;
    }

    /** Google's public suggestion endpoint. Returns an empty list if it can't be reached. */
    private static List<String> fetchGoogleSuggestions(String query) {
        List<String> suggestions = new ArrayList<>();
        HttpURLConnection connection = null;
        try {
            URL url = new URL(SUGGEST_URL + Uri.encode(query));
            connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(NETWORK_TIMEOUT_MS);
            connection.setReadTimeout(NETWORK_TIMEOUT_MS);
            try (InputStream in = connection.getInputStream()) {
                String body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                // The response is ["query", ["suggestion", ...], ...].
                JSONArray items = new JSONArray(body).getJSONArray(1);
                for (int i = 0; i < items.length() && suggestions.size() < MAX_SUGGESTIONS; i++) {
                    suggestions.add(items.getString(i));
                }
            }
        } catch (IOException | JSONException e) {
            Log.w(TAG, "Suggestions unavailable", e);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
        return suggestions;
    }

    private static Activity findActivity(Context context) {
        Context current = context;
        while (current instanceof ContextWrapper wrapper) {
            if (wrapper instanceof Activity activity) {
                return activity;
            }
            current = wrapper.getBaseContext();
        }
        return null;
    }
}
