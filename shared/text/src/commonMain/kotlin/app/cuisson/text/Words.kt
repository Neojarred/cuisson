package app.cuisson.text

/**
 * Every sentence the interface says, in each language it speaks.
 *
 * Here rather than in Android's string files so that the iOS app says the same things, and so
 * that a sentence missing from one language fails the build. Counting is a function in each
 * language, because French treats zero as singular and English does not.
 */
interface Words {
    // Buttons and labels used all over.
    val add: String
    val back: String
    val cancel: String
    val close: String
    val create: String
    val delete: String
    val discard: String
    val edit: String
    val keepIt: String
    val name: String
    val remove: String
    val rename: String
    val save: String
    val share: String
    val ingredients: String
    val method: String
    val yourNote: String
    val recipes: String
    val cookbooks: String
    val shopping: String
    val empty: String
    val untitled: String
    fun recipeCount(count: Int): String
    fun servings(count: String): String
    val servingsUnit: String
    fun minutes(count: Int): String
    fun ingredientCount(count: Int): String
    fun deleteNamed(name: String): String

    // Library.
    val import: String
    val export: String
    val restore: String
    val settings: String
    val searchHint: String
    val clear: String
    val nothingMatches: String
    val nothingYet: String
    val nothingYetHelp: String
    val newestFirst: String
    val aToZ: String
    val quickestFirst: String
    val lastCooked: String
    fun savedCount(count: Int): String
    fun shownOf(shown: Int, total: Int): String
    fun usingMostOf(names: String): String
    fun orLess(minutes: Int): String
    val neverCooked: String
    fun without(names: String): String
    fun uses(count: Int, asked: Int): String
    val needsNothingElse: String
    fun alsoNeeds(names: List<String>, more: Int): String
    val needsReview: String

    // A recipe.
    val openOriginal: String
    val cook: String
    val addToList: String
    val fileIn: String
    val notInAChapter: String
    val hideAuthorNotes: String
    fun authorNotes(count: Int): String
    fun writtenBy(name: String?): String
    fun writtenFor(count: String): String
    val edited: String
    val optional: String

    /** Beside a line that stands for one of the user's recipes. */
    val aRecipe: String

    /** Read out for a line that opens one of the user's recipes. */
    fun opensRecipe(title: String): String

    /** In the editor, under a line that stands for a recipe. */
    fun standsFor(title: String): String
    val notThisRecipe: String

    /** Under a line the user said does not stand for a recipe it names. */
    fun doesNotStandFor(title: String): String
    val linkAgain: String

    /** On a list, where a recipe's ingredient comes from a recipe it is inside. */
    fun within(title: String): String
    fun refersTo(notes: String): String
    val today: String
    val yesterday: String
    fun cookedTimes(count: Int, last: String?): String
    fun timerFor(seconds: Int): String
    val tags: String
    val newTags: String
    val yourPhoto: String
    val changePhoto: String
    val removePhoto: String

    // Sharing.
    val asText: String
    val asTextDetail: String
    val print: String
    val printDetail: String
    val forCuisson: String
    val forCuissonDetail: String
    val staysHere: String

    // Timeline.
    val hideTimeline: String
    fun timeline(count: Int): String
    val rateOrNote: String
    val rateIt: String
    val added: String
    val changed: String
    fun cooked(rating: Int?): String
    fun cookedOn(day: String): String
    fun andMore(count: Int): String
    val goBack: String
    fun changedName(text: String): String
    fun changedServings(text: String): String
    fun changedMinutes(text: String): String
    fun changedNote(text: String): String
    val howDidItGo: String
    val removeFromTimeline: String

    // Editing.
    fun publishedAs(text: String): String
    val servingsField: String
    val servingsCalled: String
    val minutesField: String
    val ingredient: String
    val addIngredient: String
    val step: String
    val addStep: String
    val noteHint: String
    fun authorNotesStay(count: Int): String
    val deleteRecipe: String
    val deleteRecipeHelp: String
    val sectionHint: String
    val section: String
    val up: String
    val down: String
    val revert: String

    // Cookbooks.
    val newShort: String
    val newCookbook: String
    val renameCookbook: String
    val deleteCookbook: String
    fun moveToUnfiled(count: Int): String
    val unfiled: String
    val newChapter: String
    val renameChapter: String
    fun removeNamed(name: String): String
    fun staysIn(cookbook: String): String
    val nothingFiled: String

    // Shopping.
    val noListYet: String
    val newList: String
    val renameList: String
    val yourLists: String
    val archivedLists: String
    val archived: String
    val archive: String
    val bringBack: String
    val showAll: String
    val hideTicked: String
    val deleteListHelp: String
    val whichAisle: String
    val recipesOnList: String
    val noRecipesOnList: String
    val addYourself: String
    val noRecipes: String
    val setByYou: String
    val you: String
    fun addsUpTo(amount: String): String
    fun addsUpToHelp(amount: String): String
    val amount: String
    val sameAs: String
    val aisle: String
    val automatic: String
    fun isSameAs(name: String): String
    val search: String
    val addToAList: String
    fun atServings(count: String): String
    fun addedTo(list: String): String

    // Importing.
    val importRecipe: String
    val recipeAddress: String
    val pasteInstead: String
    val openFile: String
    val shareHint: String
    val typeOrPaste: String
    val title: String
    val ingredientsAndMethod: String
    val pasteHelp: String
    val next: String
    val readingFile: String
    val refused: String
    fun refusedHelp(status: Int): String
    val noNetwork: String
    val noNetworkHelp: String
    val openSettings: String
    val didNotWork: String
    val alreadyHave: String
    val alreadyHaveHelp: String
    val openIt: String
    val saveSecond: String
    fun recipesInFile(count: Int): String
    val chooseAll: String
    val chooseNone: String
    val alreadyHere: String
    fun saveCount(count: Int): String
    fun savedRecipes(count: Int): String
    val saved: String
    fun ingredientsAndSteps(ingredients: Int, steps: Int): String
    val noIngredientsFound: String
    val noMethodFound: String
    val noTitleFound: String
    val pageTextOnly: String
    val missingNotes: String
    val servingsUnread: String
    val timingsUnread: String
    val fromSiteData: String
    val fromPage: String
    val fromModel: String
    val fromPageText: String
    val fromCaption: String
    val fromPhoto: String

    // Printed pages.
    val photographPage: String
    val choosePages: String
    val pagesToRead: String
    val pagesHelp: String
    fun pageNumber(number: Int): String
    val photographNext: String
    val addPhotos: String
    val movePageUp: String
    val removePage: String
    val readPages: String
    val readingPages: String
    val nothingOnPage: String
    fun photosUnread(count: Int): String
    fun tooManyPages(most: Int): String
    val addingPages: String
    val savingPages: String
    val noRoom: String
    val poorPhoto: String
    val noCamera: String
    fun hardToRead(lines: Int): String
    val checkThis: String
    fun seePages(count: Int): String
    val deletePages: String
    val deletePagesHelp: String
    val typedIn: String
    val notARecipe: String
    val fileTooLarge: String
    val noRecipeInFile: String

    // Export and restore.
    val addThese: String
    val addTheseHelp: String
    fun exported(count: Int): String
    val exportFailed: String
    val notesFromAuthor: String
    val readOnly: String
    val readOnlyHelp: String
    fun trialLeft(days: Int): String
    val textFiles: String
    val textFilesHelp: String
    val saveTextFiles: String
    val pictureUnread: String
    val fileUnread: String
    val notAnExport: String
    val exportDamaged: String
    val exportNewer: String
    fun restored(added: Int, updated: Int, copies: Int): String

    // Cooking.
    val noSteps: String
    fun stepOf(step: Int, total: Int): String
    fun partOf(part: Int, total: Int): String
    fun timerLabel(recipe: String, step: Int): String
    fun note(label: String?): String
    val cookedIt: String

    /** A Cook Mode card for a recipe inside the one being cooked. */
    val beforeYouStart: String
    val makeThisFirst: String

    /** Ends Cook Mode for a recipe opened from inside another. */
    fun backTo(title: String): String
    val start: String
    val stop: String
    val mayBeLate: String
    val addedToRecord: String
    val timerFinished: String
    val timeIsUp: String
    val timersRunning: String
    val timersRunningHelp: String
    val timersDone: String
    val timersDoneHelp: String

    // Settings.
    val measures: String
    val measuresHelp: String
    val metric: String
    val metricDetail: String
    val imperial: String
    val imperialDetail: String
    val asWritten: String
    val asWrittenDetail: String
    fun about(version: String): String

    // Sync.
    val sync: String
    val syncHelp: String
    val setUpSync: String
    val syncDetails: String
    val nasAddress: String
    val nasAddressHelp: String
    val nasUser: String
    val nasPassword: String
    val connect: String
    val connecting: String
    val passwordInTheOpen: String
    val networkWillBeAsked: String
    val isThisYourNas: String
    fun certificateUnknown(fingerprint: String): String
    fun certificateChanged(fingerprint: String): String
    val trustIt: String
    fun syncedWith(address: String): String
    fun lastSynced(time: String): String
    val neverSynced: String
    val syncing: String
    val syncNow: String
    val stopSyncing: String
    val stopSyncingHelp: String
    fun keptBoth(count: Int): String
    val syncSendsOnly: String
    val notAnAddress: String
    val nasRefused: String
    val nasNotAllowed: String
    val nasNoFolder: String
    val nasNotWebDav: String
    val nasFull: String
    val nasTooLarge: String
    val nasNoHttps: String
    fun picturesTooLarge(count: Int): String
    val nasBusy: String
    val nasMoved: String
    val nasUntrusted: String
    val nasUnreachable: String
    val nasNetworkNotAllowed: String
    val nasExposed: String
    val nasAnotherFolder: String
    val nasNewer: String
    val nasDamaged: String
    val syncFailed: String

    companion object {
        /** French where the phone is in French, and English everywhere else. */
        fun of(language: String): Words = if (language == "fr") French else English
    }
}

private fun String.sentenceCase() = replaceFirstChar { it.uppercase() }

private object English : Words {
    private fun many(count: Int, one: String, more: String = one + "s") =
        "$count ${if (count == 1) one else more}"

    override val add = "Add"
    override val back = "Back"
    override val cancel = "Cancel"
    override val close = "Close"
    override val create = "Create"
    override val delete = "Delete"
    override val discard = "Discard"
    override val edit = "Edit"
    override val keepIt = "Keep it"
    override val name = "Name"
    override val remove = "Remove"
    override val rename = "Rename"
    override val save = "Save"
    override val share = "Share"
    override val ingredients = "Ingredients"
    override val method = "Method"
    override val yourNote = "Your note"
    override val recipes = "Recipes"
    override val cookbooks = "Cookbooks"
    override val shopping = "Shopping"
    override val empty = "empty"
    override val untitled = "Untitled recipe"
    override fun recipeCount(count: Int) = many(count, "recipe")
    override fun servings(count: String) = if (count == "1") "1 serving" else "$count servings"
    override val servingsUnit = "servings"
    override fun minutes(count: Int) = "$count min"
    override fun ingredientCount(count: Int) = many(count, "ingredient")
    override fun deleteNamed(name: String) = "Delete $name?"

    override val import = "Import"
    override val export = "Export"
    override val restore = "Restore"
    override val settings = "Settings"
    override val searchHint = "Search recipes and ingredients"
    override val clear = "Clear"
    override val nothingMatches = "Nothing matches that."
    override val nothingYet = "Nothing here yet."
    override val nothingYetHelp =
        "Share a recipe link to Cuisson from any app, or press Import and paste one."
    override val newestFirst = "Newest first"
    override val aToZ = "A to Z"
    override val quickestFirst = "Quickest first"
    override val lastCooked = "Last cooked"
    override fun savedCount(count: Int) = "$count saved"
    override fun shownOf(shown: Int, total: Int) = "$shown of $total"
    override fun usingMostOf(names: String) = "Using the most of $names"
    override fun orLess(minutes: Int) = "$minutes min or less"
    override val neverCooked = "Never cooked"
    override fun without(names: String) = "Without $names"
    override fun uses(count: Int, asked: Int) = "Uses $count of $asked"
    override val needsNothingElse = "Needs nothing else"
    override fun alsoNeeds(names: List<String>, more: Int) =
        "Also needs: ${names.joinToString(", ")}" + if (more > 0) " and $more more" else ""
    override val needsReview = "needs review"

    override val openOriginal = "Open the original page"
    override val cook = "Cook"
    override val addToList = "Add to list"
    override val fileIn = "File in"
    override val notInAChapter = "Not in a chapter"
    override val hideAuthorNotes = "Hide the author's notes"
    override fun authorNotes(count: Int) = "Notes from the author · $count"
    override fun writtenBy(name: String?) = "Written by ${name ?: "the author"}."
    override fun writtenFor(count: String) = "written for $count"
    override val edited = "edited"
    override val optional = "optional"
    override val aRecipe = "recipe"
    override fun opensRecipe(title: String) = "Open the recipe $title"
    override fun standsFor(title: String) = "Stands for your recipe $title"
    override val notThisRecipe = "Not this recipe"
    override fun doesNotStandFor(title: String) = "Not linked to your recipe $title"
    override val linkAgain = "Link it again"
    override fun within(title: String) = "in $title"
    override fun refersTo(notes: String) = "refers to $notes, not captured"
    override val today = "today"
    override val yesterday = "yesterday"
    override fun cookedTimes(count: Int, last: String?) =
        (if (count == 1) "Cooked once" else "Cooked $count times") + (last?.let { " · last $it" } ?: "")
    override fun timerFor(seconds: Int) = when {
        seconds < 60 -> "$seconds sec timer"
        seconds < 3600 -> "${seconds / 60} min timer"
        seconds % 3600 == 0 -> "${seconds / 3600} h timer"
        else -> "${seconds / 3600} h ${seconds % 3600 / 60} timer"
    }
    override val tags = "Tags"
    override val newTags = "New tags, separated by commas"
    override val yourPhoto = "Your photo"
    override val changePhoto = "Change photo"
    override val removePhoto = "Remove photo"

    override val asText = "As text"
    override val asTextDetail = "For a message or an email"
    override val print = "Print or save as PDF"
    override val printDetail = "With your photo, if you took one"
    override val forCuisson = "For another Cuisson"
    override val forCuissonDetail = "A file their app opens"
    override val staysHere = "The author's photo and notes, and your own note, stay on this phone."

    override val hideTimeline = "Hide the timeline"
    override fun timeline(count: Int) = "Timeline · $count"
    override val rateOrNote = "Rate or add a note"
    override val rateIt = "Rate it or add a note"
    override val added = "Added"
    override val changed = "Changed"
    override fun cooked(rating: Int?) = "Cooked" + (rating?.let { " · $it out of 5" } ?: "")
    override fun cookedOn(day: String) = "Cooked $day"
    override fun andMore(count: Int) = "and $count more"
    override val goBack = "Go back to before this"
    override fun changedName(text: String) = "Name: $text"
    override fun changedServings(text: String) = "Servings: $text"
    override fun changedMinutes(text: String) = "Minutes: $text"
    override fun changedNote(text: String) = "Your note: $text"
    override val howDidItGo = "How did it go?"
    override val removeFromTimeline = "Remove from the timeline"

    override fun publishedAs(text: String) = "Published as: $text"
    override val servingsField = "Servings"
    override val servingsCalled = "Called"
    override val minutesField = "Minutes"
    override val ingredient = "Ingredient"
    override val addIngredient = "Add an ingredient"
    override val step = "Step"
    override val addStep = "Add a step"
    override val noteHint = "Anything you want to remember"
    override fun authorNotesStay(count: Int) =
        if (count == 1) "The note from the author stays as they wrote it and is not edited here."
        else "The $count notes from the author stay as they wrote them and are not edited here."
    override val deleteRecipe = "Delete this recipe"
    override val deleteRecipeHelp = "This removes it from your library. It cannot be undone."
    override val sectionHint = "Section, such as For the sauce"
    override val section = "Section"
    override val up = "Up"
    override val down = "Down"
    override val revert = "Revert"

    override val newShort = "New"
    override val newCookbook = "New cookbook"
    override val renameCookbook = "Rename cookbook"
    override val deleteCookbook = "Delete this cookbook"
    override fun moveToUnfiled(count: Int) = when (count) {
        0 -> "There are no recipes in it."
        1 -> "The recipe in it moves to Unfiled. Nothing is deleted."
        else -> "The $count recipes in it move to Unfiled. Nothing is deleted."
    }
    override val unfiled = "Unfiled"
    override val newChapter = "New chapter"
    override val renameChapter = "Rename chapter"
    override fun removeNamed(name: String) = "Remove $name?"
    override fun staysIn(cookbook: String) = "The recipes in it stay in $cookbook."
    override val nothingFiled =
        "Nothing filed here yet. File a recipe from the recipe itself, using File in."

    override val noListYet =
        "No shopping list yet. Make one here, then add recipes to it from the recipe itself."
    override val newList = "New list"
    override val renameList = "Rename list"
    override val yourLists = "Your lists"
    override val archivedLists = "Archived lists"
    override val archived = "Archived"
    override val archive = "Archive"
    override val bringBack = "Bring back"
    override val showAll = "Show all"
    override val hideTicked = "Hide what I've got"
    override val deleteListHelp = "The list goes. The recipes on it stay in your library."
    override val whichAisle = "Which aisle?"
    override val recipesOnList = "Recipes on this list"
    override val noRecipesOnList = "None yet. Open a recipe and use Add to list."
    override val addYourself = "Add something yourself"
    override val noRecipes = "no recipes"
    override val setByYou = "set by you"
    override val you = "You"
    override fun addsUpTo(amount: String) = "The recipes add up to $amount."
    override fun addsUpToHelp(amount: String) =
        "The recipes add up to $amount. Your figure stays until something changes this item."
    override val amount = "Amount"
    override val sameAs = "Same as…"
    override val aisle = "Aisle…"
    override val automatic = "Automatic"
    override fun isSameAs(name: String) = "$name is the same as"
    override val search = "Search"
    override val addToAList = "Add to a list"
    override fun atServings(count: String) = "At ${servings(count)}."
    override fun addedTo(list: String) = "Added to $list"

    override val importRecipe = "Import a recipe"
    override val recipeAddress = "Recipe address"
    override val pasteInstead = "Paste or type the recipe instead"
    override val openFile = "Open a file from another app"
    override val shareHint =
        "You can also share a link to Cuisson from your browser, which is usually quicker."
    override val typeOrPaste = "Type or paste a recipe"
    override val title = "Title"
    override val ingredientsAndMethod = "Ingredients and method"
    override val pasteHelp = "Paste it however it is written. Headings help but are not needed."
    override val next = "Continue"
    override val readingFile = "Reading the file"
    override val refused = "That site refused us"
    override fun refusedHelp(status: Int) =
        "It answered $status rather than sending the page. This is the site's decision and " +
            "nothing you can change. Copying the recipe text and pasting it will still work."
    override val noNetwork = "Cuisson could not reach the network"
    override val noNetworkHelp =
        "The request never got as far as a server. Either this device is offline, or Cuisson " +
            "has been denied the network: some Android systems let you decide that for each " +
            "app, and it can be switched off without you noticing."
    override val openSettings = "Open settings"
    override val didNotWork = "That did not work"
    override val alreadyHave = "You already have this"
    override val alreadyHaveHelp = "Saved from the same address."
    override val openIt = "Open it"
    override val saveSecond = "Save a second copy"
    override fun recipesInFile(count: Int) = "${recipeCount(count)} in this file"
    override val chooseAll = "Choose all"
    override val chooseNone = "Choose none"
    override val alreadyHere = "Already in Cuisson"
    override fun saveCount(count: Int) = "Save $count"
    override fun savedRecipes(count: Int) = if (count == 1) saved else "Saved $count recipes"
    override val saved = "Saved"
    override fun ingredientsAndSteps(ingredients: Int, steps: Int) =
        "${ingredientCount(ingredients)} · ${many(steps, "step")}"
    override val noIngredientsFound = "No ingredients were found."
    override val noMethodFound = "No method was found."
    override val noTitleFound = "No title was found."
    override val pageTextOnly =
        "No recipe markup on this page. The text is here so you can salvage it, but nothing " +
            "has been understood."
    override val missingNotes =
        "This recipe refers to notes that were not part of the recipe data. Check the " +
            "original page before cooking."
    override val servingsUnread = "The serving count could not be read."
    override val timingsUnread = "The timings could not be read."
    override val fromSiteData = "from the site's own recipe data"
    override val fromPage = "read from the page"
    override val fromModel = "assembled by a model"
    override val fromPageText = "page text only"
    override val fromCaption = "from the caption"
    override val fromPhoto = "read from a photo"

    override val photographPage = "Take a photo of a cookbook page"
    override val choosePages = "Choose photos of a cookbook page"
    override val pagesToRead = "Pages to read"
    override val pagesHelp =
        "If the recipe runs over several pages, add them in order. Photos are read on this " +
            "phone and sent nowhere."
    override fun pageNumber(number: Int) = "Page $number"
    override val photographNext = "Photograph the next page"
    override val addPhotos = "Add photos"
    override val movePageUp = "Move up"
    override val removePage = "Remove"
    override val readPages = "Read the recipe"
    override val readingPages = "Reading the pages"
    override val nothingOnPage =
        "No text could be read in the photo. Try again from closer, with more light and the page as flat as it goes."
    override fun photosUnread(count: Int) =
        if (count == 1) "The photo could not be opened." else "$count photos could not be opened."
    override fun tooManyPages(most: Int) = "A recipe can have $most pages. The other photos were left out."
    override val addingPages = "Adding the photos..."
    override val savingPages = "Saving the recipe and its pages..."
    override val poorPhoto =
        "The photo was hard to read, so lines may be missing. Compare the recipe with the page, or take the photo again in better light."
    override val noRoom = "The recipe could not be saved. The phone may be full."
    override val noCamera = "No camera app opened. You can still choose a photo you already have."
    override fun hardToRead(lines: Int) =
        if (lines == 1) "One line was hard to read. Check it against the page."
        else "$lines lines were hard to read. Check them against the page."
    override val checkThis = "Check this"
    override fun seePages(count: Int) = if (count == 1) "See the page" else "See the pages"
    override val deletePages = "Delete the photos"
    override val deletePagesHelp = "The recipe stays. Only the photos of its pages are deleted, and they cannot be brought back."
    override val typedIn = "typed in"
    override val notARecipe = "That could not be read as a recipe."
    override val fileTooLarge =
        "That file is too large for this phone to open in one go. Export fewer recipes at a " +
            "time from the other app."
    override val noRecipeInFile =
        "There is no recipe in that file that Cuisson can read. It opens exports from " +
            "Paprika, Mela, Mealie, Tandoor and Nextcloud Cookbook, and saved web pages."

    override val addThese = "Add these recipes?"
    override val addTheseHelp =
        "Cuisson will add what is in this file to your recipes. Nothing you have is replaced " +
            "or removed."
    override fun exported(count: Int) = "Exported ${recipeCount(count)}."
    override val exportFailed = "The export file could not be written."
    override val notesFromAuthor = "Notes from the author"
    override val readOnly = "Cuisson is read-only"
    override val readOnlyHelp =
        "Your seven-day trial is over. Everything you saved is still here to read, cook from and " +
            "export. Buying Cuisson once lets you add and change things again."
    override fun trialLeft(days: Int) =
        if (days == 1) "Last day of your trial." else "$days days left in your trial."
    override val textFiles = "Your recipes as text"
    override val textFilesHelp =
        "One Markdown file per recipe, with its pictures, in a zip any computer opens. " +
            "Cuisson can't read them back. Export makes the file for that."
    override val saveTextFiles = "Save as Markdown"
    override val pictureUnread = "That picture could not be read."
    override val fileUnread = "That file could not be opened."
    override val notAnExport = "This file is not a Cuisson export file."
    override val exportDamaged =
        "This export file is damaged, so nothing was restored from it."
    override val exportNewer =
        "This export file was made by a newer version of Cuisson. Update the app to restore it."
    override fun restored(added: Int, updated: Int, copies: Int): String {
        val parts = listOfNotNull(
            "$added added".takeIf { added > 0 },
            "$updated updated".takeIf { updated > 0 },
            (if (copies == 1) "1 kept as a copy" else "$copies kept as copies").takeIf { copies > 0 },
        )
        return if (parts.isEmpty()) "Nothing new: everything in that file is already here."
        else "Restored. ${parts.joinToString(", ")}."
    }

    override val noSteps = "No steps"
    override fun stepOf(step: Int, total: Int) = "Step $step of $total"
    override fun partOf(part: Int, total: Int) = "Part $part of $total"
    override fun timerLabel(recipe: String, step: Int) = "$recipe, step $step"
    override fun note(label: String?) = "Note ${label.orEmpty()}".trim()
    override val cookedIt = "I cooked it"
    override val beforeYouStart = "Before you start"
    override val makeThisFirst = "Make this recipe first."
    override fun backTo(title: String) = "Back to $title"
    override val start = "Start"
    override val stop = "Stop"
    override val mayBeLate = "Android may hold this back by a few minutes. Allow exact alarms"
    override val addedToRecord = "Added to your cooking record"
    override val timerFinished = "Timer finished"
    override val timeIsUp = "Time is up."
    override val timersRunning = "Timers running"
    override val timersRunningHelp = "The countdown while a timer is running."
    override val timersDone = "Timers finished"
    override val timersDoneHelp = "The alert when a timer reaches zero."

    override val measures = "Measures"
    override val measuresHelp =
        "Recipes keep what their author wrote. This only changes how they are shown."
    override val metric = "Metric"
    override val metricDetail = "Grams, millilitres, °C"
    override val imperial = "Imperial"
    override val imperialDetail = "Ounces, cups, °F"
    override val asWritten = "As written"
    override val asWrittenDetail = "Whatever the recipe says"
    override fun about(version: String) = "Cuisson $version. Free software under the GPLv3."

    override val sync = "Sync with your NAS"
    override val syncHelp =
        "Keeps the same recipes on several phones through a folder on your own NAS. " +
            "Cuisson has no server, so nothing goes anywhere else."
    override val setUpSync = "Set up"
    override val syncDetails = "Details"
    override val nasAddress = "Address of the folder"
    override val nasAddressHelp =
        "The WebDAV address, ending with a folder that already exists. On a Synology it usually " +
            "looks like https://my-nas:5006/recipes. WebDAV has to be turned on in the NAS first."
    override val nasUser = "User name"
    override val nasPassword = "Password"
    override val connect = "Connect"
    override val connecting = "Connecting…"
    override val passwordInTheOpen =
        "This address starts with http, so anyone on the same network could read your password. " +
            "Use https if your NAS offers it."
    override val networkWillBeAsked =
        "Android will now ask about finding nearby devices and their position. That is its general wording " +
            "for anything on your network. Cuisson only talks to your NAS."
    override val isThisYourNas = "Is this your NAS?"
    override fun certificateUnknown(fingerprint: String) =
        "This phone can't check who is answering. That is normal for a NAS at home, which signs its " +
            "own certificate. If you want to be sure, compare this fingerprint with the one in your " +
            "NAS settings.\n\n$fingerprint"
    override fun certificateChanged(fingerprint: String) =
        "It shows a different certificate from last time. NAS certificates are renewed now and then, " +
            "but someone else answering in its place would look the same. Compare this fingerprint " +
            "with the one in your NAS settings before you accept.\n\n$fingerprint"
    override val trustIt = "It is mine"
    override fun syncedWith(address: String) = "Connected to $address"
    override fun lastSynced(time: String) = "Last synced $time"
    override val neverSynced = "Not synced yet"
    override val syncing = "Syncing…"
    override val syncNow = "Sync now"
    override val stopSyncing = "Stop syncing"
    override val stopSyncingHelp = "Your recipes stay on this phone and on the NAS."
    override fun keptBoth(count: Int) =
        if (count == 1) "One recipe had been changed on two devices. Your library has both, the older one marked (copy)."
        else "$count recipes had been changed on two devices. Your library has both of each, the older one marked (copy)."
    override val syncSendsOnly =
        "Cuisson is read-only, so your recipes are still sent to the NAS but nothing new comes from it."
    override val notAnAddress = "That isn't an address Cuisson can use."
    override val nasRefused = "The NAS didn't accept this name and password."
    override val nasNotAllowed = "This user isn't allowed to write in this folder. Check its permissions on the NAS."
    override val nasNoFolder = "There is no such folder at this address. Create it on the NAS first, and check capital letters."
    override val nasNotWebDav = "Something answers at this address, but it isn't WebDAV. Check the port, and that WebDAV is turned on."
    override val nasFull = "The NAS has no room left."
    override val nasTooLarge = "The NAS refuses files this large. Its WebDAV settings have a limit you can raise."
    override val nasNoHttps = "The NAS didn't answer in https. This may be its http port. If it was just starting up, try again."
    override fun picturesTooLarge(count: Int) =
        (if (count == 1) "One picture is larger than your NAS accepts, so it stays on this phone."
        else "$count pictures are larger than your NAS accepts, so they stay on this phone.") +
            " The recipes were sent. Raising the file size limit in the NAS's WebDAV settings fixes it."
    override val nasBusy = "The NAS is busy. Cuisson will try again later."
    override val nasMoved = "The NAS now answers at another address. Set it up again."
    override val nasUntrusted = "The NAS shows a certificate this phone doesn't know."
    override val nasUnreachable = "Your NAS didn't answer. It may be off or asleep, or this phone may be on another network."
    override val nasNetworkNotAllowed =
        "Cuisson isn't allowed to reach devices on your network. Allow Nearby devices for Cuisson in the phone's settings."
    override val nasExposed =
        "This address is on the internet and starts with http, so your password would travel in the open. Use https."
    override val nasAnotherFolder =
        "The folder is there but Cuisson's files aren't. A disk may not be mounted. Nothing was changed on this phone."
    override val nasNewer = "Another device uses a newer Cuisson. Update this one to go on syncing."
    override val nasDamaged = "The NAS didn't keep what was written to it. Cuisson will try again later."
    override val syncFailed = "Syncing didn't work. Cuisson will try again later."
}

/** A no-break space goes before ? ! : ; and inside quotes, as French typesetting asks. */
private const val NB = "\u00a0"

private object French : Words {
    private fun many(count: Int, one: String, more: String = one + "s") =
        "$count ${if (count < 2) one else more}"

    override val add = "Ajouter"
    override val back = "Retour"
    override val cancel = "Annuler"
    override val close = "Fermer"
    override val create = "Créer"
    override val delete = "Supprimer"
    override val discard = "Abandonner"
    override val edit = "Modifier"
    override val keepIt = "Garder"
    override val name = "Nom"
    override val remove = "Retirer"
    override val rename = "Renommer"
    override val save = "Enregistrer"
    override val share = "Partager"
    override val ingredients = "Ingrédients"
    override val method = "Préparation"
    override val yourNote = "Votre note"
    override val recipes = "Recettes"
    override val cookbooks = "Livres"
    override val shopping = "Courses"
    override val empty = "vide"
    override val untitled = "Recette sans titre"
    override fun recipeCount(count: Int) = many(count, "recette")
    override fun servings(count: String) =
        if (count.substringBefore('.').let { it == "0" || it == "1" }) "$count portion" else "$count portions"
    override val servingsUnit = "portions"
    override fun minutes(count: Int) = "$count min"
    override fun ingredientCount(count: Int) = many(count, "ingrédient")
    override fun deleteNamed(name: String) = "Supprimer «$NB$name$NB»$NB?"

    override val import = "Importer"
    override val export = "Exporter"
    override val restore = "Restaurer"
    override val settings = "Réglages"
    override val searchHint = "Chercher une recette, un ingrédient"
    override val clear = "Effacer"
    override val nothingMatches = "Aucune recette ne correspond."
    override val nothingYet = "Rien ici pour l'instant."
    override val nothingYetHelp =
        "Partagez le lien d'une recette vers Cuisson depuis n'importe quelle application, ou " +
            "touchez Importer pour en coller un."
    override val newestFirst = "Récentes d'abord"
    override val aToZ = "De A à Z"
    override val quickestFirst = "Rapides d'abord"
    override val lastCooked = "Dernières cuisinées"
    override fun savedCount(count: Int) = many(count, "recette")
    override fun shownOf(shown: Int, total: Int) = "$shown sur $total"
    override fun usingMostOf(names: String) = "Qui utilisent le plus$NB: $names"
    override fun orLess(minutes: Int) = "$minutes min ou moins"
    override val neverCooked = "Jamais cuisinées"
    override fun without(names: String) = "Sans $names"
    override fun uses(count: Int, asked: Int) = "En utilise $count sur $asked"
    override val needsNothingElse = "Ne demande rien d'autre"
    override fun alsoNeeds(names: List<String>, more: Int) =
        "Il faut aussi$NB: ${names.joinToString(", ")}" + if (more > 0) " et $more de plus" else ""
    override val needsReview = "à vérifier"

    override val openOriginal = "Ouvrir la page d'origine"
    override val cook = "Cuisiner"
    override val addToList = "Courses"
    override val fileIn = "Classer"
    override val notInAChapter = "Hors chapitre"
    override val hideAuthorNotes = "Masquer les notes de l'auteur"
    override fun authorNotes(count: Int) = "Notes de l'auteur · $count"
    override fun writtenBy(name: String?) = "Source$NB: ${name ?: "l'auteur de la recette"}."
    override fun writtenFor(count: String) = "prévue pour $count"
    override val edited = "modifié"
    override val optional = "facultatif"
    override val aRecipe = "recette"
    override fun opensRecipe(title: String) = "Ouvrir la recette $title"
    override fun standsFor(title: String) = "Renvoie à votre recette $title"
    override val notThisRecipe = "Pas cette recette"
    override fun doesNotStandFor(title: String) = "Sans lien avec votre recette $title"
    override val linkAgain = "Relier à nouveau"
    override fun within(title: String) = "dans $title"
    override fun refersTo(notes: String) = "renvoie à $notes, non récupérée"
    override val today = "aujourd'hui"
    override val yesterday = "hier"
    override fun cookedTimes(count: Int, last: String?) =
        "Cuisinée $count fois" + (last?.let { " · la dernière$NB: $it" } ?: "")
    override fun timerFor(seconds: Int) = "minuteur " + when {
        seconds < 60 -> "$seconds s"
        seconds < 3600 -> "${seconds / 60} min"
        seconds % 3600 == 0 -> "${seconds / 3600} h"
        else -> "${seconds / 3600} h ${(seconds % 3600 / 60).toString().padStart(2, '0')}"
    }
    override val tags = "Étiquettes"
    override val newTags = "Nouvelles étiquettes, séparées par des virgules"
    override val yourPhoto = "Votre photo"
    override val changePhoto = "Changer la photo"
    override val removePhoto = "Retirer la photo"

    override val asText = "En texte"
    override val asTextDetail = "Pour un message ou un e-mail"
    override val print = "Imprimer ou enregistrer en PDF"
    override val printDetail = "Avec votre photo, si vous en avez pris une"
    override val forCuisson = "Pour un autre Cuisson"
    override val forCuissonDetail = "Un fichier que l'application sait ouvrir"
    override val staysHere =
        "La photo et les notes de l'auteur, ainsi que votre note, restent sur ce téléphone."

    override val hideTimeline = "Masquer l'historique"
    override fun timeline(count: Int) = "Historique · $count"
    override val rateOrNote = "Noter ou commenter"
    override val rateIt = "Noter ou ajouter un commentaire"
    override val added = "Ajoutée"
    override val changed = "Modifiée"
    override fun cooked(rating: Int?) = "Cuisinée" + (rating?.let { " · $it sur 5" } ?: "")
    override fun cookedOn(day: String) = "Cuisinée le $day"
    override fun andMore(count: Int) = "et $count de plus"
    override val goBack = "Revenir à la version d'avant"
    override fun changedName(text: String) = "Nom$NB: $text"
    override fun changedServings(text: String) = "Portions$NB: $text"
    override fun changedMinutes(text: String) = "Minutes$NB: $text"
    override fun changedNote(text: String) = "Votre note$NB: $text"
    override val howDidItGo = "Alors, c'était comment$NB?"
    override val removeFromTimeline = "Retirer de l'historique"

    override fun publishedAs(text: String) = "Publié ainsi$NB: $text"
    override val servingsField = "Portions"
    override val servingsCalled = "Unité"
    override val minutesField = "Minutes"
    override val ingredient = "Ingrédient"
    override val addIngredient = "Ajouter un ingrédient"
    override val step = "Étape"
    override val addStep = "Ajouter une étape"
    override val noteHint = "Ce que vous voulez retenir"
    override fun authorNotesStay(count: Int) =
        if (count < 2) "La note de l'auteur reste telle quelle et ne se modifie pas ici."
        else "Les $count notes de l'auteur restent telles quelles et ne se modifient pas ici."
    override val deleteRecipe = "Supprimer cette recette"
    override val deleteRecipeHelp =
        "Elle disparaîtra de vos recettes. C'est définitif."
    override val sectionHint = "Partie, par exemple Pour la sauce"
    override val section = "Partie"
    override val up = "Monter"
    override val down = "Descendre"
    override val revert = "Rétablir"

    override val newShort = "Nouveau"
    override val newCookbook = "Nouveau livre"
    override val renameCookbook = "Renommer le livre"
    override val deleteCookbook = "Supprimer ce livre"
    override fun moveToUnfiled(count: Int) = when (count) {
        0 -> "Il ne contient aucune recette."
        1 -> "Sa recette passe dans «${NB}Non classées$NB». Rien n'est supprimé."
        else -> "Ses $count recettes passent dans «${NB}Non classées$NB». Rien n'est supprimé."
    }
    override val unfiled = "Non classées"
    override val newChapter = "Nouveau chapitre"
    override val renameChapter = "Renommer le chapitre"
    override fun removeNamed(name: String) = "Retirer «$NB$name$NB»$NB?"
    override fun staysIn(cookbook: String) = "Ses recettes restent dans «$NB$cookbook$NB»."
    override val nothingFiled =
        "Rien n'est classé ici. Ouvrez une recette et touchez Classer."

    override val noListYet =
        "Aucune liste de courses. Créez-en une ici, puis ajoutez-y des recettes depuis leur page."
    override val newList = "Nouvelle liste"
    override val renameList = "Renommer la liste"
    override val yourLists = "Vos listes"
    override val archivedLists = "Listes archivées"
    override val archived = "Archivées"
    override val archive = "Archiver"
    override val bringBack = "Reprendre"
    override val showAll = "Tout afficher"
    override val hideTicked = "Masquer ce que j'ai"
    override val deleteListHelp = "La liste disparaît. Ses recettes restent dans Cuisson."
    override val whichAisle = "Quel rayon$NB?"
    override val recipesOnList = "Recettes de cette liste"
    override val noRecipesOnList = "Aucune. Ouvrez une recette et touchez Courses."
    override val addYourself = "Ajouter autre chose"
    override val noRecipes = "aucune recette"
    override val setByYou = "fixé par vous"
    override val you = "Vous"
    override fun addsUpTo(amount: String) = "Total des recettes$NB: $amount."
    override fun addsUpToHelp(amount: String) =
        "Total des recettes$NB: $amount. Votre quantité reste tant que rien ne change pour cet article."
    override val amount = "Quantité"
    override val sameAs = "Identique à…"
    override val aisle = "Rayon…"
    override val automatic = "Automatique"
    override fun isSameAs(name: String) = "$name, c'est la même chose que"
    override val search = "Chercher"
    override val addToAList = "Ajouter à une liste"
    override fun atServings(count: String) = "Pour ${servings(count)}."
    override fun addedTo(list: String) = "Ajoutée à «$NB$list$NB»"

    override val importRecipe = "Importer une recette"
    override val recipeAddress = "Adresse de la recette"
    override val pasteInstead = "Coller ou écrire la recette"
    override val openFile = "Ouvrir un fichier d'une autre application"
    override val shareHint =
        "Vous pouvez aussi partager un lien vers Cuisson depuis votre navigateur. C'est " +
            "souvent plus rapide."
    override val typeOrPaste = "Écrire ou coller une recette"
    override val title = "Titre"
    override val ingredientsAndMethod = "Ingrédients et préparation"
    override val pasteHelp =
        "Collez le texte tel quel. Des intertitres aident, sans être obligatoires."
    override val next = "Continuer"
    override val readingFile = "Lecture du fichier"
    override val refused = "Ce site a refusé"
    override fun refusedHelp(status: Int) =
        "Il a répondu $status au lieu d'envoyer la page. C'est la décision du site et vous n'y " +
            "pouvez rien. Copier le texte de la recette et le coller ici marche toujours."
    override val noNetwork = "Cuisson n'a pas pu accéder au réseau"
    override val noNetworkHelp =
        "La demande n'a atteint aucun serveur. Soit ce téléphone est hors ligne, soit l'accès " +
            "au réseau est refusé à Cuisson$NB: certaines versions d'Android laissent choisir " +
            "pour chaque application, et on peut le couper sans s'en rendre compte."
    override val openSettings = "Ouvrir les réglages"
    override val didNotWork = "Ça n'a pas marché"
    override val alreadyHave = "Vous avez déjà cette recette"
    override val alreadyHaveHelp = "Enregistrée depuis la même adresse."
    override val openIt = "L'ouvrir"
    override val saveSecond = "Enregistrer une copie"
    override fun recipesInFile(count: Int) = "${recipeCount(count)} dans ce fichier"
    override val chooseAll = "Tout choisir"
    override val chooseNone = "Ne rien choisir"
    override val alreadyHere = "Déjà dans Cuisson"
    override fun saveCount(count: Int) = "Enregistrer ($count)"
    override fun savedRecipes(count: Int) =
        if (count < 2) saved else "$count recettes enregistrées"
    override val saved = "Recette enregistrée"
    override fun ingredientsAndSteps(ingredients: Int, steps: Int) =
        "${ingredientCount(ingredients)} · ${many(steps, "étape")}"
    override val noIngredientsFound = "Aucun ingrédient trouvé."
    override val noMethodFound = "Aucune préparation trouvée."
    override val noTitleFound = "Aucun titre trouvé."
    override val pageTextOnly =
        "Cette page ne décrit pas sa recette. Voici son texte pour que vous puissiez en " +
            "récupérer l'essentiel, mais rien n'a été compris."
    override val missingNotes =
        "Cette recette renvoie à des notes qui n'ont pas été récupérées. Regardez la page " +
            "d'origine avant de cuisiner."
    override val servingsUnread = "Le nombre de portions n'a pas pu être lu."
    override val timingsUnread = "Les durées n'ont pas pu être lues."
    override val fromSiteData = "d'après les données du site"
    override val fromPage = "lue dans la page"
    override val fromModel = "assemblée par un modèle"
    override val fromPageText = "texte de la page seulement"
    override val fromCaption = "d'après la légende"
    override val fromPhoto = "lue sur une photo"

    override val photographPage = "Photographier une page de livre"
    override val choosePages = "Choisir des photos de pages"
    override val pagesToRead = "Pages à lire"
    override val pagesHelp =
        "Si la recette tient sur plusieurs pages, ajoutez-les dans l'ordre. Les photos sont " +
            "lues sur ce téléphone et ne sont envoyées nulle part."
    override fun pageNumber(number: Int) = "Page $number"
    override val photographNext = "Photographier la page suivante"
    override val addPhotos = "Ajouter des photos"
    override val movePageUp = "Monter"
    override val removePage = "Retirer"
    override val readPages = "Lire la recette"
    override val readingPages = "Lecture des pages"
    override val nothingOnPage =
        "Aucun texte lisible sur la photo. Réessayez de plus près, avec plus de lumière et la page bien à plat."
    override fun photosUnread(count: Int) =
        if (count == 1) "Impossible d'ouvrir la photo." else "Impossible d'ouvrir $count photos."
    override fun tooManyPages(most: Int) = "Une recette peut avoir $most pages. Les autres photos n'ont pas été ajoutées."
    override val addingPages = "Ajout des photos..."
    override val savingPages = "Enregistrement de la recette et de ses pages..."
    override val poorPhoto =
        "La photo était difficile à lire, il manque peut-être des lignes. Comparez la recette avec la page, ou reprenez la photo avec plus de lumière."
    override val noRoom = "La recette n'a pas pu être enregistrée. Le téléphone est peut-être plein."
    override val noCamera = "Aucune application photo ne s'est ouverte. Vous pouvez choisir une photo déjà prise."
    override fun hardToRead(lines: Int) =
        if (lines == 1) "Une ligne était difficile à lire. Comparez-la avec la page."
        else "$lines lignes étaient difficiles à lire. Comparez-les avec la page."
    override val checkThis = "À vérifier"
    override fun seePages(count: Int) = if (count == 1) "Voir la page" else "Voir les pages"
    override val deletePages = "Supprimer les photos"
    override val deletePagesHelp =
        "La recette reste. Seules les photos de ses pages sont supprimées, définitivement."
    override val typedIn = "écrite à la main"
    override val notARecipe = "Impossible d'y lire une recette."
    override val fileTooLarge =
        "Ce fichier est trop lourd pour être ouvert d'un coup sur ce téléphone. Exportez " +
            "moins de recettes à la fois depuis l'autre application."
    override val noRecipeInFile =
        "Cuisson n'a trouvé aucune recette dans ce fichier. Il ouvre les exports de Paprika, " +
            "Mela, Mealie, Tandoor et Nextcloud Cookbook, ainsi que les pages web enregistrées."

    override val addThese = "Ajouter ces recettes$NB?"
    override val addTheseHelp =
        "Cuisson ajoutera le contenu de ce fichier à vos recettes. Rien de ce que vous avez " +
            "n'est remplacé ni supprimé."
    override fun exported(count: Int) =
        many(count, "recette exportée", "recettes exportées") + "."
    override val exportFailed = "Le fichier d'export n'a pas pu être écrit."
    override val notesFromAuthor = "Notes de l'auteur"
    override val readOnly = "Cuisson est en lecture seule"
    override val readOnlyHelp =
        "Vos sept jours d'essai sont terminés. Tout ce que vous avez enregistré est toujours là, à " +
            "lire, à cuisiner et à exporter. Acheter Cuisson, une seule fois, permet d'ajouter et de " +
            "modifier à nouveau."
    override fun trialLeft(days: Int) =
        if (days == 1) "Dernier jour d'essai." else "Encore $days jours d'essai."
    override val textFiles = "Vos recettes en texte"
    override val textFilesHelp =
        "Un fichier Markdown par recette, avec ses photos, dans un zip que tout ordinateur ouvre. " +
            "Cuisson ne peut pas les relire. Pour cela, utilisez Exporter."
    override val saveTextFiles = "Enregistrer en Markdown"
    override val pictureUnread = "Cette image n'a pas pu être lue."
    override val fileUnread = "Ce fichier n'a pas pu être ouvert."
    override val notAnExport = "Ce n'est pas un fichier d'export de Cuisson."
    override val exportDamaged =
        "Ce fichier d'export est abîmé. Rien n'a été restauré."
    override val exportNewer =
        "Ce fichier d'export vient d'une version plus récente de Cuisson. Mettez l'application " +
            "à jour pour le restaurer."
    override fun restored(added: Int, updated: Int, copies: Int): String {
        val parts = listOfNotNull(
            many(added, "ajoutée").takeIf { added > 0 },
            many(updated, "mise à jour", "mises à jour").takeIf { updated > 0 },
            many(copies, "gardée en copie", "gardées en copie").takeIf { copies > 0 },
        )
        return if (parts.isEmpty()) "Rien de nouveau$NB: tout ce que contient ce fichier est déjà là."
        else "Restauration terminée. ${parts.joinToString(", ").sentenceCase()}."
    }

    override val noSteps = "Aucune étape"
    override fun stepOf(step: Int, total: Int) = "Étape $step sur $total"
    override fun partOf(part: Int, total: Int) = "Partie $part sur $total"
    override fun timerLabel(recipe: String, step: Int) = "$recipe, étape $step"
    override fun note(label: String?) = "Note ${label.orEmpty()}".trim()
    override val cookedIt = "C'est cuisiné"
    override val beforeYouStart = "Avant de commencer"
    override val makeThisFirst = "Préparez d'abord cette recette."
    override fun backTo(title: String) = "Revenir à $title"
    override val start = "Démarrer"
    override val stop = "Arrêter"
    override val mayBeLate =
        "Android peut retarder ce minuteur de quelques minutes. Autoriser les alarmes exactes"
    override val addedToRecord = "Ajoutée à votre historique"
    override val timerFinished = "Minuteur terminé"
    override val timeIsUp = "C'est l'heure."
    override val timersRunning = "Minuteurs en cours"
    override val timersRunningHelp = "Le décompte pendant qu'un minuteur tourne."
    override val timersDone = "Minuteurs terminés"
    override val timersDoneHelp = "L'alerte quand un minuteur arrive à zéro."

    override val measures = "Mesures"
    override val measuresHelp =
        "Les recettes gardent ce que leur auteur a écrit. Seul l'affichage change."
    override val metric = "Métriques"
    override val metricDetail = "Grammes, millilitres, °C"
    override val imperial = "Américaines"
    override val imperialDetail = "Onces, tasses, °F"
    override val asWritten = "Telles quelles"
    override val asWrittenDetail = "Ce que dit la recette"
    override fun about(version: String) = "Cuisson $version. Logiciel libre sous licence GPLv3."

    override val sync = "Synchroniser avec votre NAS"
    override val syncHelp =
        "Garde les mêmes recettes sur plusieurs téléphones grâce à un dossier sur votre propre NAS. " +
            "Cuisson n'a pas de serveur, rien ne part ailleurs."
    override val setUpSync = "Configurer"
    override val syncDetails = "Détails"
    override val nasAddress = "Adresse du dossier"
    override val nasAddressHelp =
        "L'adresse WebDAV, qui se termine par un dossier existant. Sur un Synology, elle ressemble " +
            "en général à https://mon-nas:5006/recettes. WebDAV doit d'abord être activé sur le NAS."
    override val nasUser = "Nom d'utilisateur"
    override val nasPassword = "Mot de passe"
    override val connect = "Connecter"
    override val connecting = "Connexion…"
    override val passwordInTheOpen =
        "Cette adresse commence par http${NB}: n'importe qui sur le même réseau pourrait lire votre mot de " +
            "passe. Utilisez https si votre NAS le propose."
    override val networkWillBeAsked =
        "Android va parler d'appareils à proximité et de leur position. C'est sa formule générale pour tout " +
            "ce qui est sur votre réseau. Cuisson ne parle qu'à votre NAS."
    override val isThisYourNas = "Est-ce bien votre NAS${NB}?"
    override fun certificateUnknown(fingerprint: String) =
        "Ce téléphone ne peut pas vérifier qui répond. C'est normal pour un NAS à la maison, qui signe " +
            "lui-même son certificat. Pour en être sûr, comparez cette empreinte avec celle affichée " +
            "dans les réglages du NAS.\n\n$fingerprint"
    override fun certificateChanged(fingerprint: String) =
        "Il présente un autre certificat que la dernière fois. Les certificats d'un NAS sont renouvelés " +
            "de temps en temps, mais quelqu'un qui répondrait à sa place donnerait le même résultat. " +
            "Comparez cette empreinte avec celle affichée dans les réglages du NAS avant d'accepter." +
            "\n\n$fingerprint"
    override val trustIt = "C'est le mien"
    override fun syncedWith(address: String) = "Connecté à $address"
    override fun lastSynced(time: String) = "Dernière synchronisation${NB}: $time"
    override val neverSynced = "Pas encore synchronisé"
    override val syncing = "Synchronisation…"
    override val syncNow = "Synchroniser"
    override val stopSyncing = "Arrêter la synchronisation"
    override val stopSyncingHelp = "Vos recettes restent sur ce téléphone et sur le NAS."
    override fun keptBoth(count: Int) =
        if (count == 1) "Une recette avait été modifiée sur deux appareils. Les deux versions sont gardées, l'ancienne avec la mention (copy)."
        else "$count recettes avaient été modifiées sur deux appareils. Les deux versions de chacune sont gardées, l'ancienne avec la mention (copy)."
    override val syncSendsOnly =
        "Cuisson est en lecture seule${NB}: vos recettes sont toujours envoyées vers le NAS, mais rien de nouveau n'en arrive."
    override val notAnAddress = "Cuisson ne peut pas utiliser cette adresse."
    override val nasRefused = "Le NAS n'a pas accepté ce nom et ce mot de passe."
    override val nasNotAllowed = "Cet utilisateur n'a pas le droit d'écrire dans ce dossier. Vérifiez ses droits sur le NAS."
    override val nasNoFolder = "Ce dossier n'existe pas à cette adresse. Créez-le d'abord sur le NAS, et vérifiez les majuscules."
    override val nasNotWebDav = "Quelque chose répond à cette adresse, mais ce n'est pas du WebDAV. Vérifiez le port, et que WebDAV est activé."
    override val nasFull = "Il n'y a plus de place sur le NAS."
    override val nasTooLarge = "Le NAS refuse les fichiers de cette taille. Ses réglages WebDAV ont une limite que vous pouvez relever."
    override val nasNoHttps = "Le NAS n'a pas répondu en https. C'est peut-être son port http. S'il venait de démarrer, réessayez."
    override fun picturesTooLarge(count: Int) =
        (if (count == 1) "Une photo est plus lourde que ce que votre NAS accepte, elle reste donc sur ce téléphone."
        else "$count photos sont plus lourdes que ce que votre NAS accepte, elles restent donc sur ce téléphone.") +
            " Les recettes ont bien été envoyées. Relever la taille maximale dans les réglages WebDAV du NAS règle le problème."
    override val nasBusy = "Le NAS est occupé. Cuisson réessaiera plus tard."
    override val nasMoved = "Le NAS répond maintenant à une autre adresse. Refaites la configuration."
    override val nasUntrusted = "Le NAS présente un certificat que ce téléphone ne connaît pas."
    override val nasUnreachable = "Votre NAS n'a pas répondu. Il est peut-être éteint ou en veille, ou ce téléphone est sur un autre réseau."
    override val nasNetworkNotAllowed =
        "Cuisson n'a pas le droit d'accéder aux appareils de votre réseau. Autorisez «${NB}Appareils à proximité${NB}» pour Cuisson dans les réglages du téléphone."
    override val nasExposed =
        "Cette adresse est sur internet et commence par http${NB}: votre mot de passe circulerait en clair. Utilisez https."
    override val nasAnotherFolder =
        "Le dossier est là, mais pas les fichiers de Cuisson. Un disque n'est peut-être pas monté. Rien n'a changé sur ce téléphone."
    override val nasNewer = "Un autre appareil utilise une version plus récente de Cuisson. Mettez celle-ci à jour pour continuer."
    override val nasDamaged = "Le NAS n'a pas gardé ce qui y a été écrit. Cuisson réessaiera plus tard."
    override val syncFailed = "La synchronisation n'a pas marché. Cuisson réessaiera plus tard."
}
