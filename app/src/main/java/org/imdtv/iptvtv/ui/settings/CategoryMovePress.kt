package org.imdtv.iptvtv.ui.settings

/** A short arrow press moves one place; a hold jumps exactly once, regardless of key repeats. */
internal class CategoryMovePress {
    data class Move(val direction: Int, val jump: Boolean)
    private var direction: Int? = null
    private var jumped = false

    fun start(direction: Int) {
        this.direction = direction
        jumped = false
    }

    fun hold(direction: Int): Move? {
        if (this.direction != direction || jumped) return null
        jumped = true
        return Move(direction, jump = true)
    }

    fun release(direction: Int, elapsedMs: Long, canceled: Boolean = false): Move? {
        if (this.direction != direction) return null
        val move = if (jumped || canceled) null else Move(direction, jump = elapsedMs >= HOLD_MS)
        reset()
        return move
    }

    fun reset() {
        direction = null
        jumped = false
    }

    companion object { const val HOLD_MS = 500L }
}
