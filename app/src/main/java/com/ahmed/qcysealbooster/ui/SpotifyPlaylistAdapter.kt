package com.ahmed.qcysealbooster.ui

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.ahmed.qcysealbooster.R
import com.ahmed.qcysealbooster.model.LocalAudioTrack

/**
 * Spotify-style vertical track adapter supporting live active-song highlight, formatted durations,
 * quick Slowed+Reverb playback on tap, and one-tap add-to / remove-from custom playlist actions.
 */
class SpotifyPlaylistAdapter(
    private val onTrackClick: (LocalAudioTrack) -> Unit,
    private val onActionClick: (LocalAudioTrack) -> Unit
) : RecyclerView.Adapter<SpotifyPlaylistAdapter.TrackViewHolder>() {

    private var tracks: List<LocalAudioTrack> = emptyList()
    private var playingTrackId: Long? = null
    private var isCustomPlaylist: Boolean = false
    private var isPlaying: Boolean = false

    fun submitData(
        newTracks: List<LocalAudioTrack>,
        activeTrackId: Long?,
        currentlyPlaying: Boolean,
        customPlaylistSelected: Boolean
    ) {
        tracks = newTracks
        playingTrackId = activeTrackId
        isPlaying = currentlyPlaying
        isCustomPlaylist = customPlaylistSelected
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TrackViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_spotify_track, parent, false)
        return TrackViewHolder(view)
    }

    override fun onBindViewHolder(holder: TrackViewHolder, position: Int) {
        val item = tracks[position]
        val isCurrent = item.id == playingTrackId
        holder.bind(item, isCurrent, isPlaying && isCurrent, isCustomPlaylist, onTrackClick, onActionClick)
    }

    override fun getItemCount(): Int = tracks.size

    class TrackViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val root: View = itemView.findViewById(R.id.rowRoot)
        private val badge: TextView = itemView.findViewById(R.id.tvRowBadge)
        private val title: TextView = itemView.findViewById(R.id.tvRowTitle)
        private val subtitle: TextView = itemView.findViewById(R.id.tvRowSubtitle)
        private val duration: TextView = itemView.findViewById(R.id.tvRowDuration)
        private val actionBtn: TextView = itemView.findViewById(R.id.btnRowAction)

        fun bind(
            track: LocalAudioTrack,
            isCurrent: Boolean,
            activelyPlaying: Boolean,
            customPlaylistSelected: Boolean,
            onTrackClick: (LocalAudioTrack) -> Unit,
            onActionClick: (LocalAudioTrack) -> Unit
        ) {
            title.text = track.title
            subtitle.text = track.artist
            duration.text = formatDuration(track.durationMs)

            if (isCurrent) {
                root.setBackgroundResource(R.drawable.bg_spotify_row_active)
                title.setTextColor(Color.parseColor("#1ED760"))
                subtitle.setTextColor(Color.parseColor("#9AF4FF"))
                badge.text = if (activelyPlaying) "ılı" else "▶"
            } else {
                root.setBackgroundResource(0)
                title.setTextColor(Color.parseColor("#F8FAFF"))
                subtitle.setTextColor(Color.parseColor("#A8B4CF"))
                badge.text = "♪"
            }

            actionBtn.text = if (customPlaylistSelected) "−" else "+"
            root.setOnClickListener { onTrackClick(track) }
            actionBtn.setOnClickListener { onActionClick(track) }
        }

        private fun formatDuration(ms: Long): String {
            val totalSec = (ms / 1000L).coerceAtLeast(0L)
            val mins = totalSec / 60L
            val secs = totalSec % 60L
            return "%d:%02d".format(mins, secs)
        }
    }
}
