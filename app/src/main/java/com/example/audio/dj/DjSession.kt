package com.example.audio.dj

import androidx.media3.common.MediaItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** In-process service telemetry. Keep the high-frequency blend separate from the app shell. */
data class DjState(
    val active: Boolean = false,
    val currentId: String? = null,
    val incomingId: String? = null,
    val failed: Boolean = false,
)

object DjBus {
    private val _state = MutableStateFlow(DjState())
    private val _blend = MutableStateFlow(0f)
    val state = _state.asStateFlow()
    val blend = _blend.asStateFlow()

    internal fun publish(value: DjState) {
        if (value.incomingId == null) _blend.value = 0f
        _state.value = value
    }

    internal fun blend(fraction: Float) {
        _blend.value = fraction
    }
}

internal data class Candidate(val index: Int, val profile: MixProfile)

/** A service-owned set. This continues to plan when the Activity is off screen. */
internal class DjSession(
    private val items: List<MediaItem>,
    private val scope: CoroutineScope,
    private val analyzer: LocalAudioAnalyzer,
) {
    private val played = mutableSetOf<Int>()
    private val unavailable = mutableSetOf<Int>()
    private val profiles = mutableMapOf<Int, MixProfile>()
    private var analysis: Job? = null
    private var shortlist = emptyList<Int>()
    private var current = -1
    private var best: Candidate? = null
    var entryMs = 0L
        private set
    var skip = false
    var transition: Transition? = null
    var fadePosition = 0L
    var nextCorrectionMs = 0L
    var restoreRate = 1f
    var restorePosition = 0L
    var pending = false
        private set
    val outgoing get() = profiles[current] ?: MixProfile(0)
    val next get() = best ?: shortlist.firstOrNull()?.let { Candidate(it, profiles[it] ?: MixProfile(0)) }

    fun begin(index: Int, position: Long, rate: Float) {
        current = index
        played.add(index)
        entryMs = position
        restorePosition = position
        restoreRate = rate
        skip = false
        plan()
    }

    private fun plan() {
        analysis?.cancel()
        transition = null
        best = null
        DjBus.publish(DjState(active = true, currentId = items[current].mediaId))
        val eligible = items.indices.filter { it != current && it !in unavailable }
        if (eligible.all { it in played }) {
            played.clear()
            played.add(current)
        }
        shortlist = eligible.filterNot { it in played }.shuffled().take(5)
        pending = shortlist.isNotEmpty()
        if (!pending) return
        analysis = scope.launch {
            val from = analyze(current)
            var bestScore = Double.NEGATIVE_INFINITY
            for (idx in shortlist) {
                val candidate = analyze(idx)
                val sameArtist = items[current].mediaMetadata.artist == items[idx].mediaMetadata.artist
                val score = MixPlanner.score(from, candidate, sameArtist)
                if (score > bestScore) {
                    bestScore = score
                    best = Candidate(idx, candidate)
                }
            }
            pending = false
        }
    }

    private suspend fun analyze(index: Int): MixProfile {
        profiles[index]?.let { return it }
        val item = items[index]
        val duration = item.mediaMetadata.extras?.getLong(DURATION_KEY) ?: 0L
        val profile = item.localConfiguration?.uri?.let { analyzer.analyze(it, duration) }
            ?: MixProfile(duration)
        profiles[index] = profile
        return profile
    }

    /** Freeze the selection once we begin pre-buffering, including an early user skip. */
    fun lock() {
        analysis?.cancel()
        pending = false
        best = next
    }

    fun onBlend(index: Int, position: Long) {
        fadePosition = position
        nextCorrectionMs = position + 400
        DjBus.publish(DjState(active = true, currentId = items[current].mediaId, incomingId = items[index].mediaId))
    }

    fun reject(index: Int) {
        unavailable.add(index)
        plan()
    }

    fun close(failed: Boolean = false) {
        analysis?.cancel()
        DjBus.publish(DjState(failed = failed))
    }

    companion object {
        const val DURATION_KEY = "dj_duration"
    }
}
