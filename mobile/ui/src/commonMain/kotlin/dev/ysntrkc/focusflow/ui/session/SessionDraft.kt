package dev.ysntrkc.focusflow.ui.session

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import dev.ysntrkc.focusflow.api.Patch
import dev.ysntrkc.focusflow.api.generated.SessionResponse
import dev.ysntrkc.focusflow.api.generated.UpdateSessionRequest

/**
 * What the user changed on a session. Null and [Patch.Absent] mean untouched: that field keeps
 * following the server. [base] is the version the changes were made on.
 */
@Stable
internal class SessionDraft(base: Long) {
    var base by mutableStateOf(base)
    var note by mutableStateOf<String?>(null)
    var link by mutableStateOf<String?>(null)
    var rating by mutableStateOf<Patch<Int?>>(Patch.Absent)
    var distractions by mutableStateOf<Int?>(null)

    val touched: Boolean get() = note != null || link != null || rating != Patch.Absent || distractions != null

    fun ratingOf(session: SessionResponse): Int? = when (val chosen = rating) {
        is Patch.Value -> chosen.value
        Patch.Absent -> session.rating
    }

    fun clear() {
        note = null
        link = null
        rating = Patch.Absent
        distractions = null
    }

    /**
     * Only what changed. [prefill] holds values the sheet showed that the session does not have yet;
     * saving stores those too.
     */
    fun request(prefill: Prefill = Prefill()) = UpdateSessionRequest(
        resumeNote = text(note ?: prefill.note),
        returnLink = text(link ?: prefill.link),
        rating = rating,
        distractions = (distractions ?: prefill.distractions)?.let { Patch.Value(it) } ?: Patch.Absent,
    )

    private fun text(value: String?): Patch<String?> = if (value == null) Patch.Absent else Patch.Value(value.trim().ifEmpty { null })

    companion object {
        val Saver = listSaver<SessionDraft, Any?>(
            save = { listOf(it.base, it.note, it.link, it.rating is Patch.Value, (it.rating as? Patch.Value)?.value, it.distractions) },
            restore = { saved ->
                SessionDraft(saved[0] as Long).apply {
                    note = saved[1] as String?
                    link = saved[2] as String?
                    if (saved[3] as Boolean) rating = Patch.Value(saved[4] as Int?)
                    distractions = saved[5] as Int?
                }
            },
        )
    }
}

/** Values offered for fields the session leaves empty. */
internal data class Prefill(val note: String? = null, val link: String? = null, val distractions: Int? = null)

@Composable
internal fun rememberSessionDraft(session: SessionResponse): SessionDraft =
    rememberSaveable(session.id, saver = SessionDraft.Saver) { SessionDraft(session.version) }
