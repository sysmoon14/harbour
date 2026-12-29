package android.content

import java.io.File

/** Where things are kept, which is all that live TV asks of it. */
class Context(folder: File) {
    val filesDir: File = folder.apply { mkdirs() }
    val cacheDir: File = File(folder, "cache").apply { mkdirs() }
}
