/*
 * Copyright 2026 HushGram contributors
 * https://github.com/SysAdminDoc/HushGram
 */
package app.hushgram.extension.instagram.reels;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.os.SystemClock;
import android.view.MotionEvent;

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
 * Start reels from chats: the reel a chat tap opens is started when it sits paused, once, and left
 * alone when it plays, when you touch it, when Tap to play holds it, or with the switch off or paused.
 */
@RunWith(RobolectricTestRunner.class)
public class ChatReelStartTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final class FakePlayer implements ChatReelStart.Player {
        final List<String> calls = new ArrayList<>();
        int playing = 0;

        @Override
        public int playing(Object controller) {
            return playing;
        }

        @Override
        public void resume(Object controller) {
            calls.add("resume");
            playing = 1;
        }
    }

    private FakePlayer player;
    private Activity activity;
    private boolean reelsShowing;
    private final Object opened = new Object();

    @Before
    public void start() {
        ChatReelStart.forget();
        ReelTapAndVolume.forget();
        player = new FakePlayer();
        ChatReelStart.access = player;
        reelsShowing = true;
        ChatReelStart.screen = () -> reelsShowing;
        activity = Robolectric.buildActivity(Activity.class).setup().get();
        HookStatus.clear();
        Settings.START_CHAT_REELS.resetToDefault();
        Settings.TAP_TO_PLAY.resetToDefault();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.START_CHAT_REELS.resetToDefault();
        Settings.TAP_TO_PLAY.resetToDefault();
        Settings.TAP_TO_PLAY_SCOPE.resetToDefault();
        ChatReelStart.forget();
        ReelTapAndVolume.forget();
        HookStatus.clear();
    }

    private static void waitChecks() {
        ShadowLooper.idleMainLooper(ChatReelStart.SECOND_CHECK_MS + 100, TimeUnit.MILLISECONDS);
    }

    private void openFromChat() {
        ChatReelStart.chatTapped();
        ReelTapAndVolume.resuming(opened);
    }

    private String report() {
        return String.join("\n", HookStatus.report());
    }

    @Test
    public void theSwitchStartsOn() {
        assertTrue(Settings.START_CHAT_REELS.get());
    }

    @Test
    public void aFrozenReelFromAChatIsStartedOnce() {
        openFromChat();
        waitChecks();
        assertEquals(List.of("resume"), player.calls);
        assertTrue(report(), report().contains(ChatReelStart.STARTED));
    }

    @Test
    public void aReelThatPlaysIsLeftAlone() {
        player.playing = 1;
        openFromChat();
        waitChecks();
        assertTrue(player.calls.isEmpty());
        assertTrue(report(), report().contains(ChatReelStart.PLAYED_ITSELF));
    }

    @Test
    public void aTouchAfterItOpensLeavesItAsYouHaveIt() {
        openFromChat();
        long now = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 500, 800, 0);
        ReelTapAndVolume.touch(activity, down);
        down.recycle();
        waitChecks();
        assertTrue(player.calls.isEmpty());
    }

    @Test
    public void onlyTheFirstReelAfterATapCounts() {
        openFromChat();
        waitChecks();
        player.playing = 0;
        // Swiping to the next reel starts another controller with no chat tap before it.
        ReelTapAndVolume.resuming(new Object());
        waitChecks();
        assertEquals(List.of("resume"), player.calls);
    }

    @Test
    public void theReelsTabsOwnPlayerUnderTheChatIsLeftAlone() {
        Object reelsTab = new Object();
        ReelTapAndVolume.resuming(reelsTab);
        ChatReelStart.chatTapped();
        ReelTapAndVolume.resuming(reelsTab);
        waitChecks();
        assertTrue(player.calls.isEmpty());
    }

    @Test
    public void aReelLongAfterTheTapIsntTheOneItOpened() {
        ChatReelStart.chatTapped();
        ShadowLooper.idleMainLooper(ChatReelStart.OPEN_WINDOW_MS + 100, TimeUnit.MILLISECONDS);
        ReelTapAndVolume.resuming(opened);
        waitChecks();
        assertTrue(player.calls.isEmpty());
    }

    @Test
    public void aTapNoPlayerFollowsIsCounted() {
        ChatReelStart.chatTapped();
        ShadowLooper.idleMainLooper(ChatReelStart.NO_CONTROLLER_MS + 100, TimeUnit.MILLISECONDS);
        assertTrue(report(), report().contains(ChatReelStart.NO_CONTROLLER));
    }

    @Test
    public void offTheReelsScreenOffPausedOrHeldByTapToPlayNothingStarts() {
        reelsShowing = false;
        openFromChat();
        waitChecks();
        reelsShowing = true;
        Settings.START_CHAT_REELS.save(false);
        openFromChat();
        waitChecks();
        Settings.START_CHAT_REELS.save(true);
        PauseForTests.pause(HushgramPause.Reason.SWITCH);
        openFromChat();
        waitChecks();
        PauseForTests.resume();
        Settings.TAP_TO_PLAY.save(true);
        Settings.TAP_TO_PLAY_SCOPE.save(app.hushgram.extension.instagram.media.TapToPlayScope.ONLY_REELS);
        openFromChat();
        waitChecks();
        assertTrue(player.calls.isEmpty());
    }
}
