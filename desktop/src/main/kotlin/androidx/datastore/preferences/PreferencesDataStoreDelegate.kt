package androidx.datastore.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.rubooks.app.DesktopPaths
import okio.Path.Companion.toOkioPath
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.properties.ReadOnlyProperty
import kotlin.reflect.KProperty

private val storesByName = ConcurrentHashMap<String, DataStore<Preferences>>()

fun preferencesDataStore(
    name: String,
): ReadOnlyProperty<Context, DataStore<Preferences>> =
    object : ReadOnlyProperty<Context, DataStore<Preferences>> {
        override fun getValue(thisRef: Context, property: KProperty<*>): DataStore<Preferences> {
            return storesByName.computeIfAbsent(name) { storeName ->
                val target = File(DesktopPaths.dataStoreDir, "$storeName.preferences_pb")
                target.parentFile?.mkdirs()
                PreferenceDataStoreFactory.createWithPath(
                    produceFile = { target.toOkioPath() },
                )
            }
        }
    }
