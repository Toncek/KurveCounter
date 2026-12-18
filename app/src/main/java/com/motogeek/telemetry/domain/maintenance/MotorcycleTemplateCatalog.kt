package com.motogeek.telemetry.domain.maintenance

object MotorcycleTemplateCatalog {

    private fun pickLang(langCode: String, en: String, sk: String, th: String): String {
        val norm = langCode.trim().lowercase()
        return when {
            norm == "sk" || norm.startsWith("sk-") -> sk
            norm == "th" || norm.startsWith("th-") -> th
            else -> en
        }
    }

    fun getProcedureGuideForTask(
        taskName: String,
        category: String,
        specs: TechnicalSpecsDto?,
        langCode: String = "en"
    ): String {
        return when {
            category.equals("Cooling", ignoreCase = true) || taskName.contains("Coolant", ignoreCase = true) || taskName.contains("Chlad", ignoreCase = true) || taskName.contains("หล่อเย็น") || taskName.contains("หม้อน้ำ") -> {
                val wpTorque = specs?.waterPumpDrainBoltTorqueNm ?: 10.0
                val cylTorque = specs?.cylinderDrainBoltTorqueNm ?: 10.0
                val capL = specs?.coolantCapacityLiters ?: 1.8
                val defaultCoolantType = pickLang(langCode, "Ethylene Glycol 50/50", "etylénglykol 50/50", "เอทิลีนไกลคอล 50/50")
                val type = specs?.coolantType?.ifBlank { defaultCoolantType } ?: defaultCoolantType
                pickLang(
                    langCode,
                    en = "Specs: Capacity $capL L ($type) • Water Pump Drain Bolt: $wpTorque Nm • Cylinder Drain Bolt: $cylTorque Nm.\n" +
                        "Procedure: 1. Ensure engine is completely cold and remove radiator cap. " +
                        "2. Remove water pump drain bolt ($wpTorque Nm) and cylinder drain bolt ($cylTorque Nm) to drain old coolant. " +
                        "3. Install new copper/aluminum crush washers and torque drain bolts to spec. " +
                        "4. Fill radiator slowly to the neck, bleed trapped air by idling briefly, and top up expansion reservoir to FULL.",
                    sk = "Špecifikácia: Objem $capL L ($type) • Výpustná skrutka vodnej pumpy: $wpTorque Nm • Výpustná skrutka valca: $cylTorque Nm.\n" +
                        "Postup: 1. Na úplne studenom motore uvoľnite viečko chladiča. " +
                        "2. Odskrutkujte výpustnú skrutku na vodnej pumpe ($wpTorque Nm) a na valci ($cylTorque Nm) a vypustite kvapalinu. " +
                        "3. Nasaďte nové tesniace podložky a dotiahnite skrutky na predpísaný moment. " +
                        "4. Pomaly nalejte novú kvapalinu, naštartujte na odvzdušnenie a doplňte expanznú nádobku po rysku FULL.",
                    th = "สเปค: ความจุ $capL L ($type) • น็อตถ่ายปั๊มน้ำ: $wpTorque Nm • น็อตถ่ายเสื้อสูบ: $cylTorque Nm.\n" +
                        "ขั้นตอน: 1. ตรวจสอบให้แน่ใจว่าเครื่องยนต์เย็นสนิทแล้วเปิดฝาหม้อน้ำ " +
                        "2. ถอดน็อตถ่ายน้ำหล่อเย็นที่ปั๊มน้ำ ($wpTorque Nm) และเสื้อสูบ ($cylTorque Nm) เพื่อถ่ายน้ำยาเก่าออก " +
                        "3. เปลี่ยนแหวนรองใหม่และขันน็อตถ่ายให้ได้ค่าแรงขันตามสเปค " +
                        "4. ค่อยๆ เติมน้ำยาหล่อเย็นจนเต็มคอหม้อน้ำ สตาร์ทเดินเบาสั้นๆ เพื่อไล่อากาศ และเติมถังพักให้อยู่ระดับ FULL"
                )
            }
            category.equals("Engine", ignoreCase = true) && (taskName.contains("Oil", ignoreCase = true) || taskName.contains("Olej", ignoreCase = true) || taskName.contains("น้ำมันเครื่อง")) -> {
                val drainTorque = specs?.oilDrainPlugTorqueNm ?: 30.0
                val filterTorque = specs?.oilFilterTorqueNm ?: 17.0
                val capFilter = specs?.oilCapacityLiters ?: 3.0
                val capNoFilter = specs?.oilCapacityNoFilterLiters ?: (capFilter - 0.3).coerceAtLeast(1.0)
                val visc = specs?.oilViscosityAndSpec?.ifBlank { "10W-40 JASO MA2" } ?: "10W-40 JASO MA2"
                val capNoFilterFormatted = String.format(java.util.Locale.US, "%.1f", capNoFilter)
                pickLang(
                    langCode,
                    en = "Specs: With Filter $capFilter L (Without Filter $capNoFilterFormatted L) • Grade: $visc • Drain Plug: $drainTorque Nm • Oil Filter: $filterTorque Nm.\n" +
                        "Procedure: 1. Warm engine for 3 min, shut off, and remove oil filler cap. " +
                        "2. Remove oil pan drain bolt ($drainTorque Nm) and spin-on oil filter ($filterTorque Nm). " +
                        "3. Lightly oil the new filter O-ring, torque filter to $filterTorque Nm, fit a new crush washer on the drain plug, and torque to $drainTorque Nm. " +
                        "4. Pour in $capFilter L of $visc oil, idle for 2 min, check for leaks, and verify sight glass/dipstick level on level ground.",
                    sk = "Špecifikácia: S filtrom $capFilter L (bez filtra $capNoFilterFormatted L) • Viskozita: $visc • Výpustná skrutka: $drainTorque Nm • Filter: $filterTorque Nm.\n" +
                        "Postup: 1. Zahrejte motor na 3 min, vypnite a uvoľnite nalievacie viečko. " +
                        "2. Odskrutkujte výpustnú skrutku ($drainTorque Nm) a olejový filter ($filterTorque Nm). " +
                        "3. Potrite tesnenie nového filtra olejom, dotiahnite filter na $filterTorque Nm, dajte novú podložku pod výpustnú skrutku a dotiahnite na $drainTorque Nm. " +
                        "4. Nalejte $capFilter L oleja $visc, nechajte 2 min bežať na voľnobeh a skontrolujte hladinu v priezore/mierkou.",
                    th = "สเปค: รวมไส้กรอง $capFilter L (ไม่เปลี่ยนกรอง $capNoFilterFormatted L) • เบอร์น้ำมัน: $visc • น็อตถ่าย: $drainTorque Nm • ไส้กรอง: $filterTorque Nm.\n" +
                        "ขั้นตอน: 1. อุ่นเครื่องประมาณ 3 นาที ดับเครื่อง แล้วเปิดฝาเติมน้ำมันเครื่อง " +
                        "2. ถอดน็อตถ่ายน้ำมันเครื่อง ($drainTorque Nm) และไส้กรองน้ำมันเครื่อง ($filterTorque Nm) " +
                        "3. ทาน้ำมันเครื่องบางๆ ที่โอริงกรองใหม่ ขันกรองที่ $filterTorque Nm เปลี่ยนแหวนรองน็อตถ่ายและขันที่ $drainTorque Nm " +
                        "4. เติมน้ำมัน $visc ปริมาณ $capFilter L เดินเบา 2 นาที ตรวจรอยรั่ว และเช็กระดับน้ำมันบนพื้นราบ"
                )
            }
            category.equals("Engine", ignoreCase = true) && (taskName.contains("Valve", ignoreCase = true) || taskName.contains("Ventil", ignoreCase = true) || taskName.contains("วาล์ว")) -> {
                val intake = specs?.valveClearanceIntakeMm?.takeIf { it.isNotBlank() } ?: "0.10–0.20"
                val exhaust = specs?.valveClearanceExhaustMm?.takeIf { it.isNotBlank() } ?: "0.20–0.30"
                pickLang(
                    langCode,
                    en = "Specs (Cold Engine): Intake Clearance: $intake mm • Exhaust Clearance: $exhaust mm.\n" +
                        "Procedure: 1. With engine stone cold (<35°C), remove fuel tank, airbox, and valve cover. " +
                        "2. Rotate crankshaft to TDC on compression stroke for each cylinder. " +
                        "3. Measure clearance between cam lobes and buckets/rockers using feeler gauges; record values and reshim if outside spec.",
                    sk = "Špecifikácia (studený motor): Sacie ventily: $intake mm • Výfukové ventily: $exhaust mm.\n" +
                        "Postup: 1. Na studenom motore (<35°C) demontujte nádrž, airbox a veko ventilov. " +
                        "2. Nastavte piest do hornej úvrate (TDC) kompresného zdvihu. " +
                        "3. Zmerajte vôle lístkovými mierkami, zapíšte hodnoty a pri odchýlke vymeňte podložky (shimy).",
                    th = "สเปค (เครื่องเย็น): วาล์วไอดี: $intake mm • วาล์วไอเสีย: $exhaust mm.\n" +
                        "ขั้นตอน: 1. ขณะเครื่องเย็นสนิท (<35°C) ถอดถังน้ำมัน หม้อกรองอากาศ และฝาครอบวาล์ว " +
                        "2. หมุนข้อเหวี่ยงไปที่จุดศูนย์ตายบน (TDC) จังหวะอัดของแต่ละสูบ " +
                        "3. ใช้ฟีลเลอร์เกจวัดระยะห่างวาล์ว จดบันทึกค่า และปรับเปลี่ยนชิมวาล์วหากอยู่นอกสเปค"
                )
            }
            category.equals("Engine", ignoreCase = true) && (taskName.contains("Air", ignoreCase = true) || taskName.contains("Vzduch", ignoreCase = true) || taskName.contains("กรองอากาศ")) -> {
                pickLang(
                    langCode,
                    en = "Specs: Inspect/replace air filter element and clean airbox housing.\n" +
                        "Procedure: 1. Lift or remove fuel tank and unbolt airbox cover. " +
                        "2. Inspect filter pleats for debris or oil saturation; replace paper element or clean/re-oil reusable element. " +
                        "3. Wipe inside of airbox clean and drain crankcase breather catch tube.",
                    sk = "Špecifikácia: Kontrola / výmena vzduchového filtra a vyčistenie airboxu.\n" +
                        "Postup: 1. Nadvihnite nádrž a odskrutkujte veko airboxu. " +
                        "2. Skontrolujte znečistenie vložky filtra; papierový vymeňte, športový vyčistite a naimpregnujte. " +
                        "3. Vytrite vnútro airboxu a vypustite odkalovaciu hadičku odvetrania kľukovky.",
                    th = "สเปค: ตรวจเช็ก / เปลี่ยนไส้กรองอากาศ และทำความสะอาดหม้อกรอง\n" +
                        "ขั้นตอน: 1. ยกหรือถอดถังน้ำมันแล้วเปิดฝาหม้อกรองอากาศ " +
                        "2. ตรวจสภาพไส้กรอง เปลี่ยนใหม่หากเป็นกรองกระดาษ หรือล้างและเคลือบน้ำมันหากเป็นกรองแต่ง " +
                        "3. เช็ดทำความสะอาดด้านในหม้อกรองและระบายท่อดักไอน้ำมันเครื่อง"
                )
            }
            taskName.contains("Pad", ignoreCase = true) || taskName.contains("platnič", ignoreCase = true) || taskName.contains("doštič", ignoreCase = true) || taskName.contains("ผ้าเบรก") -> {
                val frontCal = specs?.frontCaliperBoltsTorqueNm ?: 35.0
                val rearCal = specs?.rearCaliperBoltsTorqueNm ?: 27.0
                pickLang(
                    langCode,
                    en = "Specs: Front Caliper Bolts: $frontCal Nm • Rear Caliper Bolts: $rearCal Nm • Min. Pad Thickness: 1.0–1.5 mm.\n" +
                        "Procedure: 1. Remove caliper mounting bolts ($frontCal Nm front / $rearCal Nm rear) and extract old brake pads. " +
                        "2. Clean exposed caliper pistons with brake cleaner and carefully push them back into caliper bore. " +
                        "3. Install new brake pads, torque caliper bolts to spec, and pump brake lever/pedal several times to restore pressure before riding.",
                    sk = "Špecifikácia: Predné strmene: $frontCal Nm • Zadný strmeň: $rearCal Nm • Min. hrúbka obloženia: 1.0–1.5 mm.\n" +
                        "Postup: 1. Demontujte skrutky strmeňa ($frontCal Nm vpredu / $rearCal Nm vzadu) a vyberte staré brzdové platničky. " +
                        "2. Vyčistite brzdové piestiky čističom bŕzd a zatlačte ich späť do strmeňa. " +
                        "3. Založte nové doštičky/platničky, dotiahnite skrutky strmeňa na moment a niekoľkokrát stlačte páčku/pedál pred jazdou.",
                    th = "สเปค: น็อตคาลิปเปอร์หน้า: $frontCal Nm • น็อตคาลิปเปอร์หลัง: $rearCal Nm • ความหนาผ้าเบรกขั้นต่ำ: 1.0–1.5 mm.\n" +
                        "ขั้นตอน: 1. ถอดน็อตยึดคาลิปเปอร์ ($frontCal Nm หน้า / $rearCal Nm หลัง) และนำผ้าเบรกเก่าออก " +
                        "2. ล้างลูกสูบคาลิปเปอร์ด้วยน้ำยาล้างเบรกแล้วดันลูกสูบกลับเข้าที่อย่างระมัดระวัง " +
                        "3. ใส่ผ้าเบรกใหม่ ขันน็อตคาลิปเปอร์ตามสเปค และย้ำก้าน/แป้นเบรกหลายๆ ครั้งก่อนขับขี่"
                )
            }
            category.equals("Brakes", ignoreCase = true) || taskName.contains("Brake", ignoreCase = true) || taskName.contains("Brzd", ignoreCase = true) || taskName.contains("เบรก") -> {
                val frontCal = specs?.frontCaliperBoltsTorqueNm ?: 35.0
                val rearCal = specs?.rearCaliperBoltsTorqueNm ?: 27.0
                val bleed = specs?.brakeBleedNippleTorqueNm ?: 8.0
                val fluidType = specs?.brakeFluidType?.ifBlank { "DOT 4" } ?: "DOT 4"
                val volMl = specs?.brakeFluidVolumeMl ?: 300
                pickLang(
                    langCode,
                    en = "Specs: Fluid $fluidType (~$volMl ml) • Front Caliper Bolts: $frontCal Nm • Rear Caliper Bolts: $rearCal Nm • Bleed Nipples: $bleed Nm.\n" +
                        "Procedure: 1. Cover painted surfaces with shop towels. " +
                        "2. Syringe old fluid from master cylinder reservoir and refill with fresh sealed $fluidType. " +
                        "3. Bleed from furthest caliper to closest until fluid runs crystal clear and bubble-free; torque bleed nipples to $bleed Nm and verify firm lever feel.",
                    sk = "Špecifikácia: Kvapalina $fluidType (~$volMl ml) • Predné strmene: $frontCal Nm • Zadný strmeň: $rearCal Nm • Odvzdušňovacie skrutky: $bleed Nm.\n" +
                        "Postup: 1. Zakryte lakované časti handrou. " +
                        "2. Odsajte starú kvapalinu z nádobky a nalejte novú $fluidType. " +
                        "3. Odvzdušňujte od najvzdialenejšieho strmeňa, kým netečie čistá kvapalina bez bublín; dotiahnite odvzdušňovák na $bleed Nm.",
                    th = "สเปค: น้ำมันเบรก $fluidType (~$volMl ml) • คาลิปเปอร์หน้า: $frontCal Nm • คาลิปเปอร์หลัง: $rearCal Nm • น็อตไล่ลม: $bleed Nm.\n" +
                        "ขั้นตอน: 1. คลุมชิ้นส่วนสีรถด้วยผ้าเพื่อป้องกันน้ำมันเบรกกัดสี " +
                        "2. ดูดน้ำมันเบรกเก่าออกจากกระปุกแล้วเติม $fluidType ใหม่จากขวดที่ปิดสนิท " +
                        "3. ไล่ลมจากคาลิปเปอร์ที่ไกลที่สุดก่อนจนน้ำมันใสไร้ฟองอากาศ ขันน็อตไล่ลมที่ $bleed Nm และเช็กความแน่นของก้านเบรก"
                )
            }
            category.equals("Tires", ignoreCase = true) || taskName.contains("Tire", ignoreCase = true) || taskName.contains("Axle", ignoreCase = true) || taskName.contains("Pneu", ignoreCase = true) || taskName.contains("ยาง") || taskName.contains("แกนล้อ") -> {
                val frontPsi = specs?.frontTirePressurePsi ?: 36.0
                val rearPsi = specs?.rearTirePressurePsi ?: 42.0
                val frontBar = String.format(java.util.Locale.US, "%.2f", frontPsi / 14.5038)
                val rearBar = String.format(java.util.Locale.US, "%.2f", rearPsi / 14.5038)
                val rearAxle = specs?.rearAxleNutTorqueNm ?: 100.0
                val frontAxle = specs?.frontAxleTorqueNm ?: 65.0
                val pinch = specs?.frontPinchBoltsTorqueNm ?: 20.0
                pickLang(
                    langCode,
                    en = "Specs: Cold Pressure Front $frontPsi PSI ($frontBar Bar) / Rear $rearPsi PSI ($rearBar Bar) • Rear Axle Nut: $rearAxle Nm • Front Axle: $frontAxle Nm • Pinch Bolts: $pinch Nm.\n" +
                        "Procedure: 1. Check cold tire pressures before riding. " +
                        "2. Inspect tread depth (minimum 1.6 mm / 2.0 mm recommended) and check sidewalls for cracks or punctures. " +
                        "3. Verify axle nut ($rearAxle Nm) and front axle/pinch bolts ($frontAxle Nm / $pinch Nm) when servicing wheels.",
                    sk = "Špecifikácia: Tlak za studena vpredu $frontPsi PSI ($frontBar Bar) / vzadu $rearPsi PSI ($rearBar Bar) • Matica zadnej osi: $rearAxle Nm • Predná os: $frontAxle Nm • Zaisťovacie skrutky: $pinch Nm.\n" +
                        "Postup: 1. Zmerajte tlaky pred jazdou na studených pneumatikách. " +
                        "2. Skontrolujte hĺbku dezénu (min. 1.6 mm / odporúčané 2.0 mm) a prípadné praskliny. " +
                        "3. Pri demontáži kolies dotiahnite zadnú os na $rearAxle Nm a prednú os na $frontAxle Nm (zaisťovacie skrutky $pinch Nm).",
                    th = "สเปค: ลมยางขณะเย็น หน้า $frontPsi PSI ($frontBar Bar) / หลัง $rearPsi PSI ($rearBar Bar) • น็อตแกนล้อหลัง: $rearAxle Nm • แกนล้อหน้า: $frontAxle Nm • น็อตยึดแกนล้อหน้า: $pinch Nm.\n" +
                        "ขั้นตอน: 1. วัดลมยางขณะยางเย็นก่อนออกเดินทาง " +
                        "2. ตรวจความลึกดอกยาง (ขั้นต่ำ 1.6 mm / แนะนำ 2.0 mm) และตรวจแก้มยางหารอยแตกร้าวหรือตะปู " +
                        "3. เมื่อถอดประกอบล้อ ขันน็อตแกนล้อหลังที่ $rearAxle Nm และแกนล้อหน้า/น็อตยึดที่ $frontAxle Nm / $pinch Nm"
                )
            }
            taskName.contains("Timing", ignoreCase = true) || taskName.contains("Rozvod", ignoreCase = true) || taskName.contains("ไทม์มิ่ง") || taskName.contains("ราวลิ้น") -> {
                pickLang(
                    langCode,
                    en = "Specs: Inspect/replace timing belt or chain kit including tensioners, idlers, and water pump.\n" +
                        "Procedure: 1. Check belt condition/tensioner play and inspect water pump weep hole. " +
                        "2. Lock cam/crank timing marks and torque tensioner bolts to OEM spec.",
                    sk = "Špecifikácia: Kontrola / výmena rozvodového remeňa alebo reťaze vrátane vodnej pumpy a kladiek.\n" +
                        "Postup: 1. Skontrolujte stav remeňa/napínaka a prípadné úniky z vodnej pumpy. " +
                        "2. Pri výmene dodržte časovanie vačkových hriadeľov a dotiahnite kladky na predpísaný moment.",
                    th = "สเปค: ตรวจเช็ก / เปลี่ยนสายพานไทม์มิ่งหรือชุดโซ่ราวลิ้น รวมลูกรอก ตัวตั้ง และปั๊มน้ำ\n" +
                        "ขั้นตอน: 1. ตรวจสภาพสายพาน/ตัวตั้ง และตรวจหารอยรั่วซึมที่รูระบายปั๊มน้ำ " +
                        "2. ล็อกมาร์คไทม์มิ่งแคมชาร์ฟ/ข้อเหวี่ยงให้ตรงและขันน็อตลูกรอกตามค่าแรงขันโรงงาน"
                )
            }
            category.equals("Drivetrain", ignoreCase = true) || taskName.contains("Chain", ignoreCase = true) || taskName.contains("Reťaz", ignoreCase = true) || taskName.contains("โซ่") -> {
                val slack = specs?.chainSlackMm ?: "25-35"
                val rearAxle = specs?.rearAxleNutTorqueNm ?: 100.0
                pickLang(
                    langCode,
                    en = "Specs: Chain Free Play / Drive Spec: $slack mm • Rear Axle Nut: $rearAxle Nm.\n" +
                        "Procedure: 1. Clean chain thoroughly with kerosene-based chain cleaner and a soft brush. " +
                        "2. Measure vertical chain slack ($slack mm) midway between sprockets at tightest spot. " +
                        "3. If adjusting, loosen rear axle ($rearAxle Nm), turn left/right adjusters equally to maintain alignment marks, retorque axle to $rearAxle Nm, and apply chain lube to inner rollers.",
                    sk = "Špecifikácia: Prieves reťaze: $slack mm • Matica zadnej osi: $rearAxle Nm.\n" +
                        "Postup: 1. Vyčistite reťaz čističom a jemnou kefou. " +
                        "2. Zmerajte prieves reťaze ($slack mm) v strede medzi rozetami na najtesnejšom mieste. " +
                        "3. Pri napínaní uvoľnite os ($rearAxle Nm), nastavte napínaky rovnomerne na oboch stranách, dotiahnite maticu osi na $rearAxle Nm a namažte reťaz.",
                    th = "สเปค: ระยะหย่อนโซ่: $slack mm • น็อตแกนล้อหลัง: $rearAxle Nm.\n" +
                        "ขั้นตอน: 1. ล้างทำความสะอาดโซ่ด้วยน้ำยาล้างโซ่และแปรงขนนุ่ม " +
                        "2. วัดระยะหย่อนโซ่แนวดิ่ง ($slack mm) ที่กึ่งกลางระหว่างสเตอร์หน้า-หลังในจุดที่โซ่ตึงสุด " +
                        "3. หากต้องตั้งโซ่ คลายแกนล้อหลัง ($rearAxle Nm) ปรับหางปลาซ้าย-ขวาให้มาร์คตรงกัน ขันแกนล้อกลับที่ $rearAxle Nm แล้วหยอดน้ำมันโซ่ด้านใน"
                )
            }
            category.equals("Ignition", ignoreCase = true) || taskName.contains("Spark", ignoreCase = true) || taskName.contains("Sviečk", ignoreCase = true) || taskName.contains("หัวเทียน") -> {
                val model = specs?.sparkPlugModel?.takeIf { it.isNotBlank() } ?: "OEM Iridium/Standard"
                val gap = specs?.sparkPlugGapMm?.takeIf { it.isNotBlank() } ?: "0.8–0.9"
                val torque = specs?.sparkPlugTorqueNm ?: 13.0
                pickLang(
                    langCode,
                    en = "Specs: Plug Model: $model • Electrode Gap: $gap mm • Torque: $torque Nm.\n" +
                        "Procedure: 1. Blow compressed air around spark plug wells before removing ignition coils. " +
                        "2. Remove old plugs and inspect insulator color. " +
                        "3. Verify gap ($gap mm), thread new plugs in by hand to prevent cross-threading, and torque to $torque Nm.",
                    sk = "Špecifikácia: Model sviečky: $model • Odtrh elektród: $gap mm • Uťahovací moment: $torque Nm.\n" +
                        "Postup: 1. Vyfúkajte okolie cievok stlačeným vzduchom pred demontážou. " +
                        "2. Vymontujte staré sviečky a skontrolujte sfarbenie izolátora. " +
                        "3. Overte medzeru ($gap mm), naskrutkujte nové sviečky rukou a dotiahnite momentovým kľúčom na $torque Nm.",
                    th = "สเปค: รุ่นหัวเทียน: $model • ระยะเขี้ยวหัวเทียน: $gap mm • แรงขัน: $torque Nm.\n" +
                        "ขั้นตอน: 1. เป่าลมทำความสะอาดรอบเบ้าหัวเทียนก่อนถอดคอยล์จุดระเบิด " +
                        "2. ถอดหัวเทียนเก่าออกและตรวจดูสีของฉนวนกระเบื้อง " +
                        "3. เช็กระยะเขี้ยว ($gap mm) ขันหัวเทียนใหม่ด้วยมือก่อนเพื่อกันเกลียวปีน แล้วใช้ประแจปอนด์ขันที่ $torque Nm"
                )
            }
            taskName.contains("Fork", ignoreCase = true) || taskName.contains("Vidlic", ignoreCase = true) || taskName.contains("โช้คหน้า") || taskName.contains("ซีลโช้ค") -> {
                val forkOilMl = specs?.forkOilCapacityPerLegMl ?: 450.0
                val forkOilWt = specs?.forkOilWeight?.takeIf { it.isNotBlank() } ?: "10W"
                val pinch = specs?.frontPinchBoltsTorqueNm ?: 20.0
                val axle = specs?.frontAxleTorqueNm ?: 65.0
                pickLang(
                    langCode,
                    en = "Specs: Fork Oil Capacity: $forkOilMl ml/leg • Weight: $forkOilWt • Pinch Bolts: $pinch Nm • Front Axle: $axle Nm.\n" +
                        "Procedure: 1. Loosen top fork cap and triple clamp pinch bolts before removing fork legs. " +
                        "2. Drain old suspension oil, inspect stanchions for pitting/chips, and replace oil and dust seals. " +
                        "3. Refill with $forkOilMl ml of $forkOilWt fork oil, pump cartridge to bleed air, and torque axle ($axle Nm) and pinch bolts ($pinch Nm) to spec.",
                    sk = "Špecifikácia: Objem vidlicového oleja: $forkOilMl ml/klzák • Viskozita: $forkOilWt • Zaisťovacie skrutky (pinch bolts): $pinch Nm • Predná os: $axle Nm.\n" +
                        "Postup: 1. Uvoľnite horné zátky vidlice a skrutky okuliarov pred demontážou tlmičov. " +
                        "2. Vypustite starý vidlicový olej, skontrolujte klzáky a vymeňte guferá a prachovky. " +
                        "3. Nalejte $forkOilMl ml oleja $forkOilWt, odvzdušnite cartridgovú pumpu a dotiahnite prednú os na $axle Nm (zaisťovacie skrutky $pinch Nm).",
                    th = "สเปค: ปริมาณน้ำมันโช้ค: $forkOilMl ml/ข้าง • เบอร์น้ำมัน: $forkOilWt • น็อตยึดแกนล้อ: $pinch Nm • แกนล้อหน้า: $axle Nm.\n" +
                        "ขั้นตอน: 1. คลายฝาบนโช้คและน็อตแผงคอก่อนถอดกระบอกโช้คลงมา " +
                        "2. ถ่ายน้ำมันโช้คเก่าออก ตรวจแกนโช้คหารอยตามด/รอยบิ่น และเปลี่ยนซีลน้ำมันกับซีลกันฝุ่น " +
                        "3. เติมน้ำมันโช้ค $forkOilWt ปริมาณ $forkOilMl ml/ข้าง ชักแกนไล่อากาศ และขันแกนล้อ ($axle Nm) กับน็อตยึดแกนล้อ ($pinch Nm) ตามสเปค"
                )
            }
            taskName.contains("Shock", ignoreCase = true) || taskName.contains("Tlmič", ignoreCase = true) || taskName.contains("โช้คหลัง") || taskName.contains("โช้คอัพ") -> {
                val rearAxle = specs?.rearAxleNutTorqueNm ?: 100.0
                val shockMountTorque = specs?.torquesNm?.get("Rear Shock Mount") ?: specs?.boltTorquesNm?.get("Rear Shock Mount") ?: 44.0
                pickLang(
                    langCode,
                    en = "Specs: Shock Mount Bolts: $shockMountTorque Nm • Rear Axle Nut: $rearAxle Nm • Recommended Rider Sag: 30–40 mm.\n" +
                        "Procedure: 1. Support bike securely under frame/engine so rear swingarm is fully unloaded. " +
                        "2. Inspect shock shaft for fluid leaks and check swingarm linkage bushings for free play. " +
                        "3. Check and torque shock mount hardware ($shockMountTorque Nm) and rear axle nut ($rearAxle Nm).",
                    sk = "Špecifikácia: Uchytenie tlmiča: $shockMountTorque Nm • Zadná os: $rearAxle Nm • Odporúčaný priehyb (sag): 30–40 mm.\n" +
                        "Postup: 1. Odľahčite zadné koleso podopretím rámu motocykla. " +
                        "2. Skontrolujte tesnosť piestnice tlmiča a vôľu ložísk prepákovania kyvnej vidlice. " +
                        "3. Skontrolujte a dotiahnite skrutky uchytenia tlmiča na $shockMountTorque Nm a maticu zadnej osi na $rearAxle Nm.",
                    th = "สเปค: น็อตยึดโช้คหลัง: $shockMountTorque Nm • น็อตแกนล้อหลัง: $rearAxle Nm • ระยะยุบ Rider Sag แนะนำ: 30–40 mm.\n" +
                        "ขั้นตอน: 1. ยกรถให้ล้อหลังลอยจากพื้นเพื่อปลดโหลดสวิงอาร์ม " +
                        "2. ตรวจแกนโช้คหารอยรั่วซึมของน้ำมันและเช็กความหลวมของลูกปืนกระเดื่องสวิงอาร์ม " +
                        "3. ตรวจเช็กและขันน็อตยึดโช้คหลัง ($shockMountTorque Nm) และน็อตแกนล้อหลัง ($rearAxle Nm)"
                )
            }
            taskName.contains("Clutch", ignoreCase = true) || taskName.contains("Throttle", ignoreCase = true) ||
                taskName.contains("Spojk", ignoreCase = true) || taskName.contains("Plyn", ignoreCase = true) ||
                taskName.contains("คลัตช์") || taskName.contains("คันเร่ง") -> {
                val idle = specs?.idleSpeedRpm?.takeIf { it.isNotBlank() } ?: "1,200–1,400 RPM"
                pickLang(
                    langCode,
                    en = "Specs: Idle Speed: $idle • Clutch Lever Freeplay: 2–3 mm • Throttle Twistgrip Freeplay: 2–4 mm.\n" +
                        "Procedure: 1. Inspect and measure freeplay on clutch lever (2–3 mm) and throttle twistgrip (2–4 mm). " +
                        "2. Lubricate control cables and verify snappy throttle return without binding from steering lock to lock. " +
                        "3. With engine warm, confirm steady idle ($idle) does not fluctuate when turning handlebars.",
                    sk = "Špecifikácia: Voľnobežné otáčky: $idle • Vôľa páčky spojky: 2–3 mm • Vôľa rukoväte plynu: 2–4 mm.\n" +
                        "Postup: 1. Skontrolujte voľný chod spojkovej páčky (2–3 mm) a rukoväte plynu (2–4 mm). " +
                        "2. Premažte lanká špeciálnym mazivom a preverte plynulý návrat plynu pri plnom vytočení riadidiel v oboch smeroch. " +
                        "3. Pri naštartovanom motore overte stabilný voľnobeh ($idle) bez samovoľného pridávania pri otáčaní riadidlami.",
                    th = "สเปค: รอบเดินเบา: $idle • ระยะฟรีก้านคลัตช์: 2–3 mm • ระยะฟรีปลอกคันเร่ง: 2–4 mm.\n" +
                        "ขั้นตอน: 1. ตรวจวัดระยะฟรีที่ก้านคลัตช์ (2–3 mm) และปลอกคันเร่ง (2–4 mm) " +
                        "2. หล่อลื่นสายคลัตช์/สายคันเร่ง และตรวจการดีดกลับของคันเร่งเมื่อหักแฮนด์สุดซ้าย-ขวา " +
                        "3. ขณะเครื่องอุ่น ตรวจสอบว่ารอบเดินเบา ($idle) นิ่งไม่เร่งขึ้นเองเมื่อหมุนแฮนด์"
                )
            }
            taskName.contains("Steering", ignoreCase = true) || taskName.contains("Krk", ignoreCase = true) || taskName.contains("ลูกปืนคอ") || taskName.contains("คอรถ") -> {
                val stemNut = specs?.torquesNm?.get("Steering Stem Nut") ?: specs?.boltTorquesNm?.get("Steering Stem Nut") ?: 110.0
                val pinch = specs?.frontPinchBoltsTorqueNm ?: 20.0
                pickLang(
                    langCode,
                    en = "Specs: Steering Stem Nut: $stemNut Nm • Triple Clamp Pinch Bolts: $pinch Nm.\n" +
                        "Procedure: 1. Lift front wheel off ground and sweep steering lock to lock to check for notches, roughness, or center detent. " +
                        "2. Rock bottom of fork legs back and forth to check for radial play or clunking in the head tube. " +
                        "3. Adjust bearing preload if loose, retorque steering stem nut ($stemNut Nm), and torque pinch bolts ($pinch Nm).",
                    sk = "Špecifikácia: Matica krku riadenia: $stemNut Nm • Zaisťovacie skrutky vidlice: $pinch Nm.\n" +
                        "Postup: 1. Zdvihnite predné koleso do vzduchu a overte hladký pohyb riadidiel bez zadrhávania alebo aretácie v strede. " +
                        "2. Uchopte spodnú časť vidlice a potlačením dopredu a dozadu skontrolujte vôľu v ložiskách riadenia. " +
                        "3. Pri uvoľnení nastavte predpätie ložísk krku, dotiahnite centrálnu maticu na $stemNut Nm a skrutky okuliarov na $pinch Nm.",
                    th = "สเปค: น็อตแกนคอ: $stemNut Nm • น็อตแผงคอ: $pinch Nm.\n" +
                        "ขั้นตอน: 1. ยกล้อหน้าให้ลอยจากพื้นแล้วหมุนแฮนด์ซ้าย-ขวาสุดเพื่อเช็กอาการสะดุดหรือเป็นร่องตรงกลาง " +
                        "2. จับปลายกระบอกโช้คโยกหน้า-หลังเพื่อตรวจเช็กระยะคลอนของลูกปืนคอ " +
                        "3. หากหลวมให้ปรับตั้งพรีโหลดลูกปืนคอ ขันน็อตแกนคอ ($stemNut Nm) และน็อตแผงคอ ($pinch Nm) ตามสเปค"
                )
            }
            taskName.contains("Battery", ignoreCase = true) || taskName.contains("Batér", ignoreCase = true) || taskName.contains("แบตเตอรี่") -> {
                val idle = specs?.idleSpeedRpm?.takeIf { it.isNotBlank() } ?: "1,200–1,400 RPM"
                pickLang(
                    langCode,
                    en = "Specs: Battery Resting Voltage: >12.6 V • Charging Voltage (@ 5,000 RPM): 13.8–14.8 V • Idle: $idle.\n" +
                        "Procedure: 1. Measure resting battery voltage across terminals (>12.6 V = good; <12.4 V indicates recharge needed). " +
                        "2. Clean battery terminals of any corrosion, torque terminal bolts securely, and apply dielectric grease. " +
                        "3. Start engine and verify charging system output voltage rises to 13.8–14.8 V at ~5,000 RPM.",
                    sk = "Špecifikácia: Pokojové napätie batérie: >12.6 V • Dobíjacie napätie (pri 5 000 RPM): 13.8–14.8 V • Voľnobeh: $idle.\n" +
                        "Postup: 1. Zmerajte pokojové napätie multimetrom (ak je pod 12.4 V, nabite inteligentnou nabíjačkou). " +
                        "2. Očistite póly batérie od oxidácie, pevne dotiahnite káblové oká a ošetrite póly vazelínou. " +
                        "3. Naštartujte motor a overte, že dobíjacie napätie dosiahne 13.8–14.8 V pri zvýšených otáčkach.",
                    th = "สเปค: แรงดันขณะพัก: >12.6 V • แรงดันชาร์จ (@ 5,000 RPM): 13.8–14.8 V • รอบเดินเบา: $idle.\n" +
                        "ขั้นตอน: 1. วัดแรงดันไฟแบตเตอรี่ขณะดับเครื่อง (>12.6 V = ปกติ; <12.4 V ควรชาร์จไฟเพิ่ม) " +
                        "2. ทำความสะอาดขั้วแบตจากคราบขี้เกลือ ขันน็อตขั้วให้แน่น และทาจาระบีป้องกันขั้ว " +
                        "3. สตาร์ทเครื่องและตรวจว่าระบบชาร์จจ่ายไฟขึ้นถึง 13.8–14.8 V ที่ประมาณ 5,000 RPM"
                )
            }
            taskName.contains("Light", ignoreCase = true) || taskName.contains("Svetl", ignoreCase = true) || taskName.contains("ไฟส่อง") || taskName.contains("ไฟเลี้ยว") || taskName.contains("หลอดไฟ") -> {
                val modelName = specs?.motorcycleModel?.takeIf { it.isNotBlank() } ?: "12V System"
                pickLang(
                    langCode,
                    en = "Specs: Electrical System: $modelName • Operating Voltage: 12V DC • Flash Rate: 60–120 pulses/min.\n" +
                        "Procedure: 1. Check headlights (low and high beams), parking lights, and license plate illumination. " +
                        "2. Verify brake light actuation independently from both front brake lever and rear brake foot pedal. " +
                        "3. Test turn signals left/right, 4-way hazard flashers, horn, and all dashboard warning indicators.",
                    sk = "Špecifikácia: Elektrický systém: $modelName • Napätie: 12 V • Frekvencia smeroviek: 60–120 bliknutí/min.\n" +
                        "Postup: 1. Skontrolujte funkciu stretávacích, diaľkových a obrysových svetiel. " +
                        "2. Overte rozsvietenie brzdového svetla pri stlačení prednej páčky aj zadného nožného pedála. " +
                        "3. Vyskúšajte smerovky na oboch stranách, výstražné svetlá, klaksón a kontrolky na prístrojovej doske.",
                    th = "สเปค: ระบบไฟฟ้า: $modelName • แรงดันใช้งาน: 12V DC • ความถี่ไฟเลี้ยว: 60–120 ครั้ง/นาที\n" +
                        "ขั้นตอน: 1. ตรวจเช็กไฟหน้า (ไฟต่ำและไฟสูง) ไฟหรี่ และไฟส่องป้ายทะเบียน " +
                        "2. ตรวจไฟเบรกให้ติดครบทั้งจากการบีบก้านเบรกหน้าและเหยียบแป้นเบรกหลัง " +
                        "3. ทดสอบไฟเลี้ยวซ้าย/ขวา ไฟฉุกเฉิน แตร และไฟเตือนทั้งหมดบนหน้าปัด"
                )
            }
            taskName.contains("Bolt", ignoreCase = true) || taskName.contains("Fastener", ignoreCase = true) ||
                taskName.contains("Torque", ignoreCase = true) || taskName.contains("Skrut", ignoreCase = true) ||
                taskName.contains("น็อต") || taskName.contains("แรงขัน") -> {
                val rearAxle = specs?.rearAxleNutTorqueNm ?: 100.0
                val frontAxle = specs?.frontAxleTorqueNm ?: 65.0
                val frontCal = specs?.frontCaliperBoltsTorqueNm ?: 35.0
                val rearCal = specs?.rearCaliperBoltsTorqueNm ?: 27.0
                val pinch = specs?.frontPinchBoltsTorqueNm ?: 20.0
                pickLang(
                    langCode,
                    en = "Specs: Front Axle: $frontAxle Nm • Pinch Bolts: $pinch Nm • Rear Axle Nut: $rearAxle Nm • Front Calipers: $frontCal Nm • Rear Caliper: $rearCal Nm.\n" +
                        "Procedure: 1. Visually and mechanically check critical chassis, suspension, engine mount, and handlebar fasteners. " +
                        "2. Use a calibrated torque wrench to verify specs: axles ($frontAxle Nm front / $rearAxle Nm rear), calipers ($frontCal Nm front / $rearCal Nm rear), and pinch bolts ($pinch Nm). " +
                        "3. Replace any damaged or corroded hardware and apply threadlocker where specified by service manual.",
                    sk = "Špecifikácia: Predná os: $frontAxle Nm • Zaisťovacie skrutky: $pinch Nm • Zadná os: $rearAxle Nm • Predné strmene: $frontCal Nm • Zadný strmeň: $rearCal Nm.\n" +
                        "Postup: 1. Skontrolujte vizuálne a mechanicky všetky kľúčové skrutkové spoje na ráme, podvozku a riadidlách. " +
                        "2. Momentovým kľúčom overte predpísané momenty: osi kolies ($frontAxle / $rearAxle Nm), strmene ($frontCal / $rearCal Nm) a pinch bolts ($pinch Nm). " +
                        "3. Vymeňte poškodené spojovacie prvky a na kritické spoje aplikujte odporúčaný zaisťovač závitov (Loctite).",
                    th = "สเปค: แกนล้อหน้า: $frontAxle Nm • น็อตยึดแกนล้อ: $pinch Nm • น็อตแกนล้อหลัง: $rearAxle Nm • คาลิปเปอร์หน้า: $frontCal Nm • คาลิปเปอร์หลัง: $rearCal Nm.\n" +
                        "ขั้นตอน: 1. ตรวจเช็กน็อตและจุดยึดสำคัญของเฟรม ช่วงล่าง แท่นเครื่อง และแฮนด์บาร์ " +
                        "2. ใช้ประแจปอนด์ทวนค่าแรงขัน: แกนล้อ ($frontAxle Nm หน้า / $rearAxle Nm หลัง), คาลิปเปอร์ ($frontCal Nm หน้า / $rearCal Nm หลัง) และน็อตยึดแกนล้อ ($pinch Nm) " +
                        "3. เปลี่ยนน็อตที่ชำรุดหรือขึ้นสนิมและใช้น้ำยากันคลายตามที่คู่มือซ่อมกำหนด"
                )
            }
            taskName.contains("Alignment", ignoreCase = true) || taskName.contains("Geometri", ignoreCase = true) || taskName.contains("ศูนย์ล้อ") -> {
                pickLang(
                    langCode,
                    en = "Specs: 4-wheel alignment (toe, camber, caster) and steering linkage inspection.\n" +
                        "Procedure: 1. Check tie rods, ball joints, and bushings for play. " +
                        "2. Adjust front/rear toe and camber to OEM specification.",
                    sk = "Špecifikácia: 3D geometria prednej a zadnej nápravy (zbiehavosť, odklon, záklon).\n" +
                        "Postup: 1. Skontrolujte vôle v čapoch riadenia a ramenách nápravy. " +
                        "2. Nastavte zbiehavosť a odklon kolies podľa špecifikácie výrobcu po výmene pneumatík alebo dielov podvozku.",
                    th = "สเปค: ตั้งศูนย์ล้อ 4 ล้อ (Toe, Camber, Caster) และตรวจเช็กคันชักคันส่ง\n" +
                        "ขั้นตอน: 1. ตรวจลูกหมาก คันชัก และบูชช่วงล่างว่ามีระยะคลอนหรือไม่ " +
                        "2. ปรับตั้งมุม Toe และ Camber หน้า/หลังให้ตรงตามสเปคโรงงาน"
                )
            }
            taskName.contains("Cabin", ignoreCase = true) || taskName.contains("Kabín", ignoreCase = true) || taskName.contains("Peľov", ignoreCase = true) || taskName.contains("กรองแอร์") -> {
                pickLang(
                    langCode,
                    en = "Specs: Activated-carbon cabin pollen filter replacement.\n" +
                        "Procedure: 1. Open filter housing behind glovebox or cowl. " +
                        "2. Clean debris and fit new filter matching the AIR FLOW arrow.",
                    sk = "Špecifikácia: Kabínový (peľový) filter s aktívnym uhlím.\n" +
                        "Postup: 1. Vyberte schránku pred spolujazdcom alebo kryt pod stieračmi. " +
                        "2. Vyčistite puzdro a vložte nový filter so správnym smerom prúdenia vzduchu (AIR FLOW).",
                    th = "สเปค: เปลี่ยนไส้กรองแอร์ห้องโดยสารชนิดคาร์บอน\n" +
                        "ขั้นตอน: 1. เปิดฝาครอบกรองแอร์หลังเก๊ะหน้ารถหรือใต้แผงจิ้งหรีด " +
                        "2. ทำความสะอาดฝุ่นและใส่กรองใหม่ให้ลูกศร AIR FLOW ตรงทิศทาง"
                )
            }
            taskName.contains("Fuel Filter", ignoreCase = true) || taskName.contains("Palivov", ignoreCase = true) || taskName.contains("กรองน้ำมันเชื้อเพลิง") -> {
                pickLang(
                    langCode,
                    en = "Specs: Inline or cartridge fuel filter replacement.\n" +
                        "Procedure: 1. Relieve fuel rail pressure safely and disconnect quick-release lines. " +
                        "2. Install new filter respecting flow direction and prime system.",
                    sk = "Špecifikácia: Palivový filter (benzín / nafta).\n" +
                        "Postup: 1. Znížte tlak v palivovom systéme a odpojte rýchlospojky. " +
                        "2. Vymeňte filtračnú vložku/teleso a pri naftovom motore systém odvzdušnite.",
                    th = "สเปค: เปลี่ยนไส้กรองน้ำมันเชื้อเพลิง\n" +
                        "ขั้นตอน: 1. ปล่อยแรงดันในระบบเชื้อเพลิงอย่างปลอดภัยแล้วปลดข้อต่อท่อน้ำมัน " +
                        "2. ใส่กรองใหม่ให้ตรงทิศทางการไหลของน้ำมันและไล่ลมในระบบ"
                )
            }
            taskName.contains("STK", ignoreCase = true) || taskName.contains("Inspection", ignoreCase = true) || taskName.contains("ตรวจสภาพ") || taskName.contains("ตรอ") -> {
                pickLang(
                    langCode,
                    en = "Specs: Mandatory statutory roadworthiness and emissions inspection (STK / EK).\n" +
                        "Procedure: Verify documents, mandatory safety kit, lights, brake balance, tires, and exhaust emissions.",
                    sk = "Špecifikácia: Zákonná technická (STK) a emisná kontrola (EK).\n" +
                        "Postup: Overte platnosť dokladov, povinnú výbavu, svetlá, brzdy, pneumatiky a hodnoty emisií.",
                    th = "สเปค: การตรวจสภาพรถและตรวจวัดค่าไอเสียประจำปี (ตรอ.)\n" +
                        "ขั้นตอน: ตรวจสอบเอกสาร พรบ. อุปกรณ์ความปลอดภัย ไฟส่องสว่าง แรงเบรก ยาง และค่ามลพิษไอเสีย"
                )
            }
            taskName.contains("Vignette", ignoreCase = true) || taskName.contains("Diaľnič", ignoreCase = true) || taskName.contains("Toll", ignoreCase = true) || taskName.contains("ทางด่วน") || taskName.contains("ผ่านทาง") -> {
                pickLang(
                    langCode,
                    en = "Specs: Highway vignette / road toll validity check.\n" +
                        "Procedure: Verify e-vignette registration dates for the vehicle license plate before motorway travel.",
                    sk = "Špecifikácia: Platnosť diaľničnej známky / mýtnych poplatkov.\n" +
                        "Postup: Pred vyjazdením na diaľnicu overte dátum platnosti elektronickej známky pre EČV vozidla.",
                    th = "สเปค: ตรวจสอบวันหมดอายุบัตรผ่านทาง / ค่าทางด่วน\n" +
                        "ขั้นตอน: ตรวจสอบวันใช้งานของสิทธิ์ผ่านทางด่วน/ทางพิเศษให้พร้อมก่อนออกเดินทาง"
                )
            }
            else -> ""
        }
    }

    fun buildStandardMaintenanceTasks(specs: TechnicalSpecsDto?, langCode: String = "en"): List<MaintenanceTaskDto> {
        return listOf(
            MaintenanceTaskDto(
                taskId = "STD_COOLANT",
                category = "Cooling",
                taskName = pickLang(langCode, "Coolant Replacement", "Chladiaca kvapalina", "เปลี่ยนน้ำยาหล่อเย็น"),
                actionType = pickLang(langCode, "Replace", "Vymeniť", "เปลี่ยน"),
                intervalKm = 30000.0,
                intervalMonths = 36,
                warningThresholdKm = 1000.0,
                warningThresholdDays = 30,
                notes = getProcedureGuideForTask("Coolant", "Cooling", specs, langCode)
            ),
            MaintenanceTaskDto(
                taskId = "STD_ENGINE_OIL",
                category = "Engine",
                taskName = pickLang(langCode, "Engine Oil & Filter", "Motorový olej a filter", "น้ำมันเครื่องและไส้กรอง"),
                actionType = pickLang(langCode, "Replace", "Vymeniť", "เปลี่ยน"),
                firstBreakInAtKm = 1000.0,
                intervalKm = 10000.0,
                intervalMonths = 12,
                warningThresholdKm = 500.0,
                warningThresholdDays = 30,
                notes = getProcedureGuideForTask("Engine Oil", "Engine", specs, langCode)
            ),
            MaintenanceTaskDto(
                taskId = "STD_BRAKE_FLUID",
                category = "Brakes",
                taskName = pickLang(langCode, "Brake Fluid Flush", "Brzdová kvapalina", "เปลี่ยนถ่ายน้ำมันเบรก"),
                actionType = pickLang(langCode, "Replace", "Vymeniť", "เปลี่ยน"),
                intervalKm = 20000.0,
                intervalMonths = 24,
                warningThresholdKm = 1000.0,
                warningThresholdDays = 30,
                notes = getProcedureGuideForTask("Brake Fluid", "Brakes", specs, langCode)
            ),
            MaintenanceTaskDto(
                taskId = "STD_TIRES_AXLES",
                category = "Tires",
                taskName = pickLang(langCode, "Tires, Pressures & Axles", "Pneumatiky, tlaky a osi kolies", "ยาง ลมยาง และแกนล้อ"),
                actionType = pickLang(langCode, "Inspect", "Skontrolovať", "ตรวจเช็ก"),
                intervalKm = 2000.0,
                intervalMonths = 1,
                warningThresholdKm = 250.0,
                warningThresholdDays = 7,
                notes = getProcedureGuideForTask("Tires & Axles", "Tires", specs, langCode)
            ),
            MaintenanceTaskDto(
                taskId = "STD_CHAIN_LUBE",
                category = "Drivetrain",
                taskName = pickLang(langCode, "Chain Clean, Lube & Slack", "Čistenie, mazanie a napnutie reťaze", "ล้าง หล่อลื่น และตั้งความตึงโซ่"),
                actionType = pickLang(langCode, "Clean/Lube", "Vyčistiť/Namazať", "ล้าง/หล่อลื่น"),
                intervalKm = 800.0,
                warningThresholdKm = 150.0,
                notes = getProcedureGuideForTask("Chain & Sprockets", "Drivetrain", specs, langCode)
            ),
            MaintenanceTaskDto(
                taskId = "STD_VALVE_CLEARANCE",
                category = "Engine",
                taskName = pickLang(langCode, "Valve Clearance Check", "Kontrola vôle ventilov", "ตรวจเช็กระยะห่างวาล์ว"),
                actionType = pickLang(langCode, "Inspect", "Skontrolovať", "ตรวจเช็ก"),
                intervalKm = 24000.0,
                warningThresholdKm = 1500.0,
                notes = getProcedureGuideForTask("Valve Clearance", "Engine", specs, langCode)
            ),
            MaintenanceTaskDto(
                taskId = "STD_SPARK_PLUGS",
                category = "Ignition",
                taskName = pickLang(langCode, "Spark Plugs", "Zapaľovacie sviečky", "หัวเทียน"),
                actionType = pickLang(langCode, "Replace", "Vymeniť", "เปลี่ยน"),
                intervalKm = 20000.0,
                warningThresholdKm = 1000.0,
                notes = getProcedureGuideForTask("Spark Plugs", "Ignition", specs, langCode)
            ),
            MaintenanceTaskDto(
                taskId = "STD_AIR_FILTER",
                category = "Engine",
                taskName = pickLang(langCode, "Air Filter Element", "Vzduchový filter", "ไส้กรองอากาศ"),
                actionType = pickLang(langCode, "Replace", "Vymeniť", "เปลี่ยน"),
                intervalKm = 15000.0,
                warningThresholdKm = 1000.0,
                notes = getProcedureGuideForTask("Air Filter", "Engine", specs, langCode)
            )
        )
    }


    private val mt09Specs = TechnicalSpecsDto(
        oilCapacityLiters = 3.2,
        oilCapacityNoFilterLiters = 2.8,
        oilViscosityAndSpec = "10W-40 Yamalube JASO MA2",
        coolantCapacityLiters = 1.9,
        coolantType = "Ethylene Glycol 50/50",
        brakeFluidType = "DOT 4",
        brakeFluidVolumeMl = 300,
        forkOilCapacityPerLegMl = 490.0,
        forkOilWeight = "SAE 10W",
        valveClearanceIntakeMm = "0.11-0.20",
        valveClearanceExhaustMm = "0.26-0.30",
        sparkPlugModel = "NGK LMAR9A-9",
        sparkPlugGapMm = "0.8-0.9",
        frontTireSize = "120/70 ZR17",
        rearTireSize = "180/55 ZR17",
        frontTirePressurePsi = 36.0,
        rearTirePressurePsi = 42.0,
        chainSlackMm = "25-35",
        rearAxleNutTorqueNm = 105.0,
        frontAxleTorqueNm = 65.0,
        frontPinchBoltsTorqueNm = 23.0,
        oilDrainPlugTorqueNm = 43.0,
        oilFilterTorqueNm = 17.0,
        frontCaliperBoltsTorqueNm = 35.0,
        rearCaliperBoltsTorqueNm = 27.0,
        brakeBleedNippleTorqueNm = 6.0,
        sparkPlugTorqueNm = 13.0,
        waterPumpDrainBoltTorqueNm = 10.0,
        cylinderDrainBoltTorqueNm = 10.0
    )

    val mt09 = MotorcycleBackupDto(
        motorcycle = MotorcycleDto(
            id = "template_mt09",
            make = "Yamaha",
            model = "MT-09 / Tracer 9",
            year = 2024,
            engineDisplacementCc = 890,
            baseOdometerKm = 0.0,
            accumulatedTrackedKm = 0.0,
            manualAdjustmentOffsetKm = 0.0,
            isActive = true
        ),
        technicalSpecs = mt09Specs,
        maintenanceSchedule = buildStandardMaintenanceTasks(mt09Specs),
        serviceLogs = emptyList()
    )

    private val cb650rSpecs = TechnicalSpecsDto(
        oilCapacityLiters = 2.6,
        oilCapacityNoFilterLiters = 2.3,
        oilViscosityAndSpec = "10W-30 Honda Pro GN4 JASO MA",
        coolantCapacityLiters = 1.9,
        coolantType = "Ethylene Glycol 50/50",
        brakeFluidType = "DOT 4",
        brakeFluidVolumeMl = 300,
        forkOilCapacityPerLegMl = 456.0,
        forkOilWeight = "SAE 10W",
        valveClearanceIntakeMm = "0.13-0.19",
        valveClearanceExhaustMm = "0.24-0.30",
        sparkPlugModel = "NGK CR9EH-9",
        sparkPlugGapMm = "0.8-0.9",
        frontTireSize = "120/70 ZR17",
        rearTireSize = "180/55 ZR17",
        frontTirePressurePsi = 36.0,
        rearTirePressurePsi = 42.0,
        chainSlackMm = "25-35",
        rearAxleNutTorqueNm = 98.0,
        frontAxleTorqueNm = 59.0,
        frontPinchBoltsTorqueNm = 22.0,
        oilDrainPlugTorqueNm = 30.0,
        oilFilterTorqueNm = 26.0,
        frontCaliperBoltsTorqueNm = 30.0,
        rearCaliperBoltsTorqueNm = 27.0,
        brakeBleedNippleTorqueNm = 6.0,
        sparkPlugTorqueNm = 16.0,
        waterPumpDrainBoltTorqueNm = 13.0,
        cylinderDrainBoltTorqueNm = 10.0
    )

    val cb650r = MotorcycleBackupDto(
        motorcycle = MotorcycleDto(
            id = "template_cb650r",
            make = "Honda",
            model = "CB650R / CBR650R",
            year = 2024,
            engineDisplacementCc = 649,
            baseOdometerKm = 0.0,
            accumulatedTrackedKm = 0.0,
            manualAdjustmentOffsetKm = 0.0,
            isActive = true
        ),
        technicalSpecs = cb650rSpecs,
        maintenanceSchedule = buildStandardMaintenanceTasks(cb650rSpecs),
        serviceLogs = emptyList()
    )

    private val r1250gsSpecs = TechnicalSpecsDto(
        oilCapacityLiters = 4.0,
        oilCapacityNoFilterLiters = 3.6,
        oilViscosityAndSpec = "5W-40 BMW Advantec Pro JASO MA2",
        coolantCapacityLiters = 1.6,
        coolantType = "Ethylene Glycol 50/50",
        brakeFluidType = "DOT 4 LV",
        brakeFluidVolumeMl = 350,
        forkOilCapacityPerLegMl = 620.0,
        forkOilWeight = "SAE 7.5W",
        valveClearanceIntakeMm = "0.10-0.17",
        valveClearanceExhaustMm = "0.34-0.41",
        sparkPlugModel = "NGK LMAR8AI-10",
        sparkPlugGapMm = "0.9-1.0",
        frontTireSize = "120/70 R19",
        rearTireSize = "170/60 R17",
        frontTirePressurePsi = 36.0,
        rearTirePressurePsi = 42.0,
        chainSlackMm = "Shaft Drive",
        rearAxleNutTorqueNm = 60.0,
        frontAxleTorqueNm = 50.0,
        frontPinchBoltsTorqueNm = 19.0,
        oilDrainPlugTorqueNm = 42.0,
        oilFilterTorqueNm = 11.0,
        frontCaliperBoltsTorqueNm = 38.0,
        rearCaliperBoltsTorqueNm = 24.0,
        brakeBleedNippleTorqueNm = 7.0,
        sparkPlugTorqueNm = 12.0,
        waterPumpDrainBoltTorqueNm = 10.0,
        cylinderDrainBoltTorqueNm = 10.0
    )

    val r1250gs = MotorcycleBackupDto(
        motorcycle = MotorcycleDto(
            id = "template_r1250gs",
            make = "BMW",
            model = "R 1250 GS",
            year = 2023,
            engineDisplacementCc = 1254,
            baseOdometerKm = 0.0,
            accumulatedTrackedKm = 0.0,
            manualAdjustmentOffsetKm = 0.0,
            isActive = true
        ),
        technicalSpecs = r1250gsSpecs,
        maintenanceSchedule = buildStandardMaintenanceTasks(r1250gsSpecs),
        serviceLogs = emptyList()
    )

    private val ktm890Specs = TechnicalSpecsDto(
        oilCapacityLiters = 2.8,
        oilCapacityNoFilterLiters = 2.5,
        oilViscosityAndSpec = "10W-50 Motorex Power Synt JASO MA2",
        coolantCapacityLiters = 1.6,
        coolantType = "Motorex M3.0 Ethylene Glycol 50/50",
        brakeFluidType = "DOT 4",
        brakeFluidVolumeMl = 300,
        forkOilCapacityPerLegMl = 490.0,
        forkOilWeight = "WP SAE 4W",
        valveClearanceIntakeMm = "0.10-0.15",
        valveClearanceExhaustMm = "0.20-0.25",
        sparkPlugModel = "NGK LKAR8AI-9",
        sparkPlugGapMm = "0.8-0.9",
        frontTireSize = "120/70 ZR17",
        rearTireSize = "180/55 ZR17",
        frontTirePressurePsi = 34.0,
        rearTirePressurePsi = 40.0,
        chainSlackMm = "2-5 (Swingarm)",
        rearAxleNutTorqueNm = 90.0,
        frontAxleTorqueNm = 45.0,
        frontPinchBoltsTorqueNm = 15.0,
        oilDrainPlugTorqueNm = 20.0,
        oilFilterTorqueNm = 15.0,
        frontCaliperBoltsTorqueNm = 45.0,
        rearCaliperBoltsTorqueNm = 25.0,
        brakeBleedNippleTorqueNm = 8.0,
        sparkPlugTorqueNm = 11.0,
        waterPumpDrainBoltTorqueNm = 10.0,
        cylinderDrainBoltTorqueNm = 10.0
    )

    val ktm890 = MotorcycleBackupDto(
        motorcycle = MotorcycleDto(
            id = "template_ktm890",
            make = "KTM",
            model = "890 Duke / Adventure",
            year = 2024,
            engineDisplacementCc = 889,
            baseOdometerKm = 0.0,
            accumulatedTrackedKm = 0.0,
            manualAdjustmentOffsetKm = 0.0,
            isActive = true
        ),
        technicalSpecs = ktm890Specs,
        maintenanceSchedule = buildStandardMaintenanceTasks(ktm890Specs),
        serviceLogs = emptyList()
    )

    private val z900Specs = TechnicalSpecsDto(
        oilCapacityLiters = 3.6,
        oilCapacityNoFilterLiters = 3.3,
        oilViscosityAndSpec = "10W-40 Kawasaki Vent Vert JASO MA2",
        coolantCapacityLiters = 2.4,
        coolantType = "Ethylene Glycol 50/50",
        brakeFluidType = "DOT 4",
        brakeFluidVolumeMl = 300,
        forkOilCapacityPerLegMl = 435.0,
        forkOilWeight = "SAE 10W",
        valveClearanceIntakeMm = "0.15-0.24",
        valveClearanceExhaustMm = "0.22-0.31",
        sparkPlugModel = "NGK CR9EIA-9",
        sparkPlugGapMm = "0.8-0.9",
        frontTireSize = "120/70 ZR17",
        rearTireSize = "180/55 ZR17",
        frontTirePressurePsi = 36.0,
        rearTirePressurePsi = 42.0,
        chainSlackMm = "25-35",
        rearAxleNutTorqueNm = 108.0,
        frontAxleTorqueNm = 108.0,
        frontPinchBoltsTorqueNm = 20.0,
        oilDrainPlugTorqueNm = 29.0,
        oilFilterTorqueNm = 17.5,
        frontCaliperBoltsTorqueNm = 34.0,
        rearCaliperBoltsTorqueNm = 25.0,
        brakeBleedNippleTorqueNm = 7.8,
        sparkPlugTorqueNm = 13.0,
        waterPumpDrainBoltTorqueNm = 10.0,
        cylinderDrainBoltTorqueNm = 10.0
    )

    val z900 = MotorcycleBackupDto(
        motorcycle = MotorcycleDto(
            id = "template_z900",
            make = "Kawasaki",
            model = "Z900 / Ninja 650",
            year = 2024,
            engineDisplacementCc = 948,
            baseOdometerKm = 0.0,
            accumulatedTrackedKm = 0.0,
            manualAdjustmentOffsetKm = 0.0,
            isActive = true
        ),
        technicalSpecs = z900Specs,
        maintenanceSchedule = buildStandardMaintenanceTasks(z900Specs),
        serviceLogs = emptyList()
    )

    private val universalSpecs = TechnicalSpecsDto(
        oilCapacityLiters = 3.0,
        oilCapacityNoFilterLiters = 2.7,
        oilViscosityAndSpec = "10W-40 Synthetic JASO MA2",
        coolantCapacityLiters = 1.8,
        coolantType = "Ethylene Glycol 50/50",
        brakeFluidType = "DOT 4",
        brakeFluidVolumeMl = 300,
        forkOilCapacityPerLegMl = 450.0,
        forkOilWeight = "SAE 10W",
        valveClearanceIntakeMm = "0.10-0.20",
        valveClearanceExhaustMm = "0.20-0.30",
        sparkPlugModel = "NGK CR9EIA-9",
        sparkPlugGapMm = "0.8-0.9",
        frontTireSize = "120/70 ZR17",
        rearTireSize = "180/55 ZR17",
        frontTirePressurePsi = 36.0,
        rearTirePressurePsi = 42.0,
        chainSlackMm = "25-35",
        rearAxleNutTorqueNm = 100.0,
        frontAxleTorqueNm = 65.0,
        frontPinchBoltsTorqueNm = 20.0,
        oilDrainPlugTorqueNm = 30.0,
        oilFilterTorqueNm = 17.0,
        frontCaliperBoltsTorqueNm = 35.0,
        rearCaliperBoltsTorqueNm = 27.0,
        brakeBleedNippleTorqueNm = 8.0,
        sparkPlugTorqueNm = 13.0,
        waterPumpDrainBoltTorqueNm = 10.0,
        cylinderDrainBoltTorqueNm = 10.0
    )

    val universal = MotorcycleBackupDto(
        motorcycle = MotorcycleDto(
            id = "template_universal",
            make = "Universal",
            model = "Street Motorcycle",
            year = 2024,
            engineDisplacementCc = 600,
            baseOdometerKm = 0.0,
            accumulatedTrackedKm = 0.0,
            manualAdjustmentOffsetKm = 0.0,
            isActive = true,
            vehicleProfileType = "MOTO_ROAD",
            tankCapacityLiters = 17.0
        ),
        technicalSpecs = universalSpecs,
        maintenanceSchedule = buildStandardMaintenanceTasks(universalSpecs),
        serviceLogs = emptyList()
    )

    fun buildStandardCarMaintenanceTasks(specs: TechnicalSpecsDto?, langCode: String = "en"): List<MaintenanceTaskDto> {
        return listOf(
            MaintenanceTaskDto(
                taskId = "STD_ENGINE_OIL",
                category = "Engine",
                taskName = pickLang(langCode, "Engine Oil & Filter", "Motorový olej a filter", "น้ำมันเครื่องและไส้กรอง"),
                actionType = pickLang(langCode, "Replace", "Vymeniť", "เปลี่ยน"),
                intervalKm = 15000.0,
                intervalMonths = 12,
                warningThresholdKm = 1000.0,
                warningThresholdDays = 30,
                notes = getProcedureGuideForTask("Engine Oil", "Engine", specs, langCode)
            ),
            MaintenanceTaskDto(
                taskId = "STD_TIMING_BELT",
                category = "Engine",
                taskName = pickLang(langCode, "Timing Belt / Chain Kit", "Rozvody (remeň / reťaz)", "สายพานไทม์มิ่ง / โซ่ราวลิ้น"),
                actionType = pickLang(langCode, "Replace", "Vymeniť", "เปลี่ยน"),
                intervalKm = 120000.0,
                intervalMonths = 60,
                warningThresholdKm = 5000.0,
                warningThresholdDays = 60,
                notes = getProcedureGuideForTask("Timing Belt", "Engine", specs, langCode)
            ),
            MaintenanceTaskDto(
                taskId = "STD_WHEEL_ALIGNMENT",
                category = "Chassis",
                taskName = pickLang(langCode, "Wheel Alignment & Geometry", "Geometria náprav", "ตั้งศูนย์ล้อและช่วงล่าง"),
                actionType = pickLang(langCode, "Inspect", "Skontrolovať", "ตรวจเช็ก"),
                intervalKm = 20000.0,
                intervalMonths = 12,
                warningThresholdKm = 1500.0,
                warningThresholdDays = 30,
                notes = getProcedureGuideForTask("Alignment", "Chassis", specs, langCode)
            ),
            MaintenanceTaskDto(
                taskId = "STD_TIRES_AXLES",
                category = "Tires",
                taskName = pickLang(langCode, "Tire Rotation & Seasonal Change", "Rotácia a sezónne prezutie pneumatík", "สลับยาง / เปลี่ยนยางตามฤดูกาล"),
                actionType = pickLang(langCode, "Replace", "Vymeniť", "เปลี่ยน"),
                intervalKm = 10000.0,
                intervalMonths = 6,
                warningThresholdKm = 1000.0,
                warningThresholdDays = 21,
                notes = getProcedureGuideForTask("Tires", "Tires", specs, langCode)
            ),
            MaintenanceTaskDto(
                taskId = "STD_CABIN_FILTER",
                category = "Engine",
                taskName = pickLang(langCode, "Cabin Pollen Filter", "Kabínový (peľový) filter", "ไส้กรองแอร์"),
                actionType = pickLang(langCode, "Replace", "Vymeniť", "เปลี่ยน"),
                intervalKm = 15000.0,
                intervalMonths = 12,
                warningThresholdKm = 1000.0,
                warningThresholdDays = 30,
                notes = getProcedureGuideForTask("Cabin Filter", "Engine", specs, langCode)
            ),
            MaintenanceTaskDto(
                taskId = "STD_FUEL_FILTER",
                category = "Engine",
                taskName = pickLang(langCode, "Fuel Filter", "Palivový filter", "ไส้กรองน้ำมันเชื้อเพลิง"),
                actionType = pickLang(langCode, "Replace", "Vymeniť", "เปลี่ยน"),
                intervalKm = 30000.0,
                intervalMonths = 24,
                warningThresholdKm = 2000.0,
                warningThresholdDays = 30,
                notes = getProcedureGuideForTask("Fuel Filter", "Engine", specs, langCode)
            ),
            MaintenanceTaskDto(
                taskId = "STD_BRAKE_FLUID",
                category = "Brakes",
                taskName = pickLang(langCode, "Brake Fluid Flush", "Brzdová kvapalina", "เปลี่ยนถ่ายน้ำมันเบรก"),
                actionType = pickLang(langCode, "Replace", "Vymeniť", "เปลี่ยน"),
                intervalKm = 40000.0,
                intervalMonths = 24,
                warningThresholdKm = 2000.0,
                warningThresholdDays = 30,
                notes = getProcedureGuideForTask("Brake Fluid", "Brakes", specs, langCode)
            ),
            MaintenanceTaskDto(
                taskId = "STD_STK_EK",
                category = "Compliance",
                taskName = pickLang(langCode, "Technical & Emissions Inspection (STK/EK)", "Technická a emisná kontrola (STK/EK)", "ตรวจสภาพรถและไอเสีย (ตรอ.)"),
                actionType = pickLang(langCode, "Inspect", "Skontrolovať", "ตรวจเช็ก"),
                intervalMonths = 24,
                warningThresholdDays = 45,
                notes = getProcedureGuideForTask("STK", "Compliance", specs, langCode)
            ),
            MaintenanceTaskDto(
                taskId = "STD_HIGHWAY_VIGNETTE",
                category = "Compliance",
                taskName = pickLang(langCode, "Highway Vignette & Road Tolls", "Diaľničná známka / poplatky", "ค่าผ่านทาง / ทางด่วน"),
                actionType = pickLang(langCode, "Inspect", "Skontrolovať", "ตรวจเช็ก"),
                intervalMonths = 12,
                warningThresholdDays = 14,
                notes = getProcedureGuideForTask("Vignette", "Compliance", specs, langCode)
            )
        )
    }

    private val offroadEnduroSpecs = TechnicalSpecsDto(
        oilCapacityLiters = 1.6,
        oilCapacityNoFilterLiters = 1.4,
        oilViscosityAndSpec = "10W-50 Synthetic JASO MA2",
        coolantCapacityLiters = 1.2,
        coolantType = "Ethylene Glycol 50/50",
        brakeFluidType = "DOT 4",
        brakeFluidVolumeMl = 250,
        forkOilCapacityPerLegMl = 540.0,
        forkOilWeight = "SAE 5W",
        valveClearanceIntakeMm = "0.10-0.15",
        valveClearanceExhaustMm = "0.15-0.20",
        sparkPlugModel = "NGK LMAR9AI-8",
        sparkPlugGapMm = "0.8",
        frontTireSize = "90/90-21",
        rearTireSize = "140/80-18",
        frontTirePressurePsi = 22.0,
        rearTirePressurePsi = 20.0,
        chainSlackMm = "45-55",
        rearAxleNutTorqueNm = 80.0,
        frontAxleTorqueNm = 35.0,
        frontPinchBoltsTorqueNm = 15.0,
        oilDrainPlugTorqueNm = 20.0,
        oilFilterTorqueNm = 12.0,
        frontCaliperBoltsTorqueNm = 25.0,
        rearCaliperBoltsTorqueNm = 25.0,
        brakeBleedNippleTorqueNm = 7.0,
        sparkPlugTorqueNm = 12.0,
        waterPumpDrainBoltTorqueNm = 10.0,
        cylinderDrainBoltTorqueNm = 10.0
    )

    val offroadEnduro = MotorcycleBackupDto(
        motorcycle = MotorcycleDto(
            id = "template_offroad_enduro",
            make = "Adventure / Enduro",
            model = "TET / Offroad Dual-Sport",
            year = 2024,
            engineDisplacementCc = 690,
            baseOdometerKm = 0.0,
            accumulatedTrackedKm = 0.0,
            manualAdjustmentOffsetKm = 0.0,
            isActive = true,
            type = "Enduro / Offroad",
            vehicleProfileType = "MOTO_OFFROAD",
            tankCapacityLiters = 13.5
        ),
        technicalSpecs = offroadEnduroSpecs,
        maintenanceSchedule = buildStandardMaintenanceTasks(offroadEnduroSpecs),
        serviceLogs = emptyList()
    )

    private val carUniversalSpecs = TechnicalSpecsDto(
        oilCapacityLiters = 4.8,
        oilCapacityNoFilterLiters = 4.5,
        oilViscosityAndSpec = "5W-30 ACEA C3 Longlife",
        coolantCapacityLiters = 6.5,
        coolantType = "G12evo / G13 50/50",
        brakeFluidType = "DOT 4 LV",
        brakeFluidVolumeMl = 1000,
        sparkPlugModel = "OEM Laser Iridium",
        sparkPlugGapMm = "0.8",
        frontTireSize = "225/45 R17",
        rearTireSize = "225/45 R17",
        frontTirePressurePsi = 35.0,
        rearTirePressurePsi = 35.0,
        rearAxleNutTorqueNm = 120.0,
        frontAxleTorqueNm = 120.0,
        frontPinchBoltsTorqueNm = 90.0,
        oilDrainPlugTorqueNm = 30.0,
        oilFilterTorqueNm = 20.0,
        frontCaliperBoltsTorqueNm = 35.0,
        rearCaliperBoltsTorqueNm = 35.0,
        brakeBleedNippleTorqueNm = 10.0,
        sparkPlugTorqueNm = 25.0,
        waterPumpDrainBoltTorqueNm = 12.0,
        cylinderDrainBoltTorqueNm = 15.0
    )

    val carUniversal = MotorcycleBackupDto(
        motorcycle = MotorcycleDto(
            id = "template_car_universal",
            make = "Universal",
            model = "Passenger Car / Touring",
            year = 2024,
            engineDisplacementCc = 1998,
            baseOdometerKm = 0.0,
            accumulatedTrackedKm = 0.0,
            manualAdjustmentOffsetKm = 0.0,
            isActive = true,
            type = "Car / Automobile",
            vehicleProfileType = "CAR",
            tankCapacityLiters = 55.0
        ),
        technicalSpecs = carUniversalSpecs,
        maintenanceSchedule = buildStandardCarMaintenanceTasks(carUniversalSpecs),
        serviceLogs = emptyList()
    )

    val allTemplates = listOf(mt09, cb650r, r1250gs, ktm890, z900, universal)
    val offroadTemplates = listOf(offroadEnduro)
    val carTemplates = listOf(carUniversal)
    val allVehicleTemplates = allTemplates + offroadTemplates + carTemplates
}
