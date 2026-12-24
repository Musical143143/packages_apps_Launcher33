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
import android.text.format.DateFormat
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.android.launcher3.dagger.LauncherComponentProvider.appComponent
import com.android.launcher3.widget.LauncherAppWidgetProviderInfo
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

/**
 * Smart space: a glanceable card with today's date and the next alarm, if one is set.
 * Uses only data that needs no extra permission. It refreshes every minute and whenever the
 * next alarm changes.
 */
class SmartSpaceCustomWidget @Inject constructor() : CustomWidget {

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
        SmartSpaceWidgetHostView(context)

    companion object {
        const val ID = "smartspace-widget"
    }
}

/** Host view that draws the smart space card itself instead of rendering RemoteViews. */
private class SmartSpaceWidgetHostView(context: Context) : AppWidgetHostView(context) {

    private val dateText = TextView(context)
    private val alarmText = TextView(context)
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
        val primary = Color.WHITE
        val soft = Color.argb(0xE6, 0xFF, 0xFF, 0xFF)

        dateText.apply {
            setTextColor(primary)
            textSize = 18f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        alarmText.apply {
            setTextColor(soft)
            textSize = 14f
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
                addView(dateText, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT))
                addView(alarmText, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT))
            }
        addView(card, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        refresh()
    }

    private fun refresh() {
        val now = Date()
        val locale = Locale.getDefault()
        dateText.text = SimpleDateFormat("EEEE, d MMMM", locale).format(now)

        val nextAlarm =
            try {
                context.getSystemService(AlarmManager::class.java)?.nextAlarmClock
            } catch (e: SecurityException) {
                null
            }
        alarmText.text =
            if (nextAlarm == null) {
                "No alarm set"
            } else {
                val alarmDate = Date(nextAlarm.triggerTime)
                val pattern = if (DateFormat.is24HourFormat(context)) "EEE HH:mm" else "EEE h:mm a"
                "Next alarm ${SimpleDateFormat(pattern, locale).format(alarmDate)}"
            }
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
}
