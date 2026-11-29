/*
 * Copyright 2026 HushGram contributors
 * https://github.com/SysAdminDoc/HushGram
 */
package app.hushgram.extension.instagram.reels;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import java.lang.ref.WeakReference;

import app.hushgram.extension.instagram.media.TapToPlay;
import app.hushgram.extension.instagram.settings.FamilyNames;
import app.hushgram.extension.instagram.settings.Settings;
import app.hushgram.extension.shared.Logger;
import app.hushgram.extension.shared.Utils;
import app.hushgram.extension.shared.diagnostics.HookStatus;

/**
 * Start reels from chats: a reel opened from a chat that sits frozen on its first frame is started.
 *
 * <p>On Instagram 457 a reel tapped in a chat can open in the Reels viewer and never start, until
 * you swipe to the next reel and back. It happens with HushGram paused too, so it's Instagram's.
 * No hook of its own: {@link app.hushgram.extension.instagram.direct.ChatReels#open} tells this
 * class each time media in a chat is tapped ({@link #chatTapped}), and the Reels controller's
 * maybeResumePlayer hands over the controller of the reel it's starting through
 * {@link ReelTapAndVolume#resuming}. The first controller after a chat tap is the one of the reel
 * that tap opened. A moment later, and once more after that, it's asked whether its reel plays,
 * and one that's paused is started with the controller's own resumeCurrentPlayer, the call
 * Instagram's tap makes, which "Control the reel above comments" fills in.
 *
 * <p>A touch after the reel opened leaves it as you have it, so a reel you paused yourself stays
 * paused. Tap to play holding reels for a tap leaves them waiting, as you asked. The diagnostic
 * report counts each outcome: a reel that played on its own, one this started, one with no reel in
 * its player, and a chat tap no controller followed, which is the case this can't reach.
 *
 * <p>Nothing changes while the switch is off, HushGram is paused, the settings aren't ready, or
 * anything here throws.
 */
public final class ChatReelStart {
    /** What the diagnostic report counts under the patch's name. */
    static final String PLAYED_ITSELF = "reels from chats that played on their own";
    static final String STARTED = "reels from chats started";
    static final String NO_REEL = "reels from chats with no reel in the player";
    static final String NO_CONTROLLER = "chat taps no reel player followed";

    /** How long after a chat tap a reel starting counts as the one that tap opened. */
    static final long OPEN_WINDOW_MS = 8_000;

    /** When the opened reel is first asked whether it plays, and when once more. */
    static final long FIRST_CHECK_MS = 900;
    static final long SECOND_CHECK_MS = 2_000;

    /** When a chat tap with no controller after it is counted as such. */
    static final long NO_CONTROLLER_MS = 3_000;

    private static final String FAMILY = FamilyNames.REEL_TAP_AND_VOLUME;

    /** No tap: a time no event has. */
    private static final long NONE = Long.MIN_VALUE;

    /** What this reads from and does to the Reels player controller. Tests stand in. */
    interface Player {
        /** 1 while the reel plays, 0 while it's paused, -1 when there's no reel to play. */
        int playing(Object controller);

        void resume(Object controller);
    }

    static final Player PATCHED = new Player() {
        @Override
        public int playing(Object controller) {
            return ReelAboveComments.playingNow(controller);
        }

        @Override
        public void resume(Object controller) {
            ReelAboveComments.resumePlayer(controller);
        }
    };

    static volatile Player access = PATCHED;

    /** Whether the Reels viewer is on screen. Tests stand in. */
    interface Screen {
        boolean reelsShowing();
    }

    static final Screen ON_SCREEN = ChatReelStart::reelsOnScreen;

    static volatile Screen screen = ON_SCREEN;

    /** When media in a chat was last tapped, in uptime, or {@link #NONE} once a reel took it. Main thread. */
    private static long tappedAt = NONE;

    /** The controller on screen when the chat was tapped, weakly: a reel the tap opened has another one. Main thread. */
    @Nullable
    private static WeakReference<Object> before;

    /** Bumped on every chat tap and every touch, so a check scheduled before either does nothing. Main thread. */
    private static int generation;

    /** The activity the last touch landed on, weakly, for the screen check. */
    @Nullable
    private static volatile WeakReference<Activity> lastActivity;

    @Nullable
    private static Handler handler;

    private ChatReelStart() {
    }

    // ------------------------------------------------------------------ what tells it

    /** From {@link app.hushgram.extension.instagram.direct.ChatReels#open}: media in a chat was tapped. Never throws. */
    public static void chatTapped() {
        try {
            if (!on()) return;
            tappedAt = SystemClock.uptimeMillis();
            Object onScreen = ReelTapAndVolume.controllerOnScreen();
            before = onScreen == null ? null : new WeakReference<>(onScreen);
            int tap = ++generation;
            post(() -> {
                if (generation == tap && tappedAt != NONE && screen.reelsShowing()) {
                    HookStatus.counted(FAMILY, NO_CONTROLLER);
                    Logger.printDebug(() -> "Reel from a chat: no reel player followed the tap");
                }
            }, NO_CONTROLLER_MS);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "chat reel tap", failure);
        }
    }

    /** From {@link ReelTapAndVolume#resuming}: the Reels controller is starting a reel. Never throws. */
    static void resuming(@Nullable Object controller) {
        try {
            if (controller == null || tappedAt == NONE) return;
            long now = SystemClock.uptimeMillis();
            boolean opened = now - tappedAt <= OPEN_WINDOW_MS;
            tappedAt = NONE;
            if (!opened || !on()) return;
            // The Reels tab's own player waking up under the chat is no reel the tap opened.
            WeakReference<Object> was = before;
            before = null;
            if (was != null && was.get() == controller) return;
            int open = generation;
            post(() -> check(controller, open, false), FIRST_CHECK_MS);
            post(() -> check(controller, open, true), SECOND_CHECK_MS);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "chat reel start", failure);
        }
    }

    /**
     * From {@link ReelTapAndVolume#touch}: every touch on IgFragmentActivity. A finger down after the
     * reel opened is yours, so the checks waiting for it stand down. Never throws.
     */
    static void touch(@Nullable Activity activity, @Nullable MotionEvent event) {
        try {
            if (activity != null) {
                WeakReference<Activity> last = lastActivity;
                if (last == null || last.get() != activity) lastActivity = new WeakReference<>(activity);
            }
            // The chat tap's own lift comes before Instagram's open, so only a later finger counts.
            if (event != null && event.getActionMasked() == MotionEvent.ACTION_DOWN && tappedAt == NONE) generation++;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "chat reel touch", failure);
        }
    }

    // ------------------------------------------------------------------ the check

    private static void check(Object controller, int open, boolean last) {
        try {
            if (generation != open || !on() || !screen.reelsShowing()) return;
            int playing = access.playing(controller);
            if (playing > 0) {
                // A reel that plays at the first check needs nothing; count it once.
                if (!last) HookStatus.counted(FAMILY, PLAYED_ITSELF);
                generation++;
                return;
            }
            if (playing < 0) {
                if (last) HookStatus.counted(FAMILY, NO_REEL);
                return;
            }
            access.resume(controller);
            generation++;
            HookStatus.bound(FAMILY, "chat reel start");
            HookStatus.counted(FAMILY, STARTED);
            Logger.printDebug(() -> "Reel from a chat: frozen, started it");
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "chat reel check", failure);
        }
    }

    private static void post(Runnable task, long delay) {
        if (handler == null) handler = new Handler(Looper.getMainLooper());
        handler.postDelayed(task, delay);
    }

    private static boolean on() {
        return Utils.settingsReady() && Settings.START_CHAT_REELS.get() && !TapToPlay.holdsReels();
    }

    private static boolean reelsOnScreen() {
        WeakReference<Activity> last = lastActivity;
        Activity activity = last == null ? null : last.get();
        Window window = activity == null ? null : activity.getWindow();
        View decor = window == null ? null : window.peekDecorView();
        return decor != null && FullScreenBars.screenOf(decor) == FullScreenBars.Screen.REELS;
    }

    /** Forgets every tap and check, and puts the real player and screen back. For tests. */
    @VisibleForTesting
    static void forget() {
        if (handler != null) handler.removeCallbacksAndMessages(null);
        tappedAt = NONE;
        generation++;
        before = null;
        lastActivity = null;
        access = PATCHED;
        screen = ON_SCREEN;
    }
}
