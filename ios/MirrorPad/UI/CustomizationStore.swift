import UIKit

enum PanelSide: String, Codable {
    case left
    case right
}

struct ButtonRect: Codable, Equatable {
    var xNorm: CGFloat // 0..1 relative to container width
    var yNorm: CGFloat // 0..1 relative to container height
    var width: CGFloat
    var height: CGFloat
}

struct LayoutProfile: Codable, Equatable {
    var controlButtonHeight: CGFloat
    var controlButtonWidth: CGFloat
    var navButtonSize: CGFloat
    var touchSensitivity: CGFloat
    var controlsSide: PanelSide
    var controlsVerticalRatio: CGFloat
    var navSide: PanelSide
    var navVerticalRatio: CGFloat
    var visibleControls: [String: Bool]
    var itemRects: [String: ButtonRect]

    static let controlKeys: [(key: String, title: String, shortLabel: String)] = [
        ("control", "Control (Touch ON/OFF)", "Ctrl: ON"),
        ("multiTouch", "Multi-Touch ON/OFF", "Multi: ON"),
        ("audio", "Audio ON/Cancel", "Audio: ON"),
        ("keepAwake", "Keep Phone Awake", "Awake"),
        ("rotate", "Rotate Phone", "Rotate"),
        ("banners", "Notification Banners", "Banners"),
        ("notifyShade", "Pull Notification Shade", "Notify"),
        ("volDown", "Volume Down", "V−"),
        ("volUp", "Volume Up", "V+"),
        ("expand43", "4:3 Expand", "4:3"),
        ("fitFill", "Fit / Fill Mode", "Fit/Fill"),
        ("customize", "Customize Button", "Setup"),
        ("hideControls", "Hide Controls Button", "Hide"),
        ("disconnect", "Disconnect Button", "Exit")
    ]

    static let navKeys: [(key: String, symbol: String, title: String)] = [
        ("navApps", "▢", "Apps (Always On)"),
        ("navHome", "●", "Home (Always On)"),
        ("navBack", "◀", "Back (Always On)")
    ]

    static let allModes: [(isLandscape: Bool, isFill: Bool, title: String)] = [
        (false, false, "Portrait + Fit"),
        (false, true, "Portrait + Fill"),
        (true, false, "Landscape + Fit"),
        (true, true, "Landscape + Fill")
    ]

    static func defaultProfile(isLandscape: Bool, isFill: Bool) -> LayoutProfile {
        var vis: [String: Bool] = [:]
        for item in controlKeys {
            vis[item.key] = true
        }
        var profile = LayoutProfile(
            controlButtonHeight: isLandscape ? 28 : 26,
            controlButtonWidth: isLandscape ? 116 : 98,
            navButtonSize: isLandscape ? 64 : 56,
            touchSensitivity: 1.0,
            controlsSide: .left,
            controlsVerticalRatio: 0.5,
            navSide: .right,
            navVerticalRatio: 0.96,
            visibleControls: vis,
            itemRects: [:]
        )
        let refSize = isLandscape ? CGSize(width: 1024, height: 768) : CGSize(width: 768, height: 1024)
        profile.rebuildItemRectsFromSliders(containerSize: refSize)
        return profile
    }

    func isVisible(_ key: String) -> Bool {
        if key == "navApps" || key == "navHome" || key == "navBack" {
            return true
        }
        return visibleControls[key] ?? true
    }

    mutating func rebuildItemRectsFromSliders(containerSize: CGSize) {
        let W = max(320, containerSize.width)
        let H = max(320, containerSize.height)
        var rects: [String: ButtonRect] = [:]

        let visibleCtrlKeys = LayoutProfile.controlKeys.map { $0.key }.filter { isVisible($0) }
        // Group volDown + volUp side-by-side when both are visible
        var rows: [[String]] = []
        var skipNextVol = false
        for key in visibleCtrlKeys {
            if skipNextVol {
                skipNextVol = false
                continue
            }
            if key == "volDown" && visibleCtrlKeys.contains("volUp") {
                rows.addOrAppend(["volDown", "volUp"])
                skipNextVol = true
            } else {
                rows.addOrAppend([key])
            }
        }

        let spacing: CGFloat = 6
        let totalCtrlH = CGFloat(rows.count) * controlButtonHeight + CGFloat(max(0, rows.count - 1)) * spacing
        let availCtrlH = max(0, H - totalCtrlH - 28)
        let startCtrlY = 14 + availCtrlH * min(max(controlsVerticalRatio, 0), 1)
        let ctrlX: CGFloat = controlsSide == .left ? 10 : max(10, W - controlButtonWidth - 10)

        for (idx, row) in rows.enumerated() {
            let y = startCtrlY + CGFloat(idx) * (controlButtonHeight + spacing)
            if row.count == 2 {
                let halfW = (controlButtonWidth - 6) / 2.0
                rects[row[0]] = ButtonRect(
                    xNorm: ctrlX / W,
                    yNorm: y / H,
                    width: halfW,
                    height: controlButtonHeight
                )
                rects[row[1]] = ButtonRect(
                    xNorm: (ctrlX + halfW + 6) / W,
                    yNorm: y / H,
                    width: halfW,
                    height: controlButtonHeight
                )
            } else {
                rects[row[0]] = ButtonRect(
                    xNorm: ctrlX / W,
                    yNorm: y / H,
                    width: controlButtonWidth,
                    height: controlButtonHeight
                )
            }
        }

        // Hidden controls still keep a sensible default rect so Visual Editor can show & toggle them
        for item in LayoutProfile.controlKeys where rects[item.key] == nil {
            rects[item.key] = itemRects[item.key] ?? ButtonRect(
                xNorm: ctrlX / W,
                yNorm: 0.15,
                width: controlButtonWidth,
                height: controlButtonHeight
            )
        }

        let navGap: CGFloat = 10
        let navTotalH = navButtonSize * 3 + navGap * 2
        let availNavH = max(0, H - navTotalH - 28)
        let startNavY = 14 + availNavH * min(max(navVerticalRatio, 0), 1)
        let navW = navButtonSize + 6
        let navX: CGFloat = navSide == .left ? 10 : max(10, W - navW - 10)

        for (idx, nav) in LayoutProfile.navKeys.enumerated() {
            let y = startNavY + CGFloat(idx) * (navButtonSize + navGap)
            rects[nav.key] = ButtonRect(
                xNorm: navX / W,
                yNorm: y / H,
                width: navW,
                height: navButtonSize
            )
        }

        self.itemRects = rects
    }
}

private extension Array {
    mutating func addOrAppend(_ element: Element) {
        append(element)
    }
}

final class CustomizationStore {
    static let shared = CustomizationStore()

    private let defaults = UserDefaults.standard
    private let keyPrefix = "mirrorpad_profile_v3_"

    func profileKey(isLandscape: Bool, isFill: Bool) -> String {
        let ori = isLandscape ? "landscape" : "portrait"
        let mode = isFill ? "fill" : "fit"
        return "\(ori)_\(mode)"
    }

    func load(isLandscape: Bool, isFill: Bool) -> LayoutProfile {
        let k = keyPrefix + profileKey(isLandscape: isLandscape, isFill: isFill)
        if let data = defaults.data(forKey: k),
           var decoded = try? JSONDecoder().decode(LayoutProfile.self, from: data) {
            if decoded.itemRects.isEmpty {
                let refSize = isLandscape ? CGSize(width: 1024, height: 768) : CGSize(width: 768, height: 1024)
                decoded.rebuildItemRectsFromSliders(containerSize: refSize)
            }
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

    func copy(_ profile: LayoutProfile, toTargets targets: [(isLandscape: Bool, isFill: Bool)]) {
        for t in targets {
            save(profile, isLandscape: t.isLandscape, isFill: t.isFill)
        }
    }

    func reset(isLandscape: Bool, isFill: Bool) -> LayoutProfile {
        let def = LayoutProfile.defaultProfile(isLandscape: isLandscape, isFill: isFill)
        save(def, isLandscape: isLandscape, isFill: isFill)
        return def
    }
}
