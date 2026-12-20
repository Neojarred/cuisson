package app.cuisson.data

import app.cuisson.data.db.CuissonDatabase

enum class Access { UNLOCKED, TRIAL, READ_ONLY }

/**
 * Whether Cuisson may write.
 *
 * [sold] is true only in the build the shop sells. Anybody can build Cuisson from its source,
 * and that build has no Trial and no Read-Only Mode rather than a check it could not make.
 *
 * The clock is the phone's. Turning it back, or clearing the app's data, gets a longer Trial.
 * Stopping that takes a server, and a phone whose clock was wrong for a minute would lose its
 * Trial over it.
 */
class Trial(database: CuissonDatabase, private val sold: Boolean) {

    private val queries = database.settingsQueries

    /** Called whenever the app opens. Only the first time counts. */
    fun begin(now: Long) {
        if (sold && started() == null) queries.putSetting(STARTED, now.toString())
    }

    fun access(now: Long): Access = when {
        !sold || queries.selectSetting(UNLOCKED).executeAsOneOrNull() != null -> Access.UNLOCKED
        now - (started() ?: now) < LENGTH -> Access.TRIAL
        else -> Access.READ_ONLY
    }

    /** Days still to come, counting today. Null when there is no Trial to count. */
    fun daysLeft(now: Long): Int? {
        if (access(now) != Access.TRIAL) return null
        val left = LENGTH - (now - (started() ?: now)).coerceAtLeast(0)
        return ((left + DAY - 1) / DAY).toInt()
    }

    fun unlock() = queries.putSetting(UNLOCKED, "yes")

    private fun started(): Long? = queries.selectSetting(STARTED).executeAsOneOrNull()?.toLongOrNull()

    private companion object {
        const val STARTED = "trial_started"
        const val UNLOCKED = "unlocked"
        const val DAY = 24 * 60 * 60 * 1000L
        const val LENGTH = 7 * DAY
    }
}
