package com.r1control.app.domain.model

/**
 * Whether the speaker plays a myTube cast, and where that cast's queue is kept.
 *
 * myTube owns a cast's queue and sends the speaker one song at a time, so the speaker's own queue
 * holds one song. The speaker says which cast it plays (`/api/media/state`'s `cast`, 2026-12-07),
 * and this app reads and edits the queue on the gateway that holds it.
 */
sealed interface CastLink {
    data object None : CastLink

    data class Mytube(val gateway: String, val sessionId: String) : CastLink
}

/** What this app knows of the cast the speaker plays, in one reading. */
sealed interface Cast {
    /** The speaker plays nothing of a cast, or a cast that has ended: its own queue is the one shown. */
    data object None : Cast

    /** The speaker named a cast whose gateway did not answer this reading. */
    data class Unread(val link: CastLink.Mytube) : Cast

    data class Read(val link: CastLink.Mytube, val session: CastSession) : Cast
}

/**
 * A myTube cast as its gateway holds it. [version] is the queue's: an edit sent with an older one
 * is refused, and the queue is read again.
 */
data class CastSession(
    val queue: List<Track>,
    val currentIndex: Int,
    val version: Int,
    val ended: Boolean,
) {
    val currentId: String get() = queue.getOrNull(currentIndex)?.id.orEmpty()
    val hasNext: Boolean get() = !ended && currentIndex < queue.lastIndex
}

/** A queue to send: the song ids in order and where the playing song now sits. */
data class CastQueue(val ids: List<String>, val currentIndex: Int)

/** The queue without the song at [index]. The playing song is not removed here: stop ends it. */
fun CastSession.removing(index: Int): CastQueue? {
    if (index !in queue.indices || index == currentIndex) return null
    val ids = queue.map { it.id }.toMutableList().apply { removeAt(index) }
    return CastQueue(ids, if (index < currentIndex) currentIndex - 1 else currentIndex)
}

/**
 * The queue with the song at [from] moved to [to]; the playing song keeps playing wherever it lands.
 * Its new place is counted, not looked up: a queue may hold the playing song twice.
 */
fun CastSession.moving(from: Int, to: Int): CastQueue? {
    if (from !in queue.indices || to !in queue.indices || from == to) return null
    val ids = queue.map { it.id }.toMutableList()
    ids.add(to, ids.removeAt(from))
    val current = when {
        from == currentIndex -> to
        from < currentIndex && to >= currentIndex -> currentIndex - 1
        from > currentIndex && to <= currentIndex -> currentIndex + 1
        else -> currentIndex
    }
    return CastQueue(ids, current)
}

/** The queue with [id] added at its end. */
fun CastSession.adding(id: String): CastQueue = CastQueue(queue.map { it.id } + id, currentIndex)
