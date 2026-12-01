package com.motogeek.telemetry.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

enum class VehicleProfileType(val code: String) {
    MOTO_ROAD("MOTO_ROAD"),
    MOTO_OFFROAD("MOTO_OFFROAD"),
    CAR("CAR");

    companion object {
        fun fromCode(code: String?, legacyType: String? = null): VehicleProfileType {
            return when (code?.trim()?.uppercase()) {
                "CAR", "AUTO", "AUTOMOBILE" -> CAR
                "MOTO_OFFROAD", "OFFROAD", "ENDURO", "RALLY", "ADV" -> MOTO_OFFROAD
                "MOTO_ROAD", "ROAD", "MOTO" -> MOTO_ROAD
                else -> {
                    val t = legacyType?.trim()?.uppercase().orEmpty()
                    when {
                        t.contains("CAR") || t.contains("AUTO") || t.contains("SEDAN") || t.contains("SUV") -> CAR
                        t.contains("OFFROAD") || t.contains("ENDURO") || t.contains("DIRT") || t.contains("ADV") || t.contains("DUAL") -> MOTO_OFFROAD
                        else -> MOTO_ROAD
                    }
                }
            }
        }
    }
}

@Serializable
@Entity(tableName = "motorcycles")
data class MotorcycleEntity(
    @PrimaryKey
    val id: String,
    val make: String,
    val model: String,
    val year: Int,
    val engineDisplacementCc: Int,
    val baseOdometerKm: Double,
    val accumulatedTrackedKm: Double,
    val manualAdjustmentOffsetKm: Double,
    val technicalSpecsJson: String,
    val isActive: Boolean = false,
    val name: String = "",
    val type: String = "MotorCycle",
    val startDateIso: String = "01/01/2025",
    val buyingPrice: Double = 0.0,
    val currencySymbol: String = "€",
    val vehicleProfileType: String = VehicleProfileType.MOTO_ROAD.code,
    val tankCapacityLiters: Double? = null
) {
    val totalOdometerKm: Double
        get() = baseOdometerKm + accumulatedTrackedKm + manualAdjustmentOffsetKm

    val displayName: String
        get() = name.ifBlank { "$make $model".trim() }

    fun resolvedProfileType(): VehicleProfileType =
        VehicleProfileType.fromCode(vehicleProfileType, type)
}
