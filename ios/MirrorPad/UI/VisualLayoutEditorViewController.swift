import UIKit

final class VisualLayoutEditorViewController: UIViewController {

    var onChanged: (() -> Void)?

    private var selectedLandscape: Bool
    private var selectedFill: Bool
    private var profile: LayoutProfile
    private var selectedKey: String?

    private let stageView = UIView()
    private let screenPreviewBox = UIView()
    private let screenPreviewLabel = UILabel()
    private var buttonViews: [String: UIView] = [:]

    // Floating Inspector Bar
    private let inspectorBar = UIView()
    private let selectedTitleLabel = UILabel()
    private let widthLabel = UILabel()
    private let widthSlider = UISlider()
    private let heightLabel = UILabel()
    private let heightSlider = UISlider()
    private let toggleVisButton = UIButton(type: .system)
    private let autoArrangeButton = UIButton(type: .system)
    private let copyToButton = UIButton(type: .system)
    private let saveDoneButton = UIButton(type: .system)

    private let oriSeg = UISegmentedControl(items: ["Portrait", "Landscape"])
    private let modeSeg = UISegmentedControl(items: ["Fit", "Fill"])

    init(initialLandscape: Bool, initialFill: Bool) {
        self.selectedLandscape = initialLandscape
        self.selectedFill = initialFill
        self.profile = CustomizationStore.shared.load(isLandscape: initialLandscape, isFill: initialFill)
        super.init(nibName: nil, bundle: nil)
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override var prefersStatusBarHidden: Bool {
        return true
    }

    override var shouldAutorotate: Bool {
        return true
    }

    override var supportedInterfaceOrientations: UIInterfaceOrientationMask {
        return .all
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        setupUI()
        rebuildEditorItems()
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        layoutStageAndInspector()
        positionButtonViews()
    }

    private func setupUI() {
        view.backgroundColor = UIColor(red: 0.025, green: 0.035, blue: 0.065, alpha: 1.0)

        stageView.backgroundColor = UIColor.black
        view.addSubview(stageView)

        screenPreviewBox.backgroundColor = UIColor(red: 0.07, green: 0.11, blue: 0.18, alpha: 0.65)
        screenPreviewBox.layer.borderWidth = 2
        screenPreviewBox.layer.borderColor = UIColor(red: 0.22, green: 0.74, blue: 0.97, alpha: 0.65).cgColor
        screenPreviewBox.layer.cornerRadius = 10
        screenPreviewBox.isUserInteractionEnabled = false
        stageView.addSubview(screenPreviewBox)

        screenPreviewLabel.text = "PHONE SCREEN AREA\n(Drag & resize buttons anywhere around or on screen;\n◀ ● ▢ always stay on the side rails)"
        screenPreviewLabel.numberOfLines = 0
        screenPreviewLabel.textAlignment = .center
        screenPreviewLabel.font = UIFont.systemFont(ofSize: 13, weight: .semibold)
        screenPreviewLabel.textColor = UIColor(red: 0.58, green: 0.68, blue: 0.80, alpha: 0.9)
        screenPreviewLabel.translatesAutoresizingMaskIntoConstraints = false
        screenPreviewBox.addSubview(screenPreviewLabel)
        NSLayoutConstraint.activate([
            screenPreviewLabel.centerXAnchor.constraint(equalTo: screenPreviewBox.centerXAnchor),
            screenPreviewLabel.centerYAnchor.constraint(equalTo: screenPreviewBox.centerYAnchor),
            screenPreviewLabel.leadingAnchor.constraint(greaterThanOrEqualTo: screenPreviewBox.leadingAnchor, constant: 16),
            screenPreviewLabel.trailingAnchor.constraint(lessThanOrEqualTo: screenPreviewBox.trailingAnchor, constant: -16)
        ])

        inspectorBar.backgroundColor = UIColor(red: 0.067, green: 0.094, blue: 0.153, alpha: 0.95)
        inspectorBar.layer.cornerRadius = 16
        inspectorBar.layer.borderWidth = 1
        inspectorBar.layer.borderColor = UIColor(white: 1.0, alpha: 0.2).cgColor
        view.addSubview(inspectorBar)

        oriSeg.selectedSegmentIndex = selectedLandscape ? 1 : 0
        oriSeg.tintColor = UIColor(red: 0.22, green: 0.74, blue: 0.97, alpha: 1.0)
        oriSeg.addTarget(self, action: #selector(profileChanged), for: .valueChanged)

        modeSeg.selectedSegmentIndex = selectedFill ? 1 : 0
        modeSeg.tintColor = UIColor(red: 0.22, green: 0.74, blue: 0.97, alpha: 1.0)
        modeSeg.addTarget(self, action: #selector(profileChanged), for: .valueChanged)

        selectedTitleLabel.text = "Tap any button to move or resize"
        selectedTitleLabel.font = UIFont.systemFont(ofSize: 13, weight: .bold)
        selectedTitleLabel.textColor = UIColor(red: 0.22, green: 0.74, blue: 0.97, alpha: 1.0)

        widthLabel.text = "W: --"
        widthLabel.font = UIFont.monospacedDigitSystemFont(ofSize: 12, weight: .medium)
        widthLabel.textColor = UIColor.white
        widthSlider.minimumValue = 40
        widthSlider.maximumValue = 200
        widthSlider.tintColor = UIColor(red: 0.22, green: 0.74, blue: 0.97, alpha: 1.0)
        widthSlider.addTarget(self, action: #selector(sizeSliderChanged), for: .valueChanged)

        heightLabel.text = "H: --"
        heightLabel.font = UIFont.monospacedDigitSystemFont(ofSize: 12, weight: .medium)
        heightLabel.textColor = UIColor.white
        heightSlider.minimumValue = 22
        heightSlider.maximumValue = 100
        heightSlider.tintColor = UIColor(red: 0.22, green: 0.74, blue: 0.97, alpha: 1.0)
        heightSlider.addTarget(self, action: #selector(sizeSliderChanged), for: .valueChanged)

        styleMiniBtn(toggleVisButton, title: "Hide/Show", bg: UIColor(red: 0.14, green: 0.20, blue: 0.30, alpha: 1.0), action: #selector(toggleVisibilityTapped))
        styleMiniBtn(autoArrangeButton, title: "Auto-Side", bg: UIColor(red: 0.14, green: 0.20, blue: 0.30, alpha: 1.0), action: #selector(autoArrangeTapped))
        styleMiniBtn(copyToButton, title: "Copy To...", bg: UIColor(red: 0.14, green: 0.20, blue: 0.30, alpha: 1.0), action: #selector(copyToTapped))
        styleMiniBtn(saveDoneButton, title: "Save", bg: UIColor(red: 0.01, green: 0.52, blue: 0.78, alpha: 1.0), action: #selector(saveDoneTapped))

        let topRow = UIStackView(arrangedSubviews: [oriSeg, modeSeg, copyToButton, saveDoneButton])
        topRow.axis = .horizontal
        topRow.spacing = 8
        topRow.distribution = .fillProportionally

        let midRow = UIStackView(arrangedSubviews: [selectedTitleLabel, toggleVisButton, autoArrangeButton])
        midRow.axis = .horizontal
        midRow.spacing = 8
        midRow.alignment = .center

        let wStack = UIStackView(arrangedSubviews: [widthLabel, widthSlider])
        wStack.axis = .horizontal
        wStack.spacing = 6

        let hStack = UIStackView(arrangedSubviews: [heightLabel, heightSlider])
        hStack.axis = .horizontal
        hStack.spacing = 6

        let sliderRow = UIStackView(arrangedSubviews: [wStack, hStack])
        sliderRow.axis = .horizontal
        sliderRow.spacing = 12
        sliderRow.distribution = .fillEqually

        let mainStack = UIStackView(arrangedSubviews: [topRow, midRow, sliderRow])
        mainStack.axis = .vertical
        mainStack.spacing = 8
        mainStack.translatesAutoresizingMaskIntoConstraints = false
        inspectorBar.addSubview(mainStack)

        NSLayoutConstraint.activate([
            mainStack.topAnchor.constraint(equalTo: inspectorBar.topAnchor, constant: 10),
            mainStack.bottomAnchor.constraint(equalTo: inspectorBar.bottomAnchor, constant: -10),
            mainStack.leadingAnchor.constraint(equalTo: inspectorBar.leadingAnchor, constant: 12),
            mainStack.trailingAnchor.constraint(equalTo: inspectorBar.trailingAnchor, constant: -12),
            widthLabel.widthAnchor.constraint(equalToConstant: 46),
            heightLabel.widthAnchor.constraint(equalToConstant: 46)
        ])

        updateInspectorSelection()
    }

    private func styleMiniBtn(_ btn: UIButton, title: String, bg: UIColor, action: Selector) {
        btn.setTitle(title, for: .normal)
        btn.setTitleColor(UIColor.white, for: .normal)
        btn.titleLabel?.font = UIFont.systemFont(ofSize: 12, weight: .bold)
        btn.backgroundColor = bg
        btn.layer.cornerRadius = 8
        btn.contentEdgeInsets = UIEdgeInsets(top: 6, left: 10, bottom: 6, right: 10)
        btn.addTarget(self, action: action, for: .touchUpInside)
    }

    private func layoutStageAndInspector() {
        let bounds = view.bounds
        stageView.frame = bounds

        let barW = min(bounds.width - 24, 520)
        let barH: CGFloat = 124
        inspectorBar.frame = CGRect(
            x: (bounds.width - barW) * 0.5,
            y: 12,
            width: barW,
            height: barH
        )

        // Preview phone screen area cleanly between side gutters
        let leftGutter = computeSideGutter(for: .left)
        let rightGutter = computeSideGutter(for: .right)
        let availW = max(120, bounds.width - leftGutter - rightGutter)
        let availH = bounds.height

        if selectedFill {
            screenPreviewBox.frame = CGRect(x: leftGutter, y: 0, width: availW, height: availH)
        } else {
            let phoneAspect: CGFloat = 9.0 / 20.0
            let previewH = availH - 20
            let previewW = min(availW - 12, previewH * phoneAspect)
            screenPreviewBox.frame = CGRect(
                x: leftGutter + (availW - previewW) * 0.5,
                y: 10,
                width: previewW,
                height: previewH
            )
        }
    }

    private func computeSideGutter(for side: PanelSide) -> CGFloat {
        var gutter: CGFloat = 0
        if profile.controlsSide == side {
            gutter = max(gutter, profile.controlButtonWidth + 16)
        }
        if profile.navSide == side {
            gutter = max(gutter, profile.navButtonSize + 18)
        }
        return gutter
    }

    private func rebuildEditorItems() {
        buttonViews.values.forEach { $0.removeFromSuperview() }
        buttonViews.removeAll()

        for item in LayoutProfile.controlKeys {
            let v = makeDraggableButtonView(key: item.key, title: item.shortLabel, isNav: false)
            stageView.addSubview(v)
            buttonViews[item.key] = v
        }
        for nav in LayoutProfile.navKeys {
            let v = makeDraggableButtonView(key: nav.key, title: nav.symbol, isNav: true)
            stageView.addSubview(v)
            buttonViews[nav.key] = v
        }

        // Bring inspector bar above draggable buttons
        view.bringSubviewToFront(inspectorBar)
        positionButtonViews()
        updateInspectorSelection()
    }

    private func makeDraggableButtonView(key: String, title: String, isNav: Bool) -> UIView {
        let lbl = UILabel()
        lbl.text = title
        lbl.textColor = UIColor.white
        lbl.textAlignment = .center
        lbl.font = isNav ? UIFont.systemFont(ofSize: 24, weight: .bold) : UIFont.systemFont(ofSize: 11, weight: .semibold)
        lbl.adjustsFontSizeToFitWidth = true
        lbl.minimumScaleFactor = 0.65
        lbl.backgroundColor = isNav
            ? UIColor(red: 0.11, green: 0.17, blue: 0.27, alpha: 0.96)
            : UIColor(red: 0.05, green: 0.35, blue: 0.58, alpha: 0.92)
        lbl.layer.cornerRadius = isNav ? 14 : 9
        lbl.layer.masksToBounds = true
        lbl.layer.borderWidth = 1.5
        lbl.layer.borderColor = UIColor(white: 1.0, alpha: 0.25).cgColor
        lbl.isUserInteractionEnabled = true
        lbl.accessibilityIdentifier = key

        let tap = UITapGestureRecognizer(target: self, action: #selector(handleButtonTap(_:)))
        let pan = UIPanGestureRecognizer(target: self, action: #selector(handleButtonPan(_:)))
        lbl.addGestureRecognizer(tap)
        lbl.addGestureRecognizer(pan)
        return lbl
    }

    private func positionButtonViews() {
        let W = max(1, stageView.bounds.width)
        let H = max(1, stageView.bounds.height)

        for (key, viewItem) in buttonViews {
            guard let rect = profile.itemRects[key] else { continue }
            let x = min(max(0, rect.xNorm * W), max(0, W - rect.width))
            let y = min(max(0, rect.yNorm * H), max(0, H - rect.height))
            viewItem.frame = CGRect(x: x, y: y, width: rect.width, height: rect.height)

            let isNav = key.hasPrefix("nav")
            let visible = profile.isVisible(key)
            viewItem.alpha = visible ? 1.0 : 0.32
            if selectedKey == key {
                viewItem.layer.borderColor = UIColor(red: 0.22, green: 0.74, blue: 0.97, alpha: 1.0).cgColor
                viewItem.layer.borderWidth = 2.5
            } else {
                viewItem.layer.borderColor = UIColor(white: 1.0, alpha: isNav ? 0.5 : 0.22).cgColor
                viewItem.layer.borderWidth = 1.5
            }
        }
    }

    @objc private func handleButtonTap(_ gesture: UITapGestureRecognizer) {
        guard let key = gesture.view?.accessibilityIdentifier else { return }
        selectedKey = key
        positionButtonViews()
        updateInspectorSelection()
    }

    @objc private func handleButtonPan(_ gesture: UIPanGestureRecognizer) {
        guard let target = gesture.view, let key = target.accessibilityIdentifier else { return }
        selectedKey = key

        let W = max(1, stageView.bounds.width)
        let H = max(1, stageView.bounds.height)
        guard var rect = profile.itemRects[key] else { return }

        let delta = gesture.translation(in: stageView)
        gesture.setTranslation(.zero, in: stageView)

        var newX = rect.xNorm * W + delta.x
        var newY = rect.yNorm * H + delta.y

        // Keep ◀ ● ▢ strictly outside the phone screen box on left or right side rails
        if key.hasPrefix("nav") {
            let screenMinX = screenPreviewBox.frame.minX
            let screenMaxX = screenPreviewBox.frame.maxX
            let centerX = newX + rect.width * 0.5
            if centerX < stageView.bounds.midX {
                newX = min(max(0, newX), max(0, screenMinX - rect.width - 4))
            } else {
                newX = max(min(W - rect.width, newX), min(W - rect.width, screenMaxX + 4))
            }
        } else {
            newX = min(max(0, newX), max(0, W - rect.width))
        }
        newY = min(max(0, newY), max(0, H - rect.height))

        rect.xNorm = newX / W
        rect.yNorm = newY / H
        profile.itemRects[key] = rect

        if gesture.state == .ended || gesture.state == .cancelled {
            saveCurrentProfile()
        }
        positionButtonViews()
        updateInspectorSelection()
    }

    private func updateInspectorSelection() {
        guard let key = selectedKey, let rect = profile.itemRects[key] else {
            selectedTitleLabel.text = "Tap any button to drag or resize"
            widthLabel.text = "W: --"
            heightLabel.text = "H: --"
            widthSlider.isEnabled = false
            heightSlider.isEnabled = false
            toggleVisButton.isEnabled = false
            return
        }

        let isNav = key.hasPrefix("nav")
        let title = LayoutProfile.controlKeys.first(where: { $0.key == key })?.title
            ?? LayoutProfile.navKeys.first(where: { $0.key == key })?.title
            ?? key
        selectedTitleLabel.text = title
        widthSlider.isEnabled = true
        heightSlider.isEnabled = true
        widthSlider.value = Float(rect.width)
        heightSlider.value = Float(rect.height)
        widthLabel.text = "W: \(Int(rect.width))"
        heightLabel.text = "H: \(Int(rect.height))"

        toggleVisButton.isEnabled = !isNav
        toggleVisButton.alpha = isNav ? 0.45 : 1.0
        toggleVisButton.setTitle(profile.isVisible(key) ? "Hide" : "Show", for: .normal)
    }

    @objc private func sizeSliderChanged() {
        guard let key = selectedKey, var rect = profile.itemRects[key] else { return }
        rect.width = CGFloat(round(widthSlider.value))
        rect.height = CGFloat(round(heightSlider.value))
        profile.itemRects[key] = rect

        if key.hasPrefix("nav") {
            profile.navButtonSize = rect.height
        } else {
            profile.controlButtonWidth = rect.width
            profile.controlButtonHeight = rect.height
        }
        saveCurrentProfile()
        positionButtonViews()
        updateInspectorSelection()
    }

    @objc private func toggleVisibilityTapped() {
        guard let key = selectedKey, !key.hasPrefix("nav") else { return }
        profile.visibleControls[key] = !profile.isVisible(key)
        saveCurrentProfile()
        positionButtonViews()
        updateInspectorSelection()
    }

    @objc private func autoArrangeTapped() {
        profile.rebuildItemRectsFromSliders(containerSize: stageView.bounds.size)
        saveCurrentProfile()
        positionButtonViews()
        updateInspectorSelection()
    }

    @objc private func profileChanged() {
        saveCurrentProfile()
        selectedLandscape = oriSeg.selectedSegmentIndex == 1
        selectedFill = modeSeg.selectedSegmentIndex == 1
        profile = CustomizationStore.shared.load(isLandscape: selectedLandscape, isFill: selectedFill)
        selectedKey = nil
        layoutStageAndInspector()
        rebuildEditorItems()
    }

    @objc private func copyToTapped() {
        saveCurrentProfile()
        let picker = CopyModesViewController(
            sourceLandscape: selectedLandscape,
            sourceFill: selectedFill,
            sourceProfile: profile
        ) { [weak self] in
            self?.onChanged?()
        }
        picker.modalPresentationStyle = .overFullScreen
        present(picker, animated: true, completion: nil)
    }

    @objc private func saveDoneTapped() {
        saveCurrentProfile()
        dismiss(animated: true, completion: nil)
    }

    private func saveCurrentProfile() {
        CustomizationStore.shared.save(profile, isLandscape: selectedLandscape, isFill: selectedFill)
        onChanged?()
    }
}

final class CopyModesViewController: UIViewController {
    private let sourceLandscape: Bool
    private let sourceFill: Bool
    private let sourceProfile: LayoutProfile
    private let onCopied: () -> Void
    private var checks: [Int: UISwitch] = [:]

    init(sourceLandscape: Bool, sourceFill: Bool, sourceProfile: LayoutProfile, onCopied: @escaping () -> Void) {
        self.sourceLandscape = sourceLandscape
        self.sourceFill = sourceFill
        self.sourceProfile = sourceProfile
        self.onCopied = onCopied
        super.init(nibName: nil, bundle: nil)
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = UIColor(white: 0.0, alpha: 0.72)

        let card = UIView()
        card.backgroundColor = UIColor(red: 0.067, green: 0.094, blue: 0.153, alpha: 1.0)
        card.layer.cornerRadius = 18
        card.layer.borderWidth = 1
        card.layer.borderColor = UIColor(white: 1.0, alpha: 0.2).cgColor
        card.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(card)

        let stack = UIStackView()
        stack.axis = .vertical
        stack.spacing = 12
        stack.translatesAutoresizingMaskIntoConstraints = false
        card.addSubview(stack)

        let titleLbl = UILabel()
        titleLbl.text = "Copy This Layout To Selected Modes"
        titleLbl.font = UIFont.systemFont(ofSize: 17, weight: .bold)
        titleLbl.textColor = UIColor.white
        stack.addArrangedSubview(titleLbl)

        for (idx, mode) in LayoutProfile.allModes.enumerated() {
            let isCurrent = (mode.isLandscape == sourceLandscape && mode.isFill == sourceFill)
            let row = UIView()
            let lbl = UILabel()
            lbl.text = isCurrent ? "\(mode.title) (Current)" : mode.title
            lbl.textColor = isCurrent ? UIColor(red: 0.58, green: 0.64, blue: 0.72, alpha: 1.0) : UIColor.white
            lbl.font = UIFont.systemFont(ofSize: 15, weight: .medium)
            let sw = UISwitch()
            sw.isOn = !isCurrent
            sw.isEnabled = !isCurrent
            sw.onTintColor = UIColor(red: 0.22, green: 0.74, blue: 0.97, alpha: 1.0)
            checks[idx] = sw

            lbl.translatesAutoresizingMaskIntoConstraints = false
            sw.translatesAutoresizingMaskIntoConstraints = false
            row.addSubview(lbl)
            row.addSubview(sw)
            NSLayoutConstraint.activate([
                row.heightAnchor.constraint(equalToConstant: 36),
                lbl.leadingAnchor.constraint(equalTo: row.leadingAnchor),
                lbl.centerYAnchor.constraint(equalTo: row.centerYAnchor),
                sw.trailingAnchor.constraint(equalTo: row.trailingAnchor),
                sw.centerYAnchor.constraint(equalTo: row.centerYAnchor)
            ])
            stack.addArrangedSubview(row)
        }

        let cancelBtn = UIButton(type: .system)
        cancelBtn.setTitle("Cancel", for: .normal)
        cancelBtn.setTitleColor(UIColor.white, for: .normal)
        cancelBtn.backgroundColor = UIColor(red: 0.14, green: 0.18, blue: 0.26, alpha: 1.0)
        cancelBtn.layer.cornerRadius = 10
        cancelBtn.addTarget(self, action: #selector(cancelTapped), for: .touchUpInside)

        let applyBtn = UIButton(type: .system)
        applyBtn.setTitle("Copy Selected", for: .normal)
        applyBtn.setTitleColor(UIColor(red: 0.03, green: 0.18, blue: 0.29, alpha: 1.0), for: .normal)
        applyBtn.titleLabel?.font = UIFont.systemFont(ofSize: 15, weight: .bold)
        applyBtn.backgroundColor = UIColor(red: 0.22, green: 0.74, blue: 0.97, alpha: 1.0)
        applyBtn.layer.cornerRadius = 10
        applyBtn.addTarget(self, action: #selector(applyTapped), for: .touchUpInside)

        let btnRow = UIStackView(arrangedSubviews: [cancelBtn, applyBtn])
        btnRow.axis = .horizontal
        btnRow.spacing = 10
        btnRow.distribution = .fillEqually
        btnRow.heightAnchor.constraint(equalToConstant: 42).isActive = true
        stack.addArrangedSubview(btnRow)

        NSLayoutConstraint.activate([
            card.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            card.centerYAnchor.constraint(equalTo: view.centerYAnchor),
            card.widthAnchor.constraint(equalToConstant: 340),
            stack.topAnchor.constraint(equalTo: card.topAnchor, constant: 18),
            stack.bottomAnchor.constraint(equalTo: card.bottomAnchor, constant: -18),
            stack.leadingAnchor.constraint(equalTo: card.leadingAnchor, constant: 18),
            stack.trailingAnchor.constraint(equalTo: card.trailingAnchor, constant: -18)
        ])
    }

    @objc private func cancelTapped() {
        dismiss(animated: true, completion: nil)
    }

    @objc private func applyTapped() {
        var targets: [(isLandscape: Bool, isFill: Bool)] = []
        for (idx, sw) in checks where sw.isEnabled && sw.isOn {
            let mode = LayoutProfile.allModes[idx]
            targets.append((isLandscape: mode.isLandscape, isFill: mode.isFill))
        }
        CustomizationStore.shared.copy(sourceProfile, toTargets: targets)
        onCopied()
        dismiss(animated: true, completion: nil)
    }
}
