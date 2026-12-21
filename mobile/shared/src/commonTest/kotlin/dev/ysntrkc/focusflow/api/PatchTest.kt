package dev.ysntrkc.focusflow.api

import dev.ysntrkc.focusflow.api.generated.TaskStatus
import dev.ysntrkc.focusflow.api.generated.UpdateTaskRequest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class PatchTest {
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = false
    }

    @Test
    fun should_send_only_the_fields_that_are_set_when_patching() {
        val request = UpdateTaskRequest(status = Patch.Value(TaskStatus.DONE))
        assertEquals("""{"status":"DONE"}""", json.encodeToString(UpdateTaskRequest.serializer(), request))
    }

    @Test
    fun should_send_null_when_a_field_is_cleared() {
        val request = UpdateTaskRequest(dueOn = Patch.Value(null), projectId = Patch.Value("p1"))
        assertEquals("""{"dueOn":null,"projectId":"p1"}""", json.encodeToString(UpdateTaskRequest.serializer(), request))
    }

    @Test
    fun should_read_absent_and_null_fields_apart() {
        val request = json.decodeFromString(UpdateTaskRequest.serializer(), """{"dueOn":null}""")
        assertEquals(Patch.Value(null), request.dueOn)
        assertEquals(Patch.Absent, request.projectId)
    }
}
