package dev.clavent.ui.theme

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class IconButtonTargetTest {
    @Test fun `small buttons keep the 48 dp touch target`() {
        assertEquals(48.dp, iconButtonTarget(36.dp))
    }

    @Test fun `a large button is never clipped to 48 dp`() {
        // The chat Stop button is drawn at 48 dp+; its touch area must cover all of it.
        assertEquals(56.dp, iconButtonTarget(56.dp))
    }
}
