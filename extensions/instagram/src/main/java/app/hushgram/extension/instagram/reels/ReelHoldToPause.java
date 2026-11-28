/*
 * Copyright 2026 HushGram contributors
 * https://github.com/SysAdminDoc/HushGram
 */
package app.hushgram.extension.instagram.reels;

import android.app.Activity;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import app.hushgram.extension.instagram.settings.FamilyNames;
import app.hushgram.extension.instagram.settings.Settings;
import app.hushgram.extension.shared.Logger;
import app.hushgram.extension.shared.Utils;
import app.hushgram.extension.shared.diagnostics.HookStatus;

/**
 * Hold a reel to pause: a finger held still on the middle of a full-screen reel pauses it, and
 * letting go plays it again. Paired with Mute as the tap choice, it gives the old Reels controls,
 * tap to mute and hold to pause.
 *
 * <p>No hook of its own. {@link ReelTapAndVolume#touch} hands it every touch on IgFragmentActivity,
 * and that patch also hands over the Reels player controller each time it starts a reel, the one on
 * screen. The pause and the resume are the controller's own pauseCurrentPlayer and
 * resumeCurrentPlayer, which "Control the reel above comments" already fills for its own tap, so
 * this needs both patches in the build.
 *
 * <p>A finger that goes down on the Reels viewer, away from the reel's edges, which Instagram keeps
 * for its own hold at 2x, and not on a button, a caption or the seek bar, is waited on for Android's
 * long-press time. Still down and still there, a playing reel is paused. Lifting the finger, or
 * Android cancelling the touch, plays it again. Moving past the touch slop or a second finger before
 * then leaves the reel alone, so a swipe to the next reel and a pinch still work.
 *
 * <p>Instagram's gesture detector can confirm the lift of a long hold as a tap. The reel is playing
 * again by then, so that tap would take the pause path, or the mute path with Mute picked. The tap
 * hook asks {@link #liftTap} first, and a tap that comes within {@link #LIFT_TAP_MS} of a hold's
 * lift is dropped. A new finger down forgets the lift, so the next real tap counts.
 *
 * <p>With a comments sheet open the reel above it is left to "Control the reel above comments".
 * Nothing changes while the switch is off, HushGram is paused, the settings aren't ready, no reel has
 * started since Instagram did, or anything here throws.
 */
public final class ReelHoldToPause {
    /** Counted under the patch's name for each reel a hold paused. */
    static final String HELD = "reels paused by a hold";

    /** Counted under the patch's name for each tap dropped because it was the lift of a hold. */
    static final String LIFT_DROPPED = "lifts of a hold not taken as a tap";

    /** The share of the screen's width at each side that stays Instagram's, for its hold at 2x. */
    static final float EDGE_SHARE = 0.2f;

    /** A tappable view taking less than this share of the window is a button, not the reel. */
    static final float BUTTON_SHARE = 0.5f;

    /** How long after a hold's lift Instagram's confirmed tap still counts as that lift. */
    static final long LIFT_TAP_MS = 600;

    private static final String FAMILY = FamilyNames.REEL_TAP_AND_VOLUME;

    /** Below this a view counts as faded out, the way Clean up Reels hides the buttons. */
    private static final float SEEN_ALPHA = 0.05f;

    /** No touch: a time no event has. */
    private static final long NONE = Long.MIN_VALUE;

    /** What this reads from and does to the Reels player controller. {@link #PATCHED} is the patches'; tests stand in. */
    interface Player {
        /** 1 while the reel plays, 0 while it's paused, -1 when there's no reel to play. */
        int playing(Object controller);

        void pause(Object controller);

        void resume(Object controller);
    }

    static final Player PATCHED = new Player() {
        @Override
        public int playing(Object controller) {
            return ReelAboveComments.playingNow(controller);
        }

        @Override
        public void pause(Object controller) {
            ReelAboveComments.pausePlayer(controller);
        }

        @Override
        public void resume(Object controller) {
            ReelAboveComments.resumePlayer(controller);
        }
    };

    static volatile Player access = PATCHED;

    /** Whether a screen point is on the reel itself. {@link #ON_SCREEN} reads Instagram's views; tests stand in. */
    interface Reel {
        boolean under(Activity activity, float x, float y);
    }

    static final Reel ON_SCREEN = ReelHoldToPause::onTheReel;

    static volatile Reel reel = ON_SCREEN;

    /** A finger down on the reel, waiting for the long-press time. Main thread only. */
    @Nullable
    private static Hold pending;

    /** The controller whose reel a hold paused and that its lift plays again. Main thread only. */
    @Nullable
    private static Object held;

    /** When the last hold's finger came up, in uptime, or {@link #NONE}. */
    private static volatile long liftedAt = NONE;

    @Nullable
    private static Handler handler;

    private ReelHoldToPause() {
    }

    // ------------------------------------------------------------------ the touches

    /** From {@link ReelTapAndVolume#touch}: every touch on IgFragmentActivity. Never takes one away, never throws. */
    static void touch(@Nullable Activity activity, @Nullable MotionEvent event) {
        try {
            if (event == null) return;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    cancelPending();
                    endHold();
                    liftedAt = NONE;
                    down(activity, event);
                    break;
                case MotionEvent.ACTION_MOVE:
                    Hold waiting = pending;
                    if (waiting != null && waiting.movedOff(event.getRawX(), event.getRawY())) cancelPending();
                    break;
                case MotionEvent.ACTION_POINTER_DOWN:
                    cancelPending();
                    break;
                case MotionEvent.ACTION_UP:
                    cancelPending();
                    if (endHold()) liftedAt = event.getEventTime();
                    break;
                case MotionEvent.ACTION_CANCEL:
                    cancelPending();
                    endHold();
                    break;
                default:
                    break;
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel hold", failure);
        }
    }

    /** A finger down: waits for the long-press time when it's on the middle of the reel on screen. */
    private static void down(@Nullable Activity activity, MotionEvent event) {
        if (activity == null || !on()) return;
        Object controller = ReelTapAndVolume.controllerOnScreen();
        if (controller == null) return;
        if (ReelAboveComments.sheetOpenNow()) return;
        float x = event.getRawX();
        float y = event.getRawY();
        if (!reel.under(activity, x, y)) return;
        int slop = ViewConfiguration.get(activity).getScaledTouchSlop();
        Hold hold = new Hold(controller, x, y, slop);
        pending = hold;
        if (handler == null) handler = new Handler(Looper.getMainLooper());
        handler.postDelayed(hold, ViewConfiguration.getLongPressTimeout());
    }

    private static void cancelPending() {
        Hold waiting = pending;
        pending = null;
        if (waiting != null && handler != null) handler.removeCallbacks(waiting);
    }

    /** Plays the reel a hold paused, if one did. True when there was one. */
    private static boolean endHold() {
        Object controller = held;
        held = null;
        if (controller == null) return false;
        access.resume(controller);
        Logger.printDebug(() -> "Reel hold: let go, playing again");
        return true;
    }

    /**
     * Asked first on the Reels tap's pause path. True when this tap is the lift of a hold, which
     * it uses up, so the tap does nothing to the reel the lift just played again. Never throws.
     */
    static boolean liftTap(long now) {
        long up = liftedAt;
        liftedAt = NONE;
        boolean lift = up != NONE && now >= up && now - up <= LIFT_TAP_MS;
        if (lift) HookStatus.counted(FAMILY, LIFT_DROPPED);
        return lift;
    }

    /** A finger down on the reel, pausing it if it stays there for the long-press time. */
    private static final class Hold implements Runnable {
        final Object controller;
        final float x;
        final float y;
        final int slop;

        Hold(Object controller, float x, float y, int slop) {
            this.controller = controller;
            this.x = x;
            this.y = y;
            this.slop = slop;
        }

        boolean movedOff(float atX, float atY) {
            float dx = atX - x;
            float dy = atY - y;
            return dx * dx + dy * dy > (float) slop * slop;
        }

        @Override
        public void run() {
            try {
                if (pending != this) return;
                pending = null;
                if (!on() || access.playing(controller) != 1) return;
                access.pause(controller);
                held = controller;
                HookStatus.bound(FAMILY, "reel hold");
                HookStatus.counted(FAMILY, HELD);
                Logger.printDebug(() -> "Reel hold: paused while held");
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, "reel hold", failure);
            }
        }
    }

    // ------------------------------------------------------------------ the rule

    private static boolean on() {
        return Utils.settingsReady() && Settings.REEL_HOLD_TO_PAUSE.get();
    }

    /**
     * Whether the screen point [x], [y] is on the reel itself: the Reels viewer fills the window,
     * the point is away from the edges Instagram's hold at 2x uses, and the view Android would hand
     * the press to isn't a button, a caption or the seek bar, which are all much smaller than the reel.
     */
    static boolean onTheReel(Activity activity, float x, float y) {
        Window window = activity.getWindow();
        View decor = window == null ? null : window.peekDecorView();
        if (decor == null || FullScreenBars.screenOf(decor) != FullScreenBars.Screen.REELS) return false;
        int[] at = new int[2];
        decor.getLocationOnScreen(at);
        int width = decor.getWidth();
        int height = decor.getHeight();
        if (width <= 0 || height <= 0) return false;
        if (!inTheMiddle(x - at[0], width)) return false;
        View taker = taker(decor, (int) x, (int) y);
        if (taker == null) return true;
        Rect area = new Rect();
        if (!taker.getGlobalVisibleRect(area)) return true;
        return (long) area.width() * area.height() >= (long) (width * (long) height * BUTTON_SHARE);
    }

    /** Whether [x], from the window's left, is outside the [EDGE_SHARE] strips at each side of [width]. */
    static boolean inTheMiddle(float x, int width) {
        float edge = width * EDGE_SHARE;
        return x >= edge && x <= width - edge;
    }

    /**
     * The view under the screen point in [view] and its children that Android would hand the press
     * to: the topmost shown one that's tappable. Null when none of them is.
     */
    @Nullable
    private static View taker(View view, int x, int y) {
        if (view.getVisibility() != View.VISIBLE || view.getAlpha() < SEEN_ALPHA) return null;
        int[] at = new int[2];
        view.getLocationOnScreen(at);
        if (x < at[0] || y < at[1] || x >= at[0] + view.getWidth() || y >= at[1] + view.getHeight()) return null;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = group.getChildCount() - 1; i >= 0; i--) {
                View taker = taker(group.getChildAt(i), x, y);
                if (taker != null) return taker;
            }
        }
        return view.isClickable() || view.isLongClickable() ? view : null;
    }

    /** Forgets every touch and hold, and puts the real player and reel check back. For tests. */
    @VisibleForTesting
    static void forget() {
        cancelPending();
        held = null;
        liftedAt = NONE;
        access = PATCHED;
        reel = ON_SCREEN;
    }
}
