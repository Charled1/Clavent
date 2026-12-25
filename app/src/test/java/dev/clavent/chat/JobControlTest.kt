package dev.clavent.chat

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** E13: the job card's engine calls (android/job/list|output|kill) and the reopened chat's cards. */
class JobControlTest {
    private fun j(s: String) = Json.parseToJsonElement(s)

    private var n = 0

    private fun key() = "k${n++}"

    @Test
    fun `the job list reply becomes job infos`() {
        val list =
            JobRpc.list(
                j(
                    """{"jobs":[{"id":"j1","owner":"s","kind":"bash","label":"npm test","status":"running","startedAt":5,"output":{"total":0,"earliest":0}},{"id":"j2","kind":"bash","label":"x","status":"completed","startedAt":1,"finishedAt":9,"detail":"exit 0"}]}""",
                ),
            )
        assertEquals(listOf(JobInfo("j1", "bash", "npm test", 5, "running", null, null), JobInfo("j2", "bash", "x", 1, "completed", 9, "exit 0")), list)
        assertEquals(emptyList<JobInfo>(), JobRpc.list(null))
    }

    @Test
    fun `the output reply keeps text and truncation`() {
        assertEquals(JobRpc.Output("tail", true), JobRpc.output(j("""{"text":"tail","truncated":true,"status":"running"}""")))
        assertEquals(JobRpc.Output("", false), JobRpc.output(null))
    }

    @Test
    fun `a reopened chat learns which jobs still run`() {
        val unknownAlive = JobInfo("j1", "bash", "a", 1, JobInfo.UNKNOWN, null, null)
        val unknownGone = JobInfo("j2", "bash", "b", 2, JobInfo.UNKNOWN, null, null)
        val done = JobInfo("j3", "bash", "c", 3, "completed", 4, null)
        val items = listOf(ChatItem.Job("a", unknownAlive), ChatItem.Job("b", unknownGone), ChatItem.Job("c", done))
        val out = reconcileJobs(items, listOf(unknownAlive.copy(status = "running"), JobInfo("j4", "bash", "d", 5, "running", null, null)), ::key)
        val byId = out.filterIsInstance<ChatItem.Job>().associate { it.info.id to it.info.status }
        assertEquals(mapOf("j1" to "running", "j2" to JobInfo.UNKNOWN, "j3" to "completed", "j4" to "running"), byId)
    }

    @Test
    fun `a failed stop of a job the engine no longer has clears the running badge`() {
        val stale = JobInfo("j1", "bash", "a", 1, JobInfo.RUNNING, null, null)
        val other = JobInfo("j2", "bash", "b", 2, JobInfo.RUNNING, null, null)
        val items = listOf(ChatItem.Job("a", stale), ChatItem.Job("b", other))
        // The engine answered its list: j1 is gone, j2 still runs.
        val listed = jobStopFailed(items, "j1", listOf(other), ::key)
        assertEquals(listOf(other), runningJobs(listed))
        // The engine could not even list: only the job the user tried to stop leaves the badge.
        val unreachable = jobStopFailed(items, "j1", null, ::key)
        assertEquals(listOf(other), runningJobs(unreachable))
        assertEquals(JobInfo.UNKNOWN, unreachable.filterIsInstance<ChatItem.Job>().first { it.info.id == "j1" }.info.status)
    }

    @Test
    fun `job card lines exist in both languages`() {
        listOf("values", "values-tr").forEach { d ->
            val all = File("src/main/res/$d").listFiles()!!.filter { it.name.startsWith("strings") }.joinToString { it.readText() }
            listOf("job_stop", "job_output", "job_output_truncated", "job_output_empty", "job_badge", "job_list_title").forEach {
                assertTrue("$d $it", all.contains("name=\"$it\""))
            }
        }
    }
}
