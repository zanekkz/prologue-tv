package dev.prologue.v2.ui

import android.graphics.Bitmap

internal fun logoWidth(ratio: Float, availableWidth: Float, availableHeight: Float): Float {
    val targetHeight = 64f + 32f * ((3.8f - ratio) / 2.8f).coerceIn(0f, 1f)
    return minOf(availableWidth, minOf(targetHeight, availableHeight) * ratio)
}

internal fun trimLogoPadding(bitmap: Bitmap): Bitmap? {
    if (!bitmap.hasAlpha()) return bitmap
    val width = bitmap.width
    val height = bitmap.height
    val row = IntArray(width)
    var left = width
    var top = height
    var right = 0
    var bottom = 0
    for (y in 0 until height) {
        bitmap.getPixels(row, 0, width, 0, y, width, 1)
        for (x in row.indices) {
            if (row[x] ushr 24 == 0) continue
            left = minOf(left, x)
            right = maxOf(right, x + 1)
            top = minOf(top, y)
            bottom = y + 1
        }
    }
    if (right <= left || bottom <= top) return null
    if (left == 0 && top == 0 && right == width && bottom == height) return bitmap
    return Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top)
}
