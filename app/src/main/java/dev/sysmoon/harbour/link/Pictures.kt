package dev.sysmoon.harbour.link

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.util.LruCache
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.AppRow
import dev.sysmoon.harbour.core.Blur
import dev.sysmoon.harbour.core.Aim
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Face
import dev.sysmoon.harbour.bg.Framed
import dev.sysmoon.harbour.core.Fit
import dev.sysmoon.harbour.core.Marks
import dev.sysmoon.harbour.core.MatchCards
import dev.sysmoon.harbour.core.Row
import dev.sysmoon.harbour.core.Steam
import dev.sysmoon.harbour.core.Timings
import dev.sysmoon.harbour.tv.net.Detour
import dev.sysmoon.harbour.ui.Drawn
import dev.sysmoon.harbour.ui.Kit
import dev.sysmoon.harbour.ui.Scrim
import dev.sysmoon.harbour.ui.Shade
import dev.sysmoon.harbour.ui.Pictures
import dev.sysmoon.harbour.core.Wanted
import dev.sysmoon.harbour.ui.CardArt
import dev.sysmoon.harbour.ui.CardShape
import dev.sysmoon.harbour.ui.Cut
import dev.sysmoon.harbour.ui.Posters
import dev.sysmoon.harbour.ui.Shot
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Card pictures, title lettering and faces: made ready once at the size they are
 * drawn, kept in graphics memory, and stored on disk. Whatever goes on a card is
 * put together here, so on screen each card is a single picture.
 */
class Art(context: Context) : Pictures {
    private val dir = File(context.cacheDir, "art")
    private val memory = object : LruCache<String, Drawn>(32 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Drawn) = value.bitmap.allocationByteCount
    }
    /** Posters, a couple of screens of them. Going through the library mustn't cost the home screen its own pictures, here or on disk. */
    private val tall = object : LruCache<String, Bitmap>(20 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    private val posters = File(context.cacheDir, "posters")
    private val asked = HashSet<String>()
    private val failed = HashSet<String>()

    private val ready = File(context.cacheDir, "ready")
    /** How long a picture takes from being wanted to being there, in milliseconds. */
    val waits = Timings()

    override fun card(card: Card): Drawn? = load(card.picture) {
        when (card.kind) {
            // One being looked at in an icon pack isn't kept: there are thousands, and they are quick to draw.
            CardKind.APP -> if (card.id == card.art) runCatching { Drawn(fast(worn(card.art)), named = true) }.getOrNull() else (if (card.art.isEmpty()) null else runCatching { once(card.picture) { Drawn(fast(worn(card.art)), named = true) } }.getOrNull()) ?: banner(card.target)?.let { Drawn(it, named = true) }
            CardKind.CHANNEL -> try { once(card.picture + " on its card") { Drawn(badge(card.logo), named = true) } } catch (e: Exception) {
                if (card.logo.isNotEmpty()) android.util.Log.w("Harbour", "No logo for ${card.big.ifEmpty { card.title }}: ${e.message}")
                null
            }
            CardKind.MATCH -> once(card.picture) { Drawn(versus(card), named = true) }
            // Without a picture its name on a plain card does very well.
            CardKind.GAME -> if (card.art.isEmpty()) null else if ("/wide/" in card.art || card.logo.isEmpty()) once("$GAME " + card.copy(logo = "").picture) { game(card) } else once("$GAME " + card.picture, keep = { it.named }) { title(card, GAME_W) }
            CardKind.MUSIC -> if (card.art.isEmpty()) null else once(card.picture) { Drawn(decode(save(card.art), H, H), named = false) }
            // Lettering that wouldn't come this time may come the next, so without it a card isn't finished.
            else -> once(card.picture, keep = { it.named || card.logo.isEmpty() }) { title(card) }
        }
    }

    override fun lettering(card: Card): Bitmap? =
        if (card.kind != CardKind.TITLE && card.kind != CardKind.GAME || card.logo.isEmpty()) null
        else ("logo:" + card.logo.substringBefore('?')).let { key -> load(key) { once(key, clear = true) { Drawn(logo(card.logo, LOGO_W, LOGO_H), named = true) } } }?.bitmap

    /** Main thread. Where [lettering] is kept, if it has been here before. */
    fun lettered(card: Card): File? = card.logo.takeIf { it.isNotEmpty() }?.let { File(ready, name("$MAKE logo:" + it.substringBefore('?')) + ".named") }?.takeIf(File::exists)

    override fun coming(card: Card) = card.logo.isNotEmpty() && ("logo:" + card.logo.substringBefore('?')) !in failed

    override fun face(profile: Profile): Bitmap? = if (profile.picture.isEmpty()) null else ("face:" + profile.avatar).let { key -> load(key) { once(key, clear = true) { Drawn(round(save(profile.avatar, profile.picture)), named = true) } } }?.bitmap

    override fun crest(address: String): Bitmap? = "crest:$address".let { key -> load(key) { once(key, clear = true) { Drawn(logo(address, CREST, CREST), named = true) } } }?.bitmap

    /** Only whoever wants it hears when it lands: a page has dozens of them, and nothing else on the screen has changed. */
    override fun poster(address: String, landed: () -> Unit): Bitmap? {
        if (address.isEmpty()) return null
        val key = "poster " + address.substringBefore('?')
        tall.get(key)?.let { return it }
        if (asked.add(key)) Hub.pictures.execute {
            val b = runCatching { decode(if (address.startsWith(Steam.PICTURE) || address.startsWith("/")) save(address) else save(key, address, posters, POSTERS), POSTER_W, POSTER_H) }.getOrNull()
            Hub.main.post { if (b != null) { tall.put(key, b); asked.remove(key); landed() } else failed.add(key) }
        }
        return null
    }

    /**
     * Large pictures, for the skins that have them. They are no use to the others. There's room for all that [Board.ahead][dev.sysmoon.harbour.ui.Board.ahead]
     * asks for and a row that's on its way out as well: any less, and each one that came would push out another that's still wanted.
     */
    private val shots = object : LruCache<String, Shot>(56 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Shot) = value.bitmap.allocationByteCount + value.glow.allocationByteCount
    }
    /** Channels' signs that are there until a picture can be had. */
    private val signs = HashSet<String>()
    /** Those that were asked for a second time because what came was small. There may be no larger one to be had. */
    private val again = HashSet<String>()

    override fun shot(card: Card, cut: Cut): Shot? {
        val from = source(card, cut)
        val key = key(card, cut, from)
        if (from.isEmpty() && card.kind in BARE) return null
        val had = shots.get(key)
        if (had != null && (had.sharp || had.from == from) || key in failed || !asked.add(key)) return had
        val work = Runnable {
            var instead = false
            val made = runCatching { shot(card, cut, from, key) }.onFailure { if (from.isNotEmpty()) android.util.Log.w("Harbour", "No large picture of ${card.title}: ${it.message}") }
                // Not every programme that's meant to have one does, and then a channel has its own sign.
                .recoverCatching { if (card.kind != CardKind.CHANNEL || from.isEmpty()) throw it
                    instead = it !is HttpFailure
                    // Silo is still fetching it for the first time.
                    if (it is HttpFailure && (it.code == 503 || it.code == 429) && synchronized(again) { again.add("late $key") }) Hub.main.postDelayed({ shots.remove(key); Hub.changed() }, SOON_MS)
                    shot(card, cut, "", key) }.getOrNull()
            Hub.main.post { queued.remove(key); if (made != null) { shots.put(key, made); asked.remove(key); if (instead) signs.add(key) } else failed.add(key); Hub.changed() }
        }
        queued[key] = work
        Hub.pictures.execute(work)
        return had
    }
    /** What's being fetched, or is waiting to be. */
    private val queued = HashMap<String, Runnable>()
    private fun key(card: Card, cut: Cut, from: String) = "$cut " + if (from.isEmpty()) card.picture + if (card.kind == CardKind.CHANNEL) " ${card.big}" else "" else from.substringBefore('?')

    override fun soon(card: Card, cut: Cut) {
        if (shot(card, cut) != null) return
        // It may have been waiting since it was only somewhere they could go, and then everything asked for since is in front of it.
        queued[key(card, cut, source(card, cut))]?.let(Hub::sooner)
    }

    override fun lacks(card: Card, cut: Cut) = source(card, cut).let { it.isEmpty() && card.kind in BARE || key(card, cut, it) in failed }

    private fun source(card: Card, cut: Cut): String = when (card.kind) {
        // A tall one is cut out of the wide one, so that it can open out into that.
        CardKind.CHANNEL -> if (cut == Cut.SMALL) card.scene else card.scene.replace(SKY, "/16-9/${Cut.WIDE.w}")
        CardKind.GAME -> card.behind.ifEmpty { card.art }
        CardKind.TITLE, CardKind.COLLECTION, CardKind.WISH -> if (cut == Cut.SMALL) card.art else card.art.replace("/${Wanted.SMALL}/", "/w1280/")
        CardKind.MUSIC -> card.art
        else -> ""
    }

    /** On a worker. */
    private fun shot(card: Card, cut: Cut, from: String, key: String): Shot {
        val w = cut.w
        val h = cut.h
        if (from.isEmpty()) {
            val (out, sign) = when (card.kind) {
                CardKind.CHANNEL -> badge(card.logo, w, h, bare = true)
                CardKind.MATCH -> versus(card, w, h, bare = true)
                else -> sign(card, w, h).let { return Shot(fast(it), glow(it), named = true) }
            }
            val whole = Bitmap.createBitmap(96, 54, Bitmap.Config.ARGB_8888)
            Canvas(whole).apply { drawColor(sign.top); drawBitmap(out, null, RectF(0f, 0f, 96f, 54f), SMOOTH) }
            return Shot(fast(out), glow(whole), named = true, sign = sign)
        }
        // Silo has the same address for every size, but for its query, and this may be another size from the one on the card.
        val name = "large ${if (cut == Cut.TALL) Cut.WIDE else cut} " + from.substringBefore('?')
        val file = if (card.kind == CardKind.CHANNEL) save(name, from, dir, 500, channel = !theirs(from)) else save(name, from)
        val real = BitmapFactory.Options().apply { inJustDecodeBounds = true; BitmapFactory.decodeFile(file.path, this) }
        val upright = real.outHeight > real.outWidth
        // It was asked for at the size the first skin has them, and next time it won't be. That's only worth finding out once.
        val sharp = real.outWidth >= (if (cut == Cut.TALL && !upright) Cut.WIDE.w else w) * .7f || !synchronized(again) { again.add(key) }
        val small = decode(file, 96, 54, hardware = false)
        val large = cut == Cut.WIDE || cut == Cut.TALL
        val whole = upright && large
        val eye = if (!large) .5f else if (whole) .84f else IntArray(Aim.W * Aim.H).let { p -> Bitmap.createScaledBitmap(small, Aim.W, Aim.H, true).getPixels(p, 0, Aim.W, 0, 0, Aim.W, Aim.H); Aim.of(p, SLICE) }
        val out = when {
            card.kind == CardKind.MUSIC && cut == Cut.WIDE -> framed(small, decode(file, 520, 520, hardware = false), .74f)
            cut == Cut.TALL -> slice(if (whole) framed(small, decode(file, 440, 660, hardware = false), eye) else decode(file, h * Cut.WIDE.w / Cut.WIDE.h, h, hardware = false), eye)
            whole -> framed(small, decode(file, 440, 660, hardware = false), eye)
            else -> decode(file, w, h)
        }
        if (!sharp && file.parentFile == dir) file.delete()
        return Shot(if (out.config == Bitmap.Config.HARDWARE) out else fast(out), glow(small), named = cut == Cut.TALL && upright && card.kind != CardKind.CHANNEL, from, sharp, eye)
    }

    /** The tall one out of a wide one, with its middle at [eye]. */
    private fun slice(wide: Bitmap, eye: Float): Bitmap {
        val out = Bitmap.createBitmap(Cut.TALL.w, Cut.TALL.h, Bitmap.Config.ARGB_8888)
        val s = out.height / wide.height.toFloat()
        val l = (eye * wide.width * s - out.width / 2f).coerceIn(0f, maxOf(0f, wide.width * s - out.width))
        Canvas(out).drawBitmap(wide, null, RectF(-l, 0f, wide.width * s - l, out.height.toFloat()), SMOOTH)
        return out
    }

    /** Something that isn't the shape of a TV, whole, on its own colours. [across] is where its middle goes. */
    private fun framed(small: Bitmap, whole: Bitmap, across: Float): Bitmap {
        val w = Cut.WIDE.w.toFloat()
        val h = Cut.WIDE.h.toFloat()
        val out = Bitmap.createBitmap(Cut.WIDE.w, Cut.WIDE.h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawBitmap(soft(small, .55f), null, RectF(0f, 0f, w, h), SMOOTH)
        val l = w * across - whole.width / 2f
        val t = (h - whole.height) / 2f
        val p = Paint(SMOOTH).apply { shader = BitmapShader(whole, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(android.graphics.Matrix().apply { setTranslate(l, t) }) } }
        c.drawRoundRect(l, t, l + whole.width, t + whole.height, 28f, 28f, Paint().apply { color = 0xFF000000.toInt(); setShadowLayer(46f, 0f, 18f, 0x99000000.toInt()) })
        c.drawRoundRect(l, t, l + whole.width, t + whole.height, 28f, 28f, p)
        return out
    }

    /** What an app has for a sign, whole and in the middle of its own colours. */
    private fun sign(card: Card, w: Int, h: Int): Bitmap {
        val face = checkNotNull(if (card.art.isEmpty()) banner(card.target) else runCatching { worn(card.art) }.getOrNull() ?: banner(card.target)) { "nothing to show" }.copy(Bitmap.Config.ARGB_8888, false)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val same = listOf(face.getPixel(2, 2), face.getPixel(face.width - 3, 2), face.getPixel(2, face.height - 3), face.getPixel(face.width - 3, face.height - 3)).let { all -> all.none { Face.apart(it, all[0]) } }
        if (same) c.drawColor(face.getPixel(2, 2)) else c.drawBitmap(soft(Bitmap.createScaledBitmap(face, 96, 54, true), .7f), null, RectF(0f, 0f, w.toFloat(), h.toFloat()), SMOOTH)
        val s = minOf(w / face.width.toFloat(), h / face.height.toFloat(), 2f) * if (w * face.height > h * face.width * 9 / 10 && w <= 480) 1f else .82f
        val at = RectF((w - face.width * s) / 2f, (h - face.height * s) / 2f, (w + face.width * s) / 2f, (h + face.height * s) / 2f)
        if (same) c.drawBitmap(face, null, at, SMOOTH)
        else c.drawRoundRect(at, 28f, 28f, Paint(SMOOTH).apply { shader = BitmapShader(face, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(android.graphics.Matrix().apply { setScale(s, s); postTranslate(at.left, at.top) }) } })
        return out
    }

    private val hoping = HashMap<String, LinkedHashSet<() -> Unit>>()
    /** A record's cover, large enough for the page that's about it, or [small] for one of a list. Whoever asks hears when it lands, and hears it once, however often they asked. */
    fun cover(address: String, small: Boolean = false, landed: () -> Unit): Bitmap? {
        val key = (if (small) "small " else "cover ") + address.substringBefore('?')
        tall.get(key)?.let { return it }
        if (key in failed) return null
        hoping[key]?.let { it += landed; return null }
        hoping[key] = linkedSetOf(landed)
        Hub.pictures.execute {
            val b = runCatching { if (small) decode(little(address), COVER / 5, COVER / 5) else decode(save(address), COVER, COVER) }.getOrNull()
            Hub.main.post { if (b != null) tall.put(key, b) else failed.add(key); hoping.remove(key)?.forEach { it() } }
        }
        return null
    }

    /** On a worker. The large one will do if it's here already. Otherwise it's fetched small, and kept apart: a playlist can have a thousand of them, and they mustn't cost the home screen its own. */
    private fun little(address: String): File {
        val plain = address.substringBefore('?')
        return if (File(dir, name(plain)).exists()) save(address) else save("small $plain", address, tunes, TUNES)
    }
    private val tunes = File(context.cacheDir, "tunes")

    /** Nobody is going through the library any more. */
    fun shelved() = tall.evictAll()

    /** Main thread. Null means it is on its way, and listeners hear when it lands. */
    private fun load(key: String, make: () -> Drawn?): Drawn? {
        memory.get(key)?.let { return it }
        if (!asked.add(key)) return null
        val since = SystemClock.uptimeMillis()
        Hub.pictures.execute {
            val picture = runCatching(make).getOrNull()
            Hub.main.post {
                waits.add((SystemClock.uptimeMillis() - since).toFloat())
                // A failed picture is asked for again next time the home screen opens, not every frame.
                if (picture != null) { memory.put(key, picture); asked.remove(key) } else failed.add(key)
                Hub.changed()
            }
        }
        return null
    }

    /** Has the first few of a row ready before anyone sees it. */
    fun ahead(cards: List<Card>) {
        cards.take(6).asReversed().forEach(::card)
        cards.firstOrNull()?.let(::lettering)
    }

    /** On a worker. A card's own still, small and readable. */
    fun small(url: String, w: Int, h: Int): Bitmap = decode(save(url), w, h, hardware = false)

    /** Main thread. One picture for most of the screen, which nothing keeps once it has gone from there. */
    fun wide(url: String, w: Int, h: Int, got: (Bitmap) -> Unit) = Hub.pictures.execute {
        // Silo has the same address for every size, but for its query, so this mustn't be taken for the one on the card.
        runCatching { decode(save("$w ${url.substringBefore('?')}", url), w, h) }.onSuccess { b -> Hub.main.post { got(b) } }
    }

    fun retryFailed() { asked.clear(); failed.clear(); signs.forEach(shots::remove); signs.clear() }
    fun trim() { memory.evictAll(); shots.evictAll(); shelved() }

    /**
     * Putting a card together from its still and its lettering takes a TV a good fifth of a second. The
     * finished picture is kept, so that happens once ever, and next time it is only read back.
     */
    private fun once(key: String, clear: Boolean = false, keep: (Drawn) -> Boolean = { true }, make: () -> Drawn?): Drawn? {
        val name = name("$MAKE $key")
        for (named in listOf(true, false)) {
            val file = File(ready, name + if (named) ".named" else ".plain")
            if (file.exists()) runCatching { ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) }.onSuccess { wanted(file); return Drawn(it, named) }.onFailure { file.delete() }
        }
        val made = make() ?: return null
        if (keep(made)) Hub.io.execute { runCatching { store(File(ready, name + if (made.named) ".named" else ".plain"), made.bitmap, clear) } }
        return made
    }

    private fun store(file: File, b: Bitmap, clear: Boolean) {
        ready.mkdirs()
        val part = File.createTempFile("part", null, ready)
        part.outputStream().use { b.copy(Bitmap.Config.ARGB_8888, false).compress(if (clear) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 93, it) }
        part.renameTo(file)
        prune(ready, 600)
    }

    /** On a worker. Where finished lettering is kept, for the player, which is on its own and has no pictures. */
    fun lettering(logo: String): File? = if (logo.isEmpty()) null else kept("logo:" + logo.substringBefore('?')) { logo(logo, LOGO_W, LOGO_H) }
    /** On a worker. A channel's logo for over its picture, whole: any room left round it is meant. */
    fun ident(url: String): Bitmap = fast(software(save(url), IDENT))
    /** The same for a face. */
    fun faceFile(p: Profile): File? = if (p.picture.isEmpty()) null else kept("face:" + p.avatar) { round(save(p.avatar, p.picture)) }

    private fun kept(key: String, make: () -> Bitmap): File? = runCatching { File(ready, name("$MAKE $key") + ".named").also { if (it.exists()) wanted(it) else store(it, make(), clear = true) } }.getOrNull()

    private fun name(key: String) = MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
    /** Too many, and those nobody has wanted for longest go. Without this it was the oldest, which are what is on the home screen every day. */
    private fun wanted(file: File) { file.setLastModified(System.currentTimeMillis()) }
    /** Each time is read once: another worker may be changing them, and a sort that sees one change gives up. */
    private fun prune(where: File, most: Int) { where.listFiles()?.let { l -> if (l.size > most) l.map { it to it.lastModified() }.sortedBy { it.second }.take(most / 3).forEach { it.first.delete() } } }

    /** A card and its lettering often want the same file at the same moment. One fetches it and the other waits. */
    private val doors = Array(16) { Any() }

    /** What only the gaming PC has is asked of it, and the boxes are kept apart: it's mostly asleep, and there can be a great many. What's on this TV already is a file. */
    private fun save(key: String, url: String): File = when {
        !url.startsWith(Steam.PICTURE) -> save(key, url, dir, 500)
        "/cover/" in url -> save(url, url, covers, COVERS)
        else -> save(url, url, dir, 500)
    }
    private val covers = File(context.cacheDir, "covers")
    /** On a worker. */
    fun here(url: String) = File(if ("/cover/" in url) covers else dir, name(url)).exists()
    fun file(url: String): File = save(url)
    /** Main thread. Where a title's picture may be already, the sharpest first: from its own page, and from its card. */
    fun kept(url: String): List<File> = if (url.isEmpty() || url.startsWith("/")) emptyList() else url.substringBefore('?').let { listOf(File(dir, name("$WIDE $it")), File(dir, name(it))) }

    /** [channel]: it's where a TV provider said, so it's fetched the way live TV is. */
    private fun save(key: String, url: String, where: File, most: Int, channel: Boolean = false): File {
        if (url.startsWith("/")) return File(url).also { check(it.exists()) { "it has gone" } }
        val file = File(where, name(key))
        synchronized(doors[key.hashCode().mod(doors.size)]) {
            if (file.exists()) wanted(file)
            else {
                where.mkdirs()
                if (url.startsWith(Steam.PICTURE)) File.createTempFile("part", null, where).let { part -> try { part.writeBytes(Hub.games.picture(url)); check(part.renameTo(file)) } finally { part.delete() } }
                else if (!(if (channel && Way.on && !Hub.silo.own(url)) Way.download(url, file, 8L * 1024 * 1024) else Net.download(url, file, 8L * 1024 * 1024) { true })) error("picture unavailable")
                // Something in between can answer with a page of its own. Kept, that would be all there ever was of this picture.
                BitmapFactory.Options().apply { inJustDecodeBounds = true }.let { BitmapFactory.decodeFile(file.path, it); if (it.outWidth <= 0) { file.delete(); error("that isn't a picture") } }
                prune(where, most)
            }
        }
        return file
    }

    private fun save(url: String) = save(url.substringBefore('?'), url)

    /** The still, with the title's own lettering on it when Silo has some. */
    private fun title(card: Card, wide: Int = W): Drawn? {
        val still = if (card.art.isEmpty()) null else save(card.art)
        // What isn't here yet says how it's going where the name would be, so its card writes both.
        if (still != null && tall(still)) return Drawn(poster(card, still, card.kind != CardKind.WISH, wide), named = card.kind != CardKind.WISH)
        val words = if (card.logo.isEmpty()) null else runCatching { logo(card.logo, CARD_LOGO_W, CARD_LOGO_H, hardware = false) }.getOrNull()
        if (words == null) return still?.let { Drawn(decode(it, wide, H), named = false) }
        val out = Bitmap.createBitmap(wide, H, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        if (still != null) c.drawBitmap(decode(still, wide, H, hardware = false), 0f, 0f, null) else c.drawColor(card.colour)
        c.drawRect(0f, 0f, wide.toFloat(), H.toFloat(), Paint().apply { shader = LinearGradient(0f, H * .3f, 0f, H.toFloat(), 0x0004080F, 0xEB04080F.toInt(), Shader.TileMode.CLAMP) })
        if (still != null) c.drawBitmap(words, 20f, H - 26f - words.height, null) else c.drawBitmap(words, (wide - words.width) / 2f, (H - words.height) / 2f, null)
        return Drawn(fast(out), named = true)
    }

    /** Steam's wide one has the name on it, and is the same shape as the card. */
    private fun game(card: Card): Drawn {
        val file = save(card.art)
        if (tall(file)) return Drawn(poster(card, file, named = true, GAME_W), named = true)
        return Drawn(decode(file, GAME_W, H), named = "/wide/" in card.art)
    }

    private fun tall(file: File) = BitmapFactory.Options().apply { inJustDecodeBounds = true }.let { BitmapFactory.decodeFile(file.path, it); it.outHeight > it.outWidth }

    /** Only a poster to go on: shown whole at one end, over a soft copy of itself, with the name beside it. */
    private fun poster(card: Card, file: File, named: Boolean, across: Int): Bitmap {
        val soft = soft(file, .5f)
        val out = Bitmap.createBitmap(across, H, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawBitmap(soft, null, RectF(0f, 0f, across.toFloat(), H.toFloat()), SMOOTH)
        val wide = H * 2 / 3
        c.drawBitmap(decode(file, wide, H, hardware = false), (across - wide).toFloat(), 0f, null)
        if (!named) return fast(out)
        val words = Kit.print(31f, Kit.TEXT)
        val room = across - wide - 40f
        val lines = ArrayList<String>()
        for (w in card.title.split(' ')) {
            val next = if (lines.isEmpty()) w else lines.last() + " " + w
            if (lines.isEmpty() || words.measureText(next) > room) lines += w else lines[lines.lastIndex] = next
        }
        lines.take(4).let { l -> l.forEachIndexed { i, s -> c.drawText(Kit.cut(if (i == 3 && lines.size > 4) "$s\u2026" else s, words, room), 22f, H - 26f - (l.lastIndex - i) * 35f, words) } }
        return fast(out)
    }

    /** A channel's badge on a plate it can be seen against. */
    private fun badge(url: String): Bitmap = fast(badge(url, W, H).first)
    /** One that's [bare] is only the badge, for whoever draws it to put on a plate of those colours. */
    private fun badge(url: String, wide: Int, high: Int, bare: Boolean = false): Pair<Bitmap, Shot.Sign> {
        // The same on a card of any shape: it's as large as it would be on one as wide as this.
        val more = maxOf(1f, minOf(wide / W.toFloat(), high / H.toFloat()) * .8f)
        val art = software(save(url.substringBefore('?'), url, dir, 500, channel = true), (BADGE_W * 2 * more).toInt())
        val marks = checkNotNull(marks(art)) { "an empty badge" }
        val out = Bitmap.createBitmap(wide, high, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val light = !marks.solid && (marks.dark || lost(art))
        val plate = Shot.Sign(if (light) 0xFFF1F4F8.toInt() else 0xFF22384F.toInt(), if (light) 0xFFD3DBE6.toInt() else 0xFF101E30.toInt(), more)
        if (!bare) c.drawRect(0f, 0f, wide.toFloat(), high.toFloat(), Paint().apply { shader = LinearGradient(0f, 0f, 0f, high.toFloat(), plate.top, plate.foot, Shader.TileMode.CLAMP) })
        val (w, h) = Marks.fit(marks.width, marks.height, BADGE_W * more, BADGE_H * more)
        c.drawBitmap(art, Rect(marks.left, marks.top, marks.right, marks.bottom), RectF((wide - w) / 2, (high - h) / 2, (wide + w) / 2, (high + h) / 2), SMOOTH)
        return out to plate
    }

    /** Two clubs' badges, either side of a match's card. */
    private fun versus(card: Card): Bitmap = fast(versus(card, W, H).first)
    private fun versus(card: Card, wide: Int, high: Int, bare: Boolean = false): Pair<Bitmap, Shot.Sign> {
        val out = Bitmap.createBitmap(wide, high, Bitmap.Config.ARGB_8888)
        val more = minOf(wide / W.toFloat(), high / H.toFloat())
        val c = Canvas(out)
        val plate = Shot.Sign(0xFF1D5A43.toInt(), 0xFF0C2A20.toInt(), more)
        if (!bare) c.drawRect(0f, 0f, wide.toFloat(), high.toFloat(), Paint().apply { shader = LinearGradient(0f, 0f, 0f, high.toFloat(), plate.top, plate.foot, Shader.TileMode.CLAMP) })
        val mid = high / 2f
        // A race or a tournament has nobody to be against, and not every side has a badge. Then it's their names.
        val both = MatchCards.badges(card).filter { it.isNotEmpty() }.takeIf { it.size == 2 }.orEmpty()
        if (both.isEmpty()) {
            val name = Kit.print(34f * more, 0xFFFFFFFF.toInt()).apply { textAlign = Paint.Align.CENTER }
            val lines = Kit.wrap(card.big, name, wide - 44f * more, 2)
            lines.forEachIndexed { i, l -> c.drawText(l, wide / 2f, mid + (12f + (i - (lines.size - 1) / 2f) * 42f) * more, name) }
            return out to plate
        }
        both.forEachIndexed { i, url ->
            val b = (CREST * maxOf(1f, more)).toInt().let { logo(url, it, it, hardware = false) }
            val s = H * more * .46f / maxOf(b.width, b.height)
            val x = wide * if (i == 0) .28f else .72f
            c.drawBitmap(b, null, RectF(x - b.width * s / 2, mid - b.height * s / 2, x + b.width * s / 2, mid + b.height * s / 2), SMOOTH)
        }
        c.drawText("v", wide / 2f, mid + 10f * more, Kit.print(30f * more, 0xFFB9D6C9.toInt()).apply { textAlign = Paint.Align.CENTER })
        return out to plate
    }

    /** Lettering trimmed to its ink and sized to fit. Black lettering turns white, or it would vanish here. */
    private fun logo(url: String, mostWide: Int, mostHigh: Int, hardware: Boolean = true): Bitmap {
        val art = software(save(url), mostWide * 2)
        val marks = checkNotNull(marks(art)) { "an empty logo" }
        val (w, h) = Marks.fit(marks.width, marks.height, mostWide.toFloat(), mostHigh.toFloat())
        val out = Bitmap.createBitmap(w.toInt().coerceAtLeast(1), h.toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val p = Paint(SMOOTH)
        if (marks.dark && !marks.solid) p.colorFilter = PorterDuffColorFilter(Kit.TEXT, PorterDuff.Mode.SRC_IN)
        Canvas(out).drawBitmap(art, Rect(marks.left, marks.top, marks.right, marks.bottom), RectF(0f, 0f, out.width.toFloat(), out.height.toFloat()), p)
        return if (hardware) fast(out) else out
    }

    private fun marks(b: Bitmap): Marks? {
        val pixels = IntArray(b.width * b.height)
        b.getPixels(pixels, 0, b.width, 0, 0, b.width, b.height)
        return Marks.of(pixels, b.width, b.height)
    }

    /** Whether a channel's badge would be lost on a dark card, and not on a light one. */
    private fun lost(b: Bitmap): Boolean {
        val pixels = IntArray(b.width * b.height)
        b.getPixels(pixels, 0, b.width, 0, 0, b.width, b.height)
        return Marks.lost(pixels, b.width, b.height, 0xFF192B40.toInt(), 0xFFE2E8EF.toInt())
    }

    private fun round(file: File): Bitmap {
        val square = decode(file, FACE, FACE, hardware = false)
        val out = Bitmap.createBitmap(FACE, FACE, Bitmap.Config.ARGB_8888)
        Canvas(out).drawCircle(FACE / 2f, FACE / 2f, FACE / 2f, Paint(SMOOTH).apply { shader = BitmapShader(square, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) })
        return fast(out)
    }

    private fun banner(target: String): Bitmap? {
        val pm = Hub.app.packageManager
        val name = android.content.ComponentName.unflattenFromString(target) ?: return null
        val info = pm.getActivityInfo(name, 0)
        val wide: Drawable? = info.loadBanner(pm) ?: info.applicationInfo.loadBanner(pm)
        val out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        if (wide != null) {
            wide.setBounds(0, 0, W, H)
            wide.draw(c)
        } else {
            c.drawColor(0xFF1B2F4A.toInt())
            val side = (H * .56f).toInt()
            info.loadIcon(pm).apply { setBounds((W - side) / 2, (H - side) / 2, (W + side) / 2, (H + side) / 2) }.draw(c)
        }
        return fast(out)
    }

    /** What an app wears in place of its own picture: one from an icon pack, or one of yours. Not on the main thread. */
    fun worn(face: String): Bitmap {
        Face.packed(face)?.let { p ->
            val d = checkNotNull(Hub.packs.picture(p.pack, p.picture)) { "it isn't in the pack any more" }
            val b = (d as? BitmapDrawable)?.bitmap ?: Bitmap.createBitmap(d.intrinsicWidth.let { if (it > 0) it.coerceAtMost(960) else 432 }, d.intrinsicHeight.let { if (it > 0) it.coerceAtMost(960) else 432 }, Bitmap.Config.ARGB_8888).also { d.setBounds(0, 0, it.width, it.height); d.draw(Canvas(it)) }
            return plated(if (b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) else b)
        }
        return plated(software(Hub.apps.file(checkNotNull(Face.filed(face))), 960))
    }

    /** Any shape of picture made into a card: a banner fills it, and an icon sits in the middle of one it can be seen on. */
    private fun plated(art: Bitmap): Bitmap {
        val marks = checkNotNull(marks(art)) { "an empty picture" }
        val out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val ink = Rect(marks.left, marks.top, marks.right, marks.bottom)
        val corners = listOf(art.getPixel(0, 0), art.getPixel(art.width - 1, 0), art.getPixel(0, art.height - 1), art.getPixel(art.width - 1, art.height - 1))
        val whole = corners.all { it ushr 24 > 250 }
        if (marks.solid && marks.width >= marks.height * 1.5f || whole && corners.any { Face.apart(it, corners[0]) }) {
            // A banner, or a photo. The corners of a rounded one are filled in, as the card rounds them again.
            c.drawColor(0xFF1B2F4A.toInt())
            val s = maxOf(W / marks.width.toFloat(), H / marks.height.toFloat())
            c.drawBitmap(art, ink, RectF((W - marks.width * s) / 2, (H - marks.height * s) / 2, (W + marks.width * s) / 2, (H + marks.height * s) / 2), SMOOTH)
            return out
        }
        // One plain colour to its edges: carry that on across the card, and nobody can see where it stops.
        if (whole) c.drawColor(corners[0]) else c.drawColor(if (marks.dark && !marks.solid) 0xFFE4E9F0.toInt() else 0xFF1B2F4A.toInt())
        val (w, h) = Marks.fit(marks.width, marks.height, W * .72f, H * if (whole) 1f / .86f else .7f)
        c.drawBitmap(art, ink, RectF((W - w) / 2, (H - h) / 2, (W + w) / 2, (H + h) / 2), SMOOTH)
        return out
    }

    companion object {
        /** Before asking again for a picture that wasn't there yet. */
        private const val SOON_MS = 5_000L
        /** Changes whenever cards are put together differently, so old ones aren't used again. */
        private const val MAKE = "1"
        /** The highlighted card is drawn 6% larger, so decode for that. */
        val W = (CardArt.W * 1.06f).toInt()
        val H = (CardArt.H * 1.06f).toInt()
        val GAME_W = (CardShape.WIDE.w * 1.06f).toInt()
        /** The same as [MAKE], for games alone. */
        private const val GAME = "game 2"
        val POSTER_W = (Posters.W * 1.06f).toInt()
        val POSTER_H = (Posters.H * 1.06f).toInt()
        /** How many are kept on disk. They are small: this is about a dozen megabytes. */
        private const val POSTERS = 700
        /** The same for games, which should all be there. */
        private const val COVERS = 2_500
        private const val TUNES = 1_000
        const val LOGO_W = 640
        /** A picture for behind everything. */
        const val WIDE = 1280
        const val CREST = 112
        const val COVER = 560
        const val LOGO_H = 180
        /** How much of a wide picture is given over to blending it in, at the top and again at the bottom. */
        private const val CARD_LOGO_W = 200
        private const val CARD_LOGO_H = 72
        /** As wide as Silo ever sends one. */
        private const val IDENT = 500
        private const val BADGE_W = 220
        private const val BADGE_H = 104
        private const val FACE = 224
        private val SMOOTH = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        /** A small one of all its colours and none of its lines. */
        private fun soft(file: File, light: Float): Bitmap {
            val b = decode(file, 64, 36, hardware = false).copy(Bitmap.Config.ARGB_8888, true)
            val pixels = IntArray(64 * 36)
            b.getPixels(pixels, 0, 64, 0, 0, 64, 36)
            Blur.soften(pixels, 64, 36, 3, light)
            b.setPixels(pixels, 0, 64, 0, 0, 64, 36)
            return b
        }

        /** Whether a programme's picture is the BBC's or Sky's own. Those aren't a TV provider's, and go straight there with the rest of what's theirs. */
        internal fun theirs(url: String) = Detour.open(android.net.Uri.parse(url).host.orEmpty())
        /** How much of a wide picture there is in a tall one as high as it is. */
        private const val SLICE = 424f / 636f * 729f / 1296f
        /** What Sky's pictures say of their size. */
        private val SKY = Regex("/16-9/\\d+$")
        /** Those that have no picture of their own to be had. */
        private val BARE = setOf(CardKind.LINK, CardKind.INPUT, CardKind.TITLE, CardKind.COLLECTION, CardKind.WISH, CardKind.GAME, CardKind.MUSIC)

        /** The colours of a picture as they'd fall on the wall behind it, going to nothing at the edges. */
        private fun glow(from: Bitmap): Bitmap {
            val w = 48
            val h = 27
            val small = Bitmap.createScaledBitmap(if (from.config == Bitmap.Config.HARDWARE) from.copy(Bitmap.Config.ARGB_8888, false) else from, w, h, true)
            val pixels = IntArray(w * h)
            small.getPixels(pixels, 0, w, 0, 0, w, h)
            val up = 6
            val soft = Blur.frost(pixels, w, h, up, 1.2f, 0, 0f, 0f)
            val sw = w * up
            val sh = h * up
            for (y in 0 until sh) for (x in 0 until sw) {
                val across = kotlin.math.abs(x - sw / 2f) / (sw / 2f)
                val down = kotlin.math.abs(y - sh / 2f) / (sh / 2f)
                fun fall(v: Float) = ((1f - v) / .42f).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
                soft[y * sw + x] = soft[y * sw + x] and 0xFFFFFF or ((255 * fall(across) * fall(down)).toInt() shl 24)
            }
            return Bitmap.createBitmap(soft, sw, sh, Bitmap.Config.ARGB_8888)
        }

        /** The front of a game's box, made into something for behind its name. */
        fun behind(box: File): Bitmap = Bitmap.createScaledBitmap(soft(box, .6f), 960, 540, true)

        /** Graphics memory draws fastest. */
        private fun fast(b: Bitmap): Bitmap = b.copy(Bitmap.Config.HARDWARE, false) ?: b

        /** The whole picture, no wider than [most], where its pixels can be read. */
        private fun software(file: File, most: Int): Bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val s = most / info.size.width.toFloat()
            if (s < 1f) d.setTargetSize(most, (info.size.height * s).toInt().coerceAtLeast(1))
        }

        /** Fills [w] by [h], cropping the overhang, straight into graphics memory unless something is still to be drawn on it. */
        fun decode(file: File, w: Int, h: Int, hardware: Boolean = true): Bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { d, info, _ ->
            if (!hardware) d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val s = maxOf(w / info.size.width.toFloat(), h / info.size.height.toFloat())
            val tw = maxOf(w, (info.size.width * s).toInt())
            val th = maxOf(h, (info.size.height * s).toInt())
            d.setTargetSize(tw, th)
            d.crop = Rect((tw - w) / 2, (th - h) / 2, (tw - w) / 2 + w, (th - h) / 2 + h)
        }

        /** A background as it looks through frosted glass: a stamp of it, softened and a little richer. It is stretched back over the screen when drawn. */
        fun frosted(file: File, shade: Shade): Bitmap = frosted(decode(file, FROST_W * 2, FROST_H * 2, hardware = false), shade)

        /**
         * [shade] is what's drawn over it on the screen. Under [Shade.DARK] the glass has most of that in it, or it would be
         * brighter than all that's round it and look like milk. Its own colour goes in here too, so that drawing it is one picture and no more.
         */
        fun frosted(from: Bitmap, shade: Shade): Bitmap {
            val stamp = Bitmap.createScaledBitmap(from, FROST_W, FROST_H, true).let { if (it.config == Bitmap.Config.HARDWARE || !it.isMutable) it.copy(Bitmap.Config.ARGB_8888, true) else it }
            val dark = shade == Shade.DARK
            if (dark) Canvas(stamp).let { c -> c.scale(FROST_W / 1920f, FROST_H / 1080f); Scrim.dark().forEach { it.draw(c, .55f) } }
            val pixels = IntArray(FROST_W * FROST_H)
            stamp.getPixels(pixels, 0, FROST_W, 0, 0, FROST_W, FROST_H)
            val glass = if (dark) Blur.frost(pixels, FROST_W, FROST_H, 4, 1.5f, 0xFF0A1322.toInt(), .29f, .045f) else Blur.frost(pixels, FROST_W, FROST_H, 4, 1.45f, 0, .14f, 0f)
            return Bitmap.createBitmap(glass, FROST_W * 4, FROST_H * 4, Bitmap.Config.ARGB_8888)
        }

        private const val FROST_W = 96
        private const val FROST_H = 54

        /**
         * One of your own photos made ready: filling the screen, or whole in front of
         * a soft copy of itself. All of it happens here, once. An upright one is kept
         * apart from what is behind it, as it moves.
         */
        fun own(file: File, w: Int, h: Int): Own {
            var fit = Fit(w, h, 0, 0, true)
            val photo = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { d, info, _ ->
                fit = Fit.of(info.size.width, info.size.height, w, h)
                d.setTargetSize(fit.width, fit.height)
                if (fit.fills) d.crop = Rect(-fit.x, -fit.y, w - fit.x, h - fit.y)
                else d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            if (fit.fills) return Own(photo, null)
            // Stretching something this small is no work to draw, and there is nothing in it to lose.
            if (fit.framed) return Own(soft(photo, .55f), Framed(photo.copy(Bitmap.Config.HARDWARE, false) ?: photo, 1920f / w))
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            c.drawBitmap(soft(photo, .62f), null, RectF(0f, 0f, w.toFloat(), h.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
            c.drawBitmap(photo, fit.x.toFloat(), fit.y.toFloat(), null)
            return Own(out.copy(Bitmap.Config.HARDWARE, false) ?: out, null)
        }

        /** The photo filling a small screen, softened, and with this much of its [light]. The glass's way of doing it leaves no steps in a plain sky. */
        private fun soft(photo: Bitmap, light: Float): Bitmap {
            val sw = 96
            val sh = 54
            val stamp = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
            val s = maxOf(sw / photo.width.toFloat(), sh / photo.height.toFloat())
            val pw = photo.width * s
            val ph = photo.height * s
            // Halving first keeps a big reduction from sparkling.
            var small = photo
            while (small.width > pw * 2 && small.height > ph * 2) small = Bitmap.createScaledBitmap(small, small.width / 2, small.height / 2, true)
            Canvas(stamp).drawBitmap(small, null, RectF((sw - pw) / 2, (sh - ph) / 2, (sw + pw) / 2, (sh + ph) / 2), Paint(Paint.FILTER_BITMAP_FLAG))
            val pixels = IntArray(sw * sh)
            stamp.getPixels(pixels, 0, sw, 0, 0, sw, sh)
            return Bitmap.createBitmap(Blur.frost(pixels, sw, sh, 4, 1.15f, 0, 1f - light, 0f), sw * 4, sh * 4, Bitmap.Config.ARGB_8888)
        }
    }
}

/** Installed apps: the ones each person chose, in their order. What the apps look like is the same for everyone. */
class Apps(private val context: Context) {
    private var loaded = false
    /** Each wearing what the icon pack has for it, if there is one. */
    private var found = emptyList<Card>()
    /** Whose row this is. Empty until Silo says who there is. */
    private var who = Hub.silo.profile?.id.orEmpty()
    private var row = read()
    /** The icon pack in use, or empty. */
    val pack get() = Hub.prefs.getString("apps.pack", "").orEmpty()
    /** Pictures chosen for single apps, by the app's card. */
    private var faces = runCatching { JSONObject(Hub.prefs.getString("apps.faces", "{}").orEmpty()).let { o -> o.keys().asSequence().associateWith(o::getString) } }.getOrDefault(emptyMap())
    private val sockets = Inputs(context) { inputs = it; publish() }
    /** The TV's own sockets. A box plugged into a TV has none. */
    var inputs = emptyList<Card>()
        private set

    init {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        context.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                loaded = false
                refresh()
            }
        }, filter)
    }

    fun refresh() {
        sockets.refresh()
        if (loaded) return
        loaded = true
        Hub.background("Apps") {
            val pm = context.packageManager
            Hub.packs.look()
            val worn = pack
            val seen = HashSet<String>()
            val cards = listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)
                .flatMap { pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(it), 0) }
                .map { it.activityInfo }
                .filter { it.packageName != context.packageName && seen.add(it.packageName) }
                .map {
                    val name = it.loadLabel(pm).toString()
                    Card("app:" + it.packageName, CardKind.APP, name, "App", hint = "[OK] Open   Hold [OK] Options", big = name,
                        target = android.content.ComponentName(it.packageName, it.name).flattenToShortString()).let { c -> if (worn.isEmpty()) c else c.copy(art = Hub.packs.face(worn, c)) }
                }
            Hub.main.post { if (worn == pack) { found = cards; publish() } }
        }
    }

    // Whose row it is.

    /** Main thread. Someone else is watching, so their apps are the ones to show. */
    fun present() {
        val now = Hub.silo.profile?.id.orEmpty()
        if (now == who) return
        who = now
        row = read()
        if (found.isEmpty()) restore() else publish()
    }

    /** Named for where the row was when there were four tabs. It holds what's on every TV already. */
    private val FILE = "row3.json"

    /** Last time's row, until the apps have been looked up. */
    fun restore() {
        val mine = who
        Hub.restore(Hub.APPS, if (Hub.prefs.contains("apps.order$own")) file() else FILE) { found.isEmpty() && who == mine }
    }

    private val own get() = if (who.isEmpty()) "" else ".$who"
    private fun file() = if (who.isEmpty()) FILE else "apps-${Integer.toHexString(who.hashCode())}-${who.filter(Char::isLetterOrDigit).take(24)}.json"
    /** Until someone changes theirs, it is the one everybody used to share. */
    private fun read(): AppRow {
        val theirs = own.isNotEmpty() && Hub.prefs.contains("apps.order$own")
        // A child's has what was chosen for it. Whatever is installed after that isn't theirs until somebody says so.
        return (if (theirs) own else "").let { AppRow(words("apps.order$it"), words("apps.hidden$it").toSet(), closed = theirs && Hub.silo.profile?.child == true) }
    }

    // What they look like.

    private fun dressed(cards: List<Card>) = cards.map { c -> when (val f = faces[c.id]) { null -> c; else -> c.copy(art = if (f == PLAIN) Face.OWN else f) } }

    /** Main thread. Every app takes its picture from [id], or its own if that is empty. Those you've chosen one by one stay as they are. */
    fun wear(id: String) {
        Hub.prefs.edit().putString("apps.pack", id).apply()
        loaded = false
        refresh()
    }

    /** Main thread. What [app] wears from now on: a [Face], or null to go with the rest. */
    fun wear(app: String, face: String?) {
        val old = faces[app]?.let(Face::filed)
        faces = if (face == null) faces - app else faces + (app to face.ifEmpty { PLAIN })
        Hub.prefs.edit().putString("apps.faces", JSONObject(faces).toString()).apply()
        publish()
        if (old != null && old != face?.let(Face::filed)) Hub.io.execute { file(old).delete() }
    }
    fun chosen(app: String) = faces[app]

    private val dir = File(context.filesDir, "icons")
    fun file(name: String) = File(dir, name)

    /** A picture of yours for [app], kept on this TV. On a worker. Says what to wear. */
    fun take(app: String, picture: ByteArray): String {
        dir.mkdirs()
        val name = app.removePrefix("app:").filter { it.isLetterOrDigit() || it == '.' } + "-" + System.currentTimeMillis()
        val part = File(dir, "$name.new")
        part.writeBytes(picture)
        val ok = part.renameTo(file(name)) && runCatching { Hub.art.worn(Face.file(name)) }.onFailure { file(name).delete() }.isSuccess
        check(ok) { "that isn't a picture this TV can read" }
        return Face.file(name)
    }

    /** Every installed app: the row as it stands, then the ones left off it. */
    fun everything(): List<Card> = dressed(row.all(found, ::uses))
    fun shows(card: Card) = row.shows(card.id)

    /** Keeps the row in this order from now on. */
    fun arrange(ids: List<String>) = keep(row.arranged(ids))
    fun show(card: Card, on: Boolean) = keep(row.with(card.id, on, row.shown(found, ::uses).map { it.id }))

    fun used(card: Card) {
        Hub.prefs.edit().putInt("used$own:" + card.id, uses(card.id) + 1).apply()
        loaded = false
    }

    private fun uses(id: String) = Hub.prefs.getInt("used$own:$id", Hub.prefs.getInt("used:$id", 0))

    private fun keep(next: AppRow) {
        Hub.prefs.edit().putString("apps.order$own", next.order.joinToString("\n")).putString("apps.hidden$own", next.hidden.joinToString("\n")).apply()
        // From now on it's their own.
        row = read()
        publish()
    }

    private fun publish() {
        if (found.isEmpty()) return
        val mine = Row("only", if (inputs.isEmpty()) "" else "Your apps", dressed(row.shown(found, ::uses)) + CHOOSE)
        Hub.lay(Hub.APPS, listOfNotNull(mine, if (inputs.isEmpty()) null else Row("inputs", "Inputs", inputs)), save = file())
    }
    private fun words(key: String) = Hub.prefs.getString(key, "").orEmpty().split('\n').filter { it.isNotEmpty() }

    companion object {
        private const val PLAIN = "own"
        /** Always last on the row. */
        val CHOOSE = Card("apps:choose", CardKind.LINK, "Choose apps", "Apps", "For this row", "[OK] Choose", big = "Choose apps", colour = 0xFF1B2F4A.toInt(), target = "harbour:apps")
    }
}

/** One of your own photos: a picture for the whole screen and, for an upright one, the photo itself to go in front. */
class Own(val behind: Bitmap, val framed: Framed?)
