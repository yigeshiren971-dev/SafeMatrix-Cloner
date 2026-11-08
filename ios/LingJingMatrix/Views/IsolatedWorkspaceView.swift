import SwiftUI
import WebKit

@MainActor
final class CloneWebViewStore: NSObject, ObservableObject, WKNavigationDelegate, WKUIDelegate {
    @Published var currentTitle: String = ""
    @Published var currentURLString: String = ""
    @Published var isLoading: Bool = false
    @Published var estimatedProgress: Double = 0.0
    @Published var canGoBack: Bool = false
    @Published var canGoForward: Bool = false
    @Published var isDesktopMode: Bool = false

    let clone: CloneInstance
    let webView: WKWebView
    private var observations: [NSKeyValueObservation] = []

    init(clone: CloneInstance) {
        self.clone = clone
        let config = IdentityIsolationEngine.makeWebViewConfiguration(for: clone)
        self.webView = WKWebView(frame: .zero, configuration: config)
        super.init()

        self.webView.customUserAgent = IdentityIsolationEngine.userAgent(for: clone, desktopMode: false)
        self.webView.navigationDelegate = self
        self.webView.uiDelegate = self
        self.webView.allowsBackForwardNavigationGestures = true
        self.webView.scrollView.contentInsetAdjustmentBehavior = .automatic

        setupObservers()

        let netFixKey = "ljm_v140_netfix_\(clone.id.uuidString)"
        if !UserDefaults.standard.bool(forKey: netFixKey) {
            UserDefaults.standard.set(true, forKey: netFixKey)
            Task { @MainActor [weak self] in
                guard let self = self else { return }
                await IdentityIsolationEngine.repairNetworkSession(for: clone, webView: nil)
                self.loadInitialURL()
            }
        } else {
            loadInitialURL()
        }
    }

    private func setupObservers() {
        observations.append(webView.observe(\.isLoading, options: [.new]) { [weak self] wv, _ in
            Task { @MainActor in self?.isLoading = wv.isLoading }
        })
        observations.append(webView.observe(\.estimatedProgress, options: [.new]) { [weak self] wv, _ in
            Task { @MainActor in self?.estimatedProgress = wv.estimatedProgress }
        })
        observations.append(webView.observe(\.title, options: [.new]) { [weak self] wv, _ in
            Task { @MainActor in self?.currentTitle = wv.title ?? "" }
        })
        observations.append(webView.observe(\.url, options: [.new]) { [weak self] wv, _ in
            Task { @MainActor in self?.currentURLString = wv.url?.absoluteString ?? "" }
        })
        observations.append(webView.observe(\.canGoBack, options: [.new]) { [weak self] wv, _ in
            Task { @MainActor in self?.canGoBack = wv.canGoBack }
        })
        observations.append(webView.observe(\.canGoForward, options: [.new]) { [weak self] wv, _ in
            Task { @MainActor in self?.canGoForward = wv.canGoForward }
        })
    }

    func loadInitialURL() {
        guard let url = URL(string: clone.workspaceURL) else { return }
        webView.load(URLRequest(url: url))
    }

    func loadURLString(_ raw: String) {
        var str = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !str.isEmpty else { return }
        if !str.lowercased().hasPrefix("http://") && !str.lowercased().hasPrefix("https://") {
            str = "https://" + str
        }
        if let url = URL(string: str) {
            webView.load(URLRequest(url: url))
        }
    }

    func reload() {
        webView.reload()
    }

    func goBack() {
        if webView.canGoBack { webView.goBack() }
    }

    func goForward() {
        if webView.canGoForward { webView.goForward() }
    }

    func toggleDesktopMode() {
        isDesktopMode.toggle()
        webView.customUserAgent = IdentityIsolationEngine.userAgent(for: clone, desktopMode: isDesktopMode)
        if isDesktopMode && clone.sourceBundleId == "com.taobao.idlefish" {
            loadURLString("https://www.goofish.com")
        } else if !isDesktopMode && clone.sourceBundleId == "com.taobao.idlefish" {
            loadURLString("https://h5.m.goofish.com")
        } else {
            webView.reloadFromOrigin()
        }
    }

    func repairNetwork() async {
        await IdentityIsolationEngine.repairNetworkSession(for: clone, webView: webView)
    }

    // Handle target="_blank" links inside the same isolated container
    func webView(
        _ webView: WKWebView,
        createWebViewWith configuration: WKWebViewConfiguration,
        for navigationAction: WKNavigationAction,
        windowFeatures: WKWindowFeatures
    ) -> WKWebView? {
        if navigationAction.targetFrame == nil || !(navigationAction.targetFrame!.isMainFrame) {
            webView.load(navigationAction.request)
        }
        return nil
    }

    func webView(
        _ webView: WKWebView,
        decidePolicyFor navigationAction: WKNavigationAction,
        decisionHandler: @escaping (WKNavigationActionPolicy) -> Void
    ) {
        if let url = navigationAction.request.url,
           let scheme = url.scheme?.lowercased(),
           scheme != "http" && scheme != "https" && scheme != "about" && scheme != "blob" && scheme != "data" {
            // Prevent external jump to host native app so clone session stays strictly inside this isolated container
            decisionHandler(.cancel)
            return
        }
        decisionHandler(.allow)
    }
}

@MainActor
final class CloneSessionManager: ObservableObject {
    static let shared = CloneSessionManager()
    private var stores: [UUID: CloneWebViewStore] = [:]

    func store(for clone: CloneInstance) -> CloneWebViewStore {
        if let existing = stores[clone.id], existing.clone.dataStoreId == clone.dataStoreId {
            return existing
        }
        let created = CloneWebViewStore(clone: clone)
        stores[clone.id] = created
        return created
    }

    func invalidate(cloneId: UUID) {
        stores.removeValue(forKey: cloneId)
    }
}

struct WebViewContainerRepresentable: UIViewRepresentable {
    @ObservedObject var store: CloneWebViewStore

    func makeUIView(context: Context) -> WKWebView {
        return store.webView
    }

    func updateUIView(_ uiView: WKWebView, context: Context) {}
}

struct IsolatedWorkspaceView: View {
    @ObservedObject var repository: CloneRepository
    @State var activeClone: CloneInstance
    let onClose: () -> Void

    @State private var showAddressEditor = false
    @State private var addressInput = ""
    @State private var showShareSheet = false
    @State private var toastText: String?

    private var activeStore: CloneWebViewStore {
        CloneSessionManager.shared.store(for: activeClone)
    }

    private var siblingClones: [CloneInstance] {
        repository.clones
            .filter { $0.sourceBundleId == activeClone.sourceBundleId }
            .sorted { $0.cloneIndex < $1.cloneIndex }
    }

    var body: some View {
        ZStack(alignment: .bottom) {
            Color(hex: "#0A0E17").ignoresSafeArea()

            VStack(spacing: 0) {
                // Top Control Header
                topHeaderBar

                // Multi-Clone Instant Switcher Bar (when multiple clones exist)
                if siblingClones.count > 1 {
                    siblingSwitcherBar
                }

                // Progress Indicator
                if activeStore.isLoading {
                    ProgressView(value: max(0.08, activeStore.estimatedProgress))
                        .tint(Color(hex: "#00E5FF"))
                        .background(Color(hex: "#121926"))
                }

                // Isolated WebView Workspace (keyed by activeClone.id + dataStoreId)
                WebViewContainerRepresentable(store: activeStore)
                    .id("\(activeClone.id.uuidString)_\(activeClone.dataStoreId.uuidString)")
                    .frame(maxWidth: .infinity, maxHeight: .infinity)

                // Bottom Navigation Toolbar
                bottomNavigationBar
            }

            if let msg = toastText {
                Text(msg)
                    .font(.system(size: 13, weight: .medium))
                    .foregroundColor(.white)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 10)
                    .background(Color(hex: "#1B2436").opacity(0.96))
                    .clipShape(Capsule())
                    .overlay(Capsule().stroke(Color(hex: "#00E5FF").opacity(0.4), lineWidth: 1))
                    .padding(.bottom, 64)
                    .transition(.opacity)
            }
        }
        .preferredColorScheme(.dark)
        .alert("切换访问入口地址", isPresented: $showAddressEditor) {
            TextField("输入网址 (如 https://www.goofish.com)", text: $addressInput)
                .keyboardType(.URL)
                .textInputAutocapitalization(.never)
            Button("取消", role: .cancel) {}
            Button("前往") {
                repository.updateWorkspaceURL(cloneId: activeClone.id, newURL: addressInput)
                activeStore.loadURLString(addressInput)
            }
        } message: {
            Text("当前分身「\(activeClone.customName)」的数据与登录态将保持完全独立。")
        }
        .sheet(isPresented: $showShareSheet) {
            if let ipaURL = activeClone.nativeIpaURL {
                ShareSheetView(items: [ipaURL])
            }
        }
    }

    private var topHeaderBar: some View {
        HStack(spacing: 10) {
            Button(action: onClose) {
                HStack(spacing: 4) {
                    Image(systemName: "chevron.left")
                        .font(.system(size: 15, weight: .bold))
                    Text("矩阵")
                        .font(.system(size: 14, weight: .semibold))
                }
                .foregroundColor(Color(hex: "#00E5FF"))
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .background(Color(hex: "#162032"))
                .clipShape(Capsule())
            }

            // Current Clone Title & Slot Badge
            HStack(spacing: 6) {
                ZStack {
                    RoundedRectangle(cornerRadius: 6)
                        .fill(Color(hex: activeClone.brandColorHex))
                        .frame(width: 24, height: 24)
                    Text(activeClone.iconText)
                        .font(.system(size: 12, weight: .bold))
                        .foregroundColor(.white)
                }

                VStack(alignment: .leading, spacing: 1) {
                    HStack(spacing: 5) {
                        Text(activeClone.customName)
                            .font(.system(size: 14, weight: .bold))
                            .foregroundColor(.white)
                            .lineLimit(1)

                        Text("#\(activeClone.cloneIndex) 独立空间")
                            .font(.system(size: 10, weight: .semibold))
                            .foregroundColor(Color(hex: "#00E676"))
                            .padding(.horizontal, 6)
                            .padding(.vertical, 2)
                            .background(Color(hex: "#00E676").opacity(0.14))
                            .clipShape(Capsule())
                    }

                    Text("容器ID: \(activeClone.dataStoreId.uuidString.prefix(8)) · 账号已隔离")
                        .font(.system(size: 10))
                        .foregroundColor(Color(hex: "#7F8FA6"))
                        .lineLimit(1)
                }
            }

            Spacer()

            // Quick Actions Menu
            Menu {
                Button {
                    Task {
                        await activeStore.repairNetwork()
                        showToast("已修复分身网络令牌并重新连接")
                    }
                } label: {
                    Label("修复网络异常 (刷新令牌)", systemImage: "wifi.exclamationmark")
                }

                Button {
                    activeStore.toggleDesktopMode()
                    showToast(activeStore.isDesktopMode ? "已切换为桌面网页模式" : "已切换为移动触屏模式")
                } label: {
                    Label(activeStore.isDesktopMode ? "切换为移动触屏模式" : "切换为桌面网页模式", systemImage: "desktopcomputer")
                }

                Button {
                    addressInput = activeStore.currentURLString.isEmpty ? activeClone.workspaceURL : activeStore.currentURLString
                    showAddressEditor = true
                } label: {
                    Label("修改入口网址", systemImage: "globe")
                }

                if activeClone.hasNativeIpa {
                    Button {
                        launchNativeCloneScheme()
                    } label: {
                        Label("拉起桌面原生分身 (#\(activeClone.cloneIndex))", systemImage: "arrow.up.forward.app")
                    }

                    Button {
                        showShareSheet = true
                    } label: {
                        Label("导出独立分身 IPA 安装包", systemImage: "square.and.arrow.up")
                    }
                }

                Divider()

                Button(role: .destructive) {
                    Task {
                        await repository.resetCloneData(cloneId: activeClone.id)
                        CloneSessionManager.shared.invalidate(cloneId: activeClone.id)
                        if let updated = repository.clones.first(where: { $0.id == activeClone.id }) {
                            activeClone = updated
                        }
                        showToast("已重置「\(activeClone.customName)」独立登录态")
                    }
                } label: {
                    Label("清空此分身账号登录态", systemImage: "trash")
                }
            } label: {
                Image(systemName: "ellipsis.circle.fill")
                    .font(.system(size: 22))
                    .foregroundColor(Color(hex: "#94A3B8"))
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
        .background(Color(hex: "#101726"))
    }

    private var siblingSwitcherBar: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                Text("多号秒切:")
                    .font(.system(size: 11, weight: .medium))
                    .foregroundColor(Color(hex: "#7F8FA6"))

                ForEach(siblingClones) { item in
                    let isSelected = item.id == activeClone.id
                    Button {
                        if item.id != activeClone.id {
                            repository.markLaunched(cloneId: item.id)
                            activeClone = item
                            showToast("已切换至「\(item.customName)」独立容器")
                        }
                    } label: {
                        HStack(spacing: 4) {
                            Circle()
                                .fill(isSelected ? Color(hex: "#00E676") : Color(hex: "#64748B"))
                                .frame(width: 6, height: 6)
                            Text(item.customName)
                                .font(.system(size: 12, weight: isSelected ? .bold : .medium))
                                .foregroundColor(isSelected ? .white : Color(hex: "#94A3B8"))
                        }
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .background(isSelected ? Color(hex: "#00E5FF").opacity(0.22) : Color(hex: "#172033"))
                        .overlay(
                            Capsule().stroke(
                                isSelected ? Color(hex: "#00E5FF") : Color.clear,
                                lineWidth: 1
                            )
                        )
                        .clipShape(Capsule())
                    }
                }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 7)
        }
        .background(Color(hex: "#0D1320"))
    }

    private var bottomNavigationBar: some View {
        HStack {
            Button {
                activeStore.goBack()
            } label: {
                Image(systemName: "chevron.backward")
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundColor(activeStore.canGoBack ? .white : Color(hex: "#475569"))
                    .frame(maxWidth: .infinity)
            }
            .disabled(!activeStore.canGoBack)

            Button {
                activeStore.goForward()
            } label: {
                Image(systemName: "chevron.forward")
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundColor(activeStore.canGoForward ? .white : Color(hex: "#475569"))
                    .frame(maxWidth: .infinity)
            }
            .disabled(!activeStore.canGoForward)

            Button {
                activeStore.reload()
            } label: {
                Image(systemName: "arrow.clockwise")
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundColor(.white)
                    .frame(maxWidth: .infinity)
            }

            Button {
                activeStore.loadInitialURL()
            } label: {
                Image(systemName: "house")
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundColor(.white)
                    .frame(maxWidth: .infinity)
            }
        }
        .padding(.vertical, 10)
        .background(Color(hex: "#101726"))
    }

    private func launchNativeCloneScheme() {
        guard let url = URL(string: "\(activeClone.isolatedURLScheme)://") else { return }
        UIApplication.shared.open(url) { success in
            if !success {
                showToast("请先导出并安装该分身的独立 IPA 包")
            }
        }
    }

    private func showToast(_ text: String) {
        withAnimation {
            toastText = text
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 2.0) {
            withAnimation {
                if toastText == text {
                    toastText = nil
                }
            }
        }
    }
}

struct ShareSheetView: UIViewControllerRepresentable {
    let items: [Any]

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: items, applicationActivities: nil)
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}
