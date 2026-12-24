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

import android.view.View;

/**
 * Page-swipe transitions chosen in Transition animations settings. Shared by the home screen and
 * the settings preview so both show the same motion.
 */
public final class TransitionEffects {

    public static final String DEFAULT = "default";
    public static final String ROLL = "roll";
    public static final String CUBE = "cube";
    public static final String FLIP = "flip";
    public static final String CARD = "card";
    public static final String TILT = "tilt";

    private TransitionEffects() {
    }

    /**
     * Transforms [page] for a scroll [progress] in [-1, 1], where 0 means the page is centred.
     * [DEFAULT] leaves the page untouched.
     */
    public static void apply(View page, float progress, String effect) {
        if (effect == null || DEFAULT.equals(effect)) {
            return;
        }
        float width = page.getWidth();
        float p = Math.max(-1f, Math.min(1f, progress));
        page.setRotationX(0f);
        page.setRotationY(0f);
        page.setRotation(0f);
        page.setTranslationX(0f);
        page.setScaleX(1f);
        page.setScaleY(1f);
        page.setPivotX(width / 2f);
        page.setPivotY(page.getHeight() / 2f);
        switch (effect) {
            case CUBE -> {
                // Pages rotate around the shared edge, like faces of a cube.
                page.setPivotX(p < 0 ? 0f : width);
                page.setRotationY(p * 90f);
            }
            case FLIP -> {
                // Page turns over its vertical centre axis, hidden past 90 degrees.
                page.setRotationY(p * 180f);
                page.setAlpha(Math.abs(p) < 0.5f ? 1f : 0f);
            }
            case CARD -> {
                // Neighbouring pages shrink and slide underneath.
                float s = 1f - 0.12f * Math.abs(p);
                page.setScaleX(s);
                page.setScaleY(s);
                page.setTranslationX(-p * width * 0.08f);
            }
            case ROLL -> {
                // Page rolls over its top edge like a drum.
                page.setPivotY(0f);
                page.setRotationX(-p * 45f);
            }
            case TILT -> page.setRotation(p * 12f);
            default -> { }
        }
    }
}
