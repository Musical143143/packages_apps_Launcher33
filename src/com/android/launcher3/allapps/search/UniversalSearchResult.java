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
package com.android.launcher3.allapps.search;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Drawable;
import android.util.Log;

/** A non-app row in universal search: a Settings screen, a contact, or a web suggestion. */
public final class UniversalSearchResult {

    private static final String TAG = "UniversalSearchResult";

    /** What kind of result this row is. */
    public enum Kind { SETTING, CONTACT, WEB }

    public final Kind kind;
    public final CharSequence title;
    public final CharSequence subtitle;
    public final Drawable icon;
    public final Intent intent;

    public UniversalSearchResult(Kind kind, CharSequence title, CharSequence subtitle,
            Drawable icon, Intent intent) {
        this.kind = kind;
        this.title = title;
        this.subtitle = subtitle;
        this.icon = icon;
        this.intent = intent;
    }

    /** Opens this result. Closes nothing; the drawer stays where it is. */
    public void launch(Context context) {
        try {
            context.startActivity(new Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException e) {
            Log.w(TAG, "No activity for " + kind + " result: " + title);
        }
    }
}
