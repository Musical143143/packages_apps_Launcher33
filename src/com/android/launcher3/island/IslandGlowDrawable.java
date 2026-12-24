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

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.drawable.Drawable;
import android.view.animation.OvershootInterpolator;

/**
 * Two glowing rings that spring outward from the island and fade, drawn when a notification
 * arrives. Progress runs from 0 to 1; the second ring starts a little after the first.
 */
final class IslandGlowDrawable extends Drawable {

    private static final int[] COLORS = {
        0xFF7DA7FF, 0xFFB39DFF, 0xFFFFB5C5, 0xFF7DA7FF
    };
    private static final float WAVE_OFFSET = 0.2f;
    private static final float MAX_GROWTH = 0.28f;

    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mRect = new RectF();
    private final OvershootInterpolator mSpring = new OvershootInterpolator(1.3f);
    private final float mStrokePx;
    private float mProgress;

    IslandGlowDrawable(float density) {
        mStrokePx = 3f * density;
        mPaint.setStyle(Paint.Style.STROKE);
    }

    void setProgress(float progress) {
        mProgress = progress;
        invalidateSelf();
    }

    @Override
    protected void onBoundsChange(android.graphics.Rect bounds) {
        super.onBoundsChange(bounds);
        SweepGradient shader = new SweepGradient(bounds.exactCenterX(), bounds.exactCenterY(),
                COLORS, null);
        mPaint.setShader(shader);
    }

    @Override
    public void draw(Canvas canvas) {
        if (getBounds().isEmpty()) {
            return;
        }
        for (int wave = 0; wave < 2; wave++) {
            float p = (mProgress - wave * WAVE_OFFSET) / (1f - WAVE_OFFSET);
            if (p <= 0f || p >= 1f) {
                continue;
            }
            float spring = mSpring.getInterpolation(p);
            float scale = 1f + MAX_GROWTH * spring;
            float halfW = getBounds().width() / 2f * scale;
            float halfH = getBounds().height() / 2f * scale;
            float cx = getBounds().exactCenterX();
            float cy = getBounds().exactCenterY();
            mRect.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH);
            float fade = 1f - p;
            mPaint.setAlpha(Math.round(fade * 220f));
            mPaint.setStrokeWidth(mStrokePx * (1f - 0.5f * p));
            float radius = halfH;
            canvas.drawRoundRect(mRect, radius, radius, mPaint);
        }
    }

    @Override
    public void setAlpha(int alpha) {
        mPaint.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        mPaint.setColorFilter(colorFilter);
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
