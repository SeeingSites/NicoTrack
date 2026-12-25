import ActivityKit
import Foundation
import NicoCore

/// The Live Activity: the level at the last dose or visit, with a countdown to the next threshold.
struct LevelActivityAttributes: ActivityAttributes {
    typealias ContentState = LevelGlance
}
