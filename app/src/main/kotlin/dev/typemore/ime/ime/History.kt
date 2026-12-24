package dev.typemore.ime.ime

/** One change to the text before the cursor: [removed] made way for [added]. */
class Edit(val removed: String, val added: String, /** Where the cursor was afterwards, -1 when unknown. */ val at: Int, /** What stood in front of a change that left no text behind to recognise it by. */ val ctx: String?)

/**
 * What this keyboard changed in one field, for apps that cannot undo. Costs nothing but memory while typing: the editor
 * is only asked, and every change checked against what is really there, once somebody wants to go back.
 */
class History {
    private val back = ArrayDeque<Edit>(); private val forth = ArrayDeque<Edit>()
    private var chars = 0; private var joint = false; private var joined = false
    val last get() = back.lastOrNull()

    /** Changes made in here are undone together. */
    fun open() { joint = true; joined = false }
    fun close() { joint = false }
    fun clear() { back.clear(); forth.clear(); chars = 0; joined = false }

    fun add(e: Edit) {
        forth.clear(); if (e.removed == e.added) return
        val p = back.lastOrNull(); val near = p != null && p.at >= 0 && e.at >= 0 && e.at - e.added.length + e.removed.length == p.at
        // Whatever was deleted in one go comes back in one.
        val same = p != null && if (joint) joined && (near || p.at < 0 || e.at < 0) else near && p.added.isEmpty() && e.added.isEmpty()
        joined = joint
        if (same) { drop(); join(p!!, e)?.let(::push) } else push(e)
        while (back.size > MOST || chars > CHARS && back.isNotEmpty()) chars -= back.removeFirst().size
    }
    private fun join(p: Edit, e: Edit): Edit? {
        val n = p.added.length - e.removed.length; val r = if (n >= 0) p.removed else e.removed.dropLast(p.added.length) + p.removed; val a = if (n >= 0) p.added.dropLast(e.removed.length) + e.added else e.added
        return if (r == a) null else Edit(r, a, e.at, e.ctx ?: p.ctx.takeIf { n == 0 })
    }
    private val Edit.size get() = removed.length + added.length
    private fun push(e: Edit) { back.addLast(e); chars += e.size }
    private fun drop() { back.removeLastOrNull()?.let { chars -= it.size } }

    /** The change to take back next, or with [again] the one to make once more. */
    fun peek(again: Boolean) = if (again) forth.lastOrNull() else back.lastOrNull()
    /** [peek] was carried out, and [e] would reverse that. */
    fun turned(again: Boolean, e: Edit) { if (again) { forth.removeLastOrNull(); push(e) } else { drop(); forth.addLast(e) }; joined = false }

    companion object { const val CTX = 8; private const val MOST = 200; private const val CHARS = 100_000 }
}
