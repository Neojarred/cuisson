package app.cuisson.android

import android.content.Intent
import org.junit.Test
import org.robolectric.annotation.Config

/** The same screens on a phone set to French. The ids of things must not change with them. */
@Config(qualifiers = "fr-rFR")
class FrenchTest : ScreenTest() {

    @Test
    fun `the whole app speaks French`() {
        save("a", "Soupe", ingredients = listOf("2 oignons"), steps = listOf("Cuire 20 minutes."))
        save("b", "Tarte")
        open()
        see("2 recettes")
        see("R\u00e9centes d'abord")
        tap("Soupe")
        see("4 portions")
        see("INGR\u00c9DIENTS", substring = false)
        see("MINUTEUR 20 MIN")
        tap("Historique \u00b7 1")
        see("Ajout\u00e9e")
        tap("Modifier")
        see("Ajouter un ingr\u00e9dient")
        see("Supprimer cette recette")
        tap("Annuler")
        tap("Retour")
        tap("Livres")
        see("Non class\u00e9es")
        tap("Courses")
        see("Aucune liste de courses", substring = true)
    }

    @Test
    fun `importing speaks French`() {
        open(Intent(context, ImportActivity::class.java))
        see("Adresse de la recette")
        see("Ouvrir un fichier d'une autre application")
        tap("Coller ou \u00e9crire la recette")
        see("Ingr\u00e9dients et pr\u00e9paration")
    }
}
