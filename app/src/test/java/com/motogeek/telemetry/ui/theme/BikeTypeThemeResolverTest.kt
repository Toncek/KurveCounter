package com.motogeek.telemetry.ui.theme

import com.motogeek.telemetry.data.local.MotorcycleEntity
import com.motogeek.telemetry.data.local.VehicleProfileType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BikeTypeThemeResolverTest {

    private fun bike(
        make: String = "",
        model: String = "",
        name: String = "",
        type: String = "MotorCycle",
        vehicleProfileType: String = VehicleProfileType.MOTO_ROAD.code
    ): MotorcycleEntity = MotorcycleEntity(
        id = "test-bike",
        make = make,
        model = model,
        year = 2024,
        engineDisplacementCc = 650,
        baseOdometerKm = 0.0,
        accumulatedTrackedKm = 0.0,
        manualAdjustmentOffsetKm = 0.0,
        technicalSpecsJson = "{}",
        isActive = true,
        name = name,
        type = type,
        vehicleProfileType = vehicleProfileType
    )

    @Test
    fun resolvesAllEightExplicitCategories() {
        val cases = listOf(
            "Adventure" to MotoThemeType.ADVENTURE,
            "Dual Sport" to MotoThemeType.ADVENTURE,
            "Enduro" to MotoThemeType.ENDURO,
            "OffRoad" to MotoThemeType.ENDURO,
            "Street" to MotoThemeType.STREET,
            "Naked" to MotoThemeType.STREET,
            "Sport" to MotoThemeType.SPORT,
            "Touring" to MotoThemeType.TOURING,
            "Sport Touring" to MotoThemeType.TOURING,
            "Cruiser" to MotoThemeType.CRUISER,
            "Scooter" to MotoThemeType.SCOOTER,
            "Universal" to MotoThemeType.UNIVERSAL
        )

        cases.forEach { (explicitType, expectedTheme) ->
            val resolved = BikeTypeThemeResolver.resolveFromBikeMetadata(
                type = explicitType,
                make = "",
                model = "",
                name = "",
                vehicleProfileType = VehicleProfileType.MOTO_ROAD.code
            )
            assertEquals("Expected $explicitType to resolve to $expectedTheme", expectedTheme, resolved)
        }
    }

    @Test
    fun resolvesRepresentativeBikeModels() {
        val models = listOf(
            bike(make = "Suzuki", model = "V-Strom 650") to MotoThemeType.ADVENTURE,
            bike(make = "KTM", model = "350 EXC-F") to MotoThemeType.ENDURO,
            bike(make = "Kawasaki", model = "Z900") to MotoThemeType.STREET,
            bike(make = "Ducati", model = "Panigale V4") to MotoThemeType.SPORT,
            bike(make = "Honda", model = "Goldwing") to MotoThemeType.TOURING,
            bike(make = "Harley-Davidson", model = "Sportster") to MotoThemeType.CRUISER,
            bike(make = "Honda", model = "PCX 160") to MotoThemeType.SCOOTER,
            bike(make = "Universal", model = "Motorcycle") to MotoThemeType.UNIVERSAL
        )

        models.forEach { (entity, expectedTheme) ->
            val resolved = BikeTypeThemeResolver.resolveForOverrideOrBike(
                overrideCode = "AUTO",
                bike = entity
            )
            assertEquals("Expected ${entity.make} ${entity.model} to resolve to $expectedTheme", expectedTheme, resolved)
        }
    }

    @Test
    fun overrideTakesPrecedenceOverActiveBikeAndAutoFallsBackToBike() {
        val vStrom = bike(make = "Suzuki", model = "V-Strom 650", type = "Adventure")

        assertEquals(
            MotoThemeType.SPORT,
            BikeTypeThemeResolver.resolveForOverrideOrBike("SPORT", vStrom)
        )
        assertEquals(
            MotoThemeType.CRUISER,
            BikeTypeThemeResolver.resolveForOverrideOrBike(" cruiser ", vStrom)
        )
        assertEquals(
            MotoThemeType.ADVENTURE,
            BikeTypeThemeResolver.resolveForOverrideOrBike("AUTO", vStrom)
        )
        assertEquals(
            MotoThemeType.ADVENTURE,
            BikeTypeThemeResolver.resolveForOverrideOrBike(null, vStrom)
        )
        assertEquals(
            MotoThemeType.ADVENTURE,
            BikeTypeThemeResolver.resolveForOverrideOrBike("UNKNOWN_CODE", vStrom)
        )
        assertEquals(
            MotoThemeType.UNIVERSAL,
            BikeTypeThemeResolver.resolveForOverrideOrBike("AUTO", null)
        )
        assertEquals(
            MotoThemeType.TOURING,
            BikeTypeThemeResolver.resolveForOverrideOrBike("TOURING", null)
        )
    }

    @Test
    fun explicitTypeBeatsModelSignatureAndOffroadProfileFallsBackToEnduro() {
        val touringOverrideOnVStrom = bike(
            make = "Suzuki",
            model = "V-Strom 650",
            type = "Touring"
        )
        assertEquals(
            MotoThemeType.TOURING,
            BikeTypeThemeResolver.resolveForOverrideOrBike("AUTO", touringOverrideOnVStrom)
        )

        val unknownOffroadBike = bike(
            make = "Beta",
            model = "RR 300",
            type = "MotorCycle",
            vehicleProfileType = VehicleProfileType.MOTO_OFFROAD.code
        )
        assertEquals(
            MotoThemeType.ENDURO,
            BikeTypeThemeResolver.resolveForOverrideOrBike("AUTO", unknownOffroadBike)
        )
    }

    @Test
    fun allEightPalettesHaveUniquePrimaryColorsAndValidMetadata() {
        assertEquals(8, MotoThemeType.entries.size)

        val primaries = MotoThemeType.entries.map { MotoThemePalette.forType(it).primary }.toSet()
        assertEquals(8, primaries.size)

        MotoThemeType.entries.forEach { themeType ->
            assertEquals(themeType, MotoThemeType.fromCode(themeType.code))
            assertEquals(themeType, MotoThemeType.fromCode(themeType.code.lowercase()))
            assertTrue(themeType.label(AppLang.EN).isNotBlank())
            assertTrue(themeType.label(AppLang.SK).isNotBlank())
            assertTrue(themeType.label(AppLang.TH).isNotBlank())
            assertTrue(themeType.taglineEn.isNotBlank())
            assertTrue(themeType.taglineSk.isNotBlank())
            assertEquals(themeType, MotoThemePalette.forType(themeType).type)
        }

        assertNull(MotoThemeType.fromCode("AUTO"))
        assertNull(MotoThemeType.fromCode(null))
        assertNull(MotoThemeType.fromCode("   "))
    }
}
