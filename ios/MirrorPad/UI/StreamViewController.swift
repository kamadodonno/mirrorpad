import UIKit

final class StreamViewController: UIViewController {

    private let host: String
    private let port: UInt16

    private let videoView = H264VideoDecoderView()
    private let audioPlayer = PCMAudioPlayer()
    private let connection = MirrorConnection()

    private let statusOverlay = UILabel()
    private let menuToggleButton = UIButton(type: .system)

    // Side empty-space panels (used when video leaves left/right empty areas)
    private let leftPanel = UIView()
    private let rightPanel = UIView()

    // Compact floating HUD (used when side panels are hidden or in Fill / 4:3 / Landscape-in-Portrait)
    private let compactHud = UIView()
    private let compactBottomNav = UIView()

    // Notification banner pill
    private let bannerButton = UIButton(type: .system)
    private var bannerHideTimer: Timer?

    // Side panel buttons
    private let sideControlBtn = UIButton(type: .system)
    private let sideMultiTouchBtn = UIButton(type: .system)
    private let sideAudioBtn = UIButton(type: .system)
    private let sideBannerToggleBtn = UIButton(type: .system)
    private let sideNotifyShadeBtn = UIButton(type: .system)
    private let sideVolUpBtn = UIButton(type: .system)
    private let sideVolDownBtn = UIButton(type: .system)
    private let sideExpand43Btn = UIButton(type: .system)
    private let sideFitFillBtn = UIButton(type: .system)
    private let sideSwapBtn = UIButton(type: .system)
    private let sideHideBtn = UIButton(type: .system)
    private let sideExitBtn = UIButton(type: .system)

    private let navBackBtn = UIButton(type: .system)
    private let navHomeBtn = UIButton(type: .system)
    private let navAppsBtn = UIButton(type: .system)

    // Compact HUD buttons
    private let hudControlBtn = UIButton(type: .system)
    private let hudMultiTouchBtn = UIButton(type: .system)
    private let hudAudioBtn = UIButton(type: .system)
    private let hudNotifyBtn = UIButton(type: .system)
    private let hudFitFillBtn = UIButton(type: .system)
    private let hudHideBtn = UIButton(type: .system)
    private let hudExitBtn = UIButton(type: .system)

    private let compactBackBtn = UIButton(type: .system)
    private let compactHomeBtn = UIButton(type: .system)
    private let compactAppsBtn = UIButton(type: .system)

    // State toggles
    private var localControlEnabled = true
    private var serverControlEnabled = true
    private var multiTouchEnabled = true
    private var audioStreamEnabled = true
    private var showBannersEnabled = true
    private var serverNotifyBannerEnabled = true
    private var expand43Enabled = false
    private var canExpand43 = false
    private var controlsVisible = true
    private var swapSides = false

    // Multi-touch pointer tracking (up to 5 fingers)
    private var activeTouchIds: [UITouch: UInt8] = [:]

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
        layoutControlsForEmptySpace()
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

    private func setupUI() {
        view.backgroundColor = UIColor.black

        videoView.frame = view.bounds
        videoView.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        videoView.onFrameRendered = { [weak self] count in
            if count == 1 || count % 60 == 0 {
                self?.statusOverlay.isHidden = true
            }
        }
        videoView.onDecoderError = { [weak self] msg in
            self?.statusOverlay.isHidden = false
            self?.statusOverlay.text = "Decoder: \(msg)"
        }
        videoView.onVideoSizeChanged = { [weak self] _ in
            self?.layoutControlsForEmptySpace()
        }
        view.addSubview(videoView)

        // Side panels
        leftPanel.backgroundColor = UIColor.clear
        rightPanel.backgroundColor = UIColor.clear
        view.addSubview(leftPanel)
        view.addSubview(rightPanel)

        setupLeftPanelContents()
        setupRightPanelContents()
        setupCompactHud()
        setupCompactBottomNav()
        setupBannerAndStatus()

        refreshAllButtons()
        layoutControlsForEmptySpace()
    }

    private func setupLeftPanelContents() {
        stylePanelButton(sideControlBtn, title: "Control: ON", active: true, action: #selector(toggleControlTapped))
        stylePanelButton(sideMultiTouchBtn, title: "Multi-Touch: ON", active: true, action: #selector(toggleMultiTouchTapped))
        stylePanelButton(sideAudioBtn, title: "Audio: ON", active: true, action: #selector(toggleAudioTapped))
        stylePanelButton(sideBannerToggleBtn, title: "Banners: ON", active: true, action: #selector(toggleBannersTapped))
        stylePanelButton(sideNotifyShadeBtn, title: "Notifications", active: false, action: #selector(notificationsShadeTapped))
        stylePanelButton(sideVolUpBtn, title: "Vol +", active: false, action: #selector(volUpTapped))
        stylePanelButton(sideVolDownBtn, title: "Vol −", active: false, action: #selector(volDownTapped))
        stylePanelButton(sideExpand43Btn, title: "4:3 Expand: OFF", active: false, action: #selector(toggleExpand43Tapped))
        stylePanelButton(sideFitFillBtn, title: "Mode: Fit", active: false, action: #selector(toggleFitFillTapped))
        stylePanelButton(sideSwapBtn, title: "Swap Sides", active: false, action: #selector(swapSidesTapped))
        stylePanelButton(sideHideBtn, title: "Hide Panels", active: false, action: #selector(toggleControlsVisibilityTapped))
        stylePanelButton(sideExitBtn, title: "Disconnect", active: false, danger: true, action: #selector(disconnectTapped))

        let volRow = UIStackView(arrangedSubviews: [sideVolDownBtn, sideVolUpBtn])
        volRow.axis = .horizontal
        volRow.spacing = 8
        volRow.distribution = .fillEqually

        let stack = UIStackView(arrangedSubviews: [
            sideControlBtn,
            sideMultiTouchBtn,
            sideAudioBtn,
            sideBannerToggleBtn,
            sideNotifyShadeBtn,
            volRow,
            sideExpand43Btn,
            sideFitFillBtn,
            sideSwapBtn,
            sideHideBtn,
            sideExitBtn
        ])
        stack.translatesAutoresizingMaskIntoConstraints = false
        stack.axis = .vertical
        stack.spacing = 10
        stack.distribution = .fill
        leftPanel.addSubview(stack)

        NSLayoutConstraint.activate([
            stack.leadingAnchor.constraint(equalTo: leftPanel.leadingAnchor, constant: 12),
            stack.trailingAnchor.constraint(equalTo: leftPanel.trailingAnchor, constant: -12),
            stack.centerYAnchor.constraint(equalTo: leftPanel.centerYAnchor),
            stack.topAnchor.constraint(greaterThanOrEqualTo: leftPanel.topAnchor, constant: 16),
            stack.bottomAnchor.constraint(lessThanOrEqualTo: leftPanel.bottomAnchor, constant: -16)
        ])
    }

    private func setupRightPanelContents() {
        styleThumbNavButton(navBackBtn, title: "◀  Back", action: #selector(backTapped))
        styleThumbNavButton(navHomeBtn, title: "●  Home", action: #selector(homeTapped))
        styleThumbNavButton(navAppsBtn, title: "▢  Apps", action: #selector(recentsTapped))

        let hint = UILabel()
        hint.text = "NAVIGATION"
        hint.font = UIFont.systemFont(ofSize: 11, weight: .bold)
        hint.textColor = UIColor(white: 1.0, alpha: 0.45)
        hint.textAlignment = .center

        let navStack = UIStackView(arrangedSubviews: [hint, navAppsBtn, navHomeBtn, navBackBtn])
        navStack.translatesAutoresizingMaskIntoConstraints = false
        navStack.axis = .vertical
        navStack.spacing = 12
        rightPanel.addSubview(navStack)

        NSLayoutConstraint.activate([
            navStack.leadingAnchor.constraint(equalTo: rightPanel.leadingAnchor, constant: 12),
            navStack.trailingAnchor.constraint(equalTo: rightPanel.trailingAnchor, constant: -12),
            navStack.bottomAnchor.constraint(equalTo: rightPanel.bottomAnchor, constant: -24),
            navBackBtn.heightAnchor.constraint(equalToConstant: 54),
            navHomeBtn.heightAnchor.constraint(equalToConstant: 54),
            navAppsBtn.heightAnchor.constraint(equalToConstant: 54)
        ])
    }

    private func setupCompactHud() {
        compactHud.backgroundColor = UIColor(red: 0.06, green: 0.09, blue: 0.16, alpha: 0.88)
        compactHud.layer.cornerRadius = 18
        compactHud.layer.borderWidth = 1
        compactHud.layer.borderColor = UIColor(white: 1.0, alpha: 0.2).cgColor
        view.addSubview(compactHud)

        stylePillButton(hudControlBtn, title: "Control", active: true, action: #selector(toggleControlTapped))
        stylePillButton(hudMultiTouchBtn, title: "Multi", active: true, action: #selector(toggleMultiTouchTapped))
        stylePillButton(hudAudioBtn, title: "Audio", active: true, action: #selector(toggleAudioTapped))
        stylePillButton(hudNotifyBtn, title: "Notify", active: false, action: #selector(notificationsShadeTapped))
        stylePillButton(hudFitFillBtn, title: "Fit", active: false, action: #selector(toggleFitFillTapped))
        stylePillButton(hudHideBtn, title: "Hide", active: false, action: #selector(toggleControlsVisibilityTapped))
        stylePillButton(hudExitBtn, title: "Exit", active: false, danger: true, action: #selector(disconnectTapped))

        let row = UIStackView(arrangedSubviews: [
            hudControlBtn,
            hudMultiTouchBtn,
            hudAudioBtn,
            hudNotifyBtn,
            hudFitFillBtn,
            hudHideBtn,
            hudExitBtn
        ])
        row.translatesAutoresizingMaskIntoConstraints = false
        row.axis = .horizontal
        row.spacing = 6
        row.alignment = .center
        compactHud.addSubview(row)

        NSLayoutConstraint.activate([
            row.topAnchor.constraint(equalTo: compactHud.topAnchor, constant: 6),
            row.bottomAnchor.constraint(equalTo: compactHud.bottomAnchor, constant: -6),
            row.leadingAnchor.constraint(equalTo: compactHud.leadingAnchor, constant: 8),
            row.trailingAnchor.constraint(equalTo: compactHud.trailingAnchor, constant: -8)
        ])
    }

    private func setupCompactBottomNav() {
        compactBottomNav.backgroundColor = UIColor(red: 0.06, green: 0.09, blue: 0.16, alpha: 0.88)
        compactBottomNav.layer.cornerRadius = 22
        compactBottomNav.layer.borderWidth = 1
        compactBottomNav.layer.borderColor = UIColor(white: 1.0, alpha: 0.2).cgColor
        view.addSubview(compactBottomNav)

        styleThumbNavButton(compactBackBtn, title: "◀ Back", action: #selector(backTapped))
        styleThumbNavButton(compactHomeBtn, title: "● Home", action: #selector(homeTapped))
        styleThumbNavButton(compactAppsBtn, title: "▢ Apps", action: #selector(recentsTapped))

        let row = UIStackView(arrangedSubviews: [compactBackBtn, compactHomeBtn, compactAppsBtn])
        row.translatesAutoresizingMaskIntoConstraints = false
        row.axis = .horizontal
        row.spacing = 10
        row.distribution = .fillEqually
        compactBottomNav.addSubview(row)

        NSLayoutConstraint.activate([
            row.topAnchor.constraint(equalTo: compactBottomNav.topAnchor, constant: 6),
            row.bottomAnchor.constraint(equalTo: compactBottomNav.bottomAnchor, constant: -6),
            row.leadingAnchor.constraint(equalTo: compactBottomNav.leadingAnchor, constant: 10),
            row.trailingAnchor.constraint(equalTo: compactBottomNav.trailingAnchor, constant: -10),
            compactBackBtn.heightAnchor.constraint(equalToConstant: 42),
            compactHomeBtn.heightAnchor.constraint(equalToConstant: 42),
            compactAppsBtn.heightAnchor.constraint(equalToConstant: 42)
        ])
    }

    private func setupBannerAndStatus() {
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

        menuToggleButton.setTitle("Menu", for: .normal)
        menuToggleButton.setTitleColor(UIColor.white, for: .normal)
        menuToggleButton.titleLabel?.font = UIFont.systemFont(ofSize: 13, weight: .bold)
        menuToggleButton.backgroundColor = UIColor(red: 0.06, green: 0.09, blue: 0.16, alpha: 0.78)
        menuToggleButton.layer.cornerRadius = 15
        menuToggleButton.layer.borderWidth = 1
        menuToggleButton.layer.borderColor = UIColor(white: 1.0, alpha: 0.25).cgColor
        menuToggleButton.contentEdgeInsets = UIEdgeInsets(top: 6, left: 14, bottom: 6, right: 14)
        menuToggleButton.addTarget(self, action: #selector(toggleControlsVisibilityTapped), for: .touchUpInside)
        view.addSubview(menuToggleButton)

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
            statusOverlay.widthAnchor.constraint(lessThanOrEqualTo: view.widthAnchor, multiplier: 0.8),
            statusOverlay.widthAnchor.constraint(greaterThanOrEqualToConstant: 240),
            statusOverlay.heightAnchor.constraint(greaterThanOrEqualToConstant: 44)
        ])
    }

    private func layoutControlsForEmptySpace() {
        let bounds = view.bounds
        let videoRect = videoView.activeVideoRect()
        let leftEmpty = videoRect.minX
        let rightEmpty = bounds.width - videoRect.maxX
        let hasSideEmptySpace = !videoView.isAspectFill && leftEmpty >= 110 && rightEmpty >= 110

        menuToggleButton.sizeToFit()
        let menuW = max(68, menuToggleButton.bounds.width)
        menuToggleButton.frame = CGRect(x: bounds.width - menuW - 14, y: 12, width: menuW, height: 32)

        let bannerW = min(bounds.width - 32, 420)
        bannerButton.frame = CGRect(x: (bounds.width - bannerW) * 0.5, y: 52, width: bannerW, height: 50)

        if !controlsVisible {
            leftPanel.isHidden = true
            rightPanel.isHidden = true
            compactHud.isHidden = true
            compactBottomNav.isHidden = true
            menuToggleButton.isHidden = false
            menuToggleButton.setTitle("Menu", for: .normal)
            return
        }

        if hasSideEmptySpace {
            // Put controls in empty left & right areas (zero overlap with mirrored phone screen!)
            let leftFrame = CGRect(x: 0, y: 0, width: leftEmpty, height: bounds.height)
            let rightFrame = CGRect(x: videoRect.maxX, y: 0, width: rightEmpty, height: bounds.height)
            leftPanel.frame = swapSides ? rightFrame : leftFrame
            rightPanel.frame = swapSides ? leftFrame : rightFrame
            leftPanel.isHidden = false
            rightPanel.isHidden = false
            compactHud.isHidden = true
            compactBottomNav.isHidden = true
            menuToggleButton.isHidden = true
        } else {
            // No side empty space (e.g. Fill mode, 4:3 Expand, or Landscape video in Portrait iPad)
            leftPanel.isHidden = true
            rightPanel.isHidden = true
            compactHud.isHidden = false
            compactBottomNav.isHidden = false
            menuToggleButton.isHidden = false
            menuToggleButton.setTitle("Hide", for: .normal)

            let hudSize = compactHud.systemLayoutSizeFitting(UIView.layoutFittingCompressedSize)
            let hudW = min(hudSize.width, bounds.width - 104)
            compactHud.frame = CGRect(
                x: max(12, (bounds.width - hudW) * 0.5),
                y: 12,
                width: hudW,
                height: max(40, hudSize.height)
            )

            let navW = min(360, bounds.width - 28)
            compactBottomNav.frame = CGRect(
                x: (bounds.width - navW) * 0.5,
                y: bounds.height - 68,
                width: navW,
                height: 54
            )
        }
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
        btn.titleLabel?.font = UIFont.systemFont(ofSize: 13, weight: .semibold)
        btn.titleLabel?.adjustsFontSizeToFitWidth = true
        btn.titleLabel?.minimumScaleFactor = 0.75
        btn.layer.cornerRadius = 12
        btn.layer.borderWidth = 1
        btn.layer.borderColor = UIColor(white: 1.0, alpha: 0.14).cgColor
        btn.contentEdgeInsets = UIEdgeInsets(top: 10, left: 10, bottom: 10, right: 10)
        btn.backgroundColor = danger
            ? UIColor(red: 0.72, green: 0.15, blue: 0.15, alpha: 1.0)
            : (active
                ? UIColor(red: 0.01, green: 0.52, blue: 0.78, alpha: 1.0)
                : UIColor(red: 0.11, green: 0.15, blue: 0.22, alpha: 1.0))
        btn.addTarget(self, action: action, for: .touchUpInside)
    }

    private func styleThumbNavButton(_ btn: UIButton, title: String, action: Selector) {
        btn.setTitle(title, for: .normal)
        btn.setTitleColor(UIColor.white, for: .normal)
        btn.titleLabel?.font = UIFont.systemFont(ofSize: 16, weight: .bold)
        btn.backgroundColor = UIColor(red: 0.12, green: 0.18, blue: 0.28, alpha: 0.95)
        btn.layer.cornerRadius = 16
        btn.layer.borderWidth = 1
        btn.layer.borderColor = UIColor(red: 0.22, green: 0.74, blue: 0.97, alpha: 0.4).cgColor
        btn.addTarget(self, action: action, for: .touchUpInside)
    }

    private func stylePillButton(
        _ btn: UIButton,
        title: String,
        active: Bool,
        danger: Bool = false,
        action: Selector
    ) {
        btn.setTitle(title, for: .normal)
        btn.setTitleColor(UIColor.white, for: .normal)
        btn.titleLabel?.font = UIFont.systemFont(ofSize: 12, weight: .semibold)
        btn.layer.cornerRadius = 13
        btn.contentEdgeInsets = UIEdgeInsets(top: 6, left: 9, bottom: 6, right: 9)
        btn.backgroundColor = danger
            ? UIColor(red: 0.78, green: 0.16, blue: 0.16, alpha: 1.0)
            : (active
                ? UIColor(red: 0.01, green: 0.52, blue: 0.78, alpha: 1.0)
                : UIColor(red: 0.12, green: 0.16, blue: 0.23, alpha: 1.0))
        btn.addTarget(self, action: action, for: .touchUpInside)
    }

    private func refreshAllButtons() {
        let effectiveControl = localControlEnabled && serverControlEnabled
        let activeColor = UIColor(red: 0.01, green: 0.52, blue: 0.78, alpha: 1.0)
        let offColor = UIColor(red: 0.11, green: 0.15, blue: 0.22, alpha: 1.0)
        let warnColor = UIColor(red: 0.55, green: 0.18, blue: 0.18, alpha: 1.0)
        let phoneOffColor = UIColor(red: 0.35, green: 0.22, blue: 0.10, alpha: 1.0)

        if !serverControlEnabled {
            sideControlBtn.setTitle("Control: Phone Off", for: .normal)
            sideControlBtn.backgroundColor = phoneOffColor
            hudControlBtn.setTitle("Phone Off", for: .normal)
            hudControlBtn.backgroundColor = phoneOffColor
        } else {
            sideControlBtn.setTitle(localControlEnabled ? "Control: ON" : "Control: OFF", for: .normal)
            sideControlBtn.backgroundColor = localControlEnabled ? activeColor : offColor
            hudControlBtn.setTitle(localControlEnabled ? "Control: ON" : "Control: OFF", for: .normal)
            hudControlBtn.backgroundColor = localControlEnabled ? activeColor : offColor
        }

        sideMultiTouchBtn.setTitle(multiTouchEnabled ? "Multi-Touch: ON" : "Multi-Touch: OFF", for: .normal)
        sideMultiTouchBtn.backgroundColor = multiTouchEnabled ? activeColor : offColor
        sideMultiTouchBtn.isEnabled = effectiveControl
        sideMultiTouchBtn.alpha = effectiveControl ? 1.0 : 0.45

        hudMultiTouchBtn.setTitle(multiTouchEnabled ? "Multi: ON" : "Multi: OFF", for: .normal)
        hudMultiTouchBtn.backgroundColor = multiTouchEnabled ? activeColor : offColor
        hudMultiTouchBtn.isEnabled = effectiveControl
        hudMultiTouchBtn.alpha = effectiveControl ? 1.0 : 0.45

        sideAudioBtn.setTitle(audioStreamEnabled ? "Audio: ON" : "Audio: Cancelled", for: .normal)
        sideAudioBtn.backgroundColor = audioStreamEnabled ? activeColor : warnColor
        hudAudioBtn.setTitle(audioStreamEnabled ? "Audio: ON" : "Audio: OFF", for: .normal)
        hudAudioBtn.backgroundColor = audioStreamEnabled ? activeColor : warnColor

        sideBannerToggleBtn.setTitle(showBannersEnabled ? "Banners: ON" : "Banners: OFF", for: .normal)
        sideBannerToggleBtn.backgroundColor = showBannersEnabled ? activeColor : offColor

        if canExpand43 {
            sideExpand43Btn.setTitle(expand43Enabled ? "4:3 Expand: ON" : "4:3 Expand: OFF", for: .normal)
            sideExpand43Btn.backgroundColor = expand43Enabled ? activeColor : offColor
            sideExpand43Btn.alpha = 1.0
        } else {
            sideExpand43Btn.setTitle("4:3 Expand (ADB)", for: .normal)
            sideExpand43Btn.backgroundColor = offColor
            sideExpand43Btn.alpha = 0.65
        }

        sideFitFillBtn.setTitle(videoView.isAspectFill ? "Mode: Fill" : "Mode: Fit", for: .normal)
        hudFitFillBtn.setTitle(videoView.isAspectFill ? "Fill" : "Fit", for: .normal)

        [navBackBtn, navHomeBtn, navAppsBtn, compactBackBtn, compactHomeBtn, compactAppsBtn, sideNotifyShadeBtn, hudNotifyBtn].forEach {
            $0.isEnabled = effectiveControl
            $0.alpha = effectiveControl ? 1.0 : 0.45
        }
    }

    @objc private func toggleControlsVisibilityTapped() {
        controlsVisible.toggle()
        layoutControlsForEmptySpace()
    }

    @objc private func swapSidesTapped() {
        swapSides.toggle()
        layoutControlsForEmptySpace()
    }

    @objc private func toggleControlTapped() {
        localControlEnabled.toggle()
        refreshAllButtons()
    }

    @objc private func toggleMultiTouchTapped() {
        multiTouchEnabled.toggle()
        if !multiTouchEnabled {
            activeTouchIds.removeAll()
        }
        refreshAllButtons()
    }

    @objc private func toggleAudioTapped() {
        audioStreamEnabled.toggle()
        audioPlayer.setMuted(!audioStreamEnabled)
        connection.sendSetAudioEnabled(audioStreamEnabled)
        refreshAllButtons()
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
                title: "4:3 Expand Needs One-Time Setup",
                message: "Enable 'Expand Phone to 4:3 iPad Ratio' in the MirrorPad Android app first (uses a one-time ADB permission that works even with Developer Mode turned off).",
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
        layoutControlsForEmptySpace()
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

    // MARK: - Multi-Touch Forwarding to Android
    private func allocatePointerId() -> UInt8? {
        let used = Set(activeTouchIds.values)
        for id in UInt8(0)..<UInt8(5) {
            if !used.contains(id) {
                return id
            }
        }
        return nil
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        if !localControlEnabled || !serverControlEnabled {
            controlsVisible.toggle()
            layoutControlsForEmptySpace()
            return
        }

        for touch in touches {
            if !multiTouchEnabled && !activeTouchIds.isEmpty {
                continue
            }
            guard let ptrId = allocatePointerId() else { continue }
            activeTouchIds[touch] = ptrId
            let loc = touch.location(in: videoView)
            let norm = videoView.normalizedPoint(for: loc)
            connection.sendTouch(pointerId: ptrId, action: .down, xNorm: Float(norm.x), yNorm: Float(norm.y))
        }
    }

    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard localControlEnabled, serverControlEnabled else { return }
        for touch in touches {
            guard let ptrId = activeTouchIds[touch] else { continue }
            let loc = touch.location(in: videoView)
            let norm = videoView.normalizedPoint(for: loc)
            connection.sendTouch(pointerId: ptrId, action: .move, xNorm: Float(norm.x), yNorm: Float(norm.y))
        }
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
        for touch in touches {
            guard let ptrId = activeTouchIds.removeValue(forKey: touch) else { continue }
            let loc = touch.location(in: videoView)
            let norm = videoView.normalizedPoint(for: loc)
            connection.sendTouch(pointerId: ptrId, action: .up, xNorm: Float(norm.x), yNorm: Float(norm.y))
        }
    }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
        for touch in touches {
            guard let ptrId = activeTouchIds.removeValue(forKey: touch) else { continue }
            let loc = touch.location(in: videoView)
            let norm = videoView.normalizedPoint(for: loc)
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
        notifyBanner: Bool
    ) {
        DispatchQueue.main.async {
            self.audioStreamEnabled = audioEnabled
            self.serverControlEnabled = controlEnabled
            self.expand43Enabled = expand43
            self.canExpand43 = canExpand43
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
