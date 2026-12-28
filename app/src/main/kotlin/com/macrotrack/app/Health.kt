package com.macrotrack.app

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import com.macrotrack.core.Exercise
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** A workout from a watch. Times are in milliseconds since 1970. [kcal] is above resting, when the watch says. */
data class WatchWorkout(val id: String, val start: Long, val end: Long, val name: String, val kind: Exercise?, val kcal: Double?) {
    val minutes get() = (end - start) / 60_000.0
    fun overlaps(from: Long, to: Long) = minOf(end, to) - maxOf(start, from) > 0.5 * minOf(end - start, to - from)
}
data class ScaleWeight(val at: Long, val kg: Double)
data class HealthNews(val workouts: List<WatchWorkout>, val weights: List<ScaleWeight>, val steps: Long?)

/** Where watches and scales leave their numbers. Replaced in tests. */
interface HealthLink {
    enum class Status { READY, NEEDS_APP, NONE }
    val status: Status
    suspend fun allowed(): Set<String>
    suspend fun read(from: Instant): HealthNews
}

/** Android's Health Connect, which the apps of most watches and smart scales can write to. This app only reads. */
class HealthConnect(private val context: Context) : HealthLink {
    private val client by lazy { HealthConnectClient.getOrCreate(context) }

    override val status get() = when (HealthConnectClient.getSdkStatus(context)) {
        HealthConnectClient.SDK_AVAILABLE -> HealthLink.Status.READY
        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> HealthLink.Status.NEEDS_APP
        else -> HealthLink.Status.NONE
    }

    override suspend fun allowed() = client.permissionController.getGrantedPermissions() intersect PERMISSIONS

    override suspend fun read(from: Instant): HealthNews {
        val ok = allowed(); val now = Instant.now()
        val burned = CALORIES in ok
        val workouts = if (EXERCISE !in ok) emptyList() else all<ExerciseSessionRecord>(from, now).filter { it.endTime > it.startTime }.map { s ->
            // Several apps may have counted the same minutes. Health Connect settles that when it adds them up.
            val kcal = if (!burned) null else client.aggregate(AggregateRequest(setOf(ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL), TimeRangeFilter.between(s.startTime, s.endTime)))[ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL]?.inKilocalories
            val (label, kind) = kinds[s.exerciseType] ?: ("Workout" to null)
            WatchWorkout(s.metadata.id, s.startTime.toEpochMilli(), s.endTime.toEpochMilli(), s.title?.trim()?.take(60)?.ifEmpty { null } ?: label, kind, kcal?.takeIf { it > 0 })
        }
        val weights = if (WEIGHT !in ok) emptyList() else all<WeightRecord>(from, now).map { ScaleWeight(it.time.toEpochMilli(), it.weight.inKilograms) }
        val steps = if (STEPS !in ok) null else client.aggregate(AggregateRequest(setOf(StepsRecord.COUNT_TOTAL), TimeRangeFilter.between(LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant(), now)))[StepsRecord.COUNT_TOTAL]
        return HealthNews(workouts, weights, steps)
    }

    private suspend inline fun <reified T : Record> all(from: Instant, to: Instant): List<T> {
        val got = ArrayList<T>(); var page: String? = null
        do { val r = client.readRecords(ReadRecordsRequest(T::class, TimeRangeFilter.between(from, to), pageToken = page)); got += r.records; page = r.pageToken } while (!page.isNullOrEmpty())
        return got
    }

    companion object {
        private val EXERCISE = HealthPermission.getReadPermission(ExerciseSessionRecord::class)
        private val CALORIES = HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class)
        private val WEIGHT = HealthPermission.getReadPermission(WeightRecord::class)
        private val STEPS = HealthPermission.getReadPermission(StepsRecord::class)
        val PERMISSIONS = setOf(EXERCISE, CALORIES, WEIGHT, STEPS)

        private val kinds: Map<Int, Pair<String, Exercise?>> = mapOf(
            ExerciseSessionRecord.EXERCISE_TYPE_RUNNING to ("Running" to Exercise.RUN), ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL to ("Treadmill run" to Exercise.RUN),
            ExerciseSessionRecord.EXERCISE_TYPE_WALKING to ("Walking" to Exercise.WALK), ExerciseSessionRecord.EXERCISE_TYPE_HIKING to ("Hiking" to Exercise.HIKE),
            ExerciseSessionRecord.EXERCISE_TYPE_BIKING to ("Cycling" to Exercise.CYCLE), ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY to ("Stationary bike" to Exercise.CYCLE),
            ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL to ("Swimming" to Exercise.SWIM), ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER to ("Swimming" to Exercise.SWIM),
            ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING to ("Weight training" to Exercise.WEIGHTS), ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING to ("Weight training" to Exercise.WEIGHTS),
            ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING to ("HIIT" to Exercise.HIIT), ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL to ("Elliptical" to Exercise.ELLIPTICAL),
            ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE to ("Rowing machine" to Exercise.ROW), ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING_MACHINE to ("Stair climber" to Exercise.STAIRS), ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING to ("Stairs" to Exercise.STAIRS),
            ExerciseSessionRecord.EXERCISE_TYPE_YOGA to ("Yoga" to Exercise.YOGA), ExerciseSessionRecord.EXERCISE_TYPE_PILATES to ("Pilates" to Exercise.YOGA), ExerciseSessionRecord.EXERCISE_TYPE_STRETCHING to ("Stretching" to Exercise.YOGA),
            ExerciseSessionRecord.EXERCISE_TYPE_DANCING to ("Dancing" to Exercise.DANCE), ExerciseSessionRecord.EXERCISE_TYPE_BASKETBALL to ("Basketball" to Exercise.BASKETBALL), ExerciseSessionRecord.EXERCISE_TYPE_SOCCER to ("Soccer" to Exercise.SOCCER), ExerciseSessionRecord.EXERCISE_TYPE_TENNIS to ("Tennis" to Exercise.TENNIS),
        )
    }
}
