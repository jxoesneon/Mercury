package dev.mercury.launcher.platform.android

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Snapshot of the currently active media session, plus transport actions that
 * dispatch through the underlying [MediaController].
 *
 * The four constructor fields are the observable state. The transport methods
 * ([playPause], [skipNext], [skipPrevious]) are live binder calls wrapped
 * defensively: they never throw and report whether the dispatch was attempted
 * without an exception. Note that [copy] does not preserve the transport
 * binding — copies are pure data.
 */
data class MediaControlSnapshot(
    val title: String?,
    val artist: String?,
    val packageName: String,
    val isPlaying: Boolean,
) {
    /** Internal transport binding; not part of the data-class contract. */
    internal var transport: Transport? = null

    internal fun interface Transport {
        fun dispatch(action: Int): Boolean
    }

    fun playPause(): Boolean = transport?.dispatch(ACTION_PLAY_PAUSE) ?: false
    fun skipNext(): Boolean = transport?.dispatch(ACTION_SKIP_NEXT) ?: false
    fun skipPrevious(): Boolean = transport?.dispatch(ACTION_SKIP_PREVIOUS) ?: false

    companion object {
        internal const val ACTION_PLAY_PAUSE = 0
        internal const val ACTION_SKIP_NEXT = 1
        internal const val ACTION_SKIP_PREVIOUS = 2

        internal fun dispatch(controller: MediaController?, action: Int): Boolean {
            if (controller == null) return false
            val controls = runCatching { controller.transportControls }.getOrNull() ?: return false
            return runCatching {
                when (action) {
                    // TransportControls has no playPause() toggle — emulate it
                    // from the current playback state.
                    ACTION_PLAY_PAUSE -> {
                        val playing = runCatching {
                            controller.playbackState?.state == PlaybackState.STATE_PLAYING
                        }.getOrDefault(false)
                        if (playing) controls.pause() else controls.play()
                    }
                    ACTION_SKIP_NEXT -> controls.skipToNext()
                    ACTION_SKIP_PREVIOUS -> controls.skipToPrevious()
                }
                true
            }.getOrDefault(false)
        }
    }
}

/**
 * Tracks the active media session through [MediaSessionManager]. Mercury holds
 * a notification listener service, so [getActiveSessions] is keyed by that
 * listener's [ComponentName] — pass it as [listenerComponent]. When the
 * component is null, or the platform refuses with a [SecurityException]
 * (listener access revoked), every API degrades to a graceful no-op and the
 * listener receives `null` snapshots.
 *
 * Threading: all callbacks arrive on the main thread (the handler used by the
 * framework callbacks). `start`/`stop` should be called from the main thread.
 */
class MediaSessionMonitor(
    private val context: Context,
    private val listenerComponent: ComponentName? = null,
) {
    private val sessionManager: MediaSessionManager?
        get() = context.getSystemService(MediaSessionManager::class.java)

    private var listener: ((MediaControlSnapshot?) -> Unit)? = null
    private val trackedControllers = CopyOnWriteArrayList<Pair<MediaController, MediaController.Callback>>()
    private var activeController: MediaController? = null

    private val sessionsChangedListener = MediaSessionManager.OnActiveSessionsChangedListener {
        refreshControllers()
    }

    /**
     * Begins monitoring. [listener] is invoked with the current snapshot (or
     * null when nothing is playing / permission missing) immediately and on
     * every session/metadata/playback-state change until [stop].
     */
    fun start(listener: (MediaControlSnapshot?) -> Unit) {
        stop()
        this.listener = listener
        val component = listenerComponent
        if (component == null) {
            listener(null)
            return
        }
        val manager = sessionManager
        if (manager == null) {
            listener(null)
            return
        }
        runCatching {
            manager.addOnActiveSessionsChangedListener(sessionsChangedListener, component)
        }.onFailure {
            // No listener access — degrade silently.
            listener(null)
            return
        }
        refreshControllers()
    }

    /** Stops monitoring and unregisters all callbacks. Safe to call repeatedly. */
    fun stop() {
        val component = listenerComponent
        if (component != null) {
            runCatching {
                sessionManager?.removeOnActiveSessionsChangedListener(sessionsChangedListener)
            }
        }
        untrackAll()
        activeController = null
        listener = null
    }

    private fun activeSessions(): List<MediaController> {
        val component = listenerComponent ?: return emptyList()
        val manager = sessionManager ?: return emptyList()
        return runCatching { manager.getActiveSessions(component) }
            .getOrNull().orEmpty()
    }

    private fun refreshControllers() {
        untrackAll()
        val controllers = activeSessions()
        if (controllers.isEmpty()) {
            activeController = null
            emit()
            return
        }
        for (controller in controllers) {
            val callback = object : MediaController.Callback() {
                override fun onMetadataChanged(metadata: MediaMetadata?) = emit()
                override fun onPlaybackStateChanged(state: PlaybackState?) = emit()
                override fun onSessionDestroyed() {
                    refreshControllers()
                }
            }
            runCatching { controller.registerCallback(callback) }
                .onSuccess { trackedControllers.add(controller to callback) }
        }
        activeController = pickActive(controllers)
        emit()
    }

    /** Prefer a playing controller; otherwise the first in priority order. */
    private fun pickActive(controllers: List<MediaController>): MediaController? =
        controllers.firstOrNull { isPlaying(it) } ?: controllers.firstOrNull()

    private fun isPlaying(controller: MediaController): Boolean = runCatching {
        controller.playbackState?.state == PlaybackState.STATE_PLAYING
    }.getOrDefault(false)

    private fun emit() {
        val notify = listener ?: return
        notify(snapshotFor(activeController))
    }

    private fun snapshotFor(controller: MediaController?): MediaControlSnapshot? {
        if (controller == null) return null
        val metadata = runCatching { controller.metadata }.getOrNull()
        val playing = isPlaying(controller)
        val packageName = runCatching { controller.packageName }.getOrNull() ?: return null
        val snapshot = MediaControlSnapshot(
            title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE),
            artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST),
            packageName = packageName,
            isPlaying = playing,
        )
        snapshot.transport = MediaControlSnapshot.Transport { action ->
            MediaControlSnapshot.dispatch(controller, action)
        }
        return snapshot
    }

    private fun untrackAll() {
        for ((controller, callback) in trackedControllers) {
            runCatching { controller.unregisterCallback(callback) }
        }
        trackedControllers.clear()
    }
}
