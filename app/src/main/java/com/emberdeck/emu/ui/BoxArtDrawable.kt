package com.emberdeck.emu.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import kotlin.math.max
import kotlin.math.min

/** The whole box, in front of a blurred and darkened copy that fills the rest of the card. */
class BoxArtDrawable(private val art: Bitmap) : Drawable() {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    // Blown up from a few pixels, a picture turns into soft patches of its colours
    private val blurred = Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(art, 24, 24, true), 6, 6, true)

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        canvas.save()
        canvas.clipRect(b)
        canvas.drawBitmap(blurred, null, placed(max(b.width() / art.width.toFloat(), b.height() / art.height.toFloat()) * 1.2f), paint)
        canvas.drawColor(0x66000000)
        val margin = b.height() * 0.06f
        val place = placed(min((b.width() - 2 * margin) / art.width, (b.height() - 2 * margin) / art.height))
        paint.setShadowLayer(margin, 0f, margin / 3, 0x99000000.toInt())
        canvas.drawRect(place, paint)
        paint.clearShadowLayer()
        canvas.drawBitmap(art, null, place, paint)
        canvas.restore()
    }

    private fun placed(scale: Float) = RectF(0f, 0f, art.width * scale, art.height * scale).apply {
        offset(bounds.exactCenterX() - width() / 2, bounds.exactCenterY() - height() / 2)
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}
