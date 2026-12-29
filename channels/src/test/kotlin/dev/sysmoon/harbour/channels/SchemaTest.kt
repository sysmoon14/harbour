package dev.sysmoon.harbour.channels

import dev.sysmoon.harbour.tv.data.TvDatabase
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * The tables are the TVs', so a change to them for the TVs changes them here too. The database that's already on somebody's server
 * wouldn't open then. So when this fails: put [TvDatabase.VERSION] up by one, add what the tables are called now below, and give the
 * database a migration from the version before, as the TVs' own has.
 */
class SchemaTest {
    private val known = mapOf(1 to "114339db6a682e4422676dd0a1510f1b")

    @Test fun theTablesAreTheOnesThatVersionHad() {
        val file = File("schemas/dev.sysmoon.harbour.tv.data.TvDatabase/${TvDatabase.VERSION}.json")
        val now = Json.parseToJsonElement(file.readText()).jsonObject.getValue("database").jsonObject.getValue("identityHash").jsonPrimitive.content
        assertEquals(known[TvDatabase.VERSION], now)
    }
}
