package com.hci.android.rollingthunder.ui.aavrtivideovcall

import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.hci.android.rollingthunder.ui.aavrtivideovcall.databinding.ItemParticipantBinding
import org.webrtc.EglBase
import org.webrtc.RendererCommon
import org.webrtc.VideoTrack

class ParticipantAdapter(
    private val eglBase: EglBase
) : RecyclerView.Adapter<ParticipantAdapter.ParticipantViewHolder>() {

    // Data model for one remote participant
    data class Participant(
        val socketId: String,
        val username: String,
        val videoTrack: VideoTrack?
    )

    private val participants = mutableListOf<Participant>()

    // ── ViewHolder ─────────────────────────────────────────────────────────

    inner class ParticipantViewHolder(
        private val binding: ItemParticipantBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        init {
            // Init the renderer once when the ViewHolder is created — never again
            binding.participantVideo.init(eglBase.eglBaseContext, null)
            binding.participantVideo.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
            binding.participantVideo.setEnableHardwareScaler(true)
            binding.participantVideo.setBackgroundColor(Color.parseColor("#282c35"))
        }

        fun bind(participant: Participant) {
            // Always clear previous track before attaching new one
            binding.participantVideo.clearImage()
            binding.participantVideo.setBackgroundColor(Color.parseColor("#282c35"))

            binding.participantName.text = participant.username

            participant.videoTrack?.let { track ->
                track.addSink(binding.participantVideo)
                binding.participantVideo.setBackgroundColor(Color.TRANSPARENT)

                // Re-attach after short delay to ensure first frame renders
                binding.participantVideo.postDelayed({
                    track.removeSink(binding.participantVideo)
                    track.addSink(binding.participantVideo)
                }, 500)
            }
        }

        fun release() {
            // Called when ViewHolder is being recycled — detach track cleanly
            val position = bindingAdapterPosition
            if (position != RecyclerView.NO_ID.toInt() && position < participants.size) {
                participants[position].videoTrack?.removeSink(binding.participantVideo)
            }
            binding.participantVideo.clearImage()
        }
    }

    // ── Adapter overrides ──────────────────────────────────────────────────

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ParticipantViewHolder {
        val binding = ItemParticipantBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return ParticipantViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ParticipantViewHolder, position: Int) {
        holder.bind(participants[position])
    }

    override fun onViewRecycled(holder: ParticipantViewHolder) {
        super.onViewRecycled(holder)
        holder.release()
    }

    override fun getItemCount() = participants.size

    // ── Public API ─────────────────────────────────────────────────────────

    fun addParticipant(socketId: String, username: String, videoTrack: VideoTrack?) {
        if (participants.none { it.socketId == socketId }) {
            participants.add(Participant(socketId, username, videoTrack))
            notifyItemInserted(participants.size - 1)
        }
    }

    fun updateVideoTrack(socketId: String, videoTrack: VideoTrack) {
        val index = participants.indexOfFirst { it.socketId == socketId }
        if (index != -1) {
            participants[index] = participants[index].copy(videoTrack = videoTrack)
            notifyItemChanged(index)
        }
    }

    fun removeParticipant(socketId: String) {
        val index = participants.indexOfFirst { it.socketId == socketId }
        if (index != -1) {
            participants.removeAt(index)
            notifyItemRemoved(index)
            // Notify range so span sizes recalculate for remaining items
            notifyItemRangeChanged(index, participants.size - index)
        }
    }

    fun setVideoEnabled(socketId: String, enabled: Boolean) {
        val index = participants.indexOfFirst { it.socketId == socketId }
        if (index != -1) {
            notifyItemChanged(index)
        }
    }

    fun getCount() = participants.size

    fun releaseAll() {
        participants.clear()
        notifyDataSetChanged()
    }
}