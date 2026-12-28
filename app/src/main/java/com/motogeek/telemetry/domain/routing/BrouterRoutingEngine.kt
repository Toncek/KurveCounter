package com.motogeek.telemetry.domain.routing

import android.content.Context
import btools.router.BrouterMessageBridge
import btools.router.OsmNodeNamed
import btools.router.OsmTrack
import btools.router.RoutingContext
import btools.router.RoutingEngine
import com.motogeek.telemetry.domain.maps.PersistentStorageManager
import com.motogeek.telemetry.domain.maps.ResumableFileDownloader
import com.motogeek.telemetry.service.NetworkCheckResult
import com.motogeek.telemetry.service.NetworkPolicyGuard
import com.motogeek.telemetry.service.TelemetryPreferences
import com.motogeek.telemetry.ui.theme.AppLang
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.ceil
import kotlin.math.floor

data class Rd5DownloadState(
    val filename: String,
    val isDownloading: Boolean = false,
    val progressFraction: Float = 0f,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = 0L,
    val error: String? = null
)

data class Rd5TileInfo(
    val filename: String,
    val southLat: Int,
    val northLat: Int,
    val westLon: Int,
    val eastLon: Int,
    val regionHintEn: String,
    val regionHintSk: String,
    val regionHintTh: String = ""
) {
    fun coordinateSpanLabel(): String {
        val latS = if (southLat >= 0) "${southLat}°N" else "${-southLat}°S"
        val latN = if (northLat >= 0) "${northLat}°N" else "${-northLat}°S"
        val lonW = if (westLon >= 0) "${westLon}°E" else "${-westLon}°W"
        val lonE = if (eastLon >= 0) "${eastLon}°E" else "${-eastLon}°W"
        return "$latS–$latN, $lonW–$lonE"
    }

    fun formatSummary(lang: AppLang): String {
        val region = when (lang) {
            AppLang.SK -> regionHintSk
            AppLang.TH -> regionHintTh.ifBlank { regionHintEn }
            AppLang.EN -> regionHintEn
        }
        return if (region.isNotBlank()) {
            "$region (${coordinateSpanLabel()})"
        } else {
            coordinateSpanLabel()
        }
    }

    fun formatSummary(langCode: String): String = formatSummary(AppLang.fromCode(langCode))

    fun formatSummary(isSk: Boolean): String = formatSummary(if (isSk) AppLang.SK else AppLang.EN)
}

object BrouterAssetInstaller {
    private const val ASSET_DIR = "brouter/profiles2"

    fun baseDir(context: Context): File = PersistentStorageManager.brouterRootDir(context)
    fun profilesDir(context: Context): File = File(baseDir(context), "profiles2").apply { mkdirs() }
    fun segmentsDir(context: Context): File = File(baseDir(context), "segments4").apply { mkdirs() }

    @Synchronized
    fun ensureInstalled(context: Context) {
        val profDir = profilesDir(context)
        segmentsDir(context)
        try {
            val assetFiles = context.assets.list(ASSET_DIR).orEmpty()
            for (name in assetFiles) {
                val target = File(profDir, name)
                if (!target.exists() || target.length() == 0L) {
                    context.assets.open("$ASSET_DIR/$name").use { input ->
                        FileOutputStream(target).use { output -> input.copyTo(output) }
                    }
                }
            }
        } catch (_: Exception) {
        }
        writeKurveProfiles(profDir)
    }

    private const val PROFILE_MARKER = "# KURVE_PROFILE_V9"

    private fun writeKurveProfiles(profDir: File) {
        for ((filename, content) in ALL_KURVE_BRF_PROFILES) {
            val file = File(profDir, filename)
            if (!file.exists() || !file.readText().contains(PROFILE_MARKER)) {
                file.writeText(content)
            }
        }
    }

    private fun buildStrictRoadBrf(
        description: String,
        avoidMotorways: Boolean,
        maxSpeed: Int,
        bikerPower: Int,
        turnCost: Int,
        motorwayCost: String,
        trunkCost: String,
        primaryCost: String,
        secondaryCost: String,
        tertiaryCost: String,
        unclassifiedCost: String,
        residentialCost: String,
        serviceCost: String = "4.5",
        allowMotorroad: Boolean = true,
        cityFastEscape: Boolean = false,
        urbanTurnCost: Int = turnCost,
        urbanResidentialEntryCost: Int = 0,
        urbanStopNodePenalty: Int = 0,
        allowUrbanExpressway: Boolean = false
    ): String {
        val defaultAccessExpr = if (allowMotorroad) "true" else "not motorroad=yes"
        val wayUrbanHeader = if (cityFastEscape) {
            """assign isurban = or maxspeed=10|20|30|40|50|60|urban highway=residential|living_street
assign turncost = if junction=roundabout then 0 else if isurban then $urbanTurnCost else $turnCost
assign initialclassifier = if route=ferry then 1 else 0
assign initialcost = if route=ferry then 5000 else if highway=residential|living_street|service then $urbanResidentialEntryCost else 0"""
        } else {
            val nonUrbanInitialCost = if (urbanResidentialEntryCost > 0) {
                "if route=ferry then 5000 else if highway=residential|living_street|service then $urbanResidentialEntryCost else 0"
            } else {
                "if route=ferry then 5000 else 0"
            }
            """assign turncost = if junction=roundabout then 0 else $turnCost
assign initialclassifier = if route=ferry then 1 else 0
assign initialcost = $nonUrbanInitialCost"""
        }

        val ruralCostLadder = """  if highway=motorway|motorway_link then $motorwayCost
  else if highway=trunk|trunk_link then $trunkCost
  else if highway=primary|primary_link then $primaryCost
  else if highway=secondary|secondary_link then $secondaryCost
  else if highway=tertiary|tertiary_link then $tertiaryCost
  else if highway=unclassified then $unclassifiedCost
  else if highway=residential|living_street then $residentialCost
  else if highway=service then $serviceCost
  else if route=ferry then ( if allow_ferries then 5.0 else 10000 )
  else 10.0"""

        val highwayCostBlock = if (cityFastEscape) {
            val urbanFastEscapeLadder = """    if highway=motorway|motorway_link then 1.0
    else if highway=trunk|trunk_link then 1.05
    else if highway=primary|primary_link then 1.15
    else if highway=secondary|secondary_link then 1.6
    else if highway=tertiary|tertiary_link then 2.5
    else if highway=unclassified then 3.8
    else if highway=residential|living_street then 6.5
    else if highway=service then 7.5
    else if route=ferry then ( if allow_ferries then 5.0 else 10000 )
    else 10.0"""
            val expresswayBranch = if (allowUrbanExpressway) {
                "  if and highway=motorway|motorway_link maxspeed=50|60|70|80|90|urban then 1.15\n  else "
            } else {
                "  "
            }
            """${expresswayBranch}if isurban then (
$urbanFastEscapeLadder
  )
  else (
${ruralCostLadder.prependIndent("  ")}
  )"""
        } else {
            ruralCostLadder
        }

        val nodeInitialCostBlock = if (urbanStopNodePenalty > 0) {
            val stopPenalty = urbanStopNodePenalty * 4 / 5
            """assign borderpenalty = if and avoid_borders barrier=border_control then 10000 else 0
assign stoppenalty = if highway=traffic_signals then $urbanStopNodePenalty else if highway=stop then $stopPenalty else 0
assign calmingpenalty = if traffic_calming=bump|hump|table|cushion|choker|chicane then $urbanStopNodePenalty else 0
assign initialcost = if motoaccess then add borderpenalty add stoppenalty calmingpenalty else 1000000"""
        } else {
            """assign borderpenalty = if and avoid_borders barrier=border_control then 10000 else 0
assign initialcost = if motoaccess then borderpenalty else 1000000"""
        }

        return """$PROFILE_MARKER
# $description
---context:global
assign validForCars = true
assign validForBikes = false
assign avoid_borders = 0
assign avoid_motorways = $avoidMotorways
assign allow_ferries = true
assign considerTurnRestrictions = true
assign turnInstructionMode = 3
assign turnInstructionRoundabouts = true
assign correctMisplacedViaPoints = true
assign correctMisplacedViaPointsDistance = 400
assign maxSpeed = $maxSpeed
assign totalMass = 290
assign bikerPower = $bikerPower
assign downhillcost = 0
assign uphillcost = 0

---context:way
$wayUrbanHeader

assign isunpavedsurface =
  or surface=mud|sand|rock|clay|stone|pebblestone|cobblestone|wood|grass_paver
  or tracktype=grade2|grade3|grade4|grade5
     highway=track|path|bridleway|cycleway|footway|pedestrian|steps

assign defaultaccess =
  if access= then $defaultAccessExpr
  else if access=private|no|agricultural then false
  else true

assign motoaccess =
  if motorcycle= then (
    if motor_vehicle= then (
      if vehicle= then defaultaccess
      else not vehicle=private|no|agricultural
    )
    else not motor_vehicle=private|no|agricultural
  )
  else not motorcycle=private|no|agricultural

assign accesspenalty = if motoaccess then 0 else 10000

assign badoneway =
  if reversedirection=yes then (
    if oneway= then junction=roundabout else oneway=yes|true|1
  )
  else oneway=-1

assign onewaypenalty = if badoneway then 10000 else 0

assign costfactor
  if and highway= not route=ferry then 10000
  else if highway=proposed|abandoned|construction then 10000
  else if surface=mud|sand|rock|clay then 10000
  else if tracktype=grade4|grade5 then 10000
  else if isunpavedsurface then 10000
  else min 9999
  add max onewaypenalty accesspenalty
  add ( if surface=unpaved|gravel|fine_gravel|compacted|dirt|earth|ground|grass then 45.0 else 0 )
$highwayCostBlock

assign priorityclassifier =
  if highway=motorway|motorway_link then 30
  else if highway=trunk|trunk_link then 28
  else if highway=primary|primary_link then 26
  else if highway=secondary|secondary_link then 24
  else if highway=tertiary|tertiary_link then 22
  else if highway=unclassified then 20
  else 6

assign isbadoneway = not equal onewaypenalty 0
assign isgoodoneway = if reversedirection=yes then oneway=-1 else if oneway= then junction=roundabout else oneway=yes|true|1
assign isroundabout = junction=roundabout
assign islinktype = highway=motorway_link|trunk_link|primary_link|secondary_link|tertiary_link
assign isgoodforcars = greater priorityclassifier 6
assign classifiermask add isbadoneway add multiply isgoodoneway 2 add multiply isroundabout 4 add multiply islinktype 8 multiply isgoodforcars 16

---context:node
assign defaultaccess = if access= then true else not access=private|no
assign motoaccess =
  if motorcycle= then (
    if motor_vehicle= then (
      if vehicle= then defaultaccess
      else not vehicle=private|no
    )
    else not motor_vehicle=private|no
  )
  else not motorcycle=private|no
$nodeInitialCostBlock
"""
    }

    private fun buildAdventureOffroadBrf(
        description: String,
        maxSpeed: Int,
        bikerPower: Int,
        turnCost: Int,
        trackGrade1To3Cost: String,
        trackGrade4Cost: String,
        trackGrade5Cost: String,
        pathCost: String,
        unclassifiedCost: String,
        tertiaryCost: String,
        secondaryCost: String,
        primaryCost: String,
        residentialCost: String,
        hardTerrainOverrideCost: String? = null,
        downhillCost: Int = 15,
        uphillCost: Int = 10,
        unpavedOverrideCost: String? = null
    ): String = """$PROFILE_MARKER
# $description
---context:global
assign validForCars = true
assign validForBikes = false
assign avoid_borders = 0
assign avoid_unpaved = false
assign consider_elevation = true
assign allow_ferries = true
assign considerTurnRestrictions = true
assign turnInstructionMode = 3
assign turnInstructionRoundabouts = true
assign correctMisplacedViaPoints = true
assign correctMisplacedViaPointsDistance = 400
assign maxSpeed = $maxSpeed
assign totalMass = 245
assign bikerPower = $bikerPower
assign downhillcost = $downhillCost
assign downhillcutoff = 2.0
assign uphillcost = $uphillCost
assign uphillcutoff = 2.0

---context:way
assign turncost = if junction=roundabout then 0 else $turnCost
assign initialclassifier = if route=ferry then 1 else 0
assign initialcost = if route=ferry then 5000 else 0

assign ishardoffroad =
  or highway=path|bridleway
  or tracktype=grade4|grade5
  or surface=mud|sand|rock|clay|earth|grass
     4wd_only=yes
assign isunpaved =
  or highway=track
  or tracktype=grade2|grade3
     surface=unpaved|gravel|fine_gravel|compacted|dirt|ground|stone|pebblestone
assign isgravel = or ishardoffroad isunpaved

assign defaultaccess =
  if access= then not motorroad=yes
  else if access=private|no then false
  else true

assign offroadaccess =
  if motorcycle= then (
    if motor_vehicle= then (
      if vehicle= then defaultaccess
      else not vehicle=private|no
    )
    else not motor_vehicle=private|no
  )
  else not motorcycle=private|no

assign accesspenalty = if offroadaccess then 0 else 10000

assign badoneway =
  if reversedirection=yes then (
    if oneway= then junction=roundabout else oneway=yes|true|1
  )
  else oneway=-1

assign onewaypenalty = if badoneway then 10000 else 0

assign costfactor
  if and highway= not route=ferry then 10000
  else if highway=proposed|abandoned|construction|steps|pedestrian|footway|cycleway then 10000
  else if highway=motorway|motorway_link|trunk|trunk_link then 10000
  else min 9999
  add max onewaypenalty accesspenalty
  ${if (hardTerrainOverrideCost != null) "if ishardoffroad then $hardTerrainOverrideCost\n  else " else ""}${if (unpavedOverrideCost != null) "if isunpaved then $unpavedOverrideCost\n  else " else ""}if highway=track then (
    if tracktype=grade1|grade2|grade3 then $trackGrade1To3Cost
    else if tracktype=grade4 then $trackGrade4Cost
    else if tracktype=grade5 then $trackGrade5Cost
    else $trackGrade1To3Cost
  )
  else if highway=path|bridleway then $pathCost
  else if highway=unclassified then ( if isgravel then $trackGrade1To3Cost else $unclassifiedCost )
  else if highway=tertiary|tertiary_link then $tertiaryCost
  else if highway=secondary|secondary_link then $secondaryCost
  else if highway=primary|primary_link then $primaryCost
  else if highway=residential|living_street|service then $residentialCost
  else if route=ferry then ( if allow_ferries then 5.0 else 10000 )
  else 3.5

assign priorityclassifier =
  if highway=primary|primary_link then 26
  else if highway=secondary|secondary_link then 24
  else if highway=tertiary|tertiary_link then 22
  else if highway=unclassified then 20
  else if highway=track then 8
  else 6

assign isbadoneway = not equal onewaypenalty 0
assign isgoodoneway = if reversedirection=yes then oneway=-1 else if oneway= then junction=roundabout else oneway=yes|true|1
assign isroundabout = junction=roundabout
assign islinktype = highway=motorway_link|trunk_link|primary_link|secondary_link|tertiary_link
assign isgoodforcars = greater priorityclassifier 6
assign classifiermask add isbadoneway add multiply isgoodoneway 2 add multiply isroundabout 4 add multiply islinktype 8 multiply isgoodforcars 16

---context:node
assign defaultaccess = if access= then true else not access=private|no
assign offroadaccess =
  if motorcycle= then (
    if motor_vehicle= then (
      if vehicle= then defaultaccess
      else not vehicle=private|no
    )
    else not motor_vehicle=private|no
  )
  else not motorcycle=private|no
assign borderpenalty = if and avoid_borders barrier=border_control then 10000 else 0
assign initialcost = if offroadaccess then borderpenalty else 1000000
"""

    const val KURVE_TWISTY_BRF = """# KURVE_PROFILE_V9
# KurveCounter Twisty Motorcycle Profile (avoid_motorways = true, vmax 85 km/h)
---context:global
assign validForCars = true
assign validForBikes = false
assign avoid_borders = 0
assign avoid_motorways = true
assign allow_ferries = true
assign considerTurnRestrictions = true
assign turnInstructionMode = 3
assign turnInstructionRoundabouts = true
assign correctMisplacedViaPoints = true
assign correctMisplacedViaPointsDistance = 400
assign maxSpeed = 85
assign totalMass = 290
assign bikerPower = 15000
assign downhillcost = 0
assign uphillcost = 0

---context:way
assign turncost = if junction=roundabout then 0 else 40
assign initialclassifier = if route=ferry then 1 else 0
assign initialcost = if route=ferry then 5000 else 0

assign defaultaccess =
  if access= then not motorroad=yes
  else if access=private|no|agricultural then false
  else true

assign motoaccess =
  if motorcycle= then (
    if motor_vehicle= then (
      if vehicle= then defaultaccess
      else not vehicle=private|no|agricultural
    )
    else not motor_vehicle=private|no|agricultural
  )
  else not motorcycle=private|no|agricultural

assign accesspenalty = if motoaccess then 0 else 10000

assign badoneway =
  if reversedirection=yes then (
    if oneway= then junction=roundabout else oneway=yes|true|1
  )
  else oneway=-1

assign onewaypenalty = if badoneway then 10000 else 0

assign costfactor
  if and highway= not route=ferry then 10000
  else if highway=proposed|abandoned|construction then 10000
  else min 9999
  add max onewaypenalty accesspenalty
  if highway=motorway|motorway_link then ( if avoid_motorways then 10000 else 1.2 )
  else if highway=trunk|trunk_link then ( if avoid_motorways then 10.0 else 1.1 )
  else if highway=primary|primary_link then 1.35
  else if highway=secondary|secondary_link then 1.0
  else if highway=tertiary|tertiary_link then 1.0
  else if highway=unclassified then 1.15
  else if highway=residential|living_street then 2.2
  else if highway=service then 3.5
  else if route=ferry then ( if allow_ferries then 5.0 else 10000 )
  else if highway=cycleway|footway|pedestrian|steps|path|bridleway|track then 10000
  else 10.0

assign priorityclassifier =
  if highway=motorway|motorway_link then 30
  else if highway=trunk|trunk_link then 28
  else if highway=primary|primary_link then 26
  else if highway=secondary|secondary_link then 24
  else if highway=tertiary|tertiary_link then 22
  else if highway=unclassified then 20
  else 6

assign isbadoneway = not equal onewaypenalty 0
assign isgoodoneway = if reversedirection=yes then oneway=-1 else if oneway= then junction=roundabout else oneway=yes|true|1
assign isroundabout = junction=roundabout
assign islinktype = highway=motorway_link|trunk_link|primary_link|secondary_link|tertiary_link
assign isgoodforcars = greater priorityclassifier 6
assign classifiermask add isbadoneway add multiply isgoodoneway 2 add multiply isroundabout 4 add multiply islinktype 8 multiply isgoodforcars 16

---context:node
assign defaultaccess = if access= then true else not access=private|no
assign motoaccess =
  if motorcycle= then (
    if motor_vehicle= then (
      if vehicle= then defaultaccess
      else not vehicle=private|no
    )
    else not motor_vehicle=private|no
  )
  else not motorcycle=private|no
assign borderpenalty = if and avoid_borders barrier=border_control then 10000 else 0
assign initialcost = if motoaccess then borderpenalty else 1000000
"""

    const val KURVE_OFFROAD_BRF = """# KURVE_PROFILE_V9
# KurveCounter Offroad / Enduro / Gravel Profile (avoid_unpaved = false, SRTM elevation)
---context:global
assign validForCars = true
assign validForBikes = false
assign avoid_borders = 0
assign avoid_unpaved = false
assign consider_elevation = true
assign allow_ferries = true
assign considerTurnRestrictions = true
assign turnInstructionMode = 3
assign turnInstructionRoundabouts = true
assign correctMisplacedViaPoints = true
assign correctMisplacedViaPointsDistance = 400
assign maxSpeed = 55
assign totalMass = 250
assign bikerPower = 12000
assign downhillcost = 15
assign downhillcutoff = 2.0
assign uphillcost = 10
assign uphillcutoff = 2.0

---context:way
assign turncost = if junction=roundabout then 0 else 50
assign initialclassifier = if route=ferry then 1 else 0
assign initialcost = if route=ferry then 5000 else 0

assign ispaved = or surface=paved|asphalt|concrete|paving_stones|sett smoothness=excellent|good
assign isgravel = or surface=unpaved|gravel|dirt|ground highway=track

assign defaultaccess =
  if access= then not motorroad=yes
  else if access=private|no then false
  else true

assign offroadaccess =
  if motorcycle= then (
    if motor_vehicle= then (
      if vehicle= then defaultaccess
      else not vehicle=private|no
    )
    else not motor_vehicle=private|no
  )
  else not motorcycle=private|no

assign accesspenalty = if offroadaccess then 0 else 10000

assign badoneway =
  if reversedirection=yes then (
    if oneway= then junction=roundabout else oneway=yes|true|1
  )
  else oneway=-1

assign onewaypenalty = if badoneway then 10000 else 0

assign costfactor
  if and highway= not route=ferry then 10000
  else if highway=proposed|abandoned|construction|steps|pedestrian|footway|cycleway then 10000
  else min 9999
  add max onewaypenalty accesspenalty
  if highway=motorway|motorway_link|trunk|trunk_link then 10000
  else if highway=track then (
    if tracktype=grade1|grade2|grade3 then 1.0
    else if tracktype=grade4|grade5 then 1.15
    else 1.0
  )
  else if highway=path|bridleway then 1.15
  else if highway=unclassified then ( if isgravel then 1.0 else 2.6 )
  else if highway=tertiary|tertiary_link then ( if isgravel then 1.1 else 4.5 )
  else if highway=secondary|secondary_link then 6.5
  else if highway=primary|primary_link then 10.0
  else if highway=residential|living_street|service then 3.0
  else if route=ferry then ( if allow_ferries then 5.0 else 10000 )
  else if avoid_unpaved then 5.0
  else 3.0

assign priorityclassifier =
  if highway=primary|primary_link then 26
  else if highway=secondary|secondary_link then 24
  else if highway=tertiary|tertiary_link then 22
  else if highway=unclassified then 20
  else if highway=track then 8
  else 6

assign isbadoneway = not equal onewaypenalty 0
assign isgoodoneway = if reversedirection=yes then oneway=-1 else if oneway= then junction=roundabout else oneway=yes|true|1
assign isroundabout = junction=roundabout
assign islinktype = highway=motorway_link|trunk_link|primary_link|secondary_link|tertiary_link
assign isgoodforcars = greater priorityclassifier 6
assign classifiermask add isbadoneway add multiply isgoodoneway 2 add multiply isroundabout 4 add multiply islinktype 8 multiply isgoodforcars 16

---context:node
assign defaultaccess = if access= then true else not access=private|no
assign offroadaccess =
  if motorcycle= then (
    if motor_vehicle= then (
      if vehicle= then defaultaccess
      else not vehicle=private|no
    )
    else not motor_vehicle=private|no
  )
  else not motorcycle=private|no
assign borderpenalty = if and avoid_borders barrier=border_control then 10000 else 0
assign initialcost = if offroadaccess then borderpenalty else 1000000
"""

    const val KURVE_MOTO_FAST_BRF = """# KURVE_PROFILE_V9
# KurveCounter Fast Motorcycle Touring Profile (avoid_motorways = false, vmax 120 km/h)
---context:global
assign validForCars = true
assign validForBikes = false
assign avoid_borders = 0
assign avoid_motorways = false
assign allow_ferries = true
assign considerTurnRestrictions = true
assign turnInstructionMode = 3
assign turnInstructionRoundabouts = true
assign correctMisplacedViaPoints = true
assign correctMisplacedViaPointsDistance = 400
assign maxSpeed = 120
assign totalMass = 290
assign bikerPower = 35000
assign downhillcost = 0
assign uphillcost = 0

---context:way
assign isurban = or maxspeed=10|20|30|40|50|60|urban highway=residential|living_street
assign turncost = if junction=roundabout then 0 else if isurban then 180 else 110
assign initialclassifier = if route=ferry then 1 else 0
assign initialcost = if route=ferry then 5000 else if highway=residential|living_street|service then 260 else 0

assign defaultaccess =
  if access= then true
  else if access=private|no|agricultural then false
  else true

assign motoaccess =
  if motorcycle= then (
    if motor_vehicle= then (
      if vehicle= then defaultaccess
      else not vehicle=private|no|agricultural
    )
    else not motor_vehicle=private|no|agricultural
  )
  else not motorcycle=private|no|agricultural

assign accesspenalty = if motoaccess then 0 else 10000

assign badoneway =
  if reversedirection=yes then (
    if oneway= then junction=roundabout else oneway=yes|true|1
  )
  else oneway=-1

assign onewaypenalty = if badoneway then 10000 else 0

assign costfactor
  if and highway= not route=ferry then 10000
  else if highway=proposed|abandoned|construction then 10000
  else if highway=track|path|bridleway|cycleway|footway|pedestrian|steps then 10000
  else min 9999
  add max onewaypenalty accesspenalty
  if isurban then (
    if highway=motorway|motorway_link then 1.0
    else if highway=trunk|trunk_link then 1.05
    else if highway=primary|primary_link then 1.15
    else if highway=secondary|secondary_link then 1.6
    else if highway=tertiary|tertiary_link then 2.5
    else if highway=unclassified then 3.8
    else if highway=residential|living_street then 6.5
    else if highway=service then 7.5
    else if route=ferry then ( if allow_ferries then 5.0 else 10000 )
    else 10.0
  )
  else (
    if highway=motorway|motorway_link then 1.0
    else if highway=trunk|trunk_link then 1.0
    else if highway=primary|primary_link then 1.05
    else if highway=secondary|secondary_link then 1.2
    else if highway=tertiary|tertiary_link then 1.45
    else if highway=unclassified then 1.8
    else if highway=residential|living_street then 2.8
    else if highway=service then 4.5
    else if route=ferry then ( if allow_ferries then 5.0 else 10000 )
    else 10.0
  )

assign priorityclassifier =
  if highway=motorway|motorway_link then 30
  else if highway=trunk|trunk_link then 28
  else if highway=primary|primary_link then 26
  else if highway=secondary|secondary_link then 24
  else if highway=tertiary|tertiary_link then 22
  else if highway=unclassified then 20
  else 6

assign isbadoneway = not equal onewaypenalty 0
assign isgoodoneway = if reversedirection=yes then oneway=-1 else if oneway= then junction=roundabout else oneway=yes|true|1
assign isroundabout = junction=roundabout
assign islinktype = highway=motorway_link|trunk_link|primary_link|secondary_link|tertiary_link
assign isgoodforcars = greater priorityclassifier 6
assign classifiermask add isbadoneway add multiply isgoodoneway 2 add multiply isroundabout 4 add multiply islinktype 8 multiply isgoodforcars 16

---context:node
assign defaultaccess = if access= then true else not access=private|no
assign motoaccess =
  if motorcycle= then (
    if motor_vehicle= then (
      if vehicle= then defaultaccess
      else not vehicle=private|no
    )
    else not motor_vehicle=private|no
  )
  else not motorcycle=private|no
assign borderpenalty = if and avoid_borders barrier=border_control then 10000 else 0
assign stoppenalty = if highway=traffic_signals then 45 else if highway=stop then 36 else 0
assign calmingpenalty = if traffic_calming=bump|hump|table|cushion|choker|chicane then 45 else 0
assign initialcost = if motoaccess then add borderpenalty add stoppenalty calmingpenalty else 1000000
"""

    const val KURVE_NO_ENDURO_BRF = """# KURVE_PROFILE_V9
# KurveCounter Strictly Paved Motorcycle Profile (zero gravel/offroad)
---context:global
assign validForCars = true
assign validForBikes = false
assign avoid_borders = 0
assign avoid_motorways = false
assign allow_ferries = true
assign considerTurnRestrictions = true
assign turnInstructionMode = 3
assign turnInstructionRoundabouts = true
assign correctMisplacedViaPoints = true
assign correctMisplacedViaPointsDistance = 400
assign maxSpeed = 95
assign totalMass = 290
assign bikerPower = 20000
assign downhillcost = 0
assign uphillcost = 0

---context:way
assign turncost = if junction=roundabout then 0 else 35
assign initialclassifier = if route=ferry then 1 else 0
assign initialcost = if route=ferry then 5000 else 0

assign isunpavedsurface =
  or surface=unpaved|gravel|dirt|sand|mud|grass|ground|earth|rock|stone|cobblestone
     tracktype=grade2|grade3|grade4|grade5

assign defaultaccess =
  if access= then not motorroad=yes
  else if access=private|no|agricultural then false
  else true

assign motoaccess =
  if motorcycle= then (
    if motor_vehicle= then (
      if vehicle= then defaultaccess
      else not vehicle=private|no|agricultural
    )
    else not motor_vehicle=private|no|agricultural
  )
  else not motorcycle=private|no|agricultural

assign accesspenalty = if motoaccess then 0 else 10000

assign badoneway =
  if reversedirection=yes then (
    if oneway= then junction=roundabout else oneway=yes|true|1
  )
  else oneway=-1

assign onewaypenalty = if badoneway then 10000 else 0

assign costfactor
  if and highway= not route=ferry then 10000
  else if highway=proposed|abandoned|construction then 10000
  else if highway=track|path|bridleway|cycleway|footway|pedestrian|steps then 10000
  else if isunpavedsurface then 10000
  else min 9999
  add max onewaypenalty accesspenalty
  if highway=secondary|secondary_link then 1.0
  else if highway=primary|primary_link then 1.05
  else if highway=trunk|trunk_link then 1.1
  else if highway=tertiary|tertiary_link then 1.15
  else if highway=motorway|motorway_link then 1.3
  else if highway=unclassified then 1.35
  else if highway=residential|living_street then 2.3
  else if highway=service then 3.5
  else if route=ferry then ( if allow_ferries then 5.0 else 10000 )
  else 10.0

assign priorityclassifier =
  if highway=motorway|motorway_link then 30
  else if highway=trunk|trunk_link then 28
  else if highway=primary|primary_link then 26
  else if highway=secondary|secondary_link then 24
  else if highway=tertiary|tertiary_link then 22
  else if highway=unclassified then 20
  else 6

assign isbadoneway = not equal onewaypenalty 0
assign isgoodoneway = if reversedirection=yes then oneway=-1 else if oneway= then junction=roundabout else oneway=yes|true|1
assign isroundabout = junction=roundabout
assign islinktype = highway=motorway_link|trunk_link|primary_link|secondary_link|tertiary_link
assign isgoodforcars = greater priorityclassifier 6
assign classifiermask add isbadoneway add multiply isgoodoneway 2 add multiply isroundabout 4 add multiply islinktype 8 multiply isgoodforcars 16

---context:node
assign defaultaccess = if access= then true else not access=private|no
assign motoaccess =
  if motorcycle= then (
    if motor_vehicle= then (
      if vehicle= then defaultaccess
      else not vehicle=private|no
    )
    else not motor_vehicle=private|no
  )
  else not motorcycle=private|no
assign borderpenalty = if and avoid_borders barrier=border_control then 10000 else 0
assign initialcost = if motoaccess then borderpenalty else 1000000
"""

    const val KURVE_MOSTLY_ENDURO_BRF = """# KURVE_PROFILE_V9
# KurveCounter Mostly OffRoad Profile (aggressively prefers gravel/tracks/trails, avoids highways/asphalt)
---context:global
assign validForCars = true
assign validForBikes = false
assign avoid_borders = 0
assign avoid_unpaved = false
assign consider_elevation = true
assign allow_ferries = true
assign considerTurnRestrictions = true
assign turnInstructionMode = 3
assign turnInstructionRoundabouts = true
assign correctMisplacedViaPoints = true
assign correctMisplacedViaPointsDistance = 400
assign maxSpeed = 50
assign totalMass = 240
assign bikerPower = 12000
assign downhillcost = 0
assign downhillcutoff = 2.0
assign uphillcost = 0
assign uphillcutoff = 2.0

---context:way
assign turncost = if junction=roundabout then 0 else 50
assign initialclassifier = if route=ferry then 1 else 0
assign initialcost = if route=ferry then 5000 else 0

assign ishardoffroad =
  or highway=path|bridleway
  or tracktype=grade4|grade5
  or surface=mud|sand|rock|clay|earth|grass
     4wd_only=yes
assign isunpaved =
  or highway=track
  or tracktype=grade2|grade3
     surface=unpaved|gravel|fine_gravel|compacted|dirt|ground|stone|pebblestone

assign defaultaccess =
  if access= then not motorroad=yes
  else if access=private|no then false
  else true

assign offroadaccess =
  if motorcycle= then (
    if motor_vehicle= then (
      if vehicle= then defaultaccess
      else not vehicle=private|no
    )
    else not motor_vehicle=private|no
  )
  else not motorcycle=private|no

assign accesspenalty = if offroadaccess then 0 else 10000

assign badoneway =
  if reversedirection=yes then (
    if oneway= then junction=roundabout else oneway=yes|true|1
  )
  else oneway=-1

assign onewaypenalty = if badoneway then 10000 else 0

assign costfactor
  if and highway= not route=ferry then 10000
  else if highway=proposed|abandoned|construction|steps|pedestrian|footway|cycleway then 10000
  else if highway=motorway|motorway_link|trunk|trunk_link then 10000
  else min 9999
  add max onewaypenalty accesspenalty
  if ishardoffroad then 1.05
  else if isunpaved then 1.0
  else if highway=unclassified then 3.2
  else if highway=tertiary|tertiary_link then 5.5
  else if highway=secondary|secondary_link then 8.0
  else if highway=primary|primary_link then 12.0
  else if highway=residential|living_street|service then 3.5
  else if route=ferry then ( if allow_ferries then 5.0 else 10000 )
  else 3.5

assign priorityclassifier =
  if highway=primary|primary_link then 26
  else if highway=secondary|secondary_link then 24
  else if highway=tertiary|tertiary_link then 22
  else if highway=unclassified then 20
  else if highway=track then 8
  else 6

assign isbadoneway = not equal onewaypenalty 0
assign isgoodoneway = if reversedirection=yes then oneway=-1 else if oneway= then junction=roundabout else oneway=yes|true|1
assign isroundabout = junction=roundabout
assign islinktype = highway=motorway_link|trunk_link|primary_link|secondary_link|tertiary_link
assign isgoodforcars = greater priorityclassifier 6
assign classifiermask add isbadoneway add multiply isgoodoneway 2 add multiply isroundabout 4 add multiply islinktype 8 multiply isgoodforcars 16

---context:node
assign defaultaccess = if access= then true else not access=private|no
assign offroadaccess =
  if motorcycle= then (
    if motor_vehicle= then (
      if vehicle= then defaultaccess
      else not vehicle=private|no
    )
    else not motor_vehicle=private|no
  )
  else not motorcycle=private|no
assign borderpenalty = if and avoid_borders barrier=border_control then 10000 else 0
assign initialcost = if offroadaccess then borderpenalty else 1000000
"""

    const val KURVE_SCENIC_BRF = """# KURVE_PROFILE_V9
# KurveCounter Scenic Motorcycle Profile (avoid_motorways = true, scenic backroads)
---context:global
assign validForCars = true
assign validForBikes = false
assign avoid_borders = 0
assign avoid_motorways = true
assign allow_ferries = true
assign considerTurnRestrictions = true
assign turnInstructionMode = 3
assign turnInstructionRoundabouts = true
assign correctMisplacedViaPoints = true
assign correctMisplacedViaPointsDistance = 400
assign maxSpeed = 85
assign totalMass = 290
assign bikerPower = 15000
assign downhillcost = 0
assign uphillcost = 0

---context:way
assign turncost = if junction=roundabout then 0 else 40
assign initialclassifier = if route=ferry then 1 else 0
assign initialcost = if route=ferry then 5000 else 0

assign defaultaccess =
  if access= then not motorroad=yes
  else if access=private|no|agricultural then false
  else true

assign motoaccess =
  if motorcycle= then (
    if motor_vehicle= then (
      if vehicle= then defaultaccess
      else not vehicle=private|no|agricultural
    )
    else not motor_vehicle=private|no|agricultural
  )
  else not motorcycle=private|no|agricultural

assign accesspenalty = if motoaccess then 0 else 10000

assign badoneway =
  if reversedirection=yes then (
    if oneway= then junction=roundabout else oneway=yes|true|1
  )
  else oneway=-1

assign onewaypenalty = if badoneway then 10000 else 0

assign costfactor
  if and highway= not route=ferry then 10000
  else if highway=proposed|abandoned|construction then 10000
  else if highway=cycleway|footway|pedestrian|steps|path|bridleway|track then 10000
  else min 9999
  add max onewaypenalty accesspenalty
  if highway=motorway|motorway_link then 10000
  else if highway=trunk|trunk_link then 8.5
  else if highway=primary|primary_link then 1.6
  else if highway=secondary|secondary_link then 1.0
  else if highway=tertiary|tertiary_link then 1.0
  else if highway=unclassified then 1.0
  else if highway=residential|living_street then 3.2
  else if highway=service then 4.2
  else if route=ferry then ( if allow_ferries then 5.0 else 10000 )
  else 10.0

assign priorityclassifier =
  if highway=motorway|motorway_link then 30
  else if highway=trunk|trunk_link then 28
  else if highway=primary|primary_link then 26
  else if highway=secondary|secondary_link then 24
  else if highway=tertiary|tertiary_link then 22
  else if highway=unclassified then 20
  else 6

assign isbadoneway = not equal onewaypenalty 0
assign isgoodoneway = if reversedirection=yes then oneway=-1 else if oneway= then junction=roundabout else oneway=yes|true|1
assign isroundabout = junction=roundabout
assign islinktype = highway=motorway_link|trunk_link|primary_link|secondary_link|tertiary_link
assign isgoodforcars = greater priorityclassifier 6
assign classifiermask add isbadoneway add multiply isgoodoneway 2 add multiply isroundabout 4 add multiply islinktype 8 multiply isgoodforcars 16

---context:node
assign defaultaccess = if access= then true else not access=private|no
assign motoaccess =
  if motorcycle= then (
    if motor_vehicle= then (
      if vehicle= then defaultaccess
      else not vehicle=private|no
    )
    else not motor_vehicle=private|no
  )
  else not motorcycle=private|no
assign borderpenalty = if and avoid_borders barrier=border_control then 10000 else 0
assign initialcost = if motoaccess then borderpenalty else 1000000
"""

    val KURVE_ROAD_FAST_BRF: String = buildStrictRoadBrf(
        description = "KurveCounter Strictly Paved Fast Road Profile (vmax 125 km/h)",
        avoidMotorways = false,
        maxSpeed = 125,
        bikerPower = 35000,
        turnCost = 110,
        motorwayCost = "1.0",
        trunkCost = "1.05",
        primaryCost = "1.2",
        secondaryCost = "1.8",
        tertiaryCost = "2.6",
        unclassifiedCost = "4.0",
        residentialCost = "6.5",
        allowMotorroad = true,
        cityFastEscape = true,
        urbanTurnCost = 180,
        urbanResidentialEntryCost = 260,
        urbanStopNodePenalty = 45
    )

    val KURVE_ROAD_TOURING_BRF: String = buildStrictRoadBrf(
        description = "KurveCounter Strictly Paved Touring Flow Profile",
        avoidMotorways = false,
        maxSpeed = 105,
        bikerPower = 26000,
        turnCost = 95,
        motorwayCost = "2.1",
        trunkCost = "1.05",
        primaryCost = "1.0",
        secondaryCost = "1.15",
        tertiaryCost = "2.0",
        unclassifiedCost = "3.0",
        residentialCost = "6.2",
        allowMotorroad = true,
        cityFastEscape = true,
        urbanTurnCost = 170,
        urbanResidentialEntryCost = 250,
        urbanStopNodePenalty = 45,
        allowUrbanExpressway = true
    )

    val KURVE_ROAD_CURVY_BRF: String = buildStrictRoadBrf(
        description = "KurveCounter Strictly Paved Curvy Road Profile",
        avoidMotorways = true,
        maxSpeed = 90,
        bikerPower = 18000,
        turnCost = 25,
        motorwayCost = "10000",
        trunkCost = "8.9",
        primaryCost = "1.95",
        secondaryCost = "1.05",
        tertiaryCost = "1.0",
        unclassifiedCost = "1.3",
        residentialCost = "3.55",
        allowMotorroad = true,
        cityFastEscape = true,
        urbanTurnCost = 160,
        urbanResidentialEntryCost = 220,
        urbanStopNodePenalty = 40,
        allowUrbanExpressway = true
    )

    val KURVE_ROAD_EXTRA_CURVY_BRF: String = buildStrictRoadBrf(
        description = "KurveCounter Strictly Paved Extra Curvy (Longer) Profile",
        avoidMotorways = true,
        maxSpeed = 85,
        bikerPower = 15000,
        turnCost = 10,
        motorwayCost = "10000",
        trunkCost = "10000",
        primaryCost = "6.0",
        secondaryCost = "1.9",
        tertiaryCost = "1.06",
        unclassifiedCost = "1.0",
        residentialCost = "5.6",
        allowMotorroad = true,
        cityFastEscape = true,
        urbanTurnCost = 160,
        urbanResidentialEntryCost = 220,
        urbanStopNodePenalty = 40,
        allowUrbanExpressway = true
    )

    val KURVE_ROAD_SCENIC_BRF: String = buildStrictRoadBrf(
        description = "KurveCounter Strictly Paved Scenic Backroads Profile",
        avoidMotorways = true,
        maxSpeed = 85,
        bikerPower = 15000,
        turnCost = 20,
        motorwayCost = "10000",
        trunkCost = "9.8",
        primaryCost = "2.6",
        secondaryCost = "1.1",
        tertiaryCost = "1.0",
        unclassifiedCost = "1.15",
        residentialCost = "4.35",
        allowMotorroad = true,
        cityFastEscape = true,
        urbanTurnCost = 150,
        urbanResidentialEntryCost = 200,
        urbanStopNodePenalty = 35,
        allowUrbanExpressway = true
    )

    val KURVE_ROAD_SCOOTER_BRF: String = buildStrictRoadBrf(
        description = "KurveCounter Strictly Paved Scooter / Urban Profile (vmax 65 km/h)",
        avoidMotorways = true,
        maxSpeed = 65,
        bikerPower = 8500,
        turnCost = 25,
        motorwayCost = "10000",
        trunkCost = "10000",
        primaryCost = "1.35",
        secondaryCost = "1.05",
        tertiaryCost = "1.0",
        unclassifiedCost = "1.15",
        residentialCost = "1.35",
        serviceCost = "2.5",
        allowMotorroad = false,
        cityFastEscape = false
    )

    val KURVE_ADVENTURE_MIX_BRF: String = buildAdventureOffroadBrf(
        description = "KurveCounter Adventure Mix Profile (paved backroads + grade1-3 gravel)",
        maxSpeed = 70,
        bikerPower = 16000,
        turnCost = 40,
        trackGrade1To3Cost = "1.0",
        trackGrade4Cost = "2.2",
        trackGrade5Cost = "2.4",
        pathCost = "3.2",
        unclassifiedCost = "1.15",
        tertiaryCost = "1.20",
        secondaryCost = "1.40",
        primaryCost = "2.6",
        residentialCost = "2.2"
    )

    val KURVE_GRAVEL_EXPLORER_BRF: String = buildAdventureOffroadBrf(
        description = "KurveCounter Gravel Explorer Profile (strongly prefers gravel/unpaved tracks)",
        maxSpeed = 60,
        bikerPower = 13500,
        turnCost = 45,
        trackGrade1To3Cost = "1.0",
        trackGrade4Cost = "1.35",
        trackGrade5Cost = "1.55",
        pathCost = "2.0",
        unclassifiedCost = "2.0",
        tertiaryCost = "3.2",
        secondaryCost = "4.5",
        primaryCost = "7.0",
        residentialCost = "2.6"
    )

    val KURVE_HARD_ENDURO_BRF: String = buildAdventureOffroadBrf(
        description = "KurveCounter Hard OffRoad Profile (trails/paths/mud/rock/grade4-5/4wd_only)",
        maxSpeed = 45,
        bikerPower = 11000,
        turnCost = 50,
        trackGrade1To3Cost = "1.30",
        trackGrade4Cost = "1.0",
        trackGrade5Cost = "1.0",
        pathCost = "1.0",
        unclassifiedCost = "5.5",
        tertiaryCost = "9.0",
        secondaryCost = "13.0",
        primaryCost = "18.0",
        residentialCost = "5.5",
        hardTerrainOverrideCost = "1.0",
        downhillCost = 0,
        uphillCost = 0,
        unpavedOverrideCost = "1.30"
    )

    val ALL_KURVE_BRF_PROFILES: Map<String, String> = linkedMapOf(
        "kurve-twisty.brf" to KURVE_TWISTY_BRF,
        "kurve-offroad.brf" to KURVE_OFFROAD_BRF,
        "kurve-moto-fast.brf" to KURVE_MOTO_FAST_BRF,
        "kurve-no-enduro.brf" to KURVE_NO_ENDURO_BRF,
        "kurve-mostly-enduro.brf" to KURVE_MOSTLY_ENDURO_BRF,
        "kurve-scenic.brf" to KURVE_SCENIC_BRF,
        "kurve-road-fast.brf" to KURVE_ROAD_FAST_BRF,
        "kurve-road-touring.brf" to KURVE_ROAD_TOURING_BRF,
        "kurve-road-curvy.brf" to KURVE_ROAD_CURVY_BRF,
        "kurve-road-extra-curvy.brf" to KURVE_ROAD_EXTRA_CURVY_BRF,
        "kurve-road-scenic.brf" to KURVE_ROAD_SCENIC_BRF,
        "kurve-road-scooter.brf" to KURVE_ROAD_SCOOTER_BRF,
        "kurve-adventure-mix.brf" to KURVE_ADVENTURE_MIX_BRF,
        "kurve-gravel-explorer.brf" to KURVE_GRAVEL_EXPLORER_BRF,
        "kurve-hard-enduro.brf" to KURVE_HARD_ENDURO_BRF
    )
}

object BrouterSegmentManager {
    private const val BASE_URL = "https://brouter.de/brouter/segments4/"
    private const val LOOKUPS_URL = "https://brouter.de/brouter/profiles2/lookups.dat"
    private const val USER_AGENT = "KurveCounter/1.0 (Android)"
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    private val _downloads = MutableStateFlow<Map<String, Rd5DownloadState>>(emptyMap())
    val downloads: StateFlow<Map<String, Rd5DownloadState>> = _downloads.asStateFlow()

    private val _routingStatus = MutableStateFlow<String?>(null)
    val routingStatus: StateFlow<String?> = _routingStatus.asStateFlow()

    private val autoBootstrappedSegments = ConcurrentHashMap.newKeySet<String>()
    private val segmentEnsureMutex = Mutex()
    private val fileDownloadLocks = ConcurrentHashMap<String, Mutex>()

    /**
     * BRouter 5x5 degree segment naming across all 4 hemispheres:
     * e.g. Slovakia (48.1, 17.1) -> E15_N45.rd5, Thailand (13.7, 100.5) -> E100_N10.rd5,
     * Egypt (30.0, 31.2) -> E30_N30.rd5, New York (40.7, -74.0) -> W75_N40.rd5,
     * Sydney (-33.8, 151.2) -> E150_S35.rd5.
     */
    fun rd5FilenameFor(lat: Double, lon: Double): String {
        val safeLat = if (lat.isFinite()) lat.coerceIn(-85.0, 84.999) else 0.0
        val safeLon = if (lon.isFinite()) lon.coerceIn(-180.0, 179.999) else 0.0
        val lonBase = floor(safeLon / 5.0).toInt() * 5
        val latBase = floor(safeLat / 5.0).toInt() * 5
        val lonPrefix = if (lonBase >= 0) "E${lonBase}" else "W${-lonBase}"
        val latPrefix = if (latBase >= 0) "N${latBase}" else "S${-latBase}"
        return "${lonPrefix}_${latPrefix}.rd5"
    }

    /**
     * Parses a BRouter 5°×5° segment filename (e.g. `E100_N10.rd5`, `E95_N5.rd5`, `W75_N40.rd5`, `E150_S35.rd5`)
     * into its exact geographic 5°×5° bounding box and human-readable region hint.
     */
    fun parseRd5TileInfo(filename: String): Rd5TileInfo? {
        val match = Regex("""^([EW])(\d+)_([NS])(\d+)\.rd5$""", RegexOption.IGNORE_CASE)
            .matchEntire(filename.trim()) ?: return null
        val lonDir = match.groupValues[1].uppercase()
        val lonNum = match.groupValues[2].toIntOrNull() ?: return null
        val latDir = match.groupValues[3].uppercase()
        val latNum = match.groupValues[4].toIntOrNull() ?: return null
        val westLon = if (lonDir == "E") lonNum else -lonNum
        val southLat = if (latDir == "N") latNum else -latNum
        val eastLon = westLon + 5
        val northLat = southLat + 5
        val (hintEn, hintSk, hintTh) = when (filename.uppercase()) {
            "E15_N45.RD5" -> Triple("Slovakia / Austria / Hungary / N. Balkans", "Slovensko / Rakúsko / Maďarsko", "สโลวาเกีย / ออสเตรีย / ฮังการี / บอลข่านเหนือ")
            "E20_N45.RD5" -> Triple("Eastern Slovakia / Romania / E. Hungary", "Východné Slovensko / Rumunsko", "สโลวาเกียตะวันออก / โรมาเนีย / ฮังการีตะวันออก")
            "E10_N45.RD5" -> Triple("Alps / W. Austria / N. Italy / S. Germany", "Alpy / Z. Rakúsko / S. Taliansko", "เทือกเขาแอลป์ / ออสเตรียตะวันตก / อิตาลีเหนือ / เยอรมนีใต้")
            "E15_N50.RD5" -> Triple("Poland / N. Czechia / E. Germany", "Poľsko / S. Česko / V. Nemecko", "โปแลนด์ / เช็กเกียเหนือ / เยอรมนีตะวันออก")
            "E100_N10.RD5" -> Triple("Central Thailand / Bangkok / Gulf of Thailand", "Stredné Thajsko / Bangkok", "ภาคกลางของไทย / กรุงเทพฯ / อ่าวไทย")
            "E95_N5.RD5" -> Triple("Southern Thailand / Phuket / Andaman Coast", "Južné Thajsko / Phuket / Andamanské pobrežie", "ภาคใต้ของไทย / ภูเก็ต / ฝั่งอันดามัน")
            "E95_N15.RD5" -> Triple("Northern Thailand / Chiang Mai / Mae Hong Son", "Severné Thajsko / Chiang Mai", "ภาคเหนือของไทย / เชียงใหม่ / แม่ฮ่องสอน")
            "E100_N15.RD5" -> Triple("NE Thailand / Isan / Laos border", "SV Thajsko / Isan / hranica s Laosom", "ภาคอีสาน / ชายแดนลาว")
            "E100_N20.RD5" -> Triple("Northern Laos / Luang Namtha / Luang Prabang / Chiang Rai", "Severný Laos / Luang Namtha / Luang Prabang / Chiang Rai", "ลาวเหนือ / หลวงน้ำทา / หลวงพระบาง / เชียงราย")
            "E105_N10.RD5" -> Triple("Southern Laos / 4000 Islands / N. Cambodia", "Južný Laos / 4000 ostrovov / S. Kambodža", "ลาวใต้ / สี่พันดอน / กัมพูชาเหนือ")
            "E105_N15.RD5" -> Triple("Central & Southern Laos / Pakse / Bolaven Plateau", "Stredný a južný Laos / Pakse / planina Bolaven", "ลาวกลางและใต้ / ปากเซ / ที่ราบสูงโบลาเวน")
            "E105_N20.RD5" -> Triple("NE Laos / Xam Neua / N. Vietnam", "SV Laos / Xam Neua / S. Vietnam", "ลาวตะวันออกเฉียงเหนือ / ซำเหนือ / เวียดนามเหนือ")
            "E30_N30.RD5" -> Triple("Northern Egypt / Cairo / Nile Delta / Sinai", "Severný Egypt / Káhira / Sinaj", "อียิปต์เหนือ / ไคโร / สามเหลี่ยมปากแม่น้ำไนล์ / ไซนาย")
            "E30_N25.RD5" -> Triple("Central & Upper Egypt / Luxor / Red Sea", "Stredný a Horný Egypt / Luxor / Červené more", "อียิปต์กลางและตอนบน / ลักซอร์ / ทะเลแดง")
            "E25_N30.RD5" -> Triple("Western Egypt / Alexandria / Marsa Matruh", "Západný Egypt / Alexandria", "อียิปต์ตะวันตก / อเล็กซานเดรีย / มาร์ซา มาทรูห์")
            "W75_N40.RD5" -> Triple("US Northeast / New York / New England", "SV USA / New York", "ตะวันออกเฉียงเหนือสหรัฐฯ / นิวยอร์ก / นิวอิงแลนด์")
            "E150_S35.RD5" -> Triple("SE Australia / Sydney / Canberra", "JV Austrália / Sydney", "ตะวันออกเฉียงใต้ออสเตรเลีย / ซิดนีย์ / แคนเบอร์รา")
            else -> {
                val hemiEn = "${if (southLat >= 0) "Northern" else "Southern"} ${if (westLon >= 0) "Eastern" else "Western"} grid"
                val hemiSk = "5°×5° sieť (${if (southLat >= 0) "S" else "J"}, ${if (westLon >= 0) "V" else "Z"})"
                val hemiTh = "ตารางพิกัด 5°×5° (${if (southLat >= 0) "เหนือ" else "ใต้"}, ${if (westLon >= 0) "ตะวันออก" else "ตะวันตก"})"
                Triple(hemiEn, hemiSk, hemiTh)
            }
        }
        return Rd5TileInfo(
            filename = filename,
            southLat = southLat,
            northLat = northLat,
            westLon = westLon,
            eastLon = eastLon,
            regionHintEn = hintEn,
            regionHintSk = hintSk,
            regionHintTh = hintTh
        )
    }

    fun describeRd5Tile(filename: String, lang: AppLang): String {
        val info = parseRd5TileInfo(filename) ?: return filename
        return info.formatSummary(lang)
    }

    fun describeRd5Tile(filename: String, langCode: String): String =
        describeRd5Tile(filename, AppLang.fromCode(langCode))

    fun describeRd5Tile(filename: String, isSk: Boolean = false): String =
        describeRd5Tile(filename, if (isSk) AppLang.SK else AppLang.EN)

    fun requiredRd5FilesForWaypoints(waypoints: List<RouteWaypoint>): List<String> {
        val valid = waypoints.filter { it.latitude.isFinite() && it.longitude.isFinite() }
        if (valid.isEmpty()) return emptyList()
        val files = linkedSetOf<String>()
        val minLat = valid.minOf { it.latitude.coerceIn(-85.0, 84.999) }
        val maxLat = valid.maxOf { it.latitude.coerceIn(-85.0, 84.999) }
        val minLon = valid.minOf { it.longitude.coerceIn(-180.0, 179.999) }
        val maxLon = valid.maxOf { it.longitude.coerceIn(-180.0, 179.999) }
        val latStart = floor(minLat / 5.0).toInt() * 5
        val latEnd = floor(maxLat / 5.0).toInt() * 5
        val lonStart = floor(minLon / 5.0).toInt() * 5
        val lonEnd = floor(maxLon / 5.0).toInt() * 5
        for (la in latStart..latEnd step 5) {
            for (lo in lonStart..lonEnd step 5) {
                files.add(rd5FilenameFor(la + 0.1, lo + 0.1))
                if (files.size >= 16) return files.toList()
            }
        }
        return files.toList()
    }

    /**
     * Automatically prepares local BRouter data (lookups.dat + current 5x5° .rd5 segment)
     * in the background when the user has a GPS fix or opens navigation.
     */
    suspend fun ensureLocalDataForPoint(context: Context, lat: Double, lon: Double) {
        if (!lat.isFinite() || !lon.isFinite() || (lat == 0.0 && lon == 0.0)) return
        BrouterAssetInstaller.ensureInstalled(context)
        val lookups = File(BrouterAssetInstaller.profilesDir(context), "lookups.dat")
        if (!lookups.exists() || lookups.length() == 0L) {
            val lookupsRes = downloadLookupsDat(context)
            if (lookupsRes.isFailure) return
        }
        val segName = rd5FilenameFor(lat, lon)
        val segFile = File(BrouterAssetInstaller.segmentsDir(context), segName)
        if (segFile.exists() && segFile.length() > 0L) return
        if (!autoBootstrappedSegments.add(segName)) return
        val lang = AppLang.fromCode(TelemetryPreferences(context).appLanguageCode)
        try {
            _routingStatus.value = when (lang) {
                AppLang.SK -> "Sťahujem lokálne mapové dáta ($segName)…"
                AppLang.TH -> "กำลังดาวน์โหลดข้อมูลเส้นทางออฟไลน์ ($segName)…"
                AppLang.EN -> "Downloading local routing data ($segName)…"
            }
            downloadSegment(context, segName)
        } finally {
            _routingStatus.value = null
        }
    }

    /**
     * Ensures all required .rd5 segments for [waypoints] are downloaded locally before routing.
     */
    suspend fun ensureSegmentsForWaypoints(
        context: Context,
        waypoints: List<RouteWaypoint>
    ): Result<List<File>> = segmentEnsureMutex.withLock {
        val lang = AppLang.fromCode(TelemetryPreferences(context).appLanguageCode)
        BrouterAssetInstaller.ensureInstalled(context)
        val lookups = File(BrouterAssetInstaller.profilesDir(context), "lookups.dat")
        if (!lookups.exists() || lookups.length() == 0L) {
            _routingStatus.value = when (lang) {
                AppLang.SK -> "Sťahujem BRouter lookups.dat…"
                AppLang.TH -> "กำลังดาวน์โหลดไฟล์ BRouter lookups.dat…"
                AppLang.EN -> "Downloading BRouter lookups.dat…"
            }
            val lookupsRes = downloadLookupsDat(context)
            if (lookupsRes.isFailure) {
                _routingStatus.value = null
                return@withLock Result.failure(
                    lookupsRes.exceptionOrNull()
                        ?: IllegalStateException(
                            when (lang) {
                                AppLang.SK -> "Nepodarilo sa stiahnuť lookups.dat"
                                AppLang.TH -> "ดาวน์โหลด lookups.dat ไม่สำเร็จ"
                                AppLang.EN -> "Failed to download lookups.dat"
                            }
                        )
                )
            }
        }
        val segDir = BrouterAssetInstaller.segmentsDir(context)
        val required = requiredRd5FilesForWaypoints(waypoints)
        val missing = required.filter { !File(segDir, it).exists() || File(segDir, it).length() == 0L }
        if (missing.isEmpty()) {
            return@withLock Result.success(required.map { File(segDir, it) })
        }
        return@withLock try {
            for ((idx, segName) in missing.withIndex()) {
                _routingStatus.value = when (lang) {
                    AppLang.SK -> "Sťahujem lokálne mapové dáta (${idx + 1}/${missing.size}): $segName…"
                    AppLang.TH -> "กำลังดาวน์โหลดข้อมูลเส้นทางออฟไลน์ (${idx + 1}/${missing.size}): $segName…"
                    AppLang.EN -> "Downloading local routing data (${idx + 1}/${missing.size}): $segName…"
                }
                val res = downloadSegment(context, segName)
                if (res.isFailure) {
                    return@withLock Result.failure(
                        res.exceptionOrNull() ?: IllegalStateException(
                            when (lang) {
                                AppLang.SK -> "Nepodarilo sa stiahnuť $segName"
                                AppLang.TH -> "ดาวน์โหลด $segName ไม่สำเร็จ"
                                AppLang.EN -> "Failed to download $segName"
                            }
                        )
                    )
                }
            }
            Result.success(required.map { File(segDir, it) })
        } finally {
            _routingStatus.value = null
        }
    }

    fun listDownloadedSegments(context: Context): List<File> =
        BrouterAssetInstaller.segmentsDir(context)
            .listFiles { f -> f.isFile && f.name.endsWith(".rd5", ignoreCase = true) && f.length() > 0L }
            ?.sortedBy { it.name }
            ?: emptyList()

    fun deleteSegment(context: Context, filename: String): Boolean {
        val f = File(BrouterAssetInstaller.segmentsDir(context), filename)
        return if (f.exists()) f.delete() else false
    }

    suspend fun downloadSegment(
        context: Context,
        filename: String,
        forceRedownload: Boolean = false
    ): Result<File> = withContext(Dispatchers.IO) {
        val lock = fileDownloadLocks.computeIfAbsent(filename.lowercase(Locale.US)) { Mutex() }
        lock.withLock {
            BrouterAssetInstaller.ensureInstalled(context)
            val segDir = BrouterAssetInstaller.segmentsDir(context)
            val outFile = File(segDir, filename)
            if (!forceRedownload && outFile.exists() && outFile.length() > 0L) {
                updateState(
                    filename,
                    Rd5DownloadState(
                        filename = filename,
                        isDownloading = false,
                        progressFraction = 1f,
                        bytesDownloaded = outFile.length(),
                        totalBytes = outFile.length()
                    )
                )
                return@withLock Result.success(outFile)
            }
            val policy = NetworkPolicyGuard.checkDownloadAllowed(context)
            if (policy != NetworkCheckResult.ALLOWED) {
                val msg = localizedBlockMessage(context, policy)
                updateState(filename, Rd5DownloadState(filename, isDownloading = false, error = msg))
                return@withLock Result.failure(IllegalStateException(msg))
            }
            val tmpFile = File(segDir, "$filename.part")
            updateState(filename, Rd5DownloadState(filename, isDownloading = true))
            try {
                ResumableFileDownloader.downloadWithResume(
                    httpClient = httpClient,
                    url = "$BASE_URL$filename",
                    partFile = tmpFile,
                    userAgent = USER_AGENT,
                    forceRedownload = forceRedownload,
                    onProgress = { downloaded, total ->
                        val frac = if (total > 0L) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                        updateState(
                            filename,
                            Rd5DownloadState(
                                filename = filename,
                                isDownloading = true,
                                progressFraction = frac,
                                bytesDownloaded = downloaded,
                                totalBytes = total
                            )
                        )
                    }
                )
                if (outFile.exists()) outFile.delete()
                if (!tmpFile.renameTo(outFile)) {
                    tmpFile.copyTo(outFile, overwrite = true)
                    ResumableFileDownloader.deletePartialAndMeta(tmpFile)
                } else {
                    ResumableFileDownloader.metaFileFor(tmpFile).delete()
                }
                updateState(
                    filename,
                    Rd5DownloadState(
                        filename = filename,
                        isDownloading = false,
                        progressFraction = 1f,
                        bytesDownloaded = outFile.length(),
                        totalBytes = outFile.length()
                    )
                )
                Result.success(outFile)
            } catch (ce: CancellationException) {
                updateState(filename, Rd5DownloadState(filename, isDownloading = false))
                throw ce
            } catch (e: IOException) {
                updateState(filename, Rd5DownloadState(filename, isDownloading = false, error = e.message))
                Result.failure(e)
            } catch (e: Exception) {
                ResumableFileDownloader.deletePartialAndMeta(tmpFile)
                updateState(filename, Rd5DownloadState(filename, isDownloading = false, error = e.message))
                Result.failure(e)
            }
        }
    }

    suspend fun downloadLookupsDat(
        context: Context,
        forceRedownload: Boolean = false
    ): Result<File> = withContext(Dispatchers.IO) {
        val lock = fileDownloadLocks.computeIfAbsent("lookups.dat") { Mutex() }
        lock.withLock {
            BrouterAssetInstaller.ensureInstalled(context)
            val outFile = File(BrouterAssetInstaller.profilesDir(context), "lookups.dat")
            if (!forceRedownload && outFile.exists() && outFile.length() > 0L) {
                return@withLock Result.success(outFile)
            }
            val policy = NetworkPolicyGuard.checkDownloadAllowed(context)
            if (policy != NetworkCheckResult.ALLOWED) {
                val msg = localizedBlockMessage(context, policy)
                updateState("lookups.dat", Rd5DownloadState("lookups.dat", isDownloading = false, error = msg))
                return@withLock Result.failure(IllegalStateException(msg))
            }
            val tmpFile = File(BrouterAssetInstaller.profilesDir(context), "lookups.dat.part")
            updateState("lookups.dat", Rd5DownloadState("lookups.dat", isDownloading = true))
            try {
                val req = Request.Builder()
                    .url(LOOKUPS_URL)
                    .header("User-Agent", USER_AGENT)
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        val err = "HTTP ${resp.code} downloading lookups.dat"
                        updateState("lookups.dat", Rd5DownloadState("lookups.dat", isDownloading = false, error = err))
                        return@withLock Result.failure(IllegalStateException(err))
                    }
                    val body = resp.body ?: throw IllegalStateException("Empty lookups.dat response")
                    body.byteStream().use { input ->
                        FileOutputStream(tmpFile).use { output -> input.copyTo(output) }
                    }
                }
                if (outFile.exists()) outFile.delete()
                if (!tmpFile.renameTo(outFile)) {
                    tmpFile.copyTo(outFile, overwrite = true)
                    tmpFile.delete()
                }
                if (!outFile.exists() || outFile.length() == 0L) {
                    throw IOException("Failed to finalize lookups.dat")
                }
                updateState(
                    "lookups.dat",
                    Rd5DownloadState("lookups.dat", isDownloading = false, progressFraction = 1f, bytesDownloaded = outFile.length(), totalBytes = outFile.length())
                )
                Result.success(outFile)
            } catch (ce: CancellationException) {
                tmpFile.delete()
                updateState("lookups.dat", Rd5DownloadState("lookups.dat", isDownloading = false))
                throw ce
            } catch (e: Exception) {
                tmpFile.delete()
                updateState("lookups.dat", Rd5DownloadState("lookups.dat", isDownloading = false, error = e.message))
                Result.failure(e)
            }
        }
    }

    private fun localizedBlockMessage(context: Context, result: NetworkCheckResult): String {
        val lang = AppLang.fromCode(TelemetryPreferences(context).appLanguageCode)
        return when (lang) {
            AppLang.TH -> when (result) {
                NetworkCheckResult.ALLOWED -> ""
                NetworkCheckResult.BLOCKED_FULL_OFFLINE ->
                    "เปิดใช้งานโหมดออฟไลน์เต็มรูปแบบอยู่ — บล็อกการเชื่อมต่อและดาวน์โหลดออนไลน์"
                NetworkCheckResult.BLOCKED_WIFI_ONLY ->
                    "จำกัดการดาวน์โหลดเฉพาะ Wi-Fi กรุณาเชื่อมต่อ Wi-Fi หรือเปลี่ยนการตั้งค่า"
            }
            AppLang.SK -> NetworkPolicyGuard.blockMessage(result, isSk = true)
            AppLang.EN -> NetworkPolicyGuard.blockMessage(result, isSk = false)
        }
    }

    private fun updateState(filename: String, state: Rd5DownloadState) {
        _downloads.value = _downloads.value + (filename to state)
    }
}

class BrouterRoutingEngine(private val context: Context) {

    suspend fun computeRoute(
        waypoints: List<RouteWaypoint>,
        profile: RoutingProfile,
        routeName: String = "BRouter Route",
        alternativeIdx: Int = 0,
        brfOverrideName: String? = null,
        avoidBorders: Boolean = false,
        nogoZones: List<NogoZone> = emptyList()
    ): Result<ComputedRoute> = withContext(Dispatchers.IO) {
        val langCode = TelemetryPreferences(context).appLanguageCode
        val lang = AppLang.fromCode(langCode)
        if (waypoints.size < 2) {
            val msg = when (lang) {
                AppLang.SK -> "Vyžadujú sa aspoň 2 body trasy"
                AppLang.TH -> "ต้องมีจุดแวะอย่างน้อย 2 จุด"
                AppLang.EN -> "At least 2 waypoints are required"
            }
            return@withContext Result.failure(IllegalArgumentException(msg))
        }
        BrouterAssetInstaller.ensureInstalled(context)
        val segDir = BrouterAssetInstaller.segmentsDir(context)
        val ensureRes = BrouterSegmentManager.ensureSegmentsForWaypoints(context, waypoints)
        if (ensureRes.isFailure) {
            val msg = when (lang) {
                AppLang.SK -> "Chýbajú offline BRouter .rd5 segmenty"
                AppLang.TH -> "ไม่พบไฟล์แผนที่ออฟไลน์ BRouter (.rd5)"
                AppLang.EN -> "Missing offline BRouter .rd5 segments"
            }
            return@withContext Result.failure(
                ensureRes.exceptionOrNull()
                    ?: IllegalStateException(msg)
            )
        }

        val profFile = resolveProfileFile(profile, brfOverrideName)
        if (!profFile.exists()) {
            val msg = when (lang) {
                AppLang.SK -> "Chýba .brf profil: ${profFile.name}"
                AppLang.TH -> "ไม่พบไฟล์โปรไฟล์ .brf: ${profFile.name}"
                AppLang.EN -> "Missing .brf profile: ${profFile.name}"
            }
            return@withContext Result.failure(IllegalStateException(msg))
        }

        val chunkedWaypoints = splitLongLegWaypoints(waypoints, MAX_CHUNK_AIR_KM)
        val combinedPoints = mutableListOf<RoutePoint>()
        val combinedInstructions = mutableListOf<RouteInstruction>()
        val combinedTerrainSegments = mutableListOf<RouteTerrainSegment>()
        var totalDistMeters = 0.0
        var totalDurationSec = 0L
        var totalAscendMeters = 0.0

        // Route sequentially per chunk (each leg <= 120 km air distance)
        for (i in 0 until chunkedWaypoints.size - 1) {
            currentCoroutineContext().ensureActive()
            val fromWp = chunkedWaypoints[i]
            val toWp = chunkedWaypoints[i + 1]
            val chunkRes = routingConcurrencySemaphore.withPermit {
                routeSinglePair(
                    fromWp = fromWp,
                    toWp = toWp,
                    profileFile = profFile,
                    segDir = segDir,
                    alternativeIdx = alternativeIdx,
                    avoidBorders = avoidBorders,
                    nogoZones = nogoZones
                )
            }
            if (chunkRes.isFailure) {
                return@withContext Result.failure(chunkRes.exceptionOrNull()!!)
            }
            val track = chunkRes.getOrThrow()
            val (pts, nodeTags) = extractPointsAndWayKeyValues(track)
            val (chunkSegs, _) = if (nodeTags.any { !it.isNullOrBlank() }) {
                RouteTerrainClassifier.classifyFromNodeWayKeyValues(pts, nodeTags, profile)
            } else {
                val msgs = runCatching { track.aggregateMessages().orEmpty() }.getOrDefault(emptyList())
                RouteTerrainClassifier.classifyFromBrouterMessages(pts, msgs, profile)
            }
            if (pts.isNotEmpty()) {
                val baseOffset: Int
                if (combinedPoints.isNotEmpty()) {
                    val last = combinedPoints.last()
                    val first = pts.first()
                    if (GeoUtils.distanceMeters(last.latitude, last.longitude, first.latitude, first.longitude) < 5.0) {
                        baseOffset = combinedPoints.lastIndex
                        combinedPoints.addAll(pts.drop(1))
                    } else {
                        baseOffset = combinedPoints.size
                        combinedPoints.addAll(pts)
                    }
                } else {
                    baseOffset = 0
                    combinedPoints.addAll(pts)
                }
                val maxIdx = combinedPoints.lastIndex
                chunkSegs.forEach { seg ->
                    val s = (baseOffset + seg.startPointIndex).coerceIn(0, maxIdx)
                    val e = (baseOffset + seg.endPointIndex).coerceIn(0, maxIdx)
                    if (e > s) {
                        combinedTerrainSegments.add(seg.copy(startPointIndex = s, endPointIndex = e))
                    }
                }
            }
            totalDistMeters += track.distance.toDouble().coerceAtLeast(0.0)
            totalDurationSec += track.totalSeconds.toLong().coerceAtLeast(0L)
            totalAscendMeters += track.plainAscend.toDouble().coerceAtLeast(0.0)
        }

        if (combinedPoints.isEmpty()) {
            val msg = when (lang) {
                AppLang.SK -> "BRouter vrátil prázdnu trasu"
                AppLang.TH -> "BRouter ไม่พบเส้นทาง"
                AppLang.EN -> "BRouter returned empty track"
            }
            return@withContext Result.failure(IllegalStateException(msg))
        }

        val mergedTerrain = RouteTerrainClassifier.mergeAdjacentSegments(combinedTerrainSegments)
        val (finalTerrainSegs, finalBreakdown) = if (mergedTerrain.isNotEmpty()) {
            mergedTerrain to RouteTerrainClassifier.summarizeBreakdown(mergedTerrain)
        } else {
            RouteTerrainClassifier.buildFallbackSegments(combinedPoints, profile)
        }

        combinedInstructions.addAll(buildGeometryInstructions(combinedPoints, langCode))
        val encoded = PolylineCodec.encode(combinedPoints)
        val curves = RouteDurationEstimator.countCurves(combinedPoints)
        val estimatedDurationSec = RouteDurationEstimator.estimateDurationSeconds(
            distanceMeters = totalDistMeters,
            terrainBreakdown = finalBreakdown,
            elevationGainMeters = totalAscendMeters,
            curveCount = curves,
            profile = profile,
            rawDurationSeconds = totalDurationSec
        )

        Result.success(
            ComputedRoute(
                routeId = UUID.randomUUID().toString(),
                name = routeName,
                profileCode = profile.code,
                waypoints = waypoints,
                points = combinedPoints,
                instructions = combinedInstructions,
                distanceMeters = totalDistMeters,
                durationSeconds = estimatedDurationSec.coerceAtLeast(1L),
                elevationGainMeters = totalAscendMeters,
                encodedPolyline = encoded,
                terrainSegments = finalTerrainSegs,
                terrainBreakdown = finalBreakdown,
                optionLabelEn = profile.labelEn,
                optionLabelSk = profile.labelSk,
                optionLabelTh = profile.labelTh,
                curveCount = curves
            )
        )
    }

    private fun resolveProfileFile(profile: RoutingProfile, brfOverrideName: String? = null): File {
        val dir = BrouterAssetInstaller.profilesDir(context)
        if (!brfOverrideName.isNullOrBlank()) {
            val cleanName = brfOverrideName.removeSuffix(".brf")
            val overrideFile = File(dir, "$cleanName.brf")
            if (overrideFile.exists()) return overrideFile
        }
        val primary = File(dir, "${profile.brfName}.brf")
        if (primary.exists()) return primary
        return File(dir, "trekking.brf")
    }

    private suspend fun routeSinglePair(
        fromWp: RouteWaypoint,
        toWp: RouteWaypoint,
        profileFile: File,
        segDir: File,
        alternativeIdx: Int = 0,
        avoidBorders: Boolean = false,
        nogoZones: List<NogoZone> = emptyList()
    ): Result<OsmTrack> {
        var engine: RoutingEngine? = null
        return try {
            val ctx = RoutingContext().apply {
                localFunction = profileFile.absolutePath
                turnInstructionMode = 3 // BRouter OSM-style voice hints
                correctMisplacedViaPoints = true
                if (alternativeIdx > 0) {
                    setAlternativeIdx(alternativeIdx.coerceIn(0, 3))
                }
                if (avoidBorders) {
                    keyValues = hashMapOf("avoid_borders" to "1")
                }
                val validNogoZones = nogoZones.filter {
                    it.latitude.isFinite() && it.longitude.isFinite() &&
                        it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0 &&
                        it.radiusMeters.isFinite() && it.radiusMeters > 0.0
                }
                if (validNogoZones.isNotEmpty()) {
                    val nodes = validNogoZones.mapIndexed { idx, zone ->
                        toOsmNode(zone.latitude, zone.longitude, "nogo_border_$idx").apply {
                            radius = zone.radiusMeters
                            isNogo = true
                            nogoWeight = Double.NaN
                        }
                    }
                    RoutingContext.prepareNogoPoints(nodes)
                    // prepareNogoPoints defaults non-"nogo<int>" names to 20m, so restore exact radiusMeters
                    nodes.forEachIndexed { idx, node ->
                        node.radius = validNogoZones[idx].radiusMeters
                    }
                    nogopoints = nodes
                }
            }
            val n1 = toOsmNode(fromWp.latitude, fromWp.longitude, fromWp.name.ifBlank { "Start" })
            val n2 = toOsmNode(toWp.latitude, toWp.longitude, toWp.name.ifBlank { "Via" })
            val createdEngine = RoutingEngine(null, null, segDir, listOf(n1, n2), ctx, RoutingEngine.BROUTER_ENGINEMODE_ROUTING).apply {
                quite = true
            }
            engine = createdEngine
            val completed = withTimeoutOrNull(65_000L) {
                val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { cause ->
                    if (cause != null) {
                        createdEngine.terminate()
                    }
                }
                try {
                    currentCoroutineContext().ensureActive()
                    createdEngine.doRun(60_000L)
                    true
                } finally {
                    cancelHandle.dispose()
                }
            }
            currentCoroutineContext().ensureActive()
            if (completed == null) {
                createdEngine.terminate()
                return Result.failure(IllegalStateException("BRouter routing timed out"))
            }
            val err = createdEngine.errorMessage
            val track = createdEngine.foundTrack
            if (track != null && !track.nodes.isNullOrEmpty()) {
                Result.success(track)
            } else {
                Result.failure(IllegalStateException(err ?: "BRouter failed to find route"))
            }
        } catch (ce: CancellationException) {
            engine?.terminate()
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun toOsmNode(lat: Double, lon: Double, label: String): OsmNodeNamed {
        require(lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0) {
            "Invalid coordinate ($lat, $lon) for BRouter node '$label'"
        }
        return OsmNodeNamed().apply {
            name = label
            ilat = ((lat + 90.0) * 1_000_000.0).toInt()
            ilon = ((lon + 180.0) * 1_000_000.0).toInt()
        }
    }

    private fun extractPointsAndWayKeyValues(track: OsmTrack): Pair<List<RoutePoint>, List<String?>> {
        val nodes = track.nodes ?: return emptyList<RoutePoint>() to emptyList()
        val rawTags = runCatching { BrouterMessageBridge.extractWayKeyValuesPerNode(track) }
            .getOrDefault(emptyList())
        val pts = ArrayList<RoutePoint>(nodes.size)
        val tags = ArrayList<String?>(nodes.size)
        nodes.forEachIndexed { idx, node ->
            val lat = (node.iLat / 1_000_000.0) - 90.0
            val lon = (node.iLon / 1_000_000.0) - 180.0
            val elev = (node.sElev / 4.0).takeIf { it.isFinite() } ?: 0.0
            if (lat in -90.0..90.0 && lon in -180.0..180.0) {
                pts.add(RoutePoint(lat, lon, elev))
                tags.add(rawTags.getOrNull(idx))
            }
        }
        return pts to tags
    }

    companion object {
        const val MAX_CHUNK_AIR_KM = 120.0
        private val routingConcurrencySemaphore = Semaphore(1)

        /**
         * Splits any waypoint leg whose great-circle air distance exceeds [maxAirKm] (default 120 km)
         * into a chain of intermediate waypoints, avoiding BRouter's O(N^2) slowdown beyond ~150 km.
         */
        fun splitLongLegWaypoints(
            waypoints: List<RouteWaypoint>,
            maxAirKm: Double = MAX_CHUNK_AIR_KM
        ): List<RouteWaypoint> {
            if (waypoints.size < 2) return waypoints
            val safeMaxMeters = maxAirKm.coerceAtLeast(10.0) * 1000.0
            val result = mutableListOf(waypoints.first())
            for (i in 0 until waypoints.size - 1) {
                val a = waypoints[i]
                val b = waypoints[i + 1]
                val distM = GeoUtils.distanceMeters(a.latitude, a.longitude, b.latitude, b.longitude)
                if (distM > safeMaxMeters) {
                    val chunks = ceil(distM / safeMaxMeters).toInt().coerceAtLeast(2)
                    for (step in 1 until chunks) {
                        val frac = step.toDouble() / chunks.toDouble()
                        result.add(
                            RouteWaypoint(
                                id = "${a.id}_chunk_${i}_$step",
                                latitude = a.latitude + (b.latitude - a.latitude) * frac,
                                longitude = a.longitude + (b.longitude - a.longitude) * frac,
                                name = "Via Chunk $step",
                                isShapingPoint = true,
                                legProfileCode = b.legProfileCode
                            )
                        )
                    }
                }
                result.add(b)
            }
            return result
        }

        fun buildGeometryInstructions(
            points: List<RoutePoint>,
            langCode: String = "en"
        ): List<RouteInstruction> = buildGeometryInstructions(points, AppLang.fromCode(langCode))

        fun buildGeometryInstructions(
            points: List<RoutePoint>,
            lang: AppLang
        ): List<RouteInstruction> {
            if (points.size < 2) return emptyList()
            val out = mutableListOf<RouteInstruction>()
            out.add(
                RouteInstruction(
                    index = 0,
                    latitude = points.first().latitude,
                    longitude = points.first().longitude,
                    text = RouteInstructionLocalization.formatTurnInstruction("DEPART", "", lang),
                    turnType = "DEPART",
                    distanceFromStartMeters = 0.0
                )
            )
            var accMeters = 0.0
            var lastTurnDistMeters = 0.0
            for (i in 1 until points.size - 1) {
                val prev = points[i - 1]
                val curr = points[i]
                val next = points[i + 1]
                accMeters += GeoUtils.distanceMeters(prev.latitude, prev.longitude, curr.latitude, curr.longitude)
                val b1 = GeoUtils.bearingDeg(prev.latitude, prev.longitude, curr.latitude, curr.longitude)
                val b2 = GeoUtils.bearingDeg(curr.latitude, curr.longitude, next.latitude, next.longitude)
                val delta = GeoUtils.angleDiffDeg(b1, b2)
                if (kotlin.math.abs(delta) >= 35.0 && (accMeters - lastTurnDistMeters) >= 80.0) {
                    val turnType = when {
                        delta <= -100.0 -> "SHARP_LEFT"
                        delta <= -35.0 -> "LEFT"
                        delta >= 100.0 -> "SHARP_RIGHT"
                        else -> "RIGHT"
                    }
                    val text = RouteInstructionLocalization.formatTurnInstruction(turnType, "", lang)
                    out.add(
                        RouteInstruction(
                            index = out.size,
                            latitude = curr.latitude,
                            longitude = curr.longitude,
                            text = text,
                            turnType = turnType,
                            distanceFromStartMeters = accMeters
                        )
                    )
                    lastTurnDistMeters = accMeters
                }
            }
            val totalLen = accMeters + GeoUtils.distanceMeters(
                points[points.size - 2].latitude, points[points.size - 2].longitude,
                points.last().latitude, points.last().longitude
            )
            out.add(
                RouteInstruction(
                    index = out.size,
                    latitude = points.last().latitude,
                    longitude = points.last().longitude,
                    text = RouteInstructionLocalization.formatTurnInstruction("ARRIVE", "", lang),
                    turnType = "ARRIVE",
                    distanceFromStartMeters = totalLen
                )
            )
            for (k in 0 until out.size - 1) {
                out[k] = out[k].copy(
                    distanceToNextMeters = (out[k + 1].distanceFromStartMeters - out[k].distanceFromStartMeters).coerceAtLeast(0.0)
                )
            }
            return out
        }
    }
}
