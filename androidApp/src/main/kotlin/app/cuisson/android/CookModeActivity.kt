package app.cuisson.android

import androidx.lifecycle.lifecycleScope
import app.cuisson.data.RecipeLinks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.cuisson.domain.Recipe
import app.cuisson.domain.RecipeId
import java.util.UUID

/**
 * Cooking, as opposed to reading.
 *
 * Its own activity so the screen can be held awake for as long as it is open and no
 * longer. Everything here assumes greasy hands and a glance from half a metre away.
 */
class CookModeActivity : ComponentActivity() {

    private var recipe by mutableStateOf<Recipe?>(null)
    private var links by mutableStateOf<RecipeLinks?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent?.getStringExtra(EXTRA_RECIPE)?.let(::RecipeId) ?: run { finish(); return }
        val factor = intent?.getDoubleExtra(EXTRA_SCALE, 1.0) ?: 1.0
        val repository = Cuisson.repository(this)
        val measures = Cuisson.settings(this).measures()
        recipe = repository.find(id) ?: run { finish(); return }
        val returnTo = intent?.getStringExtra(EXTRA_RETURN)
        // Read away from the screen: it goes over every title in the library.
        lifecycleScope.launch(Dispatchers.Default) { links = repository.links() }

        setContent {
            CuissonTheme {
                recipe?.let { current ->
                    CookModeScreen(
                        recipe = current,
                        factor = factor,
                        measures = measures,
                        links = links,
                        returnTo = returnTo,
                        // A second Cook Mode on top of this one, so finishing it lands back on
                        // the card that opened it.
                        onOpenSubRecipe = { sub, batches -> start(this, sub.id, batches, returnTo = current.title) },
                        onFinish = { cooked ->
                            // Cooking from a saved recipe is what Read-Only Mode is for. It
                            // only cannot add to the record.
                            if (cooked && Cuisson.mayWrite(this)) {
                                repository.logCook(
                                    current.id,
                                    System.currentTimeMillis(),
                                    UUID.randomUUID().toString(),
                                )
                                // Something has to acknowledge it, or the tap reads as
                                // nothing more than a way out of the screen.
                                Toast.makeText(
                                    this,
                                    words.addedToRecord,
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                            finish()
                        },
                    )
                }
            }
        }
    }

    companion object {
        private const val EXTRA_RECIPE = "recipe"
        private const val EXTRA_SCALE = "scale"
        private const val EXTRA_RETURN = "returnTo"

        fun start(context: Context, id: RecipeId, factor: Double = 1.0, returnTo: String? = null) {
            context.startActivity(
                Intent(context, CookModeActivity::class.java)
                    .putExtra(EXTRA_RECIPE, id.value)
                    .putExtra(EXTRA_SCALE, factor)
                    .apply { returnTo?.let { putExtra(EXTRA_RETURN, it) } }
            )
        }
    }
}
