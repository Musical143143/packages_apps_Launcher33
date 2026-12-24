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
package com.android.launcher3.settings;

import android.animation.ValueAnimator;
import android.content.Context;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.preference.Preference;
import androidx.preference.PreferenceViewHolder;

import com.android.launcher3.R;
import com.android.launcher3.TransitionEffects;

/**
 * Mini home screen in Transition animations settings. It loops the currently staged transition
 * so the user can see it before pressing Apply.
 */
public class TransitionPreviewPreference extends Preference {

    private static final long LOOP_DURATION_MS = 1600;

    private String mEffect = TransitionEffects.DEFAULT;
    @Nullable private View mPage;
    @Nullable private ValueAnimator mAnimator;

    public TransitionPreviewPreference(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        setSelectable(false);
    }

    /** Changes the transition shown in the preview; the loop picks it up immediately. */
    public void setEffect(String effect) {
        mEffect = effect;
    }

    @Override
    public void onBindViewHolder(PreferenceViewHolder holder) {
        super.onBindViewHolder(holder);
        mPage = holder.itemView.findViewById(R.id.transition_preview_page);
        startLoop();
    }

    private void startLoop() {
        if (mAnimator != null) {
            mAnimator.cancel();
        }
        mAnimator = ValueAnimator.ofFloat(-1f, 1f);
        mAnimator.setDuration(LOOP_DURATION_MS);
        mAnimator.setRepeatCount(ValueAnimator.INFINITE);
        mAnimator.setRepeatMode(ValueAnimator.REVERSE);
        mAnimator.addUpdateListener(animation -> {
            if (mPage != null) {
                TransitionEffects.apply(mPage, (float) animation.getAnimatedValue(), mEffect);
            }
        });
        mAnimator.start();
    }

    @Override
    protected void onDetached() {
        super.onDetached();
        if (mAnimator != null) {
            mAnimator.cancel();
        }
    }
}
