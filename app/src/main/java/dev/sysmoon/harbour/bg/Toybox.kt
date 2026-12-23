package dev.sysmoon.harbour.bg

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import dev.sysmoon.harbour.core.Toy
import dev.sysmoon.harbour.core.Toys
import dev.sysmoon.harbour.link.Art
import dev.sysmoon.harbour.ui.Shade

/** The scenes drawn for a child's screen. They come with the app, so there is nothing to download and nothing to wait for. */
class Toybox(context: Context) {
    private val assets = context.applicationContext.assets
    val all: List<Toy> by lazy { Toys.list(assets.open("$BOX/list.txt").use { it.reader().readText() }) }

    /** The scene, and the same scene as seen through glass. Takes a moment, so not on the main thread. */
    fun open(toy: Toy, w: Int, h: Int): Pair<Bitmap, Bitmap?> {
        val file = "$BOX/${toy.name}.webp"
        val picture = ImageDecoder.decodeBitmap(ImageDecoder.createSource(assets, file)) { d, info, _ ->
            if (info.size.width != w || info.size.height != h) d.setTargetSize(w, h)
        }
        val small = assets.open(file).use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 4 }) }
        return picture to runCatching { small?.let { Art.frosted(it, Shade.SOFT) } }.getOrNull()
    }

    private companion object { const val BOX = "scenes" }
}
