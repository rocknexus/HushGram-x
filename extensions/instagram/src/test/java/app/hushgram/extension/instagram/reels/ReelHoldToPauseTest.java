/*
 * Copyright 2026 HushGram contributors
 * https://github.com/SysAdminDoc/HushGram
 */
package app.hushgram.extension.instagram.reels;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.ViewConfiguration;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.shadows.ShadowLooper;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import app.hushgram.extension.instagram.settings.Settings;
import app.hushgram.extension.shared.SettingsContextRule;
import app.hushgram.extension.shared.diagnostics.HookStatus;
import app.hushgram.extension.shared.settings.HushgramPause;
import app.hushgram.extension.shared.settings.PauseForTests;

/**
 * Hold a reel to pause: a finger held still on the middle of a reel pauses it and the lift plays it
 * again, and the tap Instagram may confirm for that lift does nothing. A quick tap, a swipe, a second
 * finger, a paused reel, the switch off or HushGram paused all leave the reel to Instagram.
 */
@RunWith(RobolectricTestRunner.class)
public class ReelHoldToPauseTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** Stands in for the Reels player controller: whether the reel plays, and every call made on it. */
    private static final class FakePlayer implements ReelHoldToPause.Player {
        final List<String> calls = new ArrayList<>();
        int playing = 1;

        @Override
        public int playing(Object controller) {
            return playing;
        }

        @Override
        public void pause(Object controller) {
            calls.add("pause");
            playing = 0;
        }

        @Override
        public void resume(Object controller) {
            calls.add("resume");
            playing = 1;
        }
    }

    private FakePlayer player;
    private Activity activity;
    private boolean onReel;
    private long down;

    @Before
    public void start() {
        ReelHoldToPause.forget();
        ReelTapAndVolume.forget();
        ReelAboveComments.forget();
        player = new FakePlayer();
        ReelHoldToPause.access = player;
        onReel = true;
        ReelHoldToPause.reel = (screen, x, y) -> onReel;
        activity = Robolectric.buildActivity(Activity.class).setup().get();
        HookStatus.clear();
        Settings.REEL_HOLD_TO_PAUSE.save(true);
        ReelTapAndVolume.resuming(new Object());
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.REEL_HOLD_TO_PAUSE.resetToDefault();
        Settings.REEL_TAP_CHOICE.resetToDefault();
        ReelHoldToPause.forget();
        ReelTapAndVolume.forget();
        ReelAboveComments.forget();
        HookStatus.clear();
    }

    private void send(int action, float x, float y) {
        long now = SystemClock.uptimeMillis();
        if (action == MotionEvent.ACTION_DOWN) down = now;
        MotionEvent event = MotionEvent.obtain(down, now, action, x, y, 0);
        ReelTapAndVolume.touch(activity, event);
        event.recycle();
    }

    private static void waitHold() {
        ShadowLooper.idleMainLooper(ViewConfiguration.getLongPressTimeout() + 50L, TimeUnit.MILLISECONDS);
    }

    @Test
    public void aHoldPausesTheReelAndTheLiftPlaysItAgain() {
        send(MotionEvent.ACTION_DOWN, 500, 800);
        waitHold();
        assertEquals(List.of("pause"), player.calls);
        send(MotionEvent.ACTION_UP, 500, 800);
        assertEquals(List.of("pause", "resume"), player.calls);
        assertTrue(String.join("\n", HookStatus.report()).contains(ReelHoldToPause.HELD));
    }

    @Test
    public void theTapInstagramConfirmsForTheLiftDoesNothing() {
        Settings.REEL_TAP_CHOICE.save(ReelTapChoice.MUTE);
        send(MotionEvent.ACTION_DOWN, 500, 800);
        waitHold();
        send(MotionEvent.ACTION_UP, 500, 800);
        assertFalse("the lift muted the reel", ReelTapAndVolume.muteInsteadOfPause());
        assertTrue("the lift paused the reel", ReelTapAndVolume.keepPlaying());
        // The next tap is a real one again, and mutes.
        assertTrue(ReelTapAndVolume.muteInsteadOfPause());
    }

    @Test
    public void aLiftOnlyCountsForAShortWhile() {
        send(MotionEvent.ACTION_DOWN, 500, 800);
        waitHold();
        send(MotionEvent.ACTION_UP, 500, 800);
        long up = SystemClock.uptimeMillis();
        assertFalse(ReelHoldToPause.liftTap(up + ReelHoldToPause.LIFT_TAP_MS + 1));
        assertFalse("used up", ReelHoldToPause.liftTap(up));
    }

    @Test
    public void aNewFingerForgetsTheLift() {
        send(MotionEvent.ACTION_DOWN, 500, 800);
        waitHold();
        send(MotionEvent.ACTION_UP, 500, 800);
        send(MotionEvent.ACTION_DOWN, 500, 800);
        assertFalse(ReelHoldToPause.liftTap(SystemClock.uptimeMillis()));
    }

    @Test
    public void aQuickTapLeavesTheReelToInstagram() {
        send(MotionEvent.ACTION_DOWN, 500, 800);
        send(MotionEvent.ACTION_UP, 500, 800);
        waitHold();
        assertTrue(player.calls.isEmpty());
        assertFalse(ReelHoldToPause.liftTap(SystemClock.uptimeMillis()));
    }

    @Test
    public void aSwipeOrASecondFingerLeavesTheReelAlone() {
        send(MotionEvent.ACTION_DOWN, 500, 800);
        send(MotionEvent.ACTION_MOVE, 500, 500);
        waitHold();
        send(MotionEvent.ACTION_UP, 500, 500);
        send(MotionEvent.ACTION_DOWN, 500, 800);
        long now = SystemClock.uptimeMillis();
        MotionEvent second = MotionEvent.obtain(down, now, MotionEvent.ACTION_POINTER_DOWN | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT), 600, 900, 0);
        ReelTapAndVolume.touch(activity, second);
        second.recycle();
        waitHold();
        assertTrue(player.calls.isEmpty());
    }

    @Test
    public void aCancelledHoldPlaysTheReelAgain() {
        send(MotionEvent.ACTION_DOWN, 500, 800);
        waitHold();
        send(MotionEvent.ACTION_CANCEL, 500, 800);
        assertEquals(List.of("pause", "resume"), player.calls);
        assertFalse("a cancel is no lift", ReelHoldToPause.liftTap(SystemClock.uptimeMillis()));
    }

    @Test
    public void aPausedReelStaysPausedAndIsntPlayedOnTheLift() {
        player.playing = 0;
        send(MotionEvent.ACTION_DOWN, 500, 800);
        waitHold();
        send(MotionEvent.ACTION_UP, 500, 800);
        assertTrue(player.calls.isEmpty());
    }

    @Test
    public void offTheReelOffOrPausedAHoldIsInstagrams() {
        onReel = false;
        send(MotionEvent.ACTION_DOWN, 500, 800);
        waitHold();
        send(MotionEvent.ACTION_UP, 500, 800);
        onReel = true;
        Settings.REEL_HOLD_TO_PAUSE.save(false);
        send(MotionEvent.ACTION_DOWN, 500, 800);
        waitHold();
        send(MotionEvent.ACTION_UP, 500, 800);
        Settings.REEL_HOLD_TO_PAUSE.save(true);
        PauseForTests.pause(HushgramPause.Reason.SWITCH);
        send(MotionEvent.ACTION_DOWN, 500, 800);
        waitHold();
        send(MotionEvent.ACTION_UP, 500, 800);
        assertTrue(player.calls.isEmpty());
    }

    @Test
    public void withNoReelStartedAHoldDoesNothing() {
        ReelTapAndVolume.forget();
        send(MotionEvent.ACTION_DOWN, 500, 800);
        waitHold();
        assertTrue(player.calls.isEmpty());
    }

    @Test
    public void theEdgesStayInstagramsForItsHoldAt2x() {
        assertFalse(ReelHoldToPause.inTheMiddle(50, 1000));
        assertTrue(ReelHoldToPause.inTheMiddle(500, 1000));
        assertFalse(ReelHoldToPause.inTheMiddle(950, 1000));
    }
}
