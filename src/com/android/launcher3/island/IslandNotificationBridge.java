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

import android.os.Handler;
import android.os.Looper;
import android.service.notification.StatusBarNotification;

import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * Forwards notifications posted to the launcher's existing notification listener to the island.
 * Listeners are only held while the island is running, so nothing outlives the controller.
 */
public final class IslandNotificationBridge {

    /** Receives posted and removed notifications on the main thread. */
    public interface Listener {
        void onNotificationPosted(StatusBarNotification sbn);

        void onNotificationRemoved(StatusBarNotification sbn);
    }

    private static final Set<Listener> sListeners = new CopyOnWriteArraySet<>();
    private static final Handler sMain = new Handler(Looper.getMainLooper());

    private IslandNotificationBridge() {
    }

    public static void addListener(Listener listener) {
        sListeners.add(listener);
    }

    public static void removeListener(Listener listener) {
        sListeners.remove(listener);
    }

    /** Called from the notification listener service when a notification is posted. */
    public static void onPosted(StatusBarNotification sbn) {
        if (sbn == null || sListeners.isEmpty()) {
            return;
        }
        sMain.post(() -> {
            for (Listener listener : sListeners) {
                listener.onNotificationPosted(sbn);
            }
        });
    }

    /** Called from the notification listener service when a notification is removed. */
    public static void onRemoved(StatusBarNotification sbn) {
        if (sbn == null || sListeners.isEmpty()) {
            return;
        }
        sMain.post(() -> {
            for (Listener listener : sListeners) {
                listener.onNotificationRemoved(sbn);
            }
        });
    }
}
