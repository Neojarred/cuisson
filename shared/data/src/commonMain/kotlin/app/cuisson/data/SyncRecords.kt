package app.cuisson.data

import app.cuisson.data.db.CuissonDatabase
import app.cuisson.domain.Cookbook
import app.cuisson.domain.RecipeId
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Instant

@Serializable
internal data class SyncChapter(val id: String, val cookbookId: String, val name: String, val position: Long)

@Serializable
internal data class SyncList(val id: String, val name: String, val createdAt: Long)

@Serializable
internal data class SyncArchived(val archivedAt: Long)

@Serializable
internal data class SyncPlace(val chapterId: String)

@Serializable
internal data class SyncTags(val tags: List<String>)

/** The name of a file in pictures/. */
@Serializable
internal data class SyncPicture(val name: String)

/** The library as records under keys, and when each was last changed where that is known. */
internal class Records(val texts: Map<String, String>, val dates: Map<String, Long>)

/**
 * The library as separate records, each under a key, and back.
 *
 * Everything the user made is here once, in pieces as small as what one person changes at a time.
 * A recipe's words, its tags, where it is filed and each of its pictures are separate records, so tagging it
 * on one phone and rewriting a step on another is not a clash.
 *
 * Ticks are not here. They belong to whoever is standing in the shop, and so does which list was
 * used last. Nor is Unfiled, which every device has already.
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

    /**
     * Runs [change], which takes and drops records, and clears ticks on lists whose recipes are
     * now made of something else. Once around a whole part rather than once per recipe.
     */
    fun <T> keepingListsHonest(keys: () -> Collection<String>, change: () -> T): T =
        recipes.keepingListsHonest(
            { keys().filter { it.substringBefore('/') == RECIPE }.map { RecipeId(it.substringAfter('/')) } },
            change,
        )

    /** Every record. [picture] turns a stored path into the name its contents go by. */
    fun all(picture: (String) -> String?): Records {
        val texts = mutableMapOf<String, String>()
        val dates = mutableMapOf<String, Long>()
        fun <T> add(key: String, serializer: KSerializer<T>, value: T, at: Long? = null) {
            texts[key] = JSON.encodeToString(serializer, value)
            if (at != null) dates[key] = at
        }

        recipes.all().forEach { recipe ->
            val id = recipe.id.value
            val at = recipe.updatedAt.toEpochMilliseconds()
            add("$RECIPE/$id", ExportRecipe.serializer(), recipe.toExport(image = null).wordsOnly(), at)
            recipe.chapterId?.let { add("$PLACE/$id", SyncPlace.serializer(), SyncPlace(it), at) }
            if (recipe.tags.isNotEmpty()) add("$TAGS/$id", SyncTags.serializer(), SyncTags(recipe.tags.sorted()), at)
            recipe.imagePath?.let(picture)?.let { add("$PICTURE/$id", SyncPicture.serializer(), SyncPicture(it), at) }
            recipe.userImagePath?.let(picture)?.let { add("$PHOTO/$id", SyncPicture.serializer(), SyncPicture(it), at) }
            recipe.pagePhotos.forEach { page ->
                picture(page.path)?.let { add("$PAGE/$id/${page.position}", SyncPicture.serializer(), SyncPicture(it), at) }
            }
        }
        recipeQueries.selectAllCookEntries().executeAsList().forEach {
            add(
                "$COOK/${it.recipe_id}/${it.id}", ExportCookEntry.serializer(),
                ExportCookEntry(it.id, it.recipe_id, it.cooked_at, it.rating, it.note), it.cooked_at,
            )
        }
        recipeQueries.selectAllChanges().executeAsList().forEach { row ->
            runCatching { JSON.decodeFromString(ExportRecipe.serializer(), row.snapshot) }.getOrNull()?.let {
                add(
                    "$CHANGE/${row.recipe_id}/${row.id}", ExportChange.serializer(),
                    ExportChange(row.id, row.recipe_id, row.changed_at, it), row.changed_at,
                )
            }
        }
        recipeQueries.selectCookbooks().executeAsList().filter { it.id != Cookbook.UNFILED }.forEach {
            add("$COOKBOOK/${it.id}", ExportCookbook.serializer(), ExportCookbook(it.id, it.name, it.position, it.created_at, emptyList()))
        }
        recipeQueries.selectAllChapters().executeAsList().filter { it.id != UNFILED_CHAPTER }.forEach {
            add("$CHAPTER/${it.cookbook_id}/${it.id}", SyncChapter.serializer(), SyncChapter(it.id, it.cookbook_id, it.name, it.position))
        }
        shoppingQueries.selectLists().executeAsList().forEach { list ->
            add("$LIST/${list.id}", SyncList.serializer(), SyncList(list.id, list.name, list.created_at))
            list.archived_at?.let { add("$ARCHIVED/${list.id}", SyncArchived.serializer(), SyncArchived(it), it) }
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
            add("$CORRECTION/${it.alias_key}", ExportCorrection.serializer(), ExportCorrection(it.alias_key, it.canonical_id, it.created_at), it.created_at)
        }
        shoppingQueries.selectAisles().executeAsList().forEach {
            add("$AISLE/${it.canonical_id}", ExportAisle.serializer(), ExportAisle(it.canonical_id, it.aisle))
        }
        return Records(texts, dates)
    }

    /**
     * Puts one record into the library over whatever was there. Runs inside a transaction.
     *
     * Records arrive after what they hang off, so the recipe is there before its tags are.
     */
    fun take(key: String, text: String, at: Long, picture: (PictureNeed) -> String?) {
        val first = key.split('/').getOrNull(1).orEmpty()
        when (key.substringBefore('/')) {
            RECIPE -> {
                val before = recipes.find(RecipeId(first))
                val recipe = JSON.decodeFromString(ExportRecipe.serializer(), text).toRecipe(
                    imagePath = before?.imagePath,
                    chapterId = before?.chapterId,
                    userImagePath = before?.userImagePath,
                    pagePhotos = before?.pagePhotos.orEmpty(),
                ).copy(tags = before?.tags.orEmpty(), updatedAt = Instant.fromEpochMilliseconds(at))
                // Not through replace(), which would write on the Timeline here what is already
                // on its way from the device that made the change.
                recipeQueries.deleteIngredientsOf(first)
                recipeQueries.deleteStepsOf(first)
                recipeQueries.deleteNotesOf(first)
                recipes.save(recipe)
                val sameShopping = before != null && before.servings == recipe.servings &&
                    before.ingredients.map { it.text } == recipe.ingredients.map { it.text }
                if (!sameShopping) shoppingQueries.clearTicksForRecipe(first)
            }
            PLACE -> syncQueries.refile(JSON.decodeFromString(SyncPlace.serializer(), text).chapterId, first)
            TAGS -> {
                recipeQueries.deleteTagsOf(first)
                JSON.decodeFromString(SyncTags.serializer(), text).tags.forEach { recipeQueries.insertTag(first, it) }
                syncQueries.nudge(first)
            }
            PICTURE -> pictureIn(key, text)?.let(picture)?.let { syncQueries.setPublisherPicture(it, first) }
            PHOTO -> pictureIn(key, text)?.let(picture)?.let { syncQueries.setOwnPicture(it, first) }
            PAGE -> pictureIn(key, text)?.let(picture)?.let { path ->
                key.substringAfterLast('/').toLongOrNull()?.let { recipeQueries.putPage(first, it, path) }
                syncQueries.nudge(first)
            }
            COOK -> JSON.decodeFromString(ExportCookEntry.serializer(), text).let {
                syncQueries.takeCookEntry(it.id, it.recipeId, it.cookedAt, it.rating, it.note)
            }
            CHANGE -> JSON.decodeFromString(ExportChange.serializer(), text).let {
                syncQueries.takeChange(it.id, it.recipeId, it.changedAt, JSON.encodeToString(ExportRecipe.serializer(), it.before))
            }
            COOKBOOK -> JSON.decodeFromString(ExportCookbook.serializer(), text).let {
                syncQueries.takeCookbook(it.id, it.name, it.position, it.createdAt)
            }
            CHAPTER -> JSON.decodeFromString(SyncChapter.serializer(), text).let {
                syncQueries.takeChapter(it.id, it.cookbookId, it.name, it.position)
            }
            LIST -> JSON.decodeFromString(SyncList.serializer(), text).let {
                syncQueries.addList(it.id, it.name, it.createdAt, it.createdAt)
                shoppingQueries.renameList(it.name, it.id)
            }
            ARCHIVED -> syncQueries.setListArchived(JSON.decodeFromString(SyncArchived.serializer(), text).archivedAt, first)
            ON_LIST -> JSON.decodeFromString(ExportListRecipe.serializer(), text).let {
                syncQueries.takeListRecipe(first, it.recipeId, it.servings, it.addedAt)
                shoppingQueries.clearTicks(first)
            }
            OWN_LINE -> JSON.decodeFromString(ExportOwnLine.serializer(), text).let {
                syncQueries.takeOwnItem(it.id, first, it.text, it.addedAt)
                shoppingQueries.clearTicks(first)
            }
            AMOUNT -> JSON.decodeFromString(ExportTypedAmount.serializer(), text).let {
                shoppingQueries.upsertOverride(first, it.itemKey, it.amount, it.basis)
            }
            CORRECTION -> JSON.decodeFromString(ExportCorrection.serializer(), text).let {
                shoppingQueries.upsertAlias(it.writtenAs, it.ingredient, it.createdAt)
            }
            AISLE -> JSON.decodeFromString(ExportAisle.serializer(), text).let {
                shoppingQueries.upsertAisle(it.ingredient, it.aisle)
            }
        }
    }

    /** Takes one record out of the library. Runs inside a transaction. */
    fun drop(key: String) {
        val rest = key.substringAfter('/')
        val first = rest.substringBefore('/')
        val second = rest.substringAfter('/', "")
        when (key.substringBefore('/')) {
            RECIPE -> recipes.deleteHere(RecipeId(rest))
            TAGS -> { recipeQueries.deleteTagsOf(rest); syncQueries.nudge(rest) }
            PICTURE -> syncQueries.setPublisherPicture(null, rest)
            PHOTO -> syncQueries.setOwnPicture(null, rest)
            PAGE -> { second.toLongOrNull()?.let { recipeQueries.deletePage(first, it) }; syncQueries.nudge(first) }
            COOK -> syncQueries.dropCookEntry(second)
            CHANGE -> syncQueries.dropChange(second)
            COOKBOOK -> syncQueries.dropCookbook(rest)
            CHAPTER -> syncQueries.dropChapter(second)
            LIST -> { shoppingQueries.clearTicks(rest); syncQueries.dropList(rest) }
            ARCHIVED -> syncQueries.setListArchived(null, rest)
            ON_LIST -> { shoppingQueries.removeListRecipe(first, second); shoppingQueries.clearTicks(first) }
            OWN_LINE -> { shoppingQueries.deleteOwnItem(second); shoppingQueries.clearTicks(first) }
            AMOUNT -> shoppingQueries.deleteOverride(first, second)
            CORRECTION -> syncQueries.dropAlias(rest)
            AISLE -> syncQueries.dropAisle(rest)
        }
    }

    /**
     * Sends recipes whose chapter is gone to Unfiled, as deleting it here would have.
     *
     * Only what is known to be [gone] counts. A chapter that is merely absent may be on its way,
     * and a recipe waiting for it keeps its place.
     */
    fun settleShelves(gone: (chapterId: String) -> Boolean) {
        syncQueries.homeless().executeAsList()
            .filter { it.chapter_id?.let(gone) ?: true }
            .forEach { syncQueries.refile(UNFILED_CHAPTER, it.id) }
    }

    companion object {
        const val RECIPE = "recipe"
        const val PLACE = "place"
        const val TAGS = "tags"
        const val PICTURE = "picture"
        const val PHOTO = "photo"
        const val PAGE = "page"
        const val COOK = "cook"
        const val CHANGE = "change"
        const val COOKBOOK = "cookbook"
        const val CHAPTER = "chapter"
        const val LIST = "list"
        const val ARCHIVED = "archived"
        const val ON_LIST = "on-list"
        const val OWN_LINE = "own-line"
        const val AMOUNT = "amount"
        const val CORRECTION = "correction"
        const val AISLE = "aisle"

        const val UNFILED_CHAPTER = "${Cookbook.UNFILED}-ch"

        val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = false }

        private val FIRST = listOf(COOKBOOK, CHAPTER, RECIPE, LIST)

        /**
         * What other things hang off comes before them, and what hangs off a recipe or a list
         * comes right after it. A library that arrives in parts then arrives recipe by recipe.
         */
        val ORDER: Comparator<String> = compareBy(
            { key: String ->
                when (val kind = key.substringBefore('/')) {
                    PLACE, TAGS, PICTURE, PHOTO, PAGE, COOK, CHANGE -> FIRST.indexOf(RECIPE)
                    ARCHIVED, ON_LIST, OWN_LINE, AMOUNT -> FIRST.indexOf(LIST)
                    else -> FIRST.indexOf(kind).let { if (it < 0) FIRST.size else it }
                }
            },
            { key: String -> key.split('/')[1] },
            { key: String -> if (key.substringBefore('/') in FIRST) 0 else 1 },
            { key: String -> key },
        )

        /** A record of any other kind was written by a later version. It is passed on as it is. */
        val KNOWN = FIRST + listOf(PLACE, TAGS, PICTURE, PHOTO, PAGE, COOK, CHANGE, ARCHIVED, ON_LIST, OWN_LINE, AMOUNT, CORRECTION, AISLE)

        /** What goes with recipe [id] when it is copied, under the keys the copy has it by. */
        fun beside(library: Map<String, String>, id: String, copy: String): List<Pair<String, String>> =
            listOf(PLACE, TAGS, PICTURE, PHOTO).mapNotNull { kind -> library["$kind/$id"]?.let { "$kind/$copy" to it } } +
                library.filterKeys { it.startsWith("$PAGE/$id/") }
                    .map { (key, text) -> "$PAGE/$copy/${key.substringAfterLast('/')}" to text }

        /**
         * Done by somebody, with the thing it hangs off. A picture that finished downloading is
         * not, nor is a recipe landing in Unfiled because its cookbook went.
         */
        val USES = setOf(TAGS, PHOTO, COOK, ON_LIST, OWN_LINE, AMOUNT)

        /** What a record hangs off. Without all of these there is nowhere to put it. */
        fun parentsOf(key: String): List<String> {
            val rest = key.substringAfter('/')
            val first = rest.substringBefore('/')
            return when (key.substringBefore('/')) {
                PLACE, TAGS, PICTURE, PHOTO, PAGE, COOK, CHANGE -> listOf("$RECIPE/$first")
                ARCHIVED, OWN_LINE, AMOUNT -> listOf("$LIST/$first")
                ON_LIST -> listOf("$LIST/$first", "$RECIPE/${rest.substringAfter('/')}")
                CHAPTER -> if (first == Cookbook.UNFILED) emptyList() else listOf("$COOKBOOK/$first")
                else -> emptyList()
            }
        }

        fun pictureIn(key: String, text: String): PictureNeed? = when (val kind = key.substringBefore('/')) {
            PICTURE, PHOTO, PAGE -> PictureNeed(
                key.split('/')[1], kind, JSON.decodeFromString(SyncPicture.serializer(), text).name,
                position = if (kind == PAGE) key.substringAfterLast('/').toIntOrNull() ?: return null else 0,
            )
            else -> null
        }
    }
}

private fun ExportRecipe.wordsOnly() = copy(updatedAt = 0, tags = emptyList(), chapterId = null, image = null, userImage = null, pages = emptyList())
