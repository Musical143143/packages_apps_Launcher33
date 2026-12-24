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
package com.android.launcher3.icons;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Resources;
import android.content.res.XmlResourceParser;
import android.graphics.drawable.Drawable;
import android.util.Log;
import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Loads third-party icon packs. A pack is an app that declares one of the common icon-pack
 * intents and ships an {@code appfilter.xml} mapping each app's component to a drawable name.
 */
public final class IconPackManager {

    private static final String TAG = "IconPackManager";
    private static final String APPFILTER = "appfilter.xml";
    private static final String COMPONENT_PREFIX = "ComponentInfo{";

    /** The intents icon packs usually declare, so they show up in the picker. */
    private static final String[] PACK_ACTIONS = {
            "org.adw.launcher.THEMES",
            "com.novalauncher.THEME",
            "com.anddoes.launcher.THEME",
            "com.teslacoilsw.launcher.THEME",
            "com.gau.go.launcherex.theme",
    };

    /** An installed icon pack that the user can choose. */
    public static final class Pack {
        public final String packageName;
        public final CharSequence label;

        Pack(String packageName, CharSequence label) {
            this.packageName = packageName;
            this.label = label;
        }
    }

    private static String sLoadedPack;
    private static Resources sPackResources;
    private static Map<ComponentName, String> sFilter = new HashMap<>();

    private IconPackManager() {
    }

    /** Returns the installed icon packs, one entry per package. */
    public static List<Pack> installedPacks(Context context) {
        PackageManager pm = context.getPackageManager();
        Map<String, Pack> packs = new LinkedHashMap<>();
        for (String action : PACK_ACTIONS) {
            for (ResolveInfo info : pm.queryIntentActivities(new Intent(action), 0)) {
                String pkg = info.activityInfo.packageName;
                if (!packs.containsKey(pkg)) {
                    packs.put(pkg, new Pack(pkg, info.loadLabel(pm)));
                }
            }
        }
        return new ArrayList<>(packs.values());
    }

    /**
     * Returns the pack's drawable for {@code component}, or null when the pack is not set, has no
     * entry for the app, or cannot be read.
     */
    public static synchronized Drawable getIcon(Context context, String pack,
            ComponentName component, int dpi) {
        if (pack == null || pack.isEmpty() || component == null) {
            return null;
        }
        try {
            if (!pack.equals(sLoadedPack)) {
                load(context, pack);
            }
            String drawableName = sFilter.get(component);
            if (drawableName == null || sPackResources == null) {
                return null;
            }
            int id = sPackResources.getIdentifier(drawableName, "drawable", pack);
            if (id == 0) {
                return null;
            }
            return sPackResources.getDrawableForDensity(id, dpi, null);
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            Log.w(TAG, "Icon pack " + pack + " is unavailable", e);
            return null;
        }
    }

    private static void load(Context context, String pack)
            throws PackageManager.NameNotFoundException {
        Resources res = context.getPackageManager().getResourcesForApplication(pack);
        Map<ComponentName, String> filter = new HashMap<>();
        boolean parsed = false;
        try (InputStream in = res.getAssets().open(APPFILTER)) {
            XmlPullParser parser = Xml.newPullParser();
            parser.setInput(in, "UTF-8");
            parse(parser, filter);
            parsed = true;
        } catch (IOException | XmlPullParserException e) {
            Log.d(TAG, "No assets/" + APPFILTER + " in " + pack);
        }
        if (!parsed) {
            int id = res.getIdentifier("appfilter", "xml", pack);
            if (id != 0) {
                try (XmlResourceParser parser = res.getXml(id)) {
                    parse(parser, filter);
                } catch (IOException | XmlPullParserException e) {
                    Log.w(TAG, "Could not read appfilter.xml from " + pack, e);
                }
            }
        }
        sFilter = filter;
        sPackResources = res;
        sLoadedPack = pack;
    }

    private static void parse(XmlPullParser parser, Map<ComponentName, String> out)
            throws IOException, XmlPullParserException {
        int type;
        while ((type = parser.next()) != XmlPullParser.END_DOCUMENT) {
            if (type == XmlPullParser.START_TAG && "item".equals(parser.getName())) {
                ComponentName component = toComponent(
                        parser.getAttributeValue(null, "component"));
                String drawable = parser.getAttributeValue(null, "drawable");
                if (component != null && drawable != null) {
                    out.put(component, drawable);
                }
            }
        }
    }

    /** Accepts both {@code ComponentInfo{pkg/cls}} and {@code pkg/cls}. */
    private static ComponentName toComponent(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        if (value.startsWith(COMPONENT_PREFIX) && value.endsWith("}")) {
            value = value.substring(COMPONENT_PREFIX.length(), value.length() - 1);
        }
        return ComponentName.unflattenFromString(value);
    }
}
