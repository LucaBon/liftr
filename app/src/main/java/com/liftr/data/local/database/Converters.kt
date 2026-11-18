package com.liftr.data.local.database

import androidx.room.TypeConverter
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.PositionProfile
import com.liftr.domain.model.RepJumpData
import com.liftr.domain.model.VelocityProfile
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.decodeFromString

/**
 * JSON columns are decoded with `ignoreUnknownKeys = true`, which only protects old rows against
 * a key that was removed or renamed in the model. It does NOT protect against a new field without
 * a default value, a changed field type, or a renamed enum constant: those still fail to decode
 * rows written by older versions, so give new fields defaults and migrate the rest.
 */
class Converters {
    private val json = Json { ignoreUnknownKeys = true }

    @TypeConverter
    fun fromExerciseType(value: ExerciseType): String = value.name

    @TypeConverter
    fun toExerciseType(value: String): ExerciseType = ExerciseType.valueOf(value)

    @TypeConverter
    fun fromVelocityProfileList(value: List<VelocityProfile>): String {
        return json.encodeToString(value)
    }

    @TypeConverter
    fun toVelocityProfileList(value: String): List<VelocityProfile> {
        return json.decodeFromString(value)
    }

    @TypeConverter
    fun fromPositionProfileList(value: List<PositionProfile>): String {
        return json.encodeToString(value)
    }

    @TypeConverter
    fun toPositionProfileList(value: String): List<PositionProfile> {
        return json.decodeFromString(value)
    }

    @TypeConverter
    fun fromRepJumpData(value: RepJumpData?): String? = value?.let { json.encodeToString(it) }

    @TypeConverter
    fun toRepJumpData(value: String?): RepJumpData? = value?.let { json.decodeFromString<RepJumpData>(it) }
}
