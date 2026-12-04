package app.hushgram.extension.instagram.comment;

import android.content.Context;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import kotlin.jvm.functions.Function0;

import app.hushgram.extension.instagram.settings.FamilyNames;
import app.hushgram.extension.instagram.settings.Settings;
import app.hushgram.extension.shared.L10n;
import app.hushgram.extension.shared.Utils;
import app.hushgram.extension.shared.diagnostics.HookStatus;
import app.hushgram.extension.shared.settings.HushgramPause;

/**
 * HushGram-X: Find in GIF search. A comment GIF's menu gets a row that opens Instagram's own GIF
 * search from the comment box, already searched for the GIF's name, so the GIF and ones like it
 * are there to send. Nothing leaves Instagram's own GIF search: the search, and the GIF you pick,
 * go the way they would if you'd typed the name yourself.
 *
 * <p>The name is the title Instagram keeps for the GIF, with Giphy's "GIF by …" ending taken off,
 * or the creator's name when the title is nothing else. {@link #open} is written by the patch: it
 * hands the comment screen the same request its own GIF suggestions make.
 */
public final class CommentGifSearch {
    private CommentGifSearch() {}

    static final String OPENED = "GIF search opened on a comment GIF";
    /** The longest search the row sends; Giphy's titles are far shorter. */
    static final int LONGEST = 80;

    interface NativeRows {
        /** The title of the GIF or sticker [comment] carries of its own, or null. */
        String title(Object comment);
        Object row(Object callback);
        Object callback(Object row);
    }

    private static final NativeRows NATIVE = new NativeRows() {
        public String title(Object comment) {
            Object gif = CommentPhoto.gifOrSticker(comment);
            Object title = gif == null ? null : CommentPhotoNative.gifTitle(gif);
            return title instanceof String ? (String) title : null;
        }
        public Object row(Object callback) { return CommentAuthorNative.newRow(callback); }
        public Object callback(Object row) { return CommentAuthorNative.callback(row); }
    };

    /**
     * Asks the comment [screen] to open Instagram's GIF search with [term] typed in. The patch writes
     * the body; a build without it does nothing.
     */
    public static void open(Object screen, String term) {
    }

    static boolean on() {
        try {
            return Utils.settingsReady() && !HushgramPause.isPaused() && Settings.FIND_COMMENT_GIFS.get();
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.COMMENT_PHOTO, "gif search switch", failure);
            return false;
        }
    }

    /** Adds Find in GIF search to a comment GIF's menu rows, or takes it off when it no longer applies. */
    public static List<?> rows(List<?> rows, Object comment, Context context) {
        return rows(rows, comment, context, NATIVE);
    }

    static List<?> rows(List<?> rows, Object comment, Context context, NativeRows nativeRows) {
        try {
            if (rows == null || context == null || comment == null) return rows;
            boolean wanted = on();
            boolean has = false;
            for (Object row : rows) {
                if (nativeRows.callback(row) instanceof SearchAction) has = true;
            }
            if (!wanted && !has) return rows;
            CommentGifReply.Selection selection = wanted ? CommentGifReply.selectionFor(comment) : null;
            String term = selection == null ? null : term(nativeRows.title(comment));
            List<Object> result = new ArrayList<>(rows.size() + 1);
            for (Object row : rows) {
                if (!(nativeRows.callback(row) instanceof SearchAction)) result.add(row);
            }
            if (term != null) {
                Object row = nativeRows.row(new SearchAction(selection, term, context));
                if (row != null) result.add(row);
            }
            return result;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.COMMENT_PHOTO, "gif search row", failure);
            return rows;
        }
    }

    /** The label [callback]'s row shows, or null when it isn't this row, for the menu's label hook. */
    @Nullable
    static String labelOf(Object callback, Context context) {
        return callback instanceof SearchAction ? L10n.t(context, "Find in GIF search") : null;
    }

    /**
     * What to search for a GIF titled [title]: the title without Giphy's "GIF by …" or "Sticker by …"
     * ending or a trailing "GIF", or the creator's name when that's all there is. Null for none.
     */
    @Nullable
    static String term(@Nullable String title) {
        if (title == null) return null;
        String text = title.replaceAll("\\s+", " ").trim();
        String creator = null;
        String lower = text.toLowerCase(Locale.ROOT);
        for (String marker : new String[] {" gif by ", " sticker by ", "gif by ", "sticker by "}) {
            int at = lower.lastIndexOf(marker);
            if (at < 0 || (!marker.startsWith(" ") && at != 0)) continue;
            creator = text.substring(at + marker.length()).trim();
            text = text.substring(0, at).trim();
            break;
        }
        for (String ending : new String[] {" gif", " sticker", " gifs", " stickers"}) {
            if (text.toLowerCase(Locale.ROOT).endsWith(ending)) {
                text = text.substring(0, text.length() - ending.length()).trim();
                break;
            }
        }
        if (text.equalsIgnoreCase("gif") || text.equalsIgnoreCase("sticker")) text = "";
        if (text.isEmpty() && creator != null) text = creator;
        if (text.isEmpty()) return null;
        return text.length() > LONGEST ? text.substring(0, LONGEST).trim() : text;
    }

    /** Opens the GIF search once Instagram's menu has gone. Instagram ignores the result. */
    public static final class SearchAction implements Function0<Object> {
        final CommentGifReply.Selection selection;
        final String term;
        final Context context;

        SearchAction(CommentGifReply.Selection selection, String term, Context context) {
            this.selection = selection;
            this.term = term;
            this.context = context;
        }

        @Override public Object invoke() {
            try {
                if (!on()) return null;
                Object screen = selection.screen.get();
                if (screen == null) {
                    Utils.showToastShort(L10n.t(context, "Couldn't open GIF search"));
                    return null;
                }
                // The menu dismisses itself after this returns: the search opens after it, not under it.
                Utils.runOnMainThread(() -> {
                    try {
                        open(screen, term);
                        HookStatus.counted(FamilyNames.COMMENT_PHOTO, OPENED);
                    } catch (Throwable failure) {
                        HookStatus.threw(FamilyNames.COMMENT_PHOTO, "gif search open", failure);
                        Utils.showToastShort(L10n.t(context, "Couldn't open GIF search"));
                    }
                });
            } catch (Throwable failure) {
                HookStatus.threw(FamilyNames.COMMENT_PHOTO, "gif search row", failure);
            }
            return null;
        }
    }
}
