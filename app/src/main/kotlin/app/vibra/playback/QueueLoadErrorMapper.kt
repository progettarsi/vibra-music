/*
 * Vibra (2026) — structured error state and message mapping for failed or empty user-initiated queues.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.playback

import androidx.annotation.StringRes
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.innertube.InnerTubeErrorCategory
import moe.rukamori.archivetune.innertube.classifyInnerTubeError

enum class QueueLoadErrorReason {
    OFFLINE,
    RATE_LIMITED,
    FORBIDDEN,
    EMPTY,
    UNKNOWN,
}

data class QueueLoadError(
    val reason: QueueLoadErrorReason,
    @param:StringRes val messageResId: Int,
    val timestampMs: Long = System.currentTimeMillis(),
)

object QueueLoadErrorMapper {
    fun fromThrowable(
        error: Throwable,
        nowMs: Long = System.currentTimeMillis(),
    ): QueueLoadError {
        val classified = error.classifyInnerTubeError()
        val (reason, messageResId) =
            when (classified.category) {
                InnerTubeErrorCategory.OFFLINE ->
                    QueueLoadErrorReason.OFFLINE to R.string.vibra_queue_load_error_offline

                InnerTubeErrorCategory.RATE_LIMITED_429 ->
                    QueueLoadErrorReason.RATE_LIMITED to R.string.vibra_queue_load_error

                InnerTubeErrorCategory.FORBIDDEN_403 ->
                    QueueLoadErrorReason.FORBIDDEN to R.string.vibra_queue_load_error

                InnerTubeErrorCategory.PARSING,
                InnerTubeErrorCategory.HTTP_OTHER,
                InnerTubeErrorCategory.UNKNOWN,
                -> QueueLoadErrorReason.UNKNOWN to R.string.vibra_queue_load_error
            }
        return QueueLoadError(
            reason = reason,
            messageResId = messageResId,
            timestampMs = nowMs,
        )
    }

    fun emptyQueue(nowMs: Long = System.currentTimeMillis()): QueueLoadError =
        QueueLoadError(
            reason = QueueLoadErrorReason.EMPTY,
            messageResId = R.string.vibra_queue_empty_error,
            timestampMs = nowMs,
        )
}
