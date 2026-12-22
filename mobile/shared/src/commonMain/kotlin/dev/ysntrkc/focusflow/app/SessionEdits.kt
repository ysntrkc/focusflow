package dev.ysntrkc.focusflow.app

import dev.ysntrkc.focusflow.api.FocusFlowApi
import dev.ysntrkc.focusflow.api.generated.ResolveSessionAction
import dev.ysntrkc.focusflow.api.generated.ResolveSessionRequest
import dev.ysntrkc.focusflow.api.generated.SessionResponse
import dev.ysntrkc.focusflow.api.generated.UpdateSessionRequest
import dev.ysntrkc.focusflow.data.Mirror
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/**
 * Edits to stored sessions. They need the network and run in the session's scope, so closing a
 * sheet does not stop one halfway. [save] and [trim] return what went wrong, for the open sheet
 * to show; the others report through [notify].
 */
public class SessionEdits internal constructor(
    private val api: FocusFlowApi,
    private val mirror: Mirror,
    private val scope: CoroutineScope,
    private val attempt: suspend (onConflict: suspend () -> Unit, block: suspend () -> Unit) -> Notice?,
    private val quietly: suspend (suspend () -> Unit) -> Unit,
    private val notify: (Notice) -> Unit,
) {
    /** [version] is the one the user's edit started from. The server copies notes to the last task. */
    public suspend fun save(id: String, version: Long, request: UpdateSessionRequest): Notice? = run {
        mirror.putSession(api.updateSession(id, version, request))
        quietly(mirror::refreshTasks)
    }

    /** Ends the session at `attendedUntil`; the server deletes one with less than a minute left. */
    public suspend fun trim(session: SessionResponse): Notice? = run {
        api.trimSession(session.id, session.version)
        refresh()
    }

    /** Counts an overlapping session in the totals. */
    public fun keep(session: SessionResponse): Unit = report {
        api.resolveSession(session.id, session.version, ResolveSessionRequest(ResolveSessionAction.KEEP))
        refresh()
    }

    /** Deletes a session; one that still overlaps is discarded, which settles the overlap too. */
    public fun delete(session: SessionResponse): Unit = report {
        if (session.overlaps) {
            api.resolveSession(session.id, session.version, ResolveSessionRequest(ResolveSessionAction.DISCARD))
        } else {
            api.deleteSession(session.id, session.version)
        }
        mirror.removeSession(session.id)
        refresh()
    }

    /** The edit is already stored, so a failure here is left to the next sync. */
    private suspend fun refresh() {
        quietly {
            mirror.refreshSessions()
            mirror.refreshTasks()
        }
    }

    private suspend fun run(block: suspend () -> Unit): Notice? = scope.async { attempt(mirror::refreshSessions, block) }.await()

    private fun report(block: suspend () -> Unit) {
        scope.launch { attempt(mirror::refreshSessions, block)?.let(notify) }
    }
}
