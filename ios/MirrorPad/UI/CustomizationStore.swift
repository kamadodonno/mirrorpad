import UIKit

enum PanelSide: String, Codable {
    case left
    case right
}

struct LayoutProfile: Codable, Equatable {
    var controlButtonHeight: CGFloat
    var controlButtonWidth: CGFloat
    var navButtonSize: CGFloat
    var touchSensitivity: CGFloat
    var controlsSide: PanelSide
    var controlsVerticalRatio: CGFloat // 0.0 = top, 0.5 = middle, 1.0 = bottom
    var navSide: PanelSide
    var navVerticalRatio: CGFloat      // 0.0 = top, 0.5 = middle, 1.0 = bottom
    var visibleControls: [String: Bool]

    static let controlKeys: [(key: String, title: String)] = [
        ("control", "Control (Touch ON/OFF)"),
        ("multiTouch", "Multi-Touch ON/OFF"),
        ("audio", "Audio ON/Cancel"),
        ("keepAwake", "Keep Phone Awake"),
        ("rotate", "Rotate Phone"),
        ("banners", "Notification Banners"),
        ("notifyShade", "Pull Notification Shade"),
        ("volume", "Volume - / +"),
        ("expand43", "4:3 Expand"),
        ("fitFill", "Fit / Fill Mode"),
        ("customize", "Customize Button"),
        ("hideControls", "Hide Controls Button"),
        ("disconnect", "Disconnect Button")
    ]

    static func defaultProfile(isLandscape: Bool, isFill: Bool) -> LayoutProfile {
        var vis: [String: Bool] = [:]
        for item in controlKeys {
            vis[item.key] = true
        }
        return LayoutProfile(
            controlButtonHeight: isLandscape ? 30 : 28,
            controlButtonWidth: isLandscape ? 124 : 108,
            navButtonSize: isLandscape ? 64 : 56,
            touchSensitivity: 1.0,
            controlsSide: .left,
            controlsVerticalRatio: 0.5,
            navSide: .right,
            navVerticalRatio: 0.96,
            visibleControls: vis
        )
    }

    func isVisible(_ key: String) -> Bool {
        return visibleControls[key] ?? true
    }
}

final class CustomizationStore {
    static let shared = CustomizationStore()

    private let defaults = UserDefaults.standard
    private let keyPrefix = "mirrorpad_profile_v2_"

    func profileKey(isLandscape: Bool, isFill: Bool) -> String {
        let ori = isLandscape ? "landscape" : "portrait"
        let mode = isFill ? "fill" : "fit"
        return "\(ori)_\(mode)"
    }

    func load(isLandscape: Bool, isFill: Bool) -> LayoutProfile {
        let k = keyPrefix + profileKey(isLandscape: isLandscape, isFill: isFill)
        if let data = defaults.data(forKey: k),
           let decoded = try? JSONDecoder().decode(LayoutProfile.self, from: data) {
            return decoded
        }
        return LayoutProfile.defaultProfile(isLandscape: isLandscape, isFill: isFill)
    }

    func save(_ profile: LayoutProfile, isLandscape: Bool, isFill: Bool) {
        let k = keyPrefix + profileKey(isLandscape: isLandscape, isFill: isFill)
        if let data = try? JSONEncoder().encode(profile) {
            defaults.set(data, forKey: k)
        }
    }

    func applyToAll(_ profile: LayoutProfile) {
        for land in [false, true] {
            for fill in [false, true] {
                save(profile, isLandscape: land, isFill: fill)
            }
        }
    }

    func reset(isLandscape: Bool, isFill: Bool) -> LayoutProfile {
        let def = LayoutProfile.defaultProfile(isLandscape: isLandscape, isFill: isFill)
        save(def, isLandscape: isLandscape, isFill: isFill)
        return def
    }
}
