package dev.clavent.ui.settings

import dev.clavent.apivault.ApiStatus
import dev.clavent.apivault.ServiceDefinitions
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * API-keys vault screens (Stitch 51/52) visual lock: the stateless list and definition contents
 * with fake fixture data only (a masked suffix, never a real key; the second service and the
 * pending proposal are test fixtures, not shipped services). Dark theme, recorded once and
 * compared after. Record:
 * ./gradlew :app:testDebugUnitTest -Proborazzi.test.record=true
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = dev.clavent.ui.ScreenshotTestApplication::class,
    qualifiers = "tr-w390dp-h3200dp-xhdpi",
)
class ApiKeysScreenshotTest {
    @Test fun apiKeysList() {
        SettingsShots.shots("settings-api-keys") {
                ApiKeysListContent(
                    state = fixtureListState(),
                    editState = ApiKeyEditState(),
                    editActions = ApiKeyEditActions(onDraftChange = {}, onEdit = {}, onSave = {}, onCancel = {}),
                    listActions =
                        ApiKeysListActions(onDeleteService = {}, onViewPending = {}, onAddService = {}),
                )
        }
    }

    @Test fun apiServiceDefinition() {
        val form = formStateFrom(ServiceDefinitions.parse(FIXTURE_JSON).getOrThrow())
        SettingsShots.shots("settings-api-service") {
                ApiServiceDefinitionContent(
                    uiState = ApiServiceFormUiState(form = form),
                    actions =
                        ApiServiceFormActions(
                            onFormChange = {},
                            onKeyChange = {},
                            onReject = {},
                            onApprove = {},
                        ),
                )
        }
    }

    private fun fixtureListState(): ApiKeysListState =
        ApiKeysListState(
            builtIn =
                listOf(
                    ApiServiceUiState(
                        id = "sample-sport",
                        name = "Örnek Spor",
                        host = "sport.example",
                        isBuiltIn = true,
                        keyPresent = true,
                        keySuffix = "7d16",
                        creditsRemaining = 412,
                        creditsTotal = 500,
                        status = ApiStatus.OK,
                        dailyCount = 3,
                        dailyLimit = 20,
                    ),
                ),
            yours =
                listOf(
                    ApiServiceUiState(
                        id = "acme-weather",
                        name = "Acme Weather",
                        host = "api.acme.example",
                        isBuiltIn = false,
                        keyPresent = false,
                        keySuffix = null,
                        creditsRemaining = null,
                        creditsTotal = null,
                        status = null,
                        dailyCount = 0,
                        dailyLimit = 50,
                    ),
                ),
            pending =
                listOf(
                    ApiPendingUiState(
                        id = "example-exchange",
                        name = "Exchange rates",
                        endpointMethod = "GET",
                        endpointHostPath = "api.example.com/latest",
                        responseFieldCount = 3,
                        dailyRequests = 100,
                    ),
                ),
        )

    private companion object {
        const val FIXTURE_JSON =
            """{"schema":1,"id":"example-exchange","name":"Currency rates",""" +
                """"baseUrl":"https://api.example.com","auth":{"type":"query","name":"api_key"},""" +
                """"endpoints":[{"name":"latest","method":"GET","path":"/latest","query":["base"],""" +
                """"params":{"base":{"type":"string","pattern":"^[A-Z]{3}$"}}},""" +
                """{"name":"history","method":"GET","path":"/history","query":["date"],""" +
                """"params":{"date":{"type":"date"}}}],""" +
                """"response":{"success":"result","credits":"credits_remaining","data":"rates"},""" +
                """"limits":{"dailyRequests":100,"minIntervalMs":1000}}"""
    }
}
