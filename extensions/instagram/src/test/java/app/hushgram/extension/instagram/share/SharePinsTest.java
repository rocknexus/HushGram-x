/*
 * Copyright 2026 HushGram contributors
 * https://github.com/SysAdminDoc/HushGram
 */
package app.hushgram.extension.instagram.share;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import app.hushgram.extension.instagram.settings.Settings;
import app.hushgram.extension.shared.SettingsContextRule;
import app.hushgram.extension.shared.diagnostics.HookStatus;
import app.hushgram.extension.shared.settings.BaseSettings;
import app.hushgram.extension.shared.settings.HushgramPause;
import app.hushgram.extension.shared.settings.PauseForTests;

/** People pinned to the top of the share sheet lead its list, in pin order, on this phone only. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {28, 37})
public class SharePinsTest {
    @Rule public final SettingsContextRule settings = new SettingsContextRule();

    private static final String ALICE = "17841400000000001";
    private static final String BOB = "17841400000000002";
    private static final String GROUP = "340282366841710300949128";

    /** A stand-in for Instagram's share target, known by the id the fake keyer reads. */
    private static final class Target {
        final String id;

        Target(String id) {
            this.id = id;
        }

        @Override
        public String toString() {
            return id;
        }
    }

    @Before
    public void enable() {
        SharePins.keyer = target -> target instanceof Target ? ((Target) target).id : null;
        BaseSettings.PAUSED.save(false);
        PauseForTests.resume();
        HookStatus.clear();
    }

    @After
    public void restore() {
        SharePins.resetForTests();
        Settings.SHARE_SHEET_PINS.resetToDefault();
        BaseSettings.PAUSED.save(false);
        PauseForTests.resume();
        HookStatus.clear();
    }

    private static List<Object> targets(String... ids) {
        List<Object> list = new ArrayList<>();
        for (String id : ids) list.add(new Target(id));
        return list;
    }

    private static String ids(List<Object> list) {
        List<String> ids = new ArrayList<>();
        for (Object target : list) ids.add(target.toString());
        return String.join(",", ids);
    }

    @Test
    public void pinnedPeopleComeFirstInPinOrderAndTheRestKeepInstagramsOrder() {
        assertTrue(SharePins.add(GROUP, "Weekend plans"));
        assertTrue(SharePins.add(ALICE, "Alice"));
        List<Object> sheet = targets("a", BOB, ALICE, "b", GROUP, "c");

        List<Object> ordered = SharePins.order(sheet);

        assertEquals(GROUP + "," + ALICE + ",a," + BOB + ",b,c", ids(ordered));
        assertEquals("a," + BOB + "," + ALICE + ",b," + GROUP + ",c", ids(sheet));
    }

    @Test
    public void aListWithNobodyPinnedOnItComesBackAsItIs() {
        assertTrue(SharePins.add(ALICE, "Alice"));
        List<Object> sheet = targets("a", BOB, "b");

        assertSame(sheet, SharePins.order(sheet));
    }

    @Test
    public void aListAlreadyLedByThePinsComesBackAsItIs() {
        assertTrue(SharePins.add(ALICE, "Alice"));
        List<Object> sheet = targets(ALICE, "a", "b");

        assertSame(sheet, SharePins.order(sheet));
    }

    @Test
    public void pausedTheSheetKeepsInstagramsOrderAndThePinsStay() {
        assertTrue(SharePins.add(ALICE, "Alice"));
        PauseForTests.pause(HushgramPause.Reason.SWITCH);
        List<Object> sheet = targets("a", ALICE);

        assertSame(sheet, SharePins.order(sheet));
        assertEquals(1, SharePins.saved().size());
    }

    @Test
    public void unpinningPutsThemBackWhereInstagramHasThem() {
        assertTrue(SharePins.add(ALICE, "Alice"));
        assertTrue(SharePins.add(BOB, "Bob"));
        assertTrue(SharePins.remove(ALICE));

        assertFalse(SharePins.pinned(ALICE));
        assertTrue(SharePins.pinned(BOB));
        assertEquals("a," + ALICE + ",b", ids(SharePins.order(targets("a", ALICE, "b"))));
        assertEquals(BOB + ",a", ids(SharePins.order(targets("a", BOB))));
    }

    @Test
    public void pinningTwiceKeepsOnePin() {
        assertTrue(SharePins.add(ALICE, "Alice"));
        assertTrue(SharePins.add(ALICE, "Alice again"));

        assertEquals(1, SharePins.saved().size());
        assertEquals("Alice", SharePins.saved().get(0).name);
    }

    @Test
    public void aTargetWithoutItsOwnIdIsNeverPinned() {
        Object noId = new Object();
        SharePins.keyer = target -> String.valueOf(target.hashCode());

        assertNull(SharePins.idOf(noId));
        assertNull(SharePins.idOf(null));
    }

    @Test
    public void aKeyerThatThrowsLeavesTheListAlone() {
        assertTrue(SharePins.add(ALICE, "Alice"));
        SharePins.keyer = target -> {
            throw new IllegalStateException("Instagram changed");
        };
        List<Object> sheet = targets("a", ALICE);

        assertSame(sheet, SharePins.order(sheet));
    }

    @Test
    public void eachAccountSeesItsOwnPinsAndTheOnesPinnedWithNoAccount() {
        List<SharePins.Pin> pins = SharePins.parse("111\t" + ALICE + "\tAlice\n222\t" + BOB + "\tBob\n\t" + GROUP + "\tGroup");

        assertEquals(Arrays.asList(ALICE, GROUP), SharePins.ids(pins, "111"));
        assertEquals(Arrays.asList(BOB, GROUP), SharePins.ids(pins, "222"));
        assertEquals(Arrays.asList(ALICE, BOB, GROUP), SharePins.ids(pins, null));
    }

    @Test
    public void theListReadsBackWhatItWroteAndSkipsBrokenLines() {
        List<SharePins.Pin> pins = SharePins.parse("111\t" + ALICE + "\tAl\tice\nbroken\n\t\t\n\t" + BOB + "\t");

        assertEquals(2, pins.size());
        assertEquals("Al", pins.get(0).name);
        assertEquals("", pins.get(1).account);
        assertEquals("111\t" + ALICE + "\tAl\n\t" + BOB + "\t", SharePins.format(pins));
        assertEquals("…000002", pins.get(1).label());
    }

    @Test
    public void aNameWithTabsOrLineBreaksIsKeptOnOneField() {
        assertTrue(SharePins.add(ALICE, "Al\tice\nSmith"));

        assertEquals("Al ice Smith", SharePins.saved().get(0).name);
    }

    @Test
    public void theNameIsTheFirstTextTheAvatarShows() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        LinearLayout avatar = new LinearLayout(activity);
        TextView hidden = new TextView(activity);
        hidden.setText("hidden");
        hidden.setVisibility(View.GONE);
        TextView empty = new TextView(activity);
        TextView name = new TextView(activity);
        name.setText(" Alice ");
        avatar.addView(hidden);
        avatar.addView(empty);
        avatar.addView(name);

        assertEquals("Alice", SharePins.nameIn(avatar));
    }

    @Test
    public void anAvatarWithAnIdGetsALongPress() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        View avatar = new View(activity);

        SharePins.row(avatar, new Target(ALICE));

        assertTrue(avatar.isLongClickable());
        assertTrue(avatar.performLongClick());
    }

    @Test
    public void anAvatarWithoutAnIdKeepsInstagramsLongPress() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        View avatar = new View(activity);

        SharePins.row(avatar, new Object());

        assertFalse(avatar.isLongClickable());
    }
}
