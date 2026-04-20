package com.hci.android.rollingthunder.ui.aavrtivideovcall

import android.animation.ValueAnimator
import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.MotionEvent
import android.view.OrientationEventListener
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.cardview.widget.CardView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.webrtc.EglBase
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack

class MainActivity : AppCompatActivity() {

    private val DEBUG_LOOPBACK_ENABLED = true

    // ── Join screen views ──────────────────────────────────────────────────
    private lateinit var joinScreenRoot: View
    private lateinit var roomEdit: EditText
    private lateinit var usernameEdit: EditText
    private lateinit var joinButton: Button
    private lateinit var statusText: TextView
    private lateinit var createRoomButton: Button
    private lateinit var roomCodeBanner: LinearLayout
    private lateinit var roomCodeLabel: TextView
    private lateinit var copyRoomButton: Button

    // ── Joining overlay ────────────────────────────────────────────────────
    private lateinit var joiningOverlay: CardView
    private lateinit var joiningDim: View
    private lateinit var joiningLabel: TextView

    // ── In-call screen views ───────────────────────────────────────────────
    private lateinit var inCallScreenRoot: View

    // LOCAL video is now a TextureView-based custom view — rounded corners
    // work correctly regardless of what SurfaceViewRenderers are active below.
    private lateinit var localVideoView: RoundedLocalVideoView
    private lateinit var localVideoOff: View

    private lateinit var remoteVideoContainer: com.hci.android.rollingthunder.ui.aavrtivideovcall.RoundedFrameLayout
    private lateinit var remoteVideoView: SurfaceViewRenderer
    private lateinit var muteButton: ImageButton
    private lateinit var videoButton: ImageButton
    private lateinit var endCallButton: ImageButton
    private lateinit var moreButton: ImageButton
    private lateinit var peersText: TextView
    private lateinit var roomIdText: TextView

    // ── Big view states ────────────────────────────────────────────────────
    private lateinit var waitingCenter: LinearLayout
    private lateinit var centerAvatar: LinearLayout
    private lateinit var centerAvatarCircle: View
    private lateinit var centerAvatarInitial: TextView
    private lateinit var centerAvatarName: TextView

    // ── Participant bar ────────────────────────────────────────────────────
    private lateinit var participantsBar: RecyclerView
    private lateinit var thumbAdapter: ParticipantThumbAdapter

    // ── State ──────────────────────────────────────────────────────────────
    private var eglBase: EglBase? = null
    private var isAudioMuted = false
    private var isVideoEnabled = true
    private var generatedRoomId: String? = null
    private var activeRoomId: String = ""
    private var currentBigViewTrack: VideoTrack? = null
    private var pinnedSocketId: String? = null
    private var inCallScreenVisible = false

    private val avatarColors = listOf(
        "#E53935", "#8E24AA", "#1E88E5",
        "#00897B", "#F4511E", "#6D4C41"
    )

    // ── Orientation rotation ───────────────────────────────────────────────
    private var lastRotationDeg = 0f
    private lateinit var orientationListener: OrientationEventListener

    private val PERMISSION_REQUEST_CODE = 100
    private val requiredPermissions = arrayOf(
        Manifest.permission.CAMERA,
        Manifest.permission.RECORD_AUDIO,
        Manifest.permission.INTERNET
    )

    // ── Lifecycle ──────────────────────────────────────────────────────────

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContentView(R.layout.activity_host)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.insetsController?.apply {
            hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        joinScreenRoot   = findViewById(R.id.join_screen)
        inCallScreenRoot = findViewById(R.id.in_call_screen)
        joinScreenRoot.visibility   = View.VISIBLE
        inCallScreenRoot.visibility = View.GONE

        initializeViews()
        setupLocalVideoDrag()
        setupSocketCallbacks()

        if (checkPermissions()) {
            initializeWebRTC()
            SocketManager.connect()
        } else {
            requestPermissions()
        }

        setupButtonListeners()
        setupOrientationListener()

        if (DEBUG_LOOPBACK_ENABLED) {
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                DEBUG_startLocalLoopbackTest()
            }, 1500)
        }
    }

    // ── View binding ───────────────────────────────────────────────────────

    private fun initializeViews() {
        // Join screen
        usernameEdit     = joinScreenRoot.findViewById(R.id.username_edit)
        roomEdit         = joinScreenRoot.findViewById(R.id.room_edit)
        joinButton       = joinScreenRoot.findViewById(R.id.join_button)
        statusText       = joinScreenRoot.findViewById(R.id.status_text)
        createRoomButton = joinScreenRoot.findViewById(R.id.create_room_button)
        roomCodeBanner   = joinScreenRoot.findViewById(R.id.room_code_banner)
        roomCodeLabel    = joinScreenRoot.findViewById(R.id.room_code_label)
        copyRoomButton   = joinScreenRoot.findViewById(R.id.copy_room_button)

        // Joining overlay
        joiningOverlay = joinScreenRoot.findViewById(R.id.joining_overlay)
        joiningDim     = joinScreenRoot.findViewById(R.id.joining_dim)
        joiningLabel   = joinScreenRoot.findViewById(R.id.joining_label)

        // In-call screen
        // RoundedLocalVideoView replaces the old SurfaceViewRenderer PiP
        localVideoView  = inCallScreenRoot.findViewById(R.id.local_video)
        localVideoOff   = inCallScreenRoot.findViewById(R.id.local_video_off)
        remoteVideoContainer = inCallScreenRoot.findViewById(R.id.remote_video_container)
        remoteVideoView = inCallScreenRoot.findViewById(R.id.remote_video)
        muteButton      = inCallScreenRoot.findViewById(R.id.mute_button)
        videoButton     = inCallScreenRoot.findViewById(R.id.video_button)
        endCallButton   = inCallScreenRoot.findViewById(R.id.end_call_button)
        moreButton      = inCallScreenRoot.findViewById(R.id.more_button)
        peersText       = inCallScreenRoot.findViewById(R.id.peers_text)
        roomIdText      = inCallScreenRoot.findViewById(R.id.room_id_text)

        // Big view states
        waitingCenter       = inCallScreenRoot.findViewById(R.id.waiting_center)
        centerAvatar        = inCallScreenRoot.findViewById(R.id.center_avatar)
        centerAvatarCircle  = inCallScreenRoot.findViewById(R.id.center_avatar_circle)
        centerAvatarInitial = inCallScreenRoot.findViewById(R.id.center_avatar_initial)
        centerAvatarName    = inCallScreenRoot.findViewById(R.id.center_avatar_name)

        // Participant bar
        participantsBar = inCallScreenRoot.findViewById(R.id.participants_bar)
        participantsBar.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
    }

    private fun Float.dpToPx(): Float = this * resources.displayMetrics.density

    // ── Big view state helpers ─────────────────────────────────────────────

    private fun showWaiting() {
        detachBigViewTrack()
        remoteVideoView.background = ContextCompat.getDrawable(this, R.drawable.remoteview_bg)
        waitingCenter.visibility = View.VISIBLE
        centerAvatar.visibility  = View.GONE
    }

    private fun showInBigView(track: VideoTrack?, username: String, colorHex: String? = null) {
        detachBigViewTrack()
        waitingCenter.visibility = View.GONE

        if (track != null) {
            centerAvatar.visibility = View.GONE
            remoteVideoView.visibility = View.VISIBLE
            remoteVideoView.setBackgroundColor(Color.TRANSPARENT)
            try {
                track.addSink(remoteVideoView)
                currentBigViewTrack = track
                Log.d("MAIN", "✓ Remote track attached to big view")
            } catch (e: Exception) {
                Log.e("MAIN", "addSink failed: ${e.message}")
            }
        } else {
            try { remoteVideoView.clearImage() } catch (e: Exception) {
                Log.w("MAIN", "clearImage failed: ${e.message}")
            }
            showCenterAvatar(username, colorHex)
        }
    }

    private fun detachBigViewTrack() {
        try {
            currentBigViewTrack?.removeSink(remoteVideoView)
        } catch (e: Exception) {
            Log.w("MAIN", "removeSink: ${e.message}")
        }
        try {
            remoteVideoView.clearImage()
        } catch (e: Exception) {
            Log.w("MAIN", "clearImage: ${e.message}")
        }
        currentBigViewTrack = null
    }

    private fun showCenterAvatar(name: String, colorHex: String? = null) {
        centerAvatarInitial.text = name.trim().firstOrNull()?.uppercase() ?: "?"
        centerAvatarName.text    = name.trim()
        val color = colorHex ?: avatarColors[0]
        centerAvatarCircle.backgroundTintList = ColorStateList.valueOf(Color.parseColor(color))
        centerAvatar.visibility = View.VISIBLE
    }

    // ── Joining overlay helpers ────────────────────────────────────────────

    private fun showJoiningOverlay(message: String = "Joining room…") {
        joiningLabel.text         = message
        joiningDim.visibility     = View.VISIBLE
        joiningOverlay.visibility = View.VISIBLE
        joiningOverlay.bringToFront()
    }

    private fun hideJoiningOverlay() {
        joiningDim.visibility     = View.GONE
        joiningOverlay.visibility = View.GONE
    }

    // ── Thumbnail tap → pin / unpin ────────────────────────────────────────

    private fun handleThumbnailTap(socketId: String, username: String, videoTrack: VideoTrack?) {
        if (pinnedSocketId == socketId) return  // already showing — do nothing
        val participant = thumbAdapter.getParticipant(socketId)
        pinnedSocketId = socketId
        thumbAdapter.setPinned(socketId)
        // Only pass the track if video is actually on — otherwise show avatar
        val trackToShow = if (participant?.isVideoOn == true) videoTrack else null
        showInBigView(trackToShow, username, participant?.color)
    }

    // ── Local video drag ───────────────────────────────────────────────────

    private fun setupLocalVideoDrag() {
        var dX = 0f
        var dY = 0f

        localVideoView.setOnTouchListener { view, event ->
            val parent = view.parent as View
            val controlsBar = inCallScreenRoot.findViewById<View>(R.id.controls_bar)
            val bottomBoundary = controlsBar.top.toFloat()

            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    dX = view.x - event.rawX
                    dY = view.y - event.rawY
                }
                MotionEvent.ACTION_MOVE -> {
                    val newX = (event.rawX + dX).coerceIn(0f, parent.width - view.width.toFloat())
                    val newY = (event.rawY + dY).coerceIn(0f, bottomBoundary - view.height)
                    view.x = newX
                    view.y = newY
                }
                MotionEvent.ACTION_UP -> {
                    val homeX = parent.width - view.width - 22f.dpToPx()
                    val homeY = 22f.dpToPx()
                    val snapRadius = 150f.dpToPx()
                    if (kotlin.math.abs(view.x - homeX) < snapRadius &&
                        kotlin.math.abs(view.y - homeY) < snapRadius
                    ) {
                        view.animate().x(homeX).y(homeY).setDuration(200).start()
                    }
                }
            }
            true
        }
    }

    // ── Socket callbacks ───────────────────────────────────────────────────

    private fun setupSocketCallbacks() {

        SocketManager.onConnected = {
            runOnUiThread { statusText.text = "Connected — Ready" }
        }

        SocketManager.onConnectFailed = { errorMsg ->
            runOnUiThread {
                statusText.text = "Error: $errorMsg"
                hideJoiningOverlay()
                joinButton.isEnabled = true
                createRoomButton.isEnabled = true
            }
        }

        SocketManager.onPeerJoined = { socketId, username ->
            runOnUiThread {
                val color = thumbAdapter.addParticipant(socketId, username)
                if (inCallScreenVisible) {
                    participantsBar.visibility = View.VISIBLE
                    if (pinnedSocketId == null) {
                        showInBigView(null, username, color)
                    }
                }
                updatePeersUI()
            }
        }

        SocketManager.onPeerLeft = { socketId ->
            runOnUiThread {
                val wasPinned = pinnedSocketId == socketId
                if (wasPinned) {
                    pinnedSocketId = null
                    thumbAdapter.setPinned(null)
                }

                thumbAdapter.removeParticipant(socketId)
                val count = thumbAdapter.getCount()

                if (count == 0) {
                    participantsBar.visibility = View.GONE
                    showWaiting()
                } else if (wasPinned || pinnedSocketId == null) {
                    val recent = thumbAdapter.mostRecent()
                    if (recent != null) showInBigView(recent.videoTrack, recent.username, recent.color)
                }

                updatePeersUI()
            }
        }

        SocketManager.onRemoteVideoAdded = { socketId, videoTrack ->
            runOnUiThread {
                thumbAdapter.updateVideoTrack(socketId, videoTrack)
                thumbAdapter.setVideoEnabled(socketId, true)
                val isPinned     = pinnedSocketId == socketId
                val isMostRecent = thumbAdapter.mostRecent()?.socketId == socketId
                if (isPinned || (pinnedSocketId == null && isMostRecent)) {
                    val p = thumbAdapter.getParticipant(socketId)
                    showInBigView(videoTrack, p?.username ?: "", p?.color)
                }
            }
        }

        SocketManager.onRemoteAudioAdded = { socketId, _ ->
            runOnUiThread { Log.d("MAIN", "Remote audio received from $socketId") }
        }

        SocketManager.onRoomJoined = {
            runOnUiThread {
                hideJoiningOverlay()
                switchToInCallScreen(activeRoomId)
            }
        }

        SocketManager.onRemoteVideoToggled = { socketId, enabled ->
            runOnUiThread {
                if (socketId.isEmpty()) return@runOnUiThread

                thumbAdapter.setVideoEnabled(socketId, enabled)

                val displayedId = pinnedSocketId ?: thumbAdapter.mostRecent()?.socketId
                if (socketId == displayedId) {
                    val p = thumbAdapter.getParticipant(socketId)
                    if (p != null) {
                        showInBigView(
                            track    = if (enabled) p.videoTrack else null,
                            username = p.username,
                            colorHex = p.color
                        )
                    }
                }
            }
        }
    }

    // ── Button listeners ───────────────────────────────────────────────────

    private fun setupButtonListeners() {

        createRoomButton.setOnClickListener {
            val user = usernameEdit.text.toString().trim()
            if (user.isEmpty()) {
                Toast.makeText(this, "Enter your name first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val typedRoom = roomEdit.text.toString().trim()
            val newRoomId = if (typedRoom.isNotEmpty()) typedRoom else generateRoomId()
            generatedRoomId = newRoomId
            roomCodeLabel.text = "Room: $newRoomId"
            roomCodeBanner.visibility = View.VISIBLE
            roomEdit.setText(newRoomId)
            startMediaAndJoin(newRoomId, user)
        }

        copyRoomButton.setOnClickListener {
            val code = generatedRoomId ?: return@setOnClickListener
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("Room ID", code))
            Toast.makeText(this, "Room ID copied!", Toast.LENGTH_SHORT).show()
        }

        joinButton.setOnClickListener {
            val room = roomEdit.text.toString().trim()
            val user = usernameEdit.text.toString().trim()
            if (room.isEmpty() || user.isEmpty()) {
                Toast.makeText(this, "Enter room ID and your name", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            startMediaAndJoin(room, user)
        }

        muteButton.setOnClickListener {
            isAudioMuted = !isAudioMuted
            MediaManager.setAudioEnabled(!isAudioMuted)
            setButtonIcon(muteButton, if (isAudioMuted) R.drawable.mic_off else R.drawable.mic)
        }

        videoButton.setOnClickListener {
            isVideoEnabled = !isVideoEnabled
            MediaManager.setVideoEnabled(isVideoEnabled)
            setButtonIcon(videoButton, if (isVideoEnabled) R.drawable.camera else R.drawable.camera_off)
            localVideoView.visibility = if (isVideoEnabled) View.VISIBLE else View.GONE
            localVideoOff.visibility  = if (isVideoEnabled) View.GONE  else View.VISIBLE
        }

        endCallButton.setOnClickListener {
            endCallButton.isEnabled = false

            detachBigViewTrack()

            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({

                // 1. Tear down
                MediaManager.dispose()
                SocketManager.disconnect()

                // 2. Reset local video sink before release
                localVideoView.release()

                // 3. Reset state flags
                isAudioMuted   = false
                isVideoEnabled = true
                setButtonIcon(muteButton, R.drawable.mic)
                setButtonIcon(videoButton, R.drawable.camera)
                localVideoView.visibility = View.VISIBLE
                localVideoOff.visibility  = View.GONE
                localVideoView.background =
                    ContextCompat.getDrawable(this, R.drawable.rounded_pip_transparent)

                // 4. Reset UI
                inCallScreenRoot.visibility = View.GONE
                joinScreenRoot.visibility   = View.VISIBLE
                inCallScreenVisible         = false
                hideJoiningOverlay()
                joinButton.isEnabled       = true
                createRoomButton.isEnabled = true
                endCallButton.isEnabled    = true
                thumbAdapter.clear()
                participantsBar.visibility = View.GONE
                pinnedSocketId             = null

                // 5. Re-init for next session
                eglBase?.let {
                    localVideoView.init(it)  // re-arm the TextureView sink
                    MediaManager.initialize(this, it)
                }
                SocketManager.connect()

            }, 500)
        }
    }

    // ── Media + join ───────────────────────────────────────────────────────

    private fun startMediaAndJoin(roomId: String, user: String) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(currentFocus?.windowToken, 0)
        activeRoomId = roomId

        val audioTrack = MediaManager.createAudioTrack()
        val videoTrack = MediaManager.createVideoTrack(this, useFrontCamera = true)

        if (audioTrack == null || videoTrack == null) {
            Toast.makeText(this, "Failed to create media tracks", Toast.LENGTH_SHORT).show()
            statusText.text = "Media initialization failed"
            return
        }

        // RoundedLocalVideoView implements VideoSink — attach exactly like SurfaceViewRenderer
        videoTrack.addSink(localVideoView)

        joinButton.isEnabled       = false
        createRoomButton.isEnabled = false
        showJoiningOverlay("Joining room…")

        SocketManager.joinRoom(roomId, user)
    }

    // ── Helpers ────────────────────────────────────────────────────────────

    private fun generateRoomId(): String {
        val chars = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
        return (1..6).map { chars.random() }.joinToString("")
    }

    private fun switchToInCallScreen(roomId: String) {
        roomIdText.text = "Room: $roomId"
        joinScreenRoot.visibility   = View.GONE
        inCallScreenRoot.visibility = View.VISIBLE
        inCallScreenVisible = true

        val mostRecent = thumbAdapter.mostRecent()
        if (mostRecent != null) {
            participantsBar.visibility = View.VISIBLE
            showInBigView(mostRecent.videoTrack, mostRecent.username, mostRecent.color)
        } else {
            showWaiting()
        }
    }

    private fun updatePeersUI() {
        peersText.text = if (SocketManager.peers.isEmpty()) "Waiting for others…"
        else SocketManager.peers.values.joinToString(", ")
    }

    // ── WebRTC init ────────────────────────────────────────────────────────

    private fun initializeWebRTC() {
        try {
            eglBase = EglBase.create()

            // ── Local video: RoundedLocalVideoView (TextureView-based) ──────
            // init() just stores the EglBase reference for API symmetry;
            // TextureView manages its own surface internally.
            localVideoView.init(eglBase!!)
            localVideoView.setMirror(true)
            localVideoView.background =
                ContextCompat.getDrawable(this, R.drawable.rounded_pip_transparent)
            // clipToOutline and outlineProvider are set in XML; no code needed here.

            // ── Remote video: standard SurfaceViewRenderer ───────────────────
            remoteVideoView.init(eglBase?.eglBaseContext, null)
            remoteVideoView.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
            remoteVideoView.setEnableHardwareScaler(true)
            remoteVideoView.setMirror(true)
            remoteVideoView.background =
                ContextCompat.getDrawable(this, R.drawable.remoteview_bg)

            eglBase?.let { MediaManager.initialize(this, it) }
            statusText.text = "Ready"

            thumbAdapter = ParticipantThumbAdapter(eglBase!!) { socketId, username, videoTrack ->
                handleThumbnailTap(socketId, username, videoTrack)
            }
            participantsBar.adapter = thumbAdapter

        } catch (e: Exception) {
            Log.e("MAIN", "WebRTC init failed", e)
            statusText.text = "WebRTC init failed: ${e.message}"
        }
    }

    // ── Permissions ────────────────────────────────────────────────────────

    private fun checkPermissions() =
        requiredPermissions.all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }

    private fun requestPermissions() {
        ActivityCompat.requestPermissions(this, requiredPermissions, PERMISSION_REQUEST_CODE)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == PERMISSION_REQUEST_CODE) {
            if (grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
                initializeWebRTC()
                SocketManager.connect()
                statusText.text = "Ready"
            } else {
                statusText.text = "Permissions required for video call"
                Toast.makeText(
                    this, "Camera and microphone permissions are required", Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun DEBUG_startLocalLoopbackTest() {
        if (!::thumbAdapter.isInitialized) return
        val videoTrack = MediaManager.createVideoTrack(this, useFrontCamera = true)
        MediaManager.createAudioTrack()
        if (videoTrack == null) { Log.e("DEBUG", "Camera failed"); return }
        videoTrack.addSink(localVideoView)
        activeRoomId = "DEBUG-ROOM"
        joinScreenRoot.visibility   = View.GONE
        inCallScreenRoot.visibility = View.VISIBLE
        inCallScreenVisible         = true
        roomIdText.text             = "Room: DEBUG (loopback)"
        val fakeIdA = "debug-socket-A"
        thumbAdapter.addParticipant(fakeIdA, "Alice (cam)")
        thumbAdapter.updateVideoTrack(fakeIdA, videoTrack)
        thumbAdapter.setVideoEnabled(fakeIdA, true)
        val fakeIdB = "debug-socket-B"
        thumbAdapter.addParticipant(fakeIdB, "Bob (cam)")
        thumbAdapter.updateVideoTrack(fakeIdB, videoTrack)
        thumbAdapter.setVideoEnabled(fakeIdB, true)
        val fakeIdC = "debug-socket-C"
        thumbAdapter.addParticipant(fakeIdC, "Carol (no cam)")
        participantsBar.visibility = View.VISIBLE
        pinnedSocketId = fakeIdA
        thumbAdapter.setPinned(fakeIdA)
        showInBigView(videoTrack, "Alice (cam)", thumbAdapter.getParticipant(fakeIdA)?.color)
        peersText.text = "Alice (cam), Bob (cam), Carol (no cam)"
    }

    // ── Cleanup ────────────────────────────────────────────────────────────

    override fun onDestroy() {
        detachBigViewTrack()
        // Release the TextureView sink — must happen before track disposal
        localVideoView.release()
        remoteVideoView.release()
        eglBase?.release()
        super.onDestroy()
    }

    // ── Orientation rotation ───────────────────────────────────────────────

    override fun onResume() {
        super.onResume()
        if (::orientationListener.isInitialized) orientationListener.enable()
    }

    override fun onPause() {
        super.onPause()
        if (::orientationListener.isInitialized) orientationListener.disable()
    }

    /**
     * Watches the raw device orientation sensor and snaps to the four cardinal
     * angles (0 / 90 / 180 / 270).  When the snapped angle changes we smoothly
     * rotate just the UI elements that should appear upright:
     *
     *   • mute / video / more / end-call  ImageButtons  (icons only — the bar stays put)
     *   • local video PiP  (so it looks portrait-shaped regardless of device angle)
     *   • participant thumbnail items via thumbAdapter
     *
     * The remote video SurfaceViewRenderer is intentionally excluded — WebRTC
     * already delivers frames in the correct orientation via frame.rotation.
     *
     * Rotation mapping (device angle → UI rotation value):
     *   Device natural portrait (0°)   → rotate  0°   (no change)
     *   Device rotated right   (90°)   → rotate -90°  (counter-clockwise to stay upright)
     *   Device upside-down     (180°)  → rotate 180°
     *   Device rotated left    (270°)  → rotate  90°  (clockwise to stay upright)
     */
    private fun setButtonIcon(btn: ImageButton, resId: Int) {
        btn.setImageResource(resId)
        btn.tag = null
    }

    private fun setupOrientationListener() {
        orientationListener = object : OrientationEventListener(this) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == ORIENTATION_UNKNOWN) return

                // Snap to nearest 90° with a ±45° dead-zone so it doesn't
                // flicker when the device is held near a boundary.
                val snapped = when {
                    orientation <= 45  || orientation > 315 -> 0f
                    orientation in 46..135                  -> 90f
                    orientation in 136..225                 -> 180f
                    else                                    -> 270f
                }

                if (snapped == lastRotationDeg) return
                lastRotationDeg = snapped

                // UI rotation = the angle we need to turn content so it reads
                // upright on screen despite the device being rotated.
                val uiRotation = when (snapped) {
                    90f  -> -90f   // device rotated right  → rotate content left
                    180f -> 180f   // device upside-down    → rotate content 180°
                    270f -> 90f    // device rotated left   → rotate content right
                    else -> 0f    // natural portrait       → no rotation
                }

                applyUiRotation(uiRotation)
            }
        }
    }

    private fun applyUiRotation(degrees: Float) {
        val interpolator = AccelerateDecelerateInterpolator()
        val duration     = 300L

        // Animates a view to the target rotation via the shortest arc
        fun rotateView(v: View) {
            var current = v.rotation % 360f
            if (current > 180f)  current -= 360f
            if (current < -180f) current += 360f
            var delta = degrees - current
            if (delta > 180f)  delta -= 360f
            if (delta < -180f) delta += 360f
            v.animate()
                .rotation(v.rotation + delta)
                .setDuration(duration)
                .setInterpolator(interpolator)
                .start()
        }

        // ── Button ICONS only ──────────────────────────────────────────────
        // We want the circular background to stay put and only the icon to
        // rotate.  ImageButton has no separate icon-rotation API, so we use
        // a lightweight Drawable wrapper that paints the inner drawable with
        // a canvas rotation applied around the drawable's own centre.
        //
        // On first call the wrapper is created and set as the button's image.
        // On subsequent calls we just update the wrapper's angle and invalidate.

        class RotatedIconDrawable(private val inner: android.graphics.drawable.Drawable) :
            android.graphics.drawable.Drawable() {

            var angleDeg: Float = 0f
                set(value) { field = value; invalidateSelf() }

            override fun draw(canvas: android.graphics.Canvas) {
                val b = bounds
                val cx = b.exactCenterX()
                val cy = b.exactCenterY()
                canvas.save()
                canvas.rotate(angleDeg, cx, cy)
                inner.bounds = b
                inner.draw(canvas)
                canvas.restore()
            }

            override fun setAlpha(alpha: Int)                                { inner.alpha = alpha }
            override fun setColorFilter(cf: android.graphics.ColorFilter?)   { inner.colorFilter = cf }
            @Suppress("OVERRIDE_DEPRECATION")
            override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
            override fun getIntrinsicWidth()  = inner.intrinsicWidth
            override fun getIntrinsicHeight() = inner.intrinsicHeight
        }

        val WRAPPER_TAG = "rotated_icon_wrapper"

        fun rotateButtonIcon(btn: ImageButton) {
            // Get or create the wrapper
            @Suppress("UNCHECKED_CAST")
            var wrapper = btn.tag as? RotatedIconDrawable
            if (wrapper == null) {
                val icon = btn.drawable?.constantState?.newDrawable()?.mutate()
                    ?: return
                wrapper = RotatedIconDrawable(icon)
                btn.tag = wrapper
                btn.setImageDrawable(wrapper)
            }

            // Animate from current angle to target via shortest arc
            val current = wrapper.angleDeg
            var delta   = degrees - current % 360f
            if (delta > 180f)  delta -= 360f
            if (delta < -180f) delta += 360f
            val targetAngle = current + delta

            ValueAnimator.ofFloat(current, targetAngle).apply {
                this.duration     = duration
                this.interpolator = interpolator
                addUpdateListener { wrapper.angleDeg = it.animatedValue as Float }
                start()
            }
        }

        if (::muteButton.isInitialized)    rotateButtonIcon(muteButton)
        if (::videoButton.isInitialized)   rotateButtonIcon(videoButton)
        if (::moreButton.isInitialized)    rotateButtonIcon(moreButton)
        if (::endCallButton.isInitialized) rotateButtonIcon(endCallButton)

        // remoteVideoView: SurfaceViewRenderer handles frame.rotation + mirror internally.
        // No View-level rotation — any added rotation stacks on top and breaks it.
        if (::centerAvatar.isInitialized)     rotateView(centerAvatar)
        if (::waitingCenter.isInitialized)    rotateView(waitingCenter)

        // Participant thumbnails: rotate item so name/avatar stays readable.
        // thumb_video is counter-rotated to net-zero View rotation so onFrame
        // handles orientation entirely via canvas.scale(-1,1) + canvas.rotate(frame.rotation).
        if (::participantsBar.isInitialized) {
            for (i in 0 until participantsBar.childCount) {
                val item = participantsBar.getChildAt(i) ?: continue
                rotateView(item)
                val thumbVideo = item.findViewById<View>(R.id.thumb_video)
                if (thumbVideo != null) {
                    var cur = thumbVideo.rotation % 360f
                    if (cur > 180f)  cur -= 360f
                    if (cur < -180f) cur += 360f
                    var delta = (-degrees) - cur
                    if (delta > 180f)  delta -= 360f
                    if (delta < -180f) delta += 360f
                    thumbVideo.animate()
                        .rotation(thumbVideo.rotation + delta)
                        .setDuration(duration)
                        .setInterpolator(interpolator)
                        .start()
                }
            }
        }

        // ── PiP / local video — intentionally NOT rotated.
        // It stays in its natural portrait orientation at all times.
    }
}