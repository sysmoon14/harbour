package dev.sysmoon.harbour.link

import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.graphics.drawable.Drawable
import android.util.Xml
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.Face
import dev.sysmoon.harbour.core.Pack
import org.xmlpull.v1.XmlPullParser

/** Icon packs on this TV: other apps, full of pictures for apps. They are read with the TV idle, and only for the pictures wanted. Not on the main thread. */
class IconPacks(private val context: Context) {
    class Found(val id: String, val label: String)

    private class Opened(val pack: Pack, val resources: Resources, val made: Long, has: (String) -> Boolean) {
        /** Packs name some pictures that were never put in them. */
        val pictures by lazy { pack.pictures.filter(has) }
    }
    private val opened = HashMap<String, Opened>()

    /** Every pack there is. They all answer to the names launchers gave them years ago. */
    @Volatile var all = emptyList<Found>()
        private set

    fun look() {
        val pm = context.packageManager
        all = ASKED.flatMap { pm.queryIntentActivities(Intent(it), 0) }.map { it.activityInfo }.distinctBy { it.packageName }.map { Found(it.packageName, it.applicationInfo.loadLabel(pm).toString()) }.sortedBy { it.label.lowercase() }
    }

    @Synchronized private fun open(id: String): Opened? {
        val pm = context.packageManager
        val made = runCatching { pm.getPackageInfo(id, 0).lastUpdateTime }.getOrNull() ?: return null.also { opened -= id }
        opened[id]?.takeIf { it.made == made }?.let { return it }
        return runCatching {
            val r = pm.getResourcesForApplication(id)
            // First which picture is for which app, then a longer list some have of every picture.
            val items = read(r, id, "appfilter") + read(r, id, "drawable").map { "" to it.second }
            Opened(Pack(items), r, made) { where(r, id, it) != 0 }.also { opened[id] = it }
        }.getOrNull()
    }

    /** Most keep the list among their resources. A few keep it as a plain file, and some have a sample there that isn't the real one. */
    private fun read(r: Resources, id: String, name: String): List<Pair<String, String>> {
        val xml = r.getIdentifier(name, "xml", id)
        if (xml != 0) return r.getXml(xml).use(::items)
        val raw = r.getIdentifier(name, "raw", id)
        val file = runCatching { if (raw != 0) r.openRawResource(raw) else r.assets.open("$name.xml") }.getOrNull() ?: return emptyList()
        return file.use { items(Xml.newPullParser().apply { setInput(it, null) }) }
    }

    private fun items(p: XmlPullParser): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        while (p.eventType != XmlPullParser.END_DOCUMENT && out.size < MOST) {
            if (p.eventType == XmlPullParser.START_TAG && p.name == "item") p.getAttributeValue(null, "drawable")?.let { out += p.getAttributeValue(null, "component").orEmpty() to it }
            p.next()
        }
        return out
    }

    /** What [app] wears if [pack] is on, or nothing if the pack hasn't got one. */
    fun face(pack: String, app: Card): String {
        val o = open(pack) ?: return Face.OWN
        val name = android.content.ComponentName.unflattenFromString(app.target) ?: return Face.OWN
        return o.pack.of(name.packageName, name.className)?.let { Face.pack(pack, it, o.made) } ?: Face.OWN
    }

    /** Pictures that might suit [title], or that match what was typed. The one each pack means for [app] comes first. */
    fun faces(app: Card, typed: String = "", most: Int = 24): List<String> = all.flatMap { p ->
        val o = open(p.id) ?: return@flatMap emptyList()
        val meant = face(p.id, app).takeIf { it.isNotEmpty() && typed.isBlank() }
        listOfNotNull(meant) + (if (typed.isBlank()) Pack.like(o.pictures, app.title) else Pack.find(o.pictures, typed)).map { Face.pack(p.id, it, o.made) }
    }.distinct().take(most)

    /** Every picture with [typed] in its name, by name if nothing was, and how many there are beyond the first [most]. */
    fun every(typed: String, most: Int): Pair<List<String>, Int> {
        val found = all.flatMap { p -> open(p.id)?.let { o -> (if (typed.isBlank()) o.pictures.sortedBy { it.lowercase() } else Pack.find(o.pictures, typed)).map { Face.pack(p.id, it, o.made) } }.orEmpty() }
        return found.take(most) to found.size
    }

    fun picture(pack: String, name: String): Drawable? {
        val r = open(pack)?.resources ?: return null
        return where(r, pack, name).let { if (it == 0) null else r.getDrawable(it, null) }
    }

    private fun where(r: Resources, pack: String, name: String) = r.getIdentifier(name, "drawable", pack).takeIf { it != 0 } ?: r.getIdentifier(name, "mipmap", pack)

    private companion object {
        val ASKED = listOf("org.adw.launcher.THEMES", "org.adw.launcher.icons.ACTION_PICK_ICON", "com.novalauncher.THEME", "com.gau.go.launcherex.theme")
        const val MOST = 60_000
    }
}
