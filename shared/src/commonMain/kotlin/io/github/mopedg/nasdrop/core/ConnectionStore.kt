package io.github.mopedg.nasdrop.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class StoredState(
    val connections: List<NasConnection> = emptyList(),
    val selectedId: String? = null,
    /** Last opened folder per connection id. */
    val lastPaths: Map<String, String> = emptyMap(),
    /** Show folders as a grid of preview tiles instead of a list. */
    val gridView: Boolean = false,
    val design: Design = Design.CLASSIC,
    /** Android: show progress (with a bar) as a notification while jobs run. */
    val progressNotification: Boolean = true,
    val sortOrder: SortOrder = SortOrder.NAME,
)

/** Order of files in a folder; folders always come first. */
@Serializable
enum class SortOrder { NAME, NEWEST, OLDEST, LARGEST }

/** Look of the app, chosen in the settings. */
@Serializable
enum class Design { CLASSIC, MODERN }

/** Saved connections (including passwords), persisted encrypted via [SecureStorage]. */
class ConnectionStore(private val storage: SecureStorage) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _state = MutableStateFlow(load())
    val state: StateFlow<StoredState> = _state.asStateFlow()

    val selected: NasConnection?
        get() = state.value.let { s -> s.connections.firstOrNull { it.id == s.selectedId } ?: s.connections.firstOrNull() }

    fun find(id: String): NasConnection? = state.value.connections.firstOrNull { it.id == id }

    @Synchronized
    fun update(transform: (StoredState) -> StoredState) {
        val next = transform(_state.value)
        if (next == _state.value) return
        _state.value = next
        storage.save(json.encodeToString(StoredState.serializer(), next))
    }

    private fun load(): StoredState = runCatching {
        storage.load()?.let { json.decodeFromString(StoredState.serializer(), it) }
    }.getOrNull() ?: StoredState()
}
