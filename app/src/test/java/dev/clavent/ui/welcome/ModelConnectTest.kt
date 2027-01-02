package dev.clavent.ui.welcome

import dev.clavent.engine.ModelCheckFailure
import dev.clavent.engine.ModelCheckResult
import dev.clavent.engine.RoleTestFailure
import dev.clavent.engine.RoleTestResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class ModelConnectTest {
    private val listed = ModelCheckResult.Fetched(listOf("models/gemini-3.6-flash", "models/gemini-3.8-flash", "models/gemini-3.8-flash-image"))
    private val tried = mutableListOf<String>()

    private fun connect(
        list: ModelCheckResult = listed,
        answer: (String) -> RoleTestResult,
    ) = runBlocking {
        ModelConnect({ _, _ -> list }, pause = {}) { _, model, _ ->
            tried += model
            answer(model)
        }.connect("key")
    }

    @Test fun `the first model that answers is taken, by its bare name`() {
        val found = connect { if (it == "gemini-3.8-flash") RoleTestResult.Failed(RoleTestFailure.QUOTA) else RoleTestResult.Passed(5) } as Connected.Yes
        assertEquals("gemini-3.6-flash", found.model)
        assertEquals(listOf("gemini-3.6-flash", "gemini-3.8-flash"), found.models)
        assertEquals(listOf("gemini-3.8-flash", "gemini-3.6-flash"), tried)
    }

    @Test fun `each failure has its own word`() {
        assertEquals(Connected.No(ConnectSnag.LIMIT), connect { RoleTestResult.Failed(RoleTestFailure.QUOTA) })
        assertEquals(Connected.No(ConnectSnag.NO_MODEL), connect { RoleTestResult.Failed(RoleTestFailure.NO_TOOL_CALL) })
        assertEquals(Connected.No(ConnectSnag.NO_MODEL), connect(ModelCheckResult.Fetched(emptyList())) { error("nothing to try") })
        tried.clear()
        assertEquals(Connected.No(ConnectSnag.NO_NET), connect { RoleTestResult.Failed(RoleTestFailure.NETWORK) })
        assertEquals("no use in asking the others without a network", 1, tried.size)
    }

    @Test fun `a refusal keeps the service's own reason`() {
        val refused = RoleTestResult.Failed(RoleTestFailure.HTTP, 400, "User location is not supported")
        assertEquals(Connected.No(ConnectSnag.REFUSED, "User location is not supported"), connect { refused })
        val spent = RoleTestResult.Failed(RoleTestFailure.QUOTA, 429, "spent")
        assertEquals(Connected.No(ConnectSnag.LIMIT, "spent"), connect { if (it == "gemini-3.8-flash") spent else refused })
        assertEquals("Yap.\n\nGoogle: x", snagNote("Yap.", "Google: x"))
    }

    @Test fun `a crowded model is asked once more`() {
        var asked = 0
        val found = connect { if (asked++ == 0) RoleTestResult.Failed(RoleTestFailure.HTTP, 503, "high demand") else RoleTestResult.Passed(5) }
        assertEquals("gemini-3.8-flash", (found as Connected.Yes).model)
        assertEquals(Connected.No(ConnectSnag.SERVICE, null), connect { RoleTestResult.Failed(RoleTestFailure.TIMEOUT) })
    }

    @Test fun `a refused list says whether the key or the network is at fault`() {
        fun of(
            kind: ModelCheckFailure,
            code: Int? = null,
        ) = ModelConnect.listSnag(ModelCheckResult.Failed(kind, code))
        assertEquals(ConnectSnag.WRONG_KEY, of(ModelCheckFailure.HTTP, 400))
        assertEquals(ConnectSnag.WRONG_KEY, of(ModelCheckFailure.AUTH, 403))
        assertEquals(ConnectSnag.NO_NET, of(ModelCheckFailure.NETWORK))
        assertEquals(ConnectSnag.LIMIT, of(ModelCheckFailure.HTTP, 429))
        assertEquals(ConnectSnag.SERVICE, of(ModelCheckFailure.HTTP, 503))
    }
}
