package dev.clavent.assistant

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** ADR-0053: Clavent can be chosen as the phone's digital assistant. */
class AssistantManifestTest {
    private val manifest = File("src/main/AndroidManifest.xml").readText()
    private val xml = File("src/main/res/xml/clavent_assistant.xml")

    @Test fun `the voice interaction service is declared for the system to bind`() {
        val service = manifest.substringAfter("android:name=\".assistant.ClaventAssistService\"").substringBefore("</service>")
        assertTrue(service.contains("android:permission=\"android.permission.BIND_VOICE_INTERACTION\""))
        assertTrue(service.contains("android.service.voice.VoiceInteractionService"))
        assertTrue(service.contains("android:name=\"android.voice_interaction\""))
        assertTrue(service.contains("@xml/clavent_assistant"))
        assertTrue(manifest.contains("android:name=\".assistant.ClaventAssistSessionService\""))
        assertTrue(File("../voice/src/main/AndroidManifest.xml").readText().contains("ClaventRecognitionService"))
    }

    /** F6 (ADR-0065): the recognizer stays exported for the system to bind, but only with the system permission. */
    @Test fun `the recognition service is guarded by the recognition permission`() {
        val voice = File("../voice/src/main/AndroidManifest.xml").readText()
        val service = voice.substringAfter("ClaventRecognitionService").substringBefore("</service>")
        assertTrue(service, service.contains("android:exported=\"true\""))
        assertTrue(
            service,
            service.contains("android:permission=\"android.permission.BIND_RECOGNITION_SERVICE\""),
        )
        assertTrue(service, service.contains("android.speech.RecognitionService"))
    }

    @Test fun `the assistant supports assist and the lock screen`() {
        val x = xml.readText()
        assertTrue(x.contains("android:sessionService=\"dev.clavent.assistant.ClaventAssistSessionService\""))
        assertTrue(x.contains("android:recognitionService=\"dev.clavent.assistant.ClaventRecognitionService\""))
        assertTrue(x.contains("android:supportsAssist=\"true\""))
        assertTrue(x.contains("android:supportsLaunchVoiceAssistFromKeyguard=\"true\""))
    }

    @Test fun `the settings row speaks both languages`() {
        val en = File("src/main/res/values/strings_settings.xml").readText()
        val tr = File("src/main/res/values-tr/strings_settings.xml").readText()
        listOf(
            "assistant_role_title",
            "assistant_role_row",
            "assistant_role_current",
            "assistant_role_none",
            "assistant_role_make",
            "assistant_role_done",
            "assistant_role_hyperos",
            "assistant_role_open_there",
        ).forEach { k ->
            assertTrue("en $k", en.contains("name=\"$k\""))
            assertTrue("tr $k", tr.contains("name=\"$k\""))
        }
        assertTrue(File("src/main/java/dev/clavent/ui/settings/ConversationPage.kt").readText().contains("AssistRole."))
    }
}
