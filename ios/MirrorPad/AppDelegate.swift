import UIKit

@UIApplicationMain
class AppDelegate: UIResponder, UIApplicationDelegate {

    var window: UIWindow?

    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]?
    ) -> Bool {
        let win = UIWindow(frame: UIScreen.main.bounds)
        win.backgroundColor = UIColor(red: 0.043, green: 0.067, blue: 0.125, alpha: 1.0)
        win.rootViewController = ConnectViewController()
        win.makeKeyAndVisible()
        self.window = win
        return true
    }
}
