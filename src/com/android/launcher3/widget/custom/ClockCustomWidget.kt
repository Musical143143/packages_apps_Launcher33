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

import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetProviderInfo
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.format.DateFormat
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.android.launcher3.LauncherPrefChangeListener
import com.android.launcher3.LauncherPrefs
import com.android.launcher3.dagger.LauncherComponentProvider.appComponent
import com.android.launcher3.widget.LauncherAppWidgetProviderInfo
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

/**
 * A home-screen clock: weekday, a large 24h (or 12h) time whose first digit is red, and the
 * date. The view refreshes every minute while it is attached to a window.
 */
class ClockCustomWidget @Inject constructor() : CustomWidget {

    override val id: String = ID

    override fun updateWidgetInfo(context: Context, info: LauncherAppWidgetProviderInfo) {
        val idp = context.appComponent.idp
        info.resizeMode = AppWidgetProviderInfo.RESIZE_BOTH
        info.spanX = minOf(2, idp.numColumns)
        info.spanY = 2
        info.minSpanX = 2
        info.minSpanY = 1
        info.maxSpanX = idp.numColumns
        info.maxSpanY = 2
    }

    override fun createView(context: Context, info: LauncherAppWidgetProviderInfo): AppWidgetHostView =
        ClockWidgetHostView(context)

    companion object {
        const val ID = "clock-widget"
    }
}

/** Host view that draws the clock itself instead of rendering RemoteViews. */
private class ClockWidgetHostView(context: Context) : AppWidgetHostView(context) {

    private val dayText = TextView(context)
    private val timeText = TextView(context)
    private val dateText = TextView(context)
    private var receiverRegistered = false

    private val prefListener = LauncherPrefChangeListener { key ->
        if (key == LauncherPrefs.CLOCK_HOUR_COLOR.sharedPrefKey ||
            key == LauncherPrefs.CLOCK_HOUR_COLOR_CUSTOM.sharedPrefKey
        ) {
            refresh()
        }
    }

    private val tickReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                refresh()
            }
        }

    init {
        val density = resources.displayMetrics.density
        val pad = (16 * density).toInt()
        val white = Color.WHITE
        val soft = Color.argb(0xE6, 0xFF, 0xFF, 0xFF)

        dayText.apply {
            setTextColor(soft)
            textSize = 16f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        timeText.apply {
            setTextColor(white)
            textSize = 56f
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            includeFontPadding = false
        }
        dateText.apply {
            setTextColor(soft)
            textSize = 16f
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
                addView(dayText, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT))
                addView(timeText, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT))
                addView(dateText, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT))
            }
        addView(card, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        refresh()
    }

    private fun refresh() {
        val now = Date()
        val locale = Locale.getDefault()
        val pattern = if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm"
        val time = SimpleDateFormat(pattern, locale).format(now)
        val hourColor = hourColor()

        dayText.text = SimpleDateFormat("EEEE", locale).format(now)
        dateText.text = SimpleDateFormat("d MMMM", locale).format(now)
        timeText.text =
            SpannableString(time).apply {
                val hourEnd = time.indexOf(':').takeIf { it > 0 } ?: time.length
                setSpan(
                    ForegroundColorSpan(hourColor),
                    0,
                    hourEnd,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
    }

    private fun hourColor(): Int =
        try {
            val prefs = LauncherPrefs.get(context)
            val choice = prefs.get(LauncherPrefs.CLOCK_HOUR_COLOR)
            val hex = if (choice == CUSTOM_CHOICE) prefs.get(LauncherPrefs.CLOCK_HOUR_COLOR_CUSTOM) else choice
            Color.parseColor(hex.trim())
        } catch (e: IllegalArgumentException) {
            DEFAULT_HOUR_COLOR
        }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        LauncherPrefs.get(context).addListener(
            prefListener,
            LauncherPrefs.CLOCK_HOUR_COLOR,
            LauncherPrefs.CLOCK_HOUR_COLOR_CUSTOM,
        )
        refresh()
        if (!receiverRegistered) {
            val filter =
                IntentFilter().apply {
                    addAction(Intent.ACTION_TIME_TICK)
                    addAction(Intent.ACTION_TIME_CHANGED)
                    addAction(Intent.ACTION_TIMEZONE_CHANGED)
                }
            ContextCompat.registerReceiver(
                context,
                tickReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            receiverRegistered = true
        }
    }

    override fun onDetachedFromWindow() {
        LauncherPrefs.get(context).removeListener(
            prefListener,
            LauncherPrefs.CLOCK_HOUR_COLOR,
            LauncherPrefs.CLOCK_HOUR_COLOR_CUSTOM,
        )
        if (receiverRegistered) {
            context.unregisterReceiver(tickReceiver)
            receiverRegistered = false
        }
        super.onDetachedFromWindow()
    }
}

private val DEFAULT_HOUR_COLOR = 0xFFFF3B30.toInt()
private const val CUSTOM_CHOICE = "custom"
