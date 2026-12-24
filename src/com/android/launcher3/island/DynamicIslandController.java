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

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;

import android.Manifest;
import android.animation.LayoutTransition;
import android.animation.AnimatorListenerAdapter;
import android.animation.TimeInterpolator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.PendingIntent;
import android.graphics.Rect;
import android.view.DisplayCutout;
import android.view.WindowInsets;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.graphics.drawable.GradientDrawable;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.AlarmClock;
import android.service.notification.StatusBarNotification;
import android.telephony.TelephonyCallback;
import android.telecom.TelecomManager;
import android.telephony.TelephonyManager;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.util.Log;
import android.view.GestureDetector;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.android.launcher3.LauncherPrefs;
import com.android.launcher3.R;
import com.android.launcher3.notification.NotificationListener;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Drives the home-screen dynamic island. It has three modes: compact (time or the current
 * activity), expanded (details, swipe between activities, swipe up to dismiss), and controls
 * (after a long press). Tap outside the island collapses it, and it also collapses after the
 * configured timeout.
 *
 * Activities are event-driven and need no extra permissions: charging state and full-charge
 * events from the battery broadcast, clipboard copies from the clipboard manager, and the next
 * alarm from AlarmManager.
 */
public final class DynamicIslandController {

    private enum Mode { COMPACT, EXPANDED, CONTROLS }

    private static final String KEY_CLIPBOARD = "clipboard";
    private static final String KEY_FULL_CHARGE = "full_charge";
    private static final String KEY_CHARGING = "charging";
    private static final String KEY_ALARM = "alarm";
    private static final String KEY_MEDIA = "media";
    private static final String KEY_MEDIA_HINT = "media_hint";
    private static final String KEY_CALL = "call";
    private static final String KEY_CALL_HINT = "call_hint";
    private static final String KEY_NOTIFICATION = "notification";
    private static final long NOTIFICATION_SHOW_MS = 6000L;
    private static final int REQUEST_PHONE_STATE = 4231;
    private static final String KEY_STOPWATCH = "stopwatch";
    private static final String KEY_TIMER = "timer";
    private static final String KEY_TIMER_DONE = "timer_done";
    private static final String KEY_BLUETOOTH = "bluetooth";
    private static final long BLUETOOTH_SHOW_MS = 4000L;
    private static final long TIMER_DONE_SHOW_MS = 6000L;
    private static final long GLOW_DURATION_MS = 1100L;
    private static final long REVEAL_MS = 15000L;
    private static final String ACTION_BT_BATTERY =
            "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED";
    private static final String EXTRA_BT_BATTERY = "android.bluetooth.device.extra.BATTERY_LEVEL";
    private static final UUID BATTERY_SERVICE =
            UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb");
    private static final UUID BATTERY_LEVEL =
            UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb");
    private static final long GATT_TIMEOUT_MS = 15000L;
    private static final String KEY_NAVIGATION = "navigation";
    private static final String KEY_SCREEN_RECORD = "screen_record";
    /** Charging currents at or above this (in microamps) are treated as fast charging. */
    private static final long FAST_CHARGE_MICROAMPS = 1_500_000L;
    /** Maps apps whose ongoing navigation notification drives the navigation activity. */
    private static final java.util.Set<String> NAVIGATION_PACKAGES = new java.util.HashSet<>(
            java.util.Arrays.asList("com.google.android.apps.maps", "com.waze"));
    private static final long CLIPBOARD_SHOW_MS = 4000L;
    private static final long FULL_CHARGE_SHOW_MS = 5000L;
    private static final long BASE_TRANSITION_MS = 380L;
    /** One easing curve for every island movement: quick start, long soft landing, no overshoot. */
    private static final TimeInterpolator EASE = new PathInterpolator(0.2f, 0f, 0f, 1f);

    private final View mRoot;
    private final TextView mTime;
    private final TextView mDetail;
    private final TextView mExtra;
    private final View mControls;
    private final View mDetailRow;
    private final ImageView mIcon;
    private final IslandNotificationBridge.Listener mNotifListener =
            new IslandNotificationBridge.Listener() {
                @Override
                public void onNotificationPosted(StatusBarNotification sbn) {
                    DynamicIslandController.this.onNotificationPosted(sbn);
                }

                @Override
                public void onNotificationRemoved(StatusBarNotification sbn) {
                    DynamicIslandController.this.onNotificationRemoved(sbn);
                }
            };
    private boolean mFastCharging;
    private IslandGlowDrawable mGlow;
    private ValueAnimator mGlowAnim;
    private Item mNavigationItem;
    private String mNavigationKey;
    private Item mScreenRecordItem;
    private String mScreenRecordKey;
    private final TelephonyCallback mCallCallback = new CallListener();
    private boolean mCallRegistered;
    private int mCallState = TelephonyManager.CALL_STATE_IDLE;
    private long mCallStartedAt;
    private Item mLatestNotification;
    /** Private mode: end of the current authenticated reveal, 0 when hidden. */
    private long mRevealUntil;
    private final Runnable mRehide = this::refresh;
    private android.os.CancellationSignal mRevealSignal;
    /** Top margin in px from the Position setting, used when no camera cutout is found. */
    private int mPresetTopPx;
    /** Height of the island in its compact state; the cutout alignment anchors to this. */
    private int mCompactHeightPx;
    private final View.OnLayoutChangeListener mCutoutLayoutListener =
            (v, l, t, r, b, ol, ot, or, ob) -> applyCutoutFit();
    private final View mMediaRow;
    private final ImageView mArt;
    private final TextView mMediaTitle;
    private final ProgressBar mProgress;
    private final ImageView mBtnPlay;
    private final IslandMediaSource mMedia;
    private final GradientDrawable mBackground;
    private final GestureDetector mGestures;
    private final LayoutTransition mLayoutTransition = new LayoutTransition();
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final float mCompactRadius;
    private float mExpandedRadius;
    private float mBaseScale = 1f;
    private final View mBtnStopwatch;
    private final View mBtnTimer;
    private boolean mStopwatchRunning;
    private long mStopwatchStart;
    private long mStopwatchAccum;
    private long mTimerEndsAt;
    private Item mBluetoothItem;
    private boolean mBluetoothRegistered;
    private final View mCallControls;
    private final View mBtnAnswer;
    private final View mBtnEndCall;
    private int mEarbudBattery = -1;
    private BluetoothDevice mLastBtDevice;
    private BluetoothGatt mGatt;
    private final float mDensity;
    private final int mMinFlingVelocity;
    private final Map<String, Long> mTransientUntil = new HashMap<>();

    private Mode mMode = Mode.COMPACT;
    private int mActiveIndex;
    private List<Item> mLastItems = new ArrayList<>();
    private View mScrim;
    private ValueAnimator mRadiusAnim;
    private float mCurrentRadius;
    private boolean mRunning;

    private int mBatteryPercent = -1;
    private int mLastBatteryStatus = -1;
    private boolean mCharging;
    private boolean mFull;

    private ClipboardManager mClipboard;
    private boolean mClipboardRegistered;
    private boolean mBatteryRegistered;

    private final Runnable mMinuteTick = new Runnable() {
        @Override
        public void run() {
            refresh();
            if (mRunning) {
                scheduleNextMinute();
            }
        }
    };
    private final Runnable mRefreshTransient = this::refresh;
    private final Runnable mAutoCollapse = this::collapse;

    private final BroadcastReceiver mBatteryReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            handleBattery(intent);
            refresh();
        }
    };

    private final ClipboardManager.OnPrimaryClipChangedListener mClipListener = () -> {
        mTransientUntil.put(KEY_CLIPBOARD, System.currentTimeMillis() + CLIPBOARD_SHOW_MS);
        mHandler.removeCallbacks(mRefreshTransient);
        mHandler.postDelayed(mRefreshTransient, CLIPBOARD_SHOW_MS + 50L);
        refresh();
    };

    public DynamicIslandController(View root) {
        mRoot = root;
        Context context = root.getContext();
        mDensity = context.getResources().getDisplayMetrics().density;
        mCompactRadius = 16f * mDensity;
        mExpandedRadius = 24f * mDensity;
        mCurrentRadius = mCompactRadius;
        mMinFlingVelocity = ViewConfiguration.get(context).getScaledMinimumFlingVelocity();

        mTime = root.findViewById(R.id.dynamic_island_time);
        mDetail = root.findViewById(R.id.dynamic_island_detail);
        mExtra = root.findViewById(R.id.dynamic_island_extra);
        mControls = root.findViewById(R.id.dynamic_island_controls);
        mDetailRow = root.findViewById(R.id.dynamic_island_detail_row);
        mCallControls = root.findViewById(R.id.dynamic_island_call_controls);
        mBtnAnswer = root.findViewById(R.id.dynamic_island_btn_answer);
        mBtnEndCall = root.findViewById(R.id.dynamic_island_btn_end_call);
        mBtnAnswer.setOnClickListener(v -> answerCall());
        mBtnEndCall.setOnClickListener(v -> endCall());
        mBtnStopwatch = root.findViewById(R.id.dynamic_island_btn_stopwatch);
        mBtnTimer = root.findViewById(R.id.dynamic_island_btn_timer);
        mBtnStopwatch.setOnClickListener(v -> {
            toggleStopwatch();
            collapse();
        });
        mBtnTimer.setOnClickListener(v -> {
            toggleTimer();
            collapse();
        });
        mIcon = root.findViewById(R.id.dynamic_island_icon);
        mMediaRow = root.findViewById(R.id.dynamic_island_media);
        mArt = root.findViewById(R.id.dynamic_island_art);
        mMediaTitle = root.findViewById(R.id.dynamic_island_media_title);
        mProgress = root.findViewById(R.id.dynamic_island_progress);
        mBtnPlay = root.findViewById(R.id.dynamic_island_btn_play);
        mMedia = new IslandMediaSource(context,
                new ComponentName(context, NotificationListener.class), this::refresh);
        root.findViewById(R.id.dynamic_island_btn_prev).setOnClickListener(v -> mMedia.previous());
        mBtnPlay.setOnClickListener(v -> mMedia.togglePlayPause());
        root.findViewById(R.id.dynamic_island_btn_next).setOnClickListener(v -> mMedia.next());
        root.findViewById(R.id.dynamic_island_btn_alarms).setOnClickListener(v -> {
            openAlarms(context);
            collapse();
        });
        root.findViewById(R.id.dynamic_island_btn_settings).setOnClickListener(v -> {
            openIslandSettings(context);
            collapse();
        });

        mBackground = (GradientDrawable) root.getBackground().mutate();
        mBackground.setCornerRadius(mCompactRadius);

        if (root instanceof ViewGroup) {
            ((ViewGroup) root).setLayoutTransition(mLayoutTransition);
        }

        mGestures = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onSingleTapUp(MotionEvent e) {
                onIslandTap();
                return true;
            }

            @Override
            public void onLongPress(MotionEvent e) {
                onIslandLongPress();
            }

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                return onIslandFling(vx, vy);
            }
        });
        // The island consumes its own touches only, so launcher gestures outside it still work.
        root.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    animatePress(0.96f);
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    animatePress(1f);
                    break;
                default:
                    break;
            }
            mGestures.onTouchEvent(e);
            return true;
        });
    }

    /** Shows the island, registers event sources and starts minute updates. */
    public void start() {
        mRoot.setVisibility(View.VISIBLE);
        if (mRunning) {
            refresh();
            return;
        }
        mRunning = true;
        registerListeners();
        if (prefs().get(LauncherPrefs.ISLAND_MEDIA)) {
            mMedia.start();
        }
        IslandNotificationBridge.addListener(mNotifListener);
        mRoot.removeOnLayoutChangeListener(mCutoutLayoutListener);
        mRoot.addOnLayoutChangeListener(mCutoutLayoutListener);
        applyStyle();
        handleBattery(readStickyBattery());
        refresh();
        scheduleNextMinute();
    }

    /** Stops updates and collapses while Launcher is paused. */
    public void pause() {
        mRunning = false;
        cancelGlow();
        cancelReveal();
        mHandler.removeCallbacks(mMinuteTick);
        mHandler.removeCallbacks(mAutoCollapse);
        mHandler.removeCallbacks(mRefreshTransient);
        unregisterListeners();
        IslandNotificationBridge.removeListener(mNotifListener);
        unregisterCall();
        mHandler.removeCallbacks(mCallTick);
        mHandler.removeCallbacks(mTimerTick);
        mMedia.stop();
        removeScrim();
        mMode = Mode.COMPACT;
        applyCorners(mCompactRadius);
    }

    /** Hides the island and stops all updates. */
    public void stop() {
        pause();
        mRoot.setVisibility(View.GONE);
    }

    // ---- Gestures and modes -------------------------------------------------------------

    private void onIslandTap() {
        if (!mRunning) {
            return;
        }
        if (mMode == Mode.COMPACT) {
            setMode(Mode.EXPANDED);
            return;
        }
        Item active = activeItem();
        if (active != null) {
            switch (active.key) {
                case KEY_MEDIA_HINT:
                    startSafely(mRoot.getContext(), new Intent(
                            android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                    collapse();
                    return;
                case KEY_CALL_HINT:
                    requestPhonePermission();
                    return;
                case KEY_NOTIFICATION:
                    if (isMasked()) {
                        requestReveal();
                        return;
                    }
                    openNotification(active);
                    return;
                case KEY_NAVIGATION:
                    openIntent(active);
                    collapse();
                    return;
                case KEY_CALL:
                    startSafely(mRoot.getContext(), new Intent(Intent.ACTION_DIAL));
                    collapse();
                    return;
                case KEY_STOPWATCH:
                    toggleStopwatch();
                    return;
                case KEY_TIMER_DONE:
                    mTransientUntil.put(KEY_TIMER_DONE, 0L);
                    refresh();
                    return;
                default:
                    break;
            }
        }
        scheduleAutoCollapse();
    }

    /** True while private mode hides notification and media text. */
    private boolean isMasked() {
        return prefs().get(LauncherPrefs.ISLAND_PRIVATE)
                && System.currentTimeMillis() >= mRevealUntil;
    }

    /** Hides the sender, text and app icon of a notification in private mode. */
    private static Item maskedNotification(Context context, Item item) {
        return new Item(item.key, item.priority,
                context.getString(R.string.island_private_notification),
                context.getString(R.string.island_private_hidden),
                item.dismissible, null, item.intent);
    }

    /** Asks for fingerprint or device credential, then reveals hidden text for a short time. */
    private void requestReveal() {
        if (!mRunning || mRevealSignal != null) {
            return;
        }
        final Context context = mRoot.getContext();
        mRevealSignal = new android.os.CancellationSignal();
        BiometricPrompt prompt = new BiometricPrompt.Builder(context)
                .setTitle(context.getString(R.string.island_private_reveal_title))
                .setSubtitle(context.getString(R.string.island_private_reveal_subtitle))
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG
                        | BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                .build();
        prompt.authenticate(mRevealSignal, context.getMainExecutor(),
                new BiometricPrompt.AuthenticationCallback() {
                    @Override
                    public void onAuthenticationSucceeded(
                            BiometricPrompt.AuthenticationResult result) {
                        mRevealSignal = null;
                        if (!mRunning) {
                            return;
                        }
                        mRevealUntil = System.currentTimeMillis() + REVEAL_MS;
                        mHandler.removeCallbacks(mRehide);
                        mHandler.postDelayed(mRehide, REVEAL_MS + 50L);
                        refresh();
                    }

                    @Override
                    public void onAuthenticationError(int errorCode, CharSequence errString) {
                        mRevealSignal = null;
                    }
                });
    }

    /** Re-hides private text and drops any pending authentication prompt. */
    private void cancelReveal() {
        mRevealUntil = 0L;
        mHandler.removeCallbacks(mRehide);
        if (mRevealSignal != null) {
            mRevealSignal.cancel();
            mRevealSignal = null;
        }
    }

    /** Finds the camera cutout that sits at the top of the screen, or null when there is none. */
    private Rect findTopCutout() {
        WindowInsets insets = mRoot.getRootWindowInsets();
        if (insets == null) {
            return null;
        }
        DisplayCutout cutout = insets.getDisplayCutout();
        if (cutout == null) {
            return null;
        }
        Rect best = null;
        for (Rect r : cutout.getBoundingRects()) {
            if (r.isEmpty() || r.centerY() > mRoot.getRootView().getHeight() / 3) {
                continue;
            }
            if (best == null || r.centerY() < best.centerY()) {
                best = r;
            }
        }
        return best;
    }

    private static int parseOffsetDp(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * Centers the island on the camera cutout (when one is found and fit is enabled), sizes the
     * idle pill to cover it, and applies the user's horizontal and vertical fine-tune offsets.
     */
    private void applyCutoutFit() {
        ViewGroup.LayoutParams lp = mRoot.getLayoutParams();
        if (!(lp instanceof ViewGroup.MarginLayoutParams) || !(mRoot.getParent() instanceof View)) {
            return;
        }
        ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) lp;
        LauncherPrefs p = prefs();
        float offX = parseOffsetDp(p.get(LauncherPrefs.ISLAND_OFFSET_X)) * mDensity;
        float offY = parseOffsetDp(p.get(LauncherPrefs.ISLAND_OFFSET_Y)) * mDensity;
        Rect cutout = p.get(LauncherPrefs.ISLAND_CUTOUT_FIT) ? findTopCutout() : null;
        android.content.res.Resources res = mRoot.getResources();

        if (cutout == null) {
            int minW = res.getDimensionPixelSize(R.dimen.dynamic_island_min_width);
            int minH = res.getDimensionPixelSize(R.dimen.dynamic_island_min_height);
            if (mRoot.getMinimumWidth() != minW) {
                mRoot.setMinimumWidth(minW);
            }
            if (mRoot.getMinimumHeight() != minH) {
                mRoot.setMinimumHeight(minH);
            }
            if (mRoot.getTranslationX() != offX) {
                mRoot.setTranslationX(offX);
            }
            int top = mPresetTopPx + Math.round(offY);
            if (margins.topMargin != top) {
                margins.topMargin = top;
                mRoot.setLayoutParams(margins);
            }
            return;
        }

        // The idle pill is at least as tall and wide as the hole, so it covers it.
        int minH = Math.max(cutout.height() + Math.round(8 * mDensity),
                res.getDimensionPixelSize(R.dimen.dynamic_island_min_height));
        int minW = Math.max(cutout.width() + Math.round(24 * mDensity),
                res.getDimensionPixelSize(R.dimen.dynamic_island_min_width));
        if (mRoot.getMinimumHeight() != minH) {
            mRoot.setMinimumHeight(minH);
        }
        if (mRoot.getMinimumWidth() != minW) {
            mRoot.setMinimumWidth(minW);
        }

        // Layout position without the current translation, in window coordinates.
        int[] parentLoc = new int[2];
        ((View) mRoot.getParent()).getLocationInWindow(parentLoc);
        float baseLeft = parentLoc[0] + mRoot.getLeft();
        float baseTop = parentLoc[1] + mRoot.getTop();

        float desiredLeft = cutout.centerX() - mRoot.getWidth() / 2f;
        // Anchor to the compact height so expanding grows the pill downward instead of shifting it.
        if (mMode == Mode.COMPACT && mRoot.getHeight() > 0) {
            mCompactHeightPx = mRoot.getHeight();
        }
        float anchorH = mCompactHeightPx > 0 ? mCompactHeightPx : mRoot.getHeight();
        float desiredTop = cutout.centerY() - anchorH / 2f + offY;

        float tx = desiredLeft - baseLeft + offX;
        if (Math.abs(mRoot.getTranslationX() - tx) > 0.5f) {
            mRoot.setTranslationX(tx);
        }
        int newTop = margins.topMargin + Math.round(desiredTop - baseTop);
        if (newTop != margins.topMargin) {
            margins.topMargin = newTop;
            mRoot.setLayoutParams(margins);
        }
    }

    private void openNotification(Item item) {
        openIntent(item);
        mTransientUntil.put(KEY_NOTIFICATION, 0L);
        collapse();
    }

    private static void openIntent(Item item) {
        if (item.intent != null) {
            try {
                item.intent.send();
            } catch (PendingIntent.CanceledException e) {
                Log.w("DynamicIsland", "Notification intent was cancelled", e);
            }
        }
    }

    private void requestPhonePermission() {
        Context context = mRoot.getContext();
        if (context instanceof Activity) {
            ((Activity) context).requestPermissions(new String[] {
                    Manifest.permission.READ_PHONE_STATE,
                    Manifest.permission.ANSWER_PHONE_CALLS}, REQUEST_PHONE_STATE);
        }
    }

    private Item activeItem() {
        return mActiveIndex < mLastItems.size() ? mLastItems.get(mActiveIndex) : null;
    }

    private void onIslandLongPress() {
        if (!mRunning) {
            return;
        }
        setMode(mMode == Mode.CONTROLS ? Mode.EXPANDED : Mode.CONTROLS);
    }

    private boolean onIslandFling(float vx, float vy) {
        if (!mRunning || mMode == Mode.COMPACT) {
            return false;
        }
        float ax = Math.abs(vx);
        float ay = Math.abs(vy);
        scheduleAutoCollapse();
        if (ax > ay && ax > mMinFlingVelocity && mLastItems.size() > 1) {
            int dir = vx < 0 ? 1 : -1;
            int n = mLastItems.size();
            mActiveIndex = ((mActiveIndex + dir) % n + n) % n;
            animateContentSwap(-dir * 24f * mDensity, 0f);
            return true;
        }
        if (ay > ax && vy < -mMinFlingVelocity) {
            dismissActive();
            return true;
        }
        return false;
    }

    private void setMode(Mode mode) {
        if (mode == mMode) {
            return;
        }
        boolean leavingCompact = mMode == Mode.COMPACT;
        mMode = mode;
        if (mode == Mode.COMPACT) {
            mHandler.removeCallbacks(mAutoCollapse);
            removeScrim();
            animateCorners(mCompactRadius);
        } else {
            if (mScrim == null) {
                addScrim();
            }
            if (leavingCompact) {
                animateCorners(mExpandedRadius);
                scheduleAutoCollapse();
            }
            if (prefs().get(LauncherPrefs.ISLAND_VIBRATE)) {
                mRoot.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
            }
        }
        refresh();
    }

    private void collapse() {
        setMode(Mode.COMPACT);
    }

    private void scheduleAutoCollapse() {
        mHandler.removeCallbacks(mAutoCollapse);
        if (mMode == Mode.COMPACT) {
            return;
        }
        int seconds = parseSeconds(prefs().get(LauncherPrefs.ISLAND_AUTO_COLLAPSE));
        if (seconds > 0) {
            mHandler.postDelayed(mAutoCollapse, seconds * 1000L);
        }
    }

    private void dismissActive() {
        if (mActiveIndex >= mLastItems.size()) {
            return;
        }
        Item active = mLastItems.get(mActiveIndex);
        if (!active.dismissible) {
            return;
        }
        mTransientUntil.put(active.key, 0L);
        if (prefs().get(LauncherPrefs.ISLAND_VIBRATE)) {
            mRoot.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
        }
        animateContentSwap(0f, -24f * mDensity);
    }

    /** Fades the detail line out, changes the content, then fades it back in from the side. */
    private void animateContentSwap(float dx, float dy) {
        mDetail.animate().cancel();
        mDetail.animate()
                .alpha(0f)
                .translationX(dx)
                .translationY(dy)
                .setDuration(duration(120L))
                .setInterpolator(EASE)
                .withEndAction(() -> {
                    refresh();
                    mDetail.setTranslationX(-dx);
                    mDetail.setTranslationY(-dy);
                    mDetail.animate()
                            .alpha(1f)
                            .translationX(0f)
                            .translationY(0f)
                            .setDuration(duration(220L))
                            .setInterpolator(EASE)
                            .start();
                })
                .start();
    }

    // ---- Animation ----------------------------------------------------------------------

    private void animateCorners(float target) {
        if (mRadiusAnim != null) {
            mRadiusAnim.cancel();
        }
        mRadiusAnim = ValueAnimator.ofFloat(mCurrentRadius, target);
        mRadiusAnim.setDuration(duration(BASE_TRANSITION_MS));
        mRadiusAnim.setInterpolator(EASE);
        mRadiusAnim.addUpdateListener(a -> applyCorners((float) a.getAnimatedValue()));
        // Rasterize the island once per transition instead of on every frame.
        mRadiusAnim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationStart(android.animation.Animator animation) {
                mRoot.setLayerType(View.LAYER_TYPE_HARDWARE, null);
            }

            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                mRoot.setLayerType(View.LAYER_TYPE_NONE, null);
            }
        });
        mRadiusAnim.start();
    }

    private void applyCorners(float radius) {
        mCurrentRadius = radius;
        mBackground.setCornerRadius(radius);
    }

    private void applySpeed() {
        long d = duration(BASE_TRANSITION_MS);
        mLayoutTransition.setDuration(LayoutTransition.CHANGING, d);
        mLayoutTransition.setDuration(LayoutTransition.APPEARING, d);
        mLayoutTransition.setDuration(LayoutTransition.DISAPPEARING, d);
        mLayoutTransition.setInterpolator(LayoutTransition.CHANGING, EASE);
        mLayoutTransition.setInterpolator(LayoutTransition.APPEARING, EASE);
        mLayoutTransition.setInterpolator(LayoutTransition.DISAPPEARING, EASE);
    }

    private long duration(long base) {
        switch (prefs().get(LauncherPrefs.ISLAND_ANIMATION_SPEED)) {
            case "slow":
                return Math.round(base * 1.6f);
            case "fast":
                return Math.round(base * 0.6f);
            default:
                return base;
        }
    }

    private void addScrim() {
        ViewGroup parent = (ViewGroup) mRoot.getParent();
        if (parent == null) {
            return;
        }
        mScrim = new View(mRoot.getContext());
        mScrim.setOnClickListener(v -> collapse());
        // Insert below the island so the island stays on top while the scrim catches outside taps.
        parent.addView(mScrim, parent.indexOfChild(mRoot),
                new ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT));
    }

    private void removeScrim() {
        if (mScrim != null) {
            if (mScrim.getParent() instanceof ViewGroup) {
                ((ViewGroup) mScrim.getParent()).removeView(mScrim);
            }
            mScrim = null;
        }
    }

    // ---- Content ------------------------------------------------------------------------

    private void scheduleNextMinute() {
        long delay = 60_000L - (System.currentTimeMillis() % 60_000L) + 50L;
        mHandler.postDelayed(mMinuteTick, delay);
    }

    private void bindMediaRow() {
        if (isMasked()) {
            mMediaTitle.setText(mRoot.getContext().getString(R.string.island_private_media));
            mArt.setImageBitmap(null);
        } else {
            mMediaTitle.setText(mMedia.title());
            mArt.setImageBitmap(mMedia.art());
        }
        mBtnPlay.setImageResource(mMedia.isPlaying()
                ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play);
        mProgress.setProgress(mMedia.progressPerMille());
    }

    private void refresh() {
        if (!mRunning) {
            return;
        }
        applySpeed();
        syncCallRegistration();
        updateFastCharging();
        finishTimerIfDue();
        scheduleFastTick();
        Context context = mRoot.getContext();
        Locale locale = Locale.getDefault();
        boolean is24 = DateFormat.is24HourFormat(context);
        Date now = new Date();

        List<Item> items = buildActivities(context, is24, locale, now);
        mLastItems = items;
        if (mActiveIndex >= items.size()) {
            mActiveIndex = 0;
        }
        Item active = items.isEmpty() ? null : items.get(mActiveIndex);

        String time = new SimpleDateFormat(is24 ? "HH:mm" : "h:mm", locale).format(now);
        if (mMode == Mode.COMPACT && active != null) {
            mTime.setText(active.compact);
        } else {
            mTime.setText(time);
        }

        if (active != null) {
            mDetail.setText(active.expanded);
        } else {
            mDetail.setText(new SimpleDateFormat("EEE, d MMM", locale).format(now)
                    + " · " + nextAlarmText(context, is24, locale));
        }
        mExtra.setText(batteryText(context));

        boolean expanded = mMode != Mode.COMPACT;
        boolean mediaShown = expanded && active != null && KEY_MEDIA.equals(active.key);
        mMediaRow.setVisibility(mediaShown ? View.VISIBLE : View.GONE);
        if (mediaShown) {
            bindMediaRow();
        }
        Drawable icon = active == null || !expanded || mediaShown ? null : active.icon;
        mIcon.setImageDrawable(icon);
        mIcon.setVisibility(icon == null ? View.GONE : View.VISIBLE);
        mDetailRow.setVisibility(expanded && !mediaShown ? View.VISIBLE : View.GONE);
        mExtra.setVisibility(expanded && mExtra.getText().length() > 0
                ? View.VISIBLE : View.GONE);
        mControls.setVisibility(mMode == Mode.CONTROLS ? View.VISIBLE : View.GONE);
        boolean inCall = prefs().get(LauncherPrefs.ISLAND_CALLS)
                && (mCallState == TelephonyManager.CALL_STATE_RINGING
                || mCallState == TelephonyManager.CALL_STATE_OFFHOOK);
        mCallControls.setVisibility(expanded && inCall ? View.VISIBLE : View.GONE);
        mBtnAnswer.setVisibility(mCallState == TelephonyManager.CALL_STATE_RINGING
                ? View.VISIBLE : View.GONE);
        mBtnEndCall.setVisibility(mCallState == TelephonyManager.CALL_STATE_OFFHOOK
                ? View.VISIBLE : View.GONE);
    }

    /** Builds the activities to show, highest priority first, from the enabled sources. */
    private List<Item> buildActivities(Context context, boolean is24, Locale locale, Date now) {
        List<Item> out = new ArrayList<>();
        long nowMs = now.getTime();
        LauncherPrefs prefs = prefs();

        if (prefs.get(LauncherPrefs.ISLAND_CLIPBOARD)
                && isTransientActive(KEY_CLIPBOARD, nowMs)) {
            out.add(new Item(KEY_CLIPBOARD, 3,
                    context.getString(R.string.island_activity_clipboard_short),
                    context.getString(R.string.island_activity_clipboard), true));
        }
        if (prefs.get(LauncherPrefs.ISLAND_CHARGING)) {
            if (isTransientActive(KEY_FULL_CHARGE, nowMs)) {
                out.add(new Item(KEY_FULL_CHARGE, 3,
                        context.getString(R.string.island_activity_full_short),
                        context.getString(R.string.island_activity_full), true));
            } else if (mCharging && !mFull && mBatteryPercent >= 0) {
                String pct = context.getString(R.string.island_activity_charging,
                        mBatteryPercent);
                String expanded = mFastCharging
                        ? context.getString(R.string.island_fast_charging, mBatteryPercent)
                        : pct;
                out.add(new Item(KEY_CHARGING, 2, pct, expanded, false));
            }
        }
        if (mLatestNotification != null && isTransientActive(KEY_NOTIFICATION, nowMs)) {
            out.add(isMasked() ? maskedNotification(context, mLatestNotification)
                    : mLatestNotification);
        }
        if (prefs.get(LauncherPrefs.ISLAND_CALLS)) {
            if (mCallState == TelephonyManager.CALL_STATE_RINGING) {
                String ringing = context.getString(R.string.island_call_ringing);
                out.add(new Item(KEY_CALL, 4, ringing, ringing, false));
            } else if (mCallState == TelephonyManager.CALL_STATE_OFFHOOK) {
                String duration = formatDuration(nowMs - mCallStartedAt);
                out.add(new Item(KEY_CALL, 4, duration,
                        context.getString(R.string.island_call_ongoing, duration), false));
            }
            if (!hasPhonePermission(context) || !hasAnswerPermission(context)) {
                out.add(new Item(KEY_CALL_HINT, 0,
                        context.getString(R.string.island_call_hint_short),
                        context.getString(R.string.island_call_hint), false));
            }
        }
        if (mScreenRecordItem != null && prefs.get(LauncherPrefs.ISLAND_SCREEN_RECORD)) {
            out.add(mScreenRecordItem);
        }
        if (mNavigationItem != null && prefs.get(LauncherPrefs.ISLAND_NAVIGATION)) {
            out.add(mNavigationItem);
        }
        if (mBluetoothItem != null && isTransientActive(KEY_BLUETOOTH, nowMs)) {
            out.add(mBluetoothItem);
        }
        if (mTimerEndsAt > 0L) {
            long left = mTimerEndsAt - SystemClock.elapsedRealtime();
            String remaining = formatDuration(left);
            out.add(new Item(KEY_TIMER, 3, remaining,
                    context.getString(R.string.island_timer_left, remaining), false));
        }
        if (isTransientActive(KEY_TIMER_DONE, nowMs)) {
            String done = context.getString(R.string.island_timer_done);
            out.add(new Item(KEY_TIMER_DONE, 3, done, done, true));
        }
        if (mStopwatchRunning || mStopwatchAccum > 0L) {
            String elapsed = formatDuration(stopwatchElapsed());
            String text = mStopwatchRunning
                    ? context.getString(R.string.island_stopwatch_running, elapsed)
                    : context.getString(R.string.island_stopwatch_paused, elapsed);
            out.add(new Item(KEY_STOPWATCH, 2, elapsed, text, false));
        }
        if (prefs.get(LauncherPrefs.ISLAND_MEDIA)) {
            if (mMedia.isActive()) {
                String artist = mMedia.artist();
                if (isMasked()) {
                    String hidden = context.getString(R.string.island_private_media);
                    out.add(new Item(KEY_MEDIA, 2, hidden, hidden, false));
                } else {
                    out.add(new Item(KEY_MEDIA, 2, mMedia.title(),
                            artist == null || artist.isEmpty() ? mMedia.title() : artist, false));
                }
            } else if (mMedia.accessDenied()) {
                out.add(new Item(KEY_MEDIA_HINT, 0,
                        context.getString(R.string.island_media_hint_short),
                        context.getString(R.string.island_media_hint), false));
            }
        }
        if (prefs.get(LauncherPrefs.ISLAND_ALARM)) {
            long alarm = nextAlarmTriggerMs();
            if (alarm > 0) {
                String time = new SimpleDateFormat(is24 ? "EEE HH:mm" : "EEE h:mm a", locale)
                        .format(new Date(alarm));
                out.add(new Item(KEY_ALARM, 1,
                        context.getString(R.string.island_activity_alarm_short, time),
                        context.getString(R.string.dynamic_island_next_alarm, time), false));
            }
        }
        Collections.sort(out, (a, b) -> b.priority - a.priority);
        return out;
    }

    private boolean isTransientActive(String key, long nowMs) {
        Long until = mTransientUntil.get(key);
        return until != null && until > nowMs;
    }

    private long nextAlarmTriggerMs() {
        try {
            AlarmManager am = mRoot.getContext().getSystemService(AlarmManager.class);
            AlarmManager.AlarmClockInfo next = am == null ? null : am.getNextAlarmClock();
            return next == null ? -1L : next.getTriggerTime();
        } catch (SecurityException e) {
            return -1L;
        }
    }

    private String nextAlarmText(Context context, boolean is24, Locale locale) {
        long trigger = nextAlarmTriggerMs();
        if (trigger <= 0) {
            return context.getString(R.string.dynamic_island_no_alarm);
        }
        String pattern = is24 ? "EEE HH:mm" : "EEE h:mm a";
        return context.getString(R.string.dynamic_island_next_alarm,
                new SimpleDateFormat(pattern, locale).format(new Date(trigger)));
    }

    private String batteryText(Context context) {
        if (mBatteryPercent < 0) {
            return "";
        }
        return context.getString(mCharging ? R.string.dynamic_island_battery_charging
                : R.string.dynamic_island_battery_on, mBatteryPercent);
    }

    // ---- Event sources ------------------------------------------------------------------

    private void onNotificationPosted(StatusBarNotification sbn) {
        if (!mRunning) {
            return;
        }
        Context context = mRoot.getContext();
        if (sbn.getPackageName().equals(context.getPackageName())) {
            return;
        }
        Notification n = sbn.getNotification();
        Bundle extras = n.extras;
        CharSequence title = extras == null ? null : extras.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence text = extras == null ? null : extras.getCharSequence(Notification.EXTRA_TEXT);
        boolean ongoing = (n.flags & Notification.FLAG_ONGOING_EVENT) != 0;

        if (ongoing && NAVIGATION_PACKAGES.contains(sbn.getPackageName())) {
            mNavigationKey = sbn.getKey();
            String headline = TextUtils.isEmpty(title)
                    ? context.getString(R.string.island_navigation_short) : title.toString();
            String detail = TextUtils.isEmpty(text) ? headline : text.toString();
            mNavigationItem = new Item(KEY_NAVIGATION, 3, headline, detail, false,
                    null, n.contentIntent);
            refresh();
            return;
        }
        if (ongoing && "com.android.systemui".equals(sbn.getPackageName())
                && isScreenRecording(title, text)) {
            mScreenRecordKey = sbn.getKey();
            String recording = context.getString(R.string.island_screen_record);
            mScreenRecordItem = new Item(KEY_SCREEN_RECORD, 4,
                    context.getString(R.string.island_screen_record_short), recording, false);
            refresh();
            return;
        }

        if (!prefs().get(LauncherPrefs.ISLAND_NOTIFICATIONS)) {
            return;
        }
        if ((n.flags & (Notification.FLAG_ONGOING_EVENT | Notification.FLAG_GROUP_SUMMARY)) != 0) {
            return;
        }
        if (TextUtils.isEmpty(title) && TextUtils.isEmpty(text)) {
            return;
        }
        String label = appLabel(context, sbn.getPackageName());
        String headline = TextUtils.isEmpty(title) ? label : title.toString();
        String body = TextUtils.isEmpty(text) ? "" : text.toString();
        Drawable icon = null;
        if (n.getSmallIcon() != null) {
            try {
                icon = n.getSmallIcon().loadDrawable(context);
            } catch (RuntimeException e) {
                icon = null;
            }
        }
        mLatestNotification = new Item(KEY_NOTIFICATION, 3, headline,
                body.isEmpty() ? label : label + " · " + body, true, icon, n.contentIntent);
        mTransientUntil.put(KEY_NOTIFICATION, System.currentTimeMillis() + NOTIFICATION_SHOW_MS);
        mHandler.removeCallbacks(mRefreshTransient);
        mHandler.postDelayed(mRefreshTransient, NOTIFICATION_SHOW_MS + 50L);
        pulseGlow();
        refresh();
    }

    /** Plays the spring-wave glow around the island when a notification arrives. */
    private void pulseGlow() {
        if (!mRunning || !prefs().get(LauncherPrefs.ISLAND_GLOW)) {
            return;
        }
        if (mGlow == null) {
            mGlow = new IslandGlowDrawable(mDensity);
        }
        mGlow.setBounds(0, 0, mRoot.getWidth(), mRoot.getHeight());
        mRoot.getOverlay().add(mGlow);
        if (mGlowAnim != null) {
            mGlowAnim.cancel();
        }
        final IslandGlowDrawable glow = mGlow;
        mGlowAnim = ValueAnimator.ofFloat(0f, 1f);
        mGlowAnim.setDuration(duration(GLOW_DURATION_MS));
        mGlowAnim.setInterpolator(new LinearInterpolator());
        mGlowAnim.addUpdateListener(a -> glow.setProgress((float) a.getAnimatedValue()));
        mGlowAnim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                mRoot.getOverlay().remove(glow);
            }

            @Override
            public void onAnimationCancel(android.animation.Animator animation) {
                mRoot.getOverlay().remove(glow);
            }
        });
        mGlowAnim.start();
    }

    private void cancelGlow() {
        if (mGlowAnim != null) {
            mGlowAnim.cancel();
            mGlowAnim = null;
        }
        if (mGlow != null) {
            mRoot.getOverlay().remove(mGlow);
        }
    }

    private void onNotificationRemoved(StatusBarNotification sbn) {
        String key = sbn.getKey();
        if (key != null && key.equals(mNavigationKey)) {
            mNavigationItem = null;
            mNavigationKey = null;
            refresh();
        } else if (key != null && key.equals(mScreenRecordKey)) {
            mScreenRecordItem = null;
            mScreenRecordKey = null;
            refresh();
        }
    }

    /** The system's screen recording indicator, matched on its text. */
    private static boolean isScreenRecording(CharSequence title, CharSequence text) {
        String combined = (TextUtils.isEmpty(title) ? "" : title + " ")
                + (TextUtils.isEmpty(text) ? "" : text.toString());
        return combined.toLowerCase(Locale.ROOT).contains("screen record");
    }

    /** Fast charging is inferred from the charge current, which is public on all devices. */
    private void updateFastCharging() {
        BatteryManager bm = mRoot.getContext().getSystemService(BatteryManager.class);
        if (bm == null || !mCharging) {
            mFastCharging = false;
            return;
        }
        long microamps = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
        mFastCharging = Math.abs(microamps) >= FAST_CHARGE_MICROAMPS;
    }

    private static String appLabel(Context context, String pkg) {
        PackageManager pm = context.getPackageManager();
        try {
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    private static String formatDuration(long millis) {
        long totalSeconds = Math.max(0L, millis / 1000L);
        return String.format(Locale.getDefault(), "%d:%02d",
                totalSeconds / 60L, totalSeconds % 60L);
    }

    private static boolean hasAnswerPermission(Context context) {
        return context.checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** Answers the ringing call. Needs ANSWER_PHONE_CALLS, which the user grants. */
    @SuppressWarnings("deprecation")
    private void answerCall() {
        Context context = mRoot.getContext();
        if (!hasAnswerPermission(context)) {
            requestPhonePermission();
            return;
        }
        TelecomManager tm = context.getSystemService(TelecomManager.class);
        if (tm == null) {
            return;
        }
        try {
            tm.acceptRingingCall();
        } catch (SecurityException e) {
            Log.w("DynamicIsland", "Answering was refused", e);
            requestPhonePermission();
        }
    }

    /** Ends the active call. Needs ANSWER_PHONE_CALLS, which the user grants. */
    @SuppressWarnings("deprecation")
    private void endCall() {
        Context context = mRoot.getContext();
        if (!hasAnswerPermission(context)) {
            requestPhonePermission();
            return;
        }
        TelecomManager tm = context.getSystemService(TelecomManager.class);
        if (tm == null) {
            return;
        }
        try {
            tm.endCall();
        } catch (SecurityException e) {
            Log.w("DynamicIsland", "Ending the call was refused", e);
            requestPhonePermission();
        }
    }

    private static boolean hasPhonePermission(Context context) {
        return context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** Registers for call state once the user has granted phone access. */
    private void syncCallRegistration() {
        Context context = mRoot.getContext();
        boolean wanted = prefs().get(LauncherPrefs.ISLAND_CALLS) && mRunning
                && hasPhonePermission(context);
        if (wanted && !mCallRegistered) {
            TelephonyManager tm = context.getSystemService(TelephonyManager.class);
            if (tm != null) {
                try {
                    tm.registerTelephonyCallback(context.getMainExecutor(), mCallCallback);
                    mCallRegistered = true;
                } catch (SecurityException e) {
                    Log.w("DynamicIsland", "Call state unavailable", e);
                }
            }
        } else if (!wanted && mCallRegistered) {
            unregisterCall();
        }
    }

    private void unregisterCall() {
        if (mCallRegistered) {
            TelephonyManager tm = mRoot.getContext().getSystemService(TelephonyManager.class);
            if (tm != null) {
                tm.unregisterTelephonyCallback(mCallCallback);
            }
            mCallRegistered = false;
        }
        mCallState = TelephonyManager.CALL_STATE_IDLE;
    }

    private final Runnable mCallTick = new Runnable() {
        @Override
        public void run() {
            refresh();
            if (mRunning && mCallState == TelephonyManager.CALL_STATE_OFFHOOK) {
                mHandler.postDelayed(this, 1000L);
            }
        }
    };

    /** Receives call state changes; needs READ_PHONE_STATE. */
    private final class CallListener extends TelephonyCallback
            implements TelephonyCallback.CallStateListener {
        @Override
        public void onCallStateChanged(int state) {
            if (state == TelephonyManager.CALL_STATE_OFFHOOK
                    && mCallState != TelephonyManager.CALL_STATE_OFFHOOK) {
                mCallStartedAt = System.currentTimeMillis();
            }
            if (state == TelephonyManager.CALL_STATE_RINGING) {
                mCallStartedAt = System.currentTimeMillis();
            }
            mCallState = state;
            mHandler.removeCallbacks(mCallTick);
            if (state == TelephonyManager.CALL_STATE_OFFHOOK) {
                mHandler.post(mCallTick);
            } else {
                refresh();
            }
        }
    }

    // ---- Stopwatch and timer ----------------------------------------------------------

    private long stopwatchElapsed() {
        long running = mStopwatchRunning ? SystemClock.elapsedRealtime() - mStopwatchStart : 0L;
        return mStopwatchAccum + running;
    }

    private void toggleStopwatch() {
        if (mStopwatchRunning) {
            mStopwatchAccum = stopwatchElapsed();
            mStopwatchRunning = false;
        } else {
            mStopwatchStart = SystemClock.elapsedRealtime();
            mStopwatchRunning = true;
        }
        refresh();
    }

    private void toggleTimer() {
        if (mTimerEndsAt > 0L) {
            mTimerEndsAt = 0L;
        } else {
            int minutes = parseSeconds(prefs().get(LauncherPrefs.ISLAND_TIMER_MINUTES));
            mTimerEndsAt = SystemClock.elapsedRealtime() + Math.max(1, minutes) * 60_000L;
        }
        refresh();
    }

    /** Ends the timer when its time has passed, and shows the done alert once. */
    private void finishTimerIfDue() {
        if (mTimerEndsAt > 0L && SystemClock.elapsedRealtime() >= mTimerEndsAt) {
            mTimerEndsAt = 0L;
            mTransientUntil.put(KEY_TIMER_DONE, System.currentTimeMillis() + TIMER_DONE_SHOW_MS);
            mHandler.postDelayed(mRefreshTransient, TIMER_DONE_SHOW_MS + 50L);
            if (prefs().get(LauncherPrefs.ISLAND_VIBRATE)) {
                mRoot.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            }
        }
    }

    /** Redraws once a second while a stopwatch or timer is running. */
    private void scheduleFastTick() {
        if (mRunning && (mStopwatchRunning || mTimerEndsAt > 0L)) {
            mHandler.removeCallbacks(mTimerTick);
            mHandler.postDelayed(mTimerTick, 1000L);
        }
    }

    private final Runnable mTimerTick = new Runnable() {
        @Override
        public void run() {
            finishTimerIfDue();
            refresh();
            scheduleFastTick();
        }
    };

    // ---- Bluetooth -------------------------------------------------------------------

    private final BroadcastReceiver mBluetoothReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!prefs().get(LauncherPrefs.ISLAND_BLUETOOTH)) {
                return;
            }
            BluetoothDevice device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
            if (device == null) {
                return;
            }
            String action = intent.getAction();
            if (ACTION_BT_BATTERY.equals(action)) {
                int level = intent.getIntExtra(EXTRA_BT_BATTERY, -1);
                if (level >= 0) {
                    mEarbudBattery = level;
                    showBluetooth(context, true, device);
                }
                return;
            }
            boolean connected = BluetoothDevice.ACTION_ACL_CONNECTED.equals(action);
            mEarbudBattery = -1;
            showBluetooth(context, connected, device);
            if (connected && isAudioDevice(device)) {
                readGattBattery(context, device);
            } else if (!connected) {
                closeGatt();
            }
        }
    };

    private void showBluetooth(Context context, boolean connected, BluetoothDevice device) {
        mLastBtDevice = device;
        String name = bluetoothName(context, device);
        String kind = isAudioDevice(device)
                ? context.getString(R.string.island_bt_earbuds)
                : context.getString(R.string.island_bt_device);
        String label = name != null ? name : kind;
        String shortText = context.getString(connected
                ? R.string.island_bt_connected_short : R.string.island_bt_disconnected_short);
        String expanded;
        if (connected && mEarbudBattery >= 0) {
            expanded = context.getString(R.string.island_bt_connected_battery,
                    label, mEarbudBattery);
        } else {
            expanded = context.getString(connected
                    ? R.string.island_bt_connected : R.string.island_bt_disconnected, label);
        }
        mBluetoothItem = new Item(KEY_BLUETOOTH, 3, shortText, expanded, true);
        mTransientUntil.put(KEY_BLUETOOTH, System.currentTimeMillis() + BLUETOOTH_SHOW_MS);
        mHandler.removeCallbacks(mRefreshTransient);
        mHandler.postDelayed(mRefreshTransient, BLUETOOTH_SHOW_MS + 50L);
        refresh();
    }

    private final Runnable mGattTimeout = this::closeGatt;

    /**
     * Reads the standard GATT Battery Level characteristic. This works for BLE audio devices
     * that expose the Battery Service; classic-only earbuds don't, and simply show no level.
     */
    @SuppressWarnings("deprecation")
    private void readGattBattery(Context context, BluetoothDevice device) {
        closeGatt();
        mHandler.postDelayed(mGattTimeout, GATT_TIMEOUT_MS);
        mGatt = device.connectGatt(context, false, new BluetoothGattCallback() {
            @Override
            public void onConnectionStateChange(BluetoothGatt gatt, int status, int newState) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    gatt.discoverServices();
                } else {
                    gatt.close();
                    if (mGatt == gatt) {
                        mGatt = null;
                    }
                }
            }

            @Override
            public void onServicesDiscovered(BluetoothGatt gatt, int status) {
                BluetoothGattService service = status == BluetoothGatt.GATT_SUCCESS
                        ? gatt.getService(BATTERY_SERVICE) : null;
                BluetoothGattCharacteristic level = service == null ? null
                        : service.getCharacteristic(BATTERY_LEVEL);
                if (level == null) {
                    finishGatt(gatt, -1);
                } else {
                    gatt.readCharacteristic(level);
                }
            }

            @Override
            public void onCharacteristicRead(BluetoothGatt gatt,
                    BluetoothGattCharacteristic characteristic, int status) {
                byte[] value = characteristic.getValue();
                int level = status == BluetoothGatt.GATT_SUCCESS && value != null
                        && value.length > 0 ? value[0] & 0xFF : -1;
                finishGatt(gatt, level);
            }
        }, BluetoothDevice.TRANSPORT_LE);
    }

    private void finishGatt(BluetoothGatt gatt, int level) {
        mHandler.removeCallbacks(mGattTimeout);
        gatt.disconnect();
        if (level >= 0 && mLastBtDevice != null) {
            mEarbudBattery = level;
            showBluetooth(mRoot.getContext(), true, mLastBtDevice);
        }
    }

    private void closeGatt() {
        mHandler.removeCallbacks(mGattTimeout);
        if (mGatt != null) {
            mGatt.disconnect();
            mGatt.close();
            mGatt = null;
        }
    }

    private void registerBluetooth() {
        if (mBluetoothRegistered || !prefs().get(LauncherPrefs.ISLAND_BLUETOOTH)) {
            return;
        }
        IntentFilter filter = new IntentFilter();
        filter.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        filter.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        filter.addAction(ACTION_BT_BATTERY);
        mRoot.getContext().registerReceiver(mBluetoothReceiver, filter);
        mBluetoothRegistered = true;
    }

    private void unregisterBluetooth() {
        closeGatt();
        if (mBluetoothRegistered) {
            try {
                mRoot.getContext().unregisterReceiver(mBluetoothReceiver);
            } catch (IllegalArgumentException e) {
                // Already unregistered.
            }
            mBluetoothRegistered = false;
        }
    }

    /** Device name needs BLUETOOTH_CONNECT on Android 12+; null when it is not granted. */
    private static String bluetoothName(Context context, BluetoothDevice device) {
        try {
            return device.getName();
        } catch (SecurityException e) {
            return null;
        }
    }

    private static boolean isAudioDevice(BluetoothDevice device) {
        BluetoothClass bc = device.getBluetoothClass();
        return bc != null
                && bc.getMajorDeviceClass() == BluetoothClass.Device.Major.AUDIO_VIDEO;
    }

    // ---- Style and press feedback ---------------------------------------------------

    /** Applies the size, position, corner and appearance settings to the island. */
    private void applyStyle() {
        LauncherPrefs p = prefs();
        switch (p.get(LauncherPrefs.ISLAND_SIZE)) {
            case "small":
                mBaseScale = 0.85f;
                break;
            case "large":
                mBaseScale = 1.15f;
                break;
            default:
                mBaseScale = 1f;
                break;
        }
        mRoot.animate().cancel();
        mRoot.setScaleX(mBaseScale);
        mRoot.setScaleY(mBaseScale);

        float topDp;
        switch (p.get(LauncherPrefs.ISLAND_POSITION)) {
            case "low":
                topDp = 24f;
                break;
            case "high":
                topDp = 48f;
                break;
            default:
                topDp = 36f;
                break;
        }
        ViewGroup.LayoutParams lp = mRoot.getLayoutParams();
        if (lp instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) lp;
            int top = Math.round(topDp * mDensity);
            mPresetTopPx = top;
            if (margins.topMargin != top) {
                margins.topMargin = top;
                mRoot.setLayoutParams(margins);
            }
        }

        switch (p.get(LauncherPrefs.ISLAND_CORNER)) {
            case "tight":
                mExpandedRadius = 16f * mDensity;
                break;
            case "round":
                mExpandedRadius = 32f * mDensity;
                break;
            default:
                mExpandedRadius = 24f * mDensity;
                break;
        }

        boolean glass = "glass".equals(p.get(LauncherPrefs.ISLAND_APPEARANCE));
        mBackground.setColor(glass ? 0xB8000000 : 0xFF000000);
        applyCutoutFit();
    }

    /** Scales the island down a little while it is pressed, then back up on release. */
    private void animatePress(float factor) {
        mRoot.animate()
                .scaleX(mBaseScale * factor)
                .scaleY(mBaseScale * factor)
                .setDuration(duration(140L))
                .setInterpolator(EASE)
                .start();
    }

    private void handleBattery(Intent status) {
        if (status == null) {
            return;
        }
        int level = status.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = status.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        if (level >= 0 && scale > 0) {
            mBatteryPercent = Math.round(level * 100f / scale);
        }
        int s = status.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        // Only a real transition to full (not the state read at start) shows the alert.
        if (s == BatteryManager.BATTERY_STATUS_FULL
                && mLastBatteryStatus != BatteryManager.BATTERY_STATUS_FULL
                && mLastBatteryStatus != -1 && prefs().get(LauncherPrefs.ISLAND_CHARGING)) {
            mTransientUntil.put(KEY_FULL_CHARGE, System.currentTimeMillis() + FULL_CHARGE_SHOW_MS);
            mHandler.removeCallbacks(mRefreshTransient);
            mHandler.postDelayed(mRefreshTransient, FULL_CHARGE_SHOW_MS + 50L);
        }
        mLastBatteryStatus = s;
        mFull = s == BatteryManager.BATTERY_STATUS_FULL;
        mCharging = s == BatteryManager.BATTERY_STATUS_CHARGING || mFull;
    }

    private Intent readStickyBattery() {
        return mRoot.getContext().registerReceiver(null,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
    }

    private void registerListeners() {
        Context context = mRoot.getContext();
        if (!mBatteryRegistered) {
            context.registerReceiver(mBatteryReceiver,
                    new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            mBatteryRegistered = true;
        }
        registerBluetooth();
        if (!mClipboardRegistered) {
            mClipboard = context.getSystemService(ClipboardManager.class);
            if (mClipboard != null) {
                mClipboard.addPrimaryClipChangedListener(mClipListener);
                mClipboardRegistered = true;
            }
        }
    }

    private void unregisterListeners() {
        unregisterBluetooth();
        if (mBatteryRegistered) {
            try {
                mRoot.getContext().unregisterReceiver(mBatteryReceiver);
            } catch (IllegalArgumentException e) {
                // Already unregistered.
            }
            mBatteryRegistered = false;
        }
        if (mClipboardRegistered && mClipboard != null) {
            mClipboard.removePrimaryClipChangedListener(mClipListener);
            mClipboardRegistered = false;
        }
    }

    // ---- Helpers ------------------------------------------------------------------------

    private LauncherPrefs prefs() {
        return LauncherPrefs.get(mRoot.getContext());
    }

    private static int parseSeconds(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static void openAlarms(Context context) {
        startSafely(context, new Intent(AlarmClock.ACTION_SHOW_ALARMS));
    }

    private static void openIslandSettings(Context context) {
        startSafely(context, new Intent(Intent.ACTION_APPLICATION_PREFERENCES)
                .setPackage(context.getPackageName()));
    }

    private static void startSafely(Context context, Intent intent) {
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (android.content.ActivityNotFoundException e) {
            Log.w("DynamicIsland", "No activity for " + intent.getAction(), e);
        }
    }

    /** One island activity, with its compact and expanded text. */
    private static final class Item {
        final String key;
        final int priority;
        final String compact;
        final String expanded;
        final boolean dismissible;
        final Drawable icon;
        final PendingIntent intent;

        Item(String key, int priority, String compact, String expanded, boolean dismissible) {
            this(key, priority, compact, expanded, dismissible, null, null);
        }

        Item(String key, int priority, String compact, String expanded, boolean dismissible,
                Drawable icon, PendingIntent intent) {
            this.key = key;
            this.priority = priority;
            this.compact = compact;
            this.expanded = expanded;
            this.dismissible = dismissible;
            this.icon = icon;
            this.intent = intent;
        }
    }
}
