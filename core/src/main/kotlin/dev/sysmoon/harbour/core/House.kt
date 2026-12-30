package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/** What pressing OK on a room control does. [hold] means it needs a long press. [house] ones are about the whole house, so they don't say which thing. */
data class HouseCall(val domain: String, val service: String, val hold: Boolean = false, val with: Map<String, Any> = emptyMap(), val house: Boolean = false)

/** Something left and right can change: how bright a light is, or how warm a room should be. */
data class Dial(val now: Double, val min: Double, val max: Double, val step: Double)

data class Chip(
    val entity: String,
    val label: String,
    val icon: String,
    val value: String,
    val lit: Boolean,
    val call: HouseCall?,
    val dial: Dial? = null,
    /** Said large at the end of the tile: how warm a room is meant to be. */
    val big: String = "",
    /** Why it is how it is, in Home Assistant's words. */
    val note: String = "",
    /** Everything else it can do. OK opens these. */
    val menu: List<Chip> = emptyList(),
    /** Which group of a menu it is in. Each starts a new line. */
    val part: Int = 0,
) {
    /** The same light, once it's known that it only goes on and off, whatever it says. */
    fun plain() = copy(dial = null, value = value.substringBefore(','))
}

/** Turns Home Assistant states into the controls under the waterline. */
object House {
    /** [plain] is for a light that says it can dim and can't: often a smart plug dressed up as one. */
    fun chip(state: JSONObject, room: String, plain: Boolean = false): Chip {
        val id = state.getString("entity_id")
        val domain = id.substringBefore('.')
        val s = state.optString("state", "unknown")
        val a = state.optJSONObject("attributes") ?: JSONObject()
        val gone = s == "unavailable" || s == "unknown"
        val name = shortName(a.optString("friendly_name", id.substringAfter('.').replace('_', ' ')), room).let { if (it.equals(room, ignoreCase = true)) KINDS[id.substringBefore('.')] ?: it else it }
        val on = s == "on"
        fun make(icon: String, value: String, lit: Boolean, call: HouseCall?, dial: Dial? = null) =
            Chip(id, name, icon, if (gone && domain !in RUNS) "Not responding" else value, lit && !gone, call.takeUnless { gone && domain !in RUNS }, dial.takeUnless { gone })
        return when (domain) {
            "light" -> {
                val pct = a.opt("brightness").let { (it as? Number)?.let { b -> (b.toFloat() / 255 * 100).roundToInt().coerceAtLeast(1) } }
                val dims = a.optJSONArray("supported_color_modes")?.let { m -> (0 until m.length()).any { m.getString(it) !in setOf("onoff", "unknown") } } ?: (pct != null)
                make(lightIcon(name), if (on && pct != null && dims && !plain) "On, $pct%" else onOff(on), on, HouseCall("light", if (on) "turn_off" else "turn_on"),
                    if (dims && !plain) Dial((if (on) pct ?: 100 else 0).toDouble(), 0.0, 100.0, 10.0) else null)
            }
            "switch", "input_boolean", "fan" -> make(if (domain == "fan") "fan" else "power", onOff(on), on, HouseCall(domain, if (on) "turn_off" else "turn_on"))
            "climate" -> climate(id, name, s, a, gone)
            "water_heater" -> hotWater(id, name, s, a, gone)
            // A garage door moves something heavy: it always needs a long press.
            "cover" -> make("garage", s.sentence(), s != "closed", HouseCall("cover", if (s == "closed") "open_cover" else "close_cover", hold = true))
            "scene" -> make("film", "Scene", false, HouseCall("scene", "turn_on"))
            "script" -> make("film", if (on) "Running" else "Run", on, HouseCall("script", "turn_on"))
            "binary_sensor" -> make("cam", if (on) "Active" else "All quiet", on, null)
            else -> make("dot", listOf(s, a.optString("unit_of_measurement")).filter { it.isNotEmpty() }.joinToString(" ").sentence(), false, null)
        }
    }

    private fun climate(id: String, name: String, s: String, a: JSONObject, gone: Boolean): Chip {
        if (gone) return Chip(id, name, "heat", "Not responding", false, null)
        fun text(key: String) = a.optString(key).takeIf { it != "null" }.orEmpty()
        fun n(key: String, other: Double) = (a.opt(key) as? Number)?.toDouble() ?: other
        val now = number(a.opt("current_temperature"))
        val want = a.opt("temperature") as? Number
        val low = number(a.opt("target_temp_low"))
        val high = number(a.opt("target_temp_high"))
        val boost = text("preset_mode").takeIf { it.isNotEmpty() && it != "none" }
        val busy = text("hvac_action").takeIf { it in BUSY }
        // A boost that can be asked for by the hour. Others only have it on or off.
        val timed = a.has("boost_minutes") && a.has("zone_id")
        val until = if (boost == null) "" else clock(text("boost_until"))
        val modes = a.list("hvac_modes")
        // Following its schedule is what it usually does, so only something else is worth the room.
        val how = when {
            s == "off" -> "Off"
            boost != null -> boost.sentence() + if (until.isEmpty()) "" else " until $until"
            busy != null -> busy.sentence()
            s == "heat" && "auto" in modes -> "Held"
            else -> ""
        }
        val menu = ArrayList<Chip>()
        fun option(label: String, icon: String, on: Boolean, part: Int, call: HouseCall) { menu += Chip(id, label, icon, if (on) "Now" else "", on, call, part = part) }
        val presets = a.list("preset_modes")
        for (m in modes.sortedBy { MODES.keys.indexOf(it).let { i -> if (i < 0) 99 else i } }) if (m != "off") {
            val (label, icon) = MODES[m] ?: (m.sentence() to "heat")
            option(if (m == "heat" && "auto" !in modes) "On" else label, icon, s == m && boost == null, 1, HouseCall("climate", "set_hvac_mode", with = mapOf("hvac_mode" to m)))
        }
        if ("off" in modes) option("Off", "power", s == "off", 1, HouseCall("climate", "set_hvac_mode", with = mapOf("hvac_mode" to "off")))
        // While one is running, ending it is what you came for.
        if (boost != null && "none" in presets) option("Stop ${boost.replace('_', ' ')}", "stop", false, 2,
            if (timed) HouseCall("hearth", "cancel_boost") else HouseCall("climate", "set_preset_mode", with = mapOf("preset_mode" to "none")))
        for (p in presets) when {
            p == "none" -> Unit
            p == "boost" && timed -> for (m in spells(n("boost_minutes", 60.0).toInt())) option("Boost ${spell(m)}", "fire", false, 2, HouseCall("hearth", "boost", with = mapOf("minutes" to m)))
            else -> option(p.sentence(), "fire", p == boost, 2, HouseCall("climate", "set_preset_mode", with = mapOf("preset_mode" to p)))
        }
        return Chip(id, name, "heat", listOf(if (now == null || until.isNotEmpty()) "" else "$now\u00b0 now", how).filter { it.isNotEmpty() }.joinToString(" \u00b7 ").ifEmpty { s.sentence() },
            busy == "heating", null,
            if (s == "off" || want == null) null else Dial(want.toDouble(), n("min_temp", 5.0), n("max_temp", 30.0), n("target_temp_step", .5).coerceAtLeast(.1)),
            big = when { s == "off" -> ""; want != null -> "${number(want)}\u00b0"; low != null && high != null -> "$low\u2013$high\u00b0"; else -> "" },
            note = text("reason"), menu = if (menu.size > 1) menu else emptyList())
    }

    /** A hot water tank. One looked after by Hearth can be boosted by the hour. */
    private fun hotWater(id: String, name: String, s: String, a: JSONObject, gone: Boolean): Chip {
        if (gone) return Chip(id, name, "drop", "Not responding", false, null)
        val hearth = a.has("set_by_hearth")
        val hot = if (hearth) a.optBoolean("heating") else s != "off"
        val until = clock(a.optString("boost_until"))
        val menu = ArrayList<Chip>()
        fun option(label: String, icon: String, on: Boolean, call: HouseCall) { menu += Chip(id, label, icon, if (on) "Now" else "", on, call, part = 1) }
        if (hearth) {
            for (m in spells(60)) option("Boost ${spell(m)}", "fire", false, HouseCall("hearth", "boost_hot_water", with = mapOf("minutes" to m), house = true))
            // Off by hand stays off, so there has to be a way back.
            if (a.optString("off_by_hand_since").let { it.isNotEmpty() && it != "null" }) option("Let Hearth run it", "clock", false, HouseCall("hearth", "resume_hot_water", house = true))
            else if (hot) option("Turn it off", "power", false, HouseCall("hearth", "stop_hot_water", house = true))
        } else for (m in a.list("operation_list")) option(m.sentence(), if (m == "off") "power" else "drop", m == s, HouseCall("water_heater", "set_operation_mode", with = mapOf("operation_mode" to m)))
        val now = number(a.opt("current_temperature"))
        val how = when { hearth && until.isNotEmpty() -> "Boost until $until"; hearth -> if (hot) "Heating" else "Off"; else -> s.sentence() }
        return Chip(id, if (hearth) "Hot water" else name, "drop", listOf(if (now == null) "" else "$now\u00b0 now", how).filter { it.isNotEmpty() }.joinToString(" \u00b7 "), hot, null,
            note = a.optString("status").takeIf { it != "null" }.orEmpty(), menu = menu)
    }

    /** Half an hour, an hour and two, and whatever the house usually does. */
    private fun spells(usual: Int) = listOf(30, 60, 120, usual).filter { it > 0 }.distinct().sorted()
    private fun spell(minutes: Int) = if (minutes % 60 == 0) "${minutes / 60} hour" + (if (minutes == 60) "" else "s") else if (minutes > 60) "${minutes / 60} h ${minutes % 60} min" else "$minutes min"
    /** A time from Home Assistant, by the clock on the wall. */
    private fun clock(at: String): String = runCatching { OffsetDateTime.parse(at).atZoneSameInstant(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm")) }.getOrDefault("")

    /** All that [chip] can do, as tiles: its temperature, then its menu. */
    fun options(chip: Chip): List<Chip> =
        listOfNotNull(chip.dial?.let { Chip(chip.entity, "Temperature", "heat", "", false, null, it, chip.big, part = 1) }) + chip.menu

    /** Tiles as they are laid out: each part starts on a line of its own. */
    fun lines(tiles: List<Chip>, columns: Int): List<List<Chip>> = tiles.groupBy { it.part }.values.flatMap { it.chunked(columns) }

    private fun JSONObject.list(key: String): List<String> = optJSONArray(key)?.let { l -> List(l.length()) { l.optString(it) } }.orEmpty()
    private val BUSY = setOf("heating", "cooling", "preheating", "drying", "defrosting")
    /** In the order they are offered. */
    private val MODES = linkedMapOf("auto" to ("Follow its schedule" to "clock"), "heat" to ("Keep one temperature" to "heat"), "cool" to ("Cool" to "snow"),
        "heat_cool" to ("Heat and cool" to "heat"), "dry" to ("Dry" to "drop"), "fan_only" to ("Fan only" to "fan"))

    fun camera(state: JSONObject, room: String): Camera {
        val id = state.getString("entity_id")
        val a = state.optJSONObject("attributes") ?: JSONObject()
        val name = shortName(a.optString("friendly_name", id.substringAfter('.').replace('_', ' ')), room).let(Callers::plain)
        return Camera(id, name, Callers.live(a.optInt("supported_features")), state.optString("state") != "unavailable")
    }

    /** What the control should show the instant it is pressed, before Home Assistant confirms. */
    fun pressed(chip: Chip): Chip = when (chip.call?.service) {
        "turn_on" -> if (chip.call.domain in RUNS) chip.copy(value = "Running") else chip.copy(value = "On", lit = true, call = chip.call.copy(service = "turn_off"))
        "turn_off" -> chip.copy(value = "Off", lit = false, call = chip.call.copy(service = "turn_on"))
        "open_cover" -> chip.copy(value = "Opening", lit = true)
        "close_cover" -> chip.copy(value = "Closing")
        else -> chip
    }

    /** Whether a light asked for [asked]% is really one that only goes on and off: it says it's at full all the same. */
    fun deaf(asked: Int, now: Chip): Boolean = asked in 1..90 && now.lit && (now.dial?.now ?: 0.0) >= 99

    /** [chip] with [option] from its menu just picked. */
    fun chosen(chip: Chip, option: Chip): Chip = chip.copy(value = option.label, menu = chip.menu.map { it.copy(lit = it.label == option.label, value = if (it.label == option.label) "Now" else "") })

    /** Something named only after its room says what it is instead: "Den" twice on one panel helps nobody. */
    private val KINDS = mapOf("climate" to "Heating", "light" to "Lights", "fan" to "Fan", "cover" to "Blinds")

    /** "Den Lamp" in the Den is just "Lamp". */
    fun shortName(name: String, room: String): String {
        val rest = if (room.isNotEmpty() && name.startsWith("$room ", ignoreCase = true)) name.substring(room.length + 1) else name
        return rest.replaceFirstChar(Char::uppercaseChar)
    }

    /** The controls a room starts with: lights first, then heating and doors. */
    fun defaults(entities: List<String>): List<String> {
        val order = listOf("light", "climate", "cover", "switch", "scene", "script")
        return entities.filter { it.substringBefore('.') in order }
            .sortedBy { order.indexOf(it.substringBefore('.')) }
            .let { all -> all.filter { it.startsWith("light.") }.take(3) + all.filterNot { it.startsWith("light.") } }
            .take(MAX_CHIPS)
    }

    /** One step up or down, to a whole step. */
    fun turned(chip: Chip, steps: Int): Chip {
        val d = chip.dial ?: return chip
        val next = (((d.now / d.step).roundToInt() + steps) * d.step).coerceIn(d.min, d.max)
        val dial = d.copy(now = Math.round(next * 100) / 100.0)
        return if (chip.entity.startsWith("light.")) {
            val on = dial.now > 0
            chip.copy(value = if (on) "On, ${dial.now.roundToInt()}%" else "Off", lit = on, dial = dial, call = chip.call?.copy(service = if (on) "turn_off" else "turn_on"))
        } else chip.copy(big = "${number(dial.now)}\u00b0", dial = dial)
    }

    /** What to ask Home Assistant for, to make [chip] so. */
    fun setting(chip: Chip): Pair<HouseCall, JSONObject> {
        val now = checkNotNull(chip.dial).now
        val data = JSONObject().put("entity_id", chip.entity)
        return when {
            !chip.entity.startsWith("light.") -> HouseCall(chip.entity.substringBefore('.'), "set_temperature") to data.put("temperature", now)
            now > 0 -> HouseCall("light", "turn_on") to data.put("brightness_pct", now.roundToInt())
            else -> HouseCall("light", "turn_off") to data
        }
    }

    /** The room in a line, for when its controls are tucked away: only what is worth knowing. */
    fun brief(chips: List<Chip>): List<String> {
        val said = ArrayList<String>()
        val lights = chips.filter { it.entity.startsWith("light.") && it.lit }
        when (lights.size) {
            0 -> if (chips.any { it.entity.startsWith("light.") }) said += "Lights off"
            1 -> said += "${lights[0].label} on"
            else -> said += "${lights.size} lights on"
        }
        for (c in chips) when (c.entity.substringBefore('.')) {
            "climate" -> said += c.value.substringBefore(" now").substringBefore(" \u00b7 ")
            "cover" -> said += "${c.label} ${c.value.lowercase()}"
            "binary_sensor" -> if (c.lit) said += c.label
            "sensor" -> said += c.value
        }
        return said.take(4)
    }

    /** The same, for a line that has a sign for each: which one, and what it says. */
    fun telling(chips: List<Chip>): List<Pair<String, String>> = buildList {
        val lights = chips.filter { it.entity.startsWith("light.") }
        val on = lights.filter { it.lit }
        if (lights.isNotEmpty()) add(on.ifEmpty { lights }.first().icon to if (on.isEmpty()) "Off" else if (on.size > 1) "${on.size} on" else on[0].value.substringAfter(", "))
        for (c in chips) when (c.entity.substringBefore('.')) {
            "climate" -> add(c.icon to c.value.substringBefore(" now").substringBefore(" \u00b7 "))
            "cover" -> add(c.icon to "${c.label} ${c.value.lowercase()}")
            "binary_sensor" -> if (c.lit) add(c.icon to c.label)
            "sensor" -> add(c.icon to c.value)
        }
    }.filter { it.second.isNotEmpty() }

    const val AREAS_TEMPLATE = "{% for a in areas() %}{{ [a, area_name(a)] | tojson }}\n{% endfor %}"

    /** Everything that could be a control, a line each. Two parts, because Home Assistant limits how long an answer can be. */
    fun choicesTemplates() = listOf(listOf("light", "climate", "water_heater", "cover", "switch", "fan", "scene", "script", "input_boolean", "binary_sensor"), listOf("sensor")).map { domains ->
        domains.joinToString("") {
            // Whether a light says it can dim, so that set-up can offer to say otherwise.
            val dims = if (it == "light") ", (s.attributes.supported_color_modes | default([], true) | reject('in', ['onoff', 'unknown']) | list | count) > 0" else ""
            "{% for s in (states.$it | rejectattr('entity_id', 'is_hidden_entity') | list)[:1800] %}{{ [s.entity_id, s.name, area_id(s.entity_id)$dims] | tojson }}\n{% endfor %}"
        }
    }

    /**
     * Heating often belongs to no room in Home Assistant, but is named after one. [areas] is id and name, and [items] is
     * what [choicesTemplates] found: the same, with rooms filled in where the name says which.
     */
    fun placed(items: List<JSONArray>, areas: List<Pair<String, String>>): List<JSONArray> {
        // The longest name first: "Hall Cupboard" isn't in the Hall.
        val rooms = areas.sortedByDescending { it.second.length }
        return items.map { i ->
            if (!i.isNull(2) && i.optString(2).isNotEmpty()) return@map i
            val name = i.getString(1)
            val room = rooms.firstOrNull { (_, r) -> r.isNotEmpty() && (name.equals(r, true) || name.startsWith("$r ", true)) } ?: return@map i
            JSONArray(i.toString()).put(2, room.first)
        }
    }

    /** One JSON list from a template that writes a list on each line. */
    fun lines(text: String): List<JSONArray> = text.lineSequence().map { it.trim() }.filter { it.startsWith("[") }.map(::JSONArray).toList()

    const val MAX_CHIPS = 8
    const val MAX_CAMERAS = 8
    val ENTITY = Regex("[a-z0-9_]+\\.[a-z0-9_]+")
    private val RUNS = setOf("scene", "script")

    private fun onOff(on: Boolean) = if (on) "On" else "Off"
    private fun String.sentence() = replace('_', ' ').replaceFirstChar(Char::uppercaseChar)
    private fun lightIcon(name: String) = when {
        "tree" in name.lowercase() -> "tree"
        "ambilight" in name.lowercase() -> "ambi"
        else -> "lamp"
    }
    private fun number(v: Any?): String? = (v as? Number)?.toDouble()?.let { if (it % 1.0 == 0.0) it.toInt().toString() else "%.1f".format(java.util.Locale.ROOT, it) }
}

/** The states Home Assistant has told us about, kept up to date from its short messages. */
class HouseStates {
    private val all = HashMap<String, JSONObject>()

    operator fun get(id: String): JSONObject? = all[id]

    /** Takes one "subscribe_entities" event and says what it changed: each entity, with the state it had before if it had one. */
    fun take(event: JSONObject): Map<String, String?> {
        val changed = LinkedHashMap<String, String?>()
        event.optJSONObject("a")?.let { added ->
            for (id in added.keys()) {
                val e = added.getJSONObject(id)
                changed[id] = all[id]?.optString("state")
                all[id] = JSONObject().put("entity_id", id).put("state", e.optString("s")).put("attributes", e.optJSONObject("a") ?: JSONObject()).put("at", e.optDouble("lc", 0.0))
            }
        }
        event.optJSONObject("c")?.let { diffs ->
            for (id in diffs.keys()) {
                val was = all[id] ?: continue
                changed[id] = was.optString("state")
                val more = diffs.getJSONObject(id).optJSONObject("+")
                val attributes = was.getJSONObject("attributes")
                more?.optJSONObject("a")?.let { a -> for (k in a.keys()) attributes.put(k, a.get(k)) }
                diffs.getJSONObject(id).optJSONObject("-")?.optJSONArray("a")?.let { a -> for (i in 0 until a.length()) attributes.remove(a.getString(i)) }
                if (more?.has("s") == true) was.put("state", more.getString("s"))
                if (more?.has("lc") == true) was.put("at", more.getDouble("lc"))
            }
        }
        event.optJSONArray("r")?.let { gone -> for (i in 0 until gone.length()) gone.getString(i).let { id -> all[id]?.let { changed[id] = it.optString("state"); it.put("state", "unavailable") } } }
        return changed
    }
}
