import SwiftUI
import UniformTypeIdentifiers

struct MainMatrixView: View {
    @StateObject private var repository = CloneRepository()
    @State private var showCreateSheet = false
    @State private var activeWorkspaceClone: CloneInstance?
    @State private var cloneToRename: CloneInstance?
    @State private var renameInput = ""
    @State private var cloneForIPAExport: CloneInstance?
    @State private var cloneTargetForIPAAttach: CloneInstance?
    @State private var showSingleIPAImporter = false
    @State private var toastMessage: String?

    var body: some View {
        ZStack(alignment: .bottom) {
            Color(hex: "#0A0E17").ignoresSafeArea()

            VStack(spacing: 0) {
                headerBar

                ScrollView {
                    VStack(spacing: 16) {
                        summaryBannerCard

                        if repository.clones.isEmpty {
                            emptyStateCard
                        } else {
                            sectionTitleRow
                            LazyVStack(spacing: 12) {
                                ForEach(repository.clones) { clone in
                                    cloneItemCard(clone)
                                }
                            }
                        }

                        Spacer(minLength: 96)
                    }
                    .padding(.horizontal, 16)
                    .padding(.top, 8)
                }
            }

            // Bottom Floating Action Button
            Button {
                showCreateSheet = true
            } label: {
                HStack(spacing: 8) {
                    Image(systemName: "plus")
                        .font(.system(size: 16, weight: .bold))
                    Text("创建应用分身")
                        .font(.system(size: 16, weight: .bold))
                }
                .foregroundColor(Color(hex: "#0A0E17"))
                .padding(.horizontal, 26)
                .padding(.vertical, 15)
                .background(
                    LinearGradient(
                        colors: [Color(hex: "#00E5FF"), Color(hex: "#00C4FF")],
                        startPoint: .leading,
                        endPoint: .trailing
                    )
                )
                .clipShape(Capsule())
                .shadow(color: Color(hex: "#00E5FF").opacity(0.35), radius: 12, x: 0, y: 6)
            }
            .padding(.bottom, 22)

            if repository.isProcessingIPA {
                processingOverlay
            }

            if let msg = toastMessage {
                Text(msg)
                    .font(.system(size: 13, weight: .medium))
                    .foregroundColor(.white)
                    .padding(.horizontal, 18)
                    .padding(.vertical, 11)
                    .background(Color(hex: "#1B2436").opacity(0.96))
                    .clipShape(Capsule())
                    .overlay(Capsule().stroke(Color(hex: "#00E5FF").opacity(0.45), lineWidth: 1))
                    .padding(.bottom, 86)
                    .transition(.opacity)
            }
        }
        .preferredColorScheme(.dark)
        .fullScreenCover(item: $activeWorkspaceClone) { clone in
            IsolatedWorkspaceView(
                repository: repository,
                activeClone: clone,
                onClose: { activeWorkspaceClone = nil }
            )
        }
        .sheet(isPresented: $showCreateSheet) {
            CreateCloneSheetView(
                repository: repository,
                onCreated: { createdList in
                    showCreateSheet = false
                    if let first = createdList.first {
                        showToast("已创建「\(first.customName)」等 \(createdList.count) 个独立分身")
                    }
                }
            )
        }
        .sheet(item: $cloneForIPAExport) { clone in
            if let url = clone.nativeIpaURL {
                ShareSheetView(items: [url])
            }
        }
        .fileImporter(
            isPresented: $showSingleIPAImporter,
            allowedContentTypes: [UTType(filenameExtension: "ipa") ?? .data, .archive, .data],
            allowsMultipleSelection: false
        ) { result in
            guard let target = cloneTargetForIPAAttach else { return }
            switch result {
            case .success(let urls):
                guard let url = urls.first else { return }
                Task {
                    do {
                        let updated = try await repository.attachIPAToClone(cloneId: target.id, ipaURL: url)
                        showToast("已生成「\(updated.customName)」独立包名 IPA")
                        cloneForIPAExport = updated
                    } catch {
                        showToast(error.localizedDescription)
                    }
                }
            case .failure(let err):
                showToast("读取 IPA 失败: \(err.localizedDescription)")
            }
        }
        .alert(
            "修改分身名称",
            isPresented: Binding(
                get: { cloneToRename != nil },
                set: { if !$0 { cloneToRename = nil } }
            )
        ) {
            TextField("请输入分身名称", text: $renameInput)
            Button("取消", role: .cancel) { cloneToRename = nil }
            Button("保存") {
                if let target = cloneToRename {
                    repository.renameClone(cloneId: target.id, newName: renameInput)
                    showToast("已更新名称")
                }
                cloneToRename = nil
            }
        }
    }

    private var headerBar: some View {
        HStack(spacing: 12) {
            // LingJing Matrix Hexagon + Dual Ring Emblem
            ZStack {
                RoundedRectangle(cornerRadius: 12)
                    .fill(
                        LinearGradient(
                            colors: [Color(hex: "#00E5FF"), Color(hex: "#7C4DFF")],
                            startPoint: .topLeading,
                            endPoint: .bottomTrailing
                        )
                    )
                    .frame(width: 42, height: 42)

                Image(systemName: "square.stack.3d.up.fill")
                    .font(.system(size: 20, weight: .bold))
                    .foregroundColor(Color(hex: "#0A0E17"))
            }

            VStack(alignment: .leading, spacing: 2) {
                Text("灵境矩阵")
                    .font(.system(size: 20, weight: .bold))
                    .foregroundColor(.white)
                Text("无限应用分身 · 极速独立空间")
                    .font(.system(size: 12))
                    .foregroundColor(Color(hex: "#7F8FA6"))
            }

            Spacer()

            Text("v1.9.1")
                .font(.system(size: 11, weight: .bold))
                .foregroundColor(Color(hex: "#00E5FF"))
                .padding(.horizontal, 10)
                .padding(.vertical, 5)
                .background(Color(hex: "#121E31"))
                .clipShape(Capsule())
                .overlay(
                    Capsule().stroke(Color(hex: "#00E5FF").opacity(0.35), lineWidth: 1)
                )
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
    }

    private var summaryBannerCard: some View {
        HStack {
            VStack(alignment: .leading, spacing: 6) {
                Text("分身空间总览")
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundColor(Color(hex: "#00E5FF"))

                Text("已创建 \(repository.clones.count) 个独立分身")
                    .font(.system(size: 20, weight: .bold))
                    .foregroundColor(.white)

                Text("支持同一应用无限多开，各分身账号与存储完全独立")
                    .font(.system(size: 12))
                    .foregroundColor(Color(hex: "#8E9BAE"))
            }

            Spacer()

            Button {
                showCreateSheet = true
            } label: {
                Text("+ 新建分身")
                    .font(.system(size: 13, weight: .bold))
                    .foregroundColor(Color(hex: "#0A0E17"))
                    .padding(.horizontal, 14)
                    .padding(.vertical, 10)
                    .background(Color(hex: "#00E5FF"))
                    .clipShape(RoundedRectangle(cornerRadius: 12))
            }
        }
        .padding(18)
        .background(
            LinearGradient(
                colors: [Color(hex: "#151F33"), Color(hex: "#121926")],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
        )
        .clipShape(RoundedRectangle(cornerRadius: 18))
        .overlay(
            RoundedRectangle(cornerRadius: 18)
                .stroke(Color(hex: "#00E5FF").opacity(0.22), lineWidth: 1)
        )
    }

    private var emptyStateCard: some View {
        VStack(spacing: 14) {
            ZStack {
                Circle()
                    .fill(Color(hex: "#162238"))
                    .frame(width: 68, height: 68)
                Image(systemName: "plus.square.on.square")
                    .font(.system(size: 28, weight: .semibold))
                    .foregroundColor(Color(hex: "#00E5FF"))
            }

            Text("暂无应用分身")
                .font(.system(size: 17, weight: .bold))
                .foregroundColor(.white)

            Text("可创建独立应用空间，具体登录方式以应用平台规则为准。微信严禁使用第三方分身登录，违规可能导致封号。")
                .font(.system(size: 13))
                .foregroundColor(Color(hex: "#7F8FA6"))
                .multilineTextAlignment(.center)
                .padding(.horizontal, 12)

            Button {
                showCreateSheet = true
            } label: {
                Text("立即选择应用创建分身")
                    .font(.system(size: 14, weight: .bold))
                    .foregroundColor(Color(hex: "#00E5FF"))
                    .padding(.horizontal, 20)
                    .padding(.vertical, 11)
                    .background(Color(hex: "#00E5FF").opacity(0.14))
                    .clipShape(RoundedRectangle(cornerRadius: 12))
                    .overlay(
                        RoundedRectangle(cornerRadius: 12)
                            .stroke(Color(hex: "#00E5FF").opacity(0.45), lineWidth: 1)
                    )
            }
            .padding(.top, 4)
        }
        .padding(28)
        .frame(maxWidth: .infinity)
        .background(Color(hex: "#121926"))
        .clipShape(RoundedRectangle(cornerRadius: 18))
    }

    private var sectionTitleRow: some View {
        HStack {
            Text("我的分身列表 (\(repository.clones.count))")
                .font(.system(size: 15, weight: .bold))
                .foregroundColor(.white)
            Spacer()
            Text("独立容器隔离运行")
                .font(.system(size: 12))
                .foregroundColor(Color(hex: "#64748B"))
        }
        .padding(.top, 4)
    }

    private func cloneItemCard(_ clone: CloneInstance) -> some View {
        HStack(spacing: 14) {
            // App Badge Icon
            ZStack(alignment: .bottomTrailing) {
                RoundedRectangle(cornerRadius: 14)
                    .fill(
                        LinearGradient(
                            colors: [
                                Color(hex: clone.brandColorHex),
                                Color(hex: clone.brandColorHex).opacity(0.75)
                            ],
                            startPoint: .topLeading,
                            endPoint: .bottomTrailing
                        )
                    )
                    .frame(width: 50, height: 50)

                Text(clone.iconText)
                    .font(.system(size: 22, weight: .bold))
                    .foregroundColor(.white)
                    .frame(width: 50, height: 50)

                Text("#\(clone.cloneIndex)")
                    .font(.system(size: 9, weight: .heavy))
                    .foregroundColor(Color(hex: "#0A0E17"))
                    .padding(.horizontal, 5)
                    .padding(.vertical, 2)
                    .background(Color(hex: "#00E5FF"))
                    .clipShape(RoundedRectangle(cornerRadius: 5))
                    .offset(x: 4, y: 4)
            }

            VStack(alignment: .leading, spacing: 5) {
                HStack(spacing: 6) {
                    Text(clone.customName)
                        .font(.system(size: 16, weight: .bold))
                        .foregroundColor(.white)
                        .lineLimit(1)

                    Text("分身 #\(clone.cloneIndex)")
                        .font(.system(size: 10, weight: .semibold))
                        .foregroundColor(Color(hex: "#B388FF"))
                        .padding(.horizontal, 6)
                        .padding(.vertical, 2)
                        .background(Color(hex: "#7C4DFF").opacity(0.18))
                        .clipShape(RoundedRectangle(cornerRadius: 5))
                }

                HStack(spacing: 6) {
                    Circle()
                        .fill(Color(hex: "#00E676"))
                        .frame(width: 6, height: 6)

                    Text(clone.hasNativeIpa ? "独立容器 + 独立IPA分身已就绪" : "独立分身已就绪 · 账号独立不串号")
                        .font(.system(size: 11, weight: .medium))
                        .foregroundColor(Color(hex: "#00E676"))
                        .lineLimit(1)
                }

                if clone.sourceBundleId == "com.tencent.xin" {
                    Text("微信严禁使用第三方分身，可能封号")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundColor(Color(hex: "#FCA5A5"))
                }

                Text("独立包名: \(clone.clonedBundleId)")
                    .font(.system(size: 10))
                    .foregroundColor(Color(hex: "#64748B"))
                    .lineLimit(1)
            }

            Spacer()

            // Launch Button
            Button {
                launchClone(clone)
            } label: {
                Text("启动")
                    .font(.system(size: 13, weight: .bold))
                    .foregroundColor(Color(hex: "#0A0E17"))
                    .padding(.horizontal, 16)
                    .padding(.vertical, 9)
                    .background(Color(hex: "#00E5FF"))
                    .clipShape(RoundedRectangle(cornerRadius: 10))
            }

            // More Actions Menu
            Menu {
                Button {
                    launchClone(clone)
                } label: {
                    Label("启动独立容器空间", systemImage: "play.fill")
                }

                if clone.hasNativeIpa {
                    Button {
                        cloneForIPAExport = clone
                    } label: {
                        Label("导出/安装独立分身 IPA", systemImage: "square.and.arrow.up")
                    }
                } else {
                    Button {
                        cloneTargetForIPAAttach = clone
                        showSingleIPAImporter = true
                    } label: {
                        Label("导入原版 IPA 生成桌面独立包", systemImage: "shippingbox.fill")
                    }
                }

                Button {
                    renameInput = clone.customName
                    cloneToRename = clone
                } label: {
                    Label("修改分身名称", systemImage: "pencil")
                }

                Button {
                    Task {
                        await repository.resetCloneData(cloneId: clone.id)
                        CloneSessionManager.shared.invalidate(cloneId: clone.id)
                        showToast("已重置「\(clone.customName)」账号数据")
                    }
                } label: {
                    Label("重置分身数据 (清空登录态)", systemImage: "arrow.counterclockwise")
                }

                Divider()

                Button(role: .destructive) {
                    Task {
                        let name = clone.customName
                        CloneSessionManager.shared.invalidate(cloneId: clone.id)
                        await repository.deleteClone(cloneId: clone.id)
                        showToast("已删除「\(name)」")
                    }
                } label: {
                    Label("删除该分身", systemImage: "trash")
                }
            } label: {
                Image(systemName: "ellipsis")
                    .font(.system(size: 16, weight: .bold))
                    .foregroundColor(Color(hex: "#7F8FA6"))
                    .frame(width: 30, height: 36)
            }
        }
        .padding(15)
        .background(Color(hex: "#121926"))
        .clipShape(RoundedRectangle(cornerRadius: 16))
        .overlay(
            RoundedRectangle(cornerRadius: 16)
                .stroke(Color.white.opacity(0.05), lineWidth: 1)
        )
        .onTapGesture {
            launchClone(clone)
        }
    }

    private var processingOverlay: some View {
        ZStack {
            Color.black.opacity(0.65).ignoresSafeArea()
            VStack(spacing: 14) {
                ProgressView()
                    .scaleEffect(1.3)
                    .tint(Color(hex: "#00E5FF"))
                Text("正在构建独立包名与独立容器 IPA...")
                    .font(.system(size: 15, weight: .bold))
                    .foregroundColor(.white)
                Text("正在重写 Info.plist BundleID 与专属 URL Scheme")
                    .font(.system(size: 12))
                    .foregroundColor(Color(hex: "#8E9BAE"))
            }
            .padding(26)
            .background(Color(hex: "#141D2E"))
            .clipShape(RoundedRectangle(cornerRadius: 18))
            .overlay(
                RoundedRectangle(cornerRadius: 18)
                    .stroke(Color(hex: "#00E5FF").opacity(0.35), lineWidth: 1)
            )
        }
    }

    private func launchClone(_ clone: CloneInstance) {
        repository.markLaunched(cloneId: clone.id)
        if let refreshed = repository.clones.first(where: { $0.id == clone.id }) {
            activeWorkspaceClone = refreshed
        } else {
            activeWorkspaceClone = clone
        }
    }

    private func showToast(_ text: String) {
        withAnimation {
            toastMessage = text
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 2.2) {
            withAnimation {
                if toastMessage == text {
                    toastMessage = nil
                }
            }
        }
    }
}

struct CreateCloneSheetView: View {
    @ObservedObject var repository: CloneRepository
    let onCreated: ([CloneInstance]) -> Void
    @Environment(\.dismiss) private var dismiss

    @State private var searchQuery = ""
    @State private var selectedCategory: AppCategory = .all
    @State private var batchCount: Int = 1
    @State private var showCustomAppDialog = false
    @State private var customAppName = ""
    @State private var customAppURL = ""
    @State private var showIPAFilePicker = false
    @State private var errorAlertText: String?

    private var filteredTemplates: [AppTemplate] {
        PresetAppCatalog.templates.filter { item in
            let matchCategory = (selectedCategory == .all) || (item.category == selectedCategory)
            let q = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            let matchQuery = q.isEmpty
                || item.name.lowercased().contains(q)
                || item.sourceBundleId.lowercased().contains(q)
                || item.subtitle.lowercased().contains(q)
            return matchCategory && matchQuery
        }
    }

    var body: some View {
        NavigationView {
            ZStack {
                Color(hex: "#0A0E17").ignoresSafeArea()

                VStack(spacing: 12) {
                    // Search Bar
                    HStack(spacing: 10) {
                        Image(systemName: "magnifyingglass")
                            .foregroundColor(Color(hex: "#7F8FA6"))
                        TextField("搜索应用名称或 Bundle ID (如 闲鱼、微信)...", text: $searchQuery)
                            .foregroundColor(.white)
                            .textInputAutocapitalization(.never)
                        if !searchQuery.isEmpty {
                            Button {
                                searchQuery = ""
                            } label: {
                                Image(systemName: "xmark.circle.fill")
                                    .foregroundColor(Color(hex: "#7F8FA6"))
                            }
                        }
                    }
                    .padding(12)
                    .background(Color(hex: "#141D2E"))
                    .clipShape(RoundedRectangle(cornerRadius: 12))
                    .padding(.horizontal, 16)

                    // Batch Count & Native IPA Import Row
                    HStack(spacing: 8) {
                        Text("单次创建个数:")
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundColor(Color(hex: "#94A3B8"))

                        ForEach([1, 2, 3, 5], id: \.self) { count in
                            Button {
                                batchCount = count
                            } label: {
                                Text("\(count)个")
                                    .font(.system(size: 12, weight: .bold))
                                    .foregroundColor(batchCount == count ? Color(hex: "#0A0E17") : .white)
                                    .padding(.horizontal, 10)
                                    .padding(.vertical, 5)
                                    .background(batchCount == count ? Color(hex: "#00E5FF") : Color(hex: "#172236"))
                                    .clipShape(Capsule())
                            }
                        }

                        Spacer()

                        Button {
                            showIPAFilePicker = true
                        } label: {
                            HStack(spacing: 4) {
                                Image(systemName: "doc.badge.plus")
                                Text("导入IPA")
                            }
                            .font(.system(size: 12, weight: .bold))
                            .foregroundColor(Color(hex: "#B388FF"))
                            .padding(.horizontal, 10)
                            .padding(.vertical, 6)
                            .background(Color(hex: "#7C4DFF").opacity(0.2))
                            .clipShape(Capsule())
                        }
                    }
                    .padding(.horizontal, 16)

                    // Category Filter Pills
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(AppCategory.allCases) { cat in
                                let selected = selectedCategory == cat
                                Button {
                                    selectedCategory = cat
                                } label: {
                                    Text(cat.rawValue)
                                        .font(.system(size: 13, weight: selected ? .bold : .medium))
                                        .foregroundColor(selected ? Color(hex: "#0A0E17") : Color(hex: "#94A3B8"))
                                        .padding(.horizontal, 14)
                                        .padding(.vertical, 7)
                                        .background(selected ? Color(hex: "#00E5FF") : Color(hex: "#141D2E"))
                                        .clipShape(Capsule())
                                }
                            }

                            Button {
                                showCustomAppDialog = true
                            } label: {
                                HStack(spacing: 4) {
                                    Image(systemName: "plus.circle")
                                    Text("自定义应用")
                                }
                                .font(.system(size: 13, weight: .semibold))
                                .foregroundColor(Color(hex: "#00E5FF"))
                                .padding(.horizontal, 14)
                                .padding(.vertical, 7)
                                .background(Color(hex: "#141D2E"))
                                .clipShape(Capsule())
                            }
                        }
                        .padding(.horizontal, 16)
                    }

                    // App Catalog List
                    ScrollView {
                        LazyVStack(spacing: 10) {
                            ForEach(filteredTemplates) { template in
                                templateRow(template)
                            }
                        }
                        .padding(.horizontal, 16)
                        .padding(.bottom, 24)
                    }
                }
                .padding(.top, 8)
            }
            .navigationTitle("选择应用创建分身")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarLeading) {
                    Button("关闭") { dismiss() }
                        .foregroundColor(Color(hex: "#94A3B8"))
                }
            }
        }
        .preferredColorScheme(.dark)
        .fileImporter(
            isPresented: $showIPAFilePicker,
            allowedContentTypes: [UTType(filenameExtension: "ipa") ?? .data, .archive, .data],
            allowsMultipleSelection: false
        ) { result in
            switch result {
            case .success(let urls):
                guard let url = urls.first else { return }
                Task {
                    do {
                        let created = try await repository.importAndCreateIPAClone(from: url, customName: nil)
                        onCreated([created])
                    } catch {
                        errorAlertText = error.localizedDescription
                    }
                }
            case .failure(let err):
                errorAlertText = err.localizedDescription
            }
        }
        .alert("添加自定义应用分身", isPresented: $showCustomAppDialog) {
            TextField("应用名称 (如 闲鱼工作台)", text: $customAppName)
            TextField("入口网址 (如 https://www.goofish.com)", text: $customAppURL)
                .keyboardType(.URL)
                .textInputAutocapitalization(.never)
            Button("取消", role: .cancel) {}
            Button("创建 \(batchCount) 个分身") {
                let created = repository.createCustomClones(
                    appName: customAppName,
                    workspaceURL: customAppURL.isEmpty ? "https://www.baidu.com" : customAppURL,
                    count: batchCount
                )
                onCreated(created)
            }
        }
        .alert(
            "提示",
            isPresented: Binding(
                get: { errorAlertText != nil },
                set: { if !$0 { errorAlertText = nil } }
            )
        ) {
            Button("确定", role: .cancel) { errorAlertText = nil }
        } message: {
            Text(errorAlertText ?? "")
        }
    }

    private func templateRow(_ template: AppTemplate) -> some View {
        let existingCount = repository.clones.filter { $0.sourceBundleId == template.sourceBundleId }.count
        return HStack(spacing: 14) {
            ZStack {
                RoundedRectangle(cornerRadius: 12)
                    .fill(Color(hex: template.brandColorHex))
                    .frame(width: 46, height: 46)
                Text(template.iconText)
                    .font(.system(size: 20, weight: .bold))
                    .foregroundColor(.white)
            }

            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 6) {
                    Text(template.name)
                        .font(.system(size: 16, weight: .bold))
                        .foregroundColor(.white)

                    if existingCount > 0 {
                        Text("已开 \(existingCount) 个")
                            .font(.system(size: 10, weight: .bold))
                            .foregroundColor(Color(hex: "#00E676"))
                            .padding(.horizontal, 6)
                            .padding(.vertical, 2)
                            .background(Color(hex: "#00E676").opacity(0.15))
                            .clipShape(Capsule())
                    }
                }

                Text(template.subtitle)
                    .font(.system(size: 12))
                    .foregroundColor(Color(hex: template.sourceBundleId == "com.tencent.xin" ? "#FCA5A5" : "#8E9BAE"))

                Text(template.sourceBundleId)
                    .font(.system(size: 10))
                    .foregroundColor(Color(hex: "#526075"))
            }

            Spacer()

            Button {
                let created = repository.createClones(from: template, count: batchCount)
                onCreated(created)
            } label: {
                Text(batchCount > 1 ? "+ 多开\(batchCount)个" : "+ 创建分身")
                    .font(.system(size: 12, weight: .bold))
                    .foregroundColor(Color(hex: "#0A0E17"))
                    .padding(.horizontal, 13)
                    .padding(.vertical, 8)
                    .background(Color(hex: "#00E5FF"))
                    .clipShape(RoundedRectangle(cornerRadius: 10))
            }
        }
        .padding(14)
        .background(Color(hex: "#121926"))
        .clipShape(RoundedRectangle(cornerRadius: 14))
    }
}
