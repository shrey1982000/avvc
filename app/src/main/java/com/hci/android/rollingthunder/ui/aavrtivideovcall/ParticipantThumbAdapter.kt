package com.hci.android.rollingthunder.ui.aavrtivideovcall

import android.content.res.ColorStateList
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import org.webrtc.EglBase
import org.webrtc.VideoTrack

class ParticipantThumbAdapter(
    private val eglBase: EglBase,
    private val onTap: (socketId: String, username: String, videoTrack: VideoTrack?) -> Unit
) : RecyclerView.Adapter<ParticipantThumbAdapter.ThumbViewHolder>() {

    data class ParticipantThumb(
        val socketId: String,
        val username: String,
        val color: String,
        var videoTrack: VideoTrack? = null,
        var isVideoOn: Boolean = false
    )

    private val participants = mutableListOf<ParticipantThumb>()
    var pinnedSocketId: String? = null

    private val colors = listOf(
        "#E53935", "#8E24AA", "#1E88E5",
        "#00897B", "#F4511E", "#6D4C41"
    )
    private var colorIndex = 0

    inner class ThumbViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val circle: View                       = view.findViewById(R.id.thumb_circle)
        val initials: TextView                 = view.findViewById(R.id.thumb_initials)
        val name: TextView                     = view.findViewById(R.id.thumb_name)
        // ← RoundedRemoteThumbView instead of SurfaceViewRenderer
        val videoRenderer: RoundedRemoteThumbView = view.findViewById(R.id.thumb_video)

        init {
            // init() takes eglBase for API symmetry — no setZOrderOnTop needed
            videoRenderer.init(eglBase)
            // setScalingType / setEnableHardwareScaler removed — handled inside the view
        }

        fun bind(participant: ParticipantThumb) {
            initials.text = participant.username.trim().firstOrNull()?.uppercase() ?: "?"
            name.text     = participant.username.trim().split(" ").firstOrNull() ?: participant.username
            circle.backgroundTintList = ColorStateList.valueOf(Color.parseColor(participant.color))

            // Toggle between avatar and video based on state
            if (participant.isVideoOn && participant.videoTrack != null) {
                circle.visibility        = View.INVISIBLE
                initials.visibility      = View.INVISIBLE
                videoRenderer.visibility = View.VISIBLE
                participant.videoTrack!!.addSink(videoRenderer)
            } else {
                videoRenderer.visibility = View.GONE
                videoRenderer.clearImage()
                participant.videoTrack?.removeSink(videoRenderer)
                circle.visibility   = View.VISIBLE
                initials.visibility = View.VISIBLE
            }

            itemView.setOnClickListener {
                onTap(participant.socketId, participant.username, participant.videoTrack)
            }
        }

        fun release() {
            val position = bindingAdapterPosition
            if (position != RecyclerView.NO_ID.toInt() && position < participants.size) {
                participants[position].videoTrack?.removeSink(videoRenderer)
            }
            videoRenderer.clearImage()
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ThumbViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_participant_thumb, parent, false)
        return ThumbViewHolder(view)
    }

    override fun onBindViewHolder(holder: ThumbViewHolder, position: Int) {
        holder.bind(participants[position])
    }

    override fun onViewRecycled(holder: ThumbViewHolder) {
        super.onViewRecycled(holder)
        holder.release()
    }

    override fun getItemCount() = participants.size

    fun addParticipant(socketId: String, username: String): String {
        if (participants.none { it.socketId == socketId }) {
            val assignedColor = colors[colorIndex % colors.size]
            colorIndex++
            participants.add(ParticipantThumb(socketId, username, assignedColor))
            notifyItemInserted(participants.size - 1)
            return assignedColor
        }
        return participants.first { it.socketId == socketId }.color
    }

    fun updateVideoTrack(socketId: String, track: VideoTrack) {
        val index = participants.indexOfFirst { it.socketId == socketId }
        if (index != -1) {
            participants[index] = participants[index].copy(videoTrack = track)
        }
    }

    fun setVideoEnabled(socketId: String, enabled: Boolean) {
        val index = participants.indexOfFirst { it.socketId == socketId }
        if (index != -1) {
            participants[index] = participants[index].copy(isVideoOn = enabled)
            notifyItemChanged(index)
        }
    }

    fun removeParticipant(socketId: String) {
        val index = participants.indexOfFirst { it.socketId == socketId }
        if (index != -1) {
            participants.removeAt(index)
            notifyItemRemoved(index)
        }
    }

    fun setPinned(socketId: String?) {
        pinnedSocketId = socketId
        notifyDataSetChanged()
    }

    fun mostRecent(): ParticipantThumb? = participants.lastOrNull()

    fun getParticipant(socketId: String): ParticipantThumb? =
        participants.firstOrNull { it.socketId == socketId }

    fun getCount() = participants.size

    fun clear() {
        participants.clear()
        notifyDataSetChanged()
    }
}