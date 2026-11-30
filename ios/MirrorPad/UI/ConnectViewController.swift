import UIKit

final class ConnectViewController: UIViewController {

    private let discovery = DiscoveryManager()
    private var hosts: [DiscoveredHost] = []

    private let titleLabel = UILabel()
    private let customizeButton = UIButton(type: .system)
    private let subtitleLabel = UILabel()
    private let wifiIpLabel = UILabel()
    private let ipTextField = UITextField()
    private let portTextField = UITextField()
    private let connectButton = UIButton(type: .system)
    private let refreshButton = UIButton(type: .system)
    private let tableView = UITableView(frame: .zero, style: .plain)
    private let emptyLabel = UILabel()

    private let lastHostKey = "mirrorpad_last_host"

    override var preferredStatusBarStyle: UIStatusBarStyle {
        return .lightContent
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        setupUI()
        discovery.onHostsUpdated = { [weak self] list in
            self?.hosts = list
            self?.tableView.reloadData()
            self?.emptyLabel.isHidden = !list.isEmpty
        }
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        updateWifiStatusLabel()
        discovery.start()
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        discovery.stop()
    }

    private func setupUI() {
        view.backgroundColor = UIColor(red: 0.043, green: 0.067, blue: 0.125, alpha: 1.0)

        let tapDismiss = UITapGestureRecognizer(target: self, action: #selector(dismissKeyboard))
        tapDismiss.cancelsTouchesInView = false
        view.addGestureRecognizer(tapDismiss)

        titleLabel.text = "MirrorPad"
        titleLabel.font = UIFont.systemFont(ofSize: 32, weight: .bold)
        titleLabel.textColor = UIColor.white

        customizeButton.setTitle("Customize UI & Touch", for: .normal)
        customizeButton.setTitleColor(UIColor(red: 0.22, green: 0.74, blue: 0.97, alpha: 1.0), for: .normal)
        customizeButton.titleLabel?.font = UIFont.systemFont(ofSize: 13, weight: .bold)
        customizeButton.backgroundColor = UIColor(red: 0.118, green: 0.161, blue: 0.231, alpha: 1.0)
        customizeButton.layer.cornerRadius = 10
        customizeButton.layer.borderWidth = 1
        customizeButton.layer.borderColor = UIColor(red: 0.22, green: 0.74, blue: 0.97, alpha: 0.45).cgColor
        customizeButton.contentEdgeInsets = UIEdgeInsets(top: 8, left: 12, bottom: 8, right: 12)
        customizeButton.addTarget(self, action: #selector(customizeTapped), for: .touchUpInside)

        subtitleLabel.text = "Android Screen + Audio + Touch Receiver (iOS 12+)"
        subtitleLabel.font = UIFont.systemFont(ofSize: 15, weight: .regular)
        subtitleLabel.textColor = UIColor(red: 0.58, green: 0.64, blue: 0.72, alpha: 1.0)

        wifiIpLabel.font = UIFont.monospacedDigitSystemFont(ofSize: 13, weight: .medium)
        wifiIpLabel.textColor = UIColor(red: 0.22, green: 0.74, blue: 0.97, alpha: 1.0)
        wifiIpLabel.numberOfLines = 0

        let manualCard = UIView()
        manualCard.backgroundColor = UIColor(red: 0.067, green: 0.094, blue: 0.153, alpha: 1.0)
        manualCard.layer.cornerRadius = 16
        manualCard.layer.borderWidth = 1
        manualCard.layer.borderColor = UIColor(white: 1.0, alpha: 0.1).cgColor

        ipTextField.backgroundColor = UIColor(red: 0.118, green: 0.161, blue: 0.231, alpha: 1.0)
        ipTextField.textColor = UIColor.white
        ipTextField.attributedPlaceholder = NSAttributedString(
            string: "Phone IP (e.g. 192.168.43.1)",
            attributes: [.foregroundColor: UIColor(white: 0.6, alpha: 1.0)]
        )
        ipTextField.layer.cornerRadius = 10
        ipTextField.keyboardType = .numbersAndPunctuation
        ipTextField.returnKeyType = .go
        ipTextField.autocorrectionType = .no
        ipTextField.autocapitalizationType = .none
        ipTextField.leftView = UIView(frame: CGRect(x: 0, y: 0, width: 12, height: 1))
        ipTextField.leftViewMode = .always
        ipTextField.text = UserDefaults.standard.string(forKey: lastHostKey) ?? ""
        ipTextField.delegate = self

        portTextField.backgroundColor = UIColor(red: 0.118, green: 0.161, blue: 0.231, alpha: 1.0)
        portTextField.textColor = UIColor.white
        portTextField.text = "\(MirrorProtocol.tcpPort)"
        portTextField.layer.cornerRadius = 10
        portTextField.keyboardType = .numberPad
        portTextField.textAlignment = .center

        connectButton.setTitle("Connect", for: .normal)
        connectButton.setTitleColor(UIColor(red: 0.03, green: 0.18, blue: 0.29, alpha: 1.0), for: .normal)
        connectButton.titleLabel?.font = UIFont.systemFont(ofSize: 16, weight: .bold)
        connectButton.backgroundColor = UIColor(red: 0.22, green: 0.74, blue: 0.97, alpha: 1.0)
        connectButton.layer.cornerRadius = 10
        connectButton.addTarget(self, action: #selector(connectTapped), for: .touchUpInside)

        let discoveredHeader = UILabel()
        discoveredHeader.text = "Nearby Android Phones (Wi-Fi / Hotspot)"
        discoveredHeader.font = UIFont.systemFont(ofSize: 17, weight: .semibold)
        discoveredHeader.textColor = UIColor.white

        refreshButton.setTitle("Refresh", for: .normal)
        refreshButton.setTitleColor(UIColor(red: 0.22, green: 0.74, blue: 0.97, alpha: 1.0), for: .normal)
        refreshButton.titleLabel?.font = UIFont.systemFont(ofSize: 14, weight: .semibold)
        refreshButton.addTarget(self, action: #selector(refreshTapped), for: .touchUpInside)

        tableView.backgroundColor = UIColor(red: 0.067, green: 0.094, blue: 0.153, alpha: 1.0)
        tableView.layer.cornerRadius = 16
        tableView.layer.borderWidth = 1
        tableView.layer.borderColor = UIColor(white: 1.0, alpha: 0.1).cgColor
        tableView.separatorColor = UIColor(white: 1.0, alpha: 0.08)
        tableView.dataSource = self
        tableView.delegate = self
        tableView.tableFooterView = UIView()
        tableView.register(HostCell.self, forCellReuseIdentifier: "HostCell")

        emptyLabel.text = "Searching on Wi-Fi / Hotspot...\n\nMake sure MirrorPad is started on your Android phone, or enter its IP above."
        emptyLabel.font = UIFont.systemFont(ofSize: 14, weight: .regular)
        emptyLabel.textColor = UIColor(red: 0.58, green: 0.64, blue: 0.72, alpha: 1.0)
        emptyLabel.textAlignment = .center
        emptyLabel.numberOfLines = 0

        [titleLabel, customizeButton, subtitleLabel, wifiIpLabel, manualCard, discoveredHeader, refreshButton, tableView, emptyLabel].forEach {
            $0.translatesAutoresizingMaskIntoConstraints = false
            view.addSubview($0)
        }
        [ipTextField, portTextField, connectButton].forEach {
            $0.translatesAutoresizingMaskIntoConstraints = false
            manualCard.addSubview($0)
        }

        let guide = view.safeAreaLayoutGuide
        NSLayoutConstraint.activate([
            titleLabel.topAnchor.constraint(equalTo: guide.topAnchor, constant: 20),
            titleLabel.leadingAnchor.constraint(equalTo: guide.leadingAnchor, constant: 24),

            customizeButton.centerYAnchor.constraint(equalTo: titleLabel.centerYAnchor),
            customizeButton.trailingAnchor.constraint(equalTo: guide.trailingAnchor, constant: -24),

            subtitleLabel.topAnchor.constraint(equalTo: titleLabel.bottomAnchor, constant: 4),
            subtitleLabel.leadingAnchor.constraint(equalTo: titleLabel.leadingAnchor),
            subtitleLabel.trailingAnchor.constraint(equalTo: guide.trailingAnchor, constant: -24),

            wifiIpLabel.topAnchor.constraint(equalTo: subtitleLabel.bottomAnchor, constant: 8),
            wifiIpLabel.leadingAnchor.constraint(equalTo: titleLabel.leadingAnchor),
            wifiIpLabel.trailingAnchor.constraint(equalTo: titleLabel.trailingAnchor),

            manualCard.topAnchor.constraint(equalTo: wifiIpLabel.bottomAnchor, constant: 16),
            manualCard.leadingAnchor.constraint(equalTo: titleLabel.leadingAnchor),
            manualCard.trailingAnchor.constraint(equalTo: titleLabel.trailingAnchor),

            ipTextField.topAnchor.constraint(equalTo: manualCard.topAnchor, constant: 14),
            ipTextField.leadingAnchor.constraint(equalTo: manualCard.leadingAnchor, constant: 14),
            ipTextField.heightAnchor.constraint(equalToConstant: 44),
            ipTextField.bottomAnchor.constraint(equalTo: manualCard.bottomAnchor, constant: -14),

            portTextField.centerYAnchor.constraint(equalTo: ipTextField.centerYAnchor),
            portTextField.leadingAnchor.constraint(equalTo: ipTextField.trailingAnchor, constant: 10),
            portTextField.widthAnchor.constraint(equalToConstant: 78),
            portTextField.heightAnchor.constraint(equalToConstant: 44),

            connectButton.centerYAnchor.constraint(equalTo: ipTextField.centerYAnchor),
            connectButton.leadingAnchor.constraint(equalTo: portTextField.trailingAnchor, constant: 10),
            connectButton.trailingAnchor.constraint(equalTo: manualCard.trailingAnchor, constant: -14),
            connectButton.widthAnchor.constraint(equalToConstant: 104),
            connectButton.heightAnchor.constraint(equalToConstant: 44),

            discoveredHeader.topAnchor.constraint(equalTo: manualCard.bottomAnchor, constant: 22),
            discoveredHeader.leadingAnchor.constraint(equalTo: titleLabel.leadingAnchor),

            refreshButton.centerYAnchor.constraint(equalTo: discoveredHeader.centerYAnchor),
            refreshButton.trailingAnchor.constraint(equalTo: titleLabel.trailingAnchor),

            tableView.topAnchor.constraint(equalTo: discoveredHeader.bottomAnchor, constant: 10),
            tableView.leadingAnchor.constraint(equalTo: titleLabel.leadingAnchor),
            tableView.trailingAnchor.constraint(equalTo: titleLabel.trailingAnchor),
            tableView.bottomAnchor.constraint(equalTo: guide.bottomAnchor, constant: -20),

            emptyLabel.centerXAnchor.constraint(equalTo: tableView.centerXAnchor),
            emptyLabel.centerYAnchor.constraint(equalTo: tableView.centerYAnchor),
            emptyLabel.leadingAnchor.constraint(equalTo: tableView.leadingAnchor, constant: 28),
            emptyLabel.trailingAnchor.constraint(equalTo: tableView.trailingAnchor, constant: -28)
        ])
    }

    private func updateWifiStatusLabel() {
        if let ip = DiscoveryManager.currentWiFiIpAddress() {
            wifiIpLabel.text = "iPad Wi-Fi IP: \(ip)  •  Works on shared Wi-Fi or Android Hotspot"
        } else {
            wifiIpLabel.text = "Not connected to Wi-Fi or Phone Hotspot"
        }
    }

    @objc private func dismissKeyboard() {
        view.endEditing(true)
    }

    @objc private func refreshTapped() {
        updateWifiStatusLabel()
        discovery.start()
    }

    @objc private func customizeTapped() {
        let isLand = view.bounds.width > view.bounds.height
        let vc = CustomizeViewController(initialLandscape: isLand, initialFill: false)
        vc.modalPresentationStyle = .fullScreen
        present(vc, animated: true, completion: nil)
    }

    @objc private func connectTapped() {
        let host = (ipTextField.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        guard !host.isEmpty else {
            showAlert(title: "Enter IP", message: "Please tap a discovered Android phone or enter its IP address.")
            return
        }
        let portVal = UInt16((portTextField.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines)) ?? MirrorProtocol.tcpPort
        openStream(host: host, port: portVal)
    }

    private func openStream(host: String, port: UInt16) {
        view.endEditing(true)
        UserDefaults.standard.set(host, forKey: lastHostKey)
        let vc = StreamViewController(host: host, port: port)
        vc.modalPresentationStyle = .fullScreen
        present(vc, animated: true, completion: nil)
    }

    private func showAlert(title: String, message: String) {
        let alert = UIAlertController(title: title, message: message, preferredStyle: .alert)
        alert.addAction(UIAlertAction(title: "OK", style: .default, handler: nil))
        present(alert, animated: true, completion: nil)
    }
}

extension ConnectViewController: UITextFieldDelegate {
    func textFieldShouldReturn(_ textField: UITextField) -> Bool {
        connectTapped()
        return true
    }
}

extension ConnectViewController: UITableViewDataSource, UITableViewDelegate {
    func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
        return hosts.count
    }

    func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        let cell = tableView.dequeueReusableCell(withIdentifier: "HostCell", for: indexPath) as! HostCell
        cell.configure(with: hosts[indexPath.row])
        return cell
    }

    func tableView(_ tableView: UITableView, heightForRowAt indexPath: IndexPath) -> CGFloat {
        return 70
    }

    func tableView(_ tableView: UITableView, didSelectRowAt indexPath: IndexPath) {
        tableView.deselectRow(at: indexPath, animated: true)
        let host = hosts[indexPath.row]
        ipTextField.text = host.ip
        portTextField.text = "\(host.tcpPort)"
        openStream(host: host.ip, port: host.tcpPort)
    }
}

private final class HostCell: UITableViewCell {
    private let nameLabel = UILabel()
    private let detailLabel = UILabel()
    private let badgeLabel = UILabel()

    override init(style: UITableViewCell.CellStyle, reuseIdentifier: String?) {
        super.init(style: style, reuseIdentifier: reuseIdentifier)
        backgroundColor = UIColor.clear
        let bg = UIView()
        bg.backgroundColor = UIColor(red: 0.118, green: 0.161, blue: 0.231, alpha: 1.0)
        selectedBackgroundView = bg

        nameLabel.font = UIFont.systemFont(ofSize: 16, weight: .semibold)
        nameLabel.textColor = UIColor.white

        detailLabel.font = UIFont.monospacedDigitSystemFont(ofSize: 13, weight: .regular)
        detailLabel.textColor = UIColor(red: 0.58, green: 0.64, blue: 0.72, alpha: 1.0)

        badgeLabel.font = UIFont.systemFont(ofSize: 12, weight: .bold)
        badgeLabel.textColor = UIColor(red: 0.22, green: 0.74, blue: 0.97, alpha: 1.0)
        badgeLabel.text = "Tap to Stream  >"

        [nameLabel, detailLabel, badgeLabel].forEach {
            $0.translatesAutoresizingMaskIntoConstraints = false
            contentView.addSubview($0)
        }

        NSLayoutConstraint.activate([
            nameLabel.topAnchor.constraint(equalTo: contentView.topAnchor, constant: 12),
            nameLabel.leadingAnchor.constraint(equalTo: contentView.leadingAnchor, constant: 16),
            nameLabel.trailingAnchor.constraint(lessThanOrEqualTo: badgeLabel.leadingAnchor, constant: -10),

            detailLabel.topAnchor.constraint(equalTo: nameLabel.bottomAnchor, constant: 4),
            detailLabel.leadingAnchor.constraint(equalTo: nameLabel.leadingAnchor),
            detailLabel.trailingAnchor.constraint(lessThanOrEqualTo: badgeLabel.leadingAnchor, constant: -10),

            badgeLabel.centerYAnchor.constraint(equalTo: contentView.centerYAnchor),
            badgeLabel.trailingAnchor.constraint(equalTo: contentView.trailingAnchor, constant: -16)
        ])
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func configure(with host: DiscoveredHost) {
        nameLabel.text = host.name
        if host.isHotspotSuggestion {
            detailLabel.text = "\(host.ip):\(host.tcpPort)  •  Hotspot Gateway"
            badgeLabel.text = "Try Hotspot >"
        } else {
            let audioTxt = host.audioEnabled ? "Audio ON" : "Audio OFF"
            let ctrlTxt = host.controlEnabled ? "Control ON" : "View Only"
            detailLabel.text = "\(host.ip):\(host.tcpPort)  •  \(audioTxt)  •  \(ctrlTxt)"
            badgeLabel.text = "Stream >"
        }
    }
}
