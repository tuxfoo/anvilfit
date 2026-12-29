// SPDX-License-Identifier: AGPL-3.0-or-later
import AnvilFitCore
import SwiftUI

/// Stands in for the iPhone app until someone builds it (mobile/README.md, "iPhone").
struct PlaceholderView: View {
    private let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text(CoachText.shared.plainText(source: "**AnvilFit**")).font(.largeTitle.bold())
            Text("The iPhone app isn't built yet. Until then, use your gym's AnvilFit website in Safari and add it to your Home Screen.")
            Link("About AnvilFit on iPhone", destination: URL(string: "https://github.com/tuxfoo/anvilfit/blob/main/mobile/README.md#iphone")!)
            Spacer()
            Text("Version \(version)").font(.footnote).foregroundStyle(.secondary)
        }
        .padding(24)
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}
