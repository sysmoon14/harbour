package dev.sysmoon.harbour.channels

import dev.sysmoon.harbour.tv.Logs
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.SecureRandom

/** What the container has to remember that the TVs have no use for. */
@Serializable
data class Memory(
    /** What a phone that has given the PIN shows from then on. */
    val key: String = secret(32),
    /** Part of the addresses Silo uses. They lead to streams with the provider's login in them, so they can't be guessed. */
    val token: String = secret(24),
    val pin: String = "%06d".format(random.nextInt(1_000_000)),
    /** Ask the provider whether a stream is free before one starts. */
    val ask: Boolean = true,
    val names: List<Lasting.Name> = emptyList(),
    /** Whether Silo is told of the channels that are only there for the football, and those that have been found. */
    val football: Boolean = false,
    val matches: List<Football.Seen> = emptyList(),
)

private val random = SecureRandom()
private fun secret(length: Int) = String(CharArray(length) { LETTERS[random.nextInt(LETTERS.length)] })
private const val LETTERS = "abcdefghijkmnpqrstuvwxyz23456789"

/** [Memory], in a file. A power cut leaves the old one or the new one, never half of either, and the one before is kept beside it in case the disk had other ideas. */
class Kept(private val file: File) {
    private val last = File(file.path + ".last")

    @Volatile var now: Memory = read() ?: Memory().also(::write)
        private set

    @Synchronized fun change(how: (Memory) -> Memory) { val new = how(now); if (new != now) { write(new); now = new } }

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

    private companion object { val json = Json { ignoreUnknownKeys = true; encodeDefaults = true } }
}
