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
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.android.launcher3.LauncherFiles
import com.android.launcher3.LauncherPrefs
import com.android.launcher3.R
import com.android.launcher3.dagger.LauncherComponentProvider.appComponent
import com.android.launcher3.widget.LauncherAppWidgetProviderInfo
import java.util.Calendar
import javax.inject.Inject

/**
 * Home screen greeting: a time-based greeting with an emoji, and under it either an inspirational
 * line, a quote or nothing, as chosen in Settings. The whole card is hidden while the
 * "Show greeting" setting is off. The line changes once a day and the greeting once an hour.
 */
class GreetingCustomWidget @Inject constructor() : CustomWidget {

    override val id: String = ID

    override fun updateWidgetInfo(context: Context, info: LauncherAppWidgetProviderInfo) {
        val idp = context.appComponent.idp
        info.resizeMode = AppWidgetProviderInfo.RESIZE_BOTH
        info.spanX = minOf(2, idp.numColumns)
        info.spanY = 1
        info.minSpanX = 1
        info.minSpanY = 1
        info.maxSpanX = idp.numColumns
        info.maxSpanY = 1
    }

    override fun createView(context: Context, info: LauncherAppWidgetProviderInfo): AppWidgetHostView =
        GreetingWidgetHostView(context)

    companion object {
        const val ID = "greeting-widget"
    }
}

/** Host view that draws the greeting itself, following the Settings toggle and message choice. */
private class GreetingWidgetHostView(context: Context) : AppWidgetHostView(context) {

    private val greetingLine = TextView(context)
    private val messageLine = TextView(context)
    private val card = LinearLayout(context)
    private var receiverRegistered = false
    private var prefsListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    private val timeReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                refresh()
            }
        }

    init {
        val density = resources.displayMetrics.density
        val pad = (14 * density).toInt()

        greetingLine.apply {
            textSize = 22f
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        messageLine.apply {
            textSize = 14f
            setTextColor(SOFT)
        }
        card.apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setPadding(pad, pad, pad, pad)
            background =
                GradientDrawable().apply {
                    setColor(Color.argb(0x40, 0, 0, 0))
                    cornerRadius = 28 * density
                }
            addView(greetingLine, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            addView(
                messageLine,
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                    topMargin = (4 * density).toInt()
                },
            )
        }
        addView(card, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        refresh()
    }

    private fun refresh() {
        val prefs = LauncherPrefs.get(context)
        val enabled = prefs.get(LauncherPrefs.GREETING_ENABLED)
        card.visibility = if (enabled) View.VISIBLE else View.GONE
        if (!enabled) return

        val now = Calendar.getInstance()
        val (word, emoji) =
            when (now.get(Calendar.HOUR_OF_DAY)) {
                in 5..11 -> context.getString(R.string.greeting_morning) to EMOJI_MORNING
                in 12..16 -> context.getString(R.string.greeting_afternoon) to EMOJI_AFTERNOON
                in 17..20 -> context.getString(R.string.greeting_evening) to EMOJI_EVENING
                else -> context.getString(R.string.greeting_night) to EMOJI_NIGHT
            }
        greetingLine.text = "$emoji $word"

        // Pick the line by day of year, so it changes daily and stays the same within a day.
        val day = now.get(Calendar.DAY_OF_YEAR)
        val message =
            when (prefs.get(LauncherPrefs.GREETING_MESSAGE)) {
                "none" -> null
                "quote" -> pick(R.array.greeting_quotes, day)
                else -> pick(R.array.greeting_inspirations, day)
            }
        messageLine.text = message.orEmpty()
        messageLine.visibility = if (message == null) View.GONE else View.VISIBLE
    }

    private fun pick(arrayRes: Int, index: Int): String? {
        val items = resources.getStringArray(arrayRes)
        return if (items.isEmpty()) null else items[index % items.size]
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
                }
            ContextCompat.registerReceiver(
                context,
                timeReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            receiverRegistered = true
        }
        if (prefsListener == null) {
            // Apply the Settings toggle and message choice as soon as they change.
            val listener =
                SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                    if (
                        key == LauncherPrefs.GREETING_ENABLED.sharedPrefKey ||
                            key == LauncherPrefs.GREETING_MESSAGE.sharedPrefKey
                    ) {
                        post { refresh() }
                    }
                }
            context
                .getSharedPreferences(LauncherFiles.SHARED_PREFERENCES_KEY, Context.MODE_PRIVATE)
                .registerOnSharedPreferenceChangeListener(listener)
            prefsListener = listener
        }
    }

    override fun onDetachedFromWindow() {
        if (receiverRegistered) {
            context.unregisterReceiver(timeReceiver)
            receiverRegistered = false
        }
        prefsListener?.let {
            context
                .getSharedPreferences(LauncherFiles.SHARED_PREFERENCES_KEY, Context.MODE_PRIVATE)
                .unregisterOnSharedPreferenceChangeListener(it)
        }
        prefsListener = null
        super.onDetachedFromWindow()
    }

    private companion object {
        val SOFT: Int = Color.argb(0xE6, 0xFF, 0xFF, 0xFF)
        const val EMOJI_MORNING = "\uD83C\uDF05" // sunrise over mountains
        const val EMOJI_AFTERNOON = "\u2600\uFE0F" // sun
        const val EMOJI_EVENING = "\uD83C\uDF07" // sunset over buildings
        const val EMOJI_NIGHT = "\uD83C\uDF19" // crescent moon
    }
}
