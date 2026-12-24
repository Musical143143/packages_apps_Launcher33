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
package com.android.launcher3;

import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.SystemClock;
import android.view.Window;
import android.view.WindowManager;

/**
 * Outdoor mode: raises the screen to maximum brightness while the launcher is in the foreground,
 * so the home screen stays readable in sunlight. "Automatic" turns this on when the ambient light
 * sensor reads bright daylight, and off again in shade. Brightness is only overridden while the
 * launcher is resumed, and is restored in {@link #stop()}.
 */
public final class OutdoorModeController implements SensorEventListener {

    /** Ambient light (lux) at or above which automatic mode turns outdoor mode on. */
    private static final float ON_LUX = 10000f;
    /** Ambient light (lux) below which automatic mode turns outdoor mode off again. */
    private static final float OFF_LUX = 3000f;
    /** How long the light must stay past a threshold before the mode changes. */
    private static final long HOLD_MS = 3000L;

    private final Launcher mLauncher;
    private final SensorManager mSensors;
    private final Sensor mLight;
    private boolean mListening;
    private boolean mActive;
    private long mCandidateSince = -1L;

    public OutdoorModeController(Launcher launcher) {
        mLauncher = launcher;
        mSensors = launcher.getSystemService(SensorManager.class);
        mLight = mSensors == null ? null : mSensors.getDefaultSensor(Sensor.TYPE_LIGHT);
    }

    /** Applies the chosen mode. Called when the launcher resumes. */
    public void start() {
        String mode = LauncherPrefs.get(mLauncher).get(LauncherPrefs.OUTDOOR_MODE);
        if ("auto".equals(mode) && mLight != null) {
            mActive = false;
            mCandidateSince = -1L;
            if (!mListening) {
                mSensors.registerListener(this, mLight, SensorManager.SENSOR_DELAY_NORMAL);
                mListening = true;
            }
            applyBrightness(false);
        } else {
            stopListening();
            mActive = "on".equals(mode);
            applyBrightness(mActive);
        }
    }

    /** Stops listening and gives brightness back to the system. Called when the launcher pauses. */
    public void stop() {
        stopListening();
        mActive = false;
        mCandidateSince = -1L;
        applyBrightness(false);
    }

    private void stopListening() {
        if (mListening) {
            mSensors.unregisterListener(this);
            mListening = false;
        }
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        float lux = event.values[0];
        long now = SystemClock.elapsedRealtime();
        // Hysteresis: turning on needs ON_LUX, and staying on needs only OFF_LUX.
        boolean want = mActive ? lux >= OFF_LUX : lux >= ON_LUX;
        if (want == mActive) {
            mCandidateSince = -1L;
            return;
        }
        if (mCandidateSince < 0L) {
            mCandidateSince = now;
            return;
        }
        if (now - mCandidateSince >= HOLD_MS) {
            mActive = want;
            mCandidateSince = -1L;
            applyBrightness(mActive);
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }

    private void applyBrightness(boolean on) {
        Window window = mLauncher.getWindow();
        WindowManager.LayoutParams lp = window.getAttributes();
        float target = on ? 1f : WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        if (lp.screenBrightness != target) {
            lp.screenBrightness = target;
            window.setAttributes(lp);
        }
    }
}
