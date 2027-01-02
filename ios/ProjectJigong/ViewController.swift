import UIKit
import WebKit
import UniformTypeIdentifiers

/// 项目记工 iOS 壳：WKWebView 加载打包的 www，并提供与安卓同名的
/// window.AndroidBridge JS 桥（PDF/Excel 分享保存、自动备份、版本、打开链接）。
/// 备份只用默认本机 Documents；自定义备份位置代码仅为兼容旧书签读取保留，
/// 界面不再提供选择入口（v1.0.28 起用户决定）。
/// 同步返回的方法（getVersion/readAutoBackup 等）走 prompt() 通道，
/// 异步方法走 webkit.messageHandlers.bridge。
class ViewController: UIViewController, WKNavigationDelegate, WKUIDelegate,
                      WKScriptMessageHandler, UIDocumentPickerDelegate {

    private var webView: WKWebView!
    private var pickingBackupFile = false
    private var activePicker: UIDocumentPickerViewController? // 强引用防 delegate 回调丢失
    private var lastBackupError = ""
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
        // 单页应用无网页历史：关闭原生前进/后退手势，左边缘侧滑返回由
        // 页内 pointer 事件接管（跟手/弹回/分层），避免与系统手势抢夺。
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
        shareExcel: function (name, b64) { post('shareExcel', [name, b64]); },
        shareExcels: function (json) { post('shareExcels', [json]); },
        saveFile: function (name, text) { post('saveFile', [name, text]); },
        autoBackup: function (name, text) { post('autoBackup', [name, text]); },
        autoBackupToDir: function (uri, name, text) { post('autoBackupToDir', [uri, name, text]); },
        autoBackupToFile: function (uri, name, text) { post('autoBackupToFile', [uri, name, text]); },
        readAutoBackup: function () { return sync('readAutoBackup'); },
        readAutoBackupFromDir: function (uri) { return sync('readAutoBackupFromDir', [uri]); },
        readAutoBackupFromFile: function (uri) { return sync('readAutoBackupFromFile', [uri]); },
        getLastBackupError: function () { return sync('getLastBackupError'); },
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
        case "getLastBackupError":
            completionHandler(lastBackupError)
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
                self.shareDocs([(name: s(0), base64: s(1))], kind: .pdf)
            case "sharePdfs":
                self.shareDocs(self.parseDocList(s(0), fallbackName: "记工.pdf"), kind: .pdf)
            case "shareExcel":
                self.shareDocs([(name: s(0), base64: s(1))], kind: .excel)
            case "shareExcels":
                self.shareDocs(self.parseDocList(s(0), fallbackName: "记工.xlsx"), kind: .excel)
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

    private enum DocKind { case pdf, excel
        var folder: String { self == .pdf ? "PDF" : "Excel" }
        var label: String { self == .pdf ? "PDF" : "Excel" }
        var ext: String { self == .pdf ? "pdf" : "xlsx" }
        var fallbackName: String { self == .pdf ? "记工.pdf" : "记工.xlsx" }
    }

    private func parseDocList(_ json: String, fallbackName: String) -> [(name: String, base64: String)] {
        guard let data = json.data(using: .utf8),
              let arr = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] else {
            return []
        }
        return arr.map { (name: $0["name"] as? String ?? fallbackName,
                          base64: $0["base64"] as? String ?? "") }
    }

    /// 保存并分享文档（单份/多份共用）：逐份校验文件头后存
    /// Documents/PDF 或 Documents/Excel（可在「文件」里找回），再弹
    /// 系统分享面板。xlsx 的 UTType 由扩展名解析为
    /// org.openxmlformats.spreadsheetml.sheet，WPS/微信可直接打开。
    /// 任一份失败都明确提示，不假报成功；全失败不弹分享面板。
    private func shareDocs(_ docs: [(name: String, base64: String)], kind: DocKind) {
        var urls: [URL] = []
        var failed: [String] = []
        for doc in docs {
            if let url = writeDocFile(name: doc.name, base64: doc.base64, kind: kind) {
                urls.append(url)
            } else {
                failed.append(doc.name.isEmpty ? kind.fallbackName : doc.name)
            }
        }
        if urls.isEmpty {
            let msg = kind.label + " 生成失败，请重试"
                + (failed.isEmpty ? "" : "（" + failed.joined(separator: "、") + "）")
            reportNativeToast(msg)
            showPickAlert(title: kind.label + " 生成失败", message: msg)
            return
        }
        if !failed.isEmpty {
            reportNativeToast("已生成 \(urls.count) 份 " + kind.label
                + "，失败 " + failed.count + " 份：" + failed.joined(separator: "、"))
        } else {
            reportNativeToast(urls.count == 1
                ? kind.label + " 已保存到本机 Documents/" + kind.folder + "："
                    + urls[0].lastPathComponent
                : "已保存 \(urls.count) 份 " + kind.label + " 到本机 Documents/" + kind.folder)
        }
        share(urls: urls)
    }

    private func reportNativeToast(_ msg: String) {
        let js = "window.__nativeToast && window.__nativeToast(\(jsString(msg)))"
        webView.evaluateJavaScript(js, completionHandler: nil)
    }

    private func safeDocName(_ name: String, kind: DocKind) -> String {
        var safe = name.components(separatedBy: CharacterSet(charactersIn: "\\/:*?\"<>|"))
            .joined().trimmingCharacters(in: .whitespaces)
        if safe.isEmpty { safe = kind.fallbackName }
        if !safe.lowercased().hasSuffix("." + kind.ext) { safe += "." + kind.ext }
        return safe
    }

    private func writeDocFile(name: String, base64: String, kind: DocKind) -> URL? {
        guard let data = Data(base64Encoded: base64), data.count >= 4 else { return nil }
        // 文件头校验与安卓一致：PDF 为 %PDF，xlsx 为 ZIP 的 PK 头，
        // 坏数据不当成文档分享出去。
        let head = [UInt8](data.prefix(4))
        let valid = kind == .pdf
            ? head == [0x25, 0x50, 0x44, 0x46]
            : head[0] == 0x50 && head[1] == 0x4B
        guard valid else { return nil }
        if kind == .excel {
            // 确认系统能识别 xlsx 类型（UTType），识别不了也照常存文件分享，
            // 分享面板按扩展名仍可被 WPS/微信接住，不因此阻断。
            _ = UTType(filenameExtension: "xlsx")
        }
        let dir = documentsDir.appendingPathComponent(kind.folder, isDirectory: true)
        do {
            try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
            let url = dir.appendingPathComponent(safeDocName(name, kind: kind))
            try data.write(to: url, options: [.atomic])
            return url
        } catch { return nil }
    }

    private func share(urls: [URL]) {
        let vc = UIActivityViewController(activityItems: urls, applicationActivities: nil)
        vc.popoverPresentationController?.sourceView = view
        vc.popoverPresentationController?.sourceRect = CGRect(x: view.bounds.midX, y: view.bounds.maxY - 60, width: 1, height: 1)
        var top: UIViewController = self
        while let presented = top.presentedViewController { top = presented }
        top.present(vc, animated: true)
    }

    private func readDocumentsBackup() -> String {
        let url = documentsDir.appendingPathComponent(backupName)
        return (try? String(contentsOf: url, encoding: .utf8)) ?? ""
    }

    private func reportBackup(ok: Bool, place: String, customFailed: Bool, reason: String = "") {
        if customFailed { lastBackupError = reason }
        else if ok { lastBackupError = "" }
        let js = "window.__autoBackupResult && window.__autoBackupResult(\(ok), \(jsString(place)), \(customFailed), \(jsString(reason)))"
        webView.evaluateJavaScript(js, completionHandler: nil)
    }

    /// 把系统错误压成一句能看懂的短原因透传到界面，不再黑盒报「失效」。
    private func shortReason(_ error: Error?, fallback: String) -> String {
        guard let error else { return fallback }
        let ns = error as NSError
        var msg = ns.localizedDescription
        if msg.count > 60 { msg = String(msg.prefix(60)) + "…" }
        return "\(fallback)（\(msg)，错误码 \(ns.code)）"
    }

    private func jsString(_ s: String) -> String {
        let data = (try? JSONSerialization.data(withJSONObject: [s])) ?? Data()
        let arr = String(data: data, encoding: .utf8) ?? "[\"\"]"
        return String(arr.dropFirst().dropLast())
    }

    // MARK: - 自定义备份位置（安全作用域书签）

    /// 选备份文件夹（v1.0.25 主方案）：文件夹选择器返回安全作用域目录 URL，
    /// 书签存目录，之后自动备份在该目录内覆写「记工自动备份.json」。
    /// 目录授权递归覆盖目录内新建文件（苹果文档），原子写/协调写都稳定；
    /// 这是修复「自定义位置失效」的关键：此前导出单文件只有文件本身的
    /// 授权，原子写要在所在文件夹建临时文件，被系统拒绝。
    private func pickBackupDir() {
        pickingBackupFile = false
        let picker = UIDocumentPickerViewController(forOpeningContentTypes: [.folder], asCopy: false)
        picker.delegate = self
        picker.allowsMultipleSelection = false
        picker.shouldShowFileExtensions = false
        picker.directoryURL = nil // 不预设目录：我的 iPhone/iCloud 任意文件夹可进、可新建
        presentPicker(picker)
    }

    /// 备选：导出「记工自动备份.json」到用户选的位置，书签存该文件。
    /// 写入时改直写（非原子），兼容已选文件位置的老用户，无需重选。
    private func pickBackupFile() {
        let existing = documentsDir.appendingPathComponent(backupName)
        let source: URL
        if FileManager.default.fileExists(atPath: existing.path) {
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
        picker.directoryURL = nil
        presentPicker(picker)
    }

    /// 强引用 picker 并从最顶层 VC 呈现，确保点「打开」后 delegate 必回调。
    private func presentPicker(_ picker: UIDocumentPickerViewController) {
        activePicker = picker
        // 不改 modalPresentationStyle：UIDocumentPicker 必须用系统默认呈现，
        // 改 formSheet 在真机上会让右上角「打开」点了没反应、delegate 不回调。
        var top: UIViewController = self
        while let presented = top.presentedViewController { top = presented }
        top.present(picker, animated: true)
    }

    /// 原生弹窗兜底：选位置成功/失败必有可见反应，不依赖 JS toast。
    private func showPickAlert(title: String, message: String) {
        DispatchQueue.main.async { [weak self] in
            guard let self else { return }
            var top: UIViewController = self
            while let presented = top.presentedViewController { top = presented }
            let alert = UIAlertController(title: title, message: message, preferredStyle: .alert)
            alert.addAction(UIAlertAction(title: "知道了", style: .default))
            top.present(alert, animated: true)
        }
    }

    private func reportPickFailed(_ message: String) {
        let js = "window.__backupDirPickFailed && window.__backupDirPickFailed(\(jsString(message)))"
        webView.evaluateJavaScript(js, completionHandler: nil)
    }

    func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {
        pickingBackupFile = false
        activePicker = nil
        reportPickFailed("已取消选择备份位置")
    }

    func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
        // 回调入口立刻弹窗证明已收到选择（延迟等 picker 收起），校验在后台继续。
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) { [weak self] in
            self?.showPickAlert(title: "已收到选择", message: "正在试写校验备份位置，稍等几秒…")
        }
        let isFile = pickingBackupFile
        pickingBackupFile = false
        activePicker = nil
        guard let url = urls.first else {
            reportPickFailed("没选上备份位置，请进入目标文件夹后点右上角「打开」再试")
            showPickAlert(title: "没选上备份位置",
                          message: "请进入目标文件夹（不要停在「我的 iPhone」根目录），再点右上角「打开」。")
            return
        }
        guard url.startAccessingSecurityScopedResource() else {
            reportPickFailed("这个位置没授权成功（系统拒绝访问），请换一个文件夹再试")
            showPickAlert(title: "备份位置没授权成功",
                          message: "系统拒绝访问这个位置，请换一个文件夹再试。")
            return
        }
        // 建书签：文件夹按苹果目录授权文档用 .minimalBookmark，单文件用普通
        // 书签；一种失败再试另一种，两种都失败把真实错误报出来。
        let orders: [URL.BookmarkCreationOptions] = isFile
            ? [[], .minimalBookmark] : [.minimalBookmark, []]
        var bookmark: Data?
        var bookmarkError: Error?
        for opt in orders {
            do {
                bookmark = try url.bookmarkData(options: opt,
                                                includingResourceValuesForKeys: nil,
                                                relativeTo: nil)
                break
            } catch { bookmarkError = error }
        }
        guard let bookmark else {
            url.stopAccessingSecurityScopedResource()
            let msg = shortReason(bookmarkError,
                fallback: "这个位置保存授权失败，请选「我的 iPhone」或 iCloud 里的文件夹")
            reportPickFailed(msg)
            showPickAlert(title: "备份位置保存失败", message: msg)
            return
        }
        // 关键校验：不用刚选的 URL，而是把书签重新解析出来试写+读回。
        // 只有书签本身能用才保存位置；否则当场报错、不保存，避免选完
        // 才发现失效（此前就是选完没验书签，自动备份时才报失效）。
        let b64 = bookmark.base64EncodedString()
        let name = isFile ? displayPlace(url)
            : (url.lastPathComponent.isEmpty ? "自定义文件夹" : url.lastPathComponent)
        // 试写校验放后台（iCloud 文件夹可能慢），不卡界面像没反应；
        // 校验完回主线程回调 JS + 原生弹窗，成功失败都必有反应。
        DispatchQueue.global(qos: .userInitiated).async { [weak self] in
            guard let self else { url.stopAccessingSecurityScopedResource(); return }
            let reason = self.verifyBookmark(b64, isFile: isFile)
            url.stopAccessingSecurityScopedResource()
            DispatchQueue.main.async {
                if let reason {
                    let msg = "这个位置验不过，没保存：" + reason
                        + "。请改用「选择备份文件夹」，进入目标文件夹后点右上角「打开」"
                    self.reportPickFailed(msg)
                    self.showPickAlert(title: "备份位置验不过", message: msg)
                    return
                }
                let cb = isFile ? "__backupFilePicked" : "__backupDirPicked"
                let js = "window.\(cb) && window.\(cb)(\(self.jsString(b64)), \(self.jsString(name)))"
                self.webView.evaluateJavaScript(js) { [weak self] _, error in
                    if let error {
                        self?.showPickAlert(title: "备份位置保存失败",
                            message: "页面回调失败：\(error.localizedDescription)，请重试一次。")
                    } else {
                        self?.showPickAlert(title: "备份位置已保存",
                            message: "已设为「\(name)」，试写校验通过，之后自动备份会更新这里的记工自动备份.json。")
                    }
                }
            }
        }
    }

    /// 用书签解析出的 URL 试写校验：文件夹写探针文件读回再删；
    /// 单文件只开写句柄+读一遍，不动原内容。返回 nil=可用，否则原因。
    private func verifyBookmark(_ b64: String, isFile: Bool) -> String? {
        let result = withBookmark(b64, kind: isFile ? "file" : "dir") { url -> (Bool, String?) in
            if isFile {
                do {
                    let handle = try FileHandle(forWritingTo: url)
                    try? handle.close()
                    _ = try Data(contentsOf: url)
                    return (true, nil)
                } catch {
                    return (false, shortReason(error, fallback: "所选文件写不进去"))
                }
            }
            let probe = url.appendingPathComponent(".jigong-backup-test")
            let marker = "jigong-\(Int(Date().timeIntervalSince1970))"
            let (ok, reason) = writeText(marker, to: probe, inDir: true)
            if ok {
                let (back, _) = readText(probe)
                try? FileManager.default.removeItem(at: probe)
                if back == marker { return (true, nil) }
                return (false, "试写后读回不一致，这个文件夹可能同步未完成")
            }
            return (false, reason)
        }
        if result.value == true { return nil }
        return result.reason ?? "授权校验失败"
    }

    /// 显示名带父文件夹，避免只显示文件名看不出存哪：
    /// 如「记工备份 / 记工自动备份.json」（冲突生成的「… 2.json」也如实显示）。
    private func displayPlace(_ url: URL) -> String {
        let file = url.lastPathComponent.isEmpty ? backupName : url.lastPathComponent
        let parent = url.deletingLastPathComponent().lastPathComponent
        if parent.isEmpty || parent == "/" { return file }
        return parent + " / " + file
    }

    struct BookmarkResult<T> { var value: T?; var reason: String? }

    /// 解析书签并在安全作用域内执行，全程不吞错误：
    /// 书签数据坏/解析失败/系统拒绝访问都给出具体原因。
    /// 书签 stale 时趁授权有效重建并回 JS 更新存档。kind: "file" / "dir"。
    private func withBookmark<T>(_ b64: String, kind: String,
                                 _ body: (URL) -> (T, String?)) -> BookmarkResult<T> {
        guard !b64.isEmpty, let data = Data(base64Encoded: b64), !data.isEmpty else {
            return BookmarkResult(value: nil,
                reason: "保存的授权数据已损坏（全能签重签覆盖后可能发生），请重新选择备份文件夹")
        }
        var stale = false
        let url: URL
        do {
            url = try URL(resolvingBookmarkData: data, options: [],
                          relativeTo: nil, bookmarkDataIsStale: &stale)
        } catch {
            return BookmarkResult(value: nil, reason: shortReason(error,
                fallback: "授权已失效（全能签重签覆盖后常见），请重新选择备份文件夹"))
        }
        guard url.startAccessingSecurityScopedResource() else {
            return BookmarkResult(value: nil,
                reason: "系统拒绝访问所选位置（全能签重签覆盖后授权失效），请重新选择备份文件夹")
        }
        defer { url.stopAccessingSecurityScopedResource() }
        if stale {
            let orders: [URL.BookmarkCreationOptions] = kind == "file"
                ? [[], .minimalBookmark] : [.minimalBookmark, []]
            for opt in orders {
                if let fresh = try? url.bookmarkData(options: opt,
                                                     includingResourceValuesForKeys: nil,
                                                     relativeTo: nil) {
                    let name = kind == "file" ? displayPlace(url) : url.lastPathComponent
                    let js = "window.__backupBookmarkRefreshed && window.__backupBookmarkRefreshed("
                        + "\(jsString(kind)), \(jsString(fresh.base64EncodedString())), \(jsString(name)))"
                    DispatchQueue.main.async { [weak self] in
                        self?.webView.evaluateJavaScript(js, completionHandler: nil)
                    }
                    break
                }
            }
        }
        let (value, reason) = body(url)
        return BookmarkResult(value: value, reason: reason)
    }

    private func autoBackupToCustomDir(bookmarkB64: String, name: String, text: String) {
        let fileName = name.isEmpty ? backupName : name
        var place = ""
        let result = withBookmark(bookmarkB64, kind: "dir") { dir -> (Bool, String?) in
            let url = dir.appendingPathComponent(fileName)
            let (ok, reason) = writeText(text, to: url, inDir: true)
            if ok { place = displayPlace(url) }
            return (ok, reason)
        }
        if result.value == true {
            reportBackup(ok: true, place: place, customFailed: false)
            return
        }
        let reason = result.reason ?? "写入所选文件夹失败"
        let ok = writeDocumentsFile(name: fileName, text: text) != nil
        reportBackup(ok: ok, place: "本机 Documents", customFailed: true, reason: reason)
    }

    private func autoBackupToCustomFile(bookmarkB64: String, name: String, text: String) {
        let fileName = name.isEmpty ? backupName : name
        var place = ""
        let result = withBookmark(bookmarkB64, kind: "file") { url -> (Bool, String?) in
            // 单文件授权没有所在文件夹权限：只直写覆写同一文件。
            let (ok, reason) = writeText(text, to: url, inDir: false)
            if ok { place = displayPlace(url) }
            return (ok, reason)
        }
        if result.value == true {
            reportBackup(ok: true, place: place, customFailed: false)
            return
        }
        let reason = result.reason ?? "写入所选文件失败"
        let ok = writeDocumentsFile(name: fileName, text: text) != nil
        reportBackup(ok: ok, place: "本机 Documents", customFailed: true, reason: reason)
    }

    private func readCustomFileBackup(bookmarkB64: String) -> String {
        let result = withBookmark(bookmarkB64, kind: "file") { url -> (String, String?) in
            readText(url)
        }
        if let text = result.value, !text.isEmpty { lastBackupError = ""; return text }
        lastBackupError = result.reason ?? "所选备份文件读不到"
        return ""
    }

    private func readCustomDirBackup(bookmarkB64: String) -> String {
        let result = withBookmark(bookmarkB64, kind: "dir") { dir -> (String, String?) in
            readText(dir.appendingPathComponent(backupName))
        }
        if let text = result.value, !text.isEmpty { lastBackupError = ""; return text }
        lastBackupError = result.reason ?? "所选文件夹里的备份读不到"
        return ""
    }

    /// 协调读，错误透传。返回 (内容, 失败原因)。
    private func readText(_ url: URL) -> (String, String?) {
        var result = ""
        var innerError: Error?
        var coordError: NSError?
        NSFileCoordinator().coordinate(readingItemAt: url, options: [.withoutChanges],
                                       error: &coordError) { readURL in
            do { result = try String(contentsOf: readURL, encoding: .utf8) }
            catch { innerError = error }
        }
        if let coordError {
            return ("", shortReason(coordError, fallback: "读取备份被系统拒绝"))
        }
        if let innerError {
            return ("", shortReason(innerError, fallback: "备份文件不存在或读不了"))
        }
        return (result, nil)
    }

    /// 覆写并读回校验，逐级换写法、收集真实错误，不假报成功：
    /// 文件夹内：协调原子写 → 协调直写 → 普通直写；
    /// 单文件：普通直写 → 协调直写（不用 .forReplacing/原子写，
    /// 它们要在所在文件夹建临时文件，单文件授权必被拒绝）。
    private func writeText(_ text: String, to url: URL, inDir: Bool) -> (Bool, String?) {
        let data = Data(text.utf8)
        var lastError: Error?
        func plain(_ options: Data.WritingOptions) -> Bool {
            do { try data.write(to: url, options: options); return true }
            catch { lastError = error; return false }
        }
        func coordinated(_ options: Data.WritingOptions, replacing: Bool) -> Bool {
            var ok = false
            var coordError: NSError?
            NSFileCoordinator().coordinate(
                writingItemAt: url,
                options: replacing ? .forReplacing : [],
                error: &coordError) { writeURL in
                do { try data.write(to: writeURL, options: options); ok = true }
                catch { lastError = error }
            }
            if let coordError { lastError = coordError; return false }
            return ok
        }
        let attempts: [() -> Bool] = inDir
            ? [{ coordinated([.atomic], replacing: true) },
               { coordinated([], replacing: false) },
               { plain([]) }]
            : [{ plain([]) },
               { coordinated([], replacing: false) }]
        for attempt in attempts {
            if attempt() {
                let (back, _) = readText(url)
                if back == text { return (true, nil) }
                lastError = nil
            }
        }
        if let lastError {
            return (false, shortReason(lastError, fallback: "写入被系统拒绝"))
        }
        return (false, "写完读回不一致，这个位置可能同步未完成或空间不足")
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
