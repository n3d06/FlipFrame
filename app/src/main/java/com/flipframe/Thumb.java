package com.flipframe;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Shader;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;

/** Ảnh nhỏ bo góc, có viền khi được chọn. Dùng chung cho trình xem và trình sửa. */
final class Thumb {

    private Thumb() { }

    static ImageView add(LinearLayout strip, String key, int position, int sizeDp) {
        Context context = strip.getContext();
        float density = context.getResources().getDisplayMetrics().density;
        ImageView thumb = new ImageView(context);
        thumb.setTag(key);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumb.setBackgroundResource(R.drawable.thumb);
        thumb.setForeground(context.getDrawable(R.drawable.thumb_border));
        thumb.setClipToOutline(true);
        thumb.setContentDescription(context.getString(R.string.photo_position, position + 1));
        int size = Math.round(sizeDp * density);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(size, size);
        params.setMarginEnd(Math.round(8 * density));
        strip.addView(thumb, position, params);
        return thumb;
    }

    /** Bản sao đi theo ngón tay khi kéo. Bản mặc định của Android bỏ mất phần bo góc. */
    static View.DragShadowBuilder shadow(View thumb) {
        Bitmap copy = Bitmap.createBitmap(thumb.getWidth(), thumb.getHeight(), Bitmap.Config.ARGB_8888);
        thumb.draw(new Canvas(copy));
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setShader(new BitmapShader(copy, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        float radius = 12 * thumb.getResources().getDisplayMetrics().density; // như thumb.xml
        return new View.DragShadowBuilder(thumb) {
            @Override
            public void onDrawShadow(Canvas canvas) {
                canvas.drawRoundRect(0, 0, copy.getWidth(), copy.getHeight(), radius, radius, paint);
            }
        };
    }

    /** Đánh dấu ảnh đang chọn và cuộn dải để nhìn thấy nó. */
    static void select(LinearLayout strip, String key) {
        for (int i = 0; i < strip.getChildCount(); i++) {
            View thumb = strip.getChildAt(i);
            boolean selected = key.equals(thumb.getTag());
            thumb.setSelected(selected);
            if (selected) {
                View scroll = (View) strip.getParent();
                scroll.post(() -> scroll.scrollTo(
                        Math.max(0, thumb.getLeft() - (scroll.getWidth() - thumb.getWidth()) / 2), 0));
            }
        }
    }
}
