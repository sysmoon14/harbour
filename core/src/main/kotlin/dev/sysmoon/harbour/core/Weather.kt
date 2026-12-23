package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/** The weather by the clock: an icon, and how warm it is outside. */
data class Weather(val icon: String, val words: String) {
    companion object {
        /** Every weather entity a house has, a line for each. Ones made up from a template come last: they are usually there for show. */
        const val TEMPLATE = "{% set made = integration_entities('template') %}{% for s in states.weather | rejectattr('entity_id', 'in', made) | list + states.weather | selectattr('entity_id', 'in', made) | list %}{{ [s.entity_id, s.name] | tojson }}\n{% endfor %}"

        /** Entity and name, best guess first. */
        fun choices(answer: String): List<Pair<String, String>> = answer.lines().filter { it.startsWith("[") }.map { JSONArray(it) }.map { it.getString(0) to it.getString(1) }.filter { House.ENTITY.matches(it.first) }

        fun of(state: JSONObject): Weather? {
            val now = (state.optJSONObject("attributes")?.opt("temperature") as? Number)?.toDouble() ?: return null
            val icon = when (state.optString("state")) {
                "sunny" -> "sun"
                "clear-night" -> "moon"
                "rainy", "pouring", "hail" -> "rain"
                "lightning", "lightning-rainy" -> "bolt"
                "snowy", "snowy-rainy" -> "snow"
                "fog" -> "fog"
                "windy", "windy-variant" -> "wind"
                "unavailable", "unknown" -> return null
                else -> "cloud"
            }
            return Weather(icon, "${now.roundToInt()}\u00b0")
        }
    }
}
