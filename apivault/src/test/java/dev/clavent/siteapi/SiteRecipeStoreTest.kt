package dev.clavent.siteapi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SiteRecipeStoreTest {
    @get:Rule val folder = TemporaryFolder()

    private fun file(): File = File(folder.root, "siteapi/recipes.json")

    private fun recipe(id: String = "lig_fikstur") =
        SiteRecipe(
            id = id,
            name = "Lig fikstürü",
            pageUrl = "https://example-sports.test/fikstur",
            request = RecipeRequest("api.example-sports.test", "/v1/fixtures", mapOf("league" to "{league}")),
            params = listOf(RecipeParam("league", ParamType.ENUM, values = listOf("tr1", "tr2"))),
            rowsPath = "data.matches",
            fields = listOf(RecipeField("home", "home.name", FieldType.TEXT, FieldCheck(CheckKind.NON_BLANK))),
        )

    @Test fun `a saved recipe is read back by a new store on the same file`() {
        SiteRecipeStore(file()).put(recipe())
        val reopened = SiteRecipeStore(file())
        assertEquals(recipe(), reopened.get("lig_fikstur"))
        assertEquals(listOf(recipe()), reopened.all())
    }

    @Test fun `putting the same id replaces the recipe`() {
        val store = SiteRecipeStore(file())
        store.put(recipe())
        store.put(recipe().copy(name = "Yeni ad"))
        assertEquals(1, store.all().size)
        assertEquals("Yeni ad", store.get("lig_fikstur")?.name)
    }

    @Test fun `a missing file is an empty store and nothing is written by reading`() {
        val store = SiteRecipeStore(file())
        assertTrue(store.all().isEmpty())
        assertNull(store.get("lig_fikstur"))
        assertFalse(file().exists())
    }

    @Test fun `a damaged file is copied aside and the store starts empty`() {
        file().parentFile.mkdirs()
        file().writeText("{ this is not json")
        val store = SiteRecipeStore(file())
        assertTrue(store.all().isEmpty())
        val backup = File(file().parentFile, "recipes.json.bak")
        assertTrue(backup.isFile)
        assertEquals("{ this is not json", backup.readText())
    }

    @Test fun `calls are counted per recipe and per day`() {
        val store = SiteRecipeStore(file())
        store.put(recipe())
        store.countCall("lig_fikstur", 100L)
        store.countCall("lig_fikstur", 100L)
        assertEquals(2, store.usedOn("lig_fikstur", 100L))
        assertEquals(0, store.usedOn("lig_fikstur", 101L))
        assertEquals(0, store.usedOn("other", 100L))

        store.countCall("lig_fikstur", 101L)
        assertEquals(0, store.usedOn("lig_fikstur", 100L))
        assertEquals(1, store.usedOn("lig_fikstur", 101L))
    }

    @Test fun `removing a recipe also forgets its calls`() {
        val store = SiteRecipeStore(file())
        store.put(recipe())
        store.countCall("lig_fikstur", 100L)
        assertTrue(store.remove("lig_fikstur"))
        assertNull(store.get("lig_fikstur"))
        assertEquals(0, store.usedOn("lig_fikstur", 100L))
        assertFalse(store.remove("lig_fikstur"))
    }
}
