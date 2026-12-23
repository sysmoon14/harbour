package dev.sysmoon.harbour.bg

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import dev.sysmoon.harbour.core.Toy
import dev.sysmoon.harbour.core.Toys
import dev.sysmoon.harbour.link.Art

/** The scenes drawn for a child's screen. They come with the app, so there is nothing to download and nothing to wait for. */
class Toybox(context: Context) {
    private val assets = context.applicationContext.assets
    val all: List<Toy> by lazy { Toys.list(assets.open("$BOX/list.txt").use { it.reader().readText() }) }

    class Set(val back: Bitmap, val frosted: Bitmap?, val cast: Cast)

    /** Takes a moment, so not on the main thread. */
    fun open(toy: Toy, w: Int, h: Int): Set {
        val back = ImageDecoder.decodeBitmap(ImageDecoder.createSource(assets, "$BOX/${toy.name}.webp")) { d, info, _ ->
            if (info.size.width != w || info.size.height != h) d.setTargetSize(w, h)
        }
        val friend = part(toy.name + "-friend")
        val front = if (toy.hasFront) part(toy.name + "-front") else null
        // Glass shows the character too, so the two are put together small.
        val stamp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val c = Canvas(stamp)
        val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
        val small = assets.open("$BOX/${toy.name}.webp").use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 4 }) }
        small?.let { c.drawBitmap(it, null, Rect(0, 0, W, H), smooth) }
        c.scale(W / 1920f, H / 1080f)
        fun put(b: Bitmap, x: Int, y: Int) = c.drawBitmap(b, null, RectF(x.toFloat(), y.toFloat(), x + b.width.toFloat(), y + b.height.toFloat()), smooth)
        put(friend, toy.friendX, toy.friendY)
        front?.let { put(it, toy.frontX, toy.frontY) }
        return Set(back, runCatching { Art.frosted(stamp) }.getOrNull(), Cast(friend, toy.friendX, toy.friendY, front, toy.frontX, toy.frontY))
    }

    private fun part(name: String): Bitmap = assets.open("$BOX/$name.webp").use { checkNotNull(BitmapFactory.decodeStream(it)) { name } }

    private companion object {
        const val BOX = "scenes"
        const val W = 192
        const val H = 108
    }
}
