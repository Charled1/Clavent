package dev.clavent.automation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** G1/D2: batch runs carry their inputs in the queue snapshot, not in the task store. */
class TaskRunnerGateTest {
    private fun request(
        id: String,
        batchId: String? = null,
        templateSnapshot: TaskTemplate? = null,
    ) = TaskRunRequest(
        id = id,
        name = "n",
        prompt = "p",
        model = "m",
        batchId = batchId,
        templateSnapshot = templateSnapshot,
    )

    @Test fun `batch requests may run without a task store entry`() {
        assertTrue(mayRunFromSnapshot(request(id = "batch:b1:0", batchId = "b1")))
    }

    @Test fun `template requests may run without a task store entry`() {
        val template = TaskTemplate(id = "t1", name = "Chain", steps = listOf(TaskStep("step", "do it")))
        assertTrue(mayRunFromSnapshot(request(id = "template:t1", templateSnapshot = template)))
    }

    @Test fun `plain task requests still need their task to exist`() {
        assertFalse(mayRunFromSnapshot(request(id = "task-1")))
    }

    @Test fun `a successful condition-unmet run stays silent`() {
        assertTrue(conditionUnmetDeliverySuppressed(ok = true, text = "koşul sağlanmadı"))
        assertFalse(conditionUnmetDeliverySuppressed(ok = true, text = "Fiyat düştü"))
        assertFalse(conditionUnmetDeliverySuppressed(ok = false, text = "koşul sağlanmadı"))
    }
}
