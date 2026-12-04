/*
 * Copyright 2026 HushGram contributors
 * https://github.com/SysAdminDoc/HushGram
 */
package app.hushgram.extension.instagram.share;

import android.view.Menu;
import android.view.View;
import android.view.ViewGroup;
import android.widget.PopupMenu;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import app.hushgram.extension.instagram.direct.ChatAccounts;
import app.hushgram.extension.instagram.settings.FamilyNames;
import app.hushgram.extension.instagram.settings.Settings;
import app.hushgram.extension.shared.L10n;
import app.hushgram.extension.shared.Logger;
import app.hushgram.extension.shared.Utils;
import app.hushgram.extension.shared.diagnostics.HookStatus;
import app.hushgram.extension.shared.settings.HushgramPause;

/**
 * People pinned to the top of the share sheet, kept on this phone only.
 *
 * <p>The patch hands {@link #order} the share sheet's list of people right before the sheet turns it
 * into avatars, the list it shows before you search, and the pinned people move to the front of it
 * in the order they were pinned, everyone else after them in Instagram's order. Searching isn't
 * touched. A long press on an avatar in the sheet asks {@link #row} for a Pin or Unpin menu, which
 * every avatar gets: Instagram gives a group's avatar a long press that does nothing, and a
 * person's none.
 *
 * <p>Each target is known by the id Instagram itself gives it, a group's thread id or the person's
 * user id, which {@link #key} reads with a body the patch writes. A target without one is never
 * pinned. The list is {@link Settings#SHARE_SHEET_PINS}, a line for each pin with the account it
 * was pinned on (empty when that wasn't known), its id and the name the avatar showed, so each
 * account keeps its own pins. A list with a pin on it is the switch, and paused, the setting answers
 * an empty list, so the sheet is in Instagram's order. Nothing here throws into Instagram.
 */
public final class SharePins {
    /** What is counted in the diagnostic report. */
    static final String MOVED = "pinned people moved to the top of the share sheet";
    static final String MENU = "pin menu offered";

    /** The steps a failure is reported under. */
    static final String ORDER = "pinned people";
    static final String ROW = "pin menu";

    /** Reads a target's id. Tests put a fake in. */
    interface Keyer {
        String keyOf(Object target);
    }

    static volatile Keyer keyer = SharePins::key;

    /** One pin on the list. */
    public static final class Pin {
        /** The account it was pinned on, or "" when that wasn't known, which every account then sees. */
        public final String account;
        public final String id;
        /** The name the avatar showed when it was pinned, or "" when it showed none. */
        public final String name;

        Pin(String account, String id, String name) {
            this.account = account;
            this.id = id;
            this.name = name;
        }

        /** Whether [forAccount] sees this pin: its own and the ones with no account, or every one when it isn't known. */
        boolean seenBy(@Nullable String forAccount) {
            return forAccount == null || account.isEmpty() || account.equals(forAccount);
        }

        /** The name to show for it, or the end of its id when it had none. */
        public String label() {
            if (!name.isEmpty()) return name;
            return id.length() > 6 ? "…" + id.substring(id.length() - 6) : id;
        }
    }

    private SharePins() {
    }

    // ---------------------------------------------------------------- Instagram's side

    /**
     * Answers the id Instagram gives a share target: a group's thread id, or the one person's user id.
     * The patch writes the body at patch time, from Instagram's own target type, and a build without
     * it answers null, so nobody is pinned.
     */
    public static String key(Object target) {
        return null;
    }

    /**
     * Asked with the share sheet's list of people right before the sheet turns it into avatars.
     * Answers the list with the pinned people first, in pin order, or the same list when nobody on it
     * is pinned, while paused, before the settings are ready or when anything goes wrong. Never throws.
     */
    public static List<Object> order(List<Object> targets) {
        try {
            HookStatus.invoked(FamilyNames.SHARE_SHEET);
            if (targets == null || targets.size() < 2 || !Utils.settingsReady()) return targets;
            List<String> pins = ids(parse(Settings.SHARE_SHEET_PINS.get()), ChatAccounts.active());
            if (pins.isEmpty()) return targets;
            List<Object> arranged = first(targets, pins);
            if (arranged != targets) HookStatus.counted(FamilyNames.SHARE_SHEET, MOVED);
            return arranged;
        } catch (Throwable t) {
            HookStatus.threw(FamilyNames.SHARE_SHEET, ORDER, t);
            return targets;
        }
    }

    /**
     * [targets] with the ones whose id is in [pins] first, in the order of [pins], and the rest after
     * them as they were. The same list when none of them is there or they already lead it.
     */
    static List<Object> first(List<Object> targets, List<String> pins) {
        Map<String, Object> found = new LinkedHashMap<>();
        List<Object> rest = new ArrayList<>(targets.size());
        for (Object target : targets) {
            String id = idOf(target);
            if (id != null && pins.contains(id) && !found.containsKey(id)) {
                found.put(id, target);
            } else {
                rest.add(target);
            }
        }
        if (found.isEmpty()) return targets;
        List<Object> arranged = new ArrayList<>(targets.size());
        for (String id : pins) {
            Object target = found.get(id);
            if (target != null) arranged.add(target);
        }
        arranged.addAll(rest);
        for (int i = 0; i < arranged.size(); i++) {
            if (arranged.get(i) != targets.get(i)) return arranged;
        }
        return targets;
    }

    /**
     * A share target's id, or null when it has none: Instagram answers a number made from the
     * object itself for a target with no thread and no person, which isn't the same next time.
     */
    @Nullable
    static String idOf(Object target) {
        if (target == null) return null;
        try {
            String id = clean(keyer.keyOf(target));
            if (id == null || id.equals(String.valueOf(target.hashCode()))) return null;
            return id;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Asked each time the share sheet draws an avatar, with the avatar and the target it stands for,
     * right after Instagram set its own long press. Puts a small pin on the avatar of someone pinned,
     * and gives the avatar a long press that offers to pin or unpin it. Leaves Instagram's as it is for a target with no id, before the settings are ready,
     * while paused, or when anything goes wrong. Never throws.
     */
    public static void row(View avatar, Object target) {
        try {
            HookStatus.invoked(FamilyNames.SHARE_SHEET);
            if (avatar == null) return;
            if (!Utils.settingsReady() || HushgramPause.isPaused()) {
                PinBadge.show(avatar, false);
                return;
            }
            String id = idOf(target);
            // Instagram reuses avatars for other people, so each bind puts the pin on or takes it off.
            PinBadge.show(avatar, id != null && pinned(id));
            if (id == null) return;
            avatar.setOnLongClickListener(view -> {
                try {
                    offer(view, id);
                } catch (Throwable t) {
                    HookStatus.threw(FamilyNames.SHARE_SHEET, ROW, t);
                }
                return true;
            });
        } catch (Throwable t) {
            HookStatus.threw(FamilyNames.SHARE_SHEET, ROW, t);
        }
    }

    /** Opens the Pin or Unpin menu over [avatar] for the target with [id]. */
    private static void offer(View avatar, String id) {
        HookStatus.counted(FamilyNames.SHARE_SHEET, MENU);
        String name = nameIn(avatar);
        boolean pinned = pinned(id);
        PopupMenu menu = new PopupMenu(avatar.getContext(), avatar);
        menu.getMenu().add(Menu.NONE, 1, Menu.NONE, pinned ? L10n.t("Unpin from the top") : L10n.t("Pin to the top"));
        menu.setOnMenuItemClickListener(item -> {
            try {
                String shown = name.isEmpty() ? L10n.t("This chat") : name;
                if (pinned) {
                    if (!remove(id)) {
                        Utils.showToastShort(L10n.t("Couldn't save the change"));
                    } else {
                        PinBadge.show(avatar, false);
                        Utils.showToastShort(L10n.f("%1$s is unpinned", L10n.isolate(shown)));
                    }
                } else if (!add(id, name)) {
                    Utils.showToastShort(L10n.t("Couldn't save the change"));
                } else {
                    PinBadge.show(avatar, true);
                    Utils.showToastShort(L10n.f("%1$s is pinned. It moves to the top the next time the share sheet opens.",
                            L10n.isolate(shown)));
                }
            } catch (Throwable t) {
                HookStatus.threw(FamilyNames.SHARE_SHEET, ROW, t);
            }
            return true;
        });
        menu.show();
    }

    /** The first text an avatar shows under it, the person's or group's name, or "". */
    static String nameIn(View view) {
        if (view instanceof TextView) {
            CharSequence text = ((TextView) view).getText();
            if (view.getVisibility() == View.VISIBLE && text != null && text.toString().trim().length() > 0) {
                return field(text.toString());
            }
            return "";
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                String found = nameIn(group.getChildAt(i));
                if (!found.isEmpty()) return found;
            }
        }
        return "";
    }

    // ---------------------------------------------------------------- the list

    /** The people pinned on the account in front as chosen, paused or not, in pin order. */
    public static List<Pin> saved() {
        try {
            if (Utils.settingsReady()) return visible(parse(Settings.SHARE_SHEET_PINS.savedValue()), ChatAccounts.active());
        } catch (Throwable t) {
            HookStatus.threw(FamilyNames.SHARE_SHEET, ORDER, t);
        }
        return new ArrayList<>();
    }

    /** Whether the target with [id] is pinned on the account in front, paused or not. */
    public static boolean pinned(String id) {
        for (Pin pin : saved()) {
            if (pin.id.equals(id)) return true;
        }
        return false;
    }

    /**
     * Pins the target with [id] on the account in front, under [name], below the ones pinned before
     * it. True when it's saved or was pinned already; false, with nothing changed, before the
     * settings are read or when the list couldn't be saved.
     */
    public static boolean add(String id, @Nullable String name) {
        String clean = clean(id);
        if (clean == null) return false;
        if (pinned(clean)) return true;
        String account = ChatAccounts.active();
        return change(pins -> {
            List<Pin> changed = new ArrayList<>(pins);
            changed.add(new Pin(account == null ? "" : account, clean, field(name)));
            return changed;
        });
    }

    /** Unpins the target with [id] for the account in front, and the sheet puts it back where Instagram has it. */
    public static boolean remove(String id) {
        String clean = clean(id);
        if (clean == null) return false;
        String account = ChatAccounts.active();
        return change(pins -> {
            List<Pin> changed = new ArrayList<>(pins.size());
            for (Pin pin : pins) {
                if (!(pin.id.equals(clean) && pin.seenBy(account))) changed.add(pin);
            }
            return changed.size() == pins.size() ? pins : changed;
        });
    }

    private interface Edit {
        List<Pin> apply(List<Pin> pins);
    }

    /** Saves the list [edit] makes of the one chosen, read fresh, paused or not. True when saved or unchanged. */
    private static boolean change(Edit edit) {
        try {
            if (!Utils.settingsReady()) return false;
            List<Pin> pins = parse(Settings.SHARE_SHEET_PINS.savedValue());
            List<Pin> changed = edit.apply(pins);
            if (changed == pins) return true;
            boolean saved = Settings.SHARE_SHEET_PINS.save(format(changed));
            if (saved) Logger.printDebug(() -> "Share sheet: " + changed.size() + " pinned now");
            return saved;
        } catch (Throwable t) {
            HookStatus.threw(FamilyNames.SHARE_SHEET, ORDER, t);
            return false;
        }
    }

    /** The pins [account] sees, in pin order: its own and the ones with no account, or every one when it isn't known. */
    static List<Pin> visible(List<Pin> pins, @Nullable String account) {
        List<Pin> seen = new ArrayList<>(pins.size());
        for (Pin pin : pins) {
            if (pin.seenBy(account)) seen.add(pin);
        }
        return seen;
    }

    /** The ids of the pins [account] sees, in pin order, each once. */
    static List<String> ids(List<Pin> pins, @Nullable String account) {
        List<String> ids = new ArrayList<>();
        for (Pin pin : visible(pins, account)) {
            if (!ids.contains(pin.id)) ids.add(pin.id);
        }
        return ids;
    }

    /** The pins in [text], one a line: account, id and name, tab separated. A line with no id is skipped. Never throws. */
    static List<Pin> parse(@Nullable String text) {
        if (text == null || text.isEmpty()) return Collections.emptyList();
        List<Pin> pins = new ArrayList<>();
        for (String line : text.split("\n")) {
            String[] parts = line.split("\t", -1);
            if (parts.length < 2) continue;
            String id = clean(parts[1]);
            if (id == null) continue;
            pins.add(new Pin(parts[0].trim(), id, parts.length > 2 ? field(parts[2]) : ""));
        }
        return pins;
    }

    /** [pins] as {@link #parse} reads them. */
    static String format(List<Pin> pins) {
        StringBuilder text = new StringBuilder();
        for (Pin pin : pins) {
            if (text.length() > 0) text.append('\n');
            text.append(field(pin.account)).append('\t').append(pin.id).append('\t').append(field(pin.name));
        }
        return text.toString();
    }

    /** An id as Instagram answers it, or null for one that's empty or couldn't be a single id on the list. */
    @Nullable
    static String clean(@Nullable String id) {
        if (id == null) return null;
        String trimmed = id.trim();
        if (trimmed.isEmpty() || trimmed.indexOf('\t') >= 0 || trimmed.indexOf('\n') >= 0) return null;
        return trimmed;
    }

    /** [text] made safe for a field of a line: no tabs or line breaks, trimmed. */
    static String field(@Nullable String text) {
        if (text == null) return "";
        return text.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim();
    }

    /** Back to how a fresh start finds it. */
    static void resetForTests() {
        keyer = SharePins::key;
    }
}
