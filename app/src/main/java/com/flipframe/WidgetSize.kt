package com.flipframe

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context

/**
 * Các cỡ khi thêm widget. Android không cho chọn cỡ lúc ghim, nên mỗi cỡ là một loại widget riêng;
 * ngoài cỡ ban đầu thì chúng giống hệt nhau.
 */
enum class WidgetSize(
    val columns: Int,
    val rows: Int,
    private val provider: Class<out PhotoWidget>,
) {
    SMALL(2, 2, PhotoWidget::class.java),
    TALL(2, 3, TallPhotoWidget::class.java),
    WIDE(4, 2, WidePhotoWidget::class.java),
    LARGE(4, 4, LargePhotoWidget::class.java);

    fun component(context: Context) = ComponentName(context, provider)

    companion object {
        /** Mã mọi widget đang đặt, không kể cỡ. */
        fun placedIds(context: Context): IntArray {
            val manager = AppWidgetManager.getInstance(context)
            return entries.flatMap { manager.getAppWidgetIds(it.component(context)).asList() }.toIntArray()
        }
    }
}
