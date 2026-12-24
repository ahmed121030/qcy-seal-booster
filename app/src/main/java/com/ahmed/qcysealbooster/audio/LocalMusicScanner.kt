package com.ahmed.qcysealbooster.audio

import android.content.ContentUris
import android.content.Context
import android.provider.MediaStore
import com.ahmed.qcysealbooster.model.LocalAudioTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Automatically scans songs/audio files saved on the phone (using both ID3 Title and filename fallback)
 * so Spotify-style playlists & Slowed+Reverb playback have every local song ready immediately.
 */
object LocalMusicScanner {

    private val NOISE_TAGS = Regex("\\s*[(\\[](official|lyrics|audio|video|hd|4k|slowed|reverb|remix)[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE)
    private val NON_ALNUM = Regex("[^\\p{L}\\p{N}\\s]")

    suspend fun scanDeviceAudio(context: Context, limit: Int = 1500): List<LocalAudioTrack> =
        withContext(Dispatchers.IO) {
            val tracks = mutableListOf<LocalAudioTrack>()
            val projection = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.DISPLAY_NAME,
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
                    val displayCol = cursor.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
                    val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                    val durCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)

                    while (cursor.moveToNext() && tracks.size < limit) {
                        val id = cursor.getLong(idCol)
                        val rawTitle = cursor.getString(titleCol)?.trim().orEmpty()
                        val rawDisplay = if (displayCol >= 0) {
                            cursor.getString(displayCol)
                                ?.substringBeforeLast('.')
                                ?.replace('_', ' ')
                                ?.trim()
                                .orEmpty()
                        } else ""
                        val title = when {
                            rawTitle.isNotBlank() && !rawTitle.startsWith("AUD-", ignoreCase = true) -> rawTitle
                            rawDisplay.isNotBlank() -> rawDisplay
                            rawTitle.isNotBlank() -> rawTitle
                            else -> "Audio Track"
                        }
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

    fun findBestMatch(
        bgTitle: String,
        bgArtist: String,
        library: List<LocalAudioTrack>
    ): LocalAudioTrack? {
        val cleanTitle = normalize(bgTitle)
        if (cleanTitle.length < 3 || library.isEmpty()) return null
        val cleanArtist = normalize(bgArtist)
        val titleTokens = cleanTitle.split(" ").filter { it.length >= 2 }.toSet()

        var bestTrack: LocalAudioTrack? = null
        var bestScore = 0f

        for (track in library) {
            val localTitle = normalize(track.title)
            if (localTitle.isEmpty()) continue

            var score = 0f
            if (localTitle == cleanTitle) {
                score += 1.0f
            } else if (localTitle.contains(cleanTitle) || cleanTitle.contains(localTitle)) {
                score += 0.8f
            } else if (titleTokens.isNotEmpty()) {
                val localTokens = localTitle.split(" ").filter { it.length >= 2 }.toSet()
                val overlap = titleTokens.intersect(localTokens).size
                val ratio = overlap.toFloat() / maxOf(titleTokens.size, localTokens.size)
                if (ratio >= 0.5f) score += ratio * 0.75f
            }

            if (score > 0f && cleanArtist.isNotEmpty()) {
                val localArtist = normalize(track.artist)
                if (localArtist.contains(cleanArtist) || cleanArtist.contains(localArtist)) {
                    score += 0.25f
                }
            }

            if (score > bestScore && score >= 0.65f) {
                bestScore = score
                bestTrack = track
            }
        }
        return bestTrack
    }

    internal fun normalize(input: String): String {
        val stripped = NOISE_TAGS.replace(input, " ")
        return NON_ALNUM.replace(stripped, " ")
            .lowercase()
            .trim()
            .replace(Regex("\\s+"), " ")
    }
}
