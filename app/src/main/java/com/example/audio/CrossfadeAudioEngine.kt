package com.example.audio

import android.content.Context
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.FlagSet
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.ShuffleOrder
import com.example.audio.dj.DjBus
import com.example.audio.dj.DjSession
import com.example.audio.dj.DjState
import com.example.audio.dj.LocalAudioAnalyzer
import com.example.audio.dj.MixPlanner
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.CopyOnWriteArraySet

@OptIn(UnstableApi::class)
class CrossfadeAudioEngine(
    context: Context,
    private val serviceScope: CoroutineScope,
    audioAttributes: AudioAttributes,
) {
    val spectrumA = AudioSpectrumProcessor(publishToSpectrumBus = true)
    val spectrumB = AudioSpectrumProcessor(publishToSpectrumBus = false)

    val deckA: ExoPlayer = buildDeck(context, spectrumA, audioAttributes)
    val deckB: ExoPlayer = buildDeck(context, spectrumB, audioAttributes)

    var activeDeck: ExoPlayer = deckA
        private set
    var standbyDeck: ExoPlayer = deckB
        private set
    private var activeSpectrum: AudioSpectrumProcessor = spectrumA
    private var standbySpectrum: AudioSpectrumProcessor = spectrumB

    val sessionListeners = CopyOnWriteArraySet<Player.Listener>()

    @Volatile
    var crossfadeEnabled: Boolean = true
        private set

    @Volatile
    var userVolume: Float = 1f
        private set

    @Volatile
    var isCrossfading: Boolean = false
        private set

    private var preparedNextIndex: Int = C.INDEX_UNSET
    private var failedNextIndex: Int = C.INDEX_UNSET
    private var fadeStartElapsedMs: Long = 0L
    private var activeFadeDurationMs: Long = CrossfadeMath.DEFAULT_CROSSFADE_MS
    private var monitorJob: Job? = null
    private var suppressDeckTransitionCallback: Boolean = false

    private val deckAListener = DeckListener(deckA)
    private val deckBListener = DeckListener(deckB)

    private val analyzer = LocalAudioAnalyzer(context.applicationContext)
    private var dj: DjSession? = null
    val inDjMode: Boolean get() = dj != null

    fun startDj(): Boolean {
        val deck = activeDeck
        val idx = deck.currentMediaItemIndex
        if (deck.mediaItemCount < 2 || idx !in 0 until deck.mediaItemCount) return false
        cancelCrossfadeAndRestoreActive()
        val set = DjSession(List(deck.mediaItemCount, deck::getMediaItemAt), serviceScope, analyzer)
        dj = set
        set.begin(idx, deck.currentPosition, 1f)
        startMonitorIfNeeded()
        return true
    }

    fun stopDj() {
        if (!inDjMode) return
        activeDeck.pause()
        cancelCrossfadeAndRestoreActive()
    }

    fun requestDjNext(): Boolean {
        val set = dj ?: return false
        if (!isCrossfading) {
            set.skip = true
            set.transition = null
        } else {
            // A second tap completes the existing blend smoothly, without opening a third deck.
            val elapsed = (activeDeck.currentPosition - set.fadePosition).coerceAtLeast(0)
            val fraction = (elapsed.toDouble() / activeFadeDurationMs).coerceIn(0.0, 1.0)
            if (activeFadeDurationMs - elapsed > 600) {
                activeFadeDurationMs = (600 / (1 - fraction)).toLong()
                set.fadePosition = activeDeck.currentPosition - (fraction * activeFadeDurationMs).toLong()
            }
        }
        if (!activeDeck.playWhenReady) activeDeck.play()
        tickCrossfadeEngine()
        return true
    }

    private fun tickDj(set: DjSession, position: Long, duration: Long) {
        val remaining = duration - position
        if (isCrossfading) {
            val progress = djProgress(set)
            val plan = set.transition
            if (plan != null && plan.matched && position >= set.nextCorrectionMs && standbyDeck.isPlaying) {
                val cue = set.next?.profile?.cueMs ?: 0L
                val delta = (position - plan.startMs) * plan.rate - (standbyDeck.currentPosition - cue)
                val rate = MixPlanner.correctedRate(plan.rate, delta)
                if (abs(standbyDeck.playbackParameters.speed - rate) >= 0.002f) {
                    standbyDeck.playbackParameters = PlaybackParameters(rate, 1f)
                }
                set.nextCorrectionMs = position + 600
            }
            applyCurrentFadeGains(progress)
            DjBus.blend(progress)
            if (progress >= 1f || remaining <= 90L) finishCrossfade()
            return
        }

        if (set.restoreRate != 1f && !set.skip) {
            val rate = MixPlanner.relaxedRate(set.restoreRate, position - set.restorePosition)
            if (abs(activeDeck.playbackParameters.speed - rate) > 0.002f || rate == 1f) {
                activeDeck.playbackParameters = PlaybackParameters(rate, 1f)
            }
            if (rate == 1f) set.restoreRate = 1f
        }

        // If Next is tapped early, or the current track is very short, don't wait for the shortlist.
        if (set.pending && !set.skip && remaining > 11_000L) return
        val next = set.next ?: return
        if (preparedNextIndex != next.index) {
            set.lock()
            prepareStandby(next.index, next.profile.cueMs)
            return
        }
        if (standbyDeck.playbackState != Player.STATE_READY) return

        val plan = set.transition ?: MixPlanner.transition(
            from = set.outgoing,
            to = next.profile.copy(durationMs = standbyDeck.duration.takeIf { it > 0 } ?: next.profile.durationMs),
            position = position,
            duration = duration,
            entry = set.entryMs,
            skip = set.skip,
            speed = if (set.skip) activeDeck.playbackParameters.speed else 1f,
        ).also {
            set.transition = it
            standbyDeck.playbackParameters = PlaybackParameters(it.rate, 1f)
        }
        if (position >= plan.startMs) {
            set.onBlend(next.index, position)
            startCrossfade(plan.overlapMs, remaining)
        }
    }

    private fun djProgress(set: DjSession): Float =
        ((activeDeck.currentPosition - set.fadePosition).toFloat() / activeFadeDurationMs).coerceIn(0f, 1f)

    init {
        deckA.addListener(deckAListener)
        deckB.addListener(deckBListener)

        if (deckA.audioSessionId != C.AUDIO_SESSION_ID_UNSET) {
            AudioEqualizerController.attachToSession(deckA.audioSessionId)
        }
        if (deckB.audioSessionId != C.AUDIO_SESSION_ID_UNSET) {
            AudioEqualizerController.attachToSession(deckB.audioSessionId)
        }
        startMonitorIfNeeded()
    }

    private fun buildDeck(
        context: Context,
        processor: AudioSpectrumProcessor,
        audioAttributes: AudioAttributes,
    ): ExoPlayer {
        val renderersFactory = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    // AudioTrack can ramp tempo without draining and restarting Sonic for each step.
                    .setEnableAudioTrackPlaybackParams(true)
                    .setAudioProcessors(arrayOf(processor))
                    .build()
            }
        }
        return ExoPlayer.Builder(context, renderersFactory)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus= */ true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setHandleAudioBecomingNoisy(true)
            .build()
    }

    fun setCrossfadeEnabled(enabled: Boolean) {
        if (crossfadeEnabled == enabled) return
        crossfadeEnabled = enabled
        if (!enabled && !inDjMode) {
            cancelCrossfadeAndRestoreActive()
        } else {
            startMonitorIfNeeded()
        }
    }

    fun setUserVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        userVolume = clamped
        if (isCrossfading) {
            applyCurrentFadeGains()
        } else {
            activeDeck.volume = clamped
        }
        sessionListeners.forEach { it.onVolumeChanged(clamped) }
    }

    fun onActivePlaybackCommand() {
        startMonitorIfNeeded()
    }

    fun cancelCrossfadeAndRestoreActive() {
        dj?.let {
            it.close()
            dj = null
            activeDeck.playbackParameters = PlaybackParameters.DEFAULT
        }
        resetStandby()
    }

    private fun resetStandby() {
        activeSpectrum.bassTransfer.cut = 0f
        standbySpectrum.bassTransfer.cut = 0f
        val wasFading = isCrossfading
        isCrossfading = false
        preparedNextIndex = C.INDEX_UNSET
        failedNextIndex = C.INDEX_UNSET
        fadeStartElapsedMs = 0L
        activeFadeDurationMs = CrossfadeMath.DEFAULT_CROSSFADE_MS

        runCatching {
            standbyDeck.playWhenReady = false
            standbyDeck.pause()
            standbyDeck.stop()
            standbyDeck.clearMediaItems()
            standbyDeck.volume = userVolume
            standbyDeck.playbackParameters = PlaybackParameters.DEFAULT
        }
        activeDeck.volume = userVolume
        if (wasFading) {
            activeSpectrum.publishToSpectrumBus = true
            standbySpectrum.publishToSpectrumBus = false
        }
    }

    fun invalidateStandbyOnQueueOrModeChange() {
        if (inDjMode || isCrossfading || preparedNextIndex != C.INDEX_UNSET || failedNextIndex != C.INDEX_UNSET) {
            cancelCrossfadeAndRestoreActive()
        }
    }

    private fun startMonitorIfNeeded() {
        if (monitorJob?.isActive == true) return
        monitorJob = serviceScope.launch {
            while (isActive) {
                tickCrossfadeEngine()
                val start = dj?.transition?.startMs
                delay(when {
                    !activeDeck.isPlaying -> 100L
                    isCrossfading -> 20L
                    start != null && start - activeDeck.currentPosition < 350 -> 8L
                    else -> 80L
                })
            }
        }
    }

    private fun tickCrossfadeEngine() {
        if (!crossfadeEnabled && !inDjMode) {
            if (isCrossfading || preparedNextIndex != C.INDEX_UNSET) {
                cancelCrossfadeAndRestoreActive()
            }
            return
        }

        val active = activeDeck
        if (!active.isPlaying || active.playbackState != Player.STATE_READY) {
            return
        }

        val duration = active.duration.takeIf { it > 0 } ?: dj?.let { set ->
            set.outgoing.durationMs.takeIf { it > 0 }
                ?: active.currentMediaItem?.mediaMetadata?.extras?.getLong(DjSession.DURATION_KEY)
        } ?: return
        val position = active.currentPosition
        if (duration <= 0L || position < 0L) return
        dj?.let { return tickDj(it, position, duration) }

        if (isCrossfading) {
            val elapsed = (SystemClock.elapsedRealtime() - fadeStartElapsedMs).coerceAtLeast(0L)
            val progress = (elapsed.toFloat() / activeFadeDurationMs.toFloat()).coerceIn(0f, 1f)
            applyCurrentFadeGains(progress)
            val remaining = (duration - position).coerceAtLeast(0L)
            if (progress >= 1.0f || remaining <= 90L) {
                finishCrossfade()
            }
            return
        }

        val nextIdx = CrossfadeMath.resolveNextWindowIndex(
            timeline = active.currentTimeline,
            currentIndex = active.currentMediaItemIndex,
            repeatMode = active.repeatMode,
            shuffleEnabled = active.shuffleModeEnabled,
        )
        if (nextIdx == C.INDEX_UNSET || nextIdx == failedNextIndex) return

        val remaining = (duration - position).coerceAtLeast(0L)
        val prepareLeadMs = CrossfadeMath.DEFAULT_CROSSFADE_MS + CrossfadeMath.PRE_PREPARE_LEAD_MS
        if (remaining > prepareLeadMs && duration > prepareLeadMs) {
            return
        }

        if (preparedNextIndex != nextIdx) {
            prepareStandby(nextIdx)
            return
        }

        if (standbyDeck.playbackState == Player.STATE_READY) {
            val fadeMs = CrossfadeMath.effectiveCrossfadeDurationMs(
                currentDurationMs = duration,
                nextDurationMs = standbyDeck.duration,
                nominalMs = CrossfadeMath.DEFAULT_CROSSFADE_MS,
            )
            if (fadeMs > 0L && remaining <= fadeMs) {
                startCrossfade(fadeMs, remaining)
            }
        }
    }

    private fun prepareStandby(nextIdx: Int, cueMs: Long = 0L) {
        val active = activeDeck
        val count = active.mediaItemCount
        if (nextIdx !in 0 until count) return

        val items = List(count) { i -> active.getMediaItemAt(i) }
        val shuffleEnabled = active.shuffleModeEnabled
        val repeatMode = active.repeatMode
        val shuffleOrderIndices = if (shuffleEnabled) {
            CrossfadeMath.extractShuffleOrder(active.currentTimeline)
        } else {
            null
        }

        preparedNextIndex = nextIdx
        standbySpectrum.bassTransfer.cut = if (inDjMode) 0.78f else 0f
        standbySpectrum.publishToSpectrumBus = false
        standbyDeck.playWhenReady = false
        standbyDeck.volume = 0f
        // A single deck owns audio focus during the overlap. Two focus requests can pause each other.
        standbyDeck.setAudioAttributes(active.audioAttributes, false)
        standbyDeck.setMediaItems(items, nextIdx, cueMs)
        if (shuffleOrderIndices != null) {
            standbyDeck.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(shuffleOrderIndices, 0L))
        }
        standbyDeck.shuffleModeEnabled = shuffleEnabled
        standbyDeck.repeatMode = repeatMode
        standbyDeck.prepare()
    }

    private fun startCrossfade(nominalFadeMs: Long, remainingMs: Long) {
        val effectiveFade = minOf(nominalFadeMs, remainingMs).coerceAtLeast(350L)
        activeFadeDurationMs = effectiveFade
        fadeStartElapsedMs = SystemClock.elapsedRealtime()
        isCrossfading = true
        standbyDeck.volume = 0f
        standbyDeck.play()
        applyCurrentFadeGains(0f)
    }

    private fun applyCurrentFadeGains(explicitProgress: Float? = null) {
        val progress = explicitProgress ?: dj?.let(::djProgress) ?: run {
            val elapsed = (SystemClock.elapsedRealtime() - fadeStartElapsedMs).coerceAtLeast(0L)
            (elapsed.toFloat() / activeFadeDurationMs.toFloat()).coerceIn(0f, 1f)
        }
        val gains = CrossfadeMath.computeEqualPowerGains(
            progress = progress,
            userVolume = userVolume,
            outgoingPeak = activeSpectrum.peakAmplitude.takeIf { it > 0.01f } ?: 0.85f,
            incomingPeak = standbySpectrum.peakAmplitude.takeIf { it > 0.01f } ?: 0.85f,
        )
        if (inDjMode) {
            val ramp = ((progress - 0.28f) / 0.44f).coerceIn(0f, 1f)
            val transfer = ramp * ramp * (3f - 2f * ramp)
            activeSpectrum.bassTransfer.cut = 0.78f * transfer
            standbySpectrum.bassTransfer.cut = 0.78f * (1f - transfer)
            activeSpectrum.publishToSpectrumBus = progress < 0.5f
            standbySpectrum.publishToSpectrumBus = progress >= 0.5f
        }
        activeDeck.volume = gains.outgoingVolume
        standbyDeck.volume = gains.incomingVolume
    }

    private fun finishCrossfade() {
        if (!isCrossfading) return
        isCrossfading = false
        preparedNextIndex = C.INDEX_UNSET
        failedNextIndex = C.INDEX_UNSET

        val outgoing = activeDeck
        val incoming = standbyDeck
        activeSpectrum.bassTransfer.cut = 0f
        standbySpectrum.bassTransfer.cut = 0f
        val oldPosInfo = Player.PositionInfo(
            null,
            outgoing.currentMediaItemIndex,
            outgoing.currentMediaItem,
            null,
            outgoing.currentPeriodIndex,
            outgoing.currentPosition,
            outgoing.contentPosition,
            outgoing.currentAdGroupIndex,
            outgoing.currentAdIndexInAdGroup,
        )

        incoming.volume = userVolume
        if (!incoming.isPlaying && incoming.playbackState != Player.STATE_ENDED) {
            incoming.play()
        }

        // Swap decks WITHOUT restarting incoming track — it continues seamlessly from its live position
        suppressDeckTransitionCallback = true
        try {
            outgoing.playWhenReady = false
            outgoing.pause()
            outgoing.stop()
            outgoing.clearMediaItems()
            outgoing.volume = userVolume
            outgoing.playbackParameters = PlaybackParameters.DEFAULT

            activeDeck = incoming
            standbyDeck = outgoing
            activeDeck.setAudioAttributes(activeDeck.audioAttributes, true)
            val oldActiveSpec = activeSpectrum
            activeSpectrum = standbySpectrum
            standbySpectrum = oldActiveSpec
            activeSpectrum.publishToSpectrumBus = true
            standbySpectrum.publishToSpectrumBus = false
        } finally {
            suppressDeckTransitionCallback = false
        }

        dj?.begin(activeDeck.currentMediaItemIndex, activeDeck.currentPosition, activeDeck.playbackParameters.speed)
        val newPosInfo = Player.PositionInfo(
            null,
            activeDeck.currentMediaItemIndex,
            activeDeck.currentMediaItem,
            null,
            activeDeck.currentPeriodIndex,
            activeDeck.currentPosition,
            activeDeck.contentPosition,
            activeDeck.currentAdGroupIndex,
            activeDeck.currentAdIndexInAdGroup,
        )

        sessionListeners.forEach { listener ->
            listener.onTimelineChanged(activeDeck.currentTimeline, Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE)
            listener.onPositionDiscontinuity(
                oldPosInfo,
                newPosInfo,
                Player.DISCONTINUITY_REASON_AUTO_TRANSITION,
            )
            listener.onMediaItemTransition(
                activeDeck.currentMediaItem,
                Player.MEDIA_ITEM_TRANSITION_REASON_AUTO,
            )
            listener.onMediaMetadataChanged(activeDeck.mediaMetadata)
            listener.onPlaybackStateChanged(activeDeck.playbackState)
            listener.onIsPlayingChanged(activeDeck.isPlaying)
            listener.onPlaybackParametersChanged(activeDeck.playbackParameters)
            // MediaSession batches individual callbacks until onEvents, even on a synthetic swap.
            listener.onEvents(activeDeck, Player.Events(FlagSet.Builder().addAll(
                Player.EVENT_TIMELINE_CHANGED,
                Player.EVENT_POSITION_DISCONTINUITY,
                Player.EVENT_MEDIA_ITEM_TRANSITION,
                Player.EVENT_MEDIA_METADATA_CHANGED,
                Player.EVENT_PLAYBACK_STATE_CHANGED,
                Player.EVENT_IS_PLAYING_CHANGED,
                Player.EVENT_PLAYBACK_PARAMETERS_CHANGED,
            ).build()))
        }
    }

    fun release() {
        dj?.close()
        dj = null
        monitorJob?.cancel()
        monitorJob = null
        AudioEqualizerController.release()
        SpectrumBus.decayToIdle()
        deckA.removeListener(deckAListener)
        deckB.removeListener(deckBListener)
        deckA.release()
        deckB.release()
        sessionListeners.clear()
    }

    private inner class DeckListener(private val owner: ExoPlayer) : Player.Listener {
        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            AudioEqualizerController.attachToSession(audioSessionId)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (owner !== activeDeck || suppressDeckTransitionCallback) return
            if (inDjMode && isCrossfading) {
                // Progress is measured by the media clock, so a paused mix can resume in place.
                standbyDeck.playWhenReady = isPlaying
            } else if (!isPlaying && isCrossfading) {
                cancelCrossfadeAndRestoreActive()
            }
            if (!isPlaying) {
                SpectrumBus.decayToIdle()
            } else {
                startMonitorIfNeeded()
            }
            sessionListeners.forEach { it.onIsPlayingChanged(isPlaying) }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (owner !== activeDeck || suppressDeckTransitionCallback) return
            sessionListeners.forEach { it.onPlayWhenReadyChanged(playWhenReady, reason) }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (owner === standbyDeck) {
                if (playbackState == Player.STATE_READY && (crossfadeEnabled || inDjMode) && !isCrossfading) {
                    tickCrossfadeEngine()
                }
                return
            }
            if (isCrossfading && playbackState == Player.STATE_ENDED) {
                finishCrossfade()
                return
            }
            if (!suppressDeckTransitionCallback) {
                sessionListeners.forEach { it.onPlaybackStateChanged(playbackState) }
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (owner !== activeDeck || suppressDeckTransitionCallback) return
            if (isCrossfading && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                finishCrossfade()
                return
            }
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && inDjMode) {
                resetStandby()
                dj?.begin(activeDeck.currentMediaItemIndex, activeDeck.currentPosition, activeDeck.playbackParameters.speed)
            } else if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                invalidateStandbyOnQueueOrModeChange()
            }
            sessionListeners.forEach { it.onMediaItemTransition(mediaItem, reason) }
        }

        override fun onMediaMetadataChanged(mediaMetadata: androidx.media3.common.MediaMetadata) {
            if (owner !== activeDeck || suppressDeckTransitionCallback) return
            sessionListeners.forEach { it.onMediaMetadataChanged(mediaMetadata) }
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            if (owner !== activeDeck || suppressDeckTransitionCallback) return
            sessionListeners.forEach { it.onTimelineChanged(timeline, reason) }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            if (owner !== activeDeck || suppressDeckTransitionCallback) return
            sessionListeners.forEach { it.onPositionDiscontinuity(oldPosition, newPosition, reason) }
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            if (owner !== activeDeck || suppressDeckTransitionCallback) return
            sessionListeners.forEach { it.onShuffleModeEnabledChanged(shuffleModeEnabled) }
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            if (owner !== activeDeck || suppressDeckTransitionCallback) return
            sessionListeners.forEach { it.onRepeatModeChanged(repeatMode) }
        }

        override fun onAvailableCommandsChanged(availableCommands: Player.Commands) {
            if (owner !== activeDeck || suppressDeckTransitionCallback) return
            sessionListeners.forEach { it.onAvailableCommandsChanged(availableCommands) }
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
            if (owner !== activeDeck || suppressDeckTransitionCallback) return
            sessionListeners.forEach { it.onPlaybackParametersChanged(playbackParameters) }
        }

        override fun onPlayerError(error: PlaybackException) {
            if (owner === standbyDeck) {
                val failed = preparedNextIndex
                resetStandby()
                failedNextIndex = failed
                dj?.let { set ->
                    set.reject(failed)
                    if (set.next == null) {
                        set.close(failed = true)
                        dj = null
                        activeDeck.playbackParameters = PlaybackParameters.DEFAULT
                    }
                }
                return
            }
            val failedDj = inDjMode
            cancelCrossfadeAndRestoreActive()
            if (failedDj) DjBus.publish(DjState(failed = true))
            sessionListeners.forEach { it.onPlayerError(error) }
        }

        override fun onEvents(player: Player, events: Player.Events) {
            if (owner !== activeDeck || suppressDeckTransitionCallback) return
            sessionListeners.forEach { it.onEvents(player, events) }
        }
    }
}
