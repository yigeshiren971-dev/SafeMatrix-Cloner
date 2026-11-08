import Foundation
import SwiftUI

@MainActor
final class CloneRepository: ObservableObject {
    @Published private(set) var clones: [CloneInstance] = []
    @Published var isProcessingIPA: Bool = false
    @Published var statusBannerMessage: String?

    private let storageFileURL: URL

    init() {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        self.storageFileURL = docs.appendingPathComponent("ljm_clones_v1_2.json")
        loadClones()
    }

    func loadClones() {
        guard FileManager.default.fileExists(atPath: storageFileURL.path),
              let data = try? Data(contentsOf: storageFileURL),
              let decoded = try? JSONDecoder().decode([CloneInstance].self, from: data) else {
            clones = []
            return
        }
        clones = decoded.sorted { $0.createdAt > $1.createdAt }
    }

    private func saveClones() {
        guard let data = try? JSONEncoder().encode(clones) else { return }
        try? data.write(to: storageFileURL, options: .atomic)
    }

    func nextCloneIndex(for sourceBundleId: String) -> Int {
        let existingIndices = Set(clones.filter { $0.sourceBundleId == sourceBundleId }.map { $0.cloneIndex })
        var idx = 1
        while existingIndices.contains(idx) {
            idx += 1
        }
        return idx
    }

    @discardableResult
    func createClones(from template: AppTemplate, count: Int = 1, customNamePrefix: String? = nil) -> [CloneInstance] {
        var created: [CloneInstance] = []
        let total = max(1, min(count, 20))
        let shortTag = template.sourceBundleId.split(separator: ".").last.map(String.init) ?? "app"

        for _ in 0..<total {
            let idx = nextCloneIndex(for: template.sourceBundleId)
            let baseTitle = (customNamePrefix?.trimmingCharacters(in: .whitespacesAndNewlines)).flatMap { $0.isEmpty ? nil : $0 } ?? template.name
            let finalName = "\(baseTitle) #\(idx)"
            let instance = CloneInstance(
                id: UUID(),
                sourceBundleId: template.sourceBundleId,
                appName: template.name,
                customName: finalName,
                cloneIndex: idx,
                clonedBundleId: "\(template.sourceBundleId).ljm\(idx)",
                isolatedURLScheme: "ljm\(idx)-\(shortTag.lowercased())",
                workspaceURL: template.workspaceURL,
                iconText: template.iconText,
                brandColorHex: template.brandColorHex,
                dataStoreId: UUID(),
                deviceSeed: UInt64.random(in: 100_000...9_999_999_999),
                nativeIpaFileName: nil,
                cloneMode: .isolatedContainer,
                createdAt: Date(),
                lastLaunchedAt: nil
            )
            clones.insert(instance, at: 0)
            created.append(instance)
        }
        saveClones()
        return created
    }

    @discardableResult
    func createCustomClones(appName: String, workspaceURL: String, count: Int = 1) -> [CloneInstance] {
        let trimmedName = appName.trimmingCharacters(in: .whitespacesAndNewlines)
        let finalAppName = trimmedName.isEmpty ? "自定义应用" : trimmedName
        var normalizedURL = workspaceURL.trimmingCharacters(in: .whitespacesAndNewlines)
        if !normalizedURL.lowercased().hasPrefix("http://") && !normalizedURL.lowercased().hasPrefix("https://") {
            normalizedURL = "https://" + normalizedURL
        }
        let bundleHash = abs(finalAppName.hashValue % 100_000)
        let syntheticBundleId = "com.custom.app\(bundleHash)"
        let firstChar = String(finalAppName.prefix(1)).uppercased()

        let template = AppTemplate(
            id: syntheticBundleId,
            name: finalAppName,
            subtitle: "自定义独立容器",
            category: .all,
            workspaceURL: normalizedURL,
            nativeScheme: "ljmcustom\(bundleHash)",
            iconText: firstChar.isEmpty ? "A" : firstChar,
            brandColorHex: "#7C4DFF"
        )
        return createClones(from: template, count: count, customNamePrefix: finalAppName)
    }

    func importAndCreateIPAClone(from ipaURL: URL, customName: String?) async throws -> CloneInstance {
        isProcessingIPA = true
        defer { isProcessingIPA = false }

        let tempProbeIdx = clones.count + 1
        let result = try await Task.detached(priority: .userInitiated) {
            try IPACloneEngine.buildStandaloneClonedIPA(
                fromSourceIPA: ipaURL,
                cloneIndex: tempProbeIdx,
                customNameOverride: customName
            )
        }.value

        let idx = nextCloneIndex(for: result.metadata.bundleId)
        let displayTitle = (customName?.trimmingCharacters(in: .whitespacesAndNewlines)).flatMap { $0.isEmpty ? nil : $0 }
            ?? "\(result.metadata.displayName) #\(idx)"
        let firstChar = String(result.metadata.displayName.prefix(1))

        let matchedTemplate = PresetAppCatalog.templates.first { $0.sourceBundleId == result.metadata.bundleId }
        let workspace = matchedTemplate?.workspaceURL ?? "https://www.baidu.com/"
        let colorHex = matchedTemplate?.brandColorHex ?? "#00E5FF"

        let instance = CloneInstance(
            id: UUID(),
            sourceBundleId: result.metadata.bundleId,
            appName: result.metadata.displayName,
            customName: displayTitle,
            cloneIndex: idx,
            clonedBundleId: result.clonedBundleId,
            isolatedURLScheme: result.isolatedScheme,
            workspaceURL: workspace,
            iconText: firstChar.isEmpty ? "App" : firstChar,
            brandColorHex: colorHex,
            dataStoreId: UUID(),
            deviceSeed: UInt64.random(in: 100_000...9_999_999_999),
            nativeIpaFileName: result.outputFileName,
            cloneMode: .nativeIpaClone,
            createdAt: Date(),
            lastLaunchedAt: nil
        )
        clones.insert(instance, at: 0)
        saveClones()
        return instance
    }

    func attachIPAToClone(cloneId: UUID, ipaURL: URL) async throws -> CloneInstance {
        guard let index = clones.firstIndex(where: { $0.id == cloneId }) else {
            throw IPACloneError.payloadNotFound
        }
        let target = clones[index]
        isProcessingIPA = true
        defer { isProcessingIPA = false }

        let result = try await Task.detached(priority: .userInitiated) {
            try IPACloneEngine.buildStandaloneClonedIPA(
                fromSourceIPA: ipaURL,
                cloneIndex: target.cloneIndex,
                customNameOverride: target.customName
            )
        }.value

        clones[index].nativeIpaFileName = result.outputFileName
        clones[index].cloneMode = .nativeIpaClone
        saveClones()
        return clones[index]
    }

    func markLaunched(cloneId: UUID) {
        guard let idx = clones.firstIndex(where: { $0.id == cloneId }) else { return }
        clones[idx].lastLaunchedAt = Date()
        saveClones()
    }

    func renameClone(cloneId: UUID, newName: String) {
        let trimmed = newName.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, let idx = clones.firstIndex(where: { $0.id == cloneId }) else { return }
        clones[idx].customName = trimmed
        saveClones()
    }

    func updateWorkspaceURL(cloneId: UUID, newURL: String) {
        var trimmed = newURL.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, let idx = clones.firstIndex(where: { $0.id == cloneId }) else { return }
        if !trimmed.lowercased().hasPrefix("http://") && !trimmed.lowercased().hasPrefix("https://") {
            trimmed = "https://" + trimmed
        }
        clones[idx].workspaceURL = trimmed
        saveClones()
    }

    func resetCloneData(cloneId: UUID) async {
        guard let idx = clones.firstIndex(where: { $0.id == cloneId }) else { return }
        let oldClone = clones[idx]
        await IdentityIsolationEngine.clearCloneDataStore(for: oldClone)
        // Rotate UUID & seed so the reset clone gets a fresh isolated container
        clones[idx].dataStoreId = UUID()
        clones[idx].deviceSeed = UInt64.random(in: 100_000...9_999_999_999)
        saveClones()
    }

    func deleteClone(cloneId: UUID) async {
        guard let idx = clones.firstIndex(where: { $0.id == cloneId }) else { return }
        let target = clones[idx]
        await IdentityIsolationEngine.clearCloneDataStore(for: target)
        if let ipaURL = target.nativeIpaURL {
            try? FileManager.default.removeItem(at: ipaURL)
        }
        clones.remove(at: idx)
        saveClones()
    }
}
