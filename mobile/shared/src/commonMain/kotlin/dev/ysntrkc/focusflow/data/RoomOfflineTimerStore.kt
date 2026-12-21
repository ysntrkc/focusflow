package dev.ysntrkc.focusflow.data

import dev.ysntrkc.focusflow.api.ApiJson
import dev.ysntrkc.focusflow.data.db.OfflineTimerEntity
import dev.ysntrkc.focusflow.data.db.TimerDao
import dev.ysntrkc.focusflow.timer.OfflineTimerData
import dev.ysntrkc.focusflow.timer.OfflineTimerStore

/** Keeps one user's offline timer in Room, so a killed process loses nothing (§3.13). */
public class RoomOfflineTimerStore(
    private val dao: TimerDao,
    private val userId: String,
) : OfflineTimerStore {
    override suspend fun read(): OfflineTimerData =
        dao.offline(userId)?.let { decode(it.json) } ?: OfflineTimerData()

    override suspend fun write(data: OfflineTimerData) {
        if (data.outbox == null && data.failed.isEmpty()) {
            dao.deleteOffline(userId)
        } else {
            dao.putOffline(OfflineTimerEntity(userId, ApiJson.encodeToString(OfflineTimerData.serializer(), data)))
        }
    }

    internal companion object {
        fun decode(json: String): OfflineTimerData =
            runCatching { ApiJson.decodeFromString(OfflineTimerData.serializer(), json) }.getOrDefault(OfflineTimerData())
    }
}
