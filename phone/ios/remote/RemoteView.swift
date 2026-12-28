import ActivityKit
import SwiftUI
import WidgetKit

private let ground = Color(red: 0x0F / 255, green: 0x1E / 255, blue: 0x27 / 255)
private let amber = Color(red: 1, green: 0xB5 / 255, blue: 0x47 / 255)

private struct Buttons: View {
    let s: RemoteFacts.ContentState
    let words: [String: String]
    var body: some View {
        HStack(spacing: 12) {
            if !s.live { key("back", "gobackward.10", "back_10_seconds") }
            key("toggle", "playpause.fill", "play_or_pause", main: true)
            if !s.live { key("on", "goforward.10", "forward_10_seconds") }
            key("stop", "stop.fill", "stop_on_the_tv")
        }
    }
    private func key(_ what: String, _ picture: String, _ say: String, main: Bool = false) -> some View {
        Button(intent: RemotePress(what, s.key + "\n" + s.title)) {
            Image(systemName: picture).font(.title3.weight(.semibold))
                .frame(maxWidth: .infinity, minHeight: 44)
                .foregroundStyle(main ? Color(red: 0.14, green: 0.08, blue: 0) : .white)
                .background(main ? amber : .white.opacity(0.14), in: Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(words[say] ?? "")
    }
}

private struct Names: View {
    let c: ActivityViewContext<RemoteFacts>
    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(c.isStale || c.state.title.isEmpty ? c.attributes.words["tv_remote"] ?? "" : c.state.title).font(.headline).lineLimit(1)
            if c.state.lost { Text(c.attributes.words["could_not_reach_the_mi_box"] ?? "").font(.subheadline).foregroundStyle(amber) }
            else if !c.isStale && !c.state.sub.isEmpty { Text(c.state.sub).font(.subheadline).lineLimit(1).opacity(0.75) }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

struct RemoteWidget: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: RemoteFacts.self) { c in
            VStack(spacing: 12) { Names(c: c); Buttons(s: c.state, words: c.attributes.words) }
                .padding(16)
                .foregroundStyle(.white)
                .activityBackgroundTint(ground)
                .activitySystemActionForegroundColor(.white)
        } dynamicIsland: { c in
            DynamicIsland {
                DynamicIslandExpandedRegion(.center) { Names(c: c) }
                DynamicIslandExpandedRegion(.bottom) { Buttons(s: c.state, words: c.attributes.words) }
            } compactLeading: { Image(systemName: "tv").foregroundStyle(amber) }
              compactTrailing: { EmptyView() }
              minimal: { Image(systemName: "tv").foregroundStyle(amber) }
        }
    }
}

@main struct RemoteBundle: WidgetBundle { var body: some Widget { RemoteWidget() } }
