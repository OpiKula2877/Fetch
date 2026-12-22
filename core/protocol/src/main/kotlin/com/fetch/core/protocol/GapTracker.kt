package com.fetch.core.protocol

/**
 * Tracks which sequence numbers arrived from one sender in one conversation.
 * Everything up to [contiguous] has arrived; [ahead] holds numbers past a gap.
 * State is a plain value so it can be persisted as a row.
 */
data class GapState(val contiguous: Long = 0, val ahead: Set<Long> = emptySet())

object GapTracker {
    /** Records [seq] (1-based). Returns the new state and whether it was new. */
    fun record(state: GapState, seq: Long): Pair<GapState, Boolean> {
        if (seq <= state.contiguous || seq in state.ahead) return state to false
        var contiguous = state.contiguous
        val ahead = state.ahead.toMutableSet()
        if (seq == contiguous + 1) {
            contiguous = seq
            while (ahead.remove(contiguous + 1)) contiguous++
        } else {
            ahead += seq
        }
        return GapState(contiguous, ahead) to true
    }

    /** Missing ranges (inclusive) between [GapState.contiguous] and the highest seq seen. */
    fun missing(state: GapState): List<LongRange> {
        if (state.ahead.isEmpty()) return emptyList()
        val out = mutableListOf<LongRange>()
        var expected = state.contiguous + 1
        for (s in state.ahead.sorted()) {
            if (s > expected) out += expected..(s - 1)
            expected = s + 1
        }
        return out
    }

    fun encode(state: GapState): String =
        state.contiguous.toString() + (if (state.ahead.isEmpty()) "" else ":" + state.ahead.sorted().joinToString(","))

    fun decode(text: String?): GapState {
        if (text.isNullOrBlank()) return GapState()
        val parts = text.split(':')
        return GapState(parts[0].toLong(), parts.getOrNull(1)?.split(',')?.filter { it.isNotBlank() }?.map { it.toLong() }?.toSet() ?: emptySet())
    }
}
