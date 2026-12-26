package com.flipframe;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.util.SparseArray;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.OverScroller;

/** Xem ảnh: vuốt ngang đổi ảnh, chụm hoặc chạm hai lần để phóng to, xoay hai ngón, kéo dọc để đóng. */
public class PhotoPager extends View {

    interface Listener {
        /** Cần ảnh này; gọi lại {@link #setPhoto} khi đọc xong. */
        void onNeedPhoto(int index);

        void onPageChanged(int index);

        void onTap();

        /** Đang kéo dọc: 0 là đứng yên, 1 là đã rời hẳn. */
        void onDrag(float progress);

        void onDismiss();
    }

    private static final int NONE = 0;
    private static final int PAN = 1;
    private static final int PAGE = 2;
    private static final int DROP = 3;

    private static final float MAX_ZOOM = 6;
    private static final float DOUBLE_TAP_ZOOM = 2.5f;
    private static final float ROTATE_START = 12; // độ, để chụm phóng to không vô tình xoay

    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final SparseArray<Bitmap> photos = new SparseArray<>();
    private final OverScroller glide;
    private final GestureDetector gestures;
    private final ScaleGestureDetector pinch;
    private final float closeSpeed = 1000 * getResources().getDisplayMetrics().density; // hất đủ mạnh mới đóng
    private final float gap = 16 * getResources().getDisplayMetrics().density;

    private Listener listener;
    private int count;
    private int index;
    private float dropY; // độ lệch khi đang kéo dọc để đóng
    private float pageX; // độ lệch khi đang vuốt sang ảnh khác
    private float zoom = 1; // 1 = vừa màn hình
    private float panX;
    private float panY;
    private float angle;

    private ValueAnimator animation;
    private int mode; // cử chỉ hiện tại đang làm gì, chọn một lần rồi giữ
    private boolean flung;
    private boolean rotating;
    private float fingerAngle;

    public PhotoPager(Context context, AttributeSet attrs) {
        super(context, attrs);
        glide = new OverScroller(context);
        gestures = new GestureDetector(context, new Gestures());
        pinch = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                if (mode != PAN) return false;
                zoomTo(Math.max(0.7f, Math.min(zoom * d.getScaleFactor(), MAX_ZOOM)), d.getFocusX(), d.getFocusY());
                return true;
            }
        });
        pinch.setQuickScaleEnabled(false); // chạm hai lần đã dùng để phóng to
    }

    void start(int count, int index, Listener listener) {
        this.count = count;
        this.index = index;
        this.listener = listener;
        loadAround();
    }

    void setPhoto(int i, Bitmap photo) {
        if (Math.abs(i - index) > 1) return; // đã vuốt đi xa
        photo.setHasMipMap(true);
        photos.put(i, photo);
        invalidate();
    }

    int index() {
        return index;
    }

    void goTo(int target) {
        finishAnimation();
        if (target == index) return;
        if (Math.abs(target - index) == 1) slide(target - index);
        else show(target);
    }

    void rotate() {
        finishAnimation();
        animateTo(1, 0, 0, Math.round(angle / 90) * 90 + 90);
    }

    private void loadAround() {
        for (int i = photos.size() - 1; i >= 0; i--) {
            if (Math.abs(photos.keyAt(i) - index) > 1) photos.removeAt(i);
        }
        for (int i : new int[]{index, index + 1, index - 1}) {
            if (i >= 0 && i < count && photos.get(i) == null) listener.onNeedPhoto(i);
        }
    }

    // ---- Vẽ

    @Override
    protected void onDraw(Canvas canvas) {
        for (int i = index - 1; i <= index + 1; i++) {
            Bitmap photo = photos.get(i);
            float x = (i - index) * (getWidth() + gap) + pageX;
            if (photo == null || Math.abs(x) >= getWidth() + gap) continue;
            boolean current = i == index;
            float turn = current ? angle : 0;
            float scale = fit(photo, turn) * (current ? zoom : 1);
            canvas.save();
            canvas.translate(getWidth() / 2f + x + (current ? panX : 0), getHeight() / 2f + (current ? panY + dropY : 0));
            canvas.rotate(turn);
            if (current) scale *= 1 - 0.3f * dropProgress(); // nhỏ dần theo tay kéo
            canvas.scale(scale, scale);
            canvas.drawBitmap(photo, -photo.getWidth() / 2f, -photo.getHeight() / 2f, paint);
            canvas.restore();
        }
    }

    private float dropProgress() {
        return Math.min(1, Math.abs(dropY) / (getHeight() * 0.6f));
    }

    private void drop(float y) {
        dropY = y;
        listener.onDrag(dropProgress());
    }

    private static float turnedWidth(Bitmap photo, float angle) {
        double a = Math.toRadians(angle);
        return (float) (photo.getWidth() * Math.abs(Math.cos(a)) + photo.getHeight() * Math.abs(Math.sin(a)));
    }

    private static float turnedHeight(Bitmap photo, float angle) {
        return turnedWidth(photo, angle + 90);
    }

    private float fit(Bitmap photo, float angle) {
        return Math.min(getWidth() / turnedWidth(photo, angle), getHeight() / turnedHeight(photo, angle));
    }

    private float maxPanX(float zoom) {
        Bitmap photo = photos.get(index);
        return photo == null ? 0 : Math.max(0, (turnedWidth(photo, angle) * fit(photo, angle) * zoom - getWidth()) / 2);
    }

    private float maxPanY(float zoom) {
        Bitmap photo = photos.get(index);
        return photo == null ? 0 : Math.max(0, (turnedHeight(photo, angle) * fit(photo, angle) * zoom - getHeight()) / 2);
    }

    private static float limit(float value, float max) {
        return Math.max(-max, Math.min(value, max));
    }

    private float zoomedPan(float pan, float focus, float size, float next) {
        float f = focus - size / 2;
        return f - (f - pan) * next / zoom;
    }

    private void zoomTo(float next, float focusX, float focusY) {
        panX = limit(zoomedPan(panX, focusX, getWidth(), next), maxPanX(next));
        panY = limit(zoomedPan(panY, focusY, getHeight(), next), maxPanY(next));
        zoom = next;
        invalidate();
    }

    // ---- Chạm

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            finishAnimation();
            glide.forceFinished(true);
            flung = rotating = false;
            mode = NONE;
        } else if (action == MotionEvent.ACTION_POINTER_DOWN && mode == NONE) {
            mode = PAN; // hai ngón: phóng to, xoay, di chuyển
        }
        pinch.onTouchEvent(event);
        turn(event, action);
        gestures.onTouchEvent(event);
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) settle();
        return true;
    }

    private void turn(MotionEvent event, int action) {
        if (event.getPointerCount() != 2 || mode != PAN) return;
        float now = (float) Math.toDegrees(Math.atan2(event.getY(1) - event.getY(0), event.getX(1) - event.getX(0)));
        if (action == MotionEvent.ACTION_POINTER_DOWN) {
            rotating = false;
            fingerAngle = now;
        } else if (action == MotionEvent.ACTION_MOVE) {
            float delta = (now - fingerAngle + 540) % 360 - 180;
            if (!rotating && Math.abs(delta) < ROTATE_START) return;
            if (rotating) angle += delta;
            rotating = true;
            fingerAngle = now;
            panX = limit(panX, maxPanX(zoom));
            panY = limit(panY, maxPanY(zoom));
            invalidate();
        }
    }

    private final class Gestures extends GestureDetector.SimpleOnGestureListener {
        @Override
        public boolean onDown(MotionEvent e) {
            return true;
        }

        @Override
        public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
            if (mode == NONE) mode = choose(dx, dy);
            if (mode == PAN) {
                panX = limit(panX - dx, maxPanX(zoom));
                panY = limit(panY - dy, maxPanY(zoom));
            } else if (mode == PAGE) {
                boolean end = (index == 0 && pageX - dx > 0) || (index == count - 1 && pageX - dx < 0);
                pageX -= end ? dx * 0.35f : dx; // hết ảnh thì kéo nặng tay
            } else {
                drop(dropY - dy);
            }
            invalidate();
            return true;
        }

        private int choose(float dx, float dy) {
            boolean sideways = Math.abs(dx) > Math.abs(dy);
            if (zoom <= 1.01f) return sideways ? PAGE : DROP;
            // Đang phóng to: chỉ sang ảnh khác khi đã chạm mép mà vẫn kéo tiếp
            boolean atEdge = Math.abs(panX - dx) > maxPanX(zoom) + 0.5f;
            return sideways && atEdge ? PAGE : PAN;
        }

        @Override
        public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
            if (mode == PAN && zoom > 1.01f && !rotating) {
                int maxX = Math.round(maxPanX(zoom));
                int maxY = Math.round(maxPanY(zoom));
                glide.fling(Math.round(panX), Math.round(panY), Math.round(vx), Math.round(vy), -maxX, maxX, -maxY, maxY);
                postInvalidateOnAnimation();
            } else if (mode == PAGE) {
                flung = pageX * vx > 0;
            } else if (mode == DROP) {
                flung = dropY * vy > 0 && Math.abs(vy) > closeSpeed;
            }
            return true;
        }

        @Override
        public boolean onDoubleTap(MotionEvent e) {
            if (zoom > 1.01f) {
                animateTo(1, 0, 0, angle);
            } else {
                animateTo(DOUBLE_TAP_ZOOM,
                        limit(zoomedPan(panX, e.getX(), getWidth(), DOUBLE_TAP_ZOOM), maxPanX(DOUBLE_TAP_ZOOM)),
                        limit(zoomedPan(panY, e.getY(), getHeight(), DOUBLE_TAP_ZOOM), maxPanY(DOUBLE_TAP_ZOOM)), angle);
            }
            return true;
        }

        @Override
        public boolean onSingleTapConfirmed(MotionEvent e) {
            listener.onTap();
            return true;
        }
    }

    @Override
    public void computeScroll() {
        if (glide.computeScrollOffset()) {
            panX = glide.getCurrX();
            panY = glide.getCurrY();
            postInvalidateOnAnimation();
        }
    }

    /** Nhấc tay: sang ảnh khác hoặc trả về chỗ cũ, và đưa góc xoay về bội số của 90°. */
    private void settle() {
        if (dropY != 0) {
            float from = dropY;
            boolean leave = flung || Math.abs(from) > getHeight() / 6f;
            float to = leave ? Math.signum(from) * getHeight() : 0;
            run(leave ? 180 : 220, t -> drop(from + (to - from) * t), () -> {
                if (leave) listener.onDismiss();
            });
        } else if (pageX != 0) {
            int step = flung || Math.abs(pageX) > getWidth() / 4f ? (pageX < 0 ? 1 : -1) : 0;
            slide(index + step >= 0 && index + step < count ? step : 0);
        } else if (rotating) {
            animateTo(1, 0, 0, Math.round(angle / 90) * 90);
        } else if (zoom < 1) {
            animateTo(1, 0, 0, angle);
        }
    }

    private void slide(int step) {
        float from = pageX;
        float to = -step * (getWidth() + gap);
        run(220, t -> pageX = from + (to - from) * t, () -> {
            pageX = 0;
            if (step == 0) return;
            show(index + step);
        });
    }

    private void show(int target) {
        index = target;
        zoom = 1;
        panX = panY = angle = 0;
        loadAround();
        listener.onPageChanged(index);
        invalidate();
    }

    private void animateTo(float toZoom, float toX, float toY, float toAngle) {
        float z = zoom, x = panX, y = panY, a = angle;
        run(250, t -> {
            zoom = z + (toZoom - z) * t;
            panX = x + (toX - x) * t;
            panY = y + (toY - y) * t;
            angle = a + (toAngle - a) * t;
        }, () -> angle %= 360);
    }

    private interface Step {
        void at(float t);
    }

    private void run(long duration, Step step, Runnable end) {
        finishAnimation();
        glide.forceFinished(true);
        ValueAnimator next = ValueAnimator.ofFloat(0, 1).setDuration(duration);
        next.setInterpolator(new DecelerateInterpolator(1.5f));
        next.addUpdateListener(a -> {
            step.at((float) a.getAnimatedValue());
            invalidate();
        });
        next.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator a) {
                animation = null;
                end.run();
                invalidate();
            }
        });
        animation = next;
        next.start();
    }

    private void finishAnimation() {
        if (animation != null) animation.end();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        finishAnimation();
        zoom = 1;
        panX = panY = pageX = 0;
    }
}
