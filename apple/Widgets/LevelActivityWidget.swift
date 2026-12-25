import ActivityKit
import SwiftUI
import WidgetKit
import NicoCore

struct LevelActivityWidget: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: LevelActivityAttributes.self) { context in
            LevelActivityView(glance: context.state, isOver: context.isStale)
                .padding()
                .activityBackgroundTint(Color.black.opacity(0.6))
                .activitySystemActionForegroundColor(.teal)
        } dynamicIsland: { context in
            DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    LevelNumber(glance: context.state)
                }
                DynamicIslandExpandedRegion(.trailing) {
                    Countdown(glance: context.state, isOver: context.isStale)
                        .font(.title3.monospacedDigit())
                        .multilineTextAlignment(.trailing)
                }
                DynamicIslandExpandedRegion(.bottom) {
                    NextLine(glance: context.state, isOver: context.isStale)
                }
            } compactLeading: {
                Text(Fmt.level(context.state.level)).foregroundStyle(.teal)
            } compactTrailing: {
                Countdown(glance: context.state, isOver: context.isStale)
                    .monospacedDigit()
                    .frame(maxWidth: 52)
            } minimal: {
                Text(Fmt.level(context.state.level))
                    .foregroundStyle(.teal)
                    .minimumScaleFactor(0.6)
            }
        }
    }
}

private struct LevelActivityView: View {
    let glance: LevelGlance
    let isOver: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .firstTextBaseline) {
                LevelNumber(glance: glance)
                Spacer()
                Countdown(glance: glance, isOver: isOver)
                    .font(.title2.monospacedDigit().weight(.semibold))
                    .multilineTextAlignment(.trailing)
            }
            if let end = glance.dropsAt, end > glance.date {
                ProgressView(timerInterval: glance.date...end, countsDown: true, label: { EmptyView() },
                             currentValueLabel: { EmptyView() })
                    .tint(.teal)
            }
            NextLine(glance: glance, isOver: isOver)
        }
        .foregroundStyle(.white)
    }
}

/// The level, always with the time it belongs to, since it is not redrawn while the app is closed.
private struct LevelNumber: View {
    let glance: LevelGlance

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(alignment: .firstTextBaseline, spacing: 4) {
                Text(Fmt.level(glance.level))
                    .font(.system(.title, design: .rounded).weight(.bold))
                    .foregroundStyle(.teal)
                Text("ng/mL").font(.caption)
            }
            Text("at \(Fmt.time(glance.date))")
                .font(.caption2)
                .opacity(0.7)
        }
    }
}

private struct Countdown: View {
    let glance: LevelGlance
    let isOver: Bool

    var body: some View {
        if let end = glance.dropsAt, end > glance.date, !isOver {
            Text(timerInterval: glance.date...end, countsDown: true)
        } else {
            Image(systemName: "checkmark")
        }
    }
}

private struct NextLine: View {
    let glance: LevelGlance
    let isOver: Bool

    var body: some View {
        if let target = glance.dropTarget, let end = glance.dropsAt {
            Text(isOver ? "Below \(Fmt.mg(target)) ng/mL since \(Fmt.time(end))"
                        : "Below \(Fmt.mg(target)) ng/mL at \(Fmt.time(end))")
                .font(.caption)
        }
    }
}
