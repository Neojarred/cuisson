package app.cuisson.text

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StepDurationTest {

    @Test
    fun `finds the time a step tells you to wait`() {
        assertEquals(35 * 60, durationInStep("Simmer gently for 35 minutes, stirring now and then."))
        assertEquals(75 * 60, durationInStep("Put the lid on and leave it to simmer for 75 minutes."))
        assertEquals(2 * 3600, durationInStep("Cook on low for 2 hours."))
    }

    @Test
    fun `an hour and some minutes is one duration`() {
        // "1 hr 15 minutes" was being read as an hour, so the timer was fifteen minutes
        // short of the recipe.
        assertEquals(75 * 60, durationInStep("Put the lid on and leave it to simmer for 1 hr 15 minutes."))
        assertEquals(90 * 60, durationInStep("Leave it to prove for 1 hour 30 minutes."))
    }

    @Test
    fun `a following sentence is not part of the wait`() {
        assertEquals(
            20 * 60,
            durationInStep("Simmer for 20 minutes. Rest for 5 minutes before serving."),
        )
    }

    @Test
    fun `a range is set to its lower end`() {
        // "30 - 40 minutes" means check at thirty.
        assertEquals(
            30 * 60,
            durationInStep("Turn up the heat and reduce sauce for 30 - 40 minutes."),
        )
    }

    /**
     * All four were found by reading the timers a real import produced, not by thinking
     * about the regex. The lentil soup had seven steps, four of which name a time, and
     * only two of them offered a timer.
     */
    @Test
    fun `the time can be a long way from the verb`() {
        assertEquals(
            5 * 60,
            durationInStep(
                "Once the oil is shimmering, add the chopped onion and carrot and cook, " +
                    "stirring often, until the onion has softened and is turning " +
                    "translucent, about 5 minutes."
            ),
        )
    }

    @Test
    fun `five more minutes is five minutes`() {
        assertEquals(
            5 * 60,
            durationInStep("Add the chopped greens and cook for 5 more minutes."),
        )
        assertEquals(
            10 * 60,
            durationInStep("Bake for a further 10 minutes until golden."),
        )
    }

    @Test
    fun `a range written in words is still set to its lower end`() {
        // This one read the wrong end rather than missing: "5 to 10 minutes" gave ten.
        assertEquals(5 * 60, durationInStep("Simmer for 5 to 10 minutes."))
        assertEquals(20 * 60, durationInStep("Bake for 20 or 25 minutes."))
        assertEquals(30 * 60, durationInStep("Laisser cuire 30 \u00e0 40 minutes."))
    }

    @Test
    fun `a quantity before the time is not the time`() {
        // The unit is what settles it: "4 large potatoes" has no unit of time after it,
        // so the reading moves on to the number that does.
        assertEquals(
            20 * 60,
            durationInStep("Cook 4 large potatoes until tender, about 20 minutes."),
        )
    }

    @Test
    fun `a measurement is not a duration`() {
        assertNull(durationInStep("Cut the beef into 4 cm cubes."))
        assertNull(durationInStep("Add 2 tbsp of oil to the pan."))
        assertNull(durationInStep("Serves 6 people generously."))
    }

    @Test
    fun `an oven temperature is not a duration`() {
        assertNull(durationInStep("Preheat the oven to 180 degrees."))
    }

    @Test
    fun `a step with no waiting has no timer`() {
        assertNull(durationInStep("Stir to combine."))
        assertNull(durationInStep("Season with salt and pepper."))
    }

    @Test
    fun `french steps work too`() {
        assertEquals(35 * 60, durationInStep("Laisser cuire 35 minutes a feu doux."))
    }

    @Test
    fun `something absurd is not offered as a timer`() {
        assertNull(durationInStep("Leave to rest for 3 seconds."))
        assertNull(durationInStep("Cook for 40 hours."))
    }

    /** Every line here is a step from a real library that offered no timer, or a wrong one. */
    @Test
    fun `steps a real library offered no timer for`() {
        assertEquals(20 * 60, durationInStep("Enfourner 20 minutes."))
        assertEquals(18 * 60, durationInStep("Verser la p\u00e2te dans le moule et enfourner pour 18 \u00e0 22 minutes."))
        assertEquals(30, durationInStep("Add the curry powder, and cumin, if using, and stir for 30 seconds."))
        assertEquals(8 * 60, durationInStep("Top with mozzarella and put in the oven at 180\u00b0 for 8-10 minutes."))
        assertEquals(90 * 60, durationInStep("Boil the currants, and sugar slowly for one and one-half hours."))
        assertEquals(2 * 60, durationInStep("Beat at high speed until pale and fluffy, 2 to 3 minutes."))
        assertEquals(12 * 60, durationInStep("Faites la bouillir dans l'eau une douzaine de minutes."))
        assertEquals(60, durationInStep("Au micro-onde, faites fondre le chocolat 1 minute."))
    }

    @Test
    fun `hours and a fraction`() {
        assertEquals(90 * 60, durationInStep("Simmer for 1 1/2 hours."))
        assertEquals(90 * 60, durationInStep("Simmer for 1\u00bd hours."))
        assertEquals(90 * 60, durationInStep("Simmer for 1.5 hours."))
        assertEquals(30 * 60, durationInStep("Chill for 1/2 hour."))
        assertEquals(30 * 60, durationInStep("Chill for half an hour."))
        assertEquals(3600, durationInStep("Leave to rise for an hour."))
        assertEquals(90 * 60, durationInStep("Laisser mijoter 1h30."))
        assertEquals(90 * 60, durationInStep("Laisser mijoter 1 h 30 \u00e0 feu doux."))
        assertEquals(150 * 60, durationInStep("Laissez reposer 2 heures et demie."))
        assertEquals(150 * 60, durationInStep("Laissez mijoter pendant 2 heures 30 minutes."))
        assertEquals(30 * 60, durationInStep("Laisser reposer une demi-heure au frais."))
        assertEquals(45 * 60, durationInStep("Cuire trois quarts d\u2019heure."))
        assertEquals(15 * 60, durationInStep("Laisser gonfler et reposer un quart d'heure."))
    }

    @Test
    fun `a rhythm is not a wait`() {
        assertEquals(40 * 60, durationInStep("Roast, turning every 10 minutes, for 40 minutes."))
        assertNull(durationInStep("Remuer toutes les 5 minutes."))
    }

    @Test
    fun `a few minutes is not a number`() {
        assertNull(durationInStep("Faites cuire quelques minutes."))
        assertNull(durationInStep("Cook for a few more minutes."))
        assertNull(durationInStep("Mix 2 eggs, 100 g of sugar and a spoon of honey."))
    }
}
