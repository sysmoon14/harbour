package dev.sysmoon.harbour.channels

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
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

/** [Memory], in a file. A power cut leaves the old one or the new one, never half of either. */
class Kept(private val file: File) {
    @Volatile var now: Memory = if (file.exists()) json.decodeFromString(Memory.serializer(), file.readText()) else Memory().also(::write)
        private set

    @Synchronized fun change(how: (Memory) -> Memory) { val new = how(now); if (new != now) { write(new); now = new } }

    private fun write(m: Memory) {
        val part = File(file.path + ".part")
        part.writeText(json.encodeToString(Memory.serializer(), m))
        Files.move(part.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private companion object { val json = Json { ignoreUnknownKeys = true; encodeDefaults = true } }
}
