package app.cuisson.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToOneOrNull
import app.cuisson.data.db.CuissonDatabase
import app.cuisson.text.MeasureSystem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Choices about the app on this device.
 *
 * In the database rather than in Android's own preferences, so the iOS app reads the same
 * ones in the same way.
 */
class SettingsRepository(database: CuissonDatabase) {

    private val queries = database.settingsQueries

    fun measures(): MeasureSystem =
        queries.selectSetting(MEASURES).executeAsOneOrNull().toMeasures()

    fun observeMeasures(): Flow<MeasureSystem> =
        queries.selectSetting(MEASURES).asFlow().mapToOneOrNull(Dispatchers.Default)
            .map { it.toMeasures() }

    fun setMeasures(system: MeasureSystem) = queries.putSetting(MEASURES, system.name)

    /** Metric unless told otherwise, as settled in Q16. */
    private fun String?.toMeasures(): MeasureSystem =
        MeasureSystem.entries.firstOrNull { it.name == this } ?: MeasureSystem.METRIC

    private companion object {
        const val MEASURES = "measures"
    }
}
