package com.flipframe;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

/** Kéo và chụm hai ngón để căn ảnh trong khung đúng tỉ lệ của widget. */
public class CropView extends View {

    private static final float MAX_ZOOM = 8;

    private final Paint photoPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint shade = new Paint();
    private final Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint grid = new Paint();
    private final Path outside = new Path();
    private final RectF frame = new RectF();
    private final Matrix matrix = new Matrix();
    private final GestureDetector drag;
    private final ScaleGestureDetector pinch;
    private final float density = getResources().getDisplayMetrics().density;

    private Bitmap photo;
    private PhotoStore.Crop initial;
    private Runnable onEdit = () -> { };
    private boolean touching;
    private float aspect = 1;
    private float scale;
    private float x; // vị trí ảnh so với góc khung
    private float y;

    public CropView(Context context, AttributeSet attrs) {
        super(context, attrs);
        shade.setColor(0xA6000000);
        border.setStyle(Paint.Style.STROKE);
        border.setStrokeWidth(1.5f * density);
        border.setColor(0xFFFFFFFF);
        grid.setColor(0x80FFFFFF);
        grid.setStrokeWidth(density);
        drag = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
                place(scale, x - dx, y - dy);
                onEdit.run();
                return true;
            }
        });
        pinch = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                float next = Math.max(cover(), Math.min(scale * d.getScaleFactor(), cover() * MAX_ZOOM));
                float k = next / scale;
                float fx = d.getFocusX() - frame.left;
                float fy = d.getFocusY() - frame.top;
                place(next, fx - (fx - x) * k, fy - (fy - y) * k);
                onEdit.run();
                return true;
            }
        });
    }

    void setOnEdit(Runnable onEdit) {
        this.onEdit = onEdit;
    }

    void setPhoto(Bitmap photo, PhotoStore.Crop crop, float aspect) {
        this.photo = photo;
        this.initial = crop;
        this.aspect = aspect;
        reset();
        invalidate();
    }

    PhotoStore.Crop crop() {
        float w = photo.getWidth() * scale;
        float h = photo.getHeight() * scale;
        return new PhotoStore.Crop((frame.width() / 2 - x) / w, (frame.height() / 2 - y) / h, frame.width() / w, initial.turn);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        reset();
    }

    private void reset() {
        if (photo == null || getWidth() == 0) return;
        float margin = 28 * density;
        float w = Math.min(getWidth() - 2 * margin, (getHeight() - 2 * margin) * aspect);
        float h = w / aspect;
        frame.set((getWidth() - w) / 2, (getHeight() - h) / 2, (getWidth() + w) / 2, (getHeight() + h) / 2);
        outside.reset();
        outside.setFillType(Path.FillType.EVEN_ODD);
        outside.addRect(0, 0, getWidth(), getHeight(), Path.Direction.CW);
        outside.addRoundRect(frame, 24 * density, 24 * density, Path.Direction.CW);
        float s = Math.max(cover(), w / (initial.width * photo.getWidth()));
        place(s, w / 2 - initial.centerX * photo.getWidth() * s, h / 2 - initial.centerY * photo.getHeight() * s);
    }

    private float cover() {
        return Math.max(frame.width() / photo.getWidth(), frame.height() / photo.getHeight());
    }

    private void place(float scale, float x, float y) {
        this.scale = scale;
        this.x = PhotoStore.clamp(x, frame.width() - photo.getWidth() * scale);
        this.y = PhotoStore.clamp(y, frame.height() - photo.getHeight() * scale);
        invalidate();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (photo == null) return false;
        pinch.onTouchEvent(event);
        drag.onTouchEvent(event);
        int action = event.getActionMasked();
        touching = action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL;
        invalidate();
        return true;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (photo == null) return;
        matrix.setScale(scale, scale);
        matrix.postTranslate(frame.left + x, frame.top + y);
        canvas.drawBitmap(photo, matrix, photoPaint);
        canvas.drawPath(outside, shade);
        if (touching) {
            for (int i = 1; i < 3; i++) {
                float gx = frame.left + frame.width() * i / 3;
                float gy = frame.top + frame.height() * i / 3;
                canvas.drawLine(gx, frame.top, gx, frame.bottom, grid);
                canvas.drawLine(frame.left, gy, frame.right, gy, grid);
            }
        }
        canvas.drawRoundRect(frame, 24 * density, 24 * density, border);
    }
}
