package app.hushgram.extension.instagram.comment;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.util.Arrays;

import app.hushgram.extension.instagram.settings.FamilyNames;
import app.hushgram.extension.instagram.settings.Settings;
import app.hushgram.extension.shared.L10n;
import app.hushgram.extension.shared.Logger;
import app.hushgram.extension.shared.Utils;
import app.hushgram.extension.shared.diagnostics.HookStatus;
import app.hushgram.extension.shared.settings.HushgramPause;

/**
 * HushGram-X: a video's frame in a photo comment.
 *
 * <p>Tapping the photo button of a comment box, where Instagram offers photo comments, first grabs
 * the frame of the video on screen behind the comments. When there is one, a menu offers it beside
 * Instagram's gallery. The frame opens in {@link FrameEditor} to crop, zoom, rotate and flip, and the
 * edited photo is saved to the app's cache and handed to the comment box the way a photo picked in
 * Instagram's gallery is ({@link #attach}), so it's sent the stock way with the comment.
 *
 * <p>With the switch off, HushGram paused, no video on screen or anything thrown, the photo button
 * opens Instagram's gallery as it always does.
 */
public final class FrameComment {
    private FrameComment() {
    }

    static final String CAPTURED = "video frame grabbed for a photo comment";
    static final String ATTACHED = "video frame added to a comment";
    static final String NO_VIDEO = "photo button tapped with no video on screen";
    private static final String FAILED = "video frame comment";
    /** Where the edited frames go, in the app's cache. Only the newest few are kept. */
    private static final String FOLDER = "hushgram-x-frames";
    private static final int KEPT = 5;
    /** The longest side of the grabbed frame, so a big screen doesn't make a huge photo. */
    private static final int MAX_SIDE = 2160;

    /** Set while the gallery is opened from the menu, so the photo button's own tap goes through. */
    private static boolean passing;
    @Nullable private static volatile WeakReference<Activity> resumed;
    private static boolean watching;

    /** Stub: the patch writes this, opening Instagram's gallery from [screen], the comment screen, as its photo button does. */
    public static void openGallery(Object screen) {
    }

    /** Stub: the patch writes this, adding [medium], a gallery photo, to [screen]'s comment box. */
    public static void attach(Object screen, Object medium) {
    }

    /** Stub: the patch writes this, making Instagram's gallery photo for the file [path] at [uri], [width] by [height]. */
    @Nullable
    public static Object medium(Object uri, String path, int id, int width, int height, long millis) {
        return null;
    }

    static boolean on() {
        try {
            return Utils.settingsReady() && !HushgramPause.isPaused() && Settings.FRAME_COMMENTS.get();
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.COMMENT_PHOTO, "frame comment switch", failure);
            return false;
        }
    }

    /**
     * Injected first in the comment screen [screen]'s photo button tap. True when the tap is taken
     * over (the frame menu is up), false to let Instagram open its gallery. Never throws.
     */
    public static boolean galleryTapped(@Nullable Object screen) {
        try {
            HookStatus.invoked(FamilyNames.COMMENT_PHOTO);
            watch();
            if (screen == null || passing || !on()) return false;
            Activity activity = activity();
            if (activity == null) return false;
            View video = videoIn(activity);
            if (video == null) {
                HookStatus.counted(FamilyNames.COMMENT_PHOTO, NO_VIDEO);
                return false;
            }
            WeakReference<Object> held = new WeakReference<>(screen);
            grab(video, frame -> {
                if (frame == null) {
                    gallery(held.get());
                    return;
                }
                HookStatus.counted(FamilyNames.COMMENT_PHOTO, CAPTURED);
                offer(activity, held, frame);
            });
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.COMMENT_PHOTO, FAILED, failure);
            return false;
        }
    }

    /** Asks whether to use [frame] or Instagram's gallery for the comment on [held]'s screen. */
    private static void offer(Activity activity, WeakReference<Object> held, Bitmap frame) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        String[] choices = {L10n.t("This video's frame"), L10n.t("Photo from your gallery")};
        new AlertDialog.Builder(activity)
                .setTitle(L10n.t("Add a photo"))
                .setItems(choices, (dialog, which) -> {
                    if (which == 0) {
                        FrameEditor.open(activity, frame, edited -> {
                            if (edited != null) send(activity, held.get(), edited);
                        });
                    } else {
                        gallery(held.get());
                    }
                })
                .show();
    }

    /** Opens Instagram's gallery from [screen] with the photo button's own tap. */
    private static void gallery(@Nullable Object screen) {
        if (screen == null) return;
        passing = true;
        try {
            openGallery(screen);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.COMMENT_PHOTO, FAILED, failure);
        } finally {
            passing = false;
        }
    }

    /** Saves [photo] and adds it to [screen]'s comment box. */
    private static void send(Context context, @Nullable Object screen, Bitmap photo) {
        if (screen == null) return;
        try {
            File folder = new File(context.getCacheDir(), FOLDER);
            if (!folder.isDirectory() && !folder.mkdirs()) throw new IllegalStateException("no folder for frames");
            long now = System.currentTimeMillis();
            File file = new File(folder, "frame-" + now + ".jpg");
            try (OutputStream out = new FileOutputStream(file)) {
                if (!photo.compress(Bitmap.CompressFormat.JPEG, 92, out)) throw new IllegalStateException("frame not written");
            }
            prune(folder);
            Object medium = medium(Uri.fromFile(file), file.getAbsolutePath(), (int) (now % Integer.MAX_VALUE),
                    photo.getWidth(), photo.getHeight(), now / 1000);
            if (medium == null) throw new IllegalStateException("no gallery photo for the frame");
            attach(screen, medium);
            HookStatus.counted(FamilyNames.COMMENT_PHOTO, ATTACHED);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.COMMENT_PHOTO, FAILED, failure);
            Utils.showToastShort(L10n.t("Couldn't add the frame"));
        }
    }

    /** Deletes all but the newest {@link #KEPT} frames in [folder]. */
    private static void prune(File folder) {
        File[] files = folder.listFiles();
        if (files == null || files.length <= KEPT) return;
        Arrays.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        for (int i = KEPT; i < files.length; i++) {
            //noinspection ResultOfMethodCallIgnored
            files[i].delete();
        }
    }

    interface Grabbed {
        void done(@Nullable Bitmap frame);
    }

    /** Grabs what [video], a TextureView or SurfaceView, shows, and hands it to [then] on the main thread, or null. */
    static void grab(View video, Grabbed then) {
        Handler main = new Handler(Looper.getMainLooper());
        int width = video.getWidth();
        int height = video.getHeight();
        float shrink = Math.min(1f, MAX_SIDE / (float) Math.max(width, height));
        int w = Math.max(1, Math.round(width * shrink));
        int h = Math.max(1, Math.round(height * shrink));
        if (video instanceof TextureView) {
            Bitmap frame = ((TextureView) video).getBitmap(w, h);
            main.post(() -> then.done(frame));
            return;
        }
        SurfaceView surface = (SurfaceView) video;
        if (surface.getHolder().getSurface() == null || !surface.getHolder().getSurface().isValid()) {
            main.post(() -> then.done(null));
            return;
        }
        Bitmap frame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        PixelCopy.request(surface, frame, result -> then.done(result == PixelCopy.SUCCESS ? frame : null), main);
    }

    /** The biggest video on screen in [activity]'s window: a shown TextureView or SurfaceView, or null. */
    @Nullable
    static View videoIn(Activity activity) {
        View decor = activity.getWindow() == null ? null : activity.getWindow().peekDecorView();
        if (decor == null) return null;
        View[] best = {null};
        find(decor, best);
        return best[0];
    }

    private static void find(View view, View[] best) {
        if (view.getVisibility() != View.VISIBLE) return;
        boolean video = (view instanceof TextureView && ((TextureView) view).isAvailable()) || view instanceof SurfaceView;
        if (video && view.isShown() && view.getWidth() > 0 && view.getHeight() > 0) {
            View held = best[0];
            if (held == null || area(view) > area(held)) best[0] = view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) find(group.getChildAt(i), best);
        }
    }

    private static long area(View view) {
        return (long) view.getWidth() * view.getHeight();
    }

    /** The activity on screen: the one last resumed, else the one HushGram knows of. */
    @Nullable
    private static Activity activity() {
        WeakReference<Activity> held = resumed;
        Activity activity = held == null ? null : held.get();
        if (activity == null) activity = Utils.getActivity();
        if (activity == null) activity = unwrap(Utils.getContext());
        if (activity == null) activity = fromThread();
        return activity == null || activity.isFinishing() || activity.isDestroyed() ? null : activity;
    }

    /** The app's activity that isn't paused, from Android's own list of them, or null. */
    @Nullable
    private static Activity fromThread() {
        try {
            Class<?> type = Class.forName("android.app.ActivityThread");
            Object thread = type.getMethod("currentActivityThread").invoke(null);
            java.lang.reflect.Field list = type.getDeclaredField("mActivities");
            list.setAccessible(true);
            Object records = list.get(thread);
            if (!(records instanceof java.util.Map)) return null;
            for (Object record : ((java.util.Map<?, ?>) records).values()) {
                java.lang.reflect.Field paused = record.getClass().getDeclaredField("paused");
                paused.setAccessible(true);
                if (paused.getBoolean(record)) continue;
                java.lang.reflect.Field held = record.getClass().getDeclaredField("activity");
                held.setAccessible(true);
                Object activity = held.get(record);
                if (activity instanceof Activity) return (Activity) activity;
            }
        } catch (Throwable ignored) {
            // Not readable on this Android: the tap goes on to Instagram's gallery.
        }
        return null;
    }

    @Nullable
    private static Activity unwrap(@Nullable Context context) {
        while (context instanceof ContextWrapper) {
            if (context instanceof Activity) return (Activity) context;
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }

    /** Starts noting which activity is resumed, once. */
    private static void watch() {
        if (watching) return;
        Context context = Utils.getContext();
        Context app = context == null ? null : context.getApplicationContext();
        if (!(app instanceof Application)) return;
        watching = true;
        ((Application) app).registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityResumed(Activity activity) {
                resumed = new WeakReference<>(activity);
            }

            @Override public void onActivityCreated(Activity activity, @Nullable Bundle state) {
            }

            @Override public void onActivityStarted(Activity activity) {
            }

            @Override public void onActivityPaused(Activity activity) {
            }

            @Override public void onActivityStopped(Activity activity) {
            }

            @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) {
            }

            @Override public void onActivityDestroyed(Activity activity) {
            }
        });
        Logger.printDebug(() -> "Frame comments: watching for the resumed activity");
    }
}
