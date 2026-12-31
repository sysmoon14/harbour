package dev.sysmoon.harbour.tv.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.coroutines.Dispatchers
import java.io.File

/** The same tables as on the TVs, without their past. */
@Database(
    entities = [SourceEntity::class, ChannelEntity::class, ProgrammeEntity::class, ChannelChoice::class],
    version = TvDatabase.VERSION,
    exportSchema = true,
)
abstract class TvDatabase : RoomDatabase() {
    abstract fun sources(): SourceDao
    abstract fun channels(): ChannelDao
    abstract fun programmes(): ProgrammeDao

    companion object {
        /** Goes up with the tables, along with a way there from the one before: see SchemaTest. */
        const val VERSION = 2

        fun create(context: Context, silo: Boolean = false, @Suppress("UNUSED_PARAMETER") hiddenGroups: suspend () -> Set<String>): TvDatabase =
            Room.databaseBuilder<TvDatabase>(File(context.filesDir, if (silo) "silo.db" else "tv.db").absolutePath)
                .addMigrations(PICTURES)
                .setDriver(BundledSQLiteDriver())
                .setQueryCoroutineContext(Dispatchers.IO)
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .build()

        /** Programmes have pictures: the TVs' v8. */
        private val PICTURES = object : Migration(1, 2) {
            override fun migrate(connection: SQLiteConnection) = connection.execSQL("ALTER TABLE programmes ADD COLUMN picture TEXT")
        }
    }
}
