import Foundation

public struct CSVImport: Equatable, Sendable {
    public var recognized: Bool
    public var entries: [LogEntry]
}

public enum CSV {
    // MARK: - Export

    public static func export(_ logs: [LogEntry]) -> String {
        let header = "id,timestamp,type,label,quantity,strength_mg,estimated_mg,duration_h,cost,craving,mood,notes"
        guard !logs.isEmpty else {
            return header
        }

        var rows: [String] = [header]

        for entry in logs {
            var cells: [String] = []
            cells.append(quoteIfNeeded(entry.id))
            cells.append(quoteIfNeeded(ISODate.string(from: entry.timestamp)))
            cells.append(quoteIfNeeded(entry.type.rawValue))
            cells.append(quoteIfNeeded(entry.label))
            cells.append(quoteIfNeeded(formatNumber(entry.quantity)))
            if let strength = entry.strength {
                cells.append(quoteIfNeeded(formatNumber(strength)))
            } else {
                cells.append("")
            }
            cells.append(quoteIfNeeded(formatNumber(entry.estimatedMg)))
            if let duration = entry.durationH {
                cells.append(quoteIfNeeded(formatNumber(duration)))
            } else {
                cells.append("")
            }
            if let cost = entry.cost {
                cells.append(quoteIfNeeded(formatNumber(cost)))
            } else {
                cells.append("")
            }
            if let craving = entry.craving {
                cells.append(quoteIfNeeded(String(craving)))
            } else {
                cells.append("")
            }
            cells.append(quoteIfNeeded(entry.mood))
            cells.append(quoteIfNeeded(entry.notes))
            rows.append(cells.joined(separator: ","))
        }

        return rows.joined(separator: "\n")
    }

    // MARK: - Import

    public static func importLogs(_ text: String) -> CSVImport {
        var input = text

        // One leading U+FEFF is a byte-order mark, not a cell.
        if input.hasPrefix("\u{FEFF}") {
            input = String(input.dropFirst())
        }

        let rows = parseRows(input)

        // The header is the first non-empty row. Blank rows carry no entries.
        guard let headerRow = rows.first(where: { !$0.allSatisfy { $0.isEmpty } }) else {
            return CSVImport(recognized: false, entries: [])
        }

        let headerCells = headerRow.map { $0.trimmingCharacters(in: .whitespaces).lowercased() }

        guard headerCells.contains("timestamp"), headerCells.contains("type") else {
            return CSVImport(recognized: false, entries: [])
        }

        let columnMap: [String: Int] = {
            var map: [String: Int] = [:]
            for (i, cell) in headerCells.enumerated() {
                if map[cell] == nil {
                    map[cell] = i
                }
            }
            return map
        }()

        let dataRows = rows.drop { $0.allSatisfy { $0.isEmpty } }.dropFirst()

        var entries: [LogEntry] = []

        for row in dataRows {
            if row.allSatisfy({ $0.isEmpty }) {
                continue
            }

            let idCell = cellAt(row, "id", in: columnMap)
            let timestampCell = cellAt(row, "timestamp", in: columnMap)
            let typeCell = cellAt(row, "type", in: columnMap)
            let labelCell = cellAt(row, "label", in: columnMap)
            let quantityCell = cellAt(row, "quantity", in: columnMap)
            let strengthCell = cellAt(row, "strength_mg", in: columnMap)
            let estimatedMgCell = cellAt(row, "estimated_mg", in: columnMap)
            let durationCell = cellAt(row, "duration_h", in: columnMap)
            let costCell = cellAt(row, "cost", in: columnMap)
            let cravingCell = cellAt(row, "craving", in: columnMap)
            let moodCell = cellAt(row, "mood", in: columnMap)
            let notesCell = cellAt(row, "notes", in: columnMap)

            guard let timestamp = ISODate.date(from: timestampCell) else {
                continue
            }

            let type = ProductType(rawValue: typeCell) ?? .other

            // A blank or zero quantity is one dose. Negative quantities are kept.
            let quantity: Double
            if quantityCell.isEmpty {
                quantity = 1
            } else if let q = Double(quantityCell), q.isFinite {
                quantity = q == 0 ? 1 : q
            } else {
                quantity = 1
            }

            let strength: Double?
            if strengthCell.isEmpty {
                strength = nil
            } else if let s = Double(strengthCell), s.isFinite {
                strength = s
            } else {
                strength = nil
            }

            let estimatedMg: Double
            if let em = Double(estimatedMgCell), em.isFinite, em >= 0 {
                estimatedMg = em
            } else {
                estimatedMg = Products.estimateAbsorbedMg(type: type, quantity: quantity, strength: strength)
            }

            let durationH: Double?
            if type == .patch {
                if let d = Double(durationCell), d.isFinite, d != 0 {
                    durationH = d
                } else {
                    durationH = Products.defaultPatchHours
                }
            } else {
                durationH = nil
            }

            let cost: Double?
            if costCell.isEmpty {
                cost = nil
            } else if let c = Double(costCell), c.isFinite {
                cost = c
            } else {
                cost = nil
            }

            let craving: Int?
            if cravingCell.isEmpty {
                craving = nil
            } else if let c = Double(cravingCell), c.isFinite {
                // Round half away from zero
                let rounded = (c >= 0 ? (c + 0.5).rounded(.down) : (c - 0.5).rounded(.up))
                let clamped = max(1, min(10, Int(rounded)))
                craving = clamped
            } else {
                craving = nil
            }

            let id: String
            if isValidID(idCell) {
                id = idCell
            } else {
                id = newEntryID()
            }

            let label = String(labelCell.trimmingCharacters(in: .whitespaces).prefix(40))

            let mood = moodCell.trimmingCharacters(in: .whitespaces)
            let notes = notesCell.trimmingCharacters(in: .whitespaces)

            let entry = LogEntry(
                id: id,
                type: type,
                label: label,
                quantity: quantity,
                strength: strength,
                estimatedMg: estimatedMg,
                durationH: durationH,
                cost: cost,
                craving: craving,
                mood: mood,
                notes: notes,
                timestamp: timestamp,
                modified: nil
            )

            entries.append(entry)
        }

        return CSVImport(recognized: true, entries: entries)
    }

    // MARK: - Merge

    public static func merge(_ data: AppData, _ incoming: [LogEntry]) -> (data: AppData, added: Int) {
        var newData = data

        var existingIDs = Set(data.logs.map { $0.id })
        var existingSignatures = Set(data.logs.map { signature(for: $0) })
        var incomingSignatures = Set<String>()

        var added = 0

        for entry in incoming {
            if existingIDs.contains(entry.id) {
                continue
            }

            let sig = signature(for: entry)

            if existingSignatures.contains(sig) || incomingSignatures.contains(sig) {
                continue
            }

            newData.logs.append(entry)
            newData.deletedIDs.removeAll { $0 == entry.id }
            existingIDs.insert(entry.id)
            existingSignatures.insert(sig)
            incomingSignatures.insert(sig)
            added += 1
        }

        return (data: newData, added: added)
    }

    // MARK: - Helpers

    private static func signature(for entry: LogEntry) -> String {
        let ts = entry.timestamp.timeIntervalSince1970
        let type = entry.type.rawValue
        let quantity = entry.quantity
        let estimatedMg = entry.estimatedMg
        return "\(ts)|\(type)|\(quantity)|\(estimatedMg)"
    }

    private static func formatNumber(_ value: Double) -> String {
        if value.isNaN || value.isInfinite {
            return ""
        }

        if value == value.rounded() && abs(value) < 1e15 {
            let intVal = Int(value)
            return String(intVal)
        }

        // Format with enough precision, no grouping, no exponent
        let formatter = NumberFormatter()
        formatter.numberStyle = .decimal
        formatter.usesGroupingSeparator = false
        formatter.maximumFractionDigits = 10
        formatter.minimumFractionDigits = 0
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.decimalSeparator = "."

        if let str = formatter.string(from: NSNumber(value: value)) {
            return str
        }

        return String(value)
    }

    private static func quoteIfNeeded(_ value: String) -> String {
        if value.contains(",") || value.contains("\"") || value.contains("\r") || value.contains("\n") {
            let escaped = value.replacingOccurrences(of: "\"", with: "\"\"")
            return "\"\(escaped)\""
        }
        return value
    }

    private static func parseRows(_ text: String) -> [[String]] {
        var rows: [[String]] = []
        var currentRow: [String] = []
        var currentCell = ""
        var inQuotes = false

        let chars = Array(text)
        var i = 0

        while i < chars.count {
            let char = chars[i]

            if inQuotes {
                if char == "\"" {
                    if i + 1 < chars.count && chars[i + 1] == "\"" {
                        currentCell.append("\"")
                        i += 2
                        continue
                    } else {
                        inQuotes = false
                        i += 1
                        continue
                    }
                } else {
                    currentCell.append(char)
                    i += 1
                    continue
                }
            } else {
                if char == "\"" {
                    inQuotes = true
                    i += 1
                    continue
                } else if char == "," {
                    currentRow.append(currentCell)
                    currentCell = ""
                    i += 1
                    continue
                } else if char == "\r" {
                    if i + 1 < chars.count && chars[i + 1] == "\n" {
                        currentRow.append(currentCell)
                        currentCell = ""
                        rows.append(currentRow)
                        currentRow = []
                        i += 2
                        continue
                    } else {
                        currentRow.append(currentCell)
                        currentCell = ""
                        rows.append(currentRow)
                        currentRow = []
                        i += 1
                        continue
                    }
                } else if char == "\n" {
                    currentRow.append(currentCell)
                    currentCell = ""
                    rows.append(currentRow)
                    currentRow = []
                    i += 1
                    continue
                } else {
                    currentCell.append(char)
                    i += 1
                    continue
                }
            }
        }

        if !currentCell.isEmpty || !currentRow.isEmpty {
            currentRow.append(currentCell)
            rows.append(currentRow)
        }

        return rows
    }

    private static func cellAt(_ row: [String], _ key: String, in columnMap: [String: Int]) -> String {
        guard let index = columnMap[key], index < row.count else {
            return ""
        }
        return row[index].trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private static func isValidID(_ id: String) -> Bool {
        let pattern = "^[A-Za-z0-9_-]{1,40}$"
        guard let regex = try? NSRegularExpression(pattern: pattern) else {
            return false
        }
        let range = NSRange(id.startIndex..<id.endIndex, in: id)
        return regex.firstMatch(in: id, options: [], range: range) != nil
    }
}
