import XCTest
@testable import NicoCore

final class NicoCoreTests: XCTestCase {
    let t0 = Date(timeIntervalSince1970: 1_773_144_000) // 2026-03-10 12:00 UTC
    let profile = Profile(weightKg: 70, halfLifeH: 2)
    let hour = 3600.0

    func entry(_ type: ProductType, _ mg: Double, _ offsetH: Double, durationH: Double? = nil, id: String? = nil) -> LogEntry {
        LogEntry(id: id ?? newEntryID(), type: type, estimatedMg: mg, durationH: durationH,
                 timestamp: t0.addingTimeInterval(offsetH * hour))
    }

    func level(_ logs: [LogEntry], _ offsetH: Double, _ p: Profile? = nil) -> Double {
        BloodModel.nicotineLevel(BloodModel.doses(from: logs), at: t0.addingTimeInterval(offsetH * hour), profile: p ?? profile)
    }

    // MARK: Model

    func testZeroBeforeDoseAndWithNoDoses() {
        XCTAssertEqual(level([entry(.cigarette, 1.2, 0)], -1), 0)
        XCTAssertEqual(level([], 0), 0)
        XCTAssertEqual(BloodModel.cotinineLevel([], at: t0, profile: profile), 0)
    }

    func testCigarettePeakAndHalfLife() {
        let doses = BloodModel.doses(from: [entry(.cigarette, 1.2, 0)])
        let peak = BloodModel.peak(doses, from: t0, to: t0.addingTimeInterval(2 * hour), profile: profile, stepMin: 1)
        let peakMin = peak.time.timeIntervalSince(t0) / 60
        XCTAssertTrue(peakMin > 5 && peakMin < 20, "peak at \(peakMin) min")
        // Upper bound is dose / Vd = 1.2 mg / 182 L = 6.6 ng/mL.
        XCTAssertTrue(peak.level > 5.5 && peak.level < 6.6, "peak \(peak.level)")
        let ratio = level([entry(.cigarette, 1.2, 0)], 5) / level([entry(.cigarette, 1.2, 0)], 3)
        XCTAssertEqual(ratio, 0.5, accuracy: 0.005)
    }

    func testPouchPeaksLaterAndMatchesPublishedRange() {
        func peak(_ type: ProductType, _ mg: Double) -> LevelPoint {
            BloodModel.peak(BloodModel.doses(from: [entry(type, mg, 0)]), from: t0, to: t0.addingTimeInterval(3 * hour),
                            profile: profile, stepMin: 1)
        }
        let pouchMin = peak(.pouch, 2).time.timeIntervalSince(t0) / 60
        let cigMin = peak(.cigarette, 2).time.timeIntervalSince(t0) / 60
        XCTAssertTrue(pouchMin > 30 && pouchMin < 60)
        XCTAssertTrue(pouchMin > cigMin + 15)
        // Published pouch peaks: about 3 ng/mL for 1.5 mg, 14.5 ng/mL for 8 mg.
        let low = peak(.pouch, Products.estimateAbsorbedMg(type: .pouch, quantity: 1, strength: 1.5)).level
        let high = peak(.pouch, Products.estimateAbsorbedMg(type: .pouch, quantity: 1, strength: 8)).level
        XCTAssertTrue(low > 2 && low < 4.5, "1.5 mg: \(low)")
        XCTAssertTrue(high > 11 && high < 18, "8 mg: \(high)")
    }

    func testSuperpositionWeightAndScale() {
        let a = [entry(.gum, 1.2, 0)], b = [entry(.vape, 1, 0.5)]
        XCTAssertEqual(level(a + b, 1), level(a, 1) + level(b, 1), accuracy: 1e-9)
        XCTAssertEqual(level(a, 1, Profile(weightKg: 140, halfLifeH: 2)) * 2, level(a, 1), accuracy: 1e-9)
        XCTAssertEqual(level(a, 1, Profile(weightKg: 70, halfLifeH: 2, scale: 1.5)), level(a, 1) * 1.5, accuracy: 1e-9)
    }

    func testPatchReleasesGraduallyAndDecays() {
        let logs = [entry(.patch, 21, 0, durationH: 24)]
        XCTAssertLessThan(level(logs, 0.25), 1.5)
        // Plateau = rate / clearance = (21 mg / 24 h) / (ln2/2 h * 182 L) = 13.9 ng/mL.
        XCTAssertEqual(level(logs, 20), 13.87, accuracy: 0.1)
        XCTAssertEqual(level(logs, 26) / level(logs, 24), 0.5, accuracy: 0.005)
        XCTAssertLessThan(level(logs, 48), 0.01)
        let p16 = [entry(.patch, 15, 0, durationH: 16)]
        XCTAssertLessThan(level(p16, 22), level(p16, 15) / 4)
    }

    func testCotinineSteadyState() {
        // 1 mg absorbed every hour for 10 days.
        let logs = (-240...0).map { entry(.cigarette, 1, Double($0)) }
        let cot = BloodModel.cotinineLevel(BloodModel.doses(from: logs), at: t0, profile: profile)
        let kcPerH = log(2.0) / 16
        let expected = BloodModel.cotinineFraction * BloodModel.cotinineMWRatio / (kcPerH * BloodModel.cotinineVdLPerKg * 70) * 1000
        XCTAssertEqual(cot, expected, accuracy: expected * 0.03)
        XCTAssertTrue(cot > 200 && cot < 320)
    }

    func testSummary() {
        let doses = BloodModel.doses(from: [entry(.cigarette, 1.2, 0)])
        let dayStart = t0.addingTimeInterval(-12 * hour)
        XCTAssertEqual(BloodModel.summarize(doses, now: t0.addingTimeInterval(120), dayStart: dayStart, profile: profile).trend, .rising)
        let later = BloodModel.summarize(doses, now: t0.addingTimeInterval(2 * hour), dayStart: dayStart, profile: profile)
        XCTAssertEqual(later.trend, .falling)
        XCTAssertGreaterThan(later.peak.level, later.now)
        let clearH = later.clearAt!.timeIntervalSince(t0) / hour
        XCTAssertTrue(clearH > 5 && clearH < 6, "clear at \(clearH) h")
        XCTAssertNil(BloodModel.summarize([], now: t0, dayStart: dayStart, profile: profile).clearAt)
    }

    func testEstimates() {
        XCTAssertEqual(Products.estimateAbsorbedMg(type: .cigarette, quantity: 2, strength: nil), 2.4)
        XCTAssertEqual(Products.estimateAbsorbedMg(type: .cigarette, quantity: 1, strength: 0.8), 0.8)
        // One puff. 0.002 mL-equivalent absorbed: 50 mg/mL → 0.1 mg, 3 mg/mL → 0.006 mg.
        XCTAssertEqual(Products.estimateAbsorbedMg(type: .vape, quantity: 1, strength: 50), 0.1)
        XCTAssertEqual(Products.estimateAbsorbedMg(type: .vape, quantity: 1, strength: 20), 0.04)
        XCTAssertEqual(Products.estimateAbsorbedMg(type: .vape, quantity: 1, strength: 6), 0.012)
        XCTAssertEqual(Products.estimateAbsorbedMg(type: .vape, quantity: 1, strength: 3), 0.006)
        XCTAssertEqual(Products.estimateAbsorbedMg(type: .vape, quantity: 10, strength: 50), 1)
        XCTAssertEqual(Products.estimateAbsorbedMg(type: .vape, quantity: 1, strength: nil), 0.1)
        XCTAssertEqual(ProductType.vape.info.unit, "puffs")
        XCTAssertEqual(Products.estimateAbsorbedMg(type: .pouch, quantity: 2, strength: 6), 5.4)
        XCTAssertEqual(Products.estimateAbsorbedMg(type: .pouch, quantity: 1, strength: 3), 1.35)
        XCTAssertEqual(Products.estimateAbsorbedMg(type: .pouch, quantity: 1, strength: 7), 3.15)
        XCTAssertEqual(Products.estimateAbsorbedMg(type: .pouch, quantity: 1, strength: 8), 3.6)
        XCTAssertEqual(Products.estimateAbsorbedMg(type: .gum, quantity: 1, strength: 4), 2.4)
        XCTAssertEqual(Products.estimateAbsorbedMg(type: .patch, quantity: 1, strength: 21), 21)
        XCTAssertEqual(Products.estimateAbsorbedMg(type: .patch, quantity: 1, strength: nil), 14)
        XCTAssertEqual(Products.estimateAbsorbedMg(type: .other, quantity: 3, strength: 9), 3)
        XCTAssertEqual(Set(Products.catalog.map { $0.name }).count, Products.catalog.count)
        XCTAssertTrue(Products.catalog.allSatisfy { $0.absorbedMg > 0 })
    }

    // MARK: Range, sleep, planning

    func testTimeInRange() {
        let doses = BloodModel.doses(from: [entry(.cigarette, 1.2, 0)])
        let r = BloodModel.timeInRange(doses, from: t0, to: t0.addingTimeInterval(8 * hour), floor: 2, ceiling: 5,
                                       profile: profile, stepMin: 1)
        XCTAssertEqual(r.below + r.inRange + r.above, 480, accuracy: 0.5)
        XCTAssertTrue(r.above > 20 && r.above < 60, "above \(r.above)")
        XCTAssertTrue(r.inRange > 120 && r.inRange < 200, "in \(r.inRange)")
        XCTAssertGreaterThan(r.below, 240)
    }

    func testDropsBelow() {
        let doses = BloodModel.doses(from: [entry(.cigarette, 1.2, 0)])
        let t = BloodModel.dropsBelow(doses, floor: 3, from: t0.addingTimeInterval(0.5 * hour), profile: profile)!
        let h = t.timeIntervalSince(t0) / hour
        XCTAssertTrue(h > 2 && h < 2.6, "\(h)")
        let early = t0.addingTimeInterval(-hour)
        XCTAssertEqual(BloodModel.dropsBelow(doses, floor: 3, from: early, profile: profile), early)
        let patch = BloodModel.doses(from: [entry(.patch, 21, -10, durationH: 24)])
        XCTAssertGreaterThan(BloodModel.dropsBelow(patch, floor: 3, from: t0, profile: profile)!, t0.addingTimeInterval(14 * hour))
    }

    func testLatestDoseTime() {
        let bed = t0.addingTimeInterval(10 * hour)
        let t = BloodModel.latestDoseTime([], type: .pouch, mg: 2, now: t0, bedtime: bed, limit: 0.5, profile: profile)!
        let before = bed.timeIntervalSince(t) / hour
        XCTAssertTrue(before > 7.5 && before < 9.5, "\(before) h before bed")
        XCTAssertEqual(BloodModel.latestDoseTime([], type: .pouch, mg: 2, now: t0, bedtime: bed, limit: 20, profile: profile), bed)
        let heavy = BloodModel.doses(from: [entry(.patch, 21, 0, durationH: 24)])
        XCTAssertNil(BloodModel.latestDoseTime(heavy, type: .pouch, mg: 2, now: t0, bedtime: bed, limit: 5, profile: profile))
        XCTAssertNil(BloodModel.latestDoseTime([], type: .pouch, mg: 2, now: bed.addingTimeInterval(-hour), bedtime: bed,
                                               limit: 0.5, profile: profile))
    }

    func testDailyPeaks() {
        let day0 = t0.addingTimeInterval(-12 * hour)
        let doses = BloodModel.doses(from: [entry(.cigarette, 1.2, 0), entry(.cigarette, 2.4, 24)])
        let peaks = BloodModel.dailyPeaks(doses, dayStarts: [day0.addingTimeInterval(-24 * hour), day0, day0.addingTimeInterval(24 * hour)],
                                          profile: profile)
        XCTAssertEqual(peaks[0], 0)
        XCTAssertTrue(peaks[1] > 5.5 && peaks[1] < 6.6)
        XCTAssertTrue(peaks[2] > 11 && peaks[2] < 13.3)
    }

    func testCalibration() {
        let doses = BloodModel.doses(from: (-240...0).map { entry(.cigarette, 1, Double($0)) })
        let modelled = BloodModel.cotinineLevel(doses, at: t0, profile: profile)
        guard case .factor(let factor, _) = BloodModel.calibration(doses, testTime: t0, measuredNgMl: modelled * 1.5, profile: profile) else {
            return XCTFail("expected a factor")
        }
        XCTAssertEqual(factor, 1.5)
        // An existing calibration does not compound.
        let scaled = Profile(weightKg: 70, halfLifeH: 2, scale: 1.5)
        guard case .factor(let again, _) = BloodModel.calibration(doses, testTime: t0, measuredNgMl: modelled * 1.5, profile: scaled) else {
            return XCTFail("expected a factor")
        }
        XCTAssertEqual(again, 1.5)
        func isFailure(_ r: CalibrationResult) -> Bool { if case .failure = r { return true } else { return false } }
        XCTAssertTrue(isFailure(BloodModel.calibration(doses, testTime: t0, measuredNgMl: modelled * 10, profile: profile)))
        XCTAssertTrue(isFailure(BloodModel.calibration([], testTime: t0, measuredNgMl: 200, profile: profile)))
        XCTAssertTrue(isFailure(BloodModel.calibration(doses, testTime: t0, measuredNgMl: 0, profile: profile)))
    }

    func testDosingPattern() {
        var utc = Calendar(identifier: .gregorian)
        utc.timeZone = TimeZone(identifier: "UTC")!
        // t0 is 12:00 UTC.
        let logs = [entry(.cigarette, 1, 0), entry(.cigarette, 1, 2), entry(.cigarette, 1, 4), entry(.cigarette, 2, 24)]
        let p = BloodModel.dosingPattern(logs, profile: profile, calendar: utc)
        XCTAssertEqual(p.count, 4)
        XCTAssertEqual(p.byHour[12], 3)
        XCTAssertEqual(p.byHour[14], 1)
        XCTAssertEqual(p.byHour[16], 1)
        XCTAssertEqual(p.medianGapMin, 120) // the 20 h overnight gap is ignored
        XCTAssertTrue(p.avgLevelAtDose! > 0.5 && p.avgLevelAtDose! < 4)
        XCTAssertNil(BloodModel.dosingPattern([], profile: profile).medianGapMin)
    }

    func testNextBedtime() {
        var utc = Calendar(identifier: .gregorian)
        utc.timeZone = TimeZone(identifier: "UTC")!
        var s = Settings()
        XCTAssertNil(s.nextBedtime(after: t0, calendar: utc))
        s.bedtime = "23:30"
        XCTAssertEqual(s.nextBedtime(after: t0, calendar: utc), t0.addingTimeInterval(11.5 * hour))
        s.bedtime = "01:00"
        XCTAssertEqual(s.nextBedtime(after: t0, calendar: utc), t0.addingTimeInterval(13 * hour))
        s.bedtime = "nope"
        XCTAssertNil(s.nextBedtime(after: t0, calendar: utc))
    }

    func testSleepForecast() {
        var utc = Calendar(identifier: .gregorian)
        utc.timeZone = TimeZone(identifier: "UTC")!
        var data = AppData()
        XCTAssertNil(data.sleepForecast(now: t0, calendar: utc))
        data.settings.bedtime = "22:00"
        data.settings.sleepLimit = 1
        data.logDose(type: .pouch, at: t0.addingTimeInterval(-hour))
        let f = data.sleepForecast(now: t0, calendar: utc)!
        XCTAssertEqual(f.bedtime, t0.addingTimeInterval(10 * hour))
        XCTAssertTrue(f.underLimit)
        XCTAssertEqual(f.doseName, "Pouch")
        // The earlier pouch leaves ~0.25 ng/mL at bedtime, so another must add under 0.75.
        guard let latest = f.latestDose else { return XCTFail("expected a latest dose time") }
        let before = f.bedtime.timeIntervalSince(latest) / hour
        XCTAssertTrue(before > 7 && before < 9, "\(before) h before bed")
        // With a tighter limit there is no time left for another dose.
        data.settings.sleepLimit = 0.5
        XCTAssertNil(data.sleepForecast(now: t0, calendar: utc)!.latestDose)
        data.settings.sleepLimit = 0.01
        XCTAssertFalse(data.sleepForecast(now: t0, calendar: utc)!.underLimit)
    }

    // MARK: Data

    func testLoggingHelpers() {
        var data = AppData()
        XCTAssertNil(data.repeatLast(at: t0))
        let preset = Preset(name: "Zyn 6 mg", type: .pouch, strength: 6, mg: 2.7, price: 0.5)
        let first = data.logDose(type: .cigarette, preset: preset, quantity: 2, at: t0)
        XCTAssertEqual(first.type, .pouch)
        XCTAssertEqual(first.label, "Zyn 6 mg")
        XCTAssertEqual(first.estimatedMg, 5.4)
        XCTAssertEqual(first.cost, 1)
        let patch = data.logDose(type: .patch, at: t0.addingTimeInterval(60))
        XCTAssertEqual(patch.durationH, 24)
        XCTAssertEqual(patch.estimatedMg, 14)
        let again = data.repeatLast(at: t0.addingTimeInterval(120))!
        XCTAssertEqual(again.type, .patch)
        XCTAssertNotEqual(again.id, patch.id)
        XCTAssertEqual(data.logs.count, 3)
        data.delete(id: first.id)
        XCTAssertEqual(data.logs.count, 2)
        XCTAssertEqual(data.deletedIDs, [first.id])
        let puff = data.logDose(type: .vape, quantity: 1, label: "Vape 50 mg/mL (salt)", strength: 50,
                                at: t0.addingTimeInterval(180))
        XCTAssertEqual(puff.type, .vape)
        XCTAssertEqual(puff.label, "Vape 50 mg/mL (salt)")
        XCTAssertEqual(puff.strength, 50)
        XCTAssertEqual(puff.estimatedMg, 0.1)
        let weak = data.logDose(type: .vape, quantity: 1, label: "Vape 3 mg/mL (freebase)", strength: 3,
                                at: t0.addingTimeInterval(240))
        XCTAssertEqual(weak.estimatedMg, 0.006)
        let pouch3 = data.logDose(type: .pouch, quantity: 1, label: "Zyn 3 mg", strength: 3,
                                  at: t0.addingTimeInterval(300))
        XCTAssertEqual(pouch3.estimatedMg, 1.35)
    }

    func testStorageRoundTrip() throws {
        var data = AppData()
        data.settings.zoneMin = 8
        data.settings.bedtime = "23:00"
        data.settings.presets = [Preset(name: "Zyn 6 mg", type: .pouch, strength: 6, mg: 2.7, price: 0.5)]
        data.settingsModified = t0
        data.logDose(type: .pouch, at: t0)
        data.logDose(type: .patch, at: t0.addingTimeInterval(60))
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("nicocore-\(UUID().uuidString)/data.json")
        try Persistence.save(data, to: url)
        XCTAssertEqual(Persistence.load(from: url), data)
        XCTAssertEqual(Persistence.load(from: url.appendingPathExtension("missing")), AppData())
    }

    func testReadsWebBackup() throws {
        let json = """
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
        let data = try Persistence.decode(Data(json.utf8))
        XCTAssertEqual(data.logs.count, 2)
        XCTAssertEqual(data.logs[0].id, "a2")
        XCTAssertEqual(data.logs[0].type, .other)
        XCTAssertEqual(data.logs[1].label, "Zyn 6")
        XCTAssertEqual(data.logs[1].craving, 7)
        XCTAssertEqual(data.logs[1].timestamp, t0.addingTimeInterval(-0.5 * hour))
        XCTAssertEqual(data.settings.weightUnit, "lb")
        XCTAssertEqual(data.settings.zoneMax, 15)
        XCTAssertEqual(data.settings.chartHours, 48)
        XCTAssertEqual(data.settings.scale, 1.2)
        XCTAssertEqual(data.settings.presets.map { $0.name }, ["Zyn 6"])
        XCTAssertThrowsError(try Persistence.decode(Data("{\"hello\":1}".utf8)))

        // What we write is readable by the web app: required keys are present.
        let object = try JSONSerialization.jsonObject(with: Persistence.encode(data)) as! [String: Any]
        XCTAssertEqual(object["app"] as? String, "nicotrack")
        let firstLog = (object["logs"] as! [[String: Any]])[1]
        XCTAssertEqual(firstLog["timestamp"] as? String, "2026-03-10T11:30:00.000Z")
        XCTAssertEqual(firstLog["type"] as? String, "pouch")
    }

    func testMerge() {
        var phone = AppData()
        phone.settings.zoneMin = 5
        phone.settingsModified = t0
        let old = phone.logDose(type: .cigarette, at: t0.addingTimeInterval(-40 * 24 * hour))
        let shared = phone.logDose(type: .pouch, at: t0)
        let doomed = phone.logDose(type: .gum, at: t0.addingTimeInterval(60))

        // The watch starts from a recent slice, then logs, edits and deletes.
        var watch = phone.slice(days: 14, now: t0.addingTimeInterval(hour))
        XCTAssertEqual(watch.logs.count, 2)
        let fresh = watch.logDose(type: .vape, at: t0.addingTimeInterval(2 * hour))
        watch.delete(id: doomed.id)
        var edited = shared
        edited.estimatedMg = 9
        watch.update(edited, now: t0.addingTimeInterval(3 * hour))
        watch.settings.zoneMin = 1 // same timestamp as the phone's settings: the tie-break keeps 5

        let merged = Sync.merge(phone, watch)
        XCTAssertEqual(Set(merged.logs.map { $0.id }), [old.id, shared.id, fresh.id])
        XCTAssertEqual(merged.logs.first { $0.id == shared.id }?.estimatedMg, 9)
        XCTAssertEqual(merged.deletedIDs, [doomed.id])
        XCTAssertEqual(merged.settings.zoneMin, 5)

        // Merging is symmetric for the recent slice and stable when repeated.
        XCTAssertEqual(Sync.merge(merged, watch), merged)
        XCTAssertEqual(Sync.merge(watch, phone).slice(days: 14, now: t0.addingTimeInterval(hour)).logs,
                       merged.slice(days: 14, now: t0.addingTimeInterval(hour)).logs)

        // Conflicting settings with no clear winner still converge to one value.
        XCTAssertEqual(Sync.merge(phone, watch).settings, Sync.merge(watch, phone).settings)

        // Newer settings win.
        watch.settingsModified = t0.addingTimeInterval(hour)
        XCTAssertEqual(Sync.merge(phone, watch).settings.zoneMin, 1)
    }

    func testCSVRoundTripOldFormatAndMerge() throws {
        let pouchTime = try XCTUnwrap(ISODate.date(from: "2026-03-10T12:00:00.000Z"))
        let patchTime = try XCTUnwrap(ISODate.date(from: "2026-03-10T08:00:00.000Z"))
        let pouch = LogEntry(id: "abc1", type: .pouch, label: "Zyn, \"Cool Mint\" 6", quantity: 2, strength: 6,
                              estimatedMg: 5.4, durationH: nil, cost: 0.5, craving: 7, mood: "stressed",
                              notes: "after \"lunch\", felt\nok", timestamp: pouchTime)
        let patch = LogEntry(id: "abc2", type: .patch, label: "", quantity: 1, strength: 21,
                              estimatedMg: 21, durationH: 16, cost: nil, craving: nil, mood: "", notes: "",
                              timestamp: patchTime)
        let back = CSV.importLogs(CSV.export([pouch, patch]))
        XCTAssertTrue(back.recognized)
        XCTAssertEqual(back.entries, [pouch, patch])

        let old = """
        timestamp,type,quantity,strength_mg,estimated_mg,craving,mood,notes
        2026-03-10T12:00:00.000Z,cigarette,1,,1.2,5,calm,"hi, there"
        not-a-date,cigarette,1,,1.2,5,,""
        2026-03-11T12:00:00.000Z,<script>,2,,,99,,""
        """
        let rows = CSV.importLogs(old)
        XCTAssertTrue(rows.recognized)
        XCTAssertEqual(rows.entries.count, 2)
        XCTAssertEqual(rows.entries[0].notes, "hi, there")
        XCTAssertEqual(rows.entries[1].type, .other)
        XCTAssertEqual(rows.entries[1].estimatedMg, 2)
        XCTAssertEqual(rows.entries[1].craving, 10)
        XCTAssertTrue(rows.entries[1].id.range(of: "^[a-z0-9]+$", options: .regularExpression) != nil)
        XCTAssertFalse(CSV.importLogs("nonsense").recognized)
        let padded = CSV.importLogs("\n,,,\n" + old)
        XCTAssertTrue(padded.recognized)
        XCTAssertEqual(padded.entries.count, 2)
        let halves = CSV.importLogs("""
        timestamp,type,craving
        2026-03-12T12:00:00.000Z,pouch,2.5
        2026-03-12T13:00:00.000Z,pouch,4.5
        """)
        XCTAssertEqual(halves.entries.map { $0.craving }, [3, 5] as [Int?])

        var data = AppData(logs: [LogEntry(id: "a", type: .gum, quantity: 1, estimatedMg: 1.2, timestamp: pouchTime)],
                            deletedIDs: ["gone", "b", "c"])
        data.settings.zoneMin = 5
        let merged = CSV.merge(data, [
            LogEntry(id: "a", type: .gum, quantity: 1, estimatedMg: 1.2, timestamp: patchTime),
            LogEntry(id: "b", type: .gum, quantity: 1, estimatedMg: 1.2, timestamp: pouchTime),
            LogEntry(id: "c", type: .gum, quantity: 1, estimatedMg: 1.2, timestamp: patchTime)
        ])
        XCTAssertEqual(merged.added, 1)
        XCTAssertEqual(merged.data.logs.map { $0.id }, ["a", "c"])
        XCTAssertEqual(merged.data.settings.zoneMin, 5)
        XCTAssertEqual(merged.data.deletedIDs, ["gone", "b"])
    }

    func testGlanceSaysWhereTheLevelStandsAndWhatIsNext() throws {
        let now = Date(timeIntervalSince1970: 1_760_000_000)
        func logged(_ change: (inout Settings) -> Void = { _ in }) -> AppData {
            var data = AppData()
            change(&data.settings)
            data.logDose(type: .pouch, at: now.addingTimeInterval(-2 * 3600))
            return data
        }

        let empty = LevelGlance(of: AppData(), at: now)
        XCTAssertEqual(empty.level, 0)
        XCTAssertEqual(empty.trend, .steady)
        XCTAssertNil(empty.status)
        XCTAssertNil(empty.dropsAt)
        XCTAssertNil(empty.lastDose)

        // With no range, the next thing to happen is the level falling under 1.
        let plain = LevelGlance(of: logged(), at: now)
        XCTAssertGreaterThan(plain.level, 1)
        XCTAssertEqual(plain.trend, .falling)
        XCTAssertEqual(plain.dropTarget, 1)
        XCTAssertGreaterThan(try XCTUnwrap(plain.dropsAt), now)

        // Inside the range, the floor comes first.
        let ranged = logged { $0.zoneMin = plain.level / 2; $0.zoneMax = plain.level * 2 }
        let inside = LevelGlance(of: ranged, at: now)
        XCTAssertEqual(inside.status, .inside)
        XCTAssertEqual(inside.dropTarget, plain.level / 2)
        let after = LevelGlance(of: ranged, at: try XCTUnwrap(inside.dropsAt).addingTimeInterval(60))
        XCTAssertEqual(after.status, .below)
        XCTAssertEqual(LevelGlance(of: logged { $0.zoneMax = plain.level / 2 }, at: now).status, .above)

        // A Live Activity's content travels as JSON.
        let copy = try JSONDecoder().decode(LevelGlance.self, from: JSONEncoder().encode(inside))
        XCTAssertEqual(copy.status, .inside)
        XCTAssertEqual(copy.trend, .falling)
    }
}
