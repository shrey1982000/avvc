package com.hci.android.rollingthunder.ui.aavrtivideovcall

import android.util.Log
import io.socket.client.IO
import io.socket.client.Socket
import io.socket.client.Ack
import org.json.JSONArray
import org.json.JSONObject
import java.net.URISyntaxException

// libMediasoup imports
//import java.io.
// Mediasoup imports
import org.mediasoup.droid.Device
import org.mediasoup.droid.Transport
import org.mediasoup.droid.Producer
import org.mediasoup.droid.Consumer
import org.mediasoup.droid.SendTransport
import org.mediasoup.droid.RecvTransport
import org.webrtc.PeerConnection          // ← this brings PeerConnection and its inner Options class
import org.webrtc.PeerConnectionFactory
// WebRTC imports (from mediasoup library)
import org.webrtc.*

object SocketManager {

    internal var socket: Socket? = null

    // Mediasoup Device
    private var device: Device? = null

    // Room state
    private var roomId: String? = null
    private var username: String? = null
    private var mySocketId: String? = null
    private var rtpCapabilities: String? = null
    val peers = mutableMapOf<String, String>()

    // Transports
    internal var sendTransport: SendTransport? = null
    private var recvTransport: RecvTransport? = null

    // Producers
    private var audioProducer: Producer? = null
    private var videoProducer: Producer? = null

    // Consumers
    private val consumers = mutableMapOf<String, Consumer>()

    // Callbacks for UI updates
    var onLocalVideoReady: ((VideoTrack) -> Unit)? = null
    var onRemoteVideoAdded: ((String, VideoTrack) -> Unit)? = null
    var onRemoteAudioAdded: ((String, AudioTrack) -> Unit)? = null
    var onPeerJoined: ((String, String) -> Unit)? = null
    var onPeerLeft: ((String) -> Unit)? = null
    var onRoomJoined: (() -> Unit)? = null
    var onRemoteVideoToggled: ((String, Boolean) -> Unit)? = null
    var onConnected: (() -> Unit)? = null
    var onConnectFailed: ((String) -> Unit)? = null

    // If joinRoom() is called before socket is ready, store it and fire when connected
    private var     pendingJoin: (() -> Unit)? = null


    /**
     * Fetches a valid auth token via [TokenManager], then opens the socket.
     * Safe to call multiple times — no-ops if already connected.
     *
     * [onResult] is optional; receives (success: Boolean, errorMsg: String?).
     */
    fun connect(onResult: ((Boolean, String?) -> Unit)? = null) {
        if (socket?.connected() == true) {
            Log.d("SIO", "Already connected")
            onResult?.invoke(true, null)
            return
        }

        // Obtain a fresh token (from cache or a new login) before connecting
        TokenManager.getValidToken { token, error ->
            if (token == null) {
                Log.e("SIO", "Cannot connect — token error: $error")
                onConnectFailed?.invoke(error ?: "Auth failed")
                onResult?.invoke(false, error)
                return@getValidToken
            }

            openSocket(token, onResult)
        }
    }

    private fun openSocket(token: String, onResult: ((Boolean, String?) -> Unit)? = null) {
        try {
            val options = IO.Options().apply {
                forceNew    = true
                reconnection = true
                reconnectionAttempts = 10
                reconnectionDelay    = 1000
                timeout     = 10000L
                transports  = arrayOf("websocket")
                extraHeaders = mapOf(
                    "Origin"        to listOf("https://call.unifiedsmartsolutions.com"),
                    "Authorization" to listOf(token)
                )
            }

            socket = IO.socket("https://videocall.unifiedsmartsolutions.com", options)

            socket?.let { s ->
                setupSocketListeners(s)
                s.connect()
                Log.i("SIO", "Connection attempt started with fresh token")
                onResult?.invoke(true, null)
            }
        } catch (e: URISyntaxException) {
            Log.e("SIO", "Invalid URI", e)
            onResult?.invoke(false, e.message)
        } catch (e: Exception) {
            Log.e("SIO", "Socket init failed", e)
            onResult?.invoke(false, e.message)
        }
    }

    private fun setupSocketListeners(s: Socket) {
        s.on(Socket.EVENT_CONNECT) {
            Log.d("SIO", "✓ Connected successfully!")
            onConnected?.invoke()
            // Fire any join that was requested before the socket was ready
            pendingJoin?.invoke()
            pendingJoin = null
        }

        s.on(Socket.EVENT_CONNECT_ERROR) { args ->
            val err = args.getOrNull(0)
            val msg = when (err) {
                is Throwable -> err.message ?: err.javaClass.simpleName
                else -> err?.toString() ?: "unknown error"
            }
            Log.e("SIO", "Connect error: $msg")
            onConnectFailed?.invoke(msg)
        }

        s.on(Socket.EVENT_DISCONNECT) { args ->
            val reason = args.joinToString()
            Log.d("SIO", "Disconnected: $reason")

            // If kicked for auth reasons, clear the cached token so the next
            // reconnect attempt fetches a fresh one automatically.
            if (reason.contains("transport error", ignoreCase = true) ||
                reason.contains("401", ignoreCase = true) ||
                reason.contains("unauthorized", ignoreCase = true)
            ) {
                Log.w("SIO", "Auth-related disconnect — clearing cached token")
                TokenManager.clearToken()
            }
        }

        s.on("user-joined") { args ->
            if (args.isNotEmpty() && args[0] is JSONObject) {
                val payload = args[0] as JSONObject
                val socketId = payload.getString("socketId")
                val user = payload.getString("username")
                if (socketId == mySocketId) return@on  // ignore our own echo
                peers[socketId] = user
                Log.d("SIO", "User joined: $user ($socketId)")
                onPeerJoined?.invoke(socketId, user)
            }
        }

        s.on("user-left") { args ->
            if (args.isNotEmpty() && args[0] is JSONObject) {
                val payload = args[0] as JSONObject
                val socketId = payload.getString("socketId")
                val user = payload.getString("username")
                peers.remove(socketId)
                Log.d("SIO", "User left: $user ($socketId)")
                onPeerLeft?.invoke(socketId)
            }
        }

        s.on("new-producer") { args ->
            if (args.isNotEmpty() && args[0] is JSONObject) {
                val payload = args[0] as JSONObject
                val socketId = payload.getString("socketId")
                val producerId = payload.getString("producerId")
                val kind = payload.getString("kind")
                Log.d("SIO", "New producer: $kind from $socketId")
                consumeMedia(producerId, kind, socketId)
            }
        }
        s.on("peer-track-status") { args ->
            if (args.isNotEmpty() && args[0] is JSONObject) {
                val payload = args[0] as JSONObject
                val socketId = payload.optString("socketId", "")
                val kind = payload.getString("kind")
                val enabled = payload.getBoolean("enabled")
                Log.d("SIO", "peer-track-status: $kind=$enabled from '$socketId'")
                if (kind == "video") onRemoteVideoToggled?.invoke(socketId, enabled)
            }
        }
    }

    fun joinRoom(newRoomId: String, newUsername: String) {
        roomId = newRoomId
        username = newUsername

        if (socket?.connected() != true) {
            Log.w("SIO", "Not connected yet — queuing join for when socket connects")
            pendingJoin = { joinRoom(newRoomId, newUsername) }
            return
        }

        val joinPayload = JSONObject().apply {
            put("roomId", roomId)
            put("username", username)
        }

        socket?.emit("join-room", joinPayload, object : Ack {
            override fun call(vararg args: Any?) {
                if (args.isNotEmpty() && args[0] is JSONObject) {
                    val response = args[0] as JSONObject
                    if (response.has("error")) {
                        Log.e("SIO", "Join error: ${response.getString("error")}")
                    } else {
                        rtpCapabilities = response.optJSONObject("rtpCapabilities")?.toString()
                        mySocketId = response.optString("socketId", socket?.id() ?: "")
                        Log.d("SIO", "My socketId: $mySocketId")

                        val peersArray = response.optJSONArray("peers") ?: JSONArray()
                        peers.clear()
                        for (i in 0 until peersArray.length()) {
                            val peer = peersArray.getJSONObject(i)
                            val socketId = peer.getString("socketId")
                            val user = peer.getString("username")
                            if (socketId == mySocketId) continue  // skip ourselves
                            peers[socketId] = user
                            onPeerJoined?.invoke(socketId, user)
                        }

                        Log.d("SIO", "✓ Joined room! Peers: ${peers.size}")
                        initializeDevice()
                    }
                }
            }
        })
    }

    // FIX 1: Use PeerConnection.Options (not PeerConnectionFactory.Options)
    private fun initializeDevice() {
        try {
            if (rtpCapabilities == null) {
                Log.e("MEDIASOUP", "No RTP capabilities available")
                return
            }

            device = Device()

            // Use PeerConnection.Options (not PeerConnectionFactory.Options)
            device?.load(rtpCapabilities!!, null)
            Log.d("MEDIASOUP", "✓ Device initialized and loaded")
            createTransports()

        } catch (e: Exception) {
            Log.e("MEDIASOUP", "Failed to initialize device", e)
            e.printStackTrace()
        }
    }

    private fun createTransports() {
        createSendTransportOnServer()
        createRecvTransportOnServer()
    }

    private fun createSendTransportOnServer() {
        if (roomId == null) return

        val payload = JSONObject().apply {
            put("roomId", roomId)
            put("direction", "send")
        }

        socket?.emit("create-transport", payload, object : Ack {
            override fun call(vararg args: Any?) {
                if (args.isNotEmpty() && args[0] is JSONObject) {
                    val response = args[0] as JSONObject
                    if (response.has("error")) {
                        Log.e("SIO", "Send transport error: ${response.optString("error")}")
                    } else {
                        Log.d("SIO", "✓ Send transport params received")
                        createSendTransport(response)
                    }
                }
            }
        })
    }

    private fun createRecvTransportOnServer() {
        if (roomId == null) return

        val payload = JSONObject().apply {
            put("roomId", roomId)
            put("direction", "recv")
        }

        socket?.emit("create-transport", payload, object : Ack {
            override fun call(vararg args: Any?) {
                if (args.isNotEmpty() && args[0] is JSONObject) {
                    val response = args[0] as JSONObject
                    if (response.has("error")) {
                        Log.e("SIO", "Recv transport error: ${response.optString("error")}")
                    } else {
                        Log.d("SIO", "Recv transport params received")
                        createRecvTransport(response)
                    }
                }
            }
        })
    }

    // FIX 2 & 3: Transport.Listener signatures
    private fun createSendTransport(params: JSONObject) {
        try {
            val transportId = params.getString("id")
            val iceParameters = params.getString("iceParameters")
            val iceCandidates = params.getString("iceCandidates")
            val dtlsParameters = params.getString("dtlsParameters")

            sendTransport = device?.createSendTransport(
                object : SendTransport.Listener {

                    override fun onConnect(transport: Transport, dtlsParameters: String) {
                        Log.d("MEDIASOUP", "SendTransport → onConnect called")
                        connectTransportOnServer(transportId, dtlsParameters)
                    }

                    override fun onConnectionStateChange(transport: Transport, connectionState: String) {
                        Log.d("MEDIASOUP", "SendTransport → connection state: $connectionState")
                    }

                    override fun onProduceData(
                        transport: Transport,
                        sctpStreamParameters: String,
                        label: String,
                        protocol: String,
                        appData: String
                    ): String {
                        Log.w("MEDIASOUP", "onProduceData called — but we don't use data channels")
                        return ""   // ← very important: return empty string
                    }

                    override fun onProduce(
                        transport: Transport,
                        kind: String,
                        rtpParameters: String,
                        appData: String
                    ): String {
                        // We usually return "" here too — because we call produce() ourselves
                        Log.d("MEDIASOUP", "onProduce called for kind: $kind")
                        return ""
                    }
                },

                transportId,
                iceParameters,
                iceCandidates,
                dtlsParameters
            )

            Log.d("MEDIASOUP", "✓ SendTransport created → ID: $transportId")
            checkIfReadyToProduce()

        } catch (e: Exception) {
            Log.e("MEDIASOUP", "Failed to create SendTransport", e)
            e.printStackTrace()
        }
    }

    private fun createRecvTransport(params: JSONObject) {
        try {
            val transportId = params.getString("id")
            val iceParameters = params.getString("iceParameters")
            val iceCandidates = params.getString("iceCandidates")
            val dtlsParameters = params.getString("dtlsParameters")

            recvTransport = device?.createRecvTransport(
                object : RecvTransport.Listener {
                    // onConnect returns VOID (Unit), not String!
                    override fun onConnect(transport: Transport, dtlsParameters: String) {
                        Log.d("MEDIASOUP", "RecvTransport onConnect")
                        connectTransportOnServer(transportId, dtlsParameters)
                        // No return value needed
                    }

                    override fun onConnectionStateChange(
                        transport: Transport,
                        connectionState: String
                    ) {
                        Log.d("MEDIASOUP", "RecvTransport state: $connectionState")
                    }
                },
                transportId,
                iceParameters,
                iceCandidates,
                dtlsParameters
            )

            Log.d("MEDIASOUP", "✓ RecvTransport created: $transportId")
            checkIfReadyToProduce()

        } catch (e: Exception) {
            Log.e("MEDIASOUP", "Failed to create RecvTransport", e)
            e.printStackTrace()
        }
    }

    private fun connectTransportOnServer(transportId: String, dtlsParameters: String) {
        val payload = JSONObject().apply {
            put("roomId", roomId)
            put("transportId", transportId)
            put("dtlsParameters", JSONObject(dtlsParameters))
        }

        socket?.emit("connect-transport", payload, object : Ack {
            override fun call(vararg args: Any?) {
                if (args.isNotEmpty() && args[0] is JSONObject) {
                    val response = args[0] as JSONObject
                    if (response.optBoolean("success")) {
                        Log.d("SIO", "✓ Transport connected: $transportId")
                    }
                }
            }
        })
    }

    private fun checkIfReadyToProduce() {
        if (sendTransport != null && recvTransport != null) {
            Log.d("MEDIASOUP", "✓✓ Both transports ready!")
            getExistingProducers()
            startProducingMedia()
            onRoomJoined?.invoke()
        }
    }

    private fun startProducingMedia() {
        val transport = sendTransport ?: return
        val socket = socket ?: return
        val room = roomId ?: return

        Log.d("MEDIASOUP", "Starting to produce media...")
        Log.d("MEDIASOUP", "Audio track: ${MediaManager.localAudioTrack?.id()}")
        Log.d("MEDIASOUP", "Video track: ${MediaManager.localVideoTrack?.id()}")

        MediaManager.localAudioTrack?.let {
            Log.d("MEDIASOUP", "Producing audio...")
            MediaManager.produceAudio(transport, room, socket)
        } ?: Log.e("MEDIASOUP", " No audio track to produce!")

        MediaManager.localVideoTrack?.let {
            Log.d("MEDIASOUP", "Producing video...")
            MediaManager.produceVideo(transport, room, socket)
            onLocalVideoReady?.invoke(it)
        } ?: Log.e("MEDIASOUP", " No video track to produce!")
    }

    private fun getExistingProducers() {
        val payload = JSONObject().apply { put("roomId", roomId) }

        socket?.emit("get-producers", payload, object : Ack {
            override fun call(vararg args: Any?) {
                if (args.isNotEmpty() && args[0] is JSONObject) {
                    val response = args[0] as JSONObject
                    val producers = response.optJSONArray("producers") ?: JSONArray()
                    Log.d("SIO", "Existing producers: ${producers.length()}")
                    for (i in 0 until producers.length()) {
                        val producer = producers.getJSONObject(i)
                        val producerId = producer.getString("producerId")
                        val kind = producer.getString("kind")
                        val socketId = producer.optString("socketId", "")
                        consumeMedia(producerId, kind, socketId)
                    }
                }
            }
        })
    }

    private fun consumeMedia(producerId: String, kind: String, ownerSocketId: String) {
        if (recvTransport == null || device == null) {
            Log.e("MEDIASOUP", "Cannot consume: transport or device not ready")
            return
        }

        val payload = JSONObject().apply {
            put("roomId", roomId)
            put("transportId", recvTransport?.id)
            put("producerId", producerId)
            put("rtpCapabilities", JSONObject(rtpCapabilities ?: "{}"))
        }

        socket?.emit("consume", payload, object : Ack {
            override fun call(vararg args: Any?) {
                if (args.isNotEmpty() && args[0] is JSONObject) {
                    val response = args[0] as JSONObject
                    if (response.has("error")) {
                        Log.e("SIO", "Consume error: ${response.optString("error")}")
                        return
                    }

                    try {
                        val consumerId = response.getString("id")
                        val remoteProducerId = response.getString("producerId")
                        val rtpParameters = response.getJSONObject("rtpParameters").toString()
                        // Use the socketId we know from new-producer/get-producers.
                        // Fall back to what server echoes in the consume response if we didn't have it.
                        val resolvedSocketId = ownerSocketId.ifEmpty {
                            response.optString("socketId", "")
                        }

                        val consumer = recvTransport?.consume(
                            object : Consumer.Listener {
                                override fun onTransportClose(consumer: Consumer) {
                                    Log.d("MEDIASOUP", "Consumer transport closed")
                                }
                            },
                            consumerId,
                            remoteProducerId,
                            kind,
                            rtpParameters,
                            "{}"
                        )

                        if (consumer != null) {
                            consumers[consumerId] = consumer
                            Log.d("MEDIASOUP", "✓ Consumer created: $kind for socket '$resolvedSocketId'")
                            resumeConsumer(consumerId)

                            val track = consumer.track
                            if (kind == "video" && track is VideoTrack) {
                                onRemoteVideoAdded?.invoke(resolvedSocketId, track)
                            } else if (kind == "audio" && track is AudioTrack) {
                                onRemoteAudioAdded?.invoke(resolvedSocketId, track)
                            }
                        }

                    } catch (e: Exception) {
                        Log.e("MEDIASOUP", "Failed to create consumer", e)
                        e.printStackTrace()
                    }
                }
            }
        })
    }

    private fun resumeConsumer(consumerId: String) {
        val payload = JSONObject().apply {
            put("roomId", roomId)
            put("consumerId", consumerId)
        }

        socket?.emit("resume-consumer", payload, object : Ack {
            override fun call(vararg args: Any?) {
                Log.d("SIO", "✓ Consumer resumed: $consumerId")
            }
        })
    }

    fun isConnected(): Boolean = socket?.connected() == true

    fun disconnect() {
        audioProducer?.close()
        videoProducer?.close()
        consumers.values.forEach { it.close() }
        consumers.clear()
        sendTransport?.close()
        recvTransport?.close()
        sendTransport = null    // ← add this
        recvTransport = null

        try { device?.dispose() } catch (e: Exception) { Log.w("SIO", "device dispose: ${e.message}") }
        device = null

        socket?.disconnect()
        socket = null

        roomId = null
        username = null
        mySocketId = null
        rtpCapabilities = null
        peers.clear()
        device = null

        Log.i("SIO", "Disconnected and cleaned up")
    }
}