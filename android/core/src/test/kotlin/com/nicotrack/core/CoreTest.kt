package com.nicotrack.core

import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.math.ln
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CoreTest {
    private val t0 = 1_773_144_000_000L // 2026-03-10 12:00 UTC
    private val hour = 3_600_000L
    private val profile = Profile(70.0, 2.0)
    private val utc = ZoneOffset.UTC

    private fun at(offsetH: Double) = t0 + (offsetH * hour).toLong()

    private fun entry(type: ProductType, mg: Double, offsetH: Double, durationH: Double? = null) =
        LogEntry(type = type, estimatedMg = mg, durationH = durationH, timestamp = at(offsetH))

    private fun level(logs: List<LogEntry>, offsetH: Double, p: Profile = profile) =
        BloodModel.nicotineLevel(BloodModel.doses(logs), at(offsetH), p)

    private fun assertNear(expected: Double, actual: Double, tolerance: Double, message: String = "") =
        assertTrue(abs(expected - actual) <= tolerance, "$message expected $expected, got $actual")

    // ---- Model ----

    @Test
    fun zeroBeforeDoseAndWithNoDoses() {
        assertEquals(0.0, level(listOf(entry(ProductType.CIGARETTE, 1.2, 0.0)), -1.0))
        assertEquals(0.0, level(emptyList(), 0.0))
        assertEquals(0.0, BloodModel.cotinineLevel(emptyList(), t0, profile))
    }

    @Test
    fun cigarettePeakAndHalfLife() {
        val logs = listOf(entry(ProductType.CIGARETTE, 1.2, 0.0))
        val peak = BloodModel.peak(BloodModel.doses(logs), t0, at(2.0), profile, 1.0)
        val peakMin = (peak.time - t0) / 60000.0
        assertTrue(peakMin > 5 && peakMin < 20, "peak at $peakMin min")
        // Upper bound is dose / Vd = 1.2 mg / 182 L = 6.6 ng/mL.
        assertTrue(peak.level > 5.5 && peak.level < 6.6, "peak ${peak.level}")
        assertNear(0.5, level(logs, 5.0) / level(logs, 3.0), 0.005)
    }

    @Test
    fun pouchPeaksLaterAndMatchesPublishedRange() {
        fun peak(type: ProductType, mg: Double) =
            BloodModel.peak(BloodModel.doses(listOf(entry(type, mg, 0.0))), t0, at(3.0), profile, 1.0)
        val pouchMin = (peak(ProductType.POUCH, 2.0).time - t0) / 60000.0
        val cigMin = (peak(ProductType.CIGARETTE, 2.0).time - t0) / 60000.0
        assertTrue(pouchMin > 30 && pouchMin < 60)
        assertTrue(pouchMin > cigMin + 15)
        // Published pouch peaks: about 3 ng/mL for 1.5 mg, 14.5 ng/mL for 8 mg.
        val low = peak(ProductType.POUCH, Products.estimateAbsorbedMg(ProductType.POUCH, 1.0, 1.5)).level
        val high = peak(ProductType.POUCH, Products.estimateAbsorbedMg(ProductType.POUCH, 1.0, 8.0)).level
        assertTrue(low > 2 && low < 4.5, "1.5 mg: $low")
        assertTrue(high > 11 && high < 18, "8 mg: $high")
    }

    @Test
    fun superpositionWeightAndScale() {
        val a = listOf(entry(ProductType.GUM, 1.2, 0.0))
        val b = listOf(entry(ProductType.VAPE, 1.0, 0.5))
        assertNear(level(a, 1.0) + level(b, 1.0), level(a + b, 1.0), 1e-9)
        assertNear(level(a, 1.0), level(a, 1.0, Profile(140.0, 2.0)) * 2, 1e-9)
        assertNear(level(a, 1.0) * 1.5, level(a, 1.0, Profile(70.0, 2.0, 1.5)), 1e-9)
    }

    @Test
    fun patchReleasesGraduallyAndDecays() {
        val logs = listOf(entry(ProductType.PATCH, 21.0, 0.0, 24.0))
        assertTrue(level(logs, 0.25) < 1.5)
        // Plateau = rate / clearance = (21 mg / 24 h) / (ln2/2 h * 182 L) = 13.9 ng/mL.
        assertNear(13.87, level(logs, 20.0), 0.1)
        assertNear(0.5, level(logs, 26.0) / level(logs, 24.0), 0.005)
        assertTrue(level(logs, 48.0) < 0.01)
        val p16 = listOf(entry(ProductType.PATCH, 15.0, 0.0, 16.0))
        assertTrue(level(p16, 22.0) < level(p16, 15.0) / 4)
    }

    @Test
    fun cotinineSteadyState() {
        // 1 mg absorbed every hour for 10 days.
        val logs = (-240..0).map { entry(ProductType.CIGARETTE, 1.0, it.toDouble()) }
        val cot = BloodModel.cotinineLevel(BloodModel.doses(logs), t0, profile)
        val kcPerH = ln(2.0) / 16
        val expected = BloodModel.COTININE_FRACTION * BloodModel.COTININE_MW_RATIO /
            (kcPerH * BloodModel.COTININE_VD_L_PER_KG * 70) * 1000
        assertNear(expected, cot, expected * 0.03)
        assertTrue(cot > 200 && cot < 320)
    }

    @Test
    fun summary() {
        val doses = BloodModel.doses(listOf(entry(ProductType.CIGARETTE, 1.2, 0.0)))
        val dayStart = at(-12.0)
        assertEquals(Trend.RISING, BloodModel.summarize(doses, t0 + 120_000, dayStart, profile).trend)
        val later = BloodModel.summarize(doses, at(2.0), dayStart, profile)
        assertEquals(Trend.FALLING, later.trend)
        assertTrue(later.peak.level > later.now)
        val clearH = (later.clearAt!! - t0).toDouble() / hour
        assertTrue(clearH > 5 && clearH < 6, "clear at $clearH h")
        assertNull(BloodModel.summarize(emptyList(), t0, dayStart, profile).clearAt)
    }

    @Test
    fun estimates() {
        assertEquals(2.4, Products.estimateAbsorbedMg(ProductType.CIGARETTE, 2.0, null))
        assertEquals(0.8, Products.estimateAbsorbedMg(ProductType.CIGARETTE, 1.0, 0.8))
        // One puff. 0.002 mL-equivalent absorbed: 50 mg/mL → 0.1 mg, 3 mg/mL → 0.006 mg.
        assertEquals(0.1, Products.estimateAbsorbedMg(ProductType.VAPE, 1.0, 50.0))
        assertEquals(0.04, Products.estimateAbsorbedMg(ProductType.VAPE, 1.0, 20.0))
        assertEquals(0.012, Products.estimateAbsorbedMg(ProductType.VAPE, 1.0, 6.0))
        assertEquals(0.006, Products.estimateAbsorbedMg(ProductType.VAPE, 1.0, 3.0))
        assertEquals(1.0, Products.estimateAbsorbedMg(ProductType.VAPE, 10.0, 50.0))
        assertEquals(0.1, Products.estimateAbsorbedMg(ProductType.VAPE, 1.0, null))
        assertEquals("puffs", ProductType.VAPE.unit)
        assertEquals(5.4, Products.estimateAbsorbedMg(ProductType.POUCH, 2.0, 6.0))
        assertEquals(1.35, Products.estimateAbsorbedMg(ProductType.POUCH, 1.0, 3.0))
        assertEquals(3.15, Products.estimateAbsorbedMg(ProductType.POUCH, 1.0, 7.0))
        assertEquals(3.6, Products.estimateAbsorbedMg(ProductType.POUCH, 1.0, 8.0))
        assertEquals(2.4, Products.estimateAbsorbedMg(ProductType.GUM, 1.0, 4.0))
        assertEquals(21.0, Products.estimateAbsorbedMg(ProductType.PATCH, 1.0, 21.0))
        assertEquals(14.0, Products.estimateAbsorbedMg(ProductType.PATCH, 1.0, null))
        assertEquals(3.0, Products.estimateAbsorbedMg(ProductType.OTHER, 3.0, 9.0))
        assertEquals(Products.catalog.size, Products.catalog.map { it.name }.toSet().size)
        assertTrue(Products.catalog.all { it.absorbedMg > 0 })
        assertEquals(ProductType.OTHER, ProductType.fromKey("hookah"))
    }

    // ---- Range, sleep, planning ----

    @Test
    fun timeInRange() {
        val doses = BloodModel.doses(listOf(entry(ProductType.CIGARETTE, 1.2, 0.0)))
        val r = BloodModel.timeInRange(doses, t0, at(8.0), 2.0, 5.0, profile, 1.0)
        assertNear(480.0, r.below + r.inRange + r.above, 0.5)
        assertTrue(r.above > 20 && r.above < 60, "above ${r.above}")
        assertTrue(r.inRange > 120 && r.inRange < 200, "in ${r.inRange}")
        assertTrue(r.below > 240)
    }

    @Test
    fun dropsBelow() {
        val doses = BloodModel.doses(listOf(entry(ProductType.CIGARETTE, 1.2, 0.0)))
        val h = (BloodModel.dropsBelow(doses, 3.0, at(0.5), profile)!! - t0).toDouble() / hour
        assertTrue(h > 2 && h < 2.6, "$h")
        assertEquals(at(-1.0), BloodModel.dropsBelow(doses, 3.0, at(-1.0), profile))
        val patch = BloodModel.doses(listOf(entry(ProductType.PATCH, 21.0, -10.0, 24.0)))
        assertTrue(BloodModel.dropsBelow(patch, 3.0, t0, profile)!! > at(14.0))
    }

    @Test
    fun latestDoseTime() {
        val bed = at(10.0)
        val t = BloodModel.latestDoseTime(emptyList(), ProductType.POUCH, 2.0, t0, bed, 0.5, profile)!!
        val before = (bed - t).toDouble() / hour
        assertTrue(before > 7.5 && before < 9.5, "$before h before bed")
        assertEquals(bed, BloodModel.latestDoseTime(emptyList(), ProductType.POUCH, 2.0, t0, bed, 20.0, profile))
        val heavy = BloodModel.doses(listOf(entry(ProductType.PATCH, 21.0, 0.0, 24.0)))
        assertNull(BloodModel.latestDoseTime(heavy, ProductType.POUCH, 2.0, t0, bed, 5.0, profile))
        assertNull(BloodModel.latestDoseTime(emptyList(), ProductType.POUCH, 2.0, bed - hour, bed, 0.5, profile))
    }

    @Test
    fun dailyPeaks() {
        val day0 = at(-12.0)
        val doses = BloodModel.doses(listOf(entry(ProductType.CIGARETTE, 1.2, 0.0), entry(ProductType.CIGARETTE, 2.4, 24.0)))
        val peaks = BloodModel.dailyPeaks(doses, listOf(day0 - 24 * hour, day0, day0 + 24 * hour), profile)
        assertEquals(0.0, peaks[0])
        assertTrue(peaks[1] > 5.5 && peaks[1] < 6.6)
        assertTrue(peaks[2] > 11 && peaks[2] < 13.3)
    }

    @Test
    fun calibration() {
        val doses = BloodModel.doses((-240..0).map { entry(ProductType.CIGARETTE, 1.0, it.toDouble()) })
        val modelled = BloodModel.cotinineLevel(doses, t0, profile)
        val first = assertIs<CalibrationResult.Factor>(BloodModel.calibration(doses, t0, modelled * 1.5, profile))
        assertEquals(1.5, first.factor)
        // An existing calibration does not compound.
        val again = BloodModel.calibration(doses, t0, modelled * 1.5, Profile(70.0, 2.0, 1.5))
        assertEquals(1.5, assertIs<CalibrationResult.Factor>(again).factor)
        assertIs<CalibrationResult.Failure>(BloodModel.calibration(doses, t0, modelled * 10, profile))
        assertIs<CalibrationResult.Failure>(BloodModel.calibration(emptyList(), t0, 200.0, profile))
        assertIs<CalibrationResult.Failure>(BloodModel.calibration(doses, t0, 0.0, profile))
    }

    @Test
    fun dosingPattern() {
        // t0 is 12:00 UTC.
        val logs = listOf(
            entry(ProductType.CIGARETTE, 1.0, 0.0), entry(ProductType.CIGARETTE, 1.0, 2.0),
            entry(ProductType.CIGARETTE, 1.0, 4.0), entry(ProductType.CIGARETTE, 2.0, 24.0),
        )
        val p = BloodModel.dosingPattern(logs, profile, utc)
        assertEquals(4, p.count)
        assertEquals(3.0, p.byHour[12])
        assertEquals(1.0, p.byHour[14])
        assertEquals(1.0, p.byHour[16])
        assertEquals(120.0, p.medianGapMin) // the 20 h overnight gap is ignored
        assertTrue(p.avgLevelAtDose!! > 0.5 && p.avgLevelAtDose!! < 4)
        assertNull(BloodModel.dosingPattern(emptyList(), profile, utc).medianGapMin)
    }

    @Test
    fun nextBedtime() {
        assertNull(Settings().nextBedtime(t0, utc))
        assertEquals(at(11.5), Settings(bedtime = "23:30").nextBedtime(t0, utc))
        assertEquals(at(13.0), Settings(bedtime = "01:00").nextBedtime(t0, utc))
        assertEquals(at(24.0), Settings(bedtime = "12:00").nextBedtime(t0, utc))
        assertNull(Settings(bedtime = "nope").nextBedtime(t0, utc))
    }

    @Test
    fun sleepForecast() {
        assertNull(AppData().sleepForecast(t0, utc))
        var data = AppData(settings = Settings(bedtime = "22:00", sleepLimit = 1.0))
            .loggingDose(ProductType.POUCH, time = at(-1.0))
        val f = data.sleepForecast(t0, utc)!!
        assertEquals(at(10.0), f.bedtime)
        assertTrue(f.underLimit)
        assertEquals("Pouch", f.doseName)
        // The earlier pouch leaves ~0.25 ng/mL at bedtime, so another must add under 0.75.
        val before = (f.bedtime - f.latestDose!!).toDouble() / hour
        assertTrue(before > 7 && before < 9, "$before h before bed")
        // With a tighter limit there is no time left for another dose.
        data = data.copy(settings = data.settings.copy(sleepLimit = 0.5))
        assertNull(data.sleepForecast(t0, utc)!!.latestDose)
        data = data.copy(settings = data.settings.copy(sleepLimit = 0.01))
        assertFalse(data.sleepForecast(t0, utc)!!.underLimit)
    }

    // ---- Data ----

    @Test
    fun loggingHelpers() {
        assertEquals(AppData(), AppData().repeatingLast(t0))
        val preset = Preset(name = "Zyn 6 mg", type = ProductType.POUCH, strength = 6.0, mg = 2.7, price = 0.5)
        var data = AppData().loggingDose(ProductType.CIGARETTE, preset, 2.0, t0)
        val first = data.logs.single()
        assertEquals(ProductType.POUCH, first.type)
        assertEquals("Zyn 6 mg", first.label)
        assertEquals(5.4, first.estimatedMg)
        assertEquals(1.0, first.cost)
        data = data.loggingDose(ProductType.PATCH, time = t0 + 60_000)
        val patch = data.lastEntry!!
        assertEquals(24.0, patch.durationH)
        assertEquals(14.0, patch.estimatedMg)
        data = data.repeatingLast(t0 + 120_000)
        assertEquals(ProductType.PATCH, data.lastEntry!!.type)
        assertNotEquals(patch.id, data.lastEntry!!.id)
        assertEquals(3, data.logs.size)
        data = data.deleting(first.id)
        assertEquals(2, data.logs.size)
        assertEquals(listOf(first.id), data.deletedIds)
        data = data.loggingDose(
            ProductType.VAPE, quantity = 1.0, time = t0 + 180_000,
            label = "Vape 50 mg/mL (salt)", strength = 50.0,
        )
        val puff = data.lastEntry!!
        assertEquals(ProductType.VAPE, puff.type)
        assertEquals("Vape 50 mg/mL (salt)", puff.label)
        assertEquals(50.0, puff.strength!!)
        assertEquals(0.1, puff.estimatedMg)
        data = data.loggingDose(ProductType.VAPE, quantity = 1.0, time = t0 + 240_000, strength = 3.0)
        assertEquals(0.006, data.lastEntry!!.estimatedMg)
        data = data.loggingDose(ProductType.POUCH, quantity = 1.0, time = t0 + 300_000, strength = 3.0)
        assertEquals(1.35, data.lastEntry!!.estimatedMg)
        assertEquals(5, data.logsOnDay(t0, utc).size)
        assertEquals(0, data.logsOnDay(t0 + 24 * hour, utc).size)
    }

    @Test
    fun storageRoundTrip() {
        val data = AppData(
            settings = Settings(
                zoneMin = 8.0, bedtime = "23:00",
                presets = listOf(Preset(name = "Zyn 6 mg", type = ProductType.POUCH, strength = 6.0, mg = 2.7, price = 0.5)),
            ),
            settingsModified = t0,
        ).loggingDose(ProductType.POUCH, time = t0).loggingDose(ProductType.PATCH, time = t0 + 60_000)
        val dir = File(System.getProperty("java.io.tmpdir"), "nicotrack-test-${System.nanoTime()}")
        val file = File(dir, "data.json")
        Persistence.save(data, file)
        assertEquals(data, Persistence.load(file))
        assertEquals(data, Persistence.decode(Persistence.encode(data, prettyPrint = true)))
        assertEquals(AppData(), Persistence.load(File(dir, "missing.json")))
        file.writeText("garbage")
        assertEquals(AppData(), Persistence.load(file))
        dir.deleteRecursively()
    }

    @Test
    fun readsWebBackup() {
        val json = """
        {"app":"nicotrack","version":1,"exportedAt":"2026-03-10T12:00:00.000Z",
         "settings":{"dailyGoal":null,"trackStreak":true,"weightKg":79.83,"weightUnit":"lb","halfLifeH":null,
           "showCotinine":true,"zoneMin":5,"zoneMax":15,"bedtime":"23:00","sleepLimit":4,
           "presets":[{"id":"p1","name":"Zyn 6","type":"pouch","strength":6,"mg":2.7,"price":0.5},{"bad":true}],
           "chartHours":48,"scale":1.2,"alerts":false},
         "logs":[
           {"id":"a1","type":"pouch","label":"Zyn 6","quantity":1,"strength":6,"estimatedMg":2.7,"durationH":null,
            "cost":0.5,"craving":7,"mood":"calm","notes":"after lunch","timestamp":"2026-03-10T11:30:00.000Z"},
           {"id":"a2","type":"hookah","quantity":2,"estimatedMg":3,"timestamp":"2026-03-10T09:00:00Z"},
           {"id":"a3","type":"gum","estimatedMg":1.2,"timestamp":"not a date"}
         ]}
        """
        val data = Persistence.decode(json)
        assertEquals(listOf("a2", "a1"), data.logs.map { it.id })
        assertEquals(ProductType.OTHER, data.logs[0].type)
        assertEquals("Zyn 6", data.logs[1].label)
        assertEquals(7, data.logs[1].craving)
        assertEquals(at(-0.5), data.logs[1].timestamp)
        assertEquals("lb", data.settings.weightUnit)
        assertEquals(15.0, data.settings.zoneMax)
        assertEquals(48, data.settings.chartHours)
        assertEquals(1.2, data.settings.scale)
        assertEquals(listOf("Zyn 6"), data.settings.presets.map { it.name })
        assertFailsWith<BackupFormatException> { Persistence.decode("""{"hello":1}""") }
        assertFailsWith<BackupFormatException> { Persistence.decode("not json") }

        // What we write uses the keys and date format the web app reads.
        val out = Persistence.encode(data)
        assertTrue(out.contains(""""app":"nicotrack""""))
        assertTrue(out.contains(""""timestamp":"2026-03-10T11:30:00.000Z""""))
        assertTrue(out.contains(""""type":"pouch""""))
    }

    @Test
    fun merge() {
        var phone = AppData(settings = Settings(zoneMin = 5.0), settingsModified = t0)
        phone = phone.loggingDose(ProductType.CIGARETTE, time = t0 - 40 * 24 * hour)
        val old = phone.lastEntry!!
        phone = phone.loggingDose(ProductType.POUCH, time = t0)
        val shared = phone.lastEntry!!
        phone = phone.loggingDose(ProductType.GUM, time = t0 + 60_000)
        val doomed = phone.lastEntry!!

        // A second copy starts from recent entries, then logs, edits and deletes.
        var other = phone.copy(logs = phone.recentLogs(14.0, at(1.0)))
        assertEquals(2, other.logs.size)
        other = other.loggingDose(ProductType.VAPE, time = at(2.0))
        val fresh = other.lastEntry!!
        other = other.deleting(doomed.id).updating(shared.copy(estimatedMg = 9.0), at(3.0))
        // Same timestamp as the first copy's settings: the tie-break keeps 5.
        other = other.copy(settings = other.settings.copy(zoneMin = 1.0))

        val merged = Sync.merge(phone, other)
        assertEquals(setOf(old.id, shared.id, fresh.id), merged.logs.map { it.id }.toSet())
        assertEquals(9.0, merged.logs.first { it.id == shared.id }.estimatedMg)
        assertEquals(listOf(doomed.id), merged.deletedIds)
        assertEquals(5.0, merged.settings.zoneMin)

        // Stable when repeated, and both directions agree on settings.
        assertEquals(merged, Sync.merge(merged, other))
        assertEquals(Sync.merge(phone, other).settings, Sync.merge(other, phone).settings)

        // Newer settings win.
        assertEquals(1.0, Sync.merge(phone, other.copy(settingsModified = at(1.0))).settings.zoneMin)
        assertNotNull(merged.lastEntry)
    }

    @Test
    fun csvRoundTripOldFormatAndMerge() {
        val pouchTime = Instant.parse("2026-03-10T12:00:00.000Z").toEpochMilli()
        val patchTime = Instant.parse("2026-03-10T08:00:00.000Z").toEpochMilli()
        val pouch = LogEntry(
            id = "abc1", type = ProductType.POUCH, label = "Zyn, \"Cool Mint\" 6", quantity = 2.0,
            strength = 6.0, estimatedMg = 5.4, durationH = null, cost = 0.5, craving = 7,
            mood = "stressed", notes = "after \"lunch\", felt\nok", timestamp = pouchTime,
        )
        val patch = LogEntry(
            id = "abc2", type = ProductType.PATCH, label = "", quantity = 1.0, strength = 21.0,
            estimatedMg = 21.0, durationH = 16.0, cost = null, craving = null, mood = "", notes = "",
            timestamp = patchTime,
        )
        val back = CSV.importLogs(CSV.export(listOf(pouch, patch)))
        assertTrue(back.recognized)
        assertEquals(listOf(pouch, patch), back.entries)

        val old = """
        timestamp,type,quantity,strength_mg,estimated_mg,craving,mood,notes
        2026-03-10T12:00:00.000Z,cigarette,1,,1.2,5,calm,"hi, there"
        not-a-date,cigarette,1,,1.2,5,,""
        2026-03-11T12:00:00.000Z,<script>,2,,,99,,""
        """.trimIndent()
        val rows = CSV.importLogs(old)
        assertTrue(rows.recognized)
        assertEquals(2, rows.entries.size)
        assertEquals("hi, there", rows.entries[0].notes)
        assertEquals(ProductType.OTHER, rows.entries[1].type)
        assertEquals(2.0, rows.entries[1].estimatedMg)
        assertEquals(10, rows.entries[1].craving)
        assertTrue(rows.entries[1].id.matches(Regex("^[a-z0-9]+$")))
        assertFalse(CSV.importLogs("nonsense").recognized)
        val padded = CSV.importLogs("\n,,,\n" + old)
        assertTrue(padded.recognized)
        assertEquals(2, padded.entries.size)
        val halves = CSV.importLogs(
            "timestamp,type,craving\n2026-03-12T12:00:00.000Z,pouch,2.5\n2026-03-12T13:00:00.000Z,pouch,4.5\n",
        )
        assertEquals(listOf(3, 5), halves.entries.map { it.craving })

        val data = AppData(
            settings = Settings(zoneMin = 5.0),
            logs = listOf(LogEntry(id = "a", type = ProductType.GUM, quantity = 1.0, estimatedMg = 1.2, timestamp = pouchTime)),
            deletedIds = listOf("gone", "b", "c"),
        )
        val (merged, added) = CSV.merge(data, listOf(
            LogEntry(id = "a", type = ProductType.GUM, quantity = 1.0, estimatedMg = 1.2, timestamp = patchTime),
            LogEntry(id = "b", type = ProductType.GUM, quantity = 1.0, estimatedMg = 1.2, timestamp = pouchTime),
            LogEntry(id = "c", type = ProductType.GUM, quantity = 1.0, estimatedMg = 1.2, timestamp = patchTime),
        ))
        assertEquals(1, added)
        assertEquals(listOf("a", "c"), merged.logs.map { it.id })
        assertEquals(5.0, merged.settings.zoneMin)
        assertEquals(listOf("gone", "b"), merged.deletedIds)
    }

    @Test
    fun `glance says where the level stands and what happens next`() {
        val now = 1_760_000_000_000L
        fun logged(settings: Settings) = AppData(settings = settings)
            .loggingDose(ProductType.POUCH, time = now - 2 * 3_600_000L)

        val empty = LevelGlance.from(AppData(), now)
        assertEquals(0.0, empty.level)
        assertEquals(Trend.STEADY, empty.trend)
        assertNull(empty.status)
        assertNull(empty.dropsAt)
        assertNull(empty.lastDose)

        // With no range, the next thing to happen is the level falling under 1.
        val plain = LevelGlance.from(logged(Settings()), now)
        assertTrue(plain.level > 1)
        assertEquals(Trend.FALLING, plain.trend)
        assertNull(plain.status)
        assertEquals(1.0, plain.dropTarget)
        assertTrue(plain.dropsAt!! > now)

        // Under the ceiling and over the floor: the floor comes first.
        val floor = plain.level / 2
        val inside = LevelGlance.from(logged(Settings(zoneMin = floor, zoneMax = plain.level * 2)), now)
        assertEquals(RangeStatus.INSIDE, inside.status)
        assertEquals(floor, inside.dropTarget)
        val after = LevelGlance.from(logged(Settings(zoneMin = floor, zoneMax = plain.level * 2)), inside.dropsAt!! + 60_000)
        assertEquals(RangeStatus.BELOW, after.status)

        assertEquals(RangeStatus.ABOVE, LevelGlance.from(logged(Settings(zoneMax = plain.level / 2)), now).status)
        assertEquals(RangeStatus.BELOW, LevelGlance.from(logged(Settings(zoneMin = plain.level * 2)), now).status)

        val ahead = LevelGlance.ahead(logged(Settings()), now, count = 4, stepMs = 600_000)
        assertEquals(listOf(0L, 600_000L, 1_200_000L, 1_800_000L), ahead.map { it.time - now })
        assertTrue(ahead.zipWithNext().all { (a, b) -> b.level < a.level })
    }
}
