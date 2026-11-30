import UIKit

final class StreamViewController: UIViewController {

    private let host: String
    private let port: UInt16

    private let videoView = H264VideoDecoderView()
    private let audioPlayer = PCMAudioPlayer()
    private let connection = MirrorConnection()

    private let statusOverlay = UILabel()
    private let bannerButton = UIButton(type: .system)
    private var bannerHideTimer: Timer?

    private let leftRail = UIView()
    private let rightRail = UIView()
    private let controlsScroll = UIScrollView()
    private let controlsStack = UIStackView()
    private let navStack = UIStackView()
    private let showControlsButton = UIButton(type: .system)

    // Optional control buttons
    private let controlBtn = UIButton(type: .system)
    private let multiTouchBtn = UIButton(type: .system)
    private let audioBtn = UIButton(type: .system)
    private let keepAwakeBtn = UIButton(type: .system)
    private let rotateBtn = UIButton(type: .system)
    private let bannersBtn = UIButton(type: .system)
    private let notifyShadeBtn = UIButton(type: .system)
    private let volRow = UIStackView()
    private let volDownBtn = UIButton(type: .system)
    private let volUpBtn = UIButton(type: .system)
    private let expand43Btn = UIButton(type: .system)
    private let fitFillBtn = UIButton(type: .system)
    private let customizeBtn = UIButton(type: .system)
    private let hideBtn = UIButton(type: .system)
    private let disconnectBtn = UIButton(type: .system)

    // Always-visible icon-only navigation buttons (Triangle, Circle, Square)
    private let navBackBtn = UIButton(type: .system)
    private let navHomeBtn = UIButton(type: .system)
    private let navAppsBtn = UIButton(type: .system)

    // Stream state
    private var localControlEnabled = true
    private var serverControlEnabled = true
    private var multiTouchEnabled = true
    private var audioStreamEnabled = true
    private var keepAwakeEnabled = false
    private var showBannersEnabled = true
    private var serverNotifyBannerEnabled = true
    private var expand43Enabled = false
    private var canExpand43 = false
    private var canRotatePhone = false
    private var controlsHidden = false

    // Multi-touch pointer tracking
    private var activeTouchIds: [UITouch: UInt8] = [:]
    private var touchAnchors: [UInt8: CGPoint] = [:]

    // Stored size constraints for smooth dynamic resizing
    private var controlHeightConstraints: [String: NSLayoutConstraint] = [:]
    private var navSizeConstraints: [(w: NSLayoutConstraint, h: NSLayoutConstraint)] = []

    init(host: String, port: UInt16) {
        self.host = host
        self.port = port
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
        UIApplication.shared.isIdleTimerDisabled = true
        view.isMultipleTouchEnabled = true
        setupUI()
        connection.delegate = self
        connection.connect(host: host, port: port)
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        applyProfileLayout()
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        UIApplication.shared.isIdleTimerDisabled = false
        bannerHideTimer?.invalidate()
    }

    deinit {
        connection.disconnect()
        audioPlayer.stop()
    }

    private func activeProfile() -> LayoutProfile {
        let isLand = view.bounds.width > view.bounds.height
        return CustomizationStore.shared.load(isLandscape: isLand, isFill: videoView.isAspectFill)
    }

    private func setupUI() {
        view.backgroundColor = UIColor.black

        videoView.onFrameRendered = { [weak self] count in
            if count == 1 || count % 60 == 0 {
                self?.statusOverlay.isHidden = true
            }
        }
        videoView.onDecoderError = { [weak self] msg in
            self?.statusOverlay.isHidden = false
            self?.statusOverlay.text = "Decoder: \(msg)"
        }
        view.addSubview(videoView)

        leftRail.backgroundColor = UIColor.black
        rightRail.backgroundColor = UIColor.black
        view.addSubview(leftRail)
        view.addSubview(rightRail)

        controlsScroll.showsVerticalScrollIndicator = false
        controlsScroll.alwaysBounceVertical = false

        controlsStack.axis = .vertical
        controlsStack.spacing = 6
        controlsStack.alignment = .fill
        controlsScroll.addSubview(controlsStack)

        stylePanelButton(controlBtn, title: "Ctrl: ON", active: true, action: #selector(toggleControlTapped))
        stylePanelButton(multiTouchBtn, title: "Multi: ON", active: true, action: #selector(toggleMultiTouchTapped))
        stylePanelButton(audioBtn, title: "Audio: ON", active: true, action: #selector(toggleAudioTapped))
        stylePanelButton(keepAwakeBtn, title: "Awake: OFF", active: false, action: #selector(toggleKeepAwakeTapped))
        stylePanelButton(rotateBtn, title: "Rotate", active: false, action: #selector(rotatePhoneTapped))
        stylePanelButton(bannersBtn, title: "Banners: ON", active: true, action: #selector(toggleBannersTapped))
        stylePanelButton(notifyShadeBtn, title: "Notify", active: false, action: #selector(notificationsShadeTapped))
        stylePanelButton(volDownBtn, title: "V−", active: false, action: #selector(volDownTapped))
        stylePanelButton(volUpBtn, title: "V+", active: false, action: #selector(volUpTapped))
        stylePanelButton(expand43Btn, title: "4:3: OFF", active: false, action: #selector(toggleExpand43Tapped))
        stylePanelButton(fitFillBtn, title: "Mode: Fit", active: false, action: #selector(toggleFitFillTapped))
        stylePanelButton(customizeBtn, title: "Customize", active: false, action: #selector(openCustomizeTapped))
        stylePanelButton(hideBtn, title: "Hide Ctrls", active: false, action: #selector(toggleControlsHiddenTapped))
        stylePanelButton(disconnectBtn, title: "Exit", active: false, danger: true, action: #selector(disconnectTapped))

        volRow.axis = .horizontal
        volRow.spacing = 6
        volRow.distribution = .fillEqually
        volRow.addArrangedSubview(volDownBtn)
        volRow.addArrangedSubview(volUpBtn)

        [
            ("control", controlBtn), ("multiTouch", multiTouchBtn), ("audio", audioBtn),
            ("keepAwake", keepAwakeBtn), ("rotate", rotateBtn), ("banners", bannersBtn),
            ("notifyShade", notifyShadeBtn), ("volume", volRow), ("expand43", expand43Btn),
            ("fitFill", fitFillBtn), ("customize", customizeBtn), ("hideControls", hideBtn),
            ("disconnect", disconnectBtn)
        ].forEach { key, item in
            controlsStack.addArrangedSubview(item)
            let hc = item.heightAnchor.constraint(equalToConstant: 30)
            hc.isActive = true
            controlHeightConstraints[key] = hc
        }

        showControlsButton.setTitle("Ctrls", for: .normal)
        showControlsButton.setTitleColor(UIColor.white, for: .normal)
        showControlsButton.titleLabel?.font = UIFont.systemFont(ofSize: 11, weight: .bold)
        showControlsButton.backgroundColor = UIColor(red: 0.08, green: 0.14, blue: 0.24, alpha: 0.9)
        showControlsButton.layer.cornerRadius = 12
        showControlsButton.layer.borderWidth = 1
        showControlsButton.layer.borderColor = UIColor(white: 1.0, alpha: 0.24).cgColor
        showControlsButton.addTarget(self, action: #selector(toggleControlsHiddenTapped), for: .touchUpInside)
        view.addSubview(showControlsButton)

        // Icon-only always-visible nav buttons: Triangle (Back), Circle (Home), Square (Apps)
        styleNavIconButton(navAppsBtn, symbol: "▢", action: #selector(recentsTapped))
        styleNavIconButton(navHomeBtn, symbol: "●", action: #selector(homeTapped))
        styleNavIconButton(navBackBtn, symbol: "◀", action: #selector(backTapped))

        navStack.axis = .vertical
        navStack.spacing = 10
        navStack.alignment = .center
        [navAppsBtn, navHomeBtn, navBackBtn].forEach { nb in
            navStack.addArrangedSubview(nb)
            nb.translatesAutoresizingMaskIntoConstraints = false
            let wc = nb.widthAnchor.constraint(equalToConstant: 56)
            let hc = nb.heightAnchor.constraint(equalToConstant: 56)
            wc.isActive = true
            hc.isActive = true
            navSizeConstraints.append((w: wc, h: hc))
        }

        statusOverlay.translatesAutoresizingMaskIntoConstraints = false
        statusOverlay.text = "Connecting to \(host):\(port)..."
        statusOverlay.textColor = UIColor.white
        statusOverlay.font = UIFont.systemFont(ofSize: 15, weight: .semibold)
        statusOverlay.backgroundColor = UIColor(white: 0.0, alpha: 0.78)
        statusOverlay.textAlignment = .center
        statusOverlay.numberOfLines = 2
        statusOverlay.layer.cornerRadius = 12
        statusOverlay.layer.masksToBounds = true
        view.addSubview(statusOverlay)

        bannerButton.isHidden = true
        bannerButton.setTitleColor(UIColor.white, for: .normal)
        bannerButton.titleLabel?.font = UIFont.systemFont(ofSize: 13, weight: .semibold)
        bannerButton.titleLabel?.numberOfLines = 2
        bannerButton.titleLabel?.textAlignment = .center
        bannerButton.backgroundColor = UIColor(red: 0.08, green: 0.14, blue: 0.25, alpha: 0.94)
        bannerButton.layer.cornerRadius = 16
        bannerButton.layer.borderWidth = 1
        bannerButton.layer.borderColor = UIColor(red: 0.22, green: 0.74, blue: 0.97, alpha: 0.6).cgColor
        bannerButton.contentEdgeInsets = UIEdgeInsets(top: 8, left: 14, bottom: 8, right: 14)
        bannerButton.addTarget(self, action: #selector(bannerTapped), for: .touchUpInside)
        view.addSubview(bannerButton)

        NSLayoutConstraint.activate([
            statusOverlay.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            statusOverlay.centerYAnchor.constraint(equalTo: view.centerYAnchor),
            statusOverlay.widthAnchor.constraint(lessThanOrEqualTo: view.widthAnchor, multiplier: 0.7),
            statusOverlay.widthAnchor.constraint(greaterThanOrEqualToConstant: 220),
            statusOverlay.heightAnchor.constraint(greaterThanOrEqualToConstant: 44)
        ])

        refreshAllButtons()
    }

    private func applyProfileLayout() {
        let bounds = view.bounds
        guard bounds.width > 0 && bounds.height > 0 else { return }
        let p = activeProfile()

        let btnH = max(22, min(56, p.controlButtonHeight))
        let ctrlW = max(80, min(190, p.controlButtonWidth))
        let navSz = max(44, min(96, p.navButtonSize))
        let fontSz = max(10, min(15, btnH * 0.36))

        // Map visibility flags
        let visMap: [(String, UIView)] = [
            ("control", controlBtn),
            ("multiTouch", multiTouchBtn),
            ("audio", audioBtn),
            ("keepAwake", keepAwakeBtn),
            ("rotate", rotateBtn),
            ("banners", bannersBtn),
            ("notifyShade", notifyShadeBtn),
            ("volume", volRow),
            ("expand43", expand43Btn),
            ("fitFill", fitFillBtn),
            ("customize", customizeBtn),
            ("hideControls", hideBtn),
            ("disconnect", disconnectBtn)
        ]

        var visibleCtrlCount = 0
        for (key, itemView) in visMap {
            let show = !controlsHidden && p.isVisible(key)
            itemView.isHidden = !show
            if show {
                visibleCtrlCount += 1
            }
        }

        [controlBtn, multiTouchBtn, audioBtn, keepAwakeBtn, rotateBtn, bannersBtn,
         notifyShadeBtn, volDownBtn, volUpBtn, expand43Btn, fitFillBtn, customizeBtn,
         hideBtn, disconnectBtn].forEach { b in
            b.titleLabel?.font = UIFont.systemFont(ofSize: fontSz, weight: .semibold)
            b.layer.cornerRadius = max(7, btnH * 0.3)
        }

        let navFontSz = max(18, navSz * 0.46)
        [navAppsBtn, navHomeBtn, navBackBtn].forEach { nb in
            nb.titleLabel?.font = UIFont.systemFont(ofSize: navFontSz, weight: .bold)
            nb.layer.cornerRadius = max(12, navSz * 0.28)
        }

        // Compute side rail widths so neither controls nor nav EVER overlap videoView
        let ctrlRailNeed = (controlsHidden || visibleCtrlCount == 0) ? 0 : (ctrlW + 16)
        let navRailNeed = navSz + 18

        var leftNeed: CGFloat = 0
        var rightNeed: CGFloat = 0
        if p.controlsSide == .left {
            leftNeed = max(leftNeed, ctrlRailNeed)
        } else {
            rightNeed = max(rightNeed, ctrlRailNeed)
        }
        if p.navSide == .left {
            leftNeed = max(leftNeed, navRailNeed)
        } else {
            rightNeed = max(rightNeed, navRailNeed)
        }

        // Keep minimum strip for Show button if controls are hidden on a side without nav
        if controlsHidden {
            if p.controlsSide == .left && leftNeed == 0 { leftNeed = 62 }
            if p.controlsSide == .right && rightNeed == 0 { rightNeed = 62 }
        }

        leftRail.frame = CGRect(x: 0, y: 0, width: leftNeed, height: bounds.height)
        rightRail.frame = CGRect(x: bounds.width - rightNeed, y: 0, width: rightNeed, height: bounds.height)
        videoView.frame = CGRect(
            x: leftNeed,
            y: 0,
            width: max(80, bounds.width - leftNeed - rightNeed),
            height: bounds.height
        )

        // Attach controlsScroll & navStack to their selected rails
        let ctrlHost = p.controlsSide == .left ? leftRail : rightRail
        if controlsScroll.superview !== ctrlHost {
            controlsScroll.removeFromSuperview()
            ctrlHost.addSubview(controlsScroll)
        }
        let navHost = p.navSide == .left ? leftRail : rightRail
        if navStack.superview !== navHost {
            navStack.removeFromSuperview()
            navHost.addSubview(navStack)
        }

        // Position nav stack (Back, Home, Apps — icon-only, always visible)
        let navWidth = min(navSz + 10, max(44, navHost.bounds.width - 10))
        let navTotalH = navSz * 3 + 20
        let navAvailH = max(0, navHost.bounds.height - navTotalH - 28)
        let navY = 14 + navAvailH * min(max(p.navVerticalRatio, 0), 1)
        navStack.frame = CGRect(
            x: (navHost.bounds.width - navWidth) * 0.5,
            y: navY,
            width: navWidth,
            height: navTotalH
        )
        for pair in navSizeConstraints {
            pair.w.constant = navWidth
            pair.h.constant = navSz
        }

        // Position control buttons
        if controlsHidden || visibleCtrlCount == 0 {
            controlsScroll.isHidden = true
            showControlsButton.isHidden = false
            let sx: CGFloat = p.controlsSide == .left ? 8 : (bounds.width - 54 - 8)
            showControlsButton.frame = CGRect(x: sx, y: 12, width: 54, height: 28)
        } else {
            controlsScroll.isHidden = false
            showControlsButton.isHidden = true
            let spacing: CGFloat = 6
            let totalCtrlH = CGFloat(visibleCtrlCount) * btnH + CGFloat(max(0, visibleCtrlCount - 1)) * spacing
            let maxScrollH = bounds.height - 24
            let scrollH = min(totalCtrlH, maxScrollH)
            let availCtrlH = max(0, bounds.height - scrollH - 24)
            let ctrlY = 12 + availCtrlH * min(max(p.controlsVerticalRatio, 0), 1)
            let actualCtrlW = min(ctrlW, max(72, ctrlHost.bounds.width - 12))

            controlsScroll.frame = CGRect(
                x: (ctrlHost.bounds.width - actualCtrlW) * 0.5,
                y: ctrlY,
                width: actualCtrlW,
                height: scrollH
            )
            controlsScroll.contentSize = CGSize(width: actualCtrlW, height: totalCtrlH)
            controlsStack.frame = CGRect(x: 0, y: 0, width: actualCtrlW, height: totalCtrlH)

            for (key, _) in visMap {
                controlHeightConstraints[key]?.constant = btnH
            }
        }

        let bannerW = min(videoView.bounds.width - 20, 420)
        bannerButton.frame = CGRect(
            x: videoView.frame.minX + (videoView.bounds.width - bannerW) * 0.5,
            y: 16,
            width: max(180, bannerW),
            height: 50
        )
    }

    private func stylePanelButton(
        _ btn: UIButton,
        title: String,
        active: Bool,
        danger: Bool = false,
        action: Selector
    ) {
        btn.setTitle(title, for: .normal)
        btn.setTitleColor(UIColor.white, for: .normal)
        btn.titleLabel?.adjustsFontSizeToFitWidth = true
        btn.titleLabel?.minimumScaleFactor = 0.7
        btn.layer.borderWidth = 1
        btn.layer.borderColor = UIColor(white: 1.0, alpha: 0.14).cgColor
        btn.contentEdgeInsets = UIEdgeInsets(top: 2, left: 6, bottom: 2, right: 6)
        btn.backgroundColor = danger
            ? UIColor(red: 0.72, green: 0.15, blue: 0.15, alpha: 1.0)
            : (active
                ? UIColor(red: 0.01, green: 0.52, blue: 0.78, alpha: 1.0)
                : UIColor(red: 0.11, green: 0.15, blue: 0.22, alpha: 1.0))
        btn.addTarget(self, action: action, for: .touchUpInside)
    }

    private func styleNavIconButton(_ btn: UIButton, symbol: String, action: Selector) {
        btn.setTitle(symbol, for: .normal)
        btn.setTitleColor(UIColor.white, for: .normal)
        btn.backgroundColor = UIColor(red: 0.11, green: 0.17, blue: 0.27, alpha: 0.96)
        btn.layer.borderWidth = 1.5
        btn.layer.borderColor = UIColor(red: 0.22, green: 0.74, blue: 0.97, alpha: 0.55).cgColor
        btn.addTarget(self, action: action, for: .touchUpInside)
    }

    private func refreshAllButtons() {
        let effectiveControl = localControlEnabled && serverControlEnabled
        let activeColor = UIColor(red: 0.01, green: 0.52, blue: 0.78, alpha: 1.0)
        let offColor = UIColor(red: 0.11, green: 0.15, blue: 0.22, alpha: 1.0)
        let warnColor = UIColor(red: 0.55, green: 0.18, blue: 0.18, alpha: 1.0)
        let awakeColor = UIColor(red: 0.75, green: 0.50, blue: 0.08, alpha: 1.0)
        let phoneOffColor = UIColor(red: 0.35, green: 0.22, blue: 0.10, alpha: 1.0)

        if !serverControlEnabled {
            controlBtn.setTitle("Ctrl: Phone Off", for: .normal)
            controlBtn.backgroundColor = phoneOffColor
        } else {
            controlBtn.setTitle(localControlEnabled ? "Ctrl: ON" : "Ctrl: OFF", for: .normal)
            controlBtn.backgroundColor = localControlEnabled ? activeColor : offColor
        }

        multiTouchBtn.setTitle(multiTouchEnabled ? "Multi: ON" : "Multi: OFF", for: .normal)
        multiTouchBtn.backgroundColor = multiTouchEnabled ? activeColor : offColor
        multiTouchBtn.isEnabled = effectiveControl
        multiTouchBtn.alpha = effectiveControl ? 1.0 : 0.45

        audioBtn.setTitle(audioStreamEnabled ? "Audio: ON" : "Audio: OFF", for: .normal)
        audioBtn.backgroundColor = audioStreamEnabled ? activeColor : warnColor

        keepAwakeBtn.setTitle(keepAwakeEnabled ? "Awake: ON" : "Awake: OFF", for: .normal)
        keepAwakeBtn.backgroundColor = keepAwakeEnabled ? awakeColor : offColor

        bannersBtn.setTitle(showBannersEnabled ? "Banners: ON" : "Banners: OFF", for: .normal)
        bannersBtn.backgroundColor = showBannersEnabled ? activeColor : offColor

        if canExpand43 {
            expand43Btn.setTitle(expand43Enabled ? "4:3: ON" : "4:3: OFF", for: .normal)
            expand43Btn.backgroundColor = expand43Enabled ? activeColor : offColor
            expand43Btn.alpha = 1.0
        } else {
            expand43Btn.setTitle("4:3 (ADB)", for: .normal)
            expand43Btn.backgroundColor = offColor
            expand43Btn.alpha = 0.65
        }

        fitFillBtn.setTitle(videoView.isAspectFill ? "Mode: Fill" : "Mode: Fit", for: .normal)
        rotateBtn.alpha = canRotatePhone ? 1.0 : 0.75

        [navBackBtn, navHomeBtn, navAppsBtn, notifyShadeBtn].forEach {
            $0.isEnabled = effectiveControl
            $0.alpha = effectiveControl ? 1.0 : 0.45
        }
    }

    @objc private func toggleControlsHiddenTapped() {
        controlsHidden.toggle()
        applyProfileLayout()
    }

    @objc private func openCustomizeTapped() {
        let isLand = view.bounds.width > view.bounds.height
        let vc = CustomizeViewController(initialLandscape: isLand, initialFill: videoView.isAspectFill)
        vc.modalPresentationStyle = .fullScreen
        vc.onChanged = { [weak self] in
            self?.applyProfileLayout()
        }
        present(vc, animated: true, completion: nil)
    }

    @objc private func toggleControlTapped() {
        localControlEnabled.toggle()
        refreshAllButtons()
    }

    @objc private func toggleMultiTouchTapped() {
        multiTouchEnabled.toggle()
        if !multiTouchEnabled {
            activeTouchIds.removeAll()
            touchAnchors.removeAll()
        }
        refreshAllButtons()
    }

    @objc private func toggleAudioTapped() {
        audioStreamEnabled.toggle()
        audioPlayer.setMuted(!audioStreamEnabled)
        connection.sendSetAudioEnabled(audioStreamEnabled)
        refreshAllButtons()
    }

    @objc private func toggleKeepAwakeTapped() {
        keepAwakeEnabled.toggle()
        connection.sendSetKeepAwake(keepAwakeEnabled)
        refreshAllButtons()
    }

    @objc private func rotatePhoneTapped() {
        if !canRotatePhone {
            let alert = UIAlertController(
                title: "Allow Rotate Permission on Phone",
                message: "Open MirrorPad on your Android phone and tap 'Allow' next to Remote Rotate Permission (Modify system settings) so iPad can rotate your phone.",
                preferredStyle: .alert
            )
            alert.addAction(UIAlertAction(title: "OK", style: .default, handler: nil))
            present(alert, animated: true, completion: nil)
            return
        }
        connection.sendNav(.rotate)
    }

    @objc private func toggleBannersTapped() {
        showBannersEnabled.toggle()
        if !showBannersEnabled {
            bannerButton.isHidden = true
        }
        refreshAllButtons()
    }

    @objc private func toggleExpand43Tapped() {
        if !canExpand43 {
            let alert = UIAlertController(
                title: "4:3 Expand Not Ready",
                message: "Enable 'Expand Phone to 4:3 iPad Ratio' in the Android app first.",
                preferredStyle: .alert
            )
            alert.addAction(UIAlertAction(title: "OK", style: .default, handler: nil))
            present(alert, animated: true, completion: nil)
            return
        }
        expand43Enabled.toggle()
        connection.sendSetExpand43(expand43Enabled)
        refreshAllButtons()
    }

    @objc private func toggleFitFillTapped() {
        videoView.isAspectFill.toggle()
        refreshAllButtons()
        applyProfileLayout()
    }

    @objc private func notificationsShadeTapped() {
        connection.sendNav(.notifications)
    }

    @objc private func bannerTapped() {
        bannerButton.isHidden = true
        connection.sendNav(.notifications)
    }

    @objc private func volUpTapped() {
        connection.sendNav(.volUp)
    }

    @objc private func volDownTapped() {
        connection.sendNav(.volDown)
    }

    @objc private func backTapped() {
        connection.sendNav(.back)
    }

    @objc private func homeTapped() {
        connection.sendNav(.home)
    }

    @objc private func recentsTapped() {
        connection.sendNav(.recents)
    }

    @objc private func disconnectTapped() {
        connection.disconnect()
        audioPlayer.stop()
        dismiss(animated: true, completion: nil)
    }

    // MARK: - Multi-Touch + Touch Sensitivity Forwarding
    private func allocatePointerId() -> UInt8? {
        let used = Set(activeTouchIds.values)
        for id in UInt8(0)..<UInt8(5) {
            if !used.contains(id) {
                return id
            }
        }
        return nil
    }

    private func applySensitivity(pointerId: UInt8, rawNorm: CGPoint) -> CGPoint {
        let sens = activeProfile().touchSensitivity
        guard abs(sens - 1.0) > 0.01, let anchor = touchAnchors[pointerId] else {
            return rawNorm
        }
        let nx = min(max(anchor.x + (rawNorm.x - anchor.x) * sens, 0.0), 1.0)
        let ny = min(max(anchor.y + (rawNorm.y - anchor.y) * sens, 0.0), 1.0)
        return CGPoint(x: nx, y: ny)
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard localControlEnabled, serverControlEnabled else { return }

        for touch in touches {
            let loc = touch.location(in: videoView)
            // Ignore accidental taps on the side rails outside videoView
            guard videoView.bounds.contains(loc) else { continue }
            if !multiTouchEnabled && !activeTouchIds.isEmpty {
                continue
            }
            guard let ptrId = allocatePointerId() else { continue }
            activeTouchIds[touch] = ptrId
            let norm = videoView.normalizedPoint(for: loc)
            touchAnchors[ptrId] = norm
            connection.sendTouch(pointerId: ptrId, action: .down, xNorm: Float(norm.x), yNorm: Float(norm.y))
        }
    }

    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard localControlEnabled, serverControlEnabled else { return }
        for touch in touches {
            guard let ptrId = activeTouchIds[touch] else { continue }
            let loc = touch.location(in: videoView)
            let rawNorm = videoView.normalizedPoint(for: loc)
            let norm = applySensitivity(pointerId: ptrId, rawNorm: rawNorm)
            connection.sendTouch(pointerId: ptrId, action: .move, xNorm: Float(norm.x), yNorm: Float(norm.y))
        }
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
        for touch in touches {
            guard let ptrId = activeTouchIds.removeValue(forKey: touch) else { continue }
            let loc = touch.location(in: videoView)
            let rawNorm = videoView.normalizedPoint(for: loc)
            let norm = applySensitivity(pointerId: ptrId, rawNorm: rawNorm)
            touchAnchors.removeValue(forKey: ptrId)
            connection.sendTouch(pointerId: ptrId, action: .up, xNorm: Float(norm.x), yNorm: Float(norm.y))
        }
    }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
        for touch in touches {
            guard let ptrId = activeTouchIds.removeValue(forKey: touch) else { continue }
            let loc = touch.location(in: videoView)
            let rawNorm = videoView.normalizedPoint(for: loc)
            let norm = applySensitivity(pointerId: ptrId, rawNorm: rawNorm)
            touchAnchors.removeValue(forKey: ptrId)
            connection.sendTouch(pointerId: ptrId, action: .cancel, xNorm: Float(norm.x), yNorm: Float(norm.y))
        }
    }
}

extension StreamViewController: MirrorConnectionDelegate {

    func mirrorConnectionDidConnect() {
        statusOverlay.text = "Waiting for screen frames..."
    }

    func mirrorConnectionDidDisconnect(errorMessage: String?) {
        audioPlayer.stop()
        videoView.flush()
        activeTouchIds.removeAll()
        touchAnchors.removeAll()
        let msg = errorMessage ?? "Disconnected from phone"
        statusOverlay.isHidden = false
        statusOverlay.text = msg

        let alert = UIAlertController(title: "Stream Ended", message: msg, preferredStyle: .alert)
        alert.addAction(UIAlertAction(title: "Reconnect", style: .default) { [weak self] _ in
            guard let self = self else { return }
            self.statusOverlay.text = "Reconnecting to \(self.host)..."
            self.connection.connect(host: self.host, port: self.port)
        })
        alert.addAction(UIAlertAction(title: "Back", style: .cancel) { [weak self] _ in
            self?.dismiss(animated: true, completion: nil)
        })
        present(alert, animated: true, completion: nil)
    }

    func mirrorConnectionDidReceiveVideoConfig(width: Int, height: Int, rotation: Int, sps: Data, pps: Data) {
        DispatchQueue.main.async {
            self.statusOverlay.text = "Decoding \(width)×\(height)..."
        }
        videoView.updateConfig(width: width, height: height, sps: sps, pps: pps)
    }

    func mirrorConnectionDidReceiveVideoFrame(annexB: Data, isKeyFrame: Bool, timestampUs: Int64) {
        videoView.enqueueAnnexBFrame(annexB, timestampUs: timestampUs)
    }

    func mirrorConnectionDidReceiveAudioConfig(sampleRate: Int, channels: Int, bitsPerSample: Int, enabled: Bool) {
        DispatchQueue.main.async {
            self.audioStreamEnabled = enabled
            self.audioPlayer.configure(sampleRate: sampleRate, channels: channels, bitsPerSample: bitsPerSample)
            self.audioPlayer.setMuted(!enabled)
            self.refreshAllButtons()
        }
    }

    func mirrorConnectionDidReceiveAudioFrame(pcmData: Data) {
        audioPlayer.enqueuePCM(pcmData)
    }

    func mirrorConnectionDidReceiveServerStatus(
        audioEnabled: Bool,
        controlEnabled: Bool,
        accessibilityReady: Bool,
        expand43: Bool,
        canExpand43: Bool,
        canRotate: Bool,
        keepAwake: Bool,
        notifyBanner: Bool
    ) {
        DispatchQueue.main.async {
            self.audioStreamEnabled = audioEnabled
            self.serverControlEnabled = controlEnabled
            self.expand43Enabled = expand43
            self.canExpand43 = canExpand43
            self.canRotatePhone = canRotate
            self.keepAwakeEnabled = keepAwake
            self.serverNotifyBannerEnabled = notifyBanner
            self.audioPlayer.setMuted(!audioEnabled)
            self.refreshAllButtons()
            if !accessibilityReady && controlEnabled {
                self.statusOverlay.isHidden = false
                self.statusOverlay.text = "Enable Accessibility on Android for Touch"
            }
        }
    }

    func mirrorConnectionDidReceiveNotificationBanner(appName: String, title: String, text: String) {
        DispatchQueue.main.async {
            guard self.showBannersEnabled && self.serverNotifyBannerEnabled else { return }
            let body = [title, text].filter { !$0.isEmpty }.joined(separator: " — ")
            self.bannerButton.setTitle("\(appName): \(body)", for: .normal)
            self.bannerButton.isHidden = false
            self.bannerHideTimer?.invalidate()
            self.bannerHideTimer = Timer.scheduledTimer(withTimeInterval: 4.5, repeats: false) { [weak self] _ in
                self?.bannerButton.isHidden = true
            }
        }
    }
}
