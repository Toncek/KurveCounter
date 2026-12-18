package com.motogeek.telemetry

import com.motogeek.telemetry.domain.maintenance.localizeTorqueName
import com.motogeek.telemetry.domain.maps.MapColorPreset
import com.motogeek.telemetry.domain.maps.MapDownloadVersion
import com.motogeek.telemetry.domain.offroad.ControllerAction
import com.motogeek.telemetry.domain.poi.OsmPoiCategory
import com.motogeek.telemetry.domain.routing.MotorbikeType
import com.motogeek.telemetry.domain.routing.RouteInstructionLocalization
import com.motogeek.telemetry.domain.routing.RoutingProfile
import com.motogeek.telemetry.service.NetworkCheckResult
import com.motogeek.telemetry.service.NetworkPolicyGuard
import com.motogeek.telemetry.ui.components.MapPinCategory
import com.motogeek.telemetry.ui.theme.AppLang
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class ThaiLocalizationAuditTest {

    private val thaiScriptRegex = Regex("[\\u0E00-\\u0E7F]")

    private fun assertContainsThai(label: String, value: String) {
        assertTrue(
            "Expected Thai script in $label, got: '$value'",
            thaiScriptRegex.containsMatchIn(value)
        )
    }

    private fun resolveRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(4) {
            if (dir != null && File(dir, "app/src/main/res/values/strings.xml").exists()) {
                return dir!!
            }
            dir = dir?.parentFile
        }
        error("Could not locate KurveCounter repository root from ${System.getProperty("user.dir")}")
    }

    private fun parseStringKeys(xmlFile: File): Set<String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xmlFile)
        val nodes = doc.getElementsByTagName("string")
        val keys = linkedSetOf<String>()
        for (i in 0 until nodes.length) {
            val name = nodes.item(i).attributes?.getNamedItem("name")?.nodeValue
            if (!name.isNullOrBlank()) keys.add(name)
        }
        return keys
    }

    @Test
    fun xmlStringResourcesHaveFullThaiParity() {
        val root = resolveRepoRoot()
        for (module in listOf("app", "car_common")) {
            val enKeys = parseStringKeys(File(root, "$module/src/main/res/values/strings.xml"))
            val thKeys = parseStringKeys(File(root, "$module/src/main/res/values-th/strings.xml"))
            val missing = enKeys - thKeys
            assertEquals("Missing Thai string keys in :$module", emptySet<String>(), missing)
        }
    }

    @Test
    fun noTwoArgumentTrOrPickCallsRemainInAppSources() {
        val root = resolveRepoRoot()
        val srcRoot = File(root, "app/src/main/java")
        val callPattern = Regex("""(?<![A-Za-z0-9_])(tr|pick)\s*\(""")
        val violations = mutableListOf<String>()

        srcRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.name != "AppLanguage.kt" }
            .forEach { file ->
                val text = file.readText()
                for (match in callPattern.findAll(text)) {
                    val prefix = text.substring((match.range.first - 10).coerceAtLeast(0), match.range.first)
                    if ("fun " in prefix) continue
                    val argCount = countCallArguments(text, match.range.last)
                    if (argCount == 2) {
                        val line = text.substring(0, match.range.first).count { it == '\n' } + 1
                        violations.add("${file.relativeTo(root)}:$line")
                    }
                }
            }

        assertEquals(
            "Found 2-argument tr()/pick() calls missing Thai translation",
            emptyList<String>(),
            violations
        )
    }

    @Test
    fun coreNavigationRoutingOfflineMapsAndMaintenanceReturnThai() {
        RoutingProfile.entries.forEach { profile ->
            assertContainsThai("RoutingProfile.${profile.name}", profile.label(AppLang.TH))
        }
        MotorbikeType.entries.forEach { bikeType ->
            assertContainsThai("MotorbikeType.${bikeType.name}", bikeType.label(AppLang.TH))
        }
        MapColorPreset.entries.forEach { preset ->
            assertContainsThai("MapColorPreset.${preset.name}", preset.label(AppLang.TH))
        }
        OsmPoiCategory.entries.forEach { cat ->
            assertContainsThai("OsmPoiCategory.${cat.name}", cat.label(AppLang.TH))
        }
        MapPinCategory.entries.forEach { pin ->
            assertContainsThai("MapPinCategory.${pin.name}", pin.label(AppLang.TH))
        }
        ControllerAction.entries.forEach { action ->
            assertContainsThai("ControllerAction.${action.name}", action.label(AppLang.TH))
        }
        MapDownloadVersion.entries.forEach { version ->
            assertContainsThai("MapDownloadVersion.${version.name}.subtitle", version.subtitle(AppLang.TH))
        }
        assertContainsThai(
            "NetworkPolicyGuard.BLOCKED_FULL_OFFLINE",
            NetworkPolicyGuard.blockMessage(NetworkCheckResult.BLOCKED_FULL_OFFLINE, AppLang.TH)
        )
        assertContainsThai(
            "RouteInstructionLocalization.LEFT",
            RouteInstructionLocalization.formatTurnInstruction("LEFT", "", AppLang.TH)
        )
        assertContainsThai(
            "RouteInstructionLocalization.ARRIVE",
            RouteInstructionLocalization.formatTurnInstruction("ARRIVE", "", AppLang.TH)
        )
        assertContainsThai(
            "localizeTorqueName(Oil Drain Plug)",
            localizeTorqueName("Oil Drain Plug", "th")
        )
    }

    private fun countCallArguments(src: String, openParenIndex: Int): Int {
        var depth = 0
        var inString = false
        var triple = false
        var escaped = false
        var args = 1
        var i = openParenIndex
        while (i < src.length) {
            val ch = src[i]
            if (inString) {
                if (triple) {
                    if (src.startsWith("\"\"\"", i)) {
                        inString = false
                        triple = false
                        i += 3
                        continue
                    }
                } else {
                    if (escaped) {
                        escaped = false
                    } else if (ch == '\\') {
                        escaped = true
                    } else if (ch == '"') {
                        inString = false
                    }
                }
            } else {
                if (src.startsWith("\"\"\"", i)) {
                    inString = true
                    triple = true
                    i += 3
                    continue
                } else if (ch == '"') {
                    inString = true
                } else if (ch == '(') {
                    depth++
                } else if (ch == ')') {
                    depth--
                    if (depth == 0) return args
                } else if (ch == ',' && depth == 1) {
                    args++
                }
            }
            i++
        }
        return args
    }
}
