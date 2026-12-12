package app.hushgram.extension.instagram.comment;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import app.hushgram.extension.instagram.settings.FamilyNames;
import app.hushgram.extension.shared.L10n;
import app.hushgram.extension.shared.diagnostics.HookStatus;

/**
 * HushGram-X: a light photo editor for a video frame going into a comment. Drag the corners or edges
 * of the frame to crop, pinch to zoom and turn, drag to move, double tap to zoom in or back out. The
 * buttons turn by a quarter, flip, pick a shape for the crop and start over. Use hands the cropped
 * picture back; Cancel or Back hands back null. Nothing is saved here.
 */
final class FrameEditor {
    private FrameEditor() {
    }

    interface Done {
        void done(@Nullable Bitmap edited);
    }

    /** Opens the editor over [activity] on [frame]. [done] gets the edited picture, or null when cancelled. */
    static void open(Activity activity, Bitmap frame, Done done) {
        try {
            Dialog dialog = new Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
            CropView editor = new CropView(activity, frame);
            boolean[] answered = {false};

            LinearLayout page = new LinearLayout(activity);
            page.setOrientation(LinearLayout.VERTICAL);
            page.setBackgroundColor(Color.BLACK);

            LinearLayout top = bar(activity);
            TextView cancel = button(activity, L10n.t("Cancel"));
            TextView title = label(activity, L10n.t("Edit frame"));
            TextView use = button(activity, L10n.t("Use"));
            use.setTextColor(0xFF3897F0);
            top.addView(cancel);
            top.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            top.addView(use);

            LinearLayout tools = bar(activity);
            TextView rotate = button(activity, L10n.t("Rotate"));
            TextView flip = button(activity, L10n.t("Flip"));
            TextView shape = button(activity, L10n.t(CropView.SHAPE_NAMES[0]));
            TextView zoomIn = button(activity, "+");
            TextView zoomOut = button(activity, "−");
            TextView reset = button(activity, L10n.t("Reset"));
            for (TextView tool : new TextView[]{rotate, flip, shape, zoomOut, zoomIn, reset}) {
                tools.addView(tool, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            }

            page.addView(top, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            page.addView(editor, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            page.addView(tools, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            cancel.setOnClickListener(v -> dialog.dismiss());
            use.setOnClickListener(v -> {
                Bitmap edited = editor.export();
                answered[0] = true;
                dialog.dismiss();
                done.done(edited);
            });
            rotate.setOnClickListener(v -> editor.turnQuarter());
            flip.setOnClickListener(v -> editor.flip());
            shape.setOnClickListener(v -> shape.setText(L10n.t(editor.nextShape())));
            zoomIn.setOnClickListener(v -> editor.zoomBy(1.25f));
            zoomOut.setOnClickListener(v -> editor.zoomBy(0.8f));
            reset.setOnClickListener(v -> {
                editor.reset();
                shape.setText(L10n.t(CropView.SHAPE_NAMES[0]));
            });
            dialog.setOnDismissListener(d -> {
                if (!answered[0]) done.done(null);
            });

            dialog.setContentView(page);
            Window window = dialog.getWindow();
            if (window != null) window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            dialog.show();
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.COMMENT_PHOTO, "frame editor", failure);
            done.done(null);
        }
    }

    private static LinearLayout bar(Context context) {
        LinearLayout bar = new LinearLayout(context);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        int pad = dp(context, 8);
        bar.setPadding(pad, pad, pad, pad);
        return bar;
    }

    private static TextView button(Context context, String text) {
        TextView button = label(context, text);
        int pad = dp(context, 12);
        button.setPadding(pad, pad, pad, pad);
        button.setClickable(true);
        button.setFocusable(true);
        TypedValue ripple = new TypedValue();
        if (context.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)) {
            button.setBackgroundResource(ripple.resourceId);
        }
        return button;
    }

    private static TextView label(Context context, String text) {
        TextView label = new TextView(context);
        label.setText(text);
        label.setTextColor(Color.WHITE);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        label.setGravity(Gravity.CENTER);
        label.setSingleLine(true);
        return label;
    }

    static int dp(Context context, float dp) {
        return Math.round(dp * context.getResources().getDisplayMetrics().density);
    }

    /**
     * The picture under a crop frame. The picture moves under [image], a matrix from its pixels to the
     * view; the crop frame [crop] sits in view coordinates. What's inside the frame is what's used.
     */
    @SuppressLint("ViewConstructor")
    static final class CropView extends View {
        static final String[] SHAPE_NAMES = {"Free", "Square", "4:5", "16:9", "9:16"};
        private static final float[] SHAPES = {0f, 1f, 4f / 5f, 16f / 9f, 9f / 16f};
        /** The longest side of the picture Use hands back. */
        private static final int MAX_SIDE = 2048;
        private static final float MIN_ZOOM = 0.2f;
        private static final float MAX_ZOOM = 12f;

        private final Bitmap source;
        private final Matrix image = new Matrix();
        private final RectF crop = new RectF();
        private final Paint picture = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        private final Paint dim = new Paint();
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint handle = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float touch;
        private final float minCrop;
        private final float margin;
        private int shape;
        private boolean laidOut;

        // Gesture state.
        private int dragging; // which crop edges move: bits LEFT, TOP, RIGHT, BOTTOM; 0 moves the picture
        private float lastX, lastY;
        private float lastSpan, lastAngle, lastMidX, lastMidY;
        private boolean twoFingers;
        private long lastTap;
        private float tapX, tapY;

        private static final int LEFT = 1, TOP = 2, RIGHT = 4, BOTTOM = 8;

        CropView(Context context, Bitmap source) {
            super(context);
            this.source = source;
            touch = dp(context, 28);
            minCrop = dp(context, 56);
            margin = dp(context, 20);
            dim.setColor(0xAA000000);
            line.setColor(Color.WHITE);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(dp(context, 2));
            grid.setColor(0x66FFFFFF);
            grid.setStrokeWidth(dp(context, 1));
            handle.setColor(Color.WHITE);
            handle.setStrokeWidth(dp(context, 4));
            handle.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            super.onSizeChanged(w, h, oldW, oldH);
            if (w > 0 && h > 0 && !laidOut) {
                laidOut = true;
                reset();
            }
        }

        /** Fits the picture in the view, unturned and unflipped, with the crop frame around all of it. */
        void reset() {
            shape = 0;
            image.reset();
            float room = Math.min((getWidth() - 2 * margin) / source.getWidth(), (getHeight() - 2 * margin) / source.getHeight());
            image.postScale(room, room);
            image.postTranslate((getWidth() - source.getWidth() * room) / 2f, (getHeight() - source.getHeight() * room) / 2f);
            crop.set(pictureBounds());
            invalidate();
        }

        /** Where the picture's corners land in the view, as the smallest box around them. */
        private RectF pictureBounds() {
            RectF bounds = new RectF(0, 0, source.getWidth(), source.getHeight());
            image.mapRect(bounds);
            return bounds;
        }

        /** Turns the picture and the crop frame a quarter turn clockwise around the frame's centre. */
        void turnQuarter() {
            float cx = crop.centerX(), cy = crop.centerY();
            image.postRotate(90, cx, cy);
            float w = crop.width(), h = crop.height();
            crop.set(cx - h / 2f, cy - w / 2f, cx + h / 2f, cy + w / 2f);
            fitCropInView();
            invalidate();
        }

        /** Mirrors the picture left to right around the crop frame's centre. */
        void flip() {
            image.postScale(-1, 1, crop.centerX(), crop.centerY());
            invalidate();
        }

        /** Zooms the picture by [factor] around the crop frame's centre. */
        void zoomBy(float factor) {
            scaleAround(factor, crop.centerX(), crop.centerY());
            invalidate();
        }

        /** Moves on to the next crop shape and fits the frame to it. Answers the shape's name. */
        String nextShape() {
            shape = (shape + 1) % SHAPES.length;
            applyShape();
            invalidate();
            return SHAPE_NAMES[shape];
        }

        private void applyShape() {
            float ratio = SHAPES[shape];
            if (ratio <= 0) return;
            float cx = crop.centerX(), cy = crop.centerY();
            float maxW = getWidth() - 2 * margin, maxH = getHeight() - 2 * margin;
            float area = Math.max(crop.width() * crop.height(), minCrop * minCrop);
            float w = (float) Math.sqrt(area * ratio), h = w / ratio;
            float fit = Math.min(1f, Math.min(maxW / w, maxH / h));
            w *= fit;
            h *= fit;
            crop.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f);
            fitCropInView();
        }

        /** Slides the crop frame back inside the view, shrinking it when it's bigger. */
        private void fitCropInView() {
            float maxW = getWidth() - 2 * margin, maxH = getHeight() - 2 * margin;
            if (crop.width() > maxW || crop.height() > maxH) {
                float shrink = Math.min(maxW / crop.width(), maxH / crop.height());
                float cx = crop.centerX(), cy = crop.centerY();
                float w = crop.width() * shrink, h = crop.height() * shrink;
                crop.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f);
            }
            float dx = 0, dy = 0;
            if (crop.left < margin) dx = margin - crop.left;
            else if (crop.right > getWidth() - margin) dx = getWidth() - margin - crop.right;
            if (crop.top < margin) dy = margin - crop.top;
            else if (crop.bottom > getHeight() - margin) dy = getHeight() - margin - crop.bottom;
            crop.offset(dx, dy);
        }

        private float zoom() {
            float[] v = new float[9];
            image.getValues(v);
            return (float) Math.hypot(v[Matrix.MSCALE_X], v[Matrix.MSKEW_Y]);
        }

        private void scaleAround(float factor, float x, float y) {
            float now = zoom();
            float base = baseZoom();
            float wanted = Math.max(base * MIN_ZOOM, Math.min(base * MAX_ZOOM, now * factor));
            image.postScale(wanted / now, wanted / now, x, y);
        }

        /** The zoom at which the whole picture fits the view. */
        private float baseZoom() {
            return Math.min((getWidth() - 2 * margin) / source.getWidth(), (getHeight() - 2 * margin) / source.getHeight());
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.drawColor(Color.BLACK);
            canvas.drawBitmap(source, image, picture);
            // Dim everything outside the crop frame.
            canvas.drawRect(0, 0, getWidth(), crop.top, dim);
            canvas.drawRect(0, crop.bottom, getWidth(), getHeight(), dim);
            canvas.drawRect(0, crop.top, crop.left, crop.bottom, dim);
            canvas.drawRect(crop.right, crop.top, getWidth(), crop.bottom, dim);
            // Thirds.
            for (int i = 1; i < 3; i++) {
                float x = crop.left + crop.width() * i / 3f;
                float y = crop.top + crop.height() * i / 3f;
                canvas.drawLine(x, crop.top, x, crop.bottom, grid);
                canvas.drawLine(crop.left, y, crop.right, y, grid);
            }
            canvas.drawRect(crop, line);
            float arm = Math.min(dp(getContext(), 18), Math.min(crop.width(), crop.height()) / 3f);
            corner(canvas, crop.left, crop.top, arm, arm);
            corner(canvas, crop.right, crop.top, -arm, arm);
            corner(canvas, crop.left, crop.bottom, arm, -arm);
            corner(canvas, crop.right, crop.bottom, -arm, -arm);
        }

        private void corner(Canvas canvas, float x, float y, float dx, float dy) {
            canvas.drawLine(x, y, x + dx, y, handle);
            canvas.drawLine(x, y, x, y + dy, handle);
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    twoFingers = false;
                    lastX = event.getX();
                    lastY = event.getY();
                    dragging = edgesAt(lastX, lastY);
                    return true;
                case MotionEvent.ACTION_POINTER_DOWN:
                    if (event.getPointerCount() >= 2) {
                        twoFingers = true;
                        dragging = 0;
                        startPinch(event);
                    }
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (twoFingers && event.getPointerCount() >= 2) pinch(event);
                    else if (!twoFingers) drag(event.getX(), event.getY());
                    invalidate();
                    return true;
                case MotionEvent.ACTION_POINTER_UP:
                    if (event.getPointerCount() - 1 >= 2) startPinch(event);
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!twoFingers && dragging == 0) maybeDoubleTap(event);
                    dragging = 0;
                    twoFingers = false;
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    dragging = 0;
                    twoFingers = false;
                    return true;
                default:
                    return super.onTouchEvent(event);
            }
        }

        /** Which crop edges a touch at ([x], [y]) grabs, 0 for none (it moves the picture). */
        private int edgesAt(float x, float y) {
            boolean inY = y > crop.top - touch && y < crop.bottom + touch;
            boolean inX = x > crop.left - touch && x < crop.right + touch;
            int edges = 0;
            if (inY && Math.abs(x - crop.left) < touch) edges |= LEFT;
            else if (inY && Math.abs(x - crop.right) < touch) edges |= RIGHT;
            if (inX && Math.abs(y - crop.top) < touch) edges |= TOP;
            else if (inX && Math.abs(y - crop.bottom) < touch) edges |= BOTTOM;
            return edges;
        }

        private void drag(float x, float y) {
            float dx = x - lastX, dy = y - lastY;
            lastX = x;
            lastY = y;
            if (dragging == 0) {
                image.postTranslate(dx, dy);
                return;
            }
            float left = crop.left, top = crop.top, right = crop.right, bottom = crop.bottom;
            if ((dragging & LEFT) != 0) left = clamp(left + dx, margin, right - minCrop);
            if ((dragging & RIGHT) != 0) right = clamp(right + dx, left + minCrop, getWidth() - margin);
            if ((dragging & TOP) != 0) top = clamp(top + dy, margin, bottom - minCrop);
            if ((dragging & BOTTOM) != 0) bottom = clamp(bottom + dy, top + minCrop, getHeight() - margin);
            float ratio = SHAPES[shape];
            if (ratio > 0) {
                // Keep the shape: the width leads, the height follows from the opposite edge.
                float w = right - left;
                float h = w / ratio;
                if ((dragging & TOP) != 0) top = bottom - h;
                else bottom = top + h;
                if (top < margin || bottom > getHeight() - margin) return;
            }
            crop.set(left, top, right, bottom);
        }

        private static float clamp(float value, float low, float high) {
            return Math.max(low, Math.min(high, value));
        }

        private void startPinch(MotionEvent event) {
            lastSpan = span(event);
            lastAngle = angle(event);
            lastMidX = (event.getX(0) + event.getX(1)) / 2f;
            lastMidY = (event.getY(0) + event.getY(1)) / 2f;
        }

        private void pinch(MotionEvent event) {
            float span = span(event), angle = angle(event);
            float midX = (event.getX(0) + event.getX(1)) / 2f, midY = (event.getY(0) + event.getY(1)) / 2f;
            if (lastSpan > 0 && span > 0) scaleAround(span / lastSpan, midX, midY);
            image.postRotate(angle - lastAngle, midX, midY);
            image.postTranslate(midX - lastMidX, midY - lastMidY);
            lastSpan = span;
            lastAngle = angle;
            lastMidX = midX;
            lastMidY = midY;
        }

        private static float span(MotionEvent event) {
            return (float) Math.hypot(event.getX(1) - event.getX(0), event.getY(1) - event.getY(0));
        }

        private static float angle(MotionEvent event) {
            return (float) Math.toDegrees(Math.atan2(event.getY(1) - event.getY(0), event.getX(1) - event.getX(0)));
        }

        /** A second quick tap near the first zooms in there, or back to the fitted size when already zoomed. */
        private void maybeDoubleTap(MotionEvent event) {
            long now = event.getEventTime();
            float x = event.getX(), y = event.getY();
            if (now - lastTap < 300 && Math.hypot(x - tapX, y - tapY) < touch) {
                float base = baseZoom();
                if (zoom() > base * 1.5f) scaleAround(base / zoom(), x, y);
                else scaleAround(2.5f, x, y);
                lastTap = 0;
                invalidate();
                return;
            }
            lastTap = now;
            tapX = x;
            tapY = y;
        }

        /** What's inside the crop frame as a new picture, at the frame's own detail, up to {@link #MAX_SIDE}. */
        Bitmap export() {
            float detail = 1f / zoom();
            float w = crop.width() * detail, h = crop.height() * detail;
            float cap = Math.min(1f, MAX_SIDE / Math.max(w, h));
            int outW = Math.max(1, Math.round(w * cap)), outH = Math.max(1, Math.round(h * cap));
            Bitmap out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(out);
            canvas.drawColor(Color.BLACK);
            canvas.scale(outW / crop.width(), outH / crop.height());
            canvas.translate(-crop.left, -crop.top);
            canvas.drawBitmap(source, image, picture);
            return out;
        }
    }
}
