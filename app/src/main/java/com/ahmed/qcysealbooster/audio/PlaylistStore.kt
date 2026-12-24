package com.ahmed.qcysealbooster.audio

import android.content.Context
import com.ahmed.qcysealbooster.model.LocalAudioTrack
import com.ahmed.qcysealbooster.model.LocalPlaylist
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure JSON-backed persistence and helpers for Spotify-style user playlists of local audio tracks.
 */
object PlaylistStore {

    private const val PREFS_NAME = "qcy_seal_playlists_v5"
    private const val KEY_PLAYLISTS_JSON = "playlists_json"

    fun loadPlaylists(context: Context): List<LocalPlaylist> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PLAYLISTS_JSON, null)
        return deserialize(raw)
    }

    fun savePlaylists(context: Context, playlists: List<LocalPlaylist>) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PLAYLISTS_JSON, serialize(playlists))
            .apply()
    }

    fun createPlaylist(
        context: Context,
        name: String,
        trackIds: List<Long>
    ): List<LocalPlaylist> {
        val cleanName = name.trim().ifBlank { "My Slowed Mix" }
        val current = loadPlaylists(context).toMutableList()
        val id = "pl_${System.currentTimeMillis()}"
        current += LocalPlaylist(id = id, name = cleanName, trackIds = trackIds.distinct())
        savePlaylists(context, current)
        return current
    }

    fun addTrack(
        context: Context,
        playlistId: String,
        trackId: Long
    ): List<LocalPlaylist> {
        val updated = loadPlaylists(context).map { pl ->
            if (pl.id == playlistId && !pl.trackIds.contains(trackId)) {
                pl.copy(trackIds = pl.trackIds + trackId)
            } else {
                pl
            }
        }
        savePlaylists(context, updated)
        return updated
    }

    fun removeTrack(
        context: Context,
        playlistId: String,
        trackId: Long
    ): List<LocalPlaylist> {
        val updated = loadPlaylists(context).map { pl ->
            if (pl.id == playlistId) {
                pl.copy(trackIds = pl.trackIds.filterNot { it == trackId })
            } else {
                pl
            }
        }
        savePlaylists(context, updated)
        return updated
    }

    fun updatePlaylistTracks(
        context: Context,
        playlistId: String,
        trackIds: List<Long>
    ): List<LocalPlaylist> {
        val updated = loadPlaylists(context).map { pl ->
            if (pl.id == playlistId) pl.copy(trackIds = trackIds.distinct()) else pl
        }
        savePlaylists(context, updated)
        return updated
    }

    fun deletePlaylist(context: Context, playlistId: String): List<LocalPlaylist> {
        val updated = loadPlaylists(context).filterNot { it.id == playlistId }
        savePlaylists(context, updated)
        return updated
    }

    fun resolveTracksForPlaylist(
        playlistId: String,
        playlists: List<LocalPlaylist>,
        library: List<LocalAudioTrack>
    ): List<LocalAudioTrack> {
        if (playlistId == LocalPlaylist.ALL_SONGS_ID) return library
        val target = playlists.firstOrNull { it.id == playlistId } ?: return emptyList()
        val byId = library.associateBy { it.id }
        return target.trackIds.mapNotNull { byId[it] }
    }

    internal fun serialize(playlists: List<LocalPlaylist>): String {
        val root = JSONArray()
        for (pl in playlists) {
            val obj = JSONObject().apply {
                put("id", pl.id)
                put("name", pl.name)
                val idsArr = JSONArray()
                for (id in pl.trackIds) idsArr.put(id)
                put("trackIds", idsArr)
            }
            root.put(obj)
        }
        return root.toString()
    }

    internal fun deserialize(raw: String?): List<LocalPlaylist> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
                    val name = obj.optString("name").takeIf { it.isNotBlank() } ?: "Playlist"
                    val idsArr = obj.optJSONArray("trackIds") ?: JSONArray()
                    val ids = mutableListOf<Long>()
                    for (j in 0 until idsArr.length()) {
                        ids += idsArr.optLong(j)
                    }
                    add(LocalPlaylist(id, name, ids))
                }
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }
}
