// MusicRoom.kt
// Music Room: listen together over the internet with up to 2 friends, like a jam. Every phone streams the song
// itself; the relay in server/music-room only passes small JSON messages (what's playing, where, the shared queue).
//
// The host's phone owns the room: its player is what everyone hears, its queue is the shared queue. Guests follow it,
// and their "Add to queue" / "Play next" go to the host's queue instead of their own.

package com.mochyy.mochymusic.musicroom

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import com.mochyy.mochymusic.BuildConfig
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.constants.UsernameKey
import com.mochyy.mochymusic.extensions.metadata
import com.mochyy.mochymusic.extensions.toMediaItem
import com.mochyy.mochymusic.link.LinkPlayer
import com.mochyy.mochymusic.link.LinkSongs
import com.mochyy.mochymusic.models.MediaMetadata
import com.mochyy.mochymusic.playback.PlayerConnection
import com.mochyy.mochymusic.playback.queues.ListQueue
import com.mochyy.mochymusic.ui.component.TopToaster
import com.mochyy.mochymusic.utils.AppProxy
import com.mochyy.mochymusic.utils.dataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.min

/** someone in the room */
data class RoomMember(val id: String, val name: String, val isHost: Boolean)

/** one song in the room's shared queue, and who put it there */
data class RoomQueueEntry(val song: MediaMetadata, val addedBy: String?)

sealed interface RoomState {
    data object Idle : RoomState

    data object Connecting : RoomState

    data class InRoom(
        val code: String,
        val youId: String,
        val hostId: String?,
        val members: List<RoomMember>,
        val maxMembers: Int,
        val guestsCanControl: Boolean,
        val nowPlaying: MediaMetadata? = null,
        val playing: Boolean = false,
        val upNext: List<RoomQueueEntry> = emptyList(),
        /** the connection dropped and is being brought back; the room is still there */
        val reconnecting: Boolean = false,
        /** a guest picked something else themselves, so this phone stopped following the host */
        val detached: Boolean = false,
    ) : RoomState {
        val isHost: Boolean get() = hostId == youId
        val canControl: Boolean get() = isHost || guestsCanControl
    }

    data class Failed(@StringRes val message: Int) : RoomState
}

object MusicRoom {
    private const val TAG = "MusicRoom"

    // the host repeats where it is this often, so guests can correct drift
    private const val STATE_EVERY_MS = 4_000L

    // and the clock is re-measured this often
    private const val PING_EVERY_MS = 30_000L

    // a guest further off than this from the host jumps to the host's position
    private const val DRIFT_SEEK_MS = 700L

    // how long after following the host a different local song still counts as "catching up", not "picked something else"
    private const val SETTLE_MS = 3_000L
    private const val QUEUE_LIMIT = 25
    private const val MAX_RECONNECTS = 8

    /** a relay address was built in (MUSIC_ROOM_URL in local.properties) */
    val isConfigured: Boolean get() = BuildConfig.MUSIC_ROOM_URL.isNotBlank()

    private val _state = MutableStateFlow<RoomState>(RoomState.Idle)
    val state: StateFlow<RoomState> = _state.asStateFlow()

    // everything below is touched on the main thread only: socket callbacks post here first
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val main = Handler(Looper.getMainLooper())

    private val http by lazy {
        OkHttpClient.Builder()
            .dispatcher(AppProxy.dispatcher)
            .connectionPool(AppProxy.connectionPool)
            .connectTimeout(10, TimeUnit.SECONDS)
            // a websocket stays open, only the pings below keep it honest
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }

    private var appContext: Context? = null
    private var socket: WebSocket? = null
    private var code: String? = null
    private var hostToken: String? = null
    private var clientId: String = ""
    private var displayName: String = ""
    private var leaving = false
    private var everConnected = false
    private var reconnects = 0
    private var tickerJob: Job? = null
    private var reconnectJob: Job? = null

    // clock: the server's time is ours plus this, measured from the quickest ping
    private var clockOffsetMs = 0L
    private var bestRttMs = Long.MAX_VALUE
    private var pingId = 0
    private val pingsSent = HashMap<Int, Long>()

    // host
    private var hostPlayer: Player? = null
    private var hostListener: Player.Listener? = null
    private var sendStateJob: Job? = null
    private val addedBy = HashMap<String, String>()

    // guest
    private var lastState: JSONObject? = null
    private var lastRoomSongId: String? = null
    private var lastRoomPlaying: Boolean? = null
    private var lastAppliedAt = 0L

    // ---- what the screen calls ----------------------------------------------------------------

    fun create(context: Context) {
        if (!canStart()) return
        if (!isConfigured) return fail(R.string.music_room_not_set_up)
        prepare(context)
        _state.value = RoomState.Connecting
        scope.launch {
            val created = withContext(Dispatchers.IO) {
                runCatching { requestNewRoom() }.onFailure { Timber.tag(TAG).w(it, "Couldn't create a room") }.getOrNull()
            }
            if (created == null) return@launch fail(R.string.music_room_error_network)
            code = created.first
            hostToken = created.second
            connect()
        }
    }

    fun join(context: Context, typed: String) {
        if (!canStart()) return
        if (!isConfigured) return fail(R.string.music_room_not_set_up)
        val normalized = RoomCode.normalize(typed) ?: return fail(R.string.music_room_error_bad_code)
        prepare(context)
        code = normalized
        hostToken = null
        _state.value = RoomState.Connecting
        scope.launch { connect() }
    }

    fun leave() {
        leaving = true
        socket?.let {
            it.send(JSONObject().put("type", "leave").toString())
            it.close(1000, "left")
        }
        cleanup()
        _state.value = RoomState.Idle
    }

    /** after an error, back to the create / join page */
    fun dismissError() {
        if (_state.value is RoomState.Failed) _state.value = RoomState.Idle
    }

    /** host only: let guests play, pause and skip for everyone */
    fun setGuestsCanControl(on: Boolean) {
        val room = _state.value as? RoomState.InRoom ?: return
        if (!room.isHost) return
        send(JSONObject().put("type", "settings").put("guestsCanControl", on))
    }

    /** play, pause, next or previous from the room page: the host does it, a guest asks the host */
    fun control(action: String) {
        val room = _state.value as? RoomState.InRoom ?: return
        if (room.isHost) {
            applyControl(action, 0L)
        } else if (room.guestsCanControl) {
            send(JSONObject().put("type", "control").put("action", action))
        }
    }

    /** a guest who wandered off follows the host again */
    fun rejoin() {
        updateRoom { it.copy(detached = false) }
        lastRoomSongId = null
        lastRoomPlaying = null
        lastState?.let(::onRoomState)
    }

    /**
     * "Add to queue" and "Play next" from anywhere in the app. A guest's songs go to the room's shared queue (true:
     * handled, don't add them here too). The host's own queue already is the room's, so only who added them is noted.
     */
    fun offerToRoom(items: List<MediaItem>, next: Boolean): Boolean {
        val room = _state.value as? RoomState.InRoom ?: return false
        // a file on this phone can't play on the others
        val songs = items.mapNotNull { it.metadata }.filter { it.localUri == null }
        if (room.isHost) {
            songs.forEach { addedBy[it.id] = displayName }
            sendStateSoon()
            return false
        }
        if (songs.isEmpty() || room.reconnecting) return false
        songs.forEach { send(JSONObject().put("type", "add").put("song", LinkSongs.toJson(it)).put("next", next)) }
        appContext?.let { context ->
            TopToaster.show(
                text = if (songs.size == 1) {
                    context.getString(R.string.music_room_added_to_room, songs.first().title)
                } else {
                    context.getString(R.string.music_room_added_many_to_room, songs.size)
                },
                thumbnail = songs.first().thumbnailUrl,
                iconRes = R.drawable.group,
            )
        }
        return true
    }

    // ---- connection ---------------------------------------------------------------------------

    private fun canStart() = _state.value is RoomState.Idle || _state.value is RoomState.Failed

    private fun prepare(context: Context) {
        val app = context.applicationContext
        appContext = app
        clientId = clientIdOf(app)
        leaving = false
        everConnected = false
        reconnects = 0
    }

    private fun baseUrl() = BuildConfig.MUSIC_ROOM_URL.trim().trimEnd('/')

    // POST /rooms: the relay picks a free code and hands back the token that makes us its host
    private fun requestNewRoom(): Pair<String, String>? {
        val request = Request.Builder().url("${baseUrl()}/rooms").post("".toRequestBody(null)).build()
        http.newCall(request).execute().use { response ->
            if (response.code != 201) return null
            val json = JSONObject(response.body?.string().orEmpty())
            val code = json.optString("code").takeIf { it.length == RoomCode.Length } ?: return null
            val token = json.optString("hostToken").ifBlank { return null }
            return code to token
        }
    }

    private suspend fun connect() {
        val context = appContext ?: return
        val roomCode = code ?: return
        if (displayName.isEmpty()) {
            displayName = withContext(Dispatchers.IO) {
                runCatching { context.dataStore.data.first()[UsernameKey] }.getOrNull()
            }.orEmpty().trim().take(32).ifBlank { "Listener" }
        }
        val base = baseUrl().toHttpUrlOrNull() ?: return fail(R.string.music_room_not_set_up)
        val url = base.newBuilder()
            .addPathSegment("rooms")
            .addPathSegment(roomCode)
            .addPathSegment("ws")
            .addQueryParameter("clientId", clientId)
            .addQueryParameter("name", displayName)
        hostToken?.let { url.addQueryParameter("hostToken", it) }
        socket = http.newWebSocket(Request.Builder().url(url.build()).build(), SocketListener())
    }

    // socket events arrive on okhttp's threads; each is moved to the main thread, and one from an old socket is dropped
    private class SocketListener : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) {
            main.post { if (webSocket === socket) onMessage(text) }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            main.post { if (webSocket === socket) onDropped(code, null) }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val status = response?.code ?: -1
            val body = runCatching { response?.body?.string() }.getOrNull()
            main.post { if (webSocket === socket) onDropped(status, body) }
        }
    }

    private fun onDropped(status: Int, body: String?) {
        socket = null
        tickerJob?.cancel()
        if (leaving) return
        val error = body?.let { runCatching { JSONObject(it).optString("error") }.getOrNull() }
        // the relay said no: retrying won't change its mind
        val refusal = when {
            status == 404 -> if (everConnected) R.string.music_room_closed else R.string.music_room_error_not_found
            status == 409 && error == "full" -> R.string.music_room_error_full
            status == 409 && error == "no_host_yet" -> R.string.music_room_error_not_ready
            status == 400 -> R.string.music_room_error_bad_code
            status == 4000 -> R.string.music_room_closed
            else -> null
        }
        if (refusal != null) return fail(refusal)
        if (!everConnected && reconnects >= 2) return fail(R.string.music_room_error_network)
        if (reconnects >= MAX_RECONNECTS) return fail(R.string.music_room_error_network)

        // a blip: keep the room on screen and try again, waiting a little longer each time
        updateRoom { it.copy(reconnecting = true) }
        val wait = min(30_000L, 1_000L shl reconnects)
        reconnects++
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(wait)
            if (!leaving) connect()
        }
    }

    private fun fail(@StringRes message: Int) {
        leaving = true
        socket?.close(1000, null)
        cleanup()
        _state.value = RoomState.Failed(message)
    }

    private fun cleanup() {
        socket = null
        tickerJob?.cancel()
        reconnectJob?.cancel()
        detachHost()
        addedBy.clear()
        pingsSent.clear()
        lastState = null
        lastRoomSongId = null
        lastRoomPlaying = null
        hostToken = null
        code = null
        bestRttMs = Long.MAX_VALUE
    }

    private fun send(message: JSONObject) {
        socket?.send(message.toString())
    }

    private fun updateRoom(change: (RoomState.InRoom) -> RoomState.InRoom) {
        val room = _state.value as? RoomState.InRoom ?: return
        _state.value = change(room)
    }

    // ---- messages from the relay --------------------------------------------------------------

    private fun onMessage(text: String) {
        val message = runCatching { JSONObject(text) }.getOrNull() ?: return
        when (message.optString("type")) {
            "welcome" -> onWelcome(message)
            "members" -> {
                updateRoom {
                    it.copy(members = parseMembers(message.optJSONArray("members")), hostId = message.str("hostId"))
                }
                refreshRole()
            }
            "host" -> {
                val wasHost = (_state.value as? RoomState.InRoom)?.isHost == true
                updateRoom {
                    it.copy(
                        hostId = message.str("hostId"),
                        guestsCanControl = message.optJSONObject("settings")?.optBoolean("guestsCanControl") == true,
                    )
                }
                val nowHost = (_state.value as? RoomState.InRoom)?.isHost == true
                if (nowHost && !wasHost) {
                    appContext?.let { TopToaster.show(text = it.getString(R.string.music_room_now_host), iconRes = R.drawable.group) }
                }
                refreshRole()
            }
            "settings" -> updateRoom {
                it.copy(guestsCanControl = message.optJSONObject("settings")?.optBoolean("guestsCanControl") == true)
            }
            "state" -> onRoomState(message)
            "add" -> onAddRequest(message)
            "control" -> onControlRequest(message)
            "pong" -> onPong(message)
            "closed" -> fail(R.string.music_room_closed)
        }
    }

    private fun onWelcome(message: JSONObject) {
        everConnected = true
        reconnects = 0
        val roomCode = message.str("code") ?: code ?: return
        code = roomCode
        // a first guess at the server's clock; the pings right after this refine it
        bestRttMs = Long.MAX_VALUE
        clockOffsetMs = message.optLong("serverTime", System.currentTimeMillis()) - System.currentTimeMillis()
        val previous = _state.value as? RoomState.InRoom
        _state.value = RoomState.InRoom(
            code = roomCode,
            youId = message.str("you") ?: clientId,
            hostId = message.str("hostId"),
            members = parseMembers(message.optJSONArray("members")),
            maxMembers = message.optInt("maxMembers", 3),
            guestsCanControl = message.optJSONObject("settings")?.optBoolean("guestsCanControl") == true,
            nowPlaying = previous?.nowPlaying,
            playing = previous?.playing ?: false,
            upNext = previous?.upNext.orEmpty(),
            detached = previous?.detached ?: false,
        )
        startTicker()
        refreshRole()
        message.optJSONObject("state")?.let(::onRoomState)
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            repeat(5) {
                sendPing()
                delay(250)
            }
            var sincePing = 0L
            while (isActive) {
                delay(STATE_EVERY_MS)
                if ((_state.value as? RoomState.InRoom)?.isHost == true) sendState()
                sincePing += STATE_EVERY_MS
                if (sincePing >= PING_EVERY_MS) {
                    sincePing = 0L
                    sendPing()
                }
            }
        }
    }

    private fun sendPing() {
        val id = ++pingId
        pingsSent[id] = System.currentTimeMillis()
        send(JSONObject().put("type", "ping").put("id", id))
    }

    // the quickest round trip gives the truest offset: the reply left the server about halfway through it
    private fun onPong(message: JSONObject) {
        val sent = pingsSent.remove(message.optInt("id", -1)) ?: return
        val received = System.currentTimeMillis()
        val rtt = received - sent
        if (rtt < bestRttMs) {
            bestRttMs = rtt
            clockOffsetMs = message.optLong("serverTime") - (sent + received) / 2
        }
    }

    private fun serverNow() = System.currentTimeMillis() + clockOffsetMs

    // ---- host ---------------------------------------------------------------------------------

    private fun refreshRole() {
        val room = _state.value as? RoomState.InRoom ?: return
        if (room.isHost) {
            attachHost()
            sendStateSoon()
        } else {
            detachHost()
        }
    }

    private fun localPlayer(): Pair<PlayerConnection, Player>? {
        val connection = LinkPlayer.current() ?: return null
        val player = runCatching { connection.player }.getOrNull() ?: return null
        return connection to player
    }

    private fun attachHost() {
        if (hostListener != null) return
        val (_, player) = localPlayer() ?: return
        val listener = object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = sendStateSoon()

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = sendStateSoon()

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) = sendStateSoon()

            override fun onTimelineChanged(timeline: Timeline, reason: Int) = sendStateSoon()
        }
        player.addListener(listener)
        hostPlayer = player
        hostListener = listener
    }

    private fun detachHost() {
        hostListener?.let { hostPlayer?.removeListener(it) }
        hostListener = null
        hostPlayer = null
        sendStateJob?.cancel()
    }

    // several player events land together (a skip is a transition, a discontinuity and a timeline change), so they're sent as one
    private fun sendStateSoon() {
        sendStateJob?.cancel()
        sendStateJob = scope.launch {
            delay(150)
            sendState()
        }
    }

    private fun sendState() {
        val room = _state.value as? RoomState.InRoom ?: return
        if (!room.isHost) return
        if (hostPlayer == null) attachHost()
        val player = hostPlayer ?: return
        val current = player.currentMediaItem?.metadata
        val upNext = upcoming(player)
        // "playing" is what the host wants: a short buffer on the host's side shouldn't pause everyone
        val playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED
        val message = JSONObject()
            .put("type", "state")
            .put("song", current?.let { LinkSongs.toJson(it) } ?: JSONObject.NULL)
            .put("queue", JSONArray(upNext.map { LinkSongs.toJson(it.song).put("addedBy", it.addedBy ?: JSONObject.NULL) }))
            .put("playing", playing)
            .put("positionMs", player.currentPosition.coerceAtLeast(0L))
            .put("at", serverNow())
        send(message)
        updateRoom { it.copy(nowPlaying = current, playing = playing, upNext = upNext) }
    }

    // the next songs in the order they'll actually play, shuffle included
    private fun upcoming(player: Player): List<RoomQueueEntry> {
        val timeline = player.currentTimeline
        if (timeline.isEmpty) return emptyList()
        val repeat = if (player.repeatMode == Player.REPEAT_MODE_ONE) Player.REPEAT_MODE_OFF else player.repeatMode
        val window = Timeline.Window()
        val out = ArrayList<RoomQueueEntry>()
        var index = player.nextMediaItemIndex
        while (index != C.INDEX_UNSET && index != player.currentMediaItemIndex && out.size < QUEUE_LIMIT) {
            timeline.getWindow(index, window).mediaItem.metadata?.let { out += RoomQueueEntry(it, addedBy[it.id]) }
            index = timeline.getNextWindowIndex(index, repeat, player.shuffleModeEnabled)
        }
        return out
    }

    // a guest added a song: it goes into the host's queue, which is everyone's
    private fun onAddRequest(message: JSONObject) {
        if ((_state.value as? RoomState.InRoom)?.isHost != true) return
        val song = message.optJSONObject("song")?.let(LinkSongs::fromJson) ?: return
        val by = message.str("by") ?: "Someone"
        val (connection, player) = localPlayer() ?: return
        addedBy[song.id] = by
        val item = song.toMediaItem()
        runCatching {
            when {
                player.mediaItemCount == 0 -> connection.service.playQueue(ListQueue(items = listOf(item)))
                message.optBoolean("next") -> connection.service.playNext(listOf(item))
                else -> connection.service.addToQueue(listOf(item))
            }
        }.onFailure { Timber.tag(TAG).w(it, "Couldn't add a guest's song") }
        appContext?.let {
            TopToaster.show(
                text = it.getString(R.string.music_room_added_by, by, song.title),
                thumbnail = song.thumbnailUrl,
                iconRes = R.drawable.queue_music,
            )
        }
        sendStateSoon()
    }

    private fun onControlRequest(message: JSONObject) {
        if ((_state.value as? RoomState.InRoom)?.isHost != true) return
        applyControl(message.optString("action"), message.optLong("positionMs"))
    }

    private fun applyControl(action: String, positionMs: Long) {
        val (connection, _) = localPlayer() ?: return
        when (action) {
            "play" -> connection.playHere()
            "pause" -> connection.pauseHere()
            "next" -> connection.seekToNextHere()
            "previous" -> connection.seekToPreviousHere()
            "seek" -> connection.seekToHere(positionMs.coerceAtLeast(0L))
        }
    }

    // ---- guest --------------------------------------------------------------------------------

    private fun onRoomState(message: JSONObject) {
        val room = _state.value as? RoomState.InRoom ?: return
        // a state from before a handover can still arrive once; the host never follows anyone
        if (room.isHost) return
        lastState = message
        val song = message.optJSONObject("song")?.let(LinkSongs::fromJson)
        val upNext = parseQueue(message.optJSONArray("queue"))
        val playing = message.optBoolean("playing")
        updateRoom { it.copy(nowPlaying = song, playing = playing, upNext = upNext) }
        if (song == null || room.detached) {
            lastRoomPlaying = playing
            return
        }
        follow(song, upNext, playing, message.optLong("positionMs"), message.optLong("at"))
    }

    private fun follow(song: MediaMetadata, upNext: List<RoomQueueEntry>, playing: Boolean, positionMs: Long, at: Long) {
        val (connection, player) = localPlayer() ?: return
        // where the host is right now: its position when it sent this, plus the time the message spent travelling
        val expected = (if (playing) positionMs + (serverNow() - at) else positionMs).coerceAtLeast(0L)
        val localId = player.currentMediaItem?.mediaId
        val now = SystemClock.elapsedRealtime()

        if (localId != song.id) {
            val settled = lastRoomSongId == song.id && now - lastAppliedAt > SETTLE_MS
            // this phone finished the song a moment before the host: the host's next update is on its way
            if (settled && localId == upNext.firstOrNull()?.song?.id) return
            // the room is still on the song this phone was told to play, so the guest picked something else
            if (settled && localId != null) {
                updateRoom { it.copy(detached = true) }
                lastRoomPlaying = playing
                return
            }
            val index = indexOf(player, song.id)
            if (index != C.INDEX_UNSET) {
                player.seekTo(index, expected)
            } else {
                connection.service.playQueue(
                    ListQueue(items = (listOf(song) + upNext.map { it.song }).map { it.toMediaItem() }, position = expected),
                )
            }
            if (playing) connection.playHere() else connection.pauseHere()
            lastAppliedAt = now
        } else {
            // only a change in the room's play / pause is applied, so a guest can still pause their own phone
            if (lastRoomPlaying != playing) {
                if (playing) connection.playHere() else connection.pauseHere()
                lastAppliedAt = now
            }
            val drift = abs(player.currentPosition - expected)
            if (drift > DRIFT_SEEK_MS && (!playing || player.isPlaying)) connection.seekToHere(expected)
        }
        lastRoomSongId = song.id
        lastRoomPlaying = playing
    }

    private fun indexOf(player: Player, mediaId: String): Int {
        for (i in 0 until player.mediaItemCount) {
            if (player.getMediaItemAt(i).mediaId == mediaId) return i
        }
        return C.INDEX_UNSET
    }

    // ---- parsing ------------------------------------------------------------------------------

    private fun parseMembers(array: JSONArray?): List<RoomMember> =
        (0 until (array?.length() ?: 0)).mapNotNull { i ->
            val m = array?.optJSONObject(i) ?: return@mapNotNull null
            RoomMember(id = m.str("id") ?: return@mapNotNull null, name = m.str("name") ?: "Listener", isHost = m.optBoolean("host"))
        }

    private fun parseQueue(array: JSONArray?): List<RoomQueueEntry> =
        (0 until (array?.length() ?: 0)).mapNotNull { i ->
            val json = array?.optJSONObject(i) ?: return@mapNotNull null
            LinkSongs.fromJson(json)?.let { RoomQueueEntry(it, json.str("addedBy")) }
        }

    // org.json hands back the text "null" for a null value, so absent and null both read as null here
    private fun JSONObject.str(name: String): String? = if (isNull(name)) null else optString(name).ifBlank { null }

    // the same id on every visit, so a reconnect takes back its own seat instead of a new one
    private fun clientIdOf(context: Context): String {
        val prefs = context.getSharedPreferences("music_room", Context.MODE_PRIVATE)
        prefs.getString("client_id", null)?.let { return it }
        val id = UUID.randomUUID().toString().replace("-", "")
        prefs.edit().putString("client_id", id).apply()
        return id
    }
}
