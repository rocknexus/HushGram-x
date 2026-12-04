package app.hushgram.extension.instagram.share;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import java.util.ArrayDeque;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * The small pin over the avatar of someone pinned to the top of the share sheet: a white dot with a
 * grey outline and a dark push pin, in the avatar's top right corner. It's drawn on the avatar's
 * overlay, so Instagram's layout never moves for it, and the sheet's recycled avatars get theirs
 * taken off again by {@link #show} when they're bound to someone who isn't pinned.
 */
final class PinBadge extends Drawable {
    /** The badge's width and height, and the pin's inside it, in dp. */
    private static final float SIZE_DP = 18f;
    private static final float GLYPH_DP = 12f;
    /** The push pin, drawn on a 24 by 24 grid. */
    private static final Path PIN = pin();

    /** The badge each avatar wears, found again when Instagram binds that avatar to someone else. */
    private static final Map<View, PinBadge> worn = new WeakHashMap<>();

    private final float density;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glyph = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path scaled = new Path();
    private final android.graphics.Matrix matrix = new android.graphics.Matrix();

    private PinBadge(float density) {
        this.density = density;
        fill.setColor(Color.WHITE);
        ring.setColor(0x33000000);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(Math.max(1f, density));
        glyph.setColor(0xFF262626);
    }

    /**
     * Puts the pin on [avatar] when [pinned], and takes it off otherwise. The pin goes on the round
     * picture inside it when there is one, and on [avatar] itself when not.
     */
    static void show(@Nullable View avatar, boolean pinned) {
        if (avatar == null) return;
        View host = pictureIn(avatar);
        // The picture found may change between binds; a badge left anywhere else comes off.
        PinBadge old = worn.get(avatar);
        if (old != null && (!pinned || old.host != host)) {
            if (old.host != null) old.host.getOverlay().remove(old);
            old.host = null;
            worn.remove(avatar);
            old = null;
        }
        if (!pinned || old != null) return;
        PinBadge badge = new PinBadge(host.getResources().getDisplayMetrics().density);
        badge.attach(host);
        worn.put(avatar, badge);
    }

    @Nullable private View host;

    private void attach(View view) {
        host = view;
        setBounds(0, 0, view.getWidth(), view.getHeight());
        view.getOverlay().add(this);
        view.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int left, int top, int right, int bottom,
                                       int oldLeft, int oldTop, int oldRight, int oldBottom) {
                if (host != v) {
                    v.removeOnLayoutChangeListener(this);
                    return;
                }
                setBounds(0, 0, right - left, bottom - top);
            }
        });
    }

    /** The round picture in [avatar]: the first view under it whose type is an avatar's, or [avatar]. */
    static View pictureIn(View avatar) {
        ArrayDeque<View> queue = new ArrayDeque<>();
        queue.add(avatar);
        while (!queue.isEmpty()) {
            View view = queue.poll();
            if (view != avatar && view.getClass().getName().contains("AvatarView")) return view;
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) queue.add(group.getChildAt(i));
            }
        }
        return avatar;
    }

    @Override
    public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        if (bounds.width() <= 0 || bounds.height() <= 0) return;
        float size = Math.min(SIZE_DP * density, Math.min(bounds.width(), bounds.height()) / 2f);
        float radius = size / 2f;
        float cx = bounds.right - radius;
        float cy = bounds.top + radius;
        canvas.drawCircle(cx, cy, radius, fill);
        canvas.drawCircle(cx, cy, radius - ring.getStrokeWidth() / 2f, ring);
        float glyphSize = size * GLYPH_DP / SIZE_DP;
        matrix.reset();
        matrix.setScale(glyphSize / 24f, glyphSize / 24f);
        matrix.postRotate(45f, glyphSize / 2f, glyphSize / 2f);
        matrix.postTranslate(cx - glyphSize / 2f, cy - glyphSize / 2f);
        PIN.transform(matrix, scaled);
        canvas.drawPath(scaled, glyph);
    }

    /** A push pin on a 24 by 24 grid: the head, the body that widens to its base, and the needle. */
    private static Path pin() {
        Path path = new Path();
        path.addRoundRect(new RectF(7f, 2f, 17f, 4.5f), 1.2f, 1.2f, Path.Direction.CW);
        path.moveTo(8f, 4f);
        path.lineTo(16f, 4f);
        path.lineTo(16f, 9f);
        path.quadTo(16f, 12f, 19f, 12.5f);
        path.lineTo(19f, 14.5f);
        path.lineTo(5f, 14.5f);
        path.lineTo(5f, 12.5f);
        path.quadTo(8f, 12f, 8f, 9f);
        path.close();
        path.moveTo(11.2f, 14.5f);
        path.lineTo(12.8f, 14.5f);
        path.lineTo(12.4f, 21f);
        path.lineTo(12f, 22.5f);
        path.lineTo(11.6f, 21f);
        path.close();
        return path;
    }

    @Override
    public void setAlpha(int alpha) {
        fill.setAlpha(alpha);
        glyph.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter filter) {
        glyph.setColorFilter(filter);
        invalidateSelf();
    }

    @Override
    @SuppressWarnings("deprecation")
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
