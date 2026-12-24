package dev.clavent.chat

import dev.clavent.R
import dev.clavent.ui.ScreenshotTestApplication
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What a failed turn says, and what its button does. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class ProviderErrorMessageTest {
    private val context = RuntimeEnvironment.getApplication()

    private fun failed(text: String) = StreamEvent.Done(null, isError = true, text = text, costUsd = null)

    @Test fun aUsedUpPlanOffersAnotherModelAndABusyOneATry() {
        val (used, change) = providerErrorMessage(context, failed("OpenCode Go usage limit reached"))
        assertEquals(context.getString(R.string.cl_quota), used)
        assertEquals(NoticeAction.CHANGE_MODEL, change)
        val (busy, retry) = providerErrorMessage(context, failed("429 Too Many Requests"))
        assertEquals(context.getString(R.string.provider_error_rate_limit), busy)
        assertEquals(NoticeAction.RETRY_LAST, retry)
    }
}
