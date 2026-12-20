package app.cuisson.data

import app.cuisson.data.db.CuissonDatabase
import app.cuisson.domain.Cookbook
import app.cuisson.domain.RecipeId
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class SyncChapter(val id: String, val cookbookId: String, val name: String, val position: Long)

@Serializable
internal data class SyncList(
    val id: String,
    val name: String,
    val createdAt: Long,
    val lastUsedAt: Long,
    val archivedAt: Long? = null,
)

/**
 * The library as separate records, each under a key, and back.
 *
 * Everything the user made is here once. Ticks are not: they belong to whoever is standing in
 * the shop. Nor is Unfiled, which every device has already.
 *
 * Defaults are left out of what is written. A field added later, with a default, then changes no
 * record that does not use it, and an update of the app does not look like an edit to all of them.
 */
internal class SyncRecords(
    private val database: CuissonDatabase,
    private val recipes: RecipeRepository,
) {
    private val recipeQueries = database.recipeQueries
    private val shoppingQueries = database.shoppingQueries
    private val syncQueries = database.syncQueries

    /** Every record. [picture] turns a stored path into the hash of what is in it. */
    fun all(picture: (String) -> String?): Map<String, String> = buildMap {
        fun <T> add(key: String, serializer: KSerializer<T>, value: T) = put(key, JSON.encodeToString(serializer, value))

        val waiting = syncQueries.syncWaiting().executeAsList().associate { (it.recipe_id to it.kind) to it.hash }
        recipes.all().forEach { recipe ->
            val id = recipe.id.value
            add(
                "$RECIPE/$id", ExportRecipe.serializer(),
                recipe.toExport(
                    image = recipe.imagePath?.let(picture) ?: waiting[id to PUBLISHERS],
                    userImage = recipe.userImagePath?.let(picture) ?: waiting[id to OWN],
                ),
            )
        }
        recipeQueries.selectAllCookEntries().executeAsList().forEach {
            add(
                "$COOK/${it.recipe_id}/${it.id}", ExportCookEntry.serializer(),
                ExportCookEntry(it.id, it.recipe_id, it.cooked_at, it.rating, it.note),
            )
        }
        recipeQueries.selectAllChanges().executeAsList().forEach { row ->
            runCatching { JSON.decodeFromString(ExportRecipe.serializer(), row.snapshot) }.getOrNull()?.let {
                add(
                    "$CHANGE/${row.recipe_id}/${row.id}", ExportChange.serializer(),
                    ExportChange(row.id, row.recipe_id, row.changed_at, it),
                )
            }
        }
        recipeQueries.selectCookbooks().executeAsList().filter { it.id != Cookbook.UNFILED }.forEach {
            add("$COOKBOOK/${it.id}", ExportCookbook.serializer(), ExportCookbook(it.id, it.name, it.position, it.created_at, emptyList()))
        }
        recipeQueries.selectAllChapters().executeAsList().filter { it.cookbook_id != Cookbook.UNFILED }.forEach {
            add("$CHAPTER/${it.id}", SyncChapter.serializer(), SyncChapter(it.id, it.cookbook_id, it.name, it.position))
        }
        shoppingQueries.selectLists().executeAsList().forEach {
            add("$LIST/${it.id}", SyncList.serializer(), SyncList(it.id, it.name, it.created_at, it.last_used_at, it.archived_at))
        }
        shoppingQueries.selectAllListRecipes().executeAsList().forEach {
            add("$ON_LIST/${it.list_id}/${it.recipe_id}", ExportListRecipe.serializer(), ExportListRecipe(it.recipe_id, it.servings, it.added_at))
        }
        shoppingQueries.selectAllOwnItems().executeAsList().forEach {
            add("$OWN_LINE/${it.list_id}/${it.id}", ExportOwnLine.serializer(), ExportOwnLine(it.id, it.text, it.added_at))
        }
        shoppingQueries.selectAllOverrides().executeAsList().forEach {
            add("$AMOUNT/${it.list_id}/${it.item_key}", ExportTypedAmount.serializer(), ExportTypedAmount(it.item_key, it.amount, it.basis))
        }
        shoppingQueries.selectAliases().executeAsList().forEach {
            add("$CORRECTION/${it.alias_key}", ExportCorrection.serializer(), ExportCorrection(it.alias_key, it.canonical_id, it.created_at))
        }
        shoppingQueries.selectAisles().executeAsList().forEach {
            add("$AISLE/${it.canonical_id}", ExportAisle.serializer(), ExportAisle(it.canonical_id, it.aisle))
        }
    }

    /** Puts one record into the library over whatever was there. Runs inside a transaction. */
    fun take(key: String, json: String, picture: (recipeId: String, kind: String, hash: String) -> String?) {
        val list = key.split('/').getOrNull(1).orEmpty()
        when (key.substringBefore('/')) {
            RECIPE -> {
                val entry = JSON.decodeFromString(ExportRecipe.serializer(), json)
                fun pathOf(kind: String, hash: String?): String? {
                    syncQueries.dropSyncWaiting(entry.id, kind)
                    if (hash == null) return null
                    return picture(entry.id, kind, hash)
                        ?: null.also { syncQueries.putSyncWaiting(entry.id, kind, hash) }
                }
                val recipe = entry.toRecipe(
                    imagePath = pathOf(PUBLISHERS, entry.image),
                    chapterId = entry.chapterId,
                    userImagePath = pathOf(OWN, entry.userImage),
                )
                // Not through replace(), which would write on the Timeline here what is already
                // on its way from the device that made the change.
                recipeQueries.deleteIngredientsOf(entry.id)
                recipeQueries.deleteStepsOf(entry.id)
                recipeQueries.deleteNotesOf(entry.id)
                recipes.save(recipe)
                shoppingQueries.clearTicksForRecipe(entry.id)
            }
            COOK -> JSON.decodeFromString(ExportCookEntry.serializer(), json).let {
                syncQueries.takeCookEntry(it.id, it.recipeId, it.cookedAt, it.rating, it.note)
            }
            CHANGE -> JSON.decodeFromString(ExportChange.serializer(), json).let {
                syncQueries.takeChange(it.id, it.recipeId, it.changedAt, JSON.encodeToString(ExportRecipe.serializer(), it.before))
            }
            COOKBOOK -> JSON.decodeFromString(ExportCookbook.serializer(), json).let {
                syncQueries.takeCookbook(it.id, it.name, it.position, it.createdAt)
            }
            CHAPTER -> JSON.decodeFromString(SyncChapter.serializer(), json).let {
                syncQueries.takeChapter(it.id, it.cookbookId, it.name, it.position)
            }
            LIST -> JSON.decodeFromString(SyncList.serializer(), json).let {
                syncQueries.takeList(it.id, it.name, it.createdAt, it.lastUsedAt, it.archivedAt)
            }
            ON_LIST -> JSON.decodeFromString(ExportListRecipe.serializer(), json).let {
                syncQueries.takeListRecipe(list, it.recipeId, it.servings, it.addedAt)
                shoppingQueries.clearTicks(list)
            }
            OWN_LINE -> JSON.decodeFromString(ExportOwnLine.serializer(), json).let {
                syncQueries.takeOwnItem(it.id, list, it.text, it.addedAt)
                shoppingQueries.clearTicks(list)
            }
            AMOUNT -> JSON.decodeFromString(ExportTypedAmount.serializer(), json).let {
                shoppingQueries.upsertOverride(list, it.itemKey, it.amount, it.basis)
            }
            CORRECTION -> JSON.decodeFromString(ExportCorrection.serializer(), json).let {
                shoppingQueries.upsertAlias(it.writtenAs, it.ingredient, it.createdAt)
            }
            AISLE -> JSON.decodeFromString(ExportAisle.serializer(), json).let {
                shoppingQueries.upsertAisle(it.ingredient, it.aisle)
            }
            // A kind of record from a later version. It is passed on and not understood.
            else -> Unit
        }
    }

    /** Takes one record out of the library. Runs inside a transaction. */
    fun drop(key: String) {
        val kind = key.substringBefore('/')
        val rest = key.substringAfter('/')
        val first = rest.substringBefore('/')
        val second = rest.substringAfter('/', "")
        when (kind) {
            RECIPE -> {
                recipes.delete(RecipeId(rest))
                syncQueries.dropSyncWaiting(rest, PUBLISHERS)
                syncQueries.dropSyncWaiting(rest, OWN)
            }
            COOK -> syncQueries.dropCookEntry(second)
            CHANGE -> syncQueries.dropChange(second)
            COOKBOOK -> syncQueries.dropCookbook(rest)
            CHAPTER -> syncQueries.dropChapter(rest)
            LIST -> syncQueries.dropList(rest)
            ON_LIST -> { shoppingQueries.removeListRecipe(first, second); shoppingQueries.clearTicks(first) }
            OWN_LINE -> { shoppingQueries.deleteOwnItem(second); shoppingQueries.clearTicks(first) }
            AMOUNT -> shoppingQueries.deleteOverride(first, second)
            CORRECTION -> syncQueries.dropAlias(rest)
            AISLE -> syncQueries.dropAisle(rest)
        }
    }

    /**
     * Puts the shelves right after two devices changed them differently.
     *
     * Only what is known to be deleted counts, which is what [gone] says. A chapter that is
     * merely absent may be on its way, and a recipe waiting for it keeps its place.
     */
    fun settle(gone: (String) -> Boolean) {
        val home = recipes.chaptersOf(Cookbook.UNFILED).firstOrNull()?.id ?: return
        recipeQueries.selectAllChapters().executeAsList()
            .filter { gone("$COOKBOOK/${it.cookbook_id}") }
            .forEach { chapter ->
                recipeQueries.recipesInChapter(chapter.id).executeAsList().forEach { syncQueries.refile(home, it.id) }
                syncQueries.dropChapter(chapter.id)
            }
        // A cookbook saved from deletion needs somewhere to put things.
        recipes.cookbooks().filter { it.id != Cookbook.UNFILED && gone("$CHAPTER/${it.id}-ch") }
            .filter { recipes.defaultChapterOf(it.id) == null }
            .forEach { recipeQueries.insertChapter("${it.id}-ch", it.id, "", 0) }
        syncQueries.homeless().executeAsList()
            .filter { it.chapter_id == null || gone("$CHAPTER/${it.chapter_id}") }
            .forEach { syncQueries.refile(home, it.id) }
    }

    companion object {
        const val RECIPE = "recipe"
        const val COOK = "cook"
        const val CHANGE = "change"
        const val COOKBOOK = "cookbook"
        const val CHAPTER = "chapter"
        const val LIST = "list"
        const val ON_LIST = "on-list"
        const val OWN_LINE = "own-line"
        const val AMOUNT = "amount"
        const val CORRECTION = "correction"
        const val AISLE = "aisle"

        const val PUBLISHERS = "publishers"
        const val OWN = "own"

        val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = false }

        /** Shelves before what stands on them, and recipes before what hangs off them. */
        val ORDER = listOf(COOKBOOK, CHAPTER, RECIPE, LIST)

        val KNOWN = setOf(RECIPE, COOK, CHANGE, COOKBOOK, CHAPTER, LIST, ON_LIST, OWN_LINE, AMOUNT, CORRECTION, AISLE)
    }
}
