package com.hci.android.rollingthunder.ui.aavrtivideovcall

import android.content.Context
import android.content.Intent
import android.util.Log
import org.mediasoup.droid.Producer
import org.mediasoup.droid.MediasoupClient
import org.json.JSONObject
import org.webrtc.*
import io.socket.client.Ack

object MediaManager {

    private var peerConnectionFactory: PeerConnectionFactory? = null
    private var audioSource: AudioSource? = null
    private var videoSource: VideoSource? = null
    private var videoCapturer: CameraVideoCapturer? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null

    var localAudioTrack: AudioTrack? = null
        private set
    var localVideoTrack: VideoTrack? = null
        private set

    private var audioProducer: Producer? = null
    private var videoProducer: Producer? = null

    // ── Screen share ───────────────────────────────────────────────────────
    private var screenCapturer: VideoCapturer? = null
    private var screenVideoSource: VideoSource? = null
    private var screenSurfaceHelper: SurfaceTextureHelper? = null
    private var screenVideoTrack: VideoTrack? = null
    private var screenProducer: Producer? = null

    // Store socket and roomId for broadcasting track status
    private var currentSocket: io.socket.client.Socket? = null
    private var currentRoomId: String? = null

    // Store the shared EglBase from MainActivity
    private var sharedEglBase: EglBase? = null

    fun initialize(context: Context, eglBase: EglBase) {
        try {
            Log.d("MEDIA", "Initializing MediaManager with shared EglBase")

            this.sharedEglBase = eglBase

            MediasoupClient.initialize(context)
            Log.d("MEDIA", "✓ MediasoupClient initialized")

            val encoderFactory = DefaultVideoEncoderFactory(
                sharedEglBase!!.eglBaseContext, true, true
            )
            val decoderFactory = DefaultVideoDecoderFactory(
                sharedEglBase!!.eglBaseContext
            )

            peerConnectionFactory = PeerConnectionFactory.builder()
                .setVideoEncoderFactory(encoderFactory)
                .setVideoDecoderFactory(decoderFactory)
                .createPeerConnectionFactory()

            Log.d("MEDIA", "✓ PeerConnectionFactory created with shared EglBase")

        } catch (e: Exception) {
            Log.e("MEDIA", "Failed to initialize MediaManager", e)
            e.printStackTrace()
        }
    }

    fun createAudioTrack(): AudioTrack? {
        try {
            if (peerConnectionFactory == null) {
                Log.e("MEDIA", "PeerConnectionFactory not initialized")
                return null
            }

            val audioConstraints = MediaConstraints().apply {
                mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", "true"))
                mandatory.add(MediaConstraints.KeyValuePair("googAutoGainControl", "true"))
                mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", "true"))
                mandatory.add(MediaConstraints.KeyValuePair("googHighpassFilter", "true"))
            }

            audioSource = peerConnectionFactory?.createAudioSource(audioConstraints)
            localAudioTrack = peerConnectionFactory?.createAudioTrack(
                "audio-${System.currentTimeMillis()}", audioSource
            )

            Log.d("MEDIA", "✓ Audio track created: ${localAudioTrack?.id()}")
            return localAudioTrack

        } catch (e: Exception) {
            Log.e("MEDIA", "Failed to create audio track", e)
            e.printStackTrace()
            return null
        }
    }

    fun createVideoTrack(context: Context, useFrontCamera: Boolean = true): VideoTrack? {
        try {
            if (peerConnectionFactory == null) {
                Log.e("MEDIA", "PeerConnectionFactory not initialized")
                return null
            }
            if (sharedEglBase == null) {
                Log.e("MEDIA", "Shared EglBase not available")
                return null
            }

            Log.d("MEDIA", "Creating video track with front camera: $useFrontCamera")

            videoCapturer = createCameraCapturer(context, useFrontCamera)
            if (videoCapturer == null) {
                Log.e("MEDIA", "Failed to create camera capturer")
                return null
            }

            surfaceTextureHelper = SurfaceTextureHelper.create(
                "CaptureThread", sharedEglBase!!.eglBaseContext
            )
            if (surfaceTextureHelper == null) {
                Log.e("MEDIA", "Failed to create SurfaceTextureHelper")
                return null
            }

            videoSource = peerConnectionFactory?.createVideoSource(false)

            videoCapturer?.initialize(
                surfaceTextureHelper, context, videoSource?.capturerObserver
            )
            videoCapturer?.startCapture(1280, 720, 30)
            Log.d("MEDIA", "✓ Camera capture started: 1280x720@30fps")

            localVideoTrack = peerConnectionFactory?.createVideoTrack(
                "video-${System.currentTimeMillis()}", videoSource
            )
            Log.d("MEDIA", "✓ Video track created: ${localVideoTrack?.id()}")
            return localVideoTrack

        } catch (e: Exception) {
            Log.e("MEDIA", "Failed to create video track", e)
            e.printStackTrace()
            return null
        }
    }

    private fun createCameraCapturer(context: Context, useFrontCamera: Boolean): CameraVideoCapturer? {
        val enumerator = Camera2Enumerator(context)
        val deviceNames = enumerator.deviceNames

        for (deviceName in deviceNames) {
            if (useFrontCamera && enumerator.isFrontFacing(deviceName)) {
                val capturer = enumerator.createCapturer(deviceName, null)
                if (capturer != null) { Log.d("MEDIA", "Using front camera: $deviceName"); return capturer }
            } else if (!useFrontCamera && enumerator.isBackFacing(deviceName)) {
                val capturer = enumerator.createCapturer(deviceName, null)
                if (capturer != null) { Log.d("MEDIA", "Using back camera: $deviceName"); return capturer }
            }
        }
        for (deviceName in deviceNames) {
            val capturer = enumerator.createCapturer(deviceName, null)
            if (capturer != null) { Log.d("MEDIA", "Using fallback camera: $deviceName"); return capturer }
        }
        Log.e("MEDIA", "No camera found!")
        return null
    }

    fun produceAudio(
        sendTransport: org.mediasoup.droid.SendTransport,
        roomId: String,
        socket: io.socket.client.Socket
    ) {
        try {
            currentSocket = socket
            currentRoomId = roomId

            if (localAudioTrack == null) { Log.e("MEDIA", "No audio track to produce"); return }

            Log.d("MEDIA", "Producing audio track...")

            audioProducer = sendTransport.produce(
                object : Producer.Listener {
                    override fun onTransportClose(producer: Producer) {
                        Log.d("MEDIA", "Audio producer transport closed")
                    }
                },
                localAudioTrack, null, null, null
            )

            Log.d("MEDIA", "✓ Audio producer created: ${audioProducer?.id}")

            val rtpParameters = audioProducer?.rtpParameters ?: ""
            notifyServerOfProducer(socket, roomId, sendTransport.id, "audio", rtpParameters) { producerId ->
                Log.d("MEDIA", "✓ Server acknowledged audio producer: $producerId")
                broadcastTrackStatus(socket, roomId, "audio", true)
            }

        } catch (e: Exception) {
            Log.e("MEDIA", "Failed to produce audio", e)
            e.printStackTrace()
        }
    }

    fun produceVideo(
        sendTransport: org.mediasoup.droid.SendTransport,
        roomId: String,
        socket: io.socket.client.Socket
    ) {
        try {
            if (localVideoTrack == null) { Log.e("MEDIA", "No video track to produce"); return }

            Log.d("MEDIA", "Producing video track...")

            videoProducer = sendTransport.produce(
                object : Producer.Listener {
                    override fun onTransportClose(producer: Producer) {
                        Log.d("MEDIA", "Video producer transport closed")
                    }
                },
                localVideoTrack, null, null, null
            )

            Log.d("MEDIA", "✓ Video producer created: ${videoProducer?.id}")

            val rtpParameters = videoProducer?.rtpParameters ?: ""
            notifyServerOfProducer(socket, roomId, sendTransport.id, "video", rtpParameters) { producerId ->
                Log.d("MEDIA", "✓ Server acknowledged video producer: $producerId")
                broadcastTrackStatus(socket, roomId, "video", true)
            }

        } catch (e: Exception) {
            Log.e("MEDIA", "Failed to produce video", e)
            e.printStackTrace()
        }
    }

    // ── Screen Share ───────────────────────────────────────────────────────

    /**
     * Creates a VideoTrack from the screen via MediaProjection.
     * Call after receiving RESULT_OK from the screen capture intent.
     * The returned track can be shown locally or fed to produceScreenShare().
     */
    fun createScreenShareTrack(
        context: Context,
        eglBase: EglBase,
        resultCode: Int,
        data: Intent
    ): VideoTrack? {
        try {
            if (peerConnectionFactory == null) {
                Log.e("MEDIA", "PeerConnectionFactory not initialized")
                return null
            }
            Log.d("MEDIA", "Creating screen share track...")

            screenSurfaceHelper = SurfaceTextureHelper.create(
                "ScreenCaptureThread", eglBase.eglBaseContext
            )

            // isScreencast=true: disables face-detection, uses stable bitrate for screen content
            screenVideoSource = peerConnectionFactory?.createVideoSource(true)

            // ScreenCapturerAndroid wraps the MediaProjection token as a VideoCapturer
            screenCapturer = ScreenCapturerAndroid(
                data,
                object : android.media.projection.MediaProjection.Callback() {
                    override fun onStop() {
                        Log.d("MEDIA", "MediaProjection stopped by system")
                        stopScreenShare()
                    }
                }
            )

            screenCapturer?.initialize(
                screenSurfaceHelper, context, screenVideoSource?.capturerObserver
            )

            val dm = context.resources.displayMetrics
            screenCapturer?.startCapture(dm.widthPixels, dm.heightPixels, 15)
            Log.d("MEDIA", "✓ Screen capture started: ${dm.widthPixels}x${dm.heightPixels}@15fps")

            screenVideoTrack = peerConnectionFactory?.createVideoTrack(
                "screen-${System.currentTimeMillis()}", screenVideoSource
            )
            Log.d("MEDIA", "✓ Screen video track: ${screenVideoTrack?.id()}")
            return screenVideoTrack

        } catch (e: Exception) {
            Log.e("MEDIA", "Failed to create screen share track", e)
            e.printStackTrace()
            return null
        }
    }

    /**
     * Sends the screen track to the server via the existing send transport.
     * Only needed once the backend is live; safe to call while still in loopback
     * (sendTransport will be null and the SocketManager guard will skip it).
     */
    fun produceScreenShare(
        sendTransport: org.mediasoup.droid.SendTransport,
        roomId: String,
        socket: io.socket.client.Socket
    ) {
        try {
            val track = screenVideoTrack ?: run {
                Log.e("MEDIA", "No screen track to produce"); return
            }

            screenProducer = sendTransport.produce(
                object : Producer.Listener {
                    override fun onTransportClose(producer: Producer) {
                        Log.d("MEDIA", "Screen producer transport closed")
                    }
                },
                track, null, null, null
            )

            Log.d("MEDIA", "✓ Screen producer: ${screenProducer?.id}")

            val rtp = screenProducer?.rtpParameters ?: ""
            notifyServerOfProducer(socket, roomId, sendTransport.id, "video", rtp) { id ->
                Log.d("MEDIA", "✓ Server ack screen producer: $id")
                broadcastTrackStatus(socket, roomId, "screen", true)
            }

        } catch (e: Exception) {
            Log.e("MEDIA", "Failed to produce screen share", e)
            e.printStackTrace()
        }
    }

    /** Tears down the screen capture pipeline. Safe to call multiple times. */
    fun stopScreenShare() {
        try {
            screenProducer?.close()
            screenVideoTrack?.dispose()
            screenCapturer?.stopCapture()
            screenCapturer?.dispose()
            screenSurfaceHelper?.dispose()
            screenVideoSource?.dispose()
        } catch (e: Exception) {
            Log.e("MEDIA", "Error stopping screen share", e)
        } finally {
            screenProducer      = null
            screenVideoTrack    = null
            screenCapturer      = null
            screenSurfaceHelper = null
            screenVideoSource   = null
            Log.d("MEDIA", "✓ Screen share stopped")
        }
    }

    // ── Helpers ────────────────────────────────────────────────────────────

    private fun notifyServerOfProducer(
        socket: io.socket.client.Socket,
        roomId: String,
        transportId: String,
        kind: String,
        rtpParameters: String,
        onProducerId: (String) -> Unit
    ) {
        val payload = JSONObject().apply {
            put("roomId", roomId)
            put("transportId", transportId)
            put("kind", kind)
            put("rtpParameters", JSONObject(rtpParameters))
        }

        socket.emit("produce", payload, object : Ack {
            override fun call(vararg args: Any?) {
                if (args.isNotEmpty() && args[0] is JSONObject) {
                    val response = args[0] as JSONObject
                    val producerId = response.optString("id")
                    if (producerId.isNotEmpty()) {
                        onProducerId(producerId)
                    }
                }
            }
        })
    }

    fun switchCamera() {
        (videoCapturer as? CameraVideoCapturer)?.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(isFrontCamera: Boolean) {
                Log.d("MEDIA", "Camera switched: front=$isFrontCamera")
            }
            override fun onCameraSwitchError(errorDescription: String) {
                Log.e("MEDIA", "Camera switch error: $errorDescription")
            }
        })
    }

    fun setAudioEnabled(enabled: Boolean) {
        localAudioTrack?.setEnabled(enabled)
        Log.d("MEDIA", "Audio ${if (enabled) "enabled" else "muted"}")
        currentSocket?.let { socket ->
            currentRoomId?.let { roomId ->
                broadcastTrackStatus(socket, roomId, "audio", enabled)
            }
        }
    }

    fun setVideoEnabled(enabled: Boolean) {
        localVideoTrack?.setEnabled(enabled)
        Log.d("MEDIA", "Video ${if (enabled) "enabled" else "disabled"}")
        currentSocket?.let { socket ->
            currentRoomId?.let { roomId ->
                broadcastTrackStatus(socket, roomId, "video", enabled)
            }
        }
    }

    private fun broadcastTrackStatus(
        socket: io.socket.client.Socket,
        roomId: String,
        kind: String,
        enabled: Boolean
    ) {
        val payload = JSONObject().apply {
            put("roomId", roomId)
            put("socketId", socket.id() ?: "")
            put("kind", kind)
            put("enabled", enabled)
        }
        socket.emit("peer-track-status", payload)
        Log.d("MEDIA", "Broadcast track status: $kind = $enabled")
    }

    fun dispose() {
        Log.d("MEDIA", "Disposing MediaManager resources...")

        stopScreenShare()

        audioProducer?.close()
        videoProducer?.close()

        localAudioTrack?.dispose()
        localVideoTrack?.dispose()

        videoCapturer?.stopCapture()
        videoCapturer?.dispose()

        surfaceTextureHelper?.dispose()

        audioSource?.dispose()
        videoSource?.dispose()

        peerConnectionFactory?.dispose()

        audioProducer = null
        videoProducer = null
        localAudioTrack = null
        localVideoTrack = null
        videoCapturer = null
        surfaceTextureHelper = null
        audioSource = null
        videoSource = null
        peerConnectionFactory = null
        sharedEglBase = null
        currentSocket = null
        currentRoomId = null

        Log.d("MEDIA", "✓ Media resources disposed")
    }
}