import UIKit

final class StreamViewController: UIViewController {

    private let host: String
    private let port: UInt16

    private let videoView = H264VideoDecoderView()
    private let audioPlayer = PCMAudioPlayer()
    private let connection = MirrorConnection()

    private let statusOverlay = UILabel()
    private let menuToggleButton = UIButton(type: .system)
    private let hudContainer = UIView()

    private let controlButton = UIButton(type: .system)
    private let audioButton = UIButton(type: .system)
    private let fitFillButton = UIButton(type: .system)
    private let backButton = UIButton(type: .system)
    private let homeButton = UIButton(type: .system)
    private let recentsButton = UIButton(type: .system)
    private let hideHudButton = UIButton(type: .system)
    private let disconnectButton = UIButton(type: .system)

    private var localControlEnabled = true
    private var serverControlEnabled = true
    private var audioStreamEnabled = true
    private var hudVisible = true
    private var hasActiveTouch = false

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
        setupUI()
        connection.delegate = self
        connection.connect(host: host, port: port)
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        UIApplication.shared.isIdleTimerDisabled = false
    }

    deinit {
        connection.disconnect()
        audioPlayer.stop()
    }

    private func setupUI() {
        view.backgroundColor = UIColor.black

        videoView.translatesAutoresizingMaskIntoConstraints = false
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

        statusOverlay.translatesAutoresizingMaskIntoConstraints = false
        statusOverlay.text = "Connecting to \(host):\(port)..."
        statusOverlay.textColor = UIColor.white
        statusOverlay.font = UIFont.systemFont(ofSize: 16, weight: .semibold)
        statusOverlay.backgroundColor = UIColor(white: 0.0, alpha: 0.72)
        statusOverlay.textAlignment = .center
        statusOverlay.layer.cornerRadius = 12
        statusOverlay.layer.masksToBounds = true
        view.addSubview(statusOverlay)

        menuToggleButton.translatesAutoresizingMaskIntoConstraints = false
        menuToggleButton.setTitle("Menu", for: .normal)
        menuToggleButton.setTitleColor(UIColor.white, for: .normal)
        menuToggleButton.titleLabel?.font = UIFont.systemFont(ofSize: 13, weight: .bold)
        menuToggleButton.backgroundColor = UIColor(red: 0.06, green: 0.09, blue: 0.16, alpha: 0.72)
        menuToggleButton.layer.cornerRadius = 15
        menuToggleButton.layer.borderWidth = 1
        menuToggleButton.layer.borderColor = UIColor(white: 1.0, alpha: 0.25).cgColor
        menuToggleButton.contentEdgeInsets = UIEdgeInsets(top: 6, left: 14, bottom: 6, right: 14)
        menuToggleButton.addTarget(self, action: #selector(toggleHudTapped), for: .touchUpInside)
        view.addSubview(menuToggleButton)

        hudContainer.translatesAutoresizingMaskIntoConstraints = false
        hudContainer.backgroundColor = UIColor(red: 0.06, green: 0.09, blue: 0.16, alpha: 0.88)
        hudContainer.layer.cornerRadius = 18
        hudContainer.layer.borderWidth = 1
        hudContainer.layer.borderColor = UIColor(white: 1.0, alpha: 0.2).cgColor
        view.addSubview(hudContainer)

        configurePillButton(controlButton, title: "Control: ON", active: true, action: #selector(toggleControlTapped))
        configurePillButton(audioButton, title: "Audio: ON", active: true, action: #selector(toggleAudioTapped))
        configurePillButton(fitFillButton, title: "Fit", active: false, action: #selector(toggleFitFillTapped))
        configurePillButton(backButton, title: "Back", active: false, action: #selector(backTapped))
        configurePillButton(homeButton, title: "Home", active: false, action: #selector(homeTapped))
        configurePillButton(recentsButton, title: "Apps", active: false, action: #selector(recentsTapped))
        configurePillButton(hideHudButton, title: "Hide", active: false, action: #selector(toggleHudTapped))
        configurePillButton(disconnectButton, title: "Exit", active: false, danger: true, action: #selector(disconnectTapped))

        let row = UIStackView(arrangedSubviews: [
            controlButton,
            audioButton,
            backButton,
            homeButton,
            recentsButton,
            fitFillButton,
            hideHudButton,
            disconnectButton
        ])
        row.translatesAutoresizingMaskIntoConstraints = false
        row.axis = .horizontal
        row.spacing = 6
        row.alignment = .center
        row.distribution = .fillProportionally
        hudContainer.addSubview(row)

        let hudCenterX = hudContainer.centerXAnchor.constraint(equalTo: view.centerXAnchor)
        hudCenterX.priority = .defaultHigh

        NSLayoutConstraint.activate([
            videoView.topAnchor.constraint(equalTo: view.topAnchor),
            videoView.bottomAnchor.constraint(equalTo: view.bottomAnchor),
            videoView.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            videoView.trailingAnchor.constraint(equalTo: view.trailingAnchor),

            statusOverlay.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            statusOverlay.centerYAnchor.constraint(equalTo: view.centerYAnchor),
            statusOverlay.widthAnchor.constraint(greaterThanOrEqualToConstant: 240),
            statusOverlay.heightAnchor.constraint(equalToConstant: 44),

            menuToggleButton.topAnchor.constraint(equalTo: view.topAnchor, constant: 12),
            menuToggleButton.trailingAnchor.constraint(equalTo: view.trailingAnchor, constant: -14),

            hudContainer.topAnchor.constraint(equalTo: view.topAnchor, constant: 12),
            hudCenterX,
            hudContainer.leadingAnchor.constraint(greaterThanOrEqualTo: view.leadingAnchor, constant: 12),
            hudContainer.trailingAnchor.constraint(lessThanOrEqualTo: menuToggleButton.leadingAnchor, constant: -8),

            row.topAnchor.constraint(equalTo: hudContainer.topAnchor, constant: 6),
            row.bottomAnchor.constraint(equalTo: hudContainer.bottomAnchor, constant: -6),
            row.leadingAnchor.constraint(equalTo: hudContainer.leadingAnchor, constant: 8),
            row.trailingAnchor.constraint(equalTo: hudContainer.trailingAnchor, constant: -8)
        ])

        refreshControlButtons()
        updateHudVisibility()
    }

    private func configurePillButton(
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
        btn.contentEdgeInsets = UIEdgeInsets(top: 6, left: 10, bottom: 6, right: 10)
        btn.backgroundColor = danger
            ? UIColor(red: 0.78, green: 0.16, blue: 0.16, alpha: 1.0)
            : (active
                ? UIColor(red: 0.01, green: 0.52, blue: 0.78, alpha: 1.0)
                : UIColor(red: 0.12, green: 0.16, blue: 0.23, alpha: 1.0))
        btn.addTarget(self, action: action, for: .touchUpInside)
    }

    private func refreshControlButtons() {
        let effectiveControl = localControlEnabled && serverControlEnabled
        if !serverControlEnabled {
            controlButton.setTitle("Control: Phone Off", for: .normal)
            controlButton.backgroundColor = UIColor(red: 0.35, green: 0.22, blue: 0.10, alpha: 1.0)
        } else if localControlEnabled {
            controlButton.setTitle("Control: ON", for: .normal)
            controlButton.backgroundColor = UIColor(red: 0.01, green: 0.52, blue: 0.78, alpha: 1.0)
        } else {
            controlButton.setTitle("Control: OFF", for: .normal)
            controlButton.backgroundColor = UIColor(red: 0.12, green: 0.16, blue: 0.23, alpha: 1.0)
        }

        backButton.isEnabled = effectiveControl
        homeButton.isEnabled = effectiveControl
        recentsButton.isEnabled = effectiveControl
        let navAlpha: CGFloat = effectiveControl ? 1.0 : 0.45
        backButton.alpha = navAlpha
        homeButton.alpha = navAlpha
        recentsButton.alpha = navAlpha

        if audioStreamEnabled {
            audioButton.setTitle("Audio: ON", for: .normal)
            audioButton.backgroundColor = UIColor(red: 0.01, green: 0.52, blue: 0.78, alpha: 1.0)
        } else {
            audioButton.setTitle("Audio: Cancelled", for: .normal)
            audioButton.backgroundColor = UIColor(red: 0.55, green: 0.18, blue: 0.18, alpha: 1.0)
        }

        fitFillButton.setTitle(videoView.isAspectFill ? "Fill" : "Fit", for: .normal)
    }

    private func updateHudVisibility() {
        hudContainer.isHidden = !hudVisible
        menuToggleButton.setTitle(hudVisible ? "Hide" : "Menu", for: .normal)
    }

    @objc private func toggleHudTapped() {
        hudVisible.toggle()
        updateHudVisibility()
    }

    @objc private func toggleControlTapped() {
        localControlEnabled.toggle()
        refreshControlButtons()
    }

    @objc private func toggleAudioTapped() {
        audioStreamEnabled.toggle()
        audioPlayer.setMuted(!audioStreamEnabled)
        connection.sendSetAudioEnabled(audioStreamEnabled)
        refreshControlButtons()
    }

    @objc private func toggleFitFillTapped() {
        videoView.isAspectFill.toggle()
        refreshControlButtons()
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

    // MARK: - Touch Forwarding to Android
    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard let touch = touches.first else { return }
        if !localControlEnabled || !serverControlEnabled {
            hudVisible.toggle()
            updateHudVisibility()
            return
        }
        let loc = touch.location(in: videoView)
        let norm = videoView.normalizedPoint(for: loc)
        hasActiveTouch = true
        connection.sendTouch(action: .down, xNorm: Float(norm.x), yNorm: Float(norm.y))
    }

    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard hasActiveTouch, localControlEnabled, serverControlEnabled, let touch = touches.first else { return }
        let loc = touch.location(in: videoView)
        let norm = videoView.normalizedPoint(for: loc)
        connection.sendTouch(action: .move, xNorm: Float(norm.x), yNorm: Float(norm.y))
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard hasActiveTouch, let touch = touches.first else { return }
        hasActiveTouch = false
        let loc = touch.location(in: videoView)
        let norm = videoView.normalizedPoint(for: loc)
        connection.sendTouch(action: .up, xNorm: Float(norm.x), yNorm: Float(norm.y))
    }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
        if hasActiveTouch {
            hasActiveTouch = false
            connection.sendTouch(action: .cancel, xNorm: 0.5, yNorm: 0.5)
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
            self.refreshControlButtons()
        }
    }

    func mirrorConnectionDidReceiveAudioFrame(pcmData: Data) {
        audioPlayer.enqueuePCM(pcmData)
    }

    func mirrorConnectionDidReceiveServerStatus(audioEnabled: Bool, controlEnabled: Bool, accessibilityReady: Bool) {
        DispatchQueue.main.async {
            self.audioStreamEnabled = audioEnabled
            self.serverControlEnabled = controlEnabled
            self.audioPlayer.setMuted(!audioEnabled)
            self.refreshControlButtons()
            if !accessibilityReady && controlEnabled {
                self.statusOverlay.isHidden = false
                self.statusOverlay.text = "Enable Accessibility on Android for Touch"
            }
        }
    }
}
