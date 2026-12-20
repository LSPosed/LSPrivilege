package org.lsposed.lsprivilege.data.plugin

import androidx.datastore.core.DataStore
import androidx.datastore.core.MultiProcessDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesFileSerializer
import java.nio.file.Path
import kotlinx.coroutines.CoroutineScope

internal fun androidPluginPreferencesStore(
    path: Path,
    scope: CoroutineScope,
): DataStore<Preferences> = MultiProcessDataStoreFactory.create(
    serializer = PreferencesFileSerializer,
    scope = scope,
    produceFile = path::toFile,
)
