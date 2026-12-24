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
package com.android.launcher3.island;

import android.animation.LayoutTransition;
import android.app.AlarmManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.provider.AlarmClock;
import android.text.format.DateFormat;
import android.util.Log;
import android.view.View;
import android.widget.TextView;

import com.android.launcher3.R;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Drives the home-screen "dynamic island" pill: shows the time, and expands on tap to reveal the
 * date and next alarm. Refreshes at each minute boundary while started.
 */
public final class DynamicIslandController implements View.OnClickListener {

    private final View mRoot;
    private final TextView mTime;
    private final TextView mDetail;
    private final TextView mBattery;
    private boolean mBatteryReceiverRegistered;
    private final BroadcastReceiver mBatteryReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            refresh();
        }
    };
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Runnable mMinuteTick = new Runnable() {
        @Override
        public void run() {
            refresh();
            scheduleNextMinute();
        }
    };
    private boolean mExpanded;

    public DynamicIslandController(View root) {
        mRoot = root;
        mTime = root.findViewById(R.id.dynamic_island_time);
        mDetail = root.findViewById(R.id.dynamic_island_detail);
        mBattery = root.findViewById(R.id.dynamic_island_battery);
        // Animate the expand/collapse so the pill grows smoothly instead of snapping.
        if (root instanceof android.view.ViewGroup) {
            ((android.view.ViewGroup) root).setLayoutTransition(new LayoutTransition());
        }
        root.setOnClickListener(this);
        // Long-press opens the clock app's alarm list, so the island works as a shortcut too.
        root.setOnLongClickListener(v -> {
            openAlarms(v.getContext());
            return true;
        });
    }

    /** Shows the island and keeps it updated each minute. */
    public void start() {
        mRoot.setVisibility(View.VISIBLE);
        registerBatteryReceiver();
        refresh();
        mHandler.removeCallbacks(mMinuteTick);
        scheduleNextMinute();
    }

    /** Stops minute and battery updates while Launcher is paused. */
    public void pause() {
        mHandler.removeCallbacks(mMinuteTick);
        unregisterBatteryReceiver();
    }

    /** Hides the island and stops updates. */
    public void stop() {
        pause();
        mRoot.setVisibility(View.GONE);
    }

    private void registerBatteryReceiver() {
        if (mBatteryReceiverRegistered) {
            return;
        }
        // Battery state needs no permission; the receiver only fires on changes.
        mRoot.getContext().registerReceiver(mBatteryReceiver,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        mBatteryReceiverRegistered = true;
    }

    private void unregisterBatteryReceiver() {
        if (!mBatteryReceiverRegistered) {
            return;
        }
        try {
            mRoot.getContext().unregisterReceiver(mBatteryReceiver);
        } catch (IllegalArgumentException e) {
            // Already unregistered.
        }
        mBatteryReceiverRegistered = false;
    }

    @Override
    public void onClick(View v) {
        mExpanded = !mExpanded;
        applyExpanded();
    }

    private void applyExpanded() {
        mDetail.setVisibility(mExpanded ? View.VISIBLE : View.GONE);
        mBattery.setVisibility(mExpanded ? View.VISIBLE : View.GONE);
        refresh();
    }

    private static void openAlarms(Context context) {
        try {
            context.startActivity(new Intent(AlarmClock.ACTION_SHOW_ALARMS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (android.content.ActivityNotFoundException e) {
            Log.w("DynamicIsland", "No clock app to show alarms", e);
        }
    }

    /** Reads the current battery level and charging state without a permission. */
    private String batteryText() {
        Context context = mRoot.getContext();
        Intent status = context.registerReceiver(null,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (status == null) {
            return "";
        }
        int level = status.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = status.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        if (level < 0 || scale <= 0) {
            return "";
        }
        int percent = Math.round(level * 100f / scale);
        int plugged = status.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        boolean charging = plugged == BatteryManager.BATTERY_STATUS_CHARGING
                || plugged == BatteryManager.BATTERY_STATUS_FULL;
        return context.getString(charging ? R.string.dynamic_island_battery_charging
                : R.string.dynamic_island_battery_on, percent);
    }

    private void refresh() {
        Date now = new Date();
        Locale locale = Locale.getDefault();
        boolean is24 = DateFormat.is24HourFormat(mRoot.getContext());
        mTime.setText(new SimpleDateFormat(is24 ? "HH:mm" : "h:mm", locale).format(now));
        if (mExpanded) {
            String alarm = nextAlarmText(locale, is24);
            mDetail.setText(new SimpleDateFormat("EEE, d MMM", locale).format(now)
                    + " · " + alarm);
            mBattery.setText(batteryText());
        }
    }

    private String nextAlarmText(Locale locale, boolean is24) {
        AlarmManager.AlarmClockInfo next = null;
        try {
            AlarmManager am = mRoot.getContext().getSystemService(AlarmManager.class);
            if (am != null) {
                next = am.getNextAlarmClock();
            }
        } catch (SecurityException e) {
            // Alarm info is optional; fall through to the "no alarm" label.
        }
        if (next == null) {
            return mRoot.getContext().getString(R.string.dynamic_island_no_alarm);
        }
        String pattern = is24 ? "EEE HH:mm" : "EEE h:mm a";
        return mRoot.getContext().getString(R.string.dynamic_island_next_alarm,
                new SimpleDateFormat(pattern, locale).format(new Date(next.getTriggerTime())));
    }

    private void scheduleNextMinute() {
        long delay = 60_000L - (System.currentTimeMillis() % 60_000L) + 50L;
        mHandler.postDelayed(mMinuteTick, delay);
    }
}
