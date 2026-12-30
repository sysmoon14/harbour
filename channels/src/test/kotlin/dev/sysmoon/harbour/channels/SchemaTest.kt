package dev.sysmoon.harbour.channels

import android.content.Context
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import dev.sysmoon.harbour.tv.data.TvDatabase
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The tables are the TVs', so a change to them for the TVs changes them here too. The database that's already on somebody's server
 * wouldn't open then. So when this fails: put [TvDatabase.VERSION] up by one, add what the tables are called now below, and give the
 * database a migration from the version before, as the TVs' own has.
 */
class SchemaTest {
    @get:Rule val folder = TemporaryFolder()
    private val known = mapOf(1 to "114339db6a682e4422676dd0a1510f1b", 2 to "3ba8e343fbd2080fcd7b8d814369742e")
    private fun tables(version: Int) = Json.parseToJsonElement(File("schemas/dev.sysmoon.harbour.tv.data.TvDatabase/$version.json").readText()).jsonObject.getValue("database").jsonObject

    @Test fun theTablesAreTheOnesThatVersionHad() {
        val now = tables(TvDatabase.VERSION).getValue("identityHash").jsonPrimitive.content
        assertEquals(known[TvDatabase.VERSION], now)
    }

    /** One from every version there has been, made as that version made it. */
    @Test fun whatWasThereAlreadyIsStillThere() = runBlocking {
        for (version in known.keys) {
            val here = Context(folder.newFolder("$version"))
            here.filesDir.mkdirs()
            val old = BundledSQLiteDriver().open(File(here.filesDir, "tv.db").path)
            for (table in tables(version).getValue("entities").jsonArray.map { it.jsonObject }) {
                fun make(sql: String) = old.execSQL(sql.replace("\${TABLE_NAME}", table.getValue("tableName").jsonPrimitive.content))
                make(table.getValue("createSql").jsonPrimitive.content)
                table["indices"]?.jsonArray?.forEach { make(it.jsonObject.getValue("createSql").jsonPrimitive.content) }
            }
            tables(version).getValue("setupQueries").jsonArray.forEach { old.execSQL(it.jsonPrimitive.content) }
            old.execSQL("INSERT INTO programmes (channelKey, start, stop, title, sourceId) VALUES ('bbc1', 1000, 2000, 'The Repair Shop', 1)")
            old.execSQL("PRAGMA user_version = $version")
            old.close()
            val db = TvDatabase.create(here) { emptySet() }
            try { assertEquals("from $version", listOf("The Repair Shop" to null), db.programmes().upcoming("bbc1", 1_500, 10).map { it.title to it.picture }) } finally { db.close() }
        }
    }
}
