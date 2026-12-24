package app.cuisson.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cuisson.data.db.CuissonDatabase
import app.cuisson.data.db.Ingredient_line
import app.cuisson.data.db.Recipe as Recipe_
import app.cuisson.data.db.Step as StepRow
import kotlinx.serialization.json.Json
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import app.cuisson.domain.Chapter
import app.cuisson.domain.Cookbook
import app.cuisson.domain.Extraction
import app.cuisson.domain.ExtractionTier
import app.cuisson.domain.IngredientLine
import app.cuisson.domain.MeasureUnit
import app.cuisson.domain.PagePhoto
import app.cuisson.domain.QuantityRange
import app.cuisson.domain.Recipe
import app.cuisson.domain.RecipeId
import app.cuisson.domain.Servings
import app.cuisson.domain.Source
import app.cuisson.domain.SourceNote
import app.cuisson.domain.sourceUrlKey
import app.cuisson.domain.SourceKind
import app.cuisson.domain.Step
import app.cuisson.domain.Timings
import app.cuisson.text.durationInStep
import app.cuisson.text.UnitKind
import app.cuisson.text.parseIngredient
import app.cuisson.domain.UnitSystem
import kotlin.time.Instant

internal data class StepText(val id: String, val text: String)

/** How many times a recipe has been cooked, and when it last was. */
data class CookRecord(val count: Int, val lastCooked: Long?)

/** Just enough of an already-saved recipe to offer it instead of a duplicate. */
data class SavedSource(val id: RecipeId, val title: String)

/** Reads a snapshot written by any version, so a field added later is no reason to lose one. */
private val SNAPSHOT = Json { ignoreUnknownKeys = true }

@OptIn(ExperimentalUuidApi::class)
private fun newId(): String = Uuid.random().toString()

private const val REF_SEPARATOR = "\n"

/**
 * Which reading of steps and ingredient lines the library was last brought up to. Add one
 * whenever durationInStep or parseIngredient changes what it reads, and every installed library
 * is read again once at its next launch.
 */
internal const val READING = 1
private const val READ_WITH = "read_with"
private const val WRITTEN_AT_ONCE = 500

class RecipeRepository(private val database: CuissonDatabase) {

    private val queries = database.recipeQueries

    /** Exposed for tests that need to disturb the index deliberately. */
    internal fun database() = database

    fun count(): Long = queries.countRecipes().executeAsOne()

    /**
     * The library, kept current.
     *
     * A recipe's picture is downloaded a moment after the recipe itself is saved, so a
     * screen that reads the database once shows the recipe without its image and has no
     * way to learn otherwise. Observing the table instead of snapshotting it removes that
     * whole class of staleness rather than papering over this one instance of it.
     */
    fun observeAll(): Flow<List<Recipe>> =
        queries.selectAllRecipes()
            .asFlow()
            .mapToList(Dispatchers.Default)
            .map(::together)
            // It reads four more tables, which would otherwise happen on the screen's own thread.
            .flowOn(Dispatchers.Default)

    fun all(): List<Recipe> = together(queries.selectAllRecipes().executeAsList())

    /** Which lines stand for another recipe, read from the library as it is now. */
    fun links(): RecipeLinks = RecipeLinks(
        queries.selectTitles().executeAsList().map {
            Titled(RecipeId(it.id), it.title, Instant.fromEpochMilliseconds(it.created_at))
        },
        find = ::find,
    )

    /** For each recipe on a list in use, the recipes inside it at any depth. */
    private fun insideListed(): Map<String, List<RecipeId>> {
        val onLists = database.shoppingQueries.selectRecipesOnLists().executeAsList()
        if (onLists.isEmpty()) return emptyMap()
        val links = links()
        return onLists.associateWith { holder ->
            find(RecipeId(holder))?.let { recipe -> links.madeOf(recipe).second.map { it.id } }.orEmpty()
        }
    }

    /**
     * Runs [change], then clears the ticks of every list whose recipes open other recipes than
     * before, or open one of those [changed] names.
     *
     * Recipe Links are worked out from titles, so a pâte brisée imported, renamed or deleted
     * changes the quiche's shopping on every list the quiche is on, without the quiche itself
     * changing at all. A list is built and then shopped, so that clears its ticks. Read once
     * before and once after however many recipes change, because each reading goes over the
     * whole library's titles.
     */
    internal fun <T> keepingListsHonest(changed: () -> Collection<RecipeId>, change: () -> T): T {
        val before = insideListed()
        val result = change()
        val after = insideListed()
        if (after.isEmpty()) return result
        val ids = changed().toSet()
        after.forEach { (holder, inside) ->
            if (before[holder] != inside || inside.any { it in ids }) {
                database.shoppingQueries.clearTicksForRecipe(holder)
            }
        }
        return result
    }

    /** Reads the lines of every recipe at once and deals them out. */
    private fun together(rows: List<Recipe_>): List<Recipe> {
        val lines = queries.selectEveryIngredient().executeAsList().groupBy { it.recipe_id }
        val steps = queries.selectEveryStep().executeAsList().groupBy { it.recipe_id }
        val notes = queries.selectEveryNote().executeAsList().groupBy { it.recipe_id }
        val tags = queries.selectEveryTag().executeAsList().groupBy { it.recipe_id }
        val pages = queries.selectEveryPage().executeAsList().groupBy { it.recipe_id }
        return rows.map { row ->
            toRecipe(
                row,
                lines = lines[row.id].orEmpty().map(::toLine),
                steps = steps[row.id].orEmpty().map(::toStep),
                notes = notes[row.id].orEmpty().map { SourceNote(it.label, it.text) },
                tags = tags[row.id].orEmpty().map { it.tag },
                pages = pages[row.id].orEmpty().map { PagePhoto(it.position.toInt(), it.path) },
            )
        }
    }

    fun find(id: RecipeId): Recipe? =
        queries.selectRecipeById(id.value).executeAsOneOrNull()?.let { row ->
            toRecipe(row, ingredientsFor(id), stepsFor(id), notesFor(id), tagsOf(id), pagesOf(id))
        }

    private fun toRecipe(
        row: Recipe_,
        lines: List<IngredientLine>,
        steps: List<Step>,
        notes: List<SourceNote>,
        tags: List<String>,
        pages: List<PagePhoto>,
    ): Recipe {
        val id = RecipeId(row.id)
        return Recipe(
            id = id,
            title = row.title,
            rawTitle = row.title_raw,
            source = Source(
                kind = row.source_kind.toSourceKind(),
                url = row.source_url,
                name = row.source_name,
            ),
            servings = row.servings_count?.let { Servings(it, row.servings_unit) },
            timings = Timings(
                prepMinutes = row.prep_minutes?.toInt(),
                cookMinutes = row.cook_minutes?.toInt(),
                totalMinutes = row.total_minutes?.toInt(),
            ),
            ingredients = lines,
            steps = steps,
            notes = row.notes,
            sourceNotes = notes,
            imagePath = row.image_path,
            chapterId = row.chapter_id,
            language = row.language,
            extraction = Extraction(
                tier = row.extraction_tier.toTier(),
                confidence = row.extraction_conf.toFloat(),
                needsReview = row.needs_review == 1L,
            ),
            createdAt = Instant.fromEpochMilliseconds(row.created_at),
            updatedAt = Instant.fromEpochMilliseconds(row.updated_at),
            tags = tags,
            userImagePath = row.user_image_path,
            pagePhotos = pages,
        )
    }


    fun save(recipe: Recipe) {
        database.transaction {
            queries.insertRecipe(
                id = recipe.id.value,
                title = recipe.title,
                title_raw = recipe.rawTitle,
                source_kind = recipe.source.kind.name,
                source_url = recipe.source.url,
                source_name = recipe.source.name,
                servings_count = recipe.servings?.count,
                servings_unit = recipe.servings?.unit,
                prep_minutes = recipe.timings.prepMinutes?.toLong(),
                cook_minutes = recipe.timings.cookMinutes?.toLong(),
                total_minutes = recipe.timings.totalMinutes?.toLong(),
                notes = recipe.notes,
                image_path = recipe.imagePath,
                // Nothing is ever homeless: a recipe nobody has filed goes into the
                // default chapter of Unfiled.
                chapter_id = recipe.chapterId ?: defaultChapterOf(Cookbook.UNFILED),
                language = recipe.language,
                extraction_tier = recipe.extraction.tier.name,
                extraction_conf = recipe.extraction.confidence.toDouble(),
                needs_review = if (recipe.extraction.needsReview) 1L else 0L,
                created_at = recipe.createdAt.toEpochMilliseconds(),
                updated_at = recipe.updatedAt.toEpochMilliseconds(),
                user_image_path = recipe.userImagePath,
            )
            queries.deleteTagsOf(recipe.id.value)
            recipe.tags.forEach { queries.insertTag(recipe.id.value, it) }
            queries.deletePagesOf(recipe.id.value)
            recipe.pagePhotos.forEach { queries.putPage(recipe.id.value, it.position.toLong(), it.path) }
            recipe.ingredients.map { it.parsedIfNeeded() }.forEach { line ->
                queries.insertIngredientLine(
                    id = line.id,
                    recipe_id = recipe.id.value,
                    position = line.position.toLong(),
                    raw_text = line.rawText,
                    amendment = line.amendment,
                    group_label = line.groupLabel,
                    quantity_min = line.quantity?.min,
                    quantity_max = line.quantity?.max,
                    unit_canonical = line.unit?.canonical,
                    unit_system = line.unit?.system?.name,
                    unit_alt_canonical = line.unit?.alternate?.canonical,
                    unit_alt_system = line.unit?.alternate?.system?.name,
                    item_text = line.itemText,
                    preparation = line.preparation,
                    optional = if (line.optional) 1L else 0L,
                    canonical_item_id = line.canonicalItemId,
                    parse_confidence = line.parseConfidence.toDouble(),
                    not_linked_to = line.notLinkedTo,
                )
            }
            recipe.sourceNotes.forEachIndexed { index, note ->
                queries.insertSourceNote(
                    id = "${recipe.id.value}-n$index",
                    recipe_id = recipe.id.value,
                    position = index.toLong(),
                    label = note.label,
                    text = note.text,
                )
            }
            recipe.steps.forEach { step ->
                queries.insertStep(
                    id = step.id,
                    recipe_id = recipe.id.value,
                    position = step.position.toLong(),
                    text = step.sourceText,
                    amendment = step.amendment,
                    // Read here as well as at import, so no path can produce a recipe
                    // whose steps have no timers. A step that already carries one keeps
                    // it: the extractor may have read a duration this cannot see.
                    duration_seconds = (step.durationSeconds ?: durationInStep(step.text))
                        ?.toLong(),
                    unresolved_refs = step.references
                        .takeIf { it.isNotEmpty() }
                        ?.joinToString(REF_SEPARATOR),
                )
            }
        }
    }

    /**
     * Writes an edited recipe over the one already stored.
     *
     * [save] alone is not enough: it inserts or replaces each line by id, so a line the
     * user deleted would sit there untouched, having survived its own deletion. The old
     * lines go first and the new set is written whole.
     *
     * Durations are read again from every step as it goes in. A step someone rewrote from
     * twenty minutes to twenty-five has to offer the timer they meant, and the reading is
     * cheap enough to do for all of them rather than guess which ones changed.
     *
     * What was there before goes on the Timeline, so any change can be walked back.
     */
    fun replace(recipe: Recipe) = database.transaction {
        keepingListsHonest({ listOf(recipe.id) }) { replaceHere(recipe) }
    }

    /** [replace] for a caller that keeps lists honest itself, around many recipes at once. */
    internal fun replaceHere(recipe: Recipe) {
        // Cleared rather than kept, because save fills in only what is missing and an
        // edited step needs its old reading thrown away before the new one is taken.
        // The ingredient parse is the same story: confidence zero means "not read yet".
        val timed = recipe.copy(
            steps = recipe.steps.map { it.copy(durationSeconds = null) },
            ingredients = recipe.ingredients.map { it.copy(parseConfidence = 0f) },
        )
        database.transaction {
            find(recipe.id)?.takeIf { differences(it, recipe).isNotEmpty() }?.let { before ->
                queries.insertChange(
                    id = newId(),
                    recipe_id = recipe.id.value,
                    changed_at = recipe.updatedAt.toEpochMilliseconds(),
                    snapshot = SNAPSHOT.encodeToString(
                        ExportRecipe.serializer(),
                        before.toExport(image = null),
                    ),
                )
            }
            queries.deleteIngredientsOf(recipe.id.value)
            queries.deleteStepsOf(recipe.id.value)
            // Or a note taken away, here or on another device, would still be there.
            queries.deleteNotesOf(recipe.id.value)
            save(timed)
            // A list holding this recipe has just changed underneath its ticks.
            database.shoppingQueries.clearTicksForRecipe(recipe.id.value)
        }
    }

    /**
     * Removes a recipe and everything hanging off it.
     *
     * Written out rather than left to ON DELETE CASCADE, because SQLite enforces foreign
     * keys only when the connection asks it to and Android's driver does not by default.
     * A cascade that silently does nothing leaves orphan rows nobody ever looks at again.
     */
    fun delete(id: RecipeId) = database.transaction {
        keepingListsHonest({ listOf(id) }) { deleteHere(id) }
    }

    /** [delete] for a caller that keeps lists honest itself. */
    internal fun deleteHere(id: RecipeId) {
        database.transaction {
            queries.deleteIngredientsOf(id.value)
            queries.deleteStepsOf(id.value)
            queries.deleteNotesOf(id.value)
            queries.deleteCookEntriesOf(id.value)
            queries.deleteTagsOf(id.value)
            queries.deletePagesOf(id.value)
            queries.deleteChangesOf(id.value)
            // Off every shopping list too, and everything it asked for goes with it.
            database.shoppingQueries.clearTicksForRecipe(id.value)
            database.shoppingQueries.removeRecipeFromAllLists(id.value)
            queries.deleteRecipe(id.value)
        }
    }

    /**
     * The recipe already saved from this address, if there is one.
     *
     * Addresses are compared by their identifying part rather than as written, because
     * the same page arrives with and without tracking parameters. See [sourceUrlKey].
     */
    fun findBySourceUrl(url: String?): SavedSource? {
        val key = sourceUrlKey(url) ?: return null
        return queries.selectSources().executeAsList()
            .firstOrNull { sourceUrlKey(it.source_url) == key }
            ?.let { SavedSource(RecipeId(it.id), it.title) }
    }

    /**
     * Which of [candidates] are in the library already: from the same address, or with the same
     * title and the same ingredients. Two people's lasagne share a title and nothing else.
     */
    fun alreadySaved(candidates: List<Recipe>): Set<RecipeId> {
        fun words(recipe: Recipe) = recipe.title.trim().lowercase() to
            recipe.ingredients.map { it.rawText.trim().lowercase() }
        val saved = all()
        val addresses = saved.mapNotNullTo(mutableSetOf()) { sourceUrlKey(it.source.url) }
        val written = saved.mapTo(mutableSetOf(), ::words)
        return candidates.filter {
            val address = sourceUrlKey(it.source.url)
            (address != null && address in addresses) || words(it) in written
        }.mapTo(mutableSetOf()) { it.id }
    }

    /** All of them or none, and the library redraws once instead of three hundred times. */
    /** New recipes, as an import makes them. One may be named by a recipe already on a list. */
    fun saveAll(recipes: List<Recipe>) = database.transaction {
        keepingListsHonest({ recipes.map { it.id } }) { recipes.forEach(::save) }
    }

    fun cookbooks(): List<Cookbook> =
        queries.selectCookbooks().executeAsList()
            .map { Cookbook(it.id, it.name, it.recipes.toInt()) }

    fun observeCookbooks(): Flow<List<Cookbook>> =
        queries.selectCookbooks()
            .asFlow()
            .mapToList(Dispatchers.Default)
            .map { rows ->
                rows.map { Cookbook(it.id, it.name, it.recipes.toInt()) }
            }

    fun chaptersOf(cookbookId: String): List<Chapter> =
        queries.selectChapters(cookbookId).executeAsList()
            .map { Chapter(it.id, it.cookbook_id, it.name) }

    /**
     * A cookbook's chapters, kept current, so one just added appears without leaving the
     * screen and coming back.
     */
    fun observeChapters(cookbookId: String): Flow<List<Chapter>> =
        queries.selectChapters(cookbookId)
            .asFlow()
            .mapToList(Dispatchers.Default)
            .map { rows -> rows.map { Chapter(it.id, it.cookbook_id, it.name) } }

    fun renameChapter(id: String, name: String) = queries.renameChapter(name.trim(), id)

    /**
     * Removes a chapter and keeps what was in it.
     *
     * The recipes move to the cookbook's unnamed chapter rather than going with it. A
     * chapter is a heading, and deleting a heading is not deleting what was under it.
     */
    fun deleteChapter(id: String, cookbookId: String) {
        database.transaction {
            val home = defaultChapterOf(cookbookId) ?: return@transaction
            if (home == id) return@transaction
            queries.recipesInChapter(id).executeAsList().forEach {
                queries.fileRecipe(home, it.updated_at, it.id)
            }
            queries.deleteChapter(id)
        }
    }

    /**
     * Creates Unfiled on a database that has never had it.
     *
     * Migration 4 creates it for databases that predate cookbooks, and a schema created
     * fresh at the current version runs no migrations, so a new install had no cookbooks
     * at all: every recipe saved landed with no chapter, the Cookbooks tab was empty, and
     * "File in" never appeared because there was nowhere to file. Nothing is ever
     * homeless, and that has to be true on the first launch as well as the hundredth.
     *
     * The two halves are checked separately because a database can hold one without the
     * other, and a cookbook with no chapter is a cookbook nothing can be put in.
     */
    fun ensureUnfiled() {
        database.transaction {
            if (queries.selectCookbooks().executeAsList().none { it.id == Cookbook.UNFILED }) {
                queries.insertCookbook(Cookbook.UNFILED, "Unfiled", 0, 0)
            }
            if (queries.selectChapters(Cookbook.UNFILED).executeAsList().isEmpty()) {
                queries.insertChapter("${Cookbook.UNFILED}-ch", Cookbook.UNFILED, "", 0)
            }
        }
    }

    fun defaultChapterOf(cookbookId: String): String? =
        queries.defaultChapterOf(cookbookId).executeAsOneOrNull()

    /** Creates a Cookbook together with the unnamed Chapter every Cookbook has. */
    fun createCookbook(id: String, name: String, now: Long): Cookbook {
        database.transaction {
            val position = queries.selectCookbooks().executeAsList().size.toLong()
            queries.insertCookbook(id, name.trim(), position, now)
            queries.insertChapter("$id-ch", id, "", 0)
        }
        return Cookbook(id, name.trim(), 0)
    }

    fun addChapter(id: String, cookbookId: String, name: String) {
        val position = queries.selectChapters(cookbookId).executeAsList().size.toLong()
        queries.insertChapter(id, cookbookId, name.trim(), position)
    }

    fun renameCookbook(id: String, name: String) = queries.renameCookbook(name.trim(), id)

    fun deleteCookbook(id: String) {
        if (id == Cookbook.UNFILED) return
        database.transaction {
            // The recipes outlive the cookbook. Deleting a shelf is not deleting books.
            val home = defaultChapterOf(Cookbook.UNFILED) ?: return@transaction
            chaptersOf(id).forEach { chapter ->
                queries.selectAllRecipes().executeAsList()
                    .filter { it.chapter_id == chapter.id }
                    .forEach { queries.fileRecipe(home, it.updated_at, it.id) }
                // By hand, because Android does not act on the schema's ON DELETE CASCADE.
                database.syncQueries.dropChapter(chapter.id)
            }
            queries.deleteCookbook(id)
        }
    }

    fun fileRecipe(id: RecipeId, chapterId: String, now: Long) =
        queries.fileRecipe(chapterId, now, id.value)

    /**
     * Reads timers into steps saved before timers existed.
     *
     * Durations are parsed at import, so every recipe imported before that went to Cook
     * Mode with no timers at all. Re-importing a library to gain a feature is not a
     * reasonable thing to ask of anyone.
     */
    /**
     * Reads timers into steps and amounts out of ingredient lines wherever that has not been
     * done, and everywhere again when the reading itself has changed. Runs at every launch.
     *
     * Everything is read before anything is written, and written a few hundred rows at a time,
     * because nothing else can use the library while it is being written. Re-reading a large
     * library at every launch kept the first screen waiting for seconds.
     */
    fun backfill() {
        val settings = database.settingsQueries
        val all = settings.selectSetting(READ_WITH).executeAsOneOrNull() != READING.toString()
        backfillStepDurations(all)
        backfillIngredientParse(all)
        if (all) settings.putSetting(READ_WITH, READING.toString())
    }

    internal fun backfillStepDurations(all: Boolean = false) {
        runCatching {
            val pending = if (all) {
                queries.selectAllSteps().executeAsList().map { StepText(it.id, it.text) }
            } else {
                queries.stepsWithoutDuration().executeAsList().map { StepText(it.id, it.text) }
            }
            val read = pending.map { it.id to durationInStep(it.text)?.toLong() }
            read.chunked(WRITTEN_AT_ONCE).forEach { part ->
                database.transaction { part.forEach { (id, seconds) -> queries.setStepDuration(seconds, id) } }
            }
        }
    }

    /**
     * Reads the ingredient lines of recipes saved before the parser existed.
     *
     * The same pattern as the step durations, and for the same reason: asking someone to
     * re-import their library to gain a feature is not a reasonable thing to ask. Pass
     * all = true when the parser itself changes rather than when rows are merely missing.
     */
    internal fun backfillIngredientParse(all: Boolean = false) {
        runCatching {
            val pending = if (all) {
                queries.allIngredientLines().executeAsList().map { StepText(it.id, it.text) }
            } else {
                queries.ingredientsWithoutParse().executeAsList().map { StepText(it.id, it.text) }
            }
            val read = pending.map { it.id to parseIngredient(it.text) }
            read.chunked(WRITTEN_AT_ONCE).forEach { part ->
                database.transaction {
                    part.forEach { (id, read) ->
                        queries.setIngredientParse(
                            quantity_min = read.quantityMin,
                            quantity_max = read.quantityMax,
                            unit_canonical = read.unit,
                            unit_system = read.unit?.let { read.unitSystem.name },
                            unit_alt_canonical = read.altUnit,
                            unit_alt_system = read.altUnit?.let { read.altSystem.name },
                            item_text = read.item,
                            preparation = read.preparation,
                            optional = if (read.optional) 1L else 0L,
                            parse_confidence = read.confidence.toDouble(),
                            id = id,
                        )
                    }
                }
            }
        }
    }

    /** Written with one tap at the end of Cook Mode. */
    fun logCook(id: RecipeId, at: Long, entryId: String) =
        queries.insertCookEntry(entryId, id.value, at, null, null)

    /**
     * The cooking record, kept current.
     *
     * Reading it once was not enough: logging a cook writes to cook_entry and the library
     * observes recipe, so nothing recomposed and the recipe went on claiming it had never
     * been cooked.
     */
    fun observeCookRecord(id: RecipeId): Flow<CookRecord> =
        queries.cookEntriesFor(id.value)
            .asFlow()
            .mapToList(Dispatchers.Default)
            .map { entries -> CookRecord(entries.size, entries.firstOrNull()?.cooked_at) }

    /** How often and how lately each recipe was cooked, for sorting and for search. */
    fun observeCookRecords(): Flow<Map<RecipeId, CookRecord>> =
        queries.cookRecords()
            .asFlow()
            .mapToList(Dispatchers.Default)
            .map { rows ->
                rows.associate { RecipeId(it.recipe_id) to CookRecord(it.times.toInt(), it.last_cooked) }
            }

    /** The rating and note a Cook Entry may carry, added whenever the user feels like it. */
    fun describeCook(entryId: String, rating: Int?, note: String?) = queries.updateCookEntry(
        rating = rating?.coerceIn(1, 5)?.toLong(),
        note = note?.trim()?.takeIf { it.isNotEmpty() },
        id = entryId,
    )

    fun deleteCook(entryId: String) = queries.deleteCookEntry(entryId)

    /** Everything that has happened to a recipe, newest first. */
    fun observeTimeline(id: RecipeId): Flow<List<TimelineEvent>> = combine(
        queries.selectRecipeById(id.value).asFlow().mapToList(Dispatchers.Default),
        queries.cookEntriesFor(id.value).asFlow().mapToList(Dispatchers.Default),
        queries.changesOf(id.value).asFlow().mapToList(Dispatchers.Default),
    ) { _, _, _ -> timeline(id) }.flowOn(Dispatchers.Default)

    fun timeline(id: RecipeId): List<TimelineEvent> {
        val now = find(id) ?: return emptyList()
        // Each change holds the recipe as it was before, so what it did is the difference
        // between that and whatever came next. The newest one is followed by the present.
        var after = now
        val changes = queries.changesOf(id.value).executeAsList().mapNotNull { row ->
            val before = snapshot(row.snapshot) ?: return@mapNotNull null
            TimelineEvent.Changed(row.id, row.changed_at, differences(before, after))
                .also { after = before }
        }
        val cooks = queries.cookEntriesFor(id.value).executeAsList().map {
            TimelineEvent.Cooked(it.id, it.cooked_at, it.rating?.toInt(), it.note)
        }
        return (changes + cooks).sortedByDescending { it.at } +
            TimelineEvent.Added(now.createdAt.toEpochMilliseconds())
    }

    /**
     * Puts a recipe back to how it was before one change.
     *
     * Going back is itself a change, so it lands on the Timeline and can be undone too.
     * Pictures, tags and where it is filed stay as they are now: they were never part of it.
     */
    fun walkBack(id: RecipeId, changeId: String, now: Long) {
        val current = find(id) ?: return
        val row = queries.selectChange(changeId).executeAsOneOrNull() ?: return
        val before = snapshot(row.snapshot) ?: return
        replace(
            before.copy(
                // A "not this recipe" is not part of the words being walked back to.
                ingredients = before.ingredients.map { line ->
                    line.copy(notLinkedTo = current.ingredients.firstOrNull { it.rawText == line.rawText }?.notLinkedTo)
                },
                imagePath = current.imagePath,
                userImagePath = current.userImagePath,
                pagePhotos = current.pagePhotos,
                tags = current.tags,
                chapterId = current.chapterId,
                updatedAt = Instant.fromEpochMilliseconds(now),
            )
        )
    }

    private fun snapshot(text: String): Recipe? = runCatching {
        SNAPSHOT.decodeFromString(ExportRecipe.serializer(), text)
            .toRecipe(imagePath = null, chapterId = null)
    }.getOrNull()

    fun tagsOf(id: RecipeId): List<String> = queries.selectTagsOf(id.value).executeAsList()

    fun setTags(id: RecipeId, tags: List<String>, now: Long) = database.transaction {
        queries.deleteTagsOf(id.value)
        tags.map { it.trim() }.filter { it.isNotEmpty() }
            .forEach { queries.insertTag(id.value, it) }
        // The library watches the recipe table, so this is also what makes it look again.
        queries.touchRecipe(now, id.value)
    }

    /** The user's own photograph, or null to go back to the publisher's. */
    fun setUserImage(id: RecipeId, path: String?, now: Long) =
        queries.setUserImagePath(path, now, id.value)

    fun pagesOf(id: RecipeId): List<PagePhoto> =
        queries.pagesOf(id.value).executeAsList().map { PagePhoto(it.position.toInt(), it.path) }

    internal fun addPages(id: RecipeId, pages: List<PagePhoto>) = database.transaction {
        pages.forEach { queries.putPage(id.value, it.position.toLong(), it.path) }
        database.syncQueries.nudge(id.value)
    }

    /** The recipe stays as it is. Only the photographs of the page it came from go. */
    fun deletePages(id: RecipeId, now: Long) = database.transaction {
        queries.deletePagesOf(id.value)
        queries.touchRecipe(now, id.value)
    }

    fun cookCount(id: RecipeId): Int =
        queries.cookEntriesFor(id.value).executeAsList().size

    fun lastCooked(id: RecipeId): Long? =
        queries.cookEntriesFor(id.value).executeAsList().firstOrNull()?.cooked_at

    fun setImagePath(id: RecipeId, path: String) {
        queries.setImagePath(path, id.value)
    }

    fun ingredientsFor(id: RecipeId): List<IngredientLine> =
        queries.selectIngredientsForRecipe(id.value).executeAsList().map(::toLine)

    fun notesFor(id: RecipeId): List<SourceNote> =
        queries.selectNotesForRecipe(id.value).executeAsList().map {
            SourceNote(label = it.label, text = it.text)
        }

    fun stepsFor(id: RecipeId): List<Step> =
        queries.selectStepsForRecipe(id.value).executeAsList().map(::toStep)
}

private fun toLine(row: Ingredient_line) = IngredientLine(
    id = row.id,
    position = row.position.toInt(),
    rawText = row.raw_text,
    amendment = row.amendment,
    groupLabel = row.group_label,
    quantity = row.quantity_min?.let { QuantityRange(it, row.quantity_max ?: it) },
    unit = row.unit_canonical?.let { canonical ->
        MeasureUnit(
            canonical = canonical,
            system = row.unit_system.toUnitSystem(),
            alternate = row.unit_alt_canonical?.let { alt ->
                MeasureUnit(alt, row.unit_alt_system.toUnitSystem())
            },
        )
    },
    itemText = row.item_text,
    preparation = row.preparation,
    optional = row.optional == 1L,
    canonicalItemId = row.canonical_item_id,
    parseConfidence = row.parse_confidence.toFloat(),
    notLinkedTo = row.not_linked_to,
)

private fun toStep(row: StepRow) = Step(
    id = row.id,
    position = row.position.toInt(),
    sourceText = row.text,
    amendment = row.amendment,
    durationSeconds = row.duration_seconds?.toInt(),
    references = row.unresolved_refs
        ?.split(REF_SEPARATOR)
        ?.filter { it.isNotBlank() }
        ?: emptyList(),
)

/**
 * Reads a line that has not been read yet.
 *
 * Done here rather than at import so that no path can produce an unparsed line, which is
 * the mistake the step durations made: the parser existed, the tests passed, and every
 * recipe arrived without one because only one caller remembered to ask.
 */
private fun IngredientLine.parsedIfNeeded(): IngredientLine {
    if (parseConfidence > 0f) return this
    val read = parseIngredient(text)
    return copy(
        quantity = read.quantityMin?.let { QuantityRange(it, read.quantityMax ?: it) },
        unit = read.unit?.let { canonical ->
            MeasureUnit(
                canonical = canonical,
                system = read.unitSystem.toDomain(),
                alternate = read.altUnit?.let { MeasureUnit(it, read.altSystem.toDomain()) },
            )
        },
        itemText = read.item,
        preparation = read.preparation,
        optional = read.optional,
        parseConfidence = read.confidence,
    )
}

private fun UnitKind.toDomain(): UnitSystem = when (this) {
    UnitKind.METRIC -> UnitSystem.METRIC
    UnitKind.IMPERIAL -> UnitSystem.IMPERIAL
    UnitKind.COUNT -> UnitSystem.COUNT
    UnitKind.NONE -> UnitSystem.NONE
}

private fun String?.toUnitSystem(): UnitSystem =
    this?.let { runCatching { UnitSystem.valueOf(it) }.getOrNull() } ?: UnitSystem.NONE

private fun String.toSourceKind(): SourceKind =
    runCatching { SourceKind.valueOf(this) }.getOrDefault(SourceKind.MANUAL)

private fun String.toTier(): ExtractionTier =
    runCatching { ExtractionTier.valueOf(this) }.getOrDefault(ExtractionTier.HAND_WRITTEN)
