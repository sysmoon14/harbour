package androidx.datastore.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.properties.ReadOnlyProperty

/** One store for each file, which is all that DataStore will have. */
fun preferencesDataStore(name: String): ReadOnlyProperty<Context, DataStore<Preferences>> {
    val stores = ConcurrentHashMap<String, DataStore<Preferences>>()
    return ReadOnlyProperty { context, _ ->
        val file = File(context.filesDir, "$name.preferences_pb")
        stores.getOrPut(file.absolutePath) { PreferenceDataStoreFactory.create { file } }
    }
}
