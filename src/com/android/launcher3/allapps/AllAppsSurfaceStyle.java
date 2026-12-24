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

/**
 * Shared look for the app drawer's own surfaces (Recently installed card, category tiles,
 * All/Categories toggle and the category detail panel), so they all read as one design.
 */
final class AllAppsSurfaceStyle {

    /** Corner radius of cards, tiles and the mode toggle, in dp. */
    static final int CORNER_RADIUS_DP = 20;

    /** Alpha of the resting fill behind cards, tiles and the toggle track. */
    static final int FILL_ALPHA = 0x1F;

    /** Alpha of the fill behind the selected segment of the toggle. */
    static final int SELECTED_ALPHA = 0x33;

    /** Alpha of the opaque-ish background behind an open category panel. */
    static final int DETAIL_ALPHA = 0xE6;

    private AllAppsSurfaceStyle() {
    }
}
