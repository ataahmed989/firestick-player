package app.fireplayer.ui

import java.util.concurrent.LinkedBlockingDeque

/**
 * The pictures' work queue ([ImageLoader]): the newest job first (a held D-pad queues many: the cards on screen now go
 * first), except the jobs [last] names (spare time's, decoded ahead of need), which go behind every other job, so they
 * never hold up a picture something shows. The pool's threads take from the head.
 */
internal class NewestFirstQueue(private val last: (Runnable) -> Boolean) : LinkedBlockingDeque<Runnable>() {
    override fun offer(e: Runnable): Boolean = if (last(e)) offerLast(e) else offerFirst(e)
}
