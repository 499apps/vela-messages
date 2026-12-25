package org.velamessages.app.platform.background

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.velamessages.app.data.PendingUndoMessage
import org.velamessages.app.data.VelaRepository

/**
 * Manages cancelable 3–10 second Undo-Send countdowns per outgoing message.
 */
class UndoSendController(
    private val repository: VelaRepository,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
) {
    val pending: StateFlow<Map<String, PendingUndoMessage>> = repository.pendingUndo
    private val jobs = mutableMapOf<String, Job>()

    fun schedule(
        messageId: String,
        conversationId: String,
        delaySeconds: Int,
        onCommitSend: () -> Unit
    ) {
        val total = delaySeconds.coerceIn(0, 10)
        if (total == 0) {
            onCommitSend()
            return
        }

        jobs[messageId]?.cancel()
        val job = scope.launch {
            for (remaining in total downTo 1) {
                repository.setPendingUndo(
                    PendingUndoMessage(
                        messageId = messageId,
                        conversationId = conversationId,
                        remainingSeconds = remaining,
                        totalSeconds = total
                    )
                )
                delay(1000L)
            }
            repository.clearPendingUndo(messageId)
            jobs.remove(messageId)
            onCommitSend()
        }
        jobs[messageId] = job
    }

    fun cancel(messageId: String) {
        jobs.remove(messageId)?.cancel()
        repository.cancelPendingMessage(messageId)
    }
}
