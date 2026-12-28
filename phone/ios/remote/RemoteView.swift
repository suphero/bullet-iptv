import ActivityKit
import SwiftUI
import WidgetKit

private let ground = Color(red: 0x0F / 255, green: 0x1E / 255, blue: 0x27 / 255)
private let amber = Color(red: 1, green: 0xB5 / 255, blue: 0x47 / 255)

private struct Buttons: View {
    let s: RemoteFacts.ContentState
    var body: some View {
        HStack(spacing: 12) {
            if !s.live { key("back", "gobackward.10", "10 saniye geri") }
            key("toggle", "playpause.fill", "Oynat ya da duraklat", main: true)
            if !s.live { key("on", "goforward.10", "10 saniye ileri") }
            key("stop", "stop.fill", "TV'de durdur")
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
        .accessibilityLabel(say)
    }
}

private struct Names: View {
    let c: ActivityViewContext<RemoteFacts>
    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(c.isStale || c.state.title.isEmpty ? "TV kumandası" : c.state.title).font(.headline).lineLimit(1)
            if c.state.lost { Text("Mi Box'a ulaşılamadı").font(.subheadline).foregroundStyle(amber) }
            else if !c.isStale && !c.state.sub.isEmpty { Text(c.state.sub).font(.subheadline).lineLimit(1).opacity(0.75) }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

struct RemoteWidget: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: RemoteFacts.self) { c in
            VStack(spacing: 12) { Names(c: c); Buttons(s: c.state) }
                .padding(16)
                .foregroundStyle(.white)
                .activityBackgroundTint(ground)
                .activitySystemActionForegroundColor(.white)
        } dynamicIsland: { c in
            DynamicIsland {
                DynamicIslandExpandedRegion(.center) { Names(c: c) }
                DynamicIslandExpandedRegion(.bottom) { Buttons(s: c.state) }
            } compactLeading: { Image(systemName: "tv").foregroundStyle(amber) }
              compactTrailing: { EmptyView() }
              minimal: { Image(systemName: "tv").foregroundStyle(amber) }
        }
    }
}

@main struct RemoteBundle: WidgetBundle { var body: some Widget { RemoteWidget() } }
