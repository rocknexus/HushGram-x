package app.hushgram.extension.instagram.settings;

import static app.hushgram.extension.instagram.settings.HushgramPreferenceFragment.category;
import static app.hushgram.extension.instagram.settings.HushgramPreferenceFragment.toggle;

import android.content.Context;
import android.preference.PreferenceCategory;
import android.preference.PreferenceScreen;

import java.util.Set;

import app.hushgram.extension.shared.L10n;

/**
 * Builds the HushGram-X features category: the settings for what HushGram-X adds on top of
 * HushGram, as FEATURES.md lists them. Each feature's rows show only when its patch is in this build.
 */
final class HushGramXCategory {
    private HushGramXCategory() { }

    static void add(HushgramPreferenceFragment page, PreferenceScreen screen, Context context, Set<PatchFamily> build) {
        // Each feature rides on the HushGram patch it's part of.
        boolean pins = build.contains(PatchFamily.SHARE_SHEET);
        boolean gifSearch = build.contains(PatchFamily.COMMENT_PHOTO) && PatchFamily.commentGifSearchInBuild();
        boolean reelMessages = build.contains(PatchFamily.CHAT_REELS);
        boolean frames = build.contains(PatchFamily.COMMENT_PHOTO) && PatchFamily.commentFrameInBuild();
        if (!pins && !gifSearch && !reelMessages && !frames) return;
        PreferenceCategory features = category(screen, L10n.t("HushGram-X features"), SettingsIcons.TOOLS,
                L10n.t("What HushGram-X adds on top of HushGram."));
        if (pins) features.addPreference(page.sharePinsRow(context));
        if (gifSearch) {
            features.addPreference(toggle(context, Settings.FIND_COMMENT_GIFS, L10n.t("Find in GIF search"),
                    L10n.t("Press and hold a comment with a GIF and pick Find in GIF search to open Instagram's GIF "
                            + "search on that GIF's name, so you can send it or one like it.")));
        }
        if (frames) {
            features.addPreference(toggle(context, Settings.FRAME_COMMENTS, L10n.t("Video frame in a photo comment"),
                    L10n.t("Tap the photo button in a comment box under a video to pick its current frame, crop, zoom "
                            + "and rotate it, and add it to your comment like a photo from your gallery.")));
        }
        if (reelMessages) {
            features.addPreference(toggle(context, Settings.SHOW_CHAT_REEL_MESSAGES, L10n.t("Show the message sent with a reel"),
                    L10n.t("A reel opened from a chat shows the message its sender wrote with it at the top. Tap it to "
                            + "read all of it, or press and hold to copy it. Turn on Swipe through a chat's reels under "
                            + "Messages to scroll through them.")));
        }
    }
}
