package cc.hyoban.moments.core

import kotlin.coroutines.cancellation.CancellationException

/**
 * [runCatching] for work that may suspend: a coroutine's cancellation is thrown on, never taken as
 * a failure, so a stopped search or download doesn't read as one that found nothing or failed.
 */
inline fun <T> runSuspendCatching(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: Throwable) {
    Result.failure(error)
}

/** Throws this on when it is a coroutine's cancellation, for a catch-all that must not swallow one. */
fun Throwable.rethrowIfCancellation() {
    if (this is CancellationException) throw this
}
