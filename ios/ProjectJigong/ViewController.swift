import UIKit
import WebKit
import UniformTypeIdentifiers

/// 项目记工 iOS 壳：WKWebView 加载打包的 www，并提供与安卓同名的
/// window.AndroidBridge JS 桥（PDF 分享/保存、自动备份、选备份位置、版本、打开链接）。
/// 同步返回的方法（getVersion/readAutoBackup 等）走 prompt() 通道，
/// 异步方法走 webkit.messageHandlers.bridge。
class ViewController: UIViewController, WKNavigationDelegate, WKUIDelegate,
                      WKScriptMessageHandler, UIDocumentPickerDelegate {

    private var webView: WKWebView!
    private var pickingBackupFile = false
    private let backupName = "记工自动备份.json"

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .white

        let config = WKWebViewConfiguration()
        config.websiteDataStore = .default() // localStorage 持久化，覆盖更新保留
        let ucc = WKUserContentController()
        ucc.add(self, name: "bridge")
        ucc.addUserScript(WKUserScript(source: Self.bridgeJS,
                                       injectionTime: .atDocumentStart,
                                       forMainFrameOnly: true))
        config.userContentController = ucc

        webView = WKWebView(frame: view.bounds, configuration: config)
        webView.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        webView.navigationDelegate = self
        webView.uiDelegate = self
        webView.allowsBackForwardNavigationGestures = false
        webView.scrollView.contentInsetAdjustmentBehavior = .never
        view.addSubview(webView)

        if let index = Bundle.main.url(forResource: "index", withExtension: "html", subdirectory: "www") {
            webView.loadFileURL(index, allowingReadAccessTo: index.deletingLastPathComponent())
        }
    }

    override var preferredStatusBarStyle: UIStatusBarStyle { .darkContent }

    // MARK: - JS 桥注入（与安卓 AndroidBridge 同名同签名）

    private static let bridgeJS = """
    (function () {
      if (window.AndroidBridge) return;
      function post(method, args) {
        try { window.webkit.messageHandlers.bridge.postMessage({ method: method, args: args || [] }); } catch (e) {}
      }
      function sync(method, args) {
        try {
          var r = window.prompt('__jigong_bridge__' + JSON.stringify({ method: method, args: args || [] }), '');
          return r == null ? '' : r;
        } catch (e) { return ''; }
      }
      window.AndroidBridge = {
        isIOS: true,
        getVersion: function () { return sync('getVersion'); },
        sharePdf: function (name, b64) { post('sharePdf', [name, b64]); },
        sharePdfs: function (json) { post('sharePdfs', [json]); },
        saveFile: function (name, text) { post('saveFile', [name, text]); },
        autoBackup: function (name, text) { post('autoBackup', [name, text]); },
        autoBackupToDir: function (uri, name, text) { post('autoBackupToDir', [uri, name, text]); },
        autoBackupToFile: function (uri, name, text) { post('autoBackupToFile', [uri, name, text]); },
        readAutoBackup: function () { return sync('readAutoBackup'); },
        readAutoBackupFromDir: function (uri) { return sync('readAutoBackupFromDir', [uri]); },
        readAutoBackupFromFile: function (uri) { return sync('readAutoBackupFromFile', [uri]); },
        pickBackupDir: function () { post('pickBackupDir', []); },
        pickBackupFile: function () { post('pickBackupFile', []); },
        openUrl: function (url) { post('openUrl', [url]); },
        downloadUpdate: function (url) { post('openUrl', [url]); },
        checkUpdate: function () { if (window.__checkGithubUpdate) window.__checkGithubUpdate(true); },
        checkUpdateNow: function () { if (window.__checkGithubUpdate) window.__checkGithubUpdate(true); },
        getUpdateSource: function () { return ''; },
        setUpdateSource: function () { return false; },
        clearUpdateSource: function () {},
        setUpdateUiOpen: function () {},
        showChangelog: function () { post('showChangelog', []); },
        vibrate: function () { post('vibrate', []); }
      };
    })();
    """

    // MARK: - 同步桥（prompt 通道）

    func webView(_ webView: WKWebView, runJavaScriptTextInputPanelWithPrompt prompt: String,
                 defaultText: String?, initiatedByFrame frame: WKFrameInfo,
                 completionHandler: @escaping (String?) -> Void) {
        let marker = "__jigong_bridge__"
        guard prompt.hasPrefix(marker),
              let data = String(prompt.dropFirst(marker.count)).data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let method = obj["method"] as? String else {
            completionHandler(nil)
            return
        }
        let args = (obj["args"] as? [Any]) ?? []
        switch method {
        case "getVersion":
            completionHandler(Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "1.0.0")
        case "readAutoBackup":
            completionHandler(readDocumentsBackup())
        case "readAutoBackupFromDir":
            completionHandler(readCustomDirBackup(bookmarkB64: args.first as? String ?? ""))
        case "readAutoBackupFromFile":
            completionHandler(readCustomFileBackup(bookmarkB64: args.first as? String ?? ""))
        default:
            completionHandler("")
        }
    }

    // MARK: - 异步桥

    func userContentController(_ userContentController: WKUserContentController,
                               didReceive message: WKScriptMessage) {
        guard let obj = message.body as? [String: Any],
              let method = obj["method"] as? String else { return }
        let args = (obj["args"] as? [Any]) ?? []
        func s(_ i: Int) -> String { (args.indices.contains(i) ? args[i] as? String : nil) ?? "" }
        DispatchQueue.main.async {
            switch method {
            case "sharePdf":
                if let url = self.writeTempFile(name: s(0), base64: s(1)) { self.share(urls: [url]) }
            case "sharePdfs":
                var urls: [URL] = []
                if let data = s(0).data(using: .utf8),
                   let arr = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] {
                    for item in arr {
                        if let url = self.writeTempFile(name: item["name"] as? String ?? "记工.pdf",
                                                        base64: item["base64"] as? String ?? "") {
                            urls.append(url)
                        }
                    }
                }
                if !urls.isEmpty { self.share(urls: urls) }
            case "saveFile":
                // 导出备份：存 Documents 并弹分享面板（可存到「文件」/发微信）
                if let url = self.writeDocumentsFile(name: s(0), text: s(1)) { self.share(urls: [url]) }
            case "autoBackup":
                let ok = self.writeDocumentsFile(name: s(0).isEmpty ? self.backupName : s(0), text: s(1)) != nil
                self.reportBackup(ok: ok, place: "本机 Documents", customFailed: false)
            case "autoBackupToDir":
                self.autoBackupToCustomDir(bookmarkB64: s(0), name: s(1), text: s(2))
            case "autoBackupToFile":
                self.autoBackupToCustomFile(bookmarkB64: s(0), name: s(1), text: s(2))
            case "pickBackupDir":
                self.pickBackupDir()
            case "pickBackupFile":
                self.pickBackupFile()
            case "openUrl":
                if let url = URL(string: s(0)) { UIApplication.shared.open(url) }
            case "showChangelog":
                self.showChangelog()
            case "vibrate":
                UIImpactFeedbackGenerator(style: .light).impactOccurred()
            default:
                break
            }
        }
    }

    // MARK: - 文件与分享

    private var documentsDir: URL {
        FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
    }

    private func writeDocumentsFile(name: String, text: String) -> URL? {
        let url = documentsDir.appendingPathComponent(name)
        do {
            try text.write(to: url, atomically: true, encoding: .utf8)
            return url
        } catch { return nil }
    }

    private func writeTempFile(name: String, base64: String) -> URL? {
        guard let data = Data(base64Encoded: base64) else { return nil }
        // PDF 同时存一份到 Documents/PDF，便于在「文件」里找回
        let pdfDir = documentsDir.appendingPathComponent("PDF", isDirectory: true)
        try? FileManager.default.createDirectory(at: pdfDir, withIntermediateDirectories: true)
        let url = pdfDir.appendingPathComponent(name.isEmpty ? "记工.pdf" : name)
        do { try data.write(to: url); return url } catch { return nil }
    }

    private func share(urls: [URL]) {
        let vc = UIActivityViewController(activityItems: urls, applicationActivities: nil)
        vc.popoverPresentationController?.sourceView = view
        vc.popoverPresentationController?.sourceRect = CGRect(x: view.bounds.midX, y: view.bounds.maxY - 60, width: 1, height: 1)
        present(vc, animated: true)
    }

    private func readDocumentsBackup() -> String {
        let url = documentsDir.appendingPathComponent(backupName)
        return (try? String(contentsOf: url, encoding: .utf8)) ?? ""
    }

    private func reportBackup(ok: Bool, place: String, customFailed: Bool) {
        let js = "window.__autoBackupResult && window.__autoBackupResult(\(ok), \(jsString(place)), \(customFailed))"
        webView.evaluateJavaScript(js, completionHandler: nil)
    }

    private func jsString(_ s: String) -> String {
        let data = (try? JSONSerialization.data(withJSONObject: [s])) ?? Data()
        let arr = String(data: data, encoding: .utf8) ?? "[\"\"]"
        return String(arr.dropFirst().dropLast())
    }

    // MARK: - 自定义备份位置（安全作用域书签）

    /// 选备份保存位置（v1.0.23 与安卓一致）：导出「记工自动备份.json」
    /// 到用户选的位置（我的 iPhone/iCloud 任意文件夹），书签存该文件，
    /// 之后自动备份直接覆写、恢复直接读它。旧文件夹书签兼容保留。
    private func pickBackupFile() {
        let existing = documentsDir.appendingPathComponent(backupName)
        let source: URL
        if FileManager.default.fileExists(atPath: existing.path) {
            // 复制一份作导出源，避免移动走本机默认备份
            let tmp = FileManager.default.temporaryDirectory.appendingPathComponent(backupName)
            try? FileManager.default.removeItem(at: tmp)
            if (try? FileManager.default.copyItem(at: existing, to: tmp)) != nil {
                source = tmp
            } else { source = existing }
        } else {
            let tmp = FileManager.default.temporaryDirectory.appendingPathComponent(backupName)
            try? "{}".write(to: tmp, atomically: true, encoding: .utf8)
            source = tmp
        }
        pickingBackupFile = true
        let picker = UIDocumentPickerViewController(forExporting: [source], asCopy: false)
        picker.delegate = self
        picker.allowsMultipleSelection = false
        picker.shouldShowFileExtensions = true
        picker.directoryURL = nil // 不预设目录：我的 iPhone/iCloud 任意文件夹可进、可新建
        present(picker, animated: true)
    }

    private func pickBackupDir() {
        // 文件夹选择：UTType.folder + asCopy:false 返回安全作用域 URL。
        // 用户需先进入目标文件夹，再点右上角「打开」确认（点文件夹只是进入，
        // 操作说明已写在 app 的备份文件夹弹窗里）。
        let picker = UIDocumentPickerViewController(forOpeningContentTypes: [.folder], asCopy: false)
        picker.delegate = self
        picker.allowsMultipleSelection = false
        picker.shouldShowFileExtensions = false
        present(picker, animated: true)
    }

    private func reportPickFailed(_ message: String) {
        let js = "window.__backupDirPickFailed && window.__backupDirPickFailed(\(jsString(message)))"
        webView.evaluateJavaScript(js, completionHandler: nil)
    }

    func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {
        pickingBackupFile = false
        reportPickFailed("已取消选择备份位置")
    }

    func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
        let isFile = pickingBackupFile
        pickingBackupFile = false
        guard let url = urls.first else {
            reportPickFailed("没选上备份位置，请选一个位置后点保存再试")
            return
        }
        guard url.startAccessingSecurityScopedResource() else {
            reportPickFailed("这个位置没授权成功，请换一个位置再试")
            return
        }
        defer { url.stopAccessingSecurityScopedResource() }
        // v1.0.22 修复：安全作用域书签必须用 .minimalBookmark（苹果文档要求），
        // 之前 options: [] 在 iCloud/文件提供方文件夹上会抛错且静默 return，
        // 表现为「选了文件夹却没选中」。失败时明确回 JS 提示，不再静默。
        let bookmark = (try? url.bookmarkData(options: .minimalBookmark,
                                              includingResourceValuesForKeys: nil,
                                              relativeTo: nil))
            ?? (try? url.bookmarkData(options: [],
                                      includingResourceValuesForKeys: nil,
                                      relativeTo: nil))
        guard let bookmark else {
            reportPickFailed("这个位置保存授权失败，请选「我的 iPhone」或 iCloud 里的位置再试")
            return
        }
        let b64 = bookmark.base64EncodedString()
        let name = url.lastPathComponent.isEmpty ? (isFile ? backupName : "自定义文件夹") : url.lastPathComponent
        let cb = isFile ? "__backupFilePicked" : "__backupDirPicked"
        let js = "window.\(cb) && window.\(cb)(\(jsString(b64)), \(jsString(name)))"
        webView.evaluateJavaScript(js, completionHandler: nil)
    }

    private func resolveBookmark(_ b64: String) -> URL? {
        guard let data = Data(base64Encoded: b64) else { return nil }
        var stale = false
        return try? URL(resolvingBookmarkData: data, options: [],
                        relativeTo: nil, bookmarkDataIsStale: &stale)
    }

    private func autoBackupToCustomDir(bookmarkB64: String, name: String, text: String) {
        let fileName = name.isEmpty ? backupName : name
        if let dir = resolveBookmark(bookmarkB64) {
            let accessing = dir.startAccessingSecurityScopedResource()
            defer { if accessing { dir.stopAccessingSecurityScopedResource() } }
            let url = dir.appendingPathComponent(fileName)
            if coordinatedWrite(text: text, to: url) {
                reportBackup(ok: true, place: dir.lastPathComponent, customFailed: false)
                return
            }
        }
        // 自定义文件夹失效：回退本机 Documents 并明确标记，不静默失败
        let ok = writeDocumentsFile(name: fileName, text: text) != nil
        reportBackup(ok: ok, place: "本机 Documents", customFailed: true)
    }

    private func autoBackupToCustomFile(bookmarkB64: String, name: String, text: String) {
        let fileName = name.isEmpty ? backupName : name
        if let url = resolveBookmark(bookmarkB64) {
            let accessing = url.startAccessingSecurityScopedResource()
            defer { if accessing { url.stopAccessingSecurityScopedResource() } }
            if coordinatedWrite(text: text, to: url) {
                reportBackup(ok: true, place: url.lastPathComponent, customFailed: false)
                return
            }
        }
        let ok = writeDocumentsFile(name: fileName, text: text) != nil
        reportBackup(ok: ok, place: "本机 Documents", customFailed: true)
    }

    private func readCustomFileBackup(bookmarkB64: String) -> String {
        guard let url = resolveBookmark(bookmarkB64) else { return "" }
        let accessing = url.startAccessingSecurityScopedResource()
        defer { if accessing { url.stopAccessingSecurityScopedResource() } }
        var result = ""
        var coordError: NSError?
        NSFileCoordinator().coordinate(readingItemAt: url, options: [], error: &coordError) { readURL in
            result = (try? String(contentsOf: readURL, encoding: .utf8)) ?? ""
        }
        return result
    }

    private func readCustomDirBackup(bookmarkB64: String) -> String {
        guard let dir = resolveBookmark(bookmarkB64) else { return "" }
        let accessing = dir.startAccessingSecurityScopedResource()
        defer { if accessing { dir.stopAccessingSecurityScopedResource() } }
        let url = dir.appendingPathComponent(backupName)
        var result = ""
        var coordError: NSError?
        NSFileCoordinator().coordinate(readingItemAt: url, options: [], error: &coordError) { readURL in
            result = (try? String(contentsOf: readURL, encoding: .utf8)) ?? ""
        }
        return result
    }

    /// 经文件协调写入（iCloud/第三方文件提供方文件夹需要协调，否则易写失败）。
    private func coordinatedWrite(text: String, to url: URL) -> Bool {
        var ok = false
        var coordError: NSError?
        NSFileCoordinator().coordinate(writingItemAt: url, options: .forReplacing,
                                       error: &coordError) { writeURL in
            ok = (try? text.write(to: writeURL, atomically: true, encoding: .utf8)) != nil
        }
        return ok
    }

    // MARK: - 更新日志（与 www 版本同步维护）

    private func showChangelog() {
        let version = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? ""
        let alert = UIAlertController(
            title: "更新日志（当前 v\(version)）",
            message: "完整更新日志见 GitHub 发布页：github.com/huaxi6/project-jigong/releases",
            preferredStyle: .alert)
        alert.addAction(UIAlertAction(title: "知道了", style: .default))
        present(alert, animated: true)
    }

    // MARK: - 导航：外链走系统浏览器

    func webView(_ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction,
                 decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        if let url = navigationAction.request.url,
           let scheme = url.scheme, scheme == "http" || scheme == "https" {
            UIApplication.shared.open(url)
            decisionHandler(.cancel)
            return
        }
        decisionHandler(.allow)
    }
}
