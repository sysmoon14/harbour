package dev.sysmoon.harbour.tv.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import kotlinx.serialization.builtins.serializer
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore("settings")

/** Where Home Assistant's broker is, and what to call things there. */
@kotlinx.serialization.Serializable
data class MqttConfig(
    val enabled: Boolean = false,
    val host: String = "",
    val port: Int = 1883,
    val username: String = "",
    val password: String = "",
    val discoveryPrefix: String = "homeassistant",
    val baseTopic: String = "harbour",
    /** Over TLS (usually port 8883), checked against the TV's trusted certificates. */
    val tls: Boolean = false,
)

/** A channel somebody chose, by every stream it had at the time. Its provider can rename it, or drop the best copy, and it's still found. */
@kotlinx.serialization.Serializable
data class Marked(val ids: List<String>, val streams: List<String> = emptyList())

/** A child's own live TV: which channels they may have, their favourites, and what they've been watching. */
@kotlinx.serialization.Serializable
data class Child(
    /** Their favourites, in order. Null until they have some of their own, and until then they're everybody's. */
    val stars: List<Marked>? = null,
    /** Ids, newest first. */
    val recents: List<String> = emptyList(),
    /** The lists they may have, by [dev.sysmoon.harbour.tv.Lists]' names. Null is every channel there is. */
    val lists: Set<String>? = null,
    /** Theirs or not, whatever list they're in. */
    val yes: List<Marked> = emptyList(),
    val no: List<Marked> = emptyList(),
) {
    /** There's something they can't have. */
    val limited get() = lists != null || no.isNotEmpty()
}

/** Channels somebody has put together in Silo, by their ids here, in order. */
@kotlinx.serialization.Serializable
data class Collected(val id: String, val name: String, val channels: List<String>)

/** What downloading a playlist has shown about it. */
@kotlinx.serialization.Serializable
data class Learnt(
    /** Where the playlist itself says its guide is. */
    val guides: List<String> = emptyList(),
    /** Since when it has come back about as short as it did last time, which was too short to believe. */
    val shortSince: Long = 0,
    /** For Silo's channels, which of the guides that Harbour channels has had was read last for what's over with, and for which of them. */
    val guide: String = "",
    /** When all of Silo's guide was last read, and for which channels. In between it's only the next couple of days. */
    val whole: Long = 0,
    val of: Int = 0,
    /** When a playlist's own guide was last read, and whether channels have come since that it may have something for. */
    val read: Long = 0,
    val more: Boolean = false,
)

/** North West HD, in Sky's own numbering. */
internal const val DEFAULT_SKY_REGION = 45

/** With [silo], the TV's channels come from there, and what was said of those it had of its own before that is left just as it was. */
class Settings(private val context: Context, silo: Boolean = false) {
    private val store get() = context.dataStore

    @Suppress("PropertyName") private val Keys = Names(if (silo) "silo_" else "")
    /** [own] goes before the names of whatever is about the playlists, rather than about whoever is watching. */
    private class Names(own: String) {
        val recents = stringPreferencesKey("recent_channels")
        val myTeams = stringSetPreferencesKey("my_teams")
        val competitions = stringSetPreferencesKey("competitions")
        val footballPicks = stringPreferencesKey(own + "football_picks")
        val sportsGuides = booleanPreferencesKey(own + "sports_guides")
        val reminders = stringPreferencesKey("reminders")
        val mqtt = stringPreferencesKey("mqtt")
        val homeId = stringPreferencesKey("home_id")
        val homeName = stringPreferencesKey("home_name")
        val goalAlerts = booleanPreferencesKey("goal_alerts")
        val recentSearches = stringPreferencesKey("recent_searches")
        val lastChannel = stringPreferencesKey("last_channel")
        val hiddenGroups = stringSetPreferencesKey(own + "hidden_groups")
        val mergeDuplicates = booleanPreferencesKey(own + "merge_duplicates")
        val skyLayout = booleanPreferencesKey(own + "sky_layout")
        val skyRegion = intPreferencesKey(own + "sky_region")
        val skyExtraGroups = stringSetPreferencesKey(own + "sky_extra_groups")
        val skyOverrides = stringSetPreferencesKey(own + "sky_overrides")
        val pinnedStreams = stringSetPreferencesKey(own + "pinned_streams")
        val streamFailures = stringSetPreferencesKey(own + "stream_failures")
        val backupEpgUrls = stringPreferencesKey(own + "backup_epg_urls")
        val resumeLastChannel = booleanPreferencesKey("resume_last_channel")
        val tunnelling = booleanPreferencesKey("tunnelling")
        val zoom = stringPreferencesKey("zoom")
        val idleStopHours = intPreferencesKey("idle_stop_hours")
        val lastSection = stringPreferencesKey(own + "last_section")
        val lastGroup = stringPreferencesKey(own + "last_group")
        val children = stringPreferencesKey("children")
        val learnt = stringPreferencesKey(own + "learnt")
        // Named afresh when it began to bring pictures for everybody, so a TV that's just been updated doesn't go a day without them.
        val gapsFilled = longPreferencesKey(own + "gaps_filled_pictures")
        val stars = stringPreferencesKey("silo_stars")
        val given = stringPreferencesKey("silo_children")
        val collected = stringPreferencesKey("silo_collections")
    }

    /** By the playlist's id. All of it can be learnt again, so it's in no backup. */
    suspend fun learnt(source: Long): Learnt = learnt(store.data.first())[source] ?: Learnt()
    suspend fun learn(source: Long, what: (Learnt) -> Learnt) = store.edit { p -> learnt(p).let { p[Keys.learnt] = json.encodeToString(learntMap, it + (source to what(it[source] ?: Learnt()))) } }
    private fun learnt(p: Preferences): Map<Long, Learnt> = p[Keys.learnt]?.let { runCatching { json.decodeFromString(learntMap, it) }.getOrNull() } ?: emptyMap()

    /** When the channels the providers have no listings for were last given some from elsewhere. */
    suspend fun gapsFilled(): Long = store.data.first()[Keys.gapsFilled] ?: 0
    suspend fun setGapsFilled(at: Long) = store.edit { it[Keys.gapsFilled] = at }

    /** Fill foreign sports channels' listings from other countries' guides (on by default). */
    suspend fun sportsGuides(): Boolean = store.data.first()[Keys.sportsGuides] ?: true
    suspend fun setSportsGuides(on: Boolean) = store.edit { it[Keys.sportsGuides] = on }

    // Every setting lives in one file and any write wakes every flow. These two set off a week of
    // fixtures being read, so they speak up only when they change themselves.
    /** Football: ESPN ids of the user's clubs. */
    val myTeams: Flow<Set<String>> = store.data.map { it[Keys.myTeams] ?: emptySet() }.distinctUntilChanged()
    suspend fun toggleMyTeam(id: String) = store.edit { p ->
        val old = p[Keys.myTeams] ?: emptySet()
        p[Keys.myTeams] = if (id in old) old - id else old + id
    }

    suspend fun setMyTeam(id: String, on: Boolean) = store.edit { p -> p[Keys.myTeams] = (p[Keys.myTeams] ?: emptySet()).let { if (on) it + id else it - id } }

    /** Competitions shown on the Sports screen (Competition names); the defaults until set. */
    val competitions: Flow<Set<String>> = store.data.map { it[Keys.competitions] ?: Competition.DEFAULT }.distinctUntilChanged()
    suspend fun competitions(): Set<String> = competitions.first()
    suspend fun setCompetitions(names: Set<String>) = store.edit { it[Keys.competitions] = names }

    /** Streams that showed each competition before (competition name → [streamKey]s, newest first; channel ids from older versions). */
    suspend fun footballPicks(): Map<String, List<String>> =
        store.data.first()[Keys.footballPicks]?.let { runCatching { json.decodeFromString(picksSerializer, it) }.getOrNull() } ?: emptyMap()
    suspend fun recordFootballPicks(competition: String, keys: List<String>) = store.edit { p ->
        val old = p[Keys.footballPicks]?.let { runCatching { json.decodeFromString(picksSerializer, it) }.getOrNull() } ?: emptyMap()
        val list = (keys + old[competition].orEmpty().filterNot { it in keys }).take(24)
        p[Keys.footballPicks] = json.encodeToString(picksSerializer, old + (competition to list))
    }

    /** Recently watched channel ids, newest first. */
    val recents: Flow<List<String>> = store.data.map { p -> p[Keys.recents]?.split(',')?.filter { it.isNotEmpty() } ?: emptyList() }
    suspend fun recents(): List<String> = recents.first()
    suspend fun pushRecent(id: String) = store.edit { p ->
        val old = p[Keys.recents]?.split(',')?.filter { it.isNotEmpty() } ?: emptyList()
        p[Keys.recents] = (listOf(id) + (old - id)).take(RECENTS_MAX).joinToString(",")
    }

    /** The last few searches that led somewhere (something was played or a reminder set), newest first. */
    val recentSearches: Flow<List<String>> = store.data.map { p -> p[Keys.recentSearches]?.split('\n')?.filter { it.isNotBlank() } ?: emptyList() }
    suspend fun pushRecentSearch(query: String) = store.edit { p ->
        val q = query.trim().replace('\n', ' ')
        if (q.length < 2) return@edit
        val old = p[Keys.recentSearches]?.split('\n')?.filter { it.isNotBlank() } ?: emptyList()
        p[Keys.recentSearches] = (listOf(q) + old.filterNot { it.equals(q, ignoreCase = true) }).take(8).joinToString("\n")
    }

    val reminders: Flow<List<Reminder>> = store.data.map { p ->
        p[Keys.reminders]?.let { runCatching { json.decodeFromString(reminderList, it) }.getOrNull() } ?: emptyList()
    }
    suspend fun updateReminders(transform: (List<Reminder>) -> List<Reminder>) = store.edit { p ->
        val old = p[Keys.reminders]?.let { runCatching { json.decodeFromString(reminderList, it) }.getOrNull() } ?: emptyList()
        p[Keys.reminders] = json.encodeToString(reminderList, transform(old))
    }

    /** "Every episode" and "every My teams match": what [ReminderRules] keeps the reminders above filled in from. */
    val reminderRules: Flow<List<ReminderRule>> = store.data.map { it.rules() }
    /** Changes reminders and rules together, so cancelling one showing can't race a rule putting it back. */
    suspend fun editReminders(transform: (List<Reminder>, List<ReminderRule>) -> Pair<List<Reminder>, List<ReminderRule>>) = store.edit { p ->
        val old = p[Keys.reminders]?.let { runCatching { json.decodeFromString(reminderList, it) }.getOrNull() } ?: emptyList()
        val (reminders, rules) = transform(old, p.rules())
        p[Keys.reminders] = json.encodeToString(reminderList, reminders)
        p[reminderRulesKey] = json.encodeToString(ruleList, rules)
    }
    private fun Preferences.rules(): List<ReminderRule> =
        this[reminderRulesKey]?.let { runCatching { json.decodeFromString(ruleList, it) }.getOrNull() } ?: emptyList()
    private val reminderRulesKey = stringPreferencesKey("reminder_rules")
    private val ruleList = kotlinx.serialization.builtins.ListSerializer(ReminderRule.serializer())
    /** [resumeLastChannel] as it changes, for the switch in the TV's own Settings. */
    val resumesLastChannel: Flow<Boolean> = store.data.map { it[Keys.resumeLastChannel] ?: true }

    suspend fun setSkyOverrides(overrides: Map<Int, String>) = store.edit { p ->
        p[Keys.skyOverrides] = overrides.map { (n, k) -> "$n=$k" }.toSet()
    }

    suspend fun hiddenGroups(): Set<String> = store.data.first()[Keys.hiddenGroups] ?: emptySet()
    suspend fun setHiddenGroups(groups: Set<String>) = store.edit { it[Keys.hiddenGroups] = groups }
    /** In one go, so two changes at once can't lose one another. */
    suspend fun editHiddenGroups(change: (Set<String>) -> Set<String>) = store.edit { it[Keys.hiddenGroups] = change(it[Keys.hiddenGroups] ?: emptySet()) }

    /** Fold backup / other-quality copies of a channel into one row (on by default). */
    suspend fun mergeDuplicates(): Boolean = store.data.first()[Keys.mergeDuplicates] ?: true
    suspend fun setMergeDuplicates(merge: Boolean) = store.edit { it[Keys.mergeDuplicates] = merge }

    /** Sky layout: channels numbered and grouped like a Sky box, plus any provider groups picked as extras. */
    val skyLayout: Flow<Boolean> = store.data.map { it[Keys.skyLayout] ?: false }
    suspend fun skyLayout(): Boolean = skyLayout.first()
    suspend fun skyRegion(): Int = store.data.first()[Keys.skyRegion] ?: DEFAULT_SKY_REGION
    val skyExtraGroups: Flow<Set<String>> = store.data.map { it[Keys.skyExtraGroups] ?: emptySet() }
    suspend fun skyExtraGroups(): Set<String> = skyExtraGroups.first()
    suspend fun setSky(enabled: Boolean, region: Int, extraGroups: Set<String>) = store.edit {
        it[Keys.skyLayout] = enabled
        it[Keys.skyRegion] = region
        it[Keys.skyExtraGroups] = extraGroups
    }

    /** Hand-picked Sky matches: Sky number → the channel's [streamKey]. */
    suspend fun skyOverrides(): Map<Int, String> = (store.data.first()[Keys.skyOverrides] ?: emptySet())
        .mapNotNull { e -> e.split('=', limit = 2).takeIf { it.size == 2 }?.let { (n, k) -> n.toIntOrNull()?.let { it to k } } }
        .toMap()
    suspend fun setSkyOverride(number: Int, streamKey: String?) = store.edit { prefs ->
        val rest = (prefs[Keys.skyOverrides] ?: emptySet()).filterNot { it.startsWith("$number=") }.toSet()
        prefs[Keys.skyOverrides] = if (streamKey == null) rest else rest + "$number=$streamKey"
    }

    /** The stream the viewer picked for a row ("row id=stream id"), played first until unpinned. */
    suspend fun pinnedStreams(): Map<String, String> = (store.data.first()[Keys.pinnedStreams] ?: emptySet())
        .mapNotNull { e -> e.split('=', limit = 2).takeIf { it.size == 2 }?.let { (r, s) -> r to s } }
        .toMap()
    suspend fun setPinnedStream(rowId: String, streamId: String?) = store.edit { prefs ->
        val rest = (prefs[Keys.pinnedStreams] ?: emptySet()).filterNot { it.startsWith("$rowId=") }.toSet()
        prefs[Keys.pinnedStreams] = if (streamId == null) rest else rest + "$rowId=$streamId"
    }

    /** Recent failure times per stream id, for moving unreliable streams down ("id=t1,t2"). */
    suspend fun streamFailures(): Map<String, List<Long>> = (store.data.first()[Keys.streamFailures] ?: emptySet())
        .mapNotNull { e ->
            e.split('=', limit = 2).takeIf { it.size == 2 }?.let { (id, ts) -> id to ts.split(',').mapNotNull { it.toLongOrNull() } }
        }
        .toMap()
    suspend fun setStreamFailures(id: String, times: List<Long>, keepAfter: Long) = store.edit { prefs ->
        // Drop this stream's old entry and any stream whose failures have all aged out.
        val rest = (prefs[Keys.streamFailures] ?: emptySet()).filterNot {
            it.startsWith("$id=") || (it.substringAfterLast(',').substringAfter('=').toLongOrNull() ?: 0L) < keepAfter
        }.toSet()
        prefs[Keys.streamFailures] = if (times.isEmpty()) rest else rest + "$id=${times.joinToString(",")}"
    }

    /** Extra XMLTV feeds used only for channels the provider's guide doesn't cover. One URL per line. */
    suspend fun backupEpgUrls(): List<String> = (store.data.first()[Keys.backupEpgUrls] ?: "")
        .lines().map { it.trim() }.filter { it.startsWith("http") }
    suspend fun setBackupEpgUrls(urls: List<String>) = store.edit { it[Keys.backupEpgUrls] = urls.joinToString("\n") }

    /** Tunnelled playback (decoder straight to display). Switched off for good on a box whose audio path can't do it. */
    suspend fun tunnelling(): Boolean = store.data.first()[Keys.tunnelling] ?: true
    suspend fun setTunnelling(on: Boolean) = store.edit { it[Keys.tunnelling] = on }
    suspend fun resumeLastChannel(): Boolean = store.data.first()[Keys.resumeLastChannel] ?: true
    suspend fun setResumeLastChannel(on: Boolean) = store.edit { it[Keys.resumeLastChannel] = on }
    /** Picture zoom mode name (see player Zoom). */
    suspend fun zoom(): String = store.data.first()[Keys.zoom] ?: "FIT"
    suspend fun setZoom(name: String) = store.edit { it[Keys.zoom] = name }

    /** A note for a goal in a My teams match, while something else is on. */
    val goalAlerts: Flow<Boolean> = store.data.map { it[Keys.goalAlerts] ?: false }.distinctUntilChanged()
    suspend fun setGoalAlerts(on: Boolean) = store.edit { it[Keys.goalAlerts] = on }
    /** Hours of unattended playback before "Still watching?" (0 = never ask). */
    val idleStopHours: Flow<Int> = store.data.map { it[Keys.idleStopHours] ?: DEFAULT_IDLE_STOP_HOURS }
    suspend fun idleStopHours(): Int = idleStopHours.first()
    suspend fun setIdleStopHours(hours: Int) = store.edit { it[Keys.idleStopHours] = hours.coerceIn(0, 24) }
    /** Where the guide was last left: nav rail section and group, restored on the next launch. */
    suspend fun lastPlace(): Pair<String?, String?> = store.data.first().let { it[Keys.lastSection] to it[Keys.lastGroup] }
    suspend fun setLastPlace(section: String?, group: String?) = store.edit {
        if (section == null) it.remove(Keys.lastSection) else it[Keys.lastSection] = section
        if (group == null) it.remove(Keys.lastGroup) else it[Keys.lastGroup] = group
    }

    suspend fun lastChannelId(): String? = store.data.first()[Keys.lastChannel]
    suspend fun setLastChannelId(id: String) = store.edit { it[Keys.lastChannel] = id }

    /** What live TV is for each child, by their profile. */
    val children: Flow<Map<String, Child>> = store.data.map { it[Keys.children] }.distinctUntilChanged().map(::read)
    suspend fun children(): Map<String, Child> = children.first()
    /** Changes them all together, so two changes at once can't lose one another. */
    suspend fun editChildren(change: (Map<String, Child>) -> Map<String, Child>) { store.edit { p -> p[Keys.children] = json.encodeToString(childMap, change(read(p[Keys.children]))) } }
    private fun read(kept: String?): Map<String, Child> = kept?.let { runCatching { json.decodeFromString(childMap, it) }.getOrNull() } ?: emptyMap()

    // For channels that come from Silo.
    suspend fun stars(): Stars = store.data.first()[Keys.stars]?.let { runCatching { json.decodeFromString(Stars.serializer(), it) }.getOrNull() } ?: Stars()
    suspend fun editStars(change: (Stars) -> Stars) { store.edit { p -> p[Keys.stars] = json.encodeToString(Stars.serializer(), change(p[Keys.stars]?.let { runCatching { json.decodeFromString(Stars.serializer(), it) }.getOrNull() } ?: Stars())) } }
    /** What Silo lets each child have, by its own names for the channels. One who isn't here hasn't been asked about yet. */
    suspend fun given(): Map<String, Set<String>> = store.data.first()[Keys.given]?.let { runCatching { json.decodeFromString(givenMap, it) }.getOrNull() } ?: emptyMap()
    /** The collections each person has in Silo. Whoever's channels the TV has are under "". */
    suspend fun collected(): Map<String, List<Collected>> = store.data.first()[Keys.collected]?.let { runCatching { json.decodeFromString(collectedMap, it) }.getOrNull() } ?: emptyMap()
    suspend fun setCollected(all: Map<String, List<Collected>>) = store.edit { it[Keys.collected] = json.encodeToString(collectedMap, all) }
    suspend fun setGiven(given: Map<String, Set<String>>) = store.edit { it[Keys.given] = json.encodeToString(givenMap, given) }

    val mqtt: Flow<MqttConfig> = store.data.map { it[Keys.mqtt] }.distinctUntilChanged().map { kept -> kept?.let { runCatching { json.decodeFromString(MqttConfig.serializer(), it) }.getOrNull() } ?: MqttConfig() }
    suspend fun mqtt(): MqttConfig = mqtt.first()
    suspend fun setMqtt(m: MqttConfig) = store.edit { it[Keys.mqtt] = json.encodeToString(MqttConfig.serializer(), m) }

    /** Who this TV is to Home Assistant. It's this TV's own, so it's in no backup. */
    suspend fun homeAs(): Pair<String, String>? = store.data.first().let { p -> p[Keys.homeId]?.let { it to p[Keys.homeName].orEmpty() } }
    suspend fun setHomeAs(id: String, name: String) = store.edit { it[Keys.homeId] = id; it[Keys.homeName] = name }

    // ---- For the phone page and backups
    suspend fun setMyTeams(ids: Set<String>) = store.edit { it[Keys.myTeams] = ids }
    /** Replaces every hand-picked stream (row id → stream id). */
    suspend fun setPinnedStreams(pins: Map<String, String>) = store.edit { it[Keys.pinnedStreams] = pins.map { (row, stream) -> "$row=$stream" }.toSet() }

    companion object {
        const val DEFAULT_IDLE_STOP_HOURS = 4
        private const val RECENTS_MAX = 20
        private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        private val reminderList = kotlinx.serialization.builtins.ListSerializer(Reminder.serializer())
        private val childMap = kotlinx.serialization.builtins.MapSerializer(String.serializer(), Child.serializer())
        private val collectedMap = kotlinx.serialization.builtins.MapSerializer(String.serializer(), kotlinx.serialization.builtins.ListSerializer(Collected.serializer()))
        private val givenMap = kotlinx.serialization.builtins.MapSerializer(String.serializer(), kotlinx.serialization.builtins.SetSerializer(String.serializer()))
        private val learntMap = kotlinx.serialization.builtins.MapSerializer(Long.serializer(), Learnt.serializer())
        private val picksSerializer = kotlinx.serialization.builtins.MapSerializer(
            String.serializer(),
            kotlinx.serialization.builtins.ListSerializer(String.serializer()),
        )
    }
}
