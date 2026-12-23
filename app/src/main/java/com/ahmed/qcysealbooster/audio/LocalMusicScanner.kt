package com.ahmed.qcysealbooster.audio

import android.content.ContentUris
import android.content.Context
import android.provider.MediaStore
import com.ahmed.qcysealbooster.model.LocalAudioTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Automatically scans songs/audio files already saved on the phone so the user can tap
 * any song directly for Slowed + Reverb & Ocean Depth playback without manual file picking.
 */
object LocalMusicScanner {

    suspend fun scanDeviceAudio(context: Context, limit: Int = 25): List<LocalAudioTrack> =
        withContext(Dispatchers.IO) {
            val tracks = mutableListOf<LocalAudioTrack>()
            val projection = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.DATE_MODIFIED
            )
            val selection = "${MediaStore.Audio.Media.DURATION} > 10000"
            val sortOrder = "${MediaStore.Audio.Media.DATE_MODIFIED} DESC"

            try {
                context.contentResolver.query(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    projection,
                    selection,
                    null,
                    sortOrder
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                    val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                    val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                    val durCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)

                    while (cursor.moveToNext() && tracks.size < limit) {
                        val id = cursor.getLong(idCol)
                        val title = cursor.getString(titleCol)?.takeIf { it.isNotBlank() } ?: "Audio Track"
                        val artist = cursor.getString(artistCol)?.takeIf { it.isNotBlank() && it != "<unknown>" }
                            ?: "Local Audio"
                        val duration = cursor.getLong(durCol)
                        val uri = ContentUris.withAppendedId(
                            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                            id
                        )
                        tracks += LocalAudioTrack(id, uri, title, artist, duration)
                    }
                }
            } catch (_: Throwable) {
            }
            tracks
        }
}
