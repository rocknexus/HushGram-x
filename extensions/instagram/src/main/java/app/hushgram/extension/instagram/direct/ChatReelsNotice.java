/*
 * Copyright 2026 HushGram contributors
 * https://github.com/SysAdminDoc/HushGram
 */
package app.hushgram.extension.instagram.direct;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.widget.Button;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import app.hushgram.extension.instagram.settings.FamilyNames;
import app.hushgram.extension.instagram.settings.ScreenColors;
import app.hushgram.extension.instagram.settings.Settings;
import app.hushgram.extension.shared.L10n;
import app.hushgram.extension.shared.Logger;
import app.hushgram.extension.shared.Utils;
import app.hushgram.extension.shared.diagnostics.HookStatus;
import app.hushgram.extension.shared.settings.HushgramPause;

/**
 * Helper for "Messages after a reel", under Swipe through a chat's reels (#489).
 *
 * <p>Swiping through a chat's reels, the messages the other person wrote between them went by unseen.
 * Each chat's collector goes through its messages as the chat loads, before any tap, and again on one of
 * the opener's ways in (#658). It asks {@link ChatReels#received(Object, Object, Object)}, which hands
 * each message on to {@link #note(Object, Object, Object)}: its id, time, side and reel, kept chat by
 * chat. As the viewer selects a page, the patch calls {@link #page(Object, int)} from the reply bar's
 * page select, and a banner over the viewer says when the other person sent a message after the reel
 * on screen, before the chain's next reel, in the chat the viewer was opened from. A tap on it goes Back to the chat and scrolls to that message when the
 * chat's list holds it, or just back to the chat. Nothing is ever sent.
 */
public final class ChatReelsNotice {
    /** How many of the chat's messages are kept at most. */
    static final int NOTES_KEPT = 2_000;
    /** How many times a banner looks for the viewer it goes over, {@link #TRY_MS} apart. */
    static final int SHOW_TRIES = 10;
    /** How many times a tap looks for the chat's list after Back, {@link #TRY_MS} apart. */
    static final int BACK_TRIES = 30;
    static final long TRY_MS = 100;
    /** How far below the status bar the banner sits, clear of the viewer's top row. */
    static final int TOP_DP = 64;

    static final String SHOWN = "message after a chat reel pointed out";
    /** HushGram-X: a message sent with a reel shown over it. */
    static final String SAID = "message sent with a chat reel shown";
    static final String SNAPSHOT_TAKEN = "chat's messages copied at a reel tap";
    static final String SNAPSHOT_NO_LIST = "chat's messages not copied: no list held the tapped reel";
    static final String SAID_NONE = "reel page with no message sent with it";
    static final String SAID_NO_REEL = "reel page whose reel couldn't be read";
    /** How many lines of the message sent with a reel show before a tap shows the rest. */
    static final int MESSAGE_LINES = 3;
    static final String TAPPED = "tapped a message after a chat reel";
    static final String WENT = "went back to a message after a chat reel";
    static final String NOT_ON_ROWS = "message after a chat reel not on the chat's rows";
    static final String NO_LIST = "no chat list after a chat reel's banner";
    private static final String FAILED = "chat reels message after";

    /** One of a chat's messages as the opener added it to the chain. */
    static final class Note {
        final String id;
        final long millis;
        /** Whether the viewer sent it. */
        final boolean viewer;
        /** Whether it holds a reel, and the reel's media id when that could be read. */
        final boolean reel;
        @Nullable final String media;
        /** HushGram-X: its text, or null for none. */
        @Nullable final String text;
        /** HushGram-X: its sender's user id, or null when unknown. */
        @Nullable final String sender;

        Note(String id, long millis, boolean viewer, boolean reel, @Nullable String media) {
            this(id, millis, viewer, reel, media, null);
        }

        Note(String id, long millis, boolean viewer, boolean reel, @Nullable String media, @Nullable String text) {
            this(id, millis, viewer, reel, media, text, null);
        }

        Note(String id, long millis, boolean viewer, boolean reel, @Nullable String media, @Nullable String text,
                @Nullable String sender) {
            this.id = id;
            this.millis = millis;
            this.viewer = viewer;
            this.reel = reel;
            this.media = media;
            this.text = text;
            this.sender = sender;
        }
    }

    /** One chat's messages, by id in the order they came, with the chat's collector held weakly. */
    private static final class ChatNotes {
        final WeakReference<Object> chat;
        final Map<String, Note> notes = new LinkedHashMap<String, Note>() {
            @Override protected boolean removeEldestEntry(Map.Entry<String, Note> eldest) {
                return size() > NOTES_KEPT;
            }
        };

        ChatNotes(Object chat) {
            this.chat = new WeakReference<>(chat);
        }
    }

    /** The chats whose messages are noted, the one noted from last at the end. */
    private static final List<ChatNotes> CHATS = new ArrayList<>();

    /** The bubble last tapped in a chat, whose list a tap on the banner goes back to. */
    @Nullable private static volatile WeakReference<View> bubble;
    /** The banner up, touched on the main thread. */
    @Nullable private static Banner banner;
    /** Counts page selects and taps, so a late show for an earlier page does nothing. */
    private static volatile int pages;
    @Nullable private static Handler handler;

    /** Reads a chat list's messages through the bridges this patch writes, with no need for Chat history tools. */
    static final ChatHistory.Reader READER = new ChatHistory.Reader() {
        @Override public boolean isMessage(Object candidate) {
            return ChatReelsNotice.isMessage(candidate);
        }

        @Override public String id(Object message) {
            return ChatReels.itemId(message);
        }

        @Override public String sender(Object message) {
            return null;
        }

        @Override public String text(Object message) {
            return null;
        }

        @Override public String time(Object message) {
            return timeOf(message);
        }

        @Override public String kind(Object message) {
            return null;
        }

        @Override public boolean sentByViewer(Object message) {
            return ChatReels.sentByViewer(message);
        }
    };

    private ChatReelsNotice() {
    }

    /** Whether the banner is wanted: both switches on, HushGram not paused and the settings read. */
    static boolean on() {
        return Utils.settingsReady() && !HushgramPause.isPaused() && Settings.SWIPE_CHAT_REELS.get()
                && Settings.MESSAGES_AFTER_CHAT_REELS.get();
    }

    /** HushGram-X: whether the message sent with a reel shows over it. */
    static boolean saidOn() {
        return Utils.settingsReady() && !HushgramPause.isPaused() && Settings.SHOW_CHAT_REEL_MESSAGES.get();
    }

    /** Whether the chat's messages are noted at all: for the banner, the message sent with a reel or both. */
    static boolean noting() {
        return on() || saidOn();
    }

    /**
     * Notes [message], one of the chat's messages its collector [chat] goes through, with its wrapper
     * [wrapper]: its id, time, whether the viewer sent it and the reel it holds. Nothing while the
     * switch is off, HushGram is paused or the settings aren't ready. Never throws.
     */
    static void note(@Nullable Object message, @Nullable Object wrapper, @Nullable Object chat) {
        try {
            if (message == null || chat == null || !noting()) return;
            Object reel = wrapper == null ? null : ChatReels.reel(wrapper);
            String media = reel == null ? null : ChatReels.mediaId(reel);
            // HushGram-X: on 457 the wrapper answers no reel item for any message, so the media the
            // message shares (its original_media_igid) tells which reel it holds, as ChatReels does (#738).
            if (media == null) media = sharedIn(message);
            remember(chat, ChatReels.itemId(message), ChatHistory.millis(timeOf(message)), ChatReels.isViewers(message, wrapper),
                    media != null, media, saidOn() ? textIn(message) : null);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.CHAT_REELS, FAILED, failure);
        }
    }

    /** Keeps a message of [chat], a chat's collector. One with no id or time is left out. */
    static void remember(Object chat, @Nullable String id, long millis, boolean viewer, boolean reel, @Nullable String media) {
        remember(chat, id, millis, viewer, reel, media, null);
    }

    static void remember(Object chat, @Nullable String id, long millis, boolean viewer, boolean reel, @Nullable String media,
                         @Nullable String text) {
        if (id == null || id.isEmpty() || millis <= 0) return;
        synchronized (CHATS) {
            Map<String, Note> notes = notesOf(chat).notes;
            notes.remove(id);
            notes.put(id, new Note(id, millis, viewer, reel, media, text));
        }
    }

    /** The id of the media [message] shares, or null for none or when it can't be read. */
    @Nullable
    private static String sharedIn(Object message) {
        try {
            String media = ChatReels.sharedMediaId(message);
            return media == null || media.trim().isEmpty() ? null : media.trim();
        } catch (Throwable failure) {
            return null;
        }
    }

    /** Whether [a] and [b] are the same media, by the pk before any "_" and the author's id. */
    static boolean sameMedia(@Nullable String a, @Nullable String b) {
        return a != null && b != null && ChatReels.pkOf(a).equals(ChatReels.pkOf(b));
    }

    /** [message]'s text, trimmed, or null for none or when it can't be read. */
    @Nullable
    private static String textIn(Object message) {
        try {
            String text = textOf(message);
            if (text == null) return null;
            text = text.trim();
            return text.isEmpty() ? null : text;
        } catch (Throwable failure) {
            return null;
        }
    }

    /** How long after a reel its sender's message still counts as sent with it, in ms. */
    static final long WITH_REEL_MS = 60_000;
    /** How long before a reel its sender's message counts as sent with it, in ms, for one stored first. */
    static final long BEFORE_REEL_MS = 10_000;

    /**
     * HushGram-X: the message sent with the reel [media], or null. Sharing a reel with a message puts
     * the message in the chat right after the reel, from the same person, so it's the next message
     * when that's from the reel's sender, has text and came within {@link #WITH_REEL_MS}. A reel's own
     * message with text of its own counts first. For a reel shared more than once, the last share's.
     */
    @Nullable
    static Note withReel(@Nullable String media) {
        return withReel(media, null);
    }

    /**
     * As {@link #withReel(String)}, looking first in the {@link #snapshot} of the chat's list, where the
     * reel is found by [media] or by [message], the id of the chat message it came with.
     */
    @Nullable
    static Note withReel(@Nullable String media, @Nullable String message) {
        if (media == null && message == null) return null;
        List<Note> copied = snapshot;
        Note said = copied == null ? null : pairedIn(copied, media, message);
        if (said != null) return said;
        List<Note> notes = viewersNotesSorted();
        return notes == null ? null : pairedIn(notes, media, message);
    }

    /** The message sent with the reel [media], or held by the message [message], among [notes], oldest first; or null. */
    @Nullable
    private static Note pairedIn(List<Note> notes, @Nullable String media, @Nullable String message) {
        Note said = null;
        for (int i = 0; i < notes.size(); i++) {
            Note note = notes.get(i);
            boolean ours = message != null ? message.equals(note.id) : note.reel && sameMedia(media, note.media);
            if (!ours) continue;
            if (note.text != null) {
                said = note;
                continue;
            }
            Note next = i + 1 < notes.size() ? notes.get(i + 1) : null;
            Note before = i > 0 ? notes.get(i - 1) : null;
            if (sentWith(note, next) && next.millis - note.millis <= WITH_REEL_MS) said = next;
            else if (sentWith(note, before) && note.millis - before.millis <= BEFORE_REEL_MS) said = before;
            else said = null;
        }
        return said;
    }

    /** Whether [other] could be the message sent with [reel]: a message with text, not a reel, from the reel's sender. */
    private static boolean sentWith(Note reel, @Nullable Note other) {
        if (other == null || other.reel || other.text == null) return false;
        if (reel.sender != null && other.sender != null) return reel.sender.equals(other.sender);
        return other.viewer == reel.viewer;
    }

    /** The viewer's chat's notes oldest first, or null when it has none. */
    @Nullable
    private static List<Note> viewersNotesSorted() {
        Object viewers = ChatReels.viewersChat();
        List<Note> notes;
        synchronized (CHATS) {
            ChatNotes chat = viewersNotes(viewers);
            if (chat == null || chat.notes.isEmpty()) return null;
            notes = new ArrayList<>(chat.notes.values());
        }
        Collections.sort(notes, (a, b) -> Long.compare(a.millis, b.millis));
        return notes;
    }

    /**
     * [chat]'s notes, new ones when it has none, moved to the end as the chat noted from last. Chats
     * that are gone and the oldest past {@link ChatReels#CHATS_KEPT} are let go. Guarded by {@link #CHATS}.
     */
    private static ChatNotes notesOf(Object chat) {
        ChatNotes found = null;
        for (int i = CHATS.size() - 1; i >= 0; i--) {
            Object held = CHATS.get(i).chat.get();
            if (held != null && held != chat) continue;
            ChatNotes notes = CHATS.remove(i);
            if (held != null) found = notes;
        }
        if (found == null) found = new ChatNotes(chat);
        CHATS.add(found);
        while (CHATS.size() > ChatReels.CHATS_KEPT) CHATS.remove(0);
        return found;
    }

    /**
     * The notes of the chat the viewer was opened from: the one {@link ChatReels#viewersChat()} names,
     * or the chat noted from last when it names none. Null when that chat has none. Guarded by {@link #CHATS}.
     */
    @Nullable
    private static ChatNotes viewersNotes(@Nullable Object viewers) {
        if (viewers == null) return CHATS.isEmpty() ? null : CHATS.get(CHATS.size() - 1);
        for (ChatNotes notes : CHATS) {
            if (notes.chat.get() == viewers) return notes;
        }
        return null;
    }

    /**
     * The first message the other person sent after a message holding the reel [media] and before the
     * chain's next reel, or null. The chain holds every reel of the chat, except the viewer's own while
     * "Only received reels" is on, so those and the viewer's own messages don't end the stretch. A reel
     * shared more than once is looked after at each share. Only the viewer's own chat is looked in.
     */
    @Nullable
    static Note after(@Nullable String media) {
        return after(media, null);
    }

    /** As {@link #after(String)}, passing over [shown], the message already shown with the reel. */
    @Nullable
    static Note after(@Nullable String media, @Nullable Note shown) {
        if (media == null) return null;
        Object viewers = ChatReels.viewersChat();
        List<Note> notes;
        synchronized (CHATS) {
            ChatNotes chat = viewersNotes(viewers);
            if (chat == null || chat.notes.isEmpty()) return null;
            notes = new ArrayList<>(chat.notes.values());
        }
        Collections.sort(notes, (a, b) -> Long.compare(a.millis, b.millis));
        boolean onlyReceived = Settings.ONLY_RECEIVED_CHAT_REELS.get();
        boolean past = false;
        for (Note note : notes) {
            if (note.reel) {
                if (sameMedia(media, note.media)) past = true;
                else if (!note.viewer || !onlyReceived) past = false;
            } else if (past && !note.viewer && (shown == null || !shown.id.equals(note.id))) {
                return note;
            }
        }
        return null;
    }

    /** Forgets every message, for tests. */
    static void forget() {
        synchronized (CHATS) {
            CHATS.clear();
        }
    }

    /** A tap on [view], a bubble in a chat, is about to open its media. */
    static void opened(@Nullable View view) {
        bubble = view == null ? null : new WeakReference<>(view);
        // HushGram-X: copy the chat's messages now, while its list still holds them.
        if (view != null && saidOn()) {
            snapshot = null;
            handler().post(ChatReelsNotice::takeSnapshot);
        }
    }

    /**
     * HushGram-X: the chat's messages as its list held them when a reel was last tapped there, oldest
     * first, or null before any. Kept on the phone's memory only, and replaced at the next tap.
     */
    @Nullable private static volatile List<Note> snapshot;

    /** Reads the snapshot's messages: each one's id, sender, text, time and the media it shares, in place of its kind. */
    static final ChatHistory.Reader SNAPSHOT_READER = new ChatHistory.Reader() {
        @Override public boolean isMessage(Object candidate) {
            return ChatReelsNotice.isMessage(candidate);
        }

        @Override public String id(Object message) {
            return ChatReels.itemId(message);
        }

        @Override public String sender(Object message) {
            return ChatReels.senderId(message);
        }

        @Override public String text(Object message) {
            return textIn(message);
        }

        @Override public String time(Object message) {
            return timeOf(message);
        }

        /** The id of the media the message shares, carried in the kind's place. */
        @Override public String kind(Object message) {
            return sharedIn(message);
        }

        @Override public boolean sentByViewer(Object message) {
            return ChatReels.sentByViewer(message);
        }
    };

    /** Copies the tapped chat's messages into {@link #snapshot}. Never throws. */
    static void takeSnapshot() {
        try {
            View list = chatListOfBubble();
            if (list == null) list = chatListBehindViewer();
            if (list == null) {
                HookStatus.counted(FamilyNames.CHAT_REELS, SNAPSHOT_NO_LIST);
                return;
            }
            List<ChatHistory.Entry> entries = new ChatPager.ListSource(list, SNAPSHOT_READER).entries();
            snapshot = notesOf(entries);
            int reels = 0;
            for (Note note : snapshot) if (note.reel) reels++;
            final int read = snapshot.size();
            final int held = reels;
            HookStatus.counted(FamilyNames.CHAT_REELS, SNAPSHOT_TAKEN);
            Logger.printDebug(() -> "Chat reels: copied " + read + " of the chat's messages, " + held + " sharing media");
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.CHAT_REELS, FAILED, failure);
        }
    }

    /** [entries], as {@link #SNAPSHOT_READER} read them, as notes oldest first. */
    static List<Note> notesOf(List<ChatHistory.Entry> entries) {
        List<Note> notes = new ArrayList<>();
        for (ChatHistory.Entry entry : entries) {
            if (entry.id == null) continue;
            String media = entry.kind == null || entry.kind.isEmpty() ? null : entry.kind;
            String text = entry.text == null || entry.text.trim().isEmpty() ? null : entry.text.trim();
            notes.add(new Note(entry.id, entry.millis, entry.viewer, media != null, media, text, entry.sender));
        }
        Collections.sort(notes, (a, b) -> Long.compare(a.millis, b.millis));
        return notes;
    }

    /** The chat list holding the bubble last tapped, shown or not, or null. */
    @Nullable
    private static View chatListOfBubble() {
        WeakReference<View> tapped = bubble;
        View at = tapped == null ? null : tapped.get();
        for (; at != null; at = at.getParent() instanceof View ? (View) at.getParent() : null) {
            if (ChatPager.ListSource.is(at.getClass(), ChatReelsExit.LIST_TYPE)) return at;
        }
        return null;
    }

    /**
     * The biggest chat list in the window of the chat's Reels viewer on screen, shown or not, outside
     * every Reels viewer: the chat the viewer covers. Null when there's none.
     */
    @Nullable
    private static View chatListBehindViewer() {
        View pager = ChatReelsExit.shownPager();
        Activity owner = pager == null ? null : ChatReelsExit.ownerOf(pager);
        View decor = owner == null || owner.getWindow() == null ? null : owner.getWindow().peekDecorView();
        if (decor == null) return null;
        List<View> lists = new ArrayList<>();
        collect(decor, lists);
        View best = null;
        for (View list : lists) {
            if (best == null || list.getHeight() * list.getWidth() > best.getHeight() * best.getWidth()) best = list;
        }
        return best;
    }

    /** Sets the snapshot, for tests. */
    static void snapshotForTests(@Nullable List<Note> notes) {
        snapshot = notes;
    }

    /**
     * The reply bar of a Reels viewer, [controller], selected the page at [position]: the banner shows
     * when a chat's viewer has a message from the other person after that page's reel, and goes away
     * for any other page or viewer, with the switch off, while HushGram is paused and before the
     * settings are ready. Never throws.
     */
    public static void page(@Nullable Object controller, int position) {
        try {
            HookStatus.invoked(FamilyNames.CHAT_REELS);
            String media = controller == null || position < 0 ? null : mediaAt(controller, position);
            // HushGram-X: no tap was seen in a chat, so copy the chat the viewer covers.
            if (snapshot == null && saidOn()) takeSnapshot();
            // HushGram-X: the message the reel came with, for when its media can't be matched.
            String message = controller == null || position < 0 || !saidOn() ? null : messageAt(controller, position);
            Note said = saidOn() ? withReel(media, null) : null;
            if (said == null && message != null) said = withReel(null, message);
            if (said == null && saidOn()) {
                HookStatus.counted(FamilyNames.CHAT_REELS, media == null && message == null ? SAID_NO_REEL : SAID_NONE);
            }
            point(media != null && on() ? after(media, said) : null, said);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.CHAT_REELS, FAILED, failure);
        }
    }

    /** Puts the banner up for [target] once the chat's viewer shows, or takes it down for null, unless a later page comes first. */
    static void point(@Nullable Note target) {
        point(target, null);
    }

    /** As {@link #point(Note)}, with [said], the message sent with the reel, shown over it too. */
    static void point(@Nullable Note target, @Nullable Note said) {
        int token = ++pages;
        if (target == null && said == null && banner == null) return;
        handler().post(() -> show(target, said, token, SHOW_TRIES));
    }

    /** HushGram-X: the id of the chat message the reel at [position] of [controller]'s viewer came with, or null. */
    @Nullable
    private static String messageAt(Object controller, int position) {
        try {
            if (!ChatReels.viewsChat(configOf(controller))) return null;
            Object adapter = adapterOf(controller);
            if (adapter == null || position >= ChatReels.count(adapter)) return null;
            Object item = ChatReels.item(adapter, position);
            Object info = item == null ? null : ChatReels.ownMessage(item);
            String id = info == null ? null : ChatReels.messageOf(info);
            return id == null || id.isEmpty() ? null : id;
        } catch (Throwable failure) {
            return null;
        }
    }

    /** The media id of the reel at [position] of [controller]'s viewer, when that viewer is a chat's. */
    @Nullable
    private static String mediaAt(Object controller, int position) {
        if (!ChatReels.viewsChat(configOf(controller))) return null;
        Object adapter = adapterOf(controller);
        if (adapter == null || position >= ChatReels.count(adapter)) return null;
        Object item = ChatReels.item(adapter, position);
        return item == null ? null : ChatReels.mediaId(item);
    }

    /**
     * Puts the banner for [target] over the chat's viewer on screen, or takes it down for null. Asks
     * again a few times while no chat viewer shows yet. Nothing once a later page or a tap came.
     */
    static void show(@Nullable Note target, int token, int tries) {
        show(target, null, token, tries);
    }

    static void show(@Nullable Note target, @Nullable Note said, int token, int tries) {
        try {
            if (token != pages) return;
            if (target == null && said == null) {
                hide();
                return;
            }
            View pager = ChatReelsExit.shownPager();
            Activity owner = pager == null ? null : ChatReelsExit.ownerOf(pager);
            View content = owner == null ? null : owner.findViewById(android.R.id.content);
            if (!(content instanceof FrameLayout)) {
                if (tries > 1) handler().postDelayed(() -> show(target, said, token, tries - 1), TRY_MS);
                return;
            }
            Banner up = banner;
            if (up != null && (up.content != content || up.pager.get() != pager)) {
                hide();
                up = null;
            }
            if (up == null) {
                up = new Banner(pager, (FrameLayout) content);
                banner = up;
            }
            boolean fresh = target != null && (up.target == null || !up.target.id.equals(target.id));
            up.target = target;
            up.view.setVisibility(target == null ? View.GONE : View.VISIBLE);
            up.say(said);
            up.place();
            if (fresh) HookStatus.counted(FamilyNames.CHAT_REELS, SHOWN);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.CHAT_REELS, FAILED, failure);
        }
    }

    /** Takes the banner down, on the main thread. */
    static void hide() {
        Banner up = banner;
        banner = null;
        if (up != null) up.remove();
    }

    /** The banner's view while one is up, for tests. */
    @Nullable
    static TextView shownBanner() {
        Banner up = banner;
        return up == null || up.view.getVisibility() != View.VISIBLE ? null : up.view;
    }

    /** HushGram-X: the message shown with the reel while one is up, for tests. */
    @Nullable
    static TextView shownMessage() {
        Banner up = banner;
        return up == null || up.caption.getVisibility() != View.VISIBLE ? null : up.caption;
    }

    /** A tap on the banner: Back to the chat, then to the message once the chat's list shows. */
    private static void tapped(Banner tapped) {
        try {
            Note target = tapped.target;
            View pager = tapped.pager.get();
            pages++;
            hide();
            Activity owner = pager == null ? null : ChatReelsExit.ownerOf(pager);
            if (target == null || owner == null || owner.isFinishing() || owner.isDestroyed()) return;
            HookStatus.counted(FamilyNames.CHAT_REELS, TAPPED);
            owner.onBackPressed();
            WeakReference<Activity> left = new WeakReference<>(owner);
            handler().postDelayed(() -> goTo(target, left, BACK_TRIES), TRY_MS);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.CHAT_REELS, FAILED, failure);
        }
    }

    /** Scrolls the chat's list to [target] once it shows again, asking up to [tries] times. */
    static void goTo(Note target, WeakReference<Activity> left, int tries) {
        try {
            View list = chatList(left.get());
            if (list == null) {
                if (tries > 1) handler().postDelayed(() -> goTo(target, left, tries - 1), TRY_MS);
                else HookStatus.counted(FamilyNames.CHAT_REELS, NO_LIST);
                return;
            }
            ChatPager.ListSource source = new ChatPager.ListSource(list, READER);
            int position = positionOf(source.entries(), target.id);
            if (position < 0) {
                HookStatus.counted(FamilyNames.CHAT_REELS, NOT_ON_ROWS);
                return;
            }
            source.scrollTo(position);
            HookStatus.counted(FamilyNames.CHAT_REELS, WENT);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.CHAT_REELS, FAILED, failure);
        }
    }

    /** The row of the message with [id] among [entries], or -1 when none of them is on a known row. */
    static int positionOf(@Nullable List<ChatHistory.Entry> entries, @Nullable String id) {
        if (entries == null || id == null) return -1;
        for (ChatHistory.Entry entry : entries) {
            if (entry.position >= 0 && id.equals(entry.id)) return entry.position;
        }
        return -1;
    }

    /**
     * The chat's list on screen: the list holding the bubble last tapped, else the biggest list in
     * [left]'s window, the activity the viewer was in. Never a list inside a chat's Reels viewer.
     */
    @Nullable
    static View chatList(@Nullable Activity left) {
        WeakReference<View> tapped = bubble;
        View at = tapped == null ? null : tapped.get();
        for (; at != null; at = at.getParent() instanceof View ? (View) at.getParent() : null) {
            if (ChatPager.ListSource.is(at.getClass(), ChatReelsExit.LIST_TYPE)) {
                if (usable(at)) return at;
                break;
            }
        }
        View decor = left == null || left.getWindow() == null ? null : left.getWindow().peekDecorView();
        if (decor == null) return null;
        List<View> lists = new ArrayList<>();
        collect(decor, lists);
        View best = null;
        for (View list : lists) {
            if (!usable(list)) continue;
            if (best == null || list.getHeight() * list.getWidth() > best.getHeight() * best.getWidth()) best = list;
        }
        return best;
    }

    private static void collect(View view, List<View> found) {
        if (ChatReelsExit.isChatPager(view)) return;
        if (ChatPager.ListSource.is(view.getClass(), ChatReelsExit.LIST_TYPE)) found.add(view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) collect(group.getChildAt(i), found);
        }
    }

    /** Whether [list] shows and sits outside every chat's Reels viewer. */
    private static boolean usable(View list) {
        if (!list.isShown()) return false;
        for (Object at = list; at instanceof View; at = ((View) at).getParent()) {
            if (ChatReelsExit.isChatPager((View) at)) return false;
        }
        return true;
    }

    private static Handler handler() {
        Looper main = Looper.getMainLooper();
        if (handler == null || handler.getLooper() != main) handler = new Handler(main);
        return handler;
    }

    /** Takes the banner down and forgets the bubble, for tests. */
    static void resetForTests() {
        hide();
        bubble = null;
        pages++;
        forget();
    }

    /** Stub: the patch writes this, answering [message]'s time as Instagram stores it. */
    @Nullable
    public static String timeOf(Object message) {
        return null;
    }

    /** Stub: the patch writes this, answering [message]'s text, or null for none. HushGram-X. */
    @Nullable
    public static String textOf(Object message) {
        return null;
    }

    /** Stub: the patch writes this, answering whether [candidate] is a direct message. */
    public static boolean isMessage(Object candidate) {
        return false;
    }

    /** Stub: the patch writes this, answering the ClipsViewerConfig of [controller], a viewer's reply bar. */
    @Nullable
    public static Object configOf(Object controller) {
        return null;
    }

    /** Stub: the patch writes this, answering the adapter of [controller], a viewer's reply bar. */
    @Nullable
    public static Object adapterOf(Object controller) {
        return null;
    }

    /**
     * The banner over a chat's viewer, near its top. It goes away when the viewer's pager leaves its
     * window or stops showing, and a tap on it goes back to the chat.
     */
    private static final class Banner implements View.OnAttachStateChangeListener, ViewTreeObserver.OnPreDrawListener {
        final WeakReference<View> pager;
        final FrameLayout content;
        /** Holds the message sent with the reel and, under it, the button. */
        final LinearLayout box;
        /** HushGram-X: the message sent with the reel on screen. */
        final TextView caption;
        final TextView view;
        @Nullable Note target;
        @Nullable Note said;
        boolean expanded;

        Banner(View pager, FrameLayout content) {
            this.pager = new WeakReference<>(pager);
            this.content = content;
            Context context = content.getContext();
            float density = context.getResources().getDisplayMetrics().density;
            box = new LinearLayout(context);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setGravity(Gravity.CENTER_HORIZONTAL);
            caption = message(context, density);
            box.addView(caption, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            view = new Button(context);
            view.setText(L10n.t(context, "New message after this reel"));
            ScreenColors.styleAction(view, true);
            view.setElevation(6 * density);
            view.setFocusable(true);
            view.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            view.setOnClickListener(tap -> tapped(this));
            LinearLayout.LayoutParams under = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            under.topMargin = Math.round(8 * density);
            box.addView(view, under);
            FrameLayout.LayoutParams place = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            place.leftMargin = Math.round(16 * density);
            place.rightMargin = Math.round(16 * density);
            content.addView(box, place);
            pager.addOnAttachStateChangeListener(this);
            content.getViewTreeObserver().addOnPreDrawListener(this);
        }

        /** Below the status bar by {@link #TOP_DP}, again each time, so a turned screen moves it too. */
        @SuppressWarnings("deprecation")
        void place() {
            WindowInsets insets = content.getRootWindowInsets();
            int bar = insets == null ? 0 : insets.getSystemWindowInsetTop();
            int margin = Math.round(TOP_DP * content.getResources().getDisplayMetrics().density) + bar;
            ViewGroup.LayoutParams place = box.getLayoutParams();
            if (place instanceof ViewGroup.MarginLayoutParams && ((ViewGroup.MarginLayoutParams) place).topMargin != margin) {
                ((ViewGroup.MarginLayoutParams) place).topMargin = margin;
                box.setLayoutParams(place);
            }
        }

        /** Shows [note]'s text as the message sent with the reel, or hides it for null. */
        void say(@Nullable Note note) {
            boolean same = note != null && said != null && said.id.equals(note.id);
            said = note;
            if (note == null || note.text == null) {
                caption.setVisibility(View.GONE);
                return;
            }
            if (!same) {
                expanded = false;
                caption.setMaxLines(MESSAGE_LINES);
                caption.setText(note.text);
                caption.setContentDescription(L10n.t(caption.getContext(), "Message sent with this reel") + ": " + note.text);
                HookStatus.counted(FamilyNames.CHAT_REELS, SAID);
            }
            caption.setVisibility(View.VISIBLE);
        }

        /** The card the message sent with a reel shows in: white text on a dark, rounded card. */
        private TextView message(Context context, float density) {
            TextView text = new TextView(context);
            text.setTextColor(0xFFFFFFFF);
            text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            text.setMaxLines(MESSAGE_LINES);
            text.setEllipsize(TextUtils.TruncateAt.END);
            int across = Math.round(14 * density);
            int down = Math.round(10 * density);
            text.setPadding(across, down, across, down);
            GradientDrawable card = new GradientDrawable();
            card.setColor(0xCC1C1C1E);
            card.setCornerRadius(14 * density);
            text.setBackground(card);
            text.setElevation(6 * density);
            text.setVisibility(View.GONE);
            text.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            // A tap shows all of a long message, and another folds it again; a long press copies it.
            text.setOnClickListener(tap -> {
                expanded = !expanded;
                text.setMaxLines(expanded ? Integer.MAX_VALUE : MESSAGE_LINES);
            });
            text.setOnLongClickListener(press -> {
                Note shown = said;
                if (shown == null || shown.text == null) return false;
                Utils.setClipboard(context, L10n.t(context, "Message"), shown.text);
                Utils.showToastShort(L10n.t(context, "Message copied"));
                return true;
            });
            return text;
        }

        @Override public boolean onPreDraw() {
            View at = pager.get();
            if (at == null || !at.isShown()) handler().post(this::leave);
            return true;
        }

        @Override public void onViewDetachedFromWindow(@NonNull View v) {
            handler().post(this::leave);
        }

        @Override public void onViewAttachedToWindow(@NonNull View v) { }

        /** Its viewer went away, so it goes too. */
        private void leave() {
            if (banner == this) hide();
            else remove();
        }

        void remove() {
            try {
                View at = pager.get();
                if (at != null) at.removeOnAttachStateChangeListener(this);
                ViewTreeObserver observer = content.getViewTreeObserver();
                if (observer.isAlive()) observer.removeOnPreDrawListener(this);
                if (box.getParent() instanceof ViewGroup) ((ViewGroup) box.getParent()).removeView(box);
            } catch (Throwable failure) {
                HookStatus.threw(FamilyNames.CHAT_REELS, FAILED, failure);
            }
        }
    }
}
