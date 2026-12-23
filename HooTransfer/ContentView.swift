import SwiftUI

final class AppState: ObservableObject {
    @Published var isLoading = true
    @Published var message: String?
    // 「文件」App 里打开到互传的文件（复制到 App 内，网页通过 hooShare 桥分片读取）
    @Published var sharedFileURLs: [URL] = []

    func acceptSharedFile(_ url: URL) {
        let accessing = url.startAccessingSecurityScopedResource()
        defer { if accessing { url.stopAccessingSecurityScopedResource() } }
        let documents = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let folder = documents.appendingPathComponent("SharedInbox", isDirectory: true)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let dest = folder.appendingPathComponent("\(UUID().uuidString)-\(url.lastPathComponent)")
        do {
            try FileManager.default.copyItem(at: url, to: dest)
            sharedFileURLs.append(dest)
            message = "已收到文件，确认后发送"
        } catch {
            message = "文件接收失败，请重试"
        }
    }
}

struct ContentView: View {
    @StateObject private var state = AppState()

    var body: some View {
        ZStack(alignment: .bottom) {
            WebView(state: state)
                .ignoresSafeArea()

            if state.isLoading {
                VStack {
                    ProgressView()
                        .controlSize(.large)
                    Text("正在打开互传…")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
                .padding(20)
                .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 18))
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            }

            if let message = state.message {
                Text(message)
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 10)
                    .background(Color.black.opacity(0.78), in: Capsule())
                    .padding(.bottom, 24)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
            }
        }
        .onOpenURL { url in
            if url.isFileURL {
                state.acceptSharedFile(url)
            }
        }
        .animation(.easeInOut(duration: 0.25), value: state.message)
        .onChange(of: state.message) { newValue in
            guard newValue != nil else { return }
            DispatchQueue.main.asyncAfter(deadline: .now() + 3) {
                state.message = nil
            }
        }
    }
}
