package dev.ysntrkc.focusflow.data

import dev.ysntrkc.focusflow.api.ApiException
import dev.ysntrkc.focusflow.api.FocusFlowApi
import dev.ysntrkc.focusflow.api.NetworkException
import dev.ysntrkc.focusflow.api.generated.CreateTaskRequest
import dev.ysntrkc.focusflow.api.generated.TaskStatus
import dev.ysntrkc.focusflow.data.db.CaptureDao
import dev.ysntrkc.focusflow.data.db.CaptureEntity
import dev.ysntrkc.focusflow.util.UuidV7
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

public data class CaptureFlushResult(val flushed: Int, val remaining: Int)

/**
 * Quick capture that works offline (§3.13), as web/src/capture/captureQueue.ts: a capture is
 * stored first, then created with `POST /tasks` under its client UUIDv7; 409 means the server
 * already has it. A failure keeps that capture and the ones after it, in order, for later.
 */
public class CaptureQueue(
    private val userId: String,
    private val dao: CaptureDao,
    private val api: FocusFlowApi,
    private val wallClockMs: () -> Long,
    private val ids: UuidV7 = UuidV7(),
) {
    private val flushLock = Mutex()

    public val pendingCount: Flow<Int> = dao.observe(userId).map { it.size }

    /** Stores a capture for the Inbox and returns its task id; call [flush] to send it. */
    public suspend fun enqueue(title: String): String {
        val trimmed = title.trim()
        require(trimmed.isNotEmpty()) { "A capture needs a title" }
        // The api would refuse a longer title on every flush and hold back the captures after it.
        require(trimmed.length <= MAX_TITLE_LENGTH) { "A capture title has at most $MAX_TITLE_LENGTH characters" }
        val id = ids.next()
        dao.insert(CaptureEntity(userId, id, trimmed, wallClockMs()))
        return id
    }

    public suspend fun isPending(id: String): Boolean = dao.pending(userId).any { it.id == id }

    public suspend fun flush(): CaptureFlushResult = flushLock.withLock {
        val pending = dao.pending(userId)
        var flushed = 0
        for (capture in pending) {
            try {
                api.createTask(CreateTaskRequest(id = capture.id, title = capture.title, status = TaskStatus.INBOX))
            } catch (e: ApiException) {
                if (e.status != 409) break
            } catch (e: NetworkException) {
                break
            }
            dao.delete(userId, capture.id)
            flushed += 1
        }
        CaptureFlushResult(flushed, pending.size - flushed)
    }

    public companion object {
        /** `CreateTaskRequest.title` limit on the api. */
        public const val MAX_TITLE_LENGTH: Int = 200
    }
}
