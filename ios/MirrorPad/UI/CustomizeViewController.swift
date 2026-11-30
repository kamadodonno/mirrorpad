import UIKit

final class CustomizeViewController: UIViewController {

    var onChanged: (() -> Void)?

    private var selectedLandscape: Bool
    private var selectedFill: Bool
    private var currentProfile: LayoutProfile

    private let oriSegment = UISegmentedControl(items: ["Portrait", "Landscape"])
    private let modeSegment = UISegmentedControl(items: ["Fit Mode", "Fill Mode"])
    private let scrollView = UIScrollView()
    private let contentStack = UIStackView()

    private let btnHeightLabel = UILabel()
    private let btnHeightSlider = UISlider()
    private let btnWidthLabel = UILabel()
    private let btnWidthSlider = UISlider()
    private let navSizeLabel = UILabel()
    private let navSizeSlider = UISlider()
    private let sensLabel = UILabel()
    private let sensSlider = UISlider()

    private let ctrlSideSeg = UISegmentedControl(items: ["Left Side", "Right Side"])
    private let ctrlPosLabel = UILabel()
    private let ctrlPosSlider = UISlider()

    private let navSideSeg = UISegmentedControl(items: ["Left Side", "Right Side"])
    private let navPosLabel = UILabel()
    private let navPosSlider = UISlider()

    private var visibilitySwitches: [String: UISwitch] = [:]

    init(initialLandscape: Bool = false, initialFill: Bool = false) {
        self.selectedLandscape = initialLandscape
        self.selectedFill = initialFill
        self.currentProfile = CustomizationStore.shared.load(
            isLandscape: initialLandscape,
            isFill: initialFill
        )
        super.init(nibName: nil, bundle: nil)
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override var preferredStatusBarStyle: UIStatusBarStyle {
        return .lightContent
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        setupUI()
        loadSelectedProfileIntoUI()
    }

    private func setupUI() {
        view.backgroundColor = UIColor(red: 0.043, green: 0.067, blue: 0.125, alpha: 1.0)

        let headerBar = UIView()
        headerBar.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(headerBar)

        let titleLbl = UILabel()
        titleLbl.text = "Customize Controls & Touch"
        titleLbl.font = UIFont.systemFont(ofSize: 22, weight: .bold)
        titleLbl.textColor = UIColor.white
        titleLbl.translatesAutoresizingMaskIntoConstraints = false
        headerBar.addSubview(titleLbl)

        let doneBtn = UIButton(type: .system)
        doneBtn.setTitle("Done", for: .normal)
        doneBtn.setTitleColor(UIColor(red: 0.03, green: 0.18, blue: 0.29, alpha: 1.0), for: .normal)
        doneBtn.titleLabel?.font = UIFont.systemFont(ofSize: 15, weight: .bold)
        doneBtn.backgroundColor = UIColor(red: 0.22, green: 0.74, blue: 0.97, alpha: 1.0)
        doneBtn.layer.cornerRadius = 10
        doneBtn.contentEdgeInsets = UIEdgeInsets(top: 8, left: 16, bottom: 8, right: 16)
        doneBtn.addTarget(self, action: #selector(doneTapped), for: .touchUpInside)
        doneBtn.translatesAutoresizingMaskIntoConstraints = false
        headerBar.addSubview(doneBtn)

        oriSegment.selectedSegmentIndex = selectedLandscape ? 1 : 0
        oriSegment.tintColor = UIColor(red: 0.22, green: 0.74, blue: 0.97, alpha: 1.0)
        oriSegment.addTarget(self, action: #selector(profileSelectorChanged), for: .valueChanged)

        modeSegment.selectedSegmentIndex = selectedFill ? 1 : 0
        modeSegment.tintColor = UIColor(red: 0.22, green: 0.74, blue: 0.97, alpha: 1.0)
        modeSegment.addTarget(self, action: #selector(profileSelectorChanged), for: .valueChanged)

        let segStack = UIStackView(arrangedSubviews: [oriSegment, modeSegment])
        segStack.axis = .horizontal
        segStack.spacing = 10
        segStack.distribution = .fillEqually
        segStack.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(segStack)

        scrollView.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(scrollView)

        contentStack.axis = .vertical
        contentStack.spacing = 14
        contentStack.translatesAutoresizingMaskIntoConstraints = false
        scrollView.addSubview(contentStack)

        let guide = view.safeAreaLayoutGuide
        NSLayoutConstraint.activate([
            headerBar.topAnchor.constraint(equalTo: guide.topAnchor, constant: 8),
            headerBar.leadingAnchor.constraint(equalTo: guide.leadingAnchor, constant: 18),
            headerBar.trailingAnchor.constraint(equalTo: guide.trailingAnchor, constant: -18),
            headerBar.heightAnchor.constraint(equalToConstant: 44),

            titleLbl.leadingAnchor.constraint(equalTo: headerBar.leadingAnchor),
            titleLbl.centerYAnchor.constraint(equalTo: headerBar.centerYAnchor),

            doneBtn.trailingAnchor.constraint(equalTo: headerBar.trailingAnchor),
            doneBtn.centerYAnchor.constraint(equalTo: headerBar.centerYAnchor),

            segStack.topAnchor.constraint(equalTo: headerBar.bottomAnchor, constant: 10),
            segStack.leadingAnchor.constraint(equalTo: headerBar.leadingAnchor),
            segStack.trailingAnchor.constraint(equalTo: headerBar.trailingAnchor),
            segStack.heightAnchor.constraint(equalToConstant: 34),

            scrollView.topAnchor.constraint(equalTo: segStack.bottomAnchor, constant: 12),
            scrollView.leadingAnchor.constraint(equalTo: guide.leadingAnchor),
            scrollView.trailingAnchor.constraint(equalTo: guide.trailingAnchor),
            scrollView.bottomAnchor.constraint(equalTo: guide.bottomAnchor),

            contentStack.topAnchor.constraint(equalTo: scrollView.topAnchor, constant: 4),
            contentStack.leadingAnchor.constraint(equalTo: scrollView.leadingAnchor, constant: 18),
            contentStack.trailingAnchor.constraint(equalTo: scrollView.trailingAnchor, constant: -18),
            contentStack.bottomAnchor.constraint(equalTo: scrollView.bottomAnchor, constant: -24),
            contentStack.widthAnchor.constraint(equalTo: scrollView.widthAnchor, constant: -36)
        ])

        buildSections()
    }

    private func buildSections() {
        // Section 0: BGMI / Free Fire Visual Drag-and-Drop Editor
        let visualBtn = UIButton(type: .system)
        visualBtn.setTitle("Open Visual Drag & Drop Editor (BGMI Style)", for: .normal)
        visualBtn.setTitleColor(UIColor(red: 0.03, green: 0.18, blue: 0.29, alpha: 1.0), for: .normal)
        visualBtn.titleLabel?.font = UIFont.systemFont(ofSize: 15, weight: .bold)
        visualBtn.backgroundColor = UIColor(red: 0.22, green: 0.74, blue: 0.97, alpha: 1.0)
        visualBtn.layer.cornerRadius = 12
        visualBtn.heightAnchor.constraint(equalToConstant: 46).isActive = true
        visualBtn.addTarget(self, action: #selector(openVisualEditorTapped), for: .touchUpInside)
        contentStack.addArrangedSubview(visualBtn)

        // Section 1: Sizes & Sensitivity
        let sizeCard = makeCard(title: "Sizes & Touch Sensitivity")
        configureSlider(btnHeightSlider, min: 22, max: 56, action: #selector(sliderChanged))
        configureSlider(btnWidthSlider, min: 80, max: 190, action: #selector(sliderChanged))
        configureSlider(navSizeSlider, min: 44, max: 96, action: #selector(sliderChanged))
        configureSlider(sensSlider, min: 0.5, max: 2.0, action: #selector(sliderChanged))

        sizeCard.stack.addArrangedSubview(makeSliderBlock(label: btnHeightLabel, slider: btnHeightSlider))
        sizeCard.stack.addArrangedSubview(makeSliderBlock(label: btnWidthLabel, slider: btnWidthSlider))
        sizeCard.stack.addArrangedSubview(makeSliderBlock(label: navSizeLabel, slider: navSizeSlider))
        sizeCard.stack.addArrangedSubview(makeSliderBlock(label: sensLabel, slider: sensSlider))
        contentStack.addArrangedSubview(sizeCard.container)

        // Section 2: Positions
        let posCard = makeCard(title: "Side & Vertical Positions")
        ctrlSideSeg.tintColor = UIColor(red: 0.22, green: 0.74, blue: 0.97, alpha: 1.0)
        ctrlSideSeg.addTarget(self, action: #selector(segmentOrSliderChanged), for: .valueChanged)
        configureSlider(ctrlPosSlider, min: 0, max: 1, action: #selector(sliderChanged))

        navSideSeg.tintColor = UIColor(red: 0.22, green: 0.74, blue: 0.97, alpha: 1.0)
        navSideSeg.addTarget(self, action: #selector(segmentOrSliderChanged), for: .valueChanged)
        configureSlider(navPosSlider, min: 0, max: 1, action: #selector(sliderChanged))

        posCard.stack.addArrangedSubview(makeLabeledSegment("Control Panel Side", seg: ctrlSideSeg))
        posCard.stack.addArrangedSubview(makeSliderBlock(label: ctrlPosLabel, slider: ctrlPosSlider))
        posCard.stack.addArrangedSubview(makeLabeledSegment("Nav Buttons (◀ ● ▢) Side", seg: navSideSeg))
        posCard.stack.addArrangedSubview(makeSliderBlock(label: navPosLabel, slider: navPosSlider))
        contentStack.addArrangedSubview(posCard.container)

        // Section 3: Visible Buttons
        let visCard = makeCard(title: "Visible Control Buttons")
        let note = UILabel()
        note.text = "◀ Back, ● Home, and ▢ Apps always remain visible in the side area and never overlap the screen."
        note.font = UIFont.systemFont(ofSize: 12)
        note.textColor = UIColor(red: 0.58, green: 0.64, blue: 0.72, alpha: 1.0)
        note.numberOfLines = 0
        visCard.stack.addArrangedSubview(note)

        for item in LayoutProfile.controlKeys {
            let row = UIView()
            let lbl = UILabel()
            lbl.text = item.title
            lbl.textColor = UIColor.white
            lbl.font = UIFont.systemFont(ofSize: 14, weight: .medium)
            let sw = UISwitch()
            sw.onTintColor = UIColor(red: 0.22, green: 0.74, blue: 0.97, alpha: 1.0)
            sw.addTarget(self, action: #selector(visibilitySwitchChanged), for: .valueChanged)
            visibilitySwitches[item.key] = sw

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
            visCard.stack.addArrangedSubview(row)
        }
        contentStack.addArrangedSubview(visCard.container)

        // Section 4: Actions
        let applyAllBtn = UIButton(type: .system)
        applyAllBtn.setTitle("Copy Layout to Selected Modes...", for: .normal)
        applyAllBtn.setTitleColor(UIColor.white, for: .normal)
        applyAllBtn.titleLabel?.font = UIFont.systemFont(ofSize: 14, weight: .semibold)
        applyAllBtn.backgroundColor = UIColor(red: 0.118, green: 0.161, blue: 0.231, alpha: 1.0)
        applyAllBtn.layer.cornerRadius = 12
        applyAllBtn.heightAnchor.constraint(equalToConstant: 44).isActive = true
        applyAllBtn.addTarget(self, action: #selector(copyToAllTapped), for: .touchUpInside)

        let resetBtn = UIButton(type: .system)
        resetBtn.setTitle("Reset This Profile to Default", for: .normal)
        resetBtn.setTitleColor(UIColor(red: 0.97, green: 0.44, blue: 0.44, alpha: 1.0), for: .normal)
        resetBtn.titleLabel?.font = UIFont.systemFont(ofSize: 14, weight: .semibold)
        resetBtn.backgroundColor = UIColor(red: 0.118, green: 0.161, blue: 0.231, alpha: 1.0)
        resetBtn.layer.cornerRadius = 12
        resetBtn.heightAnchor.constraint(equalToConstant: 44).isActive = true
        resetBtn.addTarget(self, action: #selector(resetTapped), for: .touchUpInside)

        contentStack.addArrangedSubview(applyAllBtn)
        contentStack.addArrangedSubview(resetBtn)
    }

    private func makeCard(title: String) -> (container: UIView, stack: UIStackView) {
        let card = UIView()
        card.backgroundColor = UIColor(red: 0.067, green: 0.094, blue: 0.153, alpha: 1.0)
        card.layer.cornerRadius = 16
        card.layer.borderWidth = 1
        card.layer.borderColor = UIColor(white: 1.0, alpha: 0.1).cgColor

        let stack = UIStackView()
        stack.axis = .vertical
        stack.spacing = 10
        stack.translatesAutoresizingMaskIntoConstraints = false
        card.addSubview(stack)

        let header = UILabel()
        header.text = title
        header.font = UIFont.systemFont(ofSize: 16, weight: .bold)
        header.textColor = UIColor(red: 0.22, green: 0.74, blue: 0.97, alpha: 1.0)
        stack.addArrangedSubview(header)

        NSLayoutConstraint.activate([
            stack.topAnchor.constraint(equalTo: card.topAnchor, constant: 14),
            stack.bottomAnchor.constraint(equalTo: card.bottomAnchor, constant: -14),
            stack.leadingAnchor.constraint(equalTo: card.leadingAnchor, constant: 14),
            stack.trailingAnchor.constraint(equalTo: card.trailingAnchor, constant: -14)
        ])
        return (card, stack)
    }

    private func configureSlider(_ slider: UISlider, min: Float, max: Float, action: Selector) {
        slider.minimumValue = min
        slider.maximumValue = max
        slider.tintColor = UIColor(red: 0.22, green: 0.74, blue: 0.97, alpha: 1.0)
        slider.addTarget(self, action: action, for: .valueChanged)
    }

    private func makeSliderBlock(label: UILabel, slider: UISlider) -> UIView {
        label.font = UIFont.systemFont(ofSize: 13, weight: .medium)
        label.textColor = UIColor.white
        let stack = UIStackView(arrangedSubviews: [label, slider])
        stack.axis = .vertical
        stack.spacing = 4
        return stack
    }

    private func makeLabeledSegment(_ title: String, seg: UISegmentedControl) -> UIView {
        let lbl = UILabel()
        lbl.text = title
        lbl.font = UIFont.systemFont(ofSize: 13, weight: .medium)
        lbl.textColor = UIColor.white
        let stack = UIStackView(arrangedSubviews: [lbl, seg])
        stack.axis = .vertical
        stack.spacing = 6
        return stack
    }

    private func loadSelectedProfileIntoUI() {
        currentProfile = CustomizationStore.shared.load(
            isLandscape: selectedLandscape,
            isFill: selectedFill
        )
        btnHeightSlider.value = Float(currentProfile.controlButtonHeight)
        btnWidthSlider.value = Float(currentProfile.controlButtonWidth)
        navSizeSlider.value = Float(currentProfile.navButtonSize)
        sensSlider.value = Float(currentProfile.touchSensitivity)
        ctrlSideSeg.selectedSegmentIndex = currentProfile.controlsSide == .left ? 0 : 1
        ctrlPosSlider.value = Float(currentProfile.controlsVerticalRatio)
        navSideSeg.selectedSegmentIndex = currentProfile.navSide == .left ? 0 : 1
        navPosSlider.value = Float(currentProfile.navVerticalRatio)

        for (k, sw) in visibilitySwitches {
            sw.isOn = currentProfile.isVisible(k)
        }
        refreshLabels()
    }

    private func refreshLabels() {
        btnHeightLabel.text = "Control Button Height: \(Int(currentProfile.controlButtonHeight)) pt"
        btnWidthLabel.text = "Control Panel Width: \(Int(currentProfile.controlButtonWidth)) pt"
        navSizeLabel.text = "Nav Buttons (◀ ● ▢) Size: \(Int(currentProfile.navButtonSize)) pt"
        sensLabel.text = String(format: "Touch Sensitivity: %.1f×", currentProfile.touchSensitivity)
        ctrlPosLabel.text = "Control Panel Vertical Position: \(Int(currentProfile.controlsVerticalRatio * 100))%"
        navPosLabel.text = "Nav Buttons Vertical Position: \(Int(currentProfile.navVerticalRatio * 100))%"
    }

    private func saveFromUI() {
        currentProfile.controlButtonHeight = CGFloat(round(btnHeightSlider.value))
        currentProfile.controlButtonWidth = CGFloat(round(btnWidthSlider.value))
        currentProfile.navButtonSize = CGFloat(round(navSizeSlider.value))
        currentProfile.touchSensitivity = CGFloat((sensSlider.value * 10).rounded() / 10.0)
        currentProfile.controlsSide = ctrlSideSeg.selectedSegmentIndex == 0 ? .left : .right
        currentProfile.controlsVerticalRatio = CGFloat(ctrlPosSlider.value)
        currentProfile.navSide = navSideSeg.selectedSegmentIndex == 0 ? .left : .right
        currentProfile.navVerticalRatio = CGFloat(navPosSlider.value)
        for (k, sw) in visibilitySwitches {
            currentProfile.visibleControls[k] = sw.isOn
        }
        let refSize = selectedLandscape ? CGSize(width: 1024, height: 768) : CGSize(width: 768, height: 1024)
        currentProfile.rebuildItemRectsFromSliders(containerSize: refSize)
        refreshLabels()
        CustomizationStore.shared.save(currentProfile, isLandscape: selectedLandscape, isFill: selectedFill)
        onChanged?()
    }

    @objc private func openVisualEditorTapped() {
        saveFromUI()
        let vc = VisualLayoutEditorViewController(
            initialLandscape: selectedLandscape,
            initialFill: selectedFill
        )
        vc.modalPresentationStyle = .fullScreen
        vc.onChanged = { [weak self] in
            self?.loadSelectedProfileIntoUI()
            self?.onChanged?()
        }
        present(vc, animated: true, completion: nil)
    }

    @objc private func profileSelectorChanged() {
        selectedLandscape = oriSegment.selectedSegmentIndex == 1
        selectedFill = modeSegment.selectedSegmentIndex == 1
        loadSelectedProfileIntoUI()
    }

    @objc private func sliderChanged() {
        saveFromUI()
    }

    @objc private func segmentOrSliderChanged() {
        saveFromUI()
    }

    @objc private func visibilitySwitchChanged() {
        saveFromUI()
    }

    @objc private func copyToAllTapped() {
        saveFromUI()
        let picker = CopyModesViewController(
            sourceLandscape: selectedLandscape,
            sourceFill: selectedFill,
            sourceProfile: currentProfile
        ) { [weak self] in
            self?.onChanged?()
        }
        picker.modalPresentationStyle = .overFullScreen
        present(picker, animated: true, completion: nil)
    }

    @objc private func resetTapped() {
        currentProfile = CustomizationStore.shared.reset(isLandscape: selectedLandscape, isFill: selectedFill)
        loadSelectedProfileIntoUI()
        onChanged?()
    }

    @objc private func doneTapped() {
        saveFromUI()
        dismiss(animated: true, completion: nil)
    }
}
