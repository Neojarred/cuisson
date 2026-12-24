package app.cuisson.android

import app.cuisson.data.libraryAsMarkdown
import java.util.Locale
import java.time.LocalDate
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import app.cuisson.data.ExportException
import app.cuisson.data.ExportProblem
import app.cuisson.data.RestoreReport
import app.cuisson.data.LibraryOrder
import app.cuisson.data.LibrarySearch
import app.cuisson.data.RecipeLinks
import app.cuisson.data.SearchResult
import app.cuisson.data.ordered
import app.cuisson.data.recipeAsPage
import app.cuisson.data.recipeAsText
import app.cuisson.domain.Recipe
import app.cuisson.text.MeasureSystem
import androidx.activity.compose.BackHandler
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import java.io.File
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.cuisson.data.CookRecord
import app.cuisson.domain.Cookbook
import app.cuisson.domain.RecipeId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

private enum class Tab { Recipes, Cookbooks, Shopping }

class MainActivity : ComponentActivity() {

    private var openId by mutableStateOf<RecipeId?>(null)

    /** How many times its written amount the open recipe is shown at, when opened from inside another. */
    private var opening by mutableStateOf<Double?>(null)

    /** The recipes a Sub-recipe was opened from, each with the amount it was showing, nearest last. */
    private var below by mutableStateOf(listOf<Pair<RecipeId, Double?>>())
    private var query by mutableStateOf("")
    private var tab by mutableStateOf(Tab.Recipes)
    private var openCookbookId by mutableStateOf<String?>(null)
    private var editing by mutableStateOf(false)
    private var inSettings by mutableStateOf(false)
    private var inSync by mutableStateOf(false)

    /** Set when something was asked for that Read-Only Mode does not do. */
    private var refused by mutableStateOf(false)

    /** A change made away from the screen, if changes are allowed. */
    private fun changing(change: suspend () -> Unit) = writing { Cuisson.background.launch { change() } }

    private fun writing(change: () -> Unit) {
        if (Cuisson.mayWrite(this)) change() else refused = true
    }
    private var order by mutableStateOf(LibraryOrder.RECENT)
    private var chosenTags by mutableStateOf(emptySet<String>())

    /** A file another app asked Cuisson to open, until the user says yes to it. */
    private var offered by mutableStateOf<Uri?>(null)

    private val askForNetwork = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        // A NAS reached through a VPN needs no permission, so a refusal is no reason not to try.
        Syncing.carryOn(this)
    }

    private fun askThenSync() {
        if (Syncing.mayReachHome(this)) Syncing.carryOn(this)
        else askForNetwork.launch(Syncing.LOCAL_NETWORK)
    }

    /** Opens or closes the editor. Sync keeps its hands off the recipe in between. */
    private fun edit(id: RecipeId?) {
        Syncing.editing = id
        editing = id != null
        if (id == null) Syncing.now(this)
    }

    override fun onStart() {
        super.onStart()
        Syncing.look(this)
        Syncing.now(this)
    }

    override fun onStop() {
        super.onStop()
        Syncing.now(this)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing && editing) Syncing.editing = null
    }

    private val pickPhoto = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri -> if (uri != null) openId?.let { keepPhoto(it, uri) } }

    /**
     * The system's own save and open dialogs, so an Export File can go to a folder, a USB
     * stick or a sync app without Cuisson knowing about any of them, and without a
     * storage permission.
     */
    private val exportTo = registerForActivityResult(
        // Not application/zip, although that is what it is: told that, Android's save dialog
        // "corrects" the name to .cuisson.zip.
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        uri?.let {
            val exports = Cuisson.exports(this)
            write(it) { readImage, out -> exports.exportTo(appVersion(), System.currentTimeMillis(), readImage, out) }
        }
    }

    private val textFilesTo = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        uri?.let {
            val recipes = Cuisson.repository(this)
            write(it) { readImage, out -> libraryAsMarkdown(recipes.all(), Locale.getDefault().language, readImage, out) }
        }
    }

    private val restoreFrom = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { restore(it) } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            // "Open it" from the import screen lands here when this activity was not already
            // running, so the recipe has to be read in both places.
            openFrom(intent)
        } else {
            openId = savedInstanceState.getString(STATE_RECIPE)?.let(::RecipeId)
            opening = savedInstanceState.getDouble(STATE_OPENING, Double.NaN).takeUnless { it.isNaN() }
            below = savedInstanceState.getStringArrayList(STATE_BELOW).orEmpty().map { entry ->
                RecipeId(entry.substringBefore(' ')) to entry.substringAfter(' ', "").toDoubleOrNull()
            }
            openCookbookId = savedInstanceState.getString(STATE_COOKBOOK)
            query = savedInstanceState.getString(STATE_QUERY).orEmpty()
            inSettings = savedInstanceState.getBoolean(STATE_SETTINGS)
            inSync = savedInstanceState.getBoolean(STATE_SYNC)
            order = LibraryOrder.entries
                .firstOrNull { it.name == savedInstanceState.getString(STATE_ORDER) } ?: LibraryOrder.RECENT
            chosenTags = savedInstanceState.getStringArrayList(STATE_TAGS).orEmpty().toSet()
            editing = savedInstanceState.getBoolean(STATE_EDITING)
            tab = savedInstanceState.getString(STATE_TAB)
                ?.let { name -> Tab.entries.firstOrNull { it.name == name } } ?: Tab.Recipes
        }
        Syncing.editing = openId.takeIf { editing }
        val repository = Cuisson.repository(this)
        val recipes = repository.observeAll()
        val cookbooks = repository.observeCookbooks()
        val shopping = Cuisson.shopping(this)
        val settings = Cuisson.settings(this)
        val measured = settings.observeMeasures()
        val cooked = repository.observeCookRecords()
        val shoppingLists = shopping.observeLists()
        // Ingredient names and aisles on a list follow the phone's language, since they
        // are what you read standing in the shop.
        val language = java.util.Locale.getDefault().language
        val search = LibrarySearch(language = language)

        Cuisson.background.launch { repository.backfill() }

        // Alarms do not survive a reboot, so a timer set before one would count down and
        // then say nothing. Anything still due is armed again here.
        KitchenTimer.revive(applicationContext)

        setContent {
            CuissonTheme {
              CompositionLocalProvider(LocalWriting provides ::writing) {
                if (refused) ReadOnlyNotice { refused = false }
                val library by recipes.collectAsStateWithLifecycle(emptyList())
                val shelf by cookbooks.collectAsStateWithLifecycle(emptyList())
                val lists by shoppingLists.collectAsStateWithLifecycle(emptyList())
                val open = library.firstOrNull { it.id == openId }
                // Worked out away from the screen: every title of the library goes through it.
                val links by produceState(RecipeLinks.of(emptyList()), library) {
                    value = withContext(Dispatchers.Default) { RecipeLinks.of(library) }
                }
                // Each recipe keeps its own place on the page, so a recipe opened from inside
                // another starts at its top and Back returns to where the reader was.
                val stateHolder = rememberSaveableStateHolder()
                // A recipe deleted from under the reader leaves nothing to go back up to. Not
                // before the library has loaded, or turning the phone would lose the way back.
                LaunchedEffect(open == null, library.isEmpty()) {
                    if (open == null && library.isNotEmpty()) { below = emptyList(); opening = null }
                }
                val openedCookbook = shelf.firstOrNull { it.id == openCookbookId }

                val measures by measured.collectAsStateWithLifecycle(remember { settings.measures() })
                val records by cooked.collectAsStateWithLifecycle(emptyMap())
                val allTags = remember(library) {
                    library.flatMap { it.tags }.distinctBy { it.lowercase() }.sortedBy { it.lowercase() }
                }
                // A tag that no recipe carries any more cannot go on hiding the rest.
                val narrowing = chosenTags.filter { it in allTags }.toSet()
                val result by produceState<SearchResult?>(null, library, query, records) {
                    value = if (query.isBlank()) null else withContext(Dispatchers.Default) {
                        synchronized(search) {
                            search.read(library)
                            search.search(query, records)
                        }
                    }
                }
                val found = result
                val shown = remember(library, found, query, order, records, narrowing) {
                    val base = if (query.isBlank() || found == null) library.ordered(order, records)
                    else found.hits.map { it.recipe }
                    base.filter { recipe -> narrowing.all { tag -> recipe.tags.any { it.equals(tag, true) } } }
                }

                offered?.let { uri ->
                    AlertDialog(
                        onDismissRequest = { offered = null },
                        title = { Text(words.addThese) },
                        text = {
                            Text(
                                words.addTheseHelp
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = { offered = null; writing { restore(uri, show = true) } }) { Text(words.add) }
                        },
                        dismissButton = {
                            TextButton(onClick = { offered = null }) { Text(words.cancel) }
                        },
                    )
                }

                val synced by Syncing.status.collectAsStateWithLifecycle()
                when {
                    inSync -> SyncScreen(
                        status = synced,
                        mayReachHome = Syncing.mayReachHome(this),
                        readOnly = !Cuisson.mayWrite(this),
                        onConnect = { address, user, password ->
                            if (Syncing.prepare(address, user, password)) askThenSync()
                        },
                        onSync = ::askThenSync,
                        onTrust = { Syncing.accept(this) },
                        onDistrust = Syncing::distrust,
                        onStop = { Syncing.stop(this) },
                        onBack = { inSync = false; Syncing.sawCopies() },
                    )

                    inSettings -> SettingsScreen(
                        measures = measures,
                        onMeasures = settings::setMeasures,
                        syncLine = synced.address?.let { address ->
                            synced.problem?.let { sentence(it, Syncing.mayReachHome(this)) } ?: words.syncedWith(readable(address))
                        },
                        onSync = { inSync = true },
                        onTextFiles = { textFilesTo.launch("cuisson-markdown-${LocalDate.now()}.zip") },
                        trialDaysLeft = Cuisson.trial(this).daysLeft(System.currentTimeMillis()),
                        version = appVersion(),
                        onBack = { inSettings = false },
                    )

                    open != null && editing -> EditRecipeScreen(
                        // Read afresh, because sync may have changed it since the list was drawn.
                        recipe = remember(open.id) { repository.find(open.id) ?: open },
                        links = links,
                        onSave = { edited ->
                            // What the editor does not show may have changed behind it, such as a
                            // picture that finished downloading.
                            val now = repository.find(open.id) ?: edited
                            repository.replace(
                                edited.copy(
                                    imagePath = now.imagePath, userImagePath = now.userImagePath, pagePhotos = now.pagePhotos,
                                    chapterId = now.chapterId, tags = now.tags,
                                )
                            )
                            edit(null)
                        },
                        onDelete = {
                            repository.delete(open.id)
                            ImageStore(applicationContext).delete(open.id.value)
                            edit(null)
                            openId = null
                        },
                        onCancel = { edit(null) },
                    )

                    open != null -> { stateHolder.SaveableStateProvider(open.id.value) {
                        val record by remember(open.id) { repository.observeCookRecord(open.id) }
                            .collectAsStateWithLifecycle(CookRecord(0, null))
                        val events by remember(open.id) { repository.observeTimeline(open.id) }
                            .collectAsStateWithLifecycle(emptyList())
                        RecipeScreen(
                        recipe = open,
                        measures = measures,
                        timeline = events,
                        onDescribeCook = { entry, rating, note ->
                            changing { repository.describeCook(entry, rating, note) }
                        },
                        onDeleteCook = { entry ->
                            changing { repository.deleteCook(entry) }
                        },
                        onWalkBack = { change ->
                            changing {
                                repository.walkBack(open.id, change, System.currentTimeMillis())
                            }
                        },
                        knownTags = allTags,
                        onSetTags = { tags ->
                            changing {
                                repository.setTags(open.id, tags, System.currentTimeMillis())
                            }
                        },
                        onPickPhoto = {
                            writing {
                                pickPhoto.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            }
                        },
                        onDeletePages = {
                            changing {
                                repository.deletePages(open.id, System.currentTimeMillis())
                                open.pagePhotos.forEach { File(it.path).delete() }
                            }
                        },
                        onRemovePhoto = {
                            changing {
                                repository.setUserImage(open.id, null, System.currentTimeMillis())
                                ImageStore(applicationContext).deleteOwn(open.id.value)
                            }
                        },
                        onShare = { how, factor -> share(open, how, factor, measures, language) },
                        cookCount = record.count,
                        lastCooked = record.lastCooked,
                        cookbooks = shelf,
                        chaptersOf = { repository.chaptersOf(it.id) },
                        onFile = { chapter ->
                            changing {
                                repository.fileRecipe(
                                    open.id,
                                    chapter.id,
                                    System.currentTimeMillis(),
                                )
                            }
                        },
                        onCook = { factor ->
                            CookModeActivity.start(this@MainActivity, open.id, factor)
                        },
                        onEdit = { writing { edit(open.id) } },
                        onOpenSource = { url ->
                            // No browser at all is rare but real, and must not crash.
                            runCatching {
                                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                            }
                        },
                        lists = lists,
                        onAddToList = { list, servings ->
                            Toast.makeText(this@MainActivity, words.addedTo(list.name), Toast.LENGTH_SHORT).show()
                            changing {
                                shopping.addRecipe(list.id, open.id, servings, System.currentTimeMillis())
                            }
                        },
                        onNewListWith = { name, servings ->
                            Toast.makeText(this@MainActivity, words.addedTo(name), Toast.LENGTH_SHORT).show()
                            val id = UUID.randomUUID().toString()
                            changing {
                                val now = System.currentTimeMillis()
                                shopping.createList(id, name, now)
                                shopping.addRecipe(id, open.id, servings, now)
                            }
                        },
                        onBack = {
                            val (parent, at) = below.lastOrNull() ?: (null to null)
                            below = below.dropLast(1)
                            openId = parent
                            opening = at
                        },
                        opening = opening,
                        linkOf = { line -> links.target(open, line) },
                        onOpenSubRecipe = { sub, batches, servings ->
                            val written = open.servings?.count
                            val here = if (written != null && written > 0 && servings != null) servings / written else opening
                            below = below + (open.id to here)
                            openId = sub.id
                            opening = batches
                        },
                        )
                    } }

                    openedCookbook != null -> {
                        val cookbook = openedCookbook
                        val chapters by remember(cookbook.id) {
                            repository.observeChapters(cookbook.id)
                        }.collectAsStateWithLifecycle(emptyList())
                        val here = chapters.map { it.id }.toSet()
                        CookbookScreen(
                            cookbook = cookbook,
                            chapters = chapters,
                            recipes = library.filter { it.chapterId in here },
                            onOpen = { openId = it.id },
                            onAddChapter = { name ->
                                changing {
                                    repository.addChapter(
                                        UUID.randomUUID().toString(),
                                        cookbook.id,
                                        name,
                                    )
                                }
                            },
                            onRenameChapter = { chapter, name ->
                                changing {
                                    repository.renameChapter(chapter.id, name)
                                }
                            },
                            onDeleteChapter = { chapter ->
                                changing {
                                    repository.deleteChapter(chapter.id, cookbook.id)
                                }
                            },
                            onRenameCookbook = { name ->
                                changing {
                                    repository.renameCookbook(cookbook.id, name)
                                }
                            },
                            onDeleteCookbook = {
                                openCookbookId = null
                                changing {
                                    repository.deleteCookbook(cookbook.id)
                                }
                            },
                            onBack = { openCookbookId = null },
                        )
                    }

                    else -> {
                        // Back leaves a search or another tab before it leaves the app.
                        BackHandler(enabled = tab != Tab.Recipes || query.isNotEmpty()) {
                            if (tab != Tab.Recipes) tab = Tab.Recipes else query = ""
                        }
                        Scaffold(
                        bottomBar = {
                            NavigationBar {
                                NavigationBarItem(
                                    selected = tab == Tab.Recipes,
                                    onClick = { tab = Tab.Recipes },
                                    icon = { Icon(RecipesIcon, contentDescription = null) },
                                    label = { Text(words.recipes) },
                                )
                                NavigationBarItem(
                                    selected = tab == Tab.Cookbooks,
                                    onClick = { tab = Tab.Cookbooks },
                                    icon = { Icon(CookbooksIcon, contentDescription = null) },
                                    label = { Text(words.cookbooks) },
                                )
                                NavigationBarItem(
                                    selected = tab == Tab.Shopping,
                                    onClick = { tab = Tab.Shopping },
                                    icon = { Icon(ShoppingIcon, contentDescription = null) },
                                    label = { Text(words.shopping) },
                                )
                            }
                        },
                    ) { inset ->
                        if (tab == Tab.Shopping) {
                            ShoppingTab(
                                shopping = shopping,
                                language = language,
                                modifier = Modifier.padding(bottom = inset.calculateBottomPadding()),
                                onOpenRecipe = { openId = it },
                            )
                        } else Body(
                            modifier = Modifier.padding(bottom = inset.calculateBottomPadding()),
                            tab = tab,
                            shown = shown,
                            total = library.size,
                            shelf = shelf,
                            query = query,
                            onQueryChange = { query = it },
                            onOpenRecipe = { openId = it.id },
                            onImport = {
                                writing { startActivity(Intent(this, ImportActivity::class.java)) }
                            },
                            onExport = { exportTo.launch("cuisson-${java.time.LocalDate.now()}.cuisson") },
                            onRestore = { writing { restoreFrom.launch(arrayOf("*/*")) } },
                            onOpenCookbook = { openCookbookId = it.id },
                            onCreateCookbook = { name ->
                                changing {
                                    repository.createCookbook(
                                        UUID.randomUUID().toString(),
                                        name,
                                        System.currentTimeMillis(),
                                    )
                                }
                            },
                            result = found.takeIf { query.isNotBlank() },
                            order = order,
                            onOrder = { order = it },
                            tags = allTags,
                            chosenTags = narrowing,
                            onToggleTag = { tag ->
                                chosenTags = if (tag in narrowing) narrowing - tag else narrowing + tag
                            },
                            onSettings = { inSettings = true },
                        )
                    }
                    }
                }
              }
            }
        }
    }

    @Composable
    private fun Body(
        modifier: Modifier,
        tab: Tab,
        shown: List<app.cuisson.domain.Recipe>,
        total: Int,
        shelf: List<Cookbook>,
        query: String,
        onQueryChange: (String) -> Unit,
        onOpenRecipe: (app.cuisson.domain.Recipe) -> Unit,
        onImport: () -> Unit,
        onExport: () -> Unit,
        onRestore: () -> Unit,
        onOpenCookbook: (Cookbook) -> Unit,
        onCreateCookbook: (String) -> Unit,
        result: SearchResult?,
        order: LibraryOrder,
        onOrder: (LibraryOrder) -> Unit,
        tags: List<String>,
        chosenTags: Set<String>,
        onToggleTag: (String) -> Unit,
        onSettings: () -> Unit,
    ) {
        androidx.compose.foundation.layout.Box(modifier) {
            when (tab) {
                Tab.Recipes -> RecipeListScreen(
                    recipes = shown,
                    query = query,
                    onQueryChange = onQueryChange,
                    total = total,
                    onOpen = onOpenRecipe,
                    onImport = onImport,
                    onExport = onExport,
                    onRestore = onRestore,
                    onSettings = onSettings,
                    result = result,
                    order = order,
                    onOrder = onOrder,
                    tags = tags,
                    chosenTags = chosenTags,
                    onToggleTag = onToggleTag,
                    readOnly = !Cuisson.mayWrite(this@MainActivity),
                )
                Tab.Cookbooks -> CookbooksScreen(
                    cookbooks = shelf,
                    onOpen = onOpenCookbook,
                    onCreate = onCreateCookbook,
                )
                Tab.Shopping -> Unit
            }
        }
    }

    /** Puts what [make] builds where the user said, and says how it went. */
    private fun write(uri: Uri, make: ((String) -> ByteArray?, (ByteArray) -> Unit) -> Unit) {
        val recipes = Cuisson.repository(this)
        Cuisson.background.launch {
            val message = runCatching {
                fun once() {
                    val stream = contentResolver.openOutputStream(uri, "wt") ?: error("no stream")
                    stream.buffered().use { out ->
                        make({ path -> File(path).takeIf { it.isFile }?.readBytes() }, out::write)
                    }
                }
                // Changing a picture in the middle of it spoils the file, so it is written again.
                try { once() } catch (e: IllegalStateException) { once() }
                words.exported(recipes.count().toInt())
            }.getOrElse { words.exportFailed }
            runOnUiThread { Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show() }
        }
    }

    /** Restoring never deletes anything, so it needs no confirmation beyond picking the file. */
    private fun keepPhoto(id: RecipeId, uri: Uri) {
        val images = ImageStore(applicationContext)
        val repository = Cuisson.repository(this)
        Cuisson.background.launch {
            val now = System.currentTimeMillis()
            val path = images.writeOwn(id.value, uri, now)
            if (path != null) repository.setUserImage(id, path, now)
            else runOnUiThread {
                Toast.makeText(this@MainActivity, words.pictureUnread, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun share(
        recipe: Recipe,
        how: ShareAs,
        factor: Double,
        measures: MeasureSystem,
        language: String,
    ) {
        val sharing = RecipeSharing(this)
        when (how) {
            ShareAs.TEXT -> sharing.text(recipe, recipeAsText(recipe, factor, measures, language))
            ShareAs.PRINT -> sharing.print(recipe) { photo ->
                recipeAsPage(recipe, factor, measures, language, photo)
            }
            ShareAs.FILE -> {
                val exports = Cuisson.exports(this)
                Cuisson.background.launch {
                    val bytes = exports.exportOne(recipe.id, appVersion(), System.currentTimeMillis()) { path ->
                        File(path).takeIf { it.isFile }?.readBytes()
                    } ?: return@launch
                    val file = sharing.keep(recipe, bytes)
                    runOnUiThread { sharing.file(recipe, file) }
                }
            }
        }
    }

    /** [show] opens the recipe afterwards, when the file held just one. */
    private fun restore(uri: Uri, show: Boolean = false) {
        val exports = Cuisson.exports(this)
        val images = ImageStore(applicationContext)
        Cuisson.background.launch {
            val message = try {
                val report = contentResolver.inPieces(uri, cacheDir) { file ->
                    if (!exports.isExport(file)) null
                    else exports.restore(
                        file,
                        readImage = { path -> File(path).takeIf { it.isFile }?.readBytes() },
                        writeImage = images::write,
                    )
                }
                if (report == null) {
                    // Another app's file, then. The import screen reads those, and says so
                    // when it cannot.
                    runOnUiThread {
                        startActivity(
                            Intent(Intent.ACTION_VIEW, uri, this@MainActivity, ImportActivity::class.java)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        )
                    }
                    return@launch
                }
                if (show) report.recipes.singleOrNull()?.let { runOnUiThread { openId = it } }
                words.restored(report.added, report.updated, report.keptAsCopies)
            } catch (e: ExportException) {
                when (e.problem) {
                    ExportProblem.NOT_AN_EXPORT -> words.notAnExport
                    ExportProblem.DAMAGED -> words.exportDamaged
                    ExportProblem.NEWER -> words.exportNewer
                }
            } catch (e: Exception) {
                words.fileUnread
            } catch (e: OutOfMemoryError) {
                words.fileTooLarge
            }
            runOnUiThread { Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show() }
        }
    }

    private fun appVersion(): String =
        runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull()
            ?: "unknown"

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openFrom(intent)
    }

    private fun openFrom(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) offered = intent.data
        val id = intent?.getStringExtra(EXTRA_OPEN_RECIPE) ?: return
        openId = RecipeId(id)
        below = emptyList()
        opening = null
        if (editing) edit(null)
    }

    /**
     * Where the reader was. Turning the phone rebuilds this activity, and so does coming back
     * to Cuisson after Android reclaimed its memory, which is what happens while something is
     * in the oven.
     */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_RECIPE, openId?.value)
        opening?.let { outState.putDouble(STATE_OPENING, it) }
        outState.putStringArrayList(STATE_BELOW, ArrayList(below.map { (id, at) -> "${id.value} ${at ?: ""}" }))
        outState.putString(STATE_COOKBOOK, openCookbookId)
        outState.putString(STATE_QUERY, query)
        outState.putBoolean(STATE_EDITING, editing)
        outState.putString(STATE_TAB, tab.name)
        outState.putBoolean(STATE_SETTINGS, inSettings)
        outState.putBoolean(STATE_SYNC, inSync)
        outState.putString(STATE_ORDER, order.name)
        outState.putStringArrayList(STATE_TAGS, ArrayList(chosenTags))
    }

    companion object {
        /** Set when arriving from the import screen to show a recipe already saved. */
        const val EXTRA_OPEN_RECIPE = "openRecipe"

        private const val STATE_RECIPE = "recipe"
        private const val STATE_OPENING = "opening"
        private const val STATE_BELOW = "below"
        private const val STATE_COOKBOOK = "cookbook"
        private const val STATE_QUERY = "query"
        private const val STATE_EDITING = "editing"
        private const val STATE_TAB = "tab"
        private const val STATE_SETTINGS = "settings"
        private const val STATE_SYNC = "sync"
        private const val STATE_ORDER = "order"
        private const val STATE_TAGS = "tags"
    }
}
