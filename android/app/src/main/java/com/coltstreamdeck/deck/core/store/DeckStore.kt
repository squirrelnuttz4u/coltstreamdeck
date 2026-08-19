package com.coltstreamdeck.deck.core.store

import android.content.Context
import android.util.Log
import com.coltstreamdeck.deck.core.model.HostDef
import com.coltstreamdeck.deck.core.model.Profile
import com.coltstreamdeck.deck.core.model.Transport
import com.coltstreamdeck.deck.core.proto.DeckJson
import com.coltstreamdeck.deck.defaults.DefaultProfiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import java.io.File

private const val TAG = "DeckStore"

/**
 * Local persistence for profiles and hosts.
 *
 * Profiles are plain JSON on disk - the same shape the host uses - so a layout
 * can be moved between the phone, either machine, or a future iPhone client by
 * copying one file. Writes go through a temp file and rename so a kill mid-save
 * cannot leave a truncated profile behind.
 */
class DeckStore(private val context: Context) {

    private val dir: File by lazy { File(context.filesDir, "deck").apply { mkdirs() } }
    private val profilesFile: File get() = File(dir, "profiles.json")
    private val hostsFile: File get() = File(dir, "hosts.json")
    private val writeLock = Mutex()

    private val _profiles = MutableStateFlow<List<Profile>>(emptyList())
    val profiles: StateFlow<List<Profile>> = _profiles.asStateFlow()

    private val _hosts = MutableStateFlow<List<HostDef>>(emptyList())
    val hosts: StateFlow<List<HostDef>> = _hosts.asStateFlow()

    suspend fun load() = withContext(Dispatchers.IO) {
        _profiles.value = readList(profilesFile, Profile.serializer())
            .ifEmpty { DefaultProfiles.all() }
        _hosts.value = readList(hostsFile, HostDef.serializer())
            .ifEmpty { defaultHosts() }
        if (!profilesFile.exists()) persistProfiles()
        if (!hostsFile.exists()) persistHosts()
    }

    private fun <T> readList(file: File, serializer: kotlinx.serialization.KSerializer<T>): List<T> {
        if (!file.exists()) return emptyList()
        return runCatching {
            DeckJson.decodeFromString(ListSerializer(serializer), file.readText())
        }.onFailure { Log.e(TAG, "failed to read ${file.name}: ${it.message}") }
            .getOrDefault(emptyList())
    }

    private fun <T> writeList(file: File, serializer: kotlinx.serialization.KSerializer<T>, items: List<T>) {
        val text = DeckJson.encodeToString(ListSerializer(serializer), items)
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) {
            // renameTo can fail across some filesystems; fall back to a direct write.
            file.writeText(text)
            tmp.delete()
        }
    }

    /* ---------------- profiles ---------------- */

    suspend fun saveProfile(profile: Profile) = withContext(Dispatchers.IO) {
        writeLock.withLock {
            val existing = _profiles.value
            val next = if (existing.any { it.id == profile.id }) {
                existing.map { if (it.id == profile.id) profile else it }
            } else {
                existing + profile
            }
            _profiles.value = next
            persistProfiles()
        }
    }

    suspend fun deleteProfile(id: String) = withContext(Dispatchers.IO) {
        writeLock.withLock {
            val next = _profiles.value.filterNot { it.id == id }
            // Never leave the deck with nothing to show.
            _profiles.value = next.ifEmpty { DefaultProfiles.all() }
            persistProfiles()
        }
    }

    /**
     * Merge profiles pushed by a host. The higher `rev` wins, so editing on the
     * phone and editing on the machine converge instead of clobbering.
     */
    suspend fun mergeFromHost(incoming: List<Profile>) = withContext(Dispatchers.IO) {
        writeLock.withLock {
            val byId = _profiles.value.associateBy { it.id }.toMutableMap()
            var changed = false
            for (remote in incoming) {
                val local = byId[remote.id]
                if (local == null || remote.rev > local.rev) {
                    byId[remote.id] = remote
                    changed = true
                }
            }
            if (changed) {
                _profiles.value = byId.values.sortedBy { it.name }
                persistProfiles()
            }
        }
    }

    private fun persistProfiles() = writeList(profilesFile, Profile.serializer(), _profiles.value)

    fun exportProfile(profile: Profile): String =
        DeckJson.encodeToString(Profile.serializer(), profile)

    fun importProfile(json: String): Result<Profile> = runCatching {
        DeckJson.decodeFromString(Profile.serializer(), json)
    }

    /* ---------------- hosts ---------------- */

    suspend fun saveHost(host: HostDef) = withContext(Dispatchers.IO) {
        writeLock.withLock {
            val existing = _hosts.value
            _hosts.value = if (existing.any { it.id == host.id }) {
                existing.map { if (it.id == host.id) host else it }
            } else {
                existing + host
            }
            persistHosts()
        }
    }

    suspend fun deleteHost(id: String) = withContext(Dispatchers.IO) {
        writeLock.withLock {
            _hosts.value = _hosts.value.filterNot { it.id == id }
            persistHosts()
        }
    }

    private fun persistHosts() = writeList(hostsFile, HostDef.serializer(), _hosts.value)

    /**
     * Two machines, two ports.
     *
     * Over USB every host is reached at 127.0.0.1 - `adb reverse` is what makes
     * that loopback address mean "the machine on the other end of the cable".
     * Giving each machine a distinct port is therefore the only way the phone
     * can tell which one it is plugged into: the Windows daemon runs on 8765,
     * the Mac daemon on 8766, and whichever is connected is the one whose port
     * answers. Set `port` in each machine's config.json to match.
     */
    private fun defaultHosts(): List<HostDef> = listOf(
        HostDef(
            id = "windows",
            name = "Windows PC",
            transport = Transport.USB,
            address = "127.0.0.1",
            port = 8765,
            token = "",
            color = "#0B5394",
        ),
        HostDef(
            id = "mac",
            name = "Mac",
            transport = Transport.USB,
            address = "127.0.0.1",
            port = 8766,
            token = "",
            color = "#5E5E5E",
        ),
    )
}
