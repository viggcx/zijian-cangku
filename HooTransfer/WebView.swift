import Photos
import SwiftUI
import UniformTypeIdentifiers
import WebKit

struct WebView: UIViewRepresentable {
    @ObservedObject var state: AppState
    private let startURL = URL(string: "https://eee.xyz.ci/")!

    func makeCoordinator() -> Coordinator {
        Coordinator(state: state)
    }

    func makeUIView(context: Context) -> WKWebView {
        let configuration = WKWebViewConfiguration()
        configuration.userContentController.add(context.coordinator, name: "hooShare")
        configuration.websiteDataStore = .default()
        configuration.allowsInlineMediaPlayback = true
        configuration.mediaTypesRequiringUserActionForPlayback = []
        configuration.defaultWebpagePreferences.allowsContentJavaScript = true

        let webView = WKWebView(frame: .zero, configuration: configuration)
        webView.navigationDelegate = context.coordinator
        webView.uiDelegate = context.coordinator
        webView.allowsBackForwardNavigationGestures = true
        webView.scrollView.alwaysBounceVertical = true

        let refresh = UIRefreshControl()
        refresh.addTarget(context.coordinator, action: #selector(Coordinator.reload), for: .valueChanged)
        webView.scrollView.refreshControl = refresh
        context.coordinator.webView = webView
        context.coordinator.refreshControl = refresh

        var request = URLRequest(url: startURL)
        request.setValue("zh-CN,zh-Hans;q=0.9,zh;q=0.8", forHTTPHeaderField: "Accept-Language")
        request.cachePolicy = .reloadIgnoringLocalAndRemoteCacheData
        request.setValue("no-cache", forHTTPHeaderField: "Cache-Control")
        webView.load(request)
        return webView
    }

    func updateUIView(_ uiView: WKWebView, context: Context) {
        // App 运行中从「文件」打开新文件时，通知网页取走
        if !state.sharedFileURLs.isEmpty,
           context.coordinator.lastSharedCount != state.sharedFileURLs.count {
            context.coordinator.lastSharedCount = state.sharedFileURLs.count
            uiView.evaluateJavaScript(
                "window.sharedHandled=false;window.handleSharedIncoming&&handleSharedIncoming()",
                completionHandler: nil
            )
        }
    }

    final class Coordinator: NSObject, WKNavigationDelegate, WKUIDelegate, WKDownloadDelegate, WKScriptMessageHandler {
        private weak var state: AppState?
        weak var webView: WKWebView?
        weak var refreshControl: UIRefreshControl?
        private var downloadDestinations: [ObjectIdentifier: URL] = [:]
        var lastSharedCount = 0

        init(state: AppState) {
            self.state = state
        }

        // 网页取「文件」打开进来的分享文件：meta / chunk / clear
        func userContentController(
            _ userContentController: WKUserContentController,
            didReceive message: WKScriptMessage
        ) {
            guard message.name == "hooShare",
                  let body = message.body as? [String: Any],
                  let action = body["action"] as? String else { return }
            let files = state?.sharedFileURLs ?? []
            switch action {
            case "meta":
                if files.isEmpty {
                    evaluate("window.__hooNativeMeta && window.__hooNativeMeta('null')")
                    return
                }
                var items: [[String: Any]] = []
                for url in files {
                    let attrs = try? FileManager.default.attributesOfItem(atPath: url.path)
                    let size = (attrs?[.size] as? NSNumber)?.int64Value ?? 0
                    let name = url.lastPathComponent
                        .replacingOccurrences(
                            of: "^[0-9A-Fa-f-]{36}-",
                            with: "",
                            options: .regularExpression
                        )
                    items.append(["name": name, "type": "", "size": size])
                }
                let meta: [String: Any] = ["text": "", "files": items]
                if let data = try? JSONSerialization.data(withJSONObject: meta),
                   let json = String(data: data, encoding: .utf8) {
                    evaluate("window.__hooNativeMeta && window.__hooNativeMeta(\(jsString(json)))")
                }
            case "chunk":
                let index = (body["index"] as? NSNumber)?.intValue ?? -1
                let offset = (body["offset"] as? NSNumber)?.int64Value ?? 0
                let length = min((body["length"] as? NSNumber)?.intValue ?? 262144, 262144)
                var base64 = ""
                if files.indices.contains(index),
                   let handle = try? FileHandle(forReadingFrom: files[index]) {
                    defer { try? handle.close() }
                    try? handle.seek(toOffset: UInt64(max(0, offset)))
                    if let data = try? handle.read(upToCount: length) {
                        base64 = data.base64EncodedString()
                    }
                }
                evaluate("window.__hooNativeChunk && window.__hooNativeChunk(\(index), \(offset), \(jsString(base64)))")
            case "clear":
                for url in files { try? FileManager.default.removeItem(at: url) }
                DispatchQueue.main.async { [weak self] in
                    self?.state?.sharedFileURLs = []
                }
            default:
                break
            }
        }

        private func jsString(_ value: String) -> String {
            if let data = try? JSONSerialization.data(withJSONObject: [value]),
               let json = String(data: data, encoding: .utf8) {
                return String(json.dropFirst().dropLast())
            }
            return "''"
        }

        private func evaluate(_ script: String) {
            DispatchQueue.main.async { [weak self] in
                self?.webView?.evaluateJavaScript(script, completionHandler: nil)
            }
        }

        @objc func reload() {
            webView?.reload()
        }

        private func show(_ message: String) {
            DispatchQueue.main.async { [weak self] in
                self?.state?.message = message
            }
        }

        private func finishLoading() {
            DispatchQueue.main.async { [weak self] in
                self?.state?.isLoading = false
                self?.refreshControl?.endRefreshing()
            }
        }

        func webView(_ webView: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
            DispatchQueue.main.async { [weak self] in
                self?.state?.isLoading = true
            }
        }

        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
            finishLoading()
        }

        func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
            finishLoading()
            show("打开失败，下拉刷新试试")
        }

        func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
            finishLoading()
            show("网络连接失败，下拉刷新试试")
        }

        func webView(
            _ webView: WKWebView,
            decidePolicyFor navigationAction: WKNavigationAction,
            decisionHandler: @escaping (WKNavigationActionPolicy) -> Void
        ) {
            if navigationAction.shouldPerformDownload {
                decisionHandler(.download)
                return
            }
            if let url = navigationAction.request.url,
               let scheme = url.scheme?.lowercased(),
               !["http", "https", "about", "blob", "data"].contains(scheme) {
                UIApplication.shared.open(url)
                decisionHandler(.cancel)
                return
            }
            decisionHandler(.allow)
        }

        func webView(
            _ webView: WKWebView,
            decidePolicyFor navigationResponse: WKNavigationResponse,
            decisionHandler: @escaping (WKNavigationResponsePolicy) -> Void
        ) {
            if navigationResponse.canShowMIMEType {
                decisionHandler(.allow)
            } else {
                decisionHandler(.download)
            }
        }

        func webView(
            _ webView: WKWebView,
            navigationAction: WKNavigationAction,
            didBecome download: WKDownload
        ) {
            download.delegate = self
            show("正在接收文件…")
        }

        func webView(
            _ webView: WKWebView,
            navigationResponse: WKNavigationResponse,
            didBecome download: WKDownload
        ) {
            download.delegate = self
            show("正在接收文件…")
        }

        func download(
            _ download: WKDownload,
            decideDestinationUsing response: URLResponse,
            suggestedFilename: String,
            completionHandler: @escaping (URL?) -> Void
        ) {
            let documents = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
            let folder = documents.appendingPathComponent("Downloads", isDirectory: true)
            try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)

            var destination = folder.appendingPathComponent(suggestedFilename)
            if FileManager.default.fileExists(atPath: destination.path) {
                let base = destination.deletingPathExtension().lastPathComponent
                let ext = destination.pathExtension
                let stamp = Int(Date().timeIntervalSince1970)
                destination = folder.appendingPathComponent(ext.isEmpty ? "\(base)-\(stamp)" : "\(base)-\(stamp).\(ext)")
            }
            downloadDestinations[ObjectIdentifier(download)] = destination
            completionHandler(destination)
        }

        func downloadDidFinish(_ download: WKDownload) {
            guard let fileURL = downloadDestinations.removeValue(forKey: ObjectIdentifier(download)) else {
                show("文件已保存")
                return
            }
            saveMediaToPhotosIfNeeded(fileURL)
        }

        func download(_ download: WKDownload, didFailWithError error: Error, resumeData: Data?) {
            downloadDestinations.removeValue(forKey: ObjectIdentifier(download))
            show("文件接收失败，请重试")
        }

        private func saveMediaToPhotosIfNeeded(_ fileURL: URL) {
            let ext = fileURL.pathExtension.lowercased()
            let imageExtensions = ["jpg", "jpeg", "png", "gif", "heic", "heif", "webp"]
            let videoExtensions = ["mp4", "mov", "m4v"]
            guard imageExtensions.contains(ext) || videoExtensions.contains(ext) else {
                show("文件已保存到 App 的 Downloads 文件夹")
                return
            }

            PHPhotoLibrary.requestAuthorization(for: .addOnly) { [weak self] status in
                guard status == .authorized || status == .limited else {
                    self?.show("文件已保存；允许相册权限后可自动存相册")
                    return
                }
                PHPhotoLibrary.shared().performChanges {
                    if imageExtensions.contains(ext) {
                        PHAssetChangeRequest.creationRequestForAssetFromImage(atFileURL: fileURL)
                    } else {
                        PHAssetChangeRequest.creationRequestForAssetFromVideo(atFileURL: fileURL)
                    }
                } completionHandler: { [weak self] success, _ in
                    self?.show(success ? "已自动保存到相册" : "文件已保存到 App 的 Downloads 文件夹")
                }
            }
        }

        func webView(
            _ webView: WKWebView,
            runJavaScriptAlertPanelWithMessage message: String,
            initiatedByFrame frame: WKFrameInfo,
            completionHandler: @escaping () -> Void
        ) {
            presentAlert(title: "互传", message: message) { completionHandler() }
        }

        func webView(
            _ webView: WKWebView,
            runJavaScriptConfirmPanelWithMessage message: String,
            initiatedByFrame frame: WKFrameInfo,
            completionHandler: @escaping (Bool) -> Void
        ) {
            guard let presenter = topViewController() else {
                completionHandler(false)
                return
            }
            let alert = UIAlertController(title: "互传", message: message, preferredStyle: .alert)
            alert.addAction(UIAlertAction(title: "取消", style: .cancel) { _ in completionHandler(false) })
            alert.addAction(UIAlertAction(title: "确定", style: .default) { _ in completionHandler(true) })
            presenter.present(alert, animated: true)
        }

        private func presentAlert(title: String, message: String, completion: @escaping () -> Void) {
            guard let presenter = topViewController() else {
                completion()
                return
            }
            let alert = UIAlertController(title: title, message: message, preferredStyle: .alert)
            alert.addAction(UIAlertAction(title: "好", style: .default) { _ in completion() })
            presenter.present(alert, animated: true)
        }

        private func topViewController() -> UIViewController? {
            let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
            var controller = scenes.flatMap(\.windows).first(where: \.isKeyWindow)?.rootViewController
            while let presented = controller?.presentedViewController {
                controller = presented
            }
            return controller
        }
    }
}
