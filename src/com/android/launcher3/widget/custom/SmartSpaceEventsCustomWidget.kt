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
package com.android.launcher3.widget.custom

import android.app.AlarmManager
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetProviderInfo
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.text.format.DateFormat
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.android.launcher3.LauncherPrefs
import com.android.launcher3.dagger.LauncherComponentProvider.appComponent
import com.android.launcher3.widget.LauncherAppWidgetProviderInfo
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import javax.inject.Inject

/**
 * Configurable smartspace: shows whichever events the user turned on in Settings, in a fixed
 * order (date, next alarm, battery, day progress). It uses only data that needs no extra
 * permission, refreshes every minute and on battery, alarm and time changes, and is an
 * alternative to the plain [SmartSpaceCustomWidget].
 */
class SmartSpaceEventsCustomWidget @Inject constructor() : CustomWidget {

    override val id: String = ID

    override fun updateWidgetInfo(context: Context, info: LauncherAppWidgetProviderInfo) {
        val idp = context.appComponent.idp
        info.resizeMode = AppWidgetProviderInfo.RESIZE_BOTH
        info.spanX = minOf(2, idp.numColumns)
        info.spanY = 1
        info.minSpanX = 1
        info.minSpanY = 1
        info.maxSpanX = idp.numColumns
        info.maxSpanY = 2
    }

    override fun createView(context: Context, info: LauncherAppWidgetProviderInfo): AppWidgetHostView =
        SmartSpaceEventsWidgetHostView(context)

    companion object {
        const val ID = "smartspace-events-widget"
    }
}

/** Host view that draws the enabled smartspace events itself instead of rendering RemoteViews. */
private class SmartSpaceEventsWidgetHostView(context: Context) : AppWidgetHostView(context) {

    private val eventList = LinearLayout(context)
    private var receiverRegistered = false

    private val updateReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                refresh()
            }
        }

    init {
        val density = resources.displayMetrics.density
        val pad = (14 * density).toInt()

        eventList.apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
        }
        val card =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                setPadding(pad, pad, pad, pad)
                background =
                    GradientDrawable().apply {
                        setColor(Color.argb(0x40, 0, 0, 0))
                        cornerRadius = 28 * density
                    }
                addView(eventList, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            }
        addView(card, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        refresh()
    }

    private fun refresh() {
        eventList.removeAllViews()
        val prefs = LauncherPrefs.get(context)
        val lines = buildList {
            if (prefs.get(LauncherPrefs.SMARTSPACE_DATE)) add(dateLine())
            if (prefs.get(LauncherPrefs.SMARTSPACE_ALARM)) add(alarmLine())
            if (prefs.get(LauncherPrefs.SMARTSPACE_BATTERY)) add(batteryLine())
            if (prefs.get(LauncherPrefs.SMARTSPACE_DAY_PROGRESS)) add(dayLine())
        }
        if (lines.isEmpty()) {
            eventList.addView(
                styledLine("Choose smartspace events in Settings", 14f, SOFT),
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT),
            )
            return
        }
        lines.forEachIndexed { index, text ->
            val view =
                if (index == 0) styledLine(text, 18f, Color.WHITE, medium = true)
                else styledLine(text, 14f, SOFT)
            eventList.addView(view, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        }
    }

    private fun styledLine(
        text: String,
        size: Float,
        color: Int,
        medium: Boolean = false,
    ): TextView =
        TextView(context).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            if (medium) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }

    private fun dateLine(): String =
        SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(Date())

    private fun alarmLine(): String {
        val next =
            try {
                context.getSystemService(AlarmManager::class.java)?.nextAlarmClock
            } catch (e: SecurityException) {
                null
            }
        return if (next == null) {
            "No alarm set"
        } else {
            val pattern = if (DateFormat.is24HourFormat(context)) "EEE HH:mm" else "EEE h:mm a"
            "Next alarm " + SimpleDateFormat(pattern, Locale.getDefault())
                .format(Date(next.triggerTime))
        }
    }

    private fun batteryLine(): String {
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        if (level < 0 || scale <= 0) {
            return "Battery unknown"
        }
        val percent = level * 100 / scale
        val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging =
            status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
        return if (charging) "Battery $percent% · charging" else "Battery $percent%"
    }

    private fun dayLine(): String {
        val now = Calendar.getInstance()
        val minutes = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        return "Day ${minutes * 100 / (24 * 60)}% done"
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        refresh()
        if (!receiverRegistered) {
            val filter =
                IntentFilter().apply {
                    addAction(Intent.ACTION_TIME_TICK)
                    addAction(Intent.ACTION_TIME_CHANGED)
                    addAction(Intent.ACTION_TIMEZONE_CHANGED)
                    addAction(Intent.ACTION_BATTERY_CHANGED)
                    addAction(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED)
                }
            ContextCompat.registerReceiver(
                context,
                updateReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            receiverRegistered = true
        }
    }

    override fun onDetachedFromWindow() {
        if (receiverRegistered) {
            context.unregisterReceiver(updateReceiver)
            receiverRegistered = false
        }
        super.onDetachedFromWindow()
    }

    private companion object {
        val SOFT: Int = Color.argb(0xE6, 0xFF, 0xFF, 0xFF)
    }
}
