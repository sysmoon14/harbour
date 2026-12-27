package dev.sysmoon.harbour.core

import org.json.JSONObject
import kotlin.math.sqrt

/**
 * Who is in a picture. Immich's face matcher, which runs beside Immich at home, finds the faces and gives each one
 * a list of numbers that comes out much the same for every picture of that person. Comparing them is done here.
 */
object Faces {
    /** The one Immich comes set up with, so it's there already. */
    private const val MODEL = "buffalo_l"
    /** Two faces at least this alike are the same person. Any lower and strangers begin to match. */
    const val LIKE = .3f
    const val SIZE = 512
    private const val PORT = 3003
    private const val EDGE = "harbour-picture"
    const val TYPE = "multipart/form-data; boundary=$EDGE"

    /** One face in a picture, and how much of the picture is theirs. */
    class Face(val wide: Float, val like: FloatArray)

    /** What people paste may have no port, or be a page they looked at. Empty for none. */
    fun address(typed: String): String {
        val url = typed.trim().substringBefore('?').substringBefore('#').trimEnd('/').removeSuffix("/ping").removeSuffix("/predict").trimEnd('/')
        if (url.isEmpty()) return ""
        val whole = if (url.startsWith("http://") || url.startsWith("https://")) url else "http://$url"
        return if (whole.startsWith("https://") || Regex(":\\d+").containsMatchIn(whole.substringAfter("://").substringBefore('/'))) whole else "$whole:$PORT"
    }

    /** Asks for the faces in [picture], a JPEG. */
    fun ask(picture: ByteArray): ByteArray {
        val what = JSONObject().put("facial-recognition", JSONObject()
            .put("detection", JSONObject().put("modelName", MODEL).put("options", JSONObject().put("minScore", .5)))
            .put("recognition", JSONObject().put("modelName", MODEL)))
        val head = "--$EDGE\r\nContent-Disposition: form-data; name=\"entries\"\r\n\r\n$what\r\n--$EDGE\r\nContent-Disposition: form-data; name=\"image\"; filename=\"picture.jpg\"\r\nContent-Type: image/jpeg\r\n\r\n"
        return head.toByteArray() + picture + "\r\n--$EDGE--\r\n".toByteArray()
    }

    /** The faces it found, largest first. */
    fun of(answer: JSONObject): List<Face> {
        val a = answer.optJSONArray("facial-recognition") ?: return emptyList()
        return List(a.length()) { a.getJSONObject(it) }.mapNotNull { f ->
            val box = f.getJSONObject("boundingBox")
            val like = f.getString("embedding").trim('[', ']').split(',').mapNotNull { it.trim().toFloatOrNull() }.toFloatArray()
            if (like.size == SIZE) Face((box.getDouble("x2") - box.getDouble("x1")).toFloat(), one(like)) else null
        }.sortedByDescending { it.wide }
    }

    /** Which of those who are [known] the [faces] in one picture belong to. */
    fun who(faces: List<Face>, known: Map<String, FloatArray>): List<String> = faces.mapNotNull { f ->
        known.maxByOrNull { alike(f.like, it.value) }?.takeIf { alike(f.like, it.value) >= LIKE }?.key
    }.distinct()

    /** Everyone in the last few [pictures], newest first. Whoever is on the screen now comes before whoever was a moment ago. */
    fun scene(pictures: List<List<Face>>, known: Map<String, FloatArray>): List<String> = pictures.flatMap { who(it, known) }.distinct()

    /** Whether there's any point in looking for them: there's a picture to go by, and they're more than a voice. */
    fun seen(a: Actor) = a.picture.isNotEmpty() && !a.part.split(", ").all { "(voice" in it.lowercase() }

    private fun one(v: FloatArray): FloatArray { val n = sqrt(alike(v, v)); return if (n > 0f) FloatArray(v.size) { v[it] / n } else v }
    private fun alike(a: FloatArray, b: FloatArray): Float { var s = 0f; for (i in a.indices) s += a[i] * b[i]; return s }
}
