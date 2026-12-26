package com.flipframe

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context

/**
 * The sizes offered when adding a widget. Android cannot pin a widget at a chosen size, so each size is its
 * own widget type; apart from the initial size they are identical.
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
        /** Ids of all placed widgets, whatever their size. */
        fun placedIds(context: Context): IntArray {
            val manager = AppWidgetManager.getInstance(context)
            return entries.flatMap { manager.getAppWidgetIds(it.component(context)).asList() }.toIntArray()
        }
    }
}
