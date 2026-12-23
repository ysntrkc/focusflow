package dev.ysntrkc.focusflow.app

import dev.ysntrkc.focusflow.api.FocusFlowApi
import dev.ysntrkc.focusflow.api.Patch
import dev.ysntrkc.focusflow.api.generated.TaskStatus
import dev.ysntrkc.focusflow.api.generated.UpdateTaskRequest
import dev.ysntrkc.focusflow.data.Mirror
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Edits to tasks and today's plan. They need the network (owner decision, 2026-12-20) and run one
 * after another in the session's scope: two quick taps then build on each other's result.
 */
public class DayTasks internal constructor(
    private val api: FocusFlowApi,
    private val mirror: Mirror,
    private val scope: CoroutineScope,
    private val today: () -> String,
    private val edit: suspend (onConflict: suspend () -> Unit, block: suspend () -> Unit) -> Boolean,
) {
    private val lock = Mutex()

    public fun setStatus(taskId: String, status: TaskStatus) {
        update(taskId, UpdateTaskRequest(status = Patch.Value(status)))
    }

    /** Keeps a task waiting and asks about it again on [date] (`yyyy-MM-dd`). */
    public fun followUpOn(taskId: String, date: String) {
        update(taskId, UpdateTaskRequest(followUpOn = Patch.Value(date)))
    }

    public fun addToToday(taskIds: List<String>): Unit = replan { planned -> planned + (taskIds - planned.toSet()) }

    public fun removeFromToday(taskId: String): Unit = replan { planned -> planned - taskId }

    public fun move(taskId: String, up: Boolean): Unit = replan { planned ->
        val visible = planned.filter { id -> mirror.task(id).let { it != null && it.status != TaskStatus.WAITING } }
        moveInPlan(planned, visible.toSet(), taskId, up)
    }

    private fun update(taskId: String, request: UpdateTaskRequest) = run(mirror::refreshTasks) {
        val task = mirror.task(taskId) ?: return@run
        mirror.putTask(api.updateTask(task.id, task.version, request))
    }

    /** The api replaces the whole list, so each edit starts from the plan as the server has it now. */
    private fun replan(change: suspend (List<String>) -> List<String>) {
        val date = today()
        run({ mirror.refreshDayPlan(date) }) {
            val plan = api.dayPlan(date)
            val next = change(plan.taskIds)
            mirror.putDayPlan(if (next == plan.taskIds) plan else api.putDayPlan(date, next))
        }
    }

    private fun run(onConflict: suspend () -> Unit, block: suspend () -> Unit) {
        scope.launch { lock.withLock { edit(onConflict, block) } }
    }
}
