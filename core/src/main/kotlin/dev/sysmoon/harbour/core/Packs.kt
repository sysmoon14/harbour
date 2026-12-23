package dev.sysmoon.harbour.core

/**
 * A set of icons from another app, in the way launchers have long shared them: a list that says which picture is for
 * which app. An app's own screen comes first, then anything else from the same app.
 */
class Pack(items: List<Pair<String, String>>) {
    private val screens = HashMap<String, String>()
    private val apps = HashMap<String, String>()
    /** Every picture named, once. */
    val pictures: List<String>

    init {
        val all = LinkedHashSet<String>()
        for ((component, picture) in items) {
            if (picture.isEmpty()) continue
            all += picture
            val (app, screen) = component.removePrefix("ComponentInfo{").removeSuffix("}").split('/').takeIf { it.size == 2 } ?: continue
            if (app.isEmpty() || app.startsWith(":")) continue
            screens.putIfAbsent("$app/${full(app, screen)}", picture)
            apps.putIfAbsent(app, picture)
        }
        pictures = all.toList()
    }

    /** The picture for an app's [screen], or null. */
    fun of(app: String, screen: String): String? = screens["$app/${full(app, screen)}"] ?: apps[app]

    private fun full(app: String, screen: String) = if (screen.startsWith(".")) app + screen else screen

    companion object {
        /** Those of [pictures] with every word of [text] in their names, the closest first. */
        fun find(pictures: List<String>, text: String): List<String> {
            val words = text.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
            if (words.isEmpty()) return emptyList()
            val whole = words.joinToString("_")
            return pictures.filter { p -> words.all { it in p.lowercase() } }.sortedWith(compareBy({ it.lowercase() != whole }, { !it.lowercase().startsWith(whole) }, { it.length }, { it }))
        }

        /** What might suit an app called [title]: a name has words a picture's hasn't, so any one will do. */
        fun like(pictures: List<String>, title: String): List<String> {
            val words = title.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length > 2 && it !in DULL }
            // An app for watching YouTube seldom says so: it is called something-tube.
            val meant = words.flatMap { if (it.endsWith("tube")) find(pictures, "youtube").take(4) else emptyList() }
            return (find(pictures, title) + meant + words.flatMap { w -> pictures.filter { p -> w in p.lowercase().split('_') || w.length > 4 && w in p.lowercase() } }.sortedBy { it.length }).distinct()
        }

        private val DULL = setOf("the", "for", "app", "android", "and", "player")
    }
}

/** What an app's card has on it. Kept as one short line, which changes whenever the picture does. */
object Face {
    /** The app's own banner or icon. */
    const val OWN = ""
    fun pack(pack: String, picture: String, made: Long) = "pack:$pack/$picture@$made"
    fun file(name: String) = "file:$name"
    /** Whether two colours are plainly different ones. */
    fun apart(a: Int, b: Int) = listOf(16, 8, 0).sumOf { kotlin.math.abs((a shr it and 255) - (b shr it and 255)) } > 36

    class Packed(val pack: String, val picture: String)
    fun packed(face: String): Packed? = if (!face.startsWith("pack:")) null else face.removePrefix("pack:").substringBeforeLast('@').let { Packed(it.substringBefore('/'), it.substringAfter('/')) }
    fun filed(face: String): String? = if (face.startsWith("file:")) face.removePrefix("file:") else null
}
