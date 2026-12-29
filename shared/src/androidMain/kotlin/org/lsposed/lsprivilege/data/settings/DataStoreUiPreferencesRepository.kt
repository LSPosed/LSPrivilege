package org.lsposed.lsprivilege.data.settings

import android.content.Context
import org.lsposed.lsprivilege.logging.runtime.Log4jRuntime
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.dataStoreFile
import org.lsposed.lsprivilege.domain.settings.UiPreferences
import org.lsposed.lsprivilege.domain.settings.UiPreferencesPort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Main-process typed DataStore owner for complete application-shell preferences. */
class DataStoreUiPreferencesRepository constructor(
    private val dataStore: DataStore<UiPreferences>,
    scope: CoroutineScope,
) : UiPreferencesPort {
    private val mutablePreferences = MutableStateFlow(UiPreferences())
    private val commits = DataStoreCommitTracker(dataStore, scope) { value ->
        mutablePreferences.value = value
    }

    override val preferences: StateFlow<UiPreferences> = mutablePreferences.asStateFlow()

    /** Submits one actor-current transform and returns its exact committed value. */
    override fun submit(transform: (UiPreferences) -> UiPreferences): Deferred<UiPreferences> =
        commits.submit { current -> normalize(transform(current)) }

    /** Seeds the sole read-only projection before the first composition. */
    override suspend fun awaitInitial(): UiPreferences = commits.awaitInitial()

    /** Queues an exact actor-cutoff snapshot. */
    override fun snapshot(): Deferred<UiPreferences> = commits.snapshot()

    companion object {
        private const val FILE_NAME = "ui-preferences.json"
        private const val TAG = "LSPrivilegeDataStore"

        /** Creates the only UI-preference DataStore for the main application process. */
        fun create(context: Context, scope: CoroutineScope): DataStoreUiPreferencesRepository {
            val defaultValue = UiPreferences()
            val serializer = KotlinxDataStoreSerializer(
                serializer = UiPreferences.serializer(),
                defaultValue = defaultValue,
                validate = ::validate,
            )
            return DataStoreUiPreferencesRepository(
                dataStore = DataStoreFactory.create(
                    serializer = serializer,
                    corruptionHandler = ReplaceFileCorruptionHandler { problem ->
                        Log4jRuntime.getLogger("lsprivilege.settings.ui-preferences")
                            .error("ui preferences were corrupt; replacing with defaults", problem)
                        defaultValue
                    },
                    scope = scope,
                    produceFile = { context.applicationContext.dataStoreFile(FILE_NAME) },
                ),
                scope = scope,
            )
        }

        /** Applies bounds that were historically enforced at the command edge. */
        private fun normalize(value: UiPreferences): UiPreferences = value.copy(
            // Legacy TapToHalt (2) now selects Cross-Axis (1).
            pagerInterceptionMode = value.pagerInterceptionMode.coerceIn(0, 1),
            pageScale = value.pageScale.takeIf { it.isFinite() && it > 0.0f } ?: 1.0f,
        )

        /** Rejects persisted values that cannot produce a valid renderer state. */
        private fun validate(value: UiPreferences) {
            // Accept the legacy ordinal until the next preference write normalizes it.
            require(value.pagerInterceptionMode in 0..2) { "pager interception mode" }
            require(value.pageScale.isFinite() && value.pageScale > 0.0f) { "page scale" }
        }
    }
}
