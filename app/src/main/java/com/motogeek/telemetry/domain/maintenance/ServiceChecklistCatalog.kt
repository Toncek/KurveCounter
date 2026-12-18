package com.motogeek.telemetry.domain.maintenance

import com.motogeek.telemetry.data.local.MaintenanceTaskEntity
import com.motogeek.telemetry.data.local.ServiceChecklistItem

private fun pickLang(langCode: String, en: String, sk: String, th: String): String {
    val norm = langCode.trim().lowercase()
    return when {
        norm == "sk" || norm.startsWith("sk-") -> sk
        norm == "th" || norm.startsWith("th-") -> th
        else -> en
    }
}

data class ServiceSubOption(
    val key: String,
    val labelEn: String,
    val labelSk: String,
    val labelTh: String = labelEn,
    val completesReplacementTask: Boolean = false,
    val completesServiceTask: Boolean = false,
    val completesInspectionTask: Boolean = false
) {
    fun label(langCode: String): String = pickLang(langCode, labelEn, labelSk, labelTh)
}

data class GeneralWorkshopCheckTemplate(
    val key: String,
    val nameEn: String,
    val nameSk: String,
    val category: String,
    val actionType: String,
    val nameTh: String = nameEn
) {
    fun name(langCode: String): String = pickLang(langCode, nameEn, nameSk, nameTh)
}

object ServiceChecklistCatalog {

    val standardGeneralChecks: List<GeneralWorkshopCheckTemplate> = listOf(
        GeneralWorkshopCheckTemplate("GEN_ENGINE_OIL", "Engine Oil", "Motorový olej", "Engine", "Replace", "น้ำมันเครื่อง"),
        GeneralWorkshopCheckTemplate("GEN_OIL_FILTER", "Engine Oil Filter", "Olejový filter", "Engine", "Replace", "ไส้กรองน้ำมันเครื่อง"),
        GeneralWorkshopCheckTemplate("GEN_AIR_FILTER", "Air Filter", "Vzduchový filter", "Engine", "Replace", "ไส้กรองอากาศ"),
        GeneralWorkshopCheckTemplate("GEN_SPARK_PLUGS", "Spark Plugs", "Zapaľovacie sviečky", "Ignition", "Replace", "หัวเทียน"),
        GeneralWorkshopCheckTemplate("GEN_CHAIN", "Drive Chain & Sprockets", "Hnacia reťaz a rozety", "Drivetrain", "Clean/Lube", "โซ่และสเตอร์"),
        GeneralWorkshopCheckTemplate("GEN_BRAKE_PADS", "Brake Pads Front/Rear", "Brzdové platničky (P/Z)", "Brakes", "Inspect", "ผ้าเบรก หน้า/หลัง"),
        GeneralWorkshopCheckTemplate("GEN_BRAKE_FLUID", "Brake Fluid", "Brzdová kvapalina", "Brakes", "Replace", "น้ำมันเบรก"),
        GeneralWorkshopCheckTemplate("GEN_COOLANT", "Coolant / Radiator", "Chladiaca kvapalina / chladič", "Cooling", "Replace", "น้ำยาหล่อเย็น / หม้อน้ำ"),
        GeneralWorkshopCheckTemplate("GEN_TIRES", "Tire Pressure & Tread", "Tlak a dezén pneumatík", "Tires", "Inspect", "ลมยางและดอกยาง"),
        GeneralWorkshopCheckTemplate("GEN_CLUTCH_THROTTLE", "Clutch & Throttle Freeplay", "Vôľa spojky a plynu", "Controls", "Inspect", "ระยะฟรีคลัตช์และคันเร่ง"),
        GeneralWorkshopCheckTemplate("GEN_STEERING", "Steering Head Bearings", "Ložiská krku riadenia", "Chassis", "Inspect", "ลูกปืนคอ"),
        GeneralWorkshopCheckTemplate("GEN_FORKS", "Front Fork Seals & Oil", "Guferá a olej prednej vidlice", "Suspension", "Inspect", "ซีลโช้คหน้าและน้ำมันโช้ค"),
        GeneralWorkshopCheckTemplate("GEN_REAR_SHOCK", "Rear Shock Absorber", "Zadný tlmič pruženia", "Suspension", "Inspect", "โช้คอัพหลัง"),
        GeneralWorkshopCheckTemplate("GEN_BATTERY", "Battery & Charging System", "Batéria a dobíjanie", "Electrical", "Inspect", "แบตเตอรี่และระบบชาร์จ"),
        GeneralWorkshopCheckTemplate("GEN_LIGHTS", "Lights & Indicators", "Svetlá a smerovky", "Electrical", "Inspect", "ไฟส่องสว่างและไฟเลี้ยว"),
        GeneralWorkshopCheckTemplate("GEN_BOLTS", "Bolts & Fasteners Torque", "Dotiahnutie skrutiek a spojov", "Chassis", "Inspect", "แรงขันน็อตและจุดยึด")
    )

    val carGeneralChecks: List<GeneralWorkshopCheckTemplate> = listOf(
        GeneralWorkshopCheckTemplate("GEN_TIMING_BELT", "Timing Belt / Chain", "Rozvody (remeň / reťaz)", "Engine", "Replace", "สายพานไทม์มิ่ง / โซ่ราวลิ้น"),
        GeneralWorkshopCheckTemplate("GEN_WHEEL_ALIGNMENT", "Wheel Alignment & Geometry", "Geometria náprav", "Chassis", "Inspect", "ตั้งศูนย์ล้อและช่วงล่าง"),
        GeneralWorkshopCheckTemplate("GEN_SEASONAL_TIRES", "Tire Rotation & Seasonal Change", "Rotácia a sezónne prezutie pneumatík", "Tires", "Replace", "สลับยาง / เปลี่ยนยางตามฤดูกาล"),
        GeneralWorkshopCheckTemplate("GEN_CABIN_FILTER", "Cabin Pollen Filter", "Kabínový (peľový) filter", "Engine", "Replace", "ไส้กรองแอร์"),
        GeneralWorkshopCheckTemplate("GEN_FUEL_FILTER", "Fuel Filter", "Palivový filter", "Engine", "Replace", "ไส้กรองน้ำมันเชื้อเพลิง"),
        GeneralWorkshopCheckTemplate("GEN_STK_EK", "STK / EK Inspection", "STK / EK kontrola", "Compliance", "Inspect", "ตรวจสภาพรถและไอเสีย (ตรอ.)"),
        GeneralWorkshopCheckTemplate("GEN_VIGNETTE", "Highway Vignette / Tolls", "Diaľničná známka", "Compliance", "Inspect", "ค่าผ่านทาง / ทางด่วน")
    )

    private val motoOnlyGeneralKeys = setOf(
        "GEN_CHAIN", "GEN_CLUTCH_THROTTLE", "GEN_STEERING", "GEN_FORKS", "GEN_REAR_SHOCK", "GEN_TIRES"
    )

    fun remainingGeneralChecks(existingTasks: List<MaintenanceTaskEntity>): List<GeneralWorkshopCheckTemplate> {
        return standardGeneralChecks.filter { template ->
            existingTasks.none { task -> doesGeneralTemplateOverlapTask(template, task) }
        }
    }

    fun remainingCarChecks(existingTasks: List<MaintenanceTaskEntity>): List<GeneralWorkshopCheckTemplate> {
        val carApplicable = standardGeneralChecks.filterNot { it.key in motoOnlyGeneralKeys } + carGeneralChecks
        return carApplicable.filter { template ->
            existingTasks.none { task -> doesGeneralTemplateOverlapTask(template, task) }
        }
    }

    private fun doesGeneralTemplateOverlapTask(
        template: GeneralWorkshopCheckTemplate,
        task: MaintenanceTaskEntity
    ): Boolean {
        if (
            ServiceTaskDeduplicator.canonicalTaskKey(template.key, template.nameEn, template.category) ==
            ServiceTaskDeduplicator.canonicalTaskKey(task.taskId, task.taskName, task.category)
        ) {
            return true
        }
        val id = task.taskId.uppercase()
        val name = ServiceTaskDeduplicator.stripAccents(task.taskName)
        val cat = ServiceTaskDeduplicator.stripAccents(task.category)
        return when (template.key) {
            "GEN_ENGINE_OIL" -> id == "STD_ENGINE_OIL" ||
                ((name.contains("oil") || name.contains("olej") || name.contains("น้ำมันเครื่อง")) && !name.contains("fork") && !name.contains("vidlic") && !name.contains("โช้ค"))
            "GEN_OIL_FILTER" -> id == "STD_ENGINE_OIL" ||
                (name.contains("oil filter") || name.contains("olejovy filter") || name.contains("ไส้กรองน้ำมันเครื่อง") ||
                    ((name.contains("oil") || name.contains("olej") || name.contains("น้ำมัน")) && (name.contains("filter") || name.contains("กรอง"))))
            "GEN_AIR_FILTER" -> id == "STD_AIR_FILTER" ||
                name.contains("air filter") || name.contains("vzduchovy filter") || name.contains("air") || name.contains("vzduch") || name.contains("กรองอากาศ")
            "GEN_SPARK_PLUGS" -> id == "STD_SPARK_PLUGS" ||
                cat == "ignition" || name.contains("spark") || name.contains("svieck") || name.contains("หัวเทียน")
            "GEN_CHAIN" -> id == "STD_CHAIN_LUBE" ||
                cat == "drivetrain" || name.contains("chain") || name.contains("retaz") || name.contains("โซ่")
            "GEN_BRAKE_PADS" -> name.contains("pad") || name.contains("platnic") || name.contains("dostic") || name.contains("ผ้าเบรก")
            "GEN_BRAKE_FLUID" -> id == "STD_BRAKE_FLUID" ||
                (name.contains("brake") && name.contains("fluid")) ||
                name.contains("brzdova kvapalina") || name == "brzdy" || cat == "brakes" || name.contains("น้ำมันเบรก")
            "GEN_COOLANT" -> id == "STD_COOLANT" ||
                cat == "cooling" || name.contains("coolant") || name.contains("water") ||
                name.contains("chlad") || name.contains("voda") || name.contains("หล่อเย็น") || name.contains("หม้อน้ำ")
            "GEN_TIRES" -> id == "STD_TIRES_AXLES" ||
                cat == "tires" || name.contains("tire") || name.contains("tyre") || name.contains("pneu") || name.contains("ยาง")
            "GEN_CLUTCH_THROTTLE" -> name.contains("clutch") || name.contains("throttle") ||
                name.contains("spojk") || name.contains("plyn") || name.contains("คลัตช์") || name.contains("คันเร่ง")
            "GEN_STEERING" -> name.contains("steering") || name.contains("krk riadenia") || name.contains("krku riadenia") || name.contains("ลูกปืนคอ")
            "GEN_FORKS" -> name.contains("fork") || name.contains("vidlic") || name.contains("โช้คหน้า") || name.contains("ซีลโช้ค")
            "GEN_REAR_SHOCK" -> name.contains("shock") || name.contains("tlmic") || name.contains("โช้คอัพ") || name.contains("โช้คหลัง")
            "GEN_BATTERY" -> name.contains("battery") || name.contains("bater") || name.contains("แบตเตอรี่")
            "GEN_LIGHTS" -> name.contains("light") || name.contains("svetl") || name.contains("ไฟส่อง") || name.contains("ไฟเลี้ยว")
            "GEN_BOLTS" -> name.contains("bolt") || name.contains("torque") || name.contains("skrut") || name.contains("แรงขัน") || name.contains("น็อต")
            "GEN_TIMING_BELT" -> id == "STD_TIMING_BELT" || name.contains("timing") || name.contains("rozvod") || name.contains("ไทม์มิ่ง") || name.contains("ราวลิ้น")
            "GEN_WHEEL_ALIGNMENT" -> id == "STD_WHEEL_ALIGNMENT" || name.contains("alignment") || name.contains("geometri") || name.contains("ศูนย์ล้อ")
            "GEN_SEASONAL_TIRES" -> id == "STD_TIRES_AXLES" || cat == "tires" || name.contains("tire") || name.contains("tyre") || name.contains("pneu") || name.contains("prezut") || name.contains("สลับยาง")
            "GEN_CABIN_FILTER" -> id == "STD_CABIN_FILTER" || name.contains("cabin") || name.contains("kabin") || name.contains("pelov") || name.contains("กรองแอร์")
            "GEN_FUEL_FILTER" -> id == "STD_FUEL_FILTER" || name.contains("fuel filter") || name.contains("palivov") || name.contains("กรองน้ำมันเชื้อเพลิง")
            "GEN_STK_EK" -> id == "STD_STK_EK" || name.contains("stk") || name.contains("emission") || name.contains("emisn") || name.contains("ตรวจสภาพ") || name.contains("ตรอ")
            "GEN_VIGNETTE" -> id == "STD_HIGHWAY_VIGNETTE" || name.contains("vignette") || name.contains("dialnic") || name.contains("toll") || name.contains("ทางด่วน") || name.contains("ผ่านทาง")
            else -> false
        }
    }

    fun getSubOptionsFor(
        taskId: String?,
        taskName: String,
        category: String
    ): List<ServiceSubOption> {
        val id = taskId?.uppercase().orEmpty()
        val n = ServiceTaskDeduplicator.stripAccents(taskName)
        val c = ServiceTaskDeduplicator.stripAccents(category)

        return when {
            // Standalone Oil Filter item (not combined Engine Oil & Filter)
            (id == "GEN_OIL_FILTER" || ((n.contains("oil filter") || n.contains("olejovy filter") || n.contains("ไส้กรองน้ำมันเครื่อง")) && !n.contains("engine") && !n.contains("motorovy") && !n.contains("และ"))) -> listOf(
                ServiceSubOption("OIL_FILTER_CHECKED", "Filter Checked", "Skontrolovaný", "ตรวจเช็กแล้ว", completesInspectionTask = true),
                ServiceSubOption("OIL_FILTER_CHANGED", "Filter Changed", "Filter vymenený", "เปลี่ยนไส้กรองแล้ว", completesReplacementTask = true)
            )
            // Engine Oil & Filter (or Engine Oil)
            id == "STD_ENGINE_OIL" || id == "GEN_ENGINE_OIL" ||
                ((n.contains("oil") || n.contains("olej") || n.contains("น้ำมันเครื่อง")) && !n.contains("fork") && !n.contains("vidlic") && !n.contains("โช้ค")) -> listOf(
                ServiceSubOption("OIL_CHECKED", "Checked Level", "Skontrolovaná hladina", "เช็กระดับน้ำมันแล้ว", completesInspectionTask = true),
                ServiceSubOption("OIL_CHANGED", "Oil Changed", "Olej vymenený", "ถ่ายน้ำมันเครื่องแล้ว", completesReplacementTask = true),
                ServiceSubOption("OIL_FILTER_CHANGED", "Filter Changed", "Filter vymenený", "เปลี่ยนไส้กรองแล้ว", completesServiceTask = true)
            )
            // Coolant / Water
            id == "STD_COOLANT" || id == "GEN_COOLANT" || c == "cooling" ||
                n.contains("coolant") || n.contains("water") || n.contains("chlad") || n.contains("voda") || n.contains("หล่อเย็น") || n.contains("หม้อน้ำ") -> listOf(
                ServiceSubOption("COOLANT_CHECKED", "Water / Coolant Checked", "Hladina skontrolovaná", "เช็กระดับน้ำยาหล่อเย็นแล้ว", completesInspectionTask = true),
                ServiceSubOption("COOLANT_CHANGED", "Water / Coolant Changed", "Kvapalina vymenená", "เปลี่ยนถ่ายน้ำยาหล่อเย็นแล้ว", completesReplacementTask = true),
                ServiceSubOption("COOLANT_BLED", "System Bled", "Odvzdušnené", "ไล่อากาศในระบบแล้ว", completesServiceTask = true)
            )
            // Air Filter
            id == "STD_AIR_FILTER" || id == "GEN_AIR_FILTER" || n.contains("air") || n.contains("vzduch") || n.contains("กรองอากาศ") -> listOf(
                ServiceSubOption("AIR_CHECKED", "Checked", "Skontrolovaný", "ตรวจเช็กแล้ว", completesInspectionTask = true),
                ServiceSubOption("AIR_CLEANED", "Cleaned / Re-oiled", "Vyčistený / naimpregnovaný", "ทำความสะอาด / เคลือบน้ำมันแล้ว", completesServiceTask = true),
                ServiceSubOption("AIR_CHANGED", "Filter Changed", "Filter vymenený", "เปลี่ยนไส้กรองแล้ว", completesReplacementTask = true)
            )
            // Spark Plugs
            id == "STD_SPARK_PLUGS" || id == "GEN_SPARK_PLUGS" || c == "ignition" ||
                n.contains("spark") || n.contains("svieck") || n.contains("หัวเทียน") -> listOf(
                ServiceSubOption("PLUG_CHECKED", "Checked / Gap OK", "Skontrolované / odtrh", "ตรวจเช็ก / ระยะเขี้ยวหัวเทียน", completesInspectionTask = true),
                ServiceSubOption("PLUG_CHANGED", "Plugs Changed", "Sviečky vymenené", "เปลี่ยนหัวเทียนแล้ว", completesReplacementTask = true)
            )
            // Timing Belt / Chain (CAR — MUST precede motorcycle drive chain check!)
            id == "STD_TIMING_BELT" || id == "GEN_TIMING_BELT" || n.contains("timing") || n.contains("rozvod") || n.contains("ไทม์มิ่ง") || n.contains("ราวลิ้น") -> listOf(
                ServiceSubOption("TIMING_CHECKED", "Belt / Tensioner Inspected", "Rozvody skontrolované", "ตรวจเช็กสายพาน / ตัวตั้ง", completesInspectionTask = true),
                ServiceSubOption("TIMING_KIT_REPLACED", "Timing Kit & Water Pump Replaced", "Rozvody a vodná pumpa vymenené", "เปลี่ยนชุดไทม์มิ่งและปั๊มน้ำแล้ว", completesReplacementTask = true)
            )
            // Wheel Alignment & Geometry (CAR)
            id == "STD_WHEEL_ALIGNMENT" || id == "GEN_WHEEL_ALIGNMENT" || n.contains("alignment") || n.contains("geometri") || n.contains("ศูนย์ล้อ") -> listOf(
                ServiceSubOption("ALIGNMENT_CHECKED", "Geometry Checked", "Geometria skontrolovaná", "ตรวจเช็กศูนย์ล้อแล้ว", completesInspectionTask = true),
                ServiceSubOption("ALIGNMENT_ADJUSTED", "3D Alignment Adjusted", "3D geometria nastavená", "ตั้งศูนย์ 3D เรียบร้อยแล้ว", completesServiceTask = true, completesReplacementTask = true)
            )
            // Cabin Pollen Filter (CAR)
            id == "STD_CABIN_FILTER" || id == "GEN_CABIN_FILTER" || n.contains("cabin") || n.contains("kabin") || n.contains("pelov") || n.contains("กรองแอร์") -> listOf(
                ServiceSubOption("CABIN_FILTER_CHECKED", "Filter Checked", "Filter skontrolovaný", "ตรวจเช็กไส้กรองแล้ว", completesInspectionTask = true),
                ServiceSubOption("CABIN_FILTER_CHANGED", "Cabin Filter Replaced", "Kabínový filter vymenený", "เปลี่ยนไส้กรองแอร์แล้ว", completesReplacementTask = true)
            )
            // Fuel Filter (CAR)
            id == "STD_FUEL_FILTER" || id == "GEN_FUEL_FILTER" || n.contains("fuel filter") || n.contains("palivov") || n.contains("กรองน้ำมันเชื้อเพลิง") -> listOf(
                ServiceSubOption("FUEL_FILTER_CHECKED", "Filter Checked", "Filter skontrolovaný", "ตรวจเช็กไส้กรองแล้ว", completesInspectionTask = true),
                ServiceSubOption("FUEL_FILTER_CHANGED", "Fuel Filter Replaced", "Palivový filter vymenený", "เปลี่ยนไส้กรองเชื้อเพลิงแล้ว", completesReplacementTask = true)
            )
            // STK / EK Inspection (CAR)
            id == "STD_STK_EK" || id == "GEN_STK_EK" || n.contains("stk") || n.contains("emission") || n.contains("emisn") || n.contains("ตรวจสภาพ") || n.contains("ตรอ") -> listOf(
                ServiceSubOption("STK_EK_PASSED", "STK / EK Passed", "STK / EK absolvovaná", "ผ่านการตรวจสภาพรถแล้ว", completesInspectionTask = true, completesReplacementTask = true)
            )
            // Highway Vignette / Tolls (CAR)
            id == "STD_HIGHWAY_VIGNETTE" || id == "GEN_VIGNETTE" || n.contains("vignette") || n.contains("dialnic") || n.contains("toll") || n.contains("ทางด่วน") || n.contains("ผ่านทาง") -> listOf(
                ServiceSubOption("VIGNETTE_RENEWED", "Vignette Renewed", "Diaľničná známka obnovená", "ต่ออายุค่าผ่านทางแล้ว", completesInspectionTask = true, completesReplacementTask = true)
            )
            // Seasonal Tire Rotation / Change (CAR)
            id == "GEN_SEASONAL_TIRES" || n.contains("seasonal") || n.contains("rotation") || n.contains("prezut") || n.contains("สลับยาง") -> listOf(
                ServiceSubOption("CAR_TIRES_PRESSURE", "Pressures & Tread Checked", "Tlaky a dezén skontrolované", "เช็กลมยางและดอกยางแล้ว", completesInspectionTask = true),
                ServiceSubOption("CAR_TIRES_ROTATED", "Tires Rotated / Balanced", "Pneumatiky vyvážené / prehodené", "สลับยาง / ถ่วงล้อแล้ว", completesServiceTask = true),
                ServiceSubOption("CAR_TIRES_SEASONAL", "Summer / Winter Changeover", "Sezónne prezutie vykonané", "เปลี่ยนยางตามฤดูกาลแล้ว", completesReplacementTask = true)
            )
            // Drive Chain & Sprockets
            id == "STD_CHAIN_LUBE" || id == "GEN_CHAIN" || c == "drivetrain" ||
                n.contains("chain") || n.contains("retaz") || n.contains("โซ่") -> listOf(
                ServiceSubOption("CHAIN_CHECKED", "Slack Checked", "Vôľa skontrolovaná", "เช็กระยะหย่อนโซ่แล้ว", completesInspectionTask = true),
                ServiceSubOption("CHAIN_CLEANED_LUBED", "Cleaned & Lubed", "Vyčistená a namazaná", "ล้างและหยอดน้ำมันโซ่แล้ว", completesServiceTask = true),
                ServiceSubOption("CHAIN_ADJUSTED", "Tension Adjusted", "Napnutie nastavené", "ตั้งความตึงโซ่แล้ว", completesServiceTask = true),
                ServiceSubOption("CHAIN_REPLACED", "Chain / Sprockets Changed", "Sada vymenená", "เปลี่ยนชุดโซ่ / สเตอร์แล้ว", completesReplacementTask = true)
            )
            // Brake Fluid specifically
            id == "STD_BRAKE_FLUID" || id == "GEN_BRAKE_FLUID" || n.contains("น้ำมันเบรก") ||
                ((n.contains("fluid") || n.contains("kvapal")) && (n.contains("brake") || n.contains("brzd"))) -> listOf(
                ServiceSubOption("BRAKE_FLUID_CHECKED", "Level Checked", "Hladina skontrolovaná", "เช็กระดับน้ำมันเบรกแล้ว", completesInspectionTask = true),
                ServiceSubOption("BRAKE_FLUID_CHANGED", "Fluid Changed", "Kvapalina vymenená", "เปลี่ยนถ่ายน้ำมันเบรกแล้ว", completesReplacementTask = true),
                ServiceSubOption("BRAKE_BLED", "Brakes Bled", "Odvzdušnené", "ไล่ลมเบรกแล้ว", completesServiceTask = true)
            )
            // Brake Pads Front/Rear
            id == "GEN_BRAKE_PADS" || n.contains("pad") || n.contains("platnic") || n.contains("dostic") || n.contains("ผ้าเบรก") -> listOf(
                ServiceSubOption("FRONT_PADS_CHECKED", "Front Checked", "Predné skontrolované", "เช็กผ้าเบรกหน้าแล้ว", completesInspectionTask = true),
                ServiceSubOption("FRONT_PADS_CHANGED", "Front Changed", "Predné vymenené", "เปลี่ยนผ้าเบรกหน้าแล้ว", completesReplacementTask = true),
                ServiceSubOption("REAR_PADS_CHECKED", "Rear Checked", "Zadné skontrolované", "เช็กผ้าเบรกหลังแล้ว", completesInspectionTask = true),
                ServiceSubOption("REAR_PADS_CHANGED", "Rear Changed", "Zadné vymenené", "เปลี่ยนผ้าเบรกหลังแล้ว", completesReplacementTask = true)
            )
            // Generic Brakes task
            c == "brakes" || n.contains("brake") || n.contains("brzd") || n.contains("เบรก") -> listOf(
                ServiceSubOption("BRAKES_CHECKED", "Checked", "Skontrolované", "ตรวจเช็กแล้ว", completesInspectionTask = true),
                ServiceSubOption("BRAKE_PADS_CHANGED", "Pads Changed", "Platničky vymenené", "เปลี่ยนผ้าเบรกแล้ว", completesReplacementTask = true),
                ServiceSubOption("BRAKE_FLUID_CHANGED", "Fluid Changed / Bled", "Kvapalina vymenená", "เปลี่ยนน้ำมันเบรก / ไล่ลมแล้ว", completesReplacementTask = true)
            )
            // Tires & Axles
            id == "STD_TIRES_AXLES" || id == "GEN_TIRES" || c == "tires" ||
                n.contains("tire") || n.contains("tyre") || n.contains("pneu") || n.contains("axle") || n.contains("ยาง") -> listOf(
                ServiceSubOption("TIRE_PRESSURE_CHECKED", "Pressure Checked", "Tlak skontrolovaný", "เช็กลมยางแล้ว", completesInspectionTask = true),
                ServiceSubOption("TIRE_TREAD_CHECKED", "Tread & Axles Checked", "Dezén a osi OK", "เช็กดอกยางและแกนล้อแล้ว", completesInspectionTask = true),
                ServiceSubOption("TIRE_FRONT_CHANGED", "Front Tire Changed", "Predná pneu vymenená", "เปลี่ยนยางหน้าแล้ว", completesReplacementTask = true),
                ServiceSubOption("TIRE_REAR_CHANGED", "Rear Tire Changed", "Zadná pneu vymenená", "เปลี่ยนยางหลังแล้ว", completesReplacementTask = true)
            )
            // Valve Clearance
            id == "STD_VALVE_CLEARANCE" || n.contains("valve") || n.contains("ventil") || n.contains("วาล์ว") -> listOf(
                ServiceSubOption("VALVES_CHECKED", "Clearance Measured", "Vôle zmerané", "วัดระยะห่างวาล์วแล้ว", completesInspectionTask = true),
                ServiceSubOption("VALVES_ADJUSTED", "Shims Adjusted", "Podložky nastavené", "ปรับตั้งชิมวาล์วแล้ว", completesServiceTask = true, completesReplacementTask = true)
            )
            // Front Forks & Suspension Oil
            id == "GEN_FORKS" || n.contains("fork") || n.contains("vidlic") || n.contains("โช้คหน้า") || n.contains("ซีลโช้ค") -> listOf(
                ServiceSubOption("FORKS_CHECKED", "Seals Checked", "Guferá skontrolované", "เช็กซีลโช้คหน้าแล้ว", completesInspectionTask = true),
                ServiceSubOption("FORKS_OIL_SEALS_CHANGED", "Oil & Seals Changed", "Olej a guferá vymenené", "เปลี่ยนน้ำมันโช้คและซีลแล้ว", completesReplacementTask = true)
            )
            // Rear Shock
            id == "GEN_REAR_SHOCK" || n.contains("shock") || n.contains("tlmic") || n.contains("โช้คอัพ") || n.contains("โช้คหลัง") -> listOf(
                ServiceSubOption("SHOCK_CHECKED", "Checked", "Skontrolovaný", "ตรวจเช็กแล้ว", completesInspectionTask = true),
                ServiceSubOption("SHOCK_SERVICED", "Adjusted / Rebuilt", "Nastavený / Repasovaný", "ปรับตั้ง / ซ่อมบำรุงโช้คแล้ว", completesServiceTask = true, completesReplacementTask = true)
            )
            // Clutch & Throttle
            id == "GEN_CLUTCH_THROTTLE" || n.contains("clutch") || n.contains("throttle") ||
                n.contains("spojk") || n.contains("plyn") || n.contains("คลัตช์") || n.contains("คันเร่ง") -> listOf(
                ServiceSubOption("CONTROLS_CHECKED", "Freeplay Checked", "Vôľa skontrolovaná", "เช็กระยะฟรีแล้ว", completesInspectionTask = true),
                ServiceSubOption("CONTROLS_LUBED_ADJ", "Adjusted & Lubed", "Nastavené a namazané", "ปรับตั้งและหล่อลื่นแล้ว", completesServiceTask = true),
                ServiceSubOption("CONTROLS_CHANGED", "Cable / Clutch Changed", "Lanko / spojka vymenená", "เปลี่ยนสาย / คลัตช์แล้ว", completesReplacementTask = true)
            )
            // Steering Head Bearings
            id == "GEN_STEERING" || n.contains("steering") || n.contains("krk riadenia") || n.contains("krku riadenia") || n.contains("ลูกปืนคอ") -> listOf(
                ServiceSubOption("STEERING_CHECKED", "Play Checked", "Vôľa skontrolovaná", "เช็กความหลวมคอรถแล้ว", completesInspectionTask = true),
                ServiceSubOption("STEERING_GREASED", "Adjusted / Greased", "Nastavené / namazané", "ปรับตั้ง / อัดจาระบีแล้ว", completesServiceTask = true),
                ServiceSubOption("STEERING_CHANGED", "Bearings Changed", "Ložiská vymenené", "เปลี่ยนลูกปืนคอแล้ว", completesReplacementTask = true)
            )
            // Battery & Charging
            id == "GEN_BATTERY" || n.contains("battery") || n.contains("bater") || n.contains("แบตเตอรี่") -> listOf(
                ServiceSubOption("BATTERY_CHECKED", "Voltage Checked", "Napätie skontrolované", "วัดแรงดันไฟแล้ว", completesInspectionTask = true),
                ServiceSubOption("BATTERY_CHARGED", "Charged", "Dobitá", "ชาร์จไฟแล้ว", completesServiceTask = true),
                ServiceSubOption("BATTERY_CHANGED", "Battery Changed", "Batéria vymenená", "เปลี่ยนแบตเตอรี่แล้ว", completesReplacementTask = true)
            )
            // Lights & Indicators
            id == "GEN_LIGHTS" || n.contains("light") || n.contains("svetl") || n.contains("ไฟส่อง") || n.contains("ไฟเลี้ยว") -> listOf(
                ServiceSubOption("LIGHTS_CHECKED", "Checked", "Skontrolované", "ตรวจเช็กแล้ว", completesInspectionTask = true),
                ServiceSubOption("LIGHTS_CHANGED", "Bulb / Unit Changed", "Žiarovka vymenená", "เปลี่ยนหลอดไฟ / ชุดไฟแล้ว", completesReplacementTask = true)
            )
            // Bolts & Fasteners Torque
            id == "GEN_BOLTS" || n.contains("bolt") || n.contains("fastener") || n.contains("torque") || n.contains("skrut") || n.contains("แรงขัน") || n.contains("น็อต") -> listOf(
                ServiceSubOption("BOLTS_CHECKED", "Torques Checked", "Momenty skontrolované", "เช็กค่าแรงขันแล้ว", completesInspectionTask = true),
                ServiceSubOption("BOLTS_RETORQUED", "Re-torqued / Tightened", "Dotiahnuté", "ขันแน่นตามสเปคแล้ว", completesServiceTask = true)
            )
            // Fallback for custom AI/manual tasks
            else -> listOf(
                ServiceSubOption("GEN_CHECKED", "Checked", "Skontrolované", "ตรวจเช็กแล้ว", completesInspectionTask = true),
                ServiceSubOption("GEN_SERVICED", "Serviced / Adjusted", "Vykonané / nastavené", "บริการ / ปรับตั้งแล้ว", completesServiceTask = true),
                ServiceSubOption("GEN_CHANGED", "Changed / Replaced", "Vymenené", "เปลี่ยนใหม่แล้ว", completesReplacementTask = true)
            )
        }
    }

    fun evaluateCompletesTask(
        actionType: String,
        selectedKeys: Set<String>,
        options: List<ServiceSubOption>
    ): Boolean {
        if (selectedKeys.isEmpty()) return false
        val activeOptions = options.filter { it.key in selectedKeys }
        if (activeOptions.any { it.completesReplacementTask }) return true

        val action = actionType.lowercase()
        val isInspectTask = action.contains("inspect") || action.contains("check") ||
            action.contains("measure") || action.contains("skontrol") || action.contains("kontrola") ||
            action.contains("ตรวจ") || action.contains("เช็ก") || action.contains("วัด")
        val isServiceTask = action.contains("clean") || action.contains("lube") ||
            action.contains("adjust") || action.contains("bleed") ||
            action.contains("vyčist") || action.contains("namaz") || action.contains("nastav") ||
            action.contains("ล้าง") || action.contains("หล่อลื่น") || action.contains("ตั้ง") || action.contains("ไล่ลม")

        return when {
            isInspectTask -> activeOptions.any {
                it.completesInspectionTask || it.completesServiceTask || it.completesReplacementTask
            }
            isServiceTask -> activeOptions.any {
                it.completesServiceTask || it.completesReplacementTask
            }
            else -> false // Replacement tasks require an explicit replacement option (or explicit Done toggle)
        }
    }

    fun defaultCompletionKeysForTask(
        actionType: String,
        options: List<ServiceSubOption>
    ): Set<String> {
        if (options.isEmpty()) return emptySet()
        val action = actionType.lowercase()
        val isInspectTask = action.contains("inspect") || action.contains("check") ||
            action.contains("measure") || action.contains("skontrol") || action.contains("kontrola") ||
            action.contains("ตรวจ") || action.contains("เช็ก") || action.contains("วัด")
        val isServiceTask = action.contains("clean") || action.contains("lube") ||
            action.contains("adjust") || action.contains("bleed") ||
            action.contains("vyčist") || action.contains("namaz") || action.contains("nastav") ||
            action.contains("ล้าง") || action.contains("หล่อลื่น") || action.contains("ตั้ง") || action.contains("ไล่ลม")

        return when {
            isInspectTask -> options.filter { it.completesInspectionTask }.map { it.key }.ifEmpty {
                listOf(options.first().key)
            }.toSet()
            isServiceTask -> options.filter { it.completesServiceTask }.map { it.key }.ifEmpty {
                listOf(options.last().key)
            }.toSet()
            else -> {
                val keys = mutableSetOf<String>()
                options.firstOrNull { it.completesReplacementTask }?.let { keys.add(it.key) }
                // For combined Engine Oil & Filter, also pre-tick Oil Filter Changed when user clicks main Done checkbox
                options.firstOrNull { it.key == "OIL_FILTER_CHANGED" }?.let { keys.add(it.key) }
                if (keys.isEmpty()) keys.add(options.last().key)
                keys
            }
        }
    }

    fun itemMatchesAndCompletesTask(item: ServiceChecklistItem, task: MaintenanceTaskEntity): Boolean {
        if (!item.completesTask) return false
        if (!item.taskId.isNullOrBlank() && item.taskId == task.taskId) {
            return true
        }
        if (
            ServiceTaskDeduplicator.canonicalTaskKey(item.taskId, item.name) ==
            ServiceTaskDeduplicator.canonicalTaskKey(task.taskId, task.taskName, task.category)
        ) {
            return true
        }
        // Fallback match for standard checklist items without explicit taskId
        val normItemName = ServiceTaskDeduplicator.stripAccents(item.name)
        val matchedTemplate = (standardGeneralChecks + carGeneralChecks).firstOrNull {
            ServiceTaskDeduplicator.stripAccents(it.nameEn) == normItemName ||
                ServiceTaskDeduplicator.stripAccents(it.nameSk) == normItemName ||
                ServiceTaskDeduplicator.stripAccents(it.nameTh) == normItemName
        }
        if (matchedTemplate != null && doesGeneralTemplateOverlapTask(matchedTemplate, task)) {
            return true
        }
        return normItemName == ServiceTaskDeduplicator.stripAccents(task.taskName)
    }

    fun localizeSubAction(key: String, langCode: String): String {
        val match = allKnownSubOptionsByKey[key]
        return if (match != null) {
            match.label(langCode)
        } else {
            key.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }
        }
    }

    fun localizeItemName(
        item: ServiceChecklistItem,
        tasks: List<MaintenanceTaskEntity>,
        langCode: String
    ): String {
        if (!item.taskId.isNullOrBlank()) {
            when (item.taskId) {
                "STD_COOLANT" -> return pickLang(langCode, "Coolant Replacement", "Chladiaca kvapalina", "เปลี่ยนน้ำยาหล่อเย็น")
                "STD_ENGINE_OIL" -> return pickLang(langCode, "Engine Oil & Filter", "Motorový olej a filter", "น้ำมันเครื่องและไส้กรอง")
                "STD_BRAKE_FLUID" -> return pickLang(langCode, "Brake Fluid Flush", "Brzdová kvapalina", "เปลี่ยนถ่ายน้ำมันเบรก")
                "STD_TIRES_AXLES" -> return pickLang(langCode, "Tires, Pressures & Axles", "Pneumatiky, tlaky a osi kolies", "ยาง ลมยาง และแกนล้อ")
                "STD_CHAIN_LUBE" -> return pickLang(langCode, "Chain Clean, Lube & Slack", "Čistenie, mazanie a napnutie reťaze", "ล้าง หล่อลื่น และตั้งความตึงโซ่")
                "STD_VALVE_CLEARANCE" -> return pickLang(langCode, "Valve Clearance Check", "Kontrola vôle ventilov", "ตรวจเช็กระยะห่างวาล์ว")
                "STD_SPARK_PLUGS" -> return pickLang(langCode, "Spark Plugs", "Zapaľovacie sviečky", "หัวเทียน")
                "STD_AIR_FILTER" -> return pickLang(langCode, "Air Filter Element", "Vzduchový filter", "ไส้กรองอากาศ")
                "STD_TIMING_BELT" -> return pickLang(langCode, "Timing Belt / Chain Kit", "Rozvody (remeň / reťaz)", "สายพานไทม์มิ่ง / โซ่ราวลิ้น")
                "STD_WHEEL_ALIGNMENT" -> return pickLang(langCode, "Wheel Alignment & Geometry", "Geometria náprav", "ตั้งศูนย์ล้อและช่วงล่าง")
                "STD_CABIN_FILTER" -> return pickLang(langCode, "Cabin Pollen Filter", "Kabínový (peľový) filter", "ไส้กรองแอร์")
                "STD_FUEL_FILTER" -> return pickLang(langCode, "Fuel Filter", "Palivový filter", "ไส้กรองน้ำมันเชื้อเพลิง")
                "STD_STK_EK" -> return pickLang(langCode, "Technical & Emissions Inspection (STK/EK)", "Technická a emisná kontrola (STK/EK)", "ตรวจสภาพรถและไอเสีย (ตรอ.)")
                "STD_HIGHWAY_VIGNETTE" -> return pickLang(langCode, "Highway Vignette & Road Tolls", "Diaľničná známka / poplatky", "ค่าผ่านทาง / ทางด่วน")
            }
            tasks.firstOrNull { it.taskId == item.taskId }?.let { return it.taskName }
        }
        (standardGeneralChecks + carGeneralChecks).firstOrNull {
            it.key == item.taskId ||
                it.nameEn.equals(item.name, ignoreCase = true) ||
                it.nameSk.equals(item.name, ignoreCase = true) ||
                it.nameTh.equals(item.name, ignoreCase = true)
        }?.let { return it.name(langCode) }
        return item.name
    }

    fun localizeStatus(status: String, completesTask: Boolean, langCode: String): String {
        return when (status.uppercase()) {
            "DONE" -> if (completesTask) {
                pickLang(langCode, "DONE", "HOTOVO", "เสร็จสิ้น")
            } else {
                pickLang(langCode, "SERVICED", "VYKONANÉ", "บริการแล้ว")
            }
            "CHECKED" -> pickLang(langCode, "CHECKED", "SKONTROLOVANÉ", "ตรวจแล้ว")
            "WARNING" -> pickLang(langCode, "WARNING", "POZOR", "เฝ้าระวัง")
            "SKIPPED" -> pickLang(langCode, "SKIPPED", "PRESKOČENÉ", "ข้าม")
            else -> status
        }
    }

    private val allKnownSubOptionsByKey: Map<String, ServiceSubOption> by lazy {
        val map = linkedMapOf<String, ServiceSubOption>()
        (standardGeneralChecks + carGeneralChecks).forEach { tpl ->
            getSubOptionsFor(tpl.key, tpl.nameEn, tpl.category).forEach { opt ->
                map[opt.key] = opt
            }
        }
        listOf(
            "STD_COOLANT", "STD_ENGINE_OIL", "STD_BRAKE_FLUID", "STD_TIRES_AXLES",
            "STD_CHAIN_LUBE", "STD_VALVE_CLEARANCE", "STD_SPARK_PLUGS", "STD_AIR_FILTER",
            "STD_TIMING_BELT", "STD_WHEEL_ALIGNMENT", "STD_CABIN_FILTER", "STD_FUEL_FILTER",
            "STD_STK_EK", "STD_HIGHWAY_VIGNETTE",
            "CUSTOM_VALVES", "CUSTOM_BRAKES", "CUSTOM_OTHER"
        ).forEach { id ->
            val dummyName = when (id) {
                "CUSTOM_VALVES" -> "Valve Clearance"
                "CUSTOM_BRAKES" -> "Brakes"
                else -> id
            }
            getSubOptionsFor(id, dummyName, "").forEach { opt ->
                map[opt.key] = opt
            }
        }
        map
    }
}
