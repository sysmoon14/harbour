package dev.sysmoon.harbour.channels

import dev.sysmoon.harbour.tv.Logs
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.security.SecureRandom

/** What the container has to remember that the TVs have no use for. */
@Serializable
data class Memory(
    /** What a phone that has given the PIN shows from then on. */
    val key: String = secret(32),
    /** Part of the addresses Silo uses. They lead to streams with the provider's login in them, so they can't be guessed. */
    val token: String = secret(24),
    /** Empty until somebody opens the page of a new one and chooses. */
    val pin: String = "%06d".format(random.nextInt(1_000_000)),
    /** Whether somebody chose that. One that was made up is in the log, or nobody would know it. */
    val chosen: Boolean = false,
    /**
     * Ask the provider whether a stream is free before one starts. It was called "ask" when it was on unless somebody turned it off, and was
     * written down either way, so what's there under that name says nothing of what anybody chose.
     */
    @SerialName("ask_first") val ask: Boolean = false,
    val names: List<Lasting.Name> = emptyList(),
    /** Whether Silo is told of the channels that are only there for the football, and those that have been found. */
    val football: Boolean = false,
    val matches: List<Football.Seen> = emptyList(),
    val vpn: Vpn.Choice = Vpn.Choice(),
    /** What PIA gave for that login, so that starting again doesn't depend on its website. */
    val signed: Vpn.Signed? = null,
    /** The TVs that go through the VPN by way of here. */
    val tvs: List<Guest> = emptyList(),
    /** What it takes to ask Silo what everybody watches, for the suggestions. */
    val viewing: Viewing.Key? = null,
)

/** A TV that has been let in. [id] is made from what it was given to say who it is, which isn't kept. */
@Serializable
data class Guest(val id: String, val name: String)

private val random = SecureRandom()
internal fun secret(length: Int) = String(CharArray(length) { LETTERS[random.nextInt(LETTERS.length)] })
private const val LETTERS = "abcdefghijkmnpqrstuvwxyz23456789"

/** [Memory], in a file. A power cut leaves the old one or the new one, never half of either, and the one before is kept beside it in case the disk had other ideas. */
class Kept(private val file: File, given: String? = null) {
    private val last = File(file.path + ".last")
    /** The PIN is one of the container's own settings, so this isn't where it's changed. */
    val fixed = given != null

    /** Only where there's nothing at all yet can whoever comes first choose the PIN. If there's something to get at, there's one in the log. */
    @Volatile var now: Memory = file.absoluteFile.parentFile.list().isNullOrEmpty().let { new -> read() ?: (if (new) Memory(pin = "") else Memory()).also(::write) }
        private set
    init { if (given != null) change { it.copy(pin = given, chosen = true) } }

    @Synchronized fun change(how: (Memory) -> Memory) { val new = how(now); if (new != now) { write(new); now = new } }

    /** A new PIN. Whoever is in already stays in. */
    fun choose(pin: String) {
        val p = pin.trim()
        if (fixed) throw Said("The PIN is in the container\u2019s settings on your server. Change it there")
        if (!PIN.matches(p)) throw Said("A PIN is 6 to 12 digits")
        change { it.copy(pin = p, chosen = true) }
    }
    /** The first one, from somebody who has only just opened the page. False if somebody else got there first. */
    @Synchronized fun claim(pin: String): Boolean = now.pin.isEmpty().also { if (it) choose(pin) }

    /** Another file, in the same folder. */
    fun beside(name: String) = File(file.absoluteFile.parentFile, name)

    /** Lets a TV in, and gives what it has to say from now on. */
    fun welcome(name: String): String = secret(32).also { pass -> change { it.copy(tvs = it.tvs + Guest(hash(pass), name.trim().take(60).ifEmpty { "A TV" })) } }
    /** Which TV says that, if it's one that has been let in. */
    fun guest(pass: String): Guest? = if (pass.isEmpty()) null else hash(pass).let { h -> now.tvs.firstOrNull { it.id == h } }
    private fun hash(pass: String) = MessageDigest.getInstance("SHA-256").digest(pass.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)

    /**
     * What was kept, or what was kept before that. Null if there's neither. One that makes no sense is put to one side, as it may still be of use to
     * somebody. One that's there and can't be opened is another matter: that may well be put right, so it doesn't go on without it.
     */
    private fun read(): Memory? {
        for (f in listOf(file, last)) if (f.exists()) {
            val text = f.readText()
            try { return json.decodeFromString(Memory.serializer(), text) } catch (e: IllegalArgumentException) {
                val aside = File(f.path + ".damaged")
                Files.move(f.toPath(), aside.toPath(), StandardCopyOption.REPLACE_EXISTING)
                Logs.w("Channels", "${f.name} was damaged, and is now ${aside.name}. " + if (f == file && last.exists()) "Going back to the one before it" else "Starting again: phones will need the PIN, and Silo its new addresses")
            }
        }
        return null
    }

    /** It's on the disk, and not only on its way there, before it takes the place of the last. */
    private fun write(m: Memory) {
        val part = File(file.path + ".part")
        FileOutputStream(part).use { it.write(json.encodeToString(Memory.serializer(), m).toByteArray()); it.fd.sync() }
        if (file.exists()) Files.move(file.toPath(), last.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        Files.move(part.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        // And so are their names. Not everywhere lets a folder be asked that.
        runCatching { FileChannel.open(file.absoluteFile.parentFile.toPath(), StandardOpenOption.READ).use { it.force(true) } }
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val PIN = Regex("[0-9]{6,12}")
    }
}
