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

import android.content.ComponentName;
import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.List;

/**
 * Tracks the media session the island shows (Spotify, YouTube Music and other players) and
 * forwards transport controls to it.
 *
 * Sessions are only visible to a notification listener that the user has enabled, so access is
 * gated on the launcher's existing {@code NotificationListener} service. Without that grant,
 * {@link #accessDenied()} is true and the island offers a shortcut to grant it.
 */
final class IslandMediaSource {

    /** Called on the main thread whenever the media state changes, including once a second. */
    interface Listener {
        void onMediaChanged();
    }

    private static final long PROGRESS_TICK_MS = 1000L;

    private final Context mContext;
    private final Listener mListener;
    private final ComponentName mListenerComponent;
    private final Handler mHandler = new Handler(Looper.getMainLooper());

    private MediaSessionManager mManager;
    private MediaController mController;
    private boolean mStarted;
    private boolean mAccessDenied;

    private String mTitle;
    private String mArtist;
    private Bitmap mArt;
    private boolean mPlaying;
    private long mDurationMs;
    private long mPositionMs;
    private long mPositionUpdatedAt;
    private float mSpeed = 1f;

    private final MediaController.Callback mCallback = new MediaController.Callback() {
        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            bind();
        }

        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            bind();
        }

        @Override
        public void onSessionDestroyed() {
            detach();
            pickSession(readSessions());
        }
    };

    private final MediaSessionManager.OnActiveSessionsChangedListener mSessionsChanged =
            this::pickSession;

    private final Runnable mProgressTick = new Runnable() {
        @Override
        public void run() {
            mListener.onMediaChanged();
            if (mPlaying) {
                mHandler.postDelayed(this, PROGRESS_TICK_MS);
            }
        }
    };

    IslandMediaSource(Context context, ComponentName listenerComponent, Listener listener) {
        mContext = context;
        mListenerComponent = listenerComponent;
        mListener = listener;
    }

    /** Starts watching media sessions. Safe to call repeatedly. */
    void start() {
        if (mStarted) {
            return;
        }
        mStarted = true;
        mManager = mContext.getSystemService(MediaSessionManager.class);
        if (mManager == null) {
            return;
        }
        try {
            mManager.addOnActiveSessionsChangedListener(mSessionsChanged, mListenerComponent);
            mAccessDenied = false;
            pickSession(mManager.getActiveSessions(mListenerComponent));
        } catch (SecurityException e) {
            // The user has not granted notification access to the launcher.
            mAccessDenied = true;
            bind();
        }
    }

    /** Stops watching and releases the active session. */
    void stop() {
        mStarted = false;
        mHandler.removeCallbacks(mProgressTick);
        if (mManager != null) {
            try {
                mManager.removeOnActiveSessionsChangedListener(mSessionsChanged);
            } catch (RuntimeException e) {
                // Listener was never registered.
            }
        }
        detach();
        clearState();
    }

    boolean isActive() {
        return mController != null && mTitle != null;
    }

    boolean accessDenied() {
        return mAccessDenied;
    }

    String title() {
        return mTitle;
    }

    String artist() {
        return mArtist;
    }

    Bitmap art() {
        return mArt;
    }

    boolean isPlaying() {
        return mPlaying;
    }

    /** Playback progress from 0 to 1000, or 0 when the duration is unknown. */
    int progressPerMille() {
        long pos = currentPositionMs();
        if (mDurationMs <= 0) {
            return 0;
        }
        return (int) Math.min(1000L, Math.max(0L, pos * 1000L / mDurationMs));
    }

    void togglePlayPause() {
        if (mController == null) {
            return;
        }
        if (mPlaying) {
            mController.getTransportControls().pause();
        } else {
            mController.getTransportControls().play();
        }
    }

    void next() {
        if (mController != null) {
            mController.getTransportControls().skipToNext();
        }
    }

    void previous() {
        if (mController != null) {
            mController.getTransportControls().skipToPrevious();
        }
    }

    private List<MediaController> readSessions() {
        if (mManager == null) {
            return null;
        }
        try {
            return mManager.getActiveSessions(mListenerComponent);
        } catch (SecurityException e) {
            mAccessDenied = true;
            return null;
        }
    }

    private void pickSession(List<MediaController> sessions) {
        if (sessions == null || sessions.isEmpty()) {
            detach();
            clearState();
            mListener.onMediaChanged();
            return;
        }
        MediaController chosen = sessions.get(0);
        for (MediaController c : sessions) {
            PlaybackState state = c.getPlaybackState();
            if (state != null && state.getState() == PlaybackState.STATE_PLAYING) {
                chosen = c;
                break;
            }
        }
        attach(chosen);
    }

    private void attach(MediaController controller) {
        if (controller == mController) {
            bind();
            return;
        }
        detach();
        mController = controller;
        controller.registerCallback(mCallback, mHandler);
        bind();
    }

    private void detach() {
        if (mController != null) {
            mController.unregisterCallback(mCallback);
            mController = null;
        }
    }

    private void bind() {
        mHandler.removeCallbacks(mProgressTick);
        if (mController == null) {
            clearState();
            mListener.onMediaChanged();
            return;
        }
        MediaMetadata metadata = mController.getMetadata();
        mTitle = metadata == null ? null : metadata.getString(MediaMetadata.METADATA_KEY_TITLE);
        mArtist = metadata == null ? null
                : metadata.getString(MediaMetadata.METADATA_KEY_ARTIST);
        mArt = metadata == null ? null : metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (mArt == null && metadata != null) {
            mArt = metadata.getBitmap(MediaMetadata.METADATA_KEY_ART);
        }
        mDurationMs = metadata == null ? 0L
                : metadata.getLong(MediaMetadata.METADATA_KEY_DURATION);

        PlaybackState state = mController.getPlaybackState();
        mPlaying = state != null && state.getState() == PlaybackState.STATE_PLAYING;
        mPositionMs = state == null ? 0L : state.getPosition();
        mPositionUpdatedAt = state == null ? 0L : state.getLastPositionUpdateTime();
        mSpeed = state == null || state.getPlaybackSpeed() <= 0f ? 1f
                : state.getPlaybackSpeed();

        if (mTitle == null) {
            mTitle = mController.getPackageName();
        }
        mListener.onMediaChanged();
        if (mPlaying) {
            mHandler.postDelayed(mProgressTick, PROGRESS_TICK_MS);
        }
    }

    private long currentPositionMs() {
        if (!mPlaying || mPositionUpdatedAt <= 0L) {
            return mPositionMs;
        }
        long elapsed = SystemClock.elapsedRealtime() - mPositionUpdatedAt;
        return mPositionMs + Math.round(elapsed * mSpeed);
    }

    private void clearState() {
        mTitle = null;
        mArtist = null;
        mArt = null;
        mPlaying = false;
        mDurationMs = 0L;
        mPositionMs = 0L;
        mPositionUpdatedAt = 0L;
        mSpeed = 1f;
    }
}
