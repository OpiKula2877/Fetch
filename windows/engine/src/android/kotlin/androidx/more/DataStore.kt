package androidx.datastore.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.delay
import java.io.File
import java.io.IOException
import java.util.WeakHashMap
import kotlin.properties.ReadOnlyProperty

/** Windows refuses to replace a file while an antivirus or a backup reads it. A moment later it works. */
private class Patient(private val store: DataStore<Preferences>) : DataStore<Preferences> by store {
    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
        repeat(15) { n -> try { return store.updateData(transform) } catch (e: IOException) { delay(20L + n * 15) } }
        return store.updateData(transform)
    }
}

/** One settings file for each account. */
fun preferencesDataStore(name: String): ReadOnlyProperty<Context, DataStore<Preferences>> {
    val open = WeakHashMap<Context, DataStore<Preferences>>()
    return ReadOnlyProperty { of, _ ->
        synchronized(open) { open.getOrPut(of) { val f = File(of.filesDir, "datastore/$name.preferences_pb"); Patient(PreferenceDataStoreFactory.create(scope = of.scope) { f }) } }
    }
}
