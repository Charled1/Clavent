package dev.clavent.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The model page's host: every pick, fetch, test, key and delete path stays wired, and every choice opens the one
 * shared picker.
 */
class ModelServicesStitchTest {
    private val services = File("src/main/java/dev/clavent/ui/DshModelServices.kt").readText()
    private val page = File("src/main/java/dev/clavent/ui/ModelPage.kt").readText()
    private val picker =
        File("src/main/java/dev/clavent/ui/ModelPicker53.kt").readText() +
            File("src/main/java/dev/clavent/ui/ModelPickerSheet53.kt").readText()
    private val detail = File("src/main/java/dev/clavent/ui/ProviderPage.kt").readText()

    @Test fun `applying a main pick still sets provider and model and restarts`() {
        assertTrue(services.contains("writeWith(candidate)"))
        assertTrue(services.contains("app.settings.setDshProvider(route.provider)"))
        assertTrue(services.contains("app.settings.setDshModel(route.model)"))
        assertTrue(services.contains("app.settings.setDshEffort(it)"))
        assertTrue(services.contains("restartEngine()"))
        assertTrue(services.contains("app.settings.setDshProvider(DshRoute.DEFAULT.provider)"))
        assertTrue(services.contains("app.settings.setDshModel(DshRoute.DEFAULT.model)"))
    }

    @Test fun `every picker target writes its own setting`() {
        assertTrue(services.contains("app.settings.setLightRoute(candidate)"))
        assertTrue(services.contains("app.settings.setVisionRoute(candidate)"))
        assertTrue(services.contains("backupAfterPick(primary, shownBackups, target.slot, candidate)"))
        assertTrue(services.contains("app.settings.setBackupRoutes(next)"))
        assertTrue(services.contains("app.settings.setCapabilityPick(capability, pick)"))
        assertTrue(services.contains("app.settings.setCapabilityPick(capability, null)"))
        assertTrue(services.contains("app.settings.setLightRoute(null)"))
        assertTrue(services.contains("app.settings.setVisionRoute(null)"))
    }

    @Test fun `fetch, test, key and delete paths stay wired`() {
        val all = services + page + detail
        assertTrue(services.contains("checkProvider(it, fetchModels = true)"))
        assertTrue(services.contains("checkProvider(it, fetchModels = false)"))
        assertTrue(services.contains("app.dshProviders.setKey(spec.id, clean)"))
        assertTrue(services.contains("keyToSave(typed.orEmpty())"))
        assertTrue(services.contains("app.dshProviders.delete(deleted.id)"))
        assertTrue(services.contains("app.dshProviders.saveModels(spec.id, result.models, result.visionByModel)"))
        assertTrue(all.contains("R.string.dsh_add_key"))
        assertTrue(all.contains("R.string.model_test"))
        assertTrue(all.contains("R.string.dsh_delete_provider"))
        assertTrue(services.contains("ProviderBudgetEditor(detailId)"))
        assertTrue(services.contains("app.dshProviders.budget(detailId)"))
        assertTrue(services.contains("usage.dayProvider"))
    }

    @Test fun `account, backup extras and add-provider stay on the page`() {
        assertTrue(services.contains("DeepSeekAccount(app, resumed)"))
        assertTrue(services.contains("OfflineNanoSwitchRow(app)"))
        assertTrue(services.contains("ProviderAddPage("))
        assertTrue(services.contains("ProviderKeyDialog("))
        assertTrue(page.contains("R.string.model_add"))
        assertTrue(services.contains("recentFailoversUi(app, primary, shownBackups)"))
        assertTrue(services.contains("dailyBudgetRow("))
    }

    @Test fun `the page has no chip cloud and the old section composables are gone`() {
        assertFalse(page.contains("FilterChip"))
        assertFalse(page.contains("FlowRow"))
        assertFalse(services.contains("ModelRoleCards(app)"))
        assertFalse(services.contains("BackupModelsSection(app)"))
        assertFalse(services.contains("CapabilityCards(app)"))
        assertFalse(services.contains("ModelEffortPicker"))
        assertTrue(picker.contains("ModalBottomSheet("))
        assertTrue(detail.contains("R.string.provider_detail_refresh_models"))
    }

    @Test fun `catalog pages carry the mockup subtitles`() {
        val catalog = File("src/main/java/dev/clavent/ui/settings/SettingsCatalog.kt").readText()
        assertFalse("the model page opens with its sentence", catalog.contains("model_services_subtitle"))
        assertTrue(catalog.contains("R.string.backup_subtitle"))
    }
}
