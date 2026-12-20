package app.cuisson.data

import app.cuisson.data.db.CuissonDatabase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TrialTest {
    private val database = CuissonDatabase(DatabaseDriverFactory().create())
    private val day = 24 * 60 * 60 * 1000L
    private val start = 1_000 * day

    @Test
    fun `seven days and then reading only`() {
        val trial = Trial(database, sold = true)
        trial.begin(start)
        trial.begin(start + 3 * day)
        assertEquals(Access.TRIAL to 7, trial.access(start) to trial.daysLeft(start))
        assertEquals(Access.TRIAL to 1, (start + 7 * day - 1).let { trial.access(it) to trial.daysLeft(it) })
        assertEquals(Access.READ_ONLY, trial.access(start + 7 * day))
        assertNull(trial.daysLeft(start + 7 * day))
        trial.unlock()
        assertEquals(Access.UNLOCKED, trial.access(start + 900 * day))
    }

    @Test
    fun `a clock turned back never ends it`() {
        val trial = Trial(database, sold = true)
        trial.begin(start)
        assertEquals(Access.TRIAL to 7, trial.access(start - 400 * day) to trial.daysLeft(start - 400 * day))
    }

    @Test
    fun `a build from source has no trial`() {
        val trial = Trial(database, sold = false)
        trial.begin(start)
        assertEquals(Access.UNLOCKED, trial.access(start + 900 * day))
        assertNull(trial.daysLeft(start))
    }
}
