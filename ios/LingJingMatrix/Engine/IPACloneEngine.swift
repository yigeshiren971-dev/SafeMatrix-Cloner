import Foundation

struct IPAMetadata {
    let bundleId: String
    let displayName: String
    let version: String
}

enum IPACloneError: LocalizedError {
    case payloadNotFound
    case infoPlistInvalid
    case packagingFailed(String)

    var errorDescription: String? {
        switch self {
        case .payloadNotFound:
            return "未在 IPA 包中找到 Payload/*.app 应用主体"
        case .infoPlistInvalid:
            return "无法解析应用内的 Info.plist 配置文件"
        case .packagingFailed(let reason):
            return "构建独立分身包失败: \(reason)"
        }
    }
}

enum IPACloneEngine {
    /// Inspects an imported .ipa file and patches it into an independent multi-account clone IPA.
    static func buildStandaloneClonedIPA(
        fromSourceIPA sourceIpaURL: URL,
        cloneIndex: Int,
        customNameOverride: String?
    ) throws -> (metadata: IPAMetadata, clonedBundleId: String, isolatedScheme: String, outputFileName: String) {
        let fm = FileManager.default
        let workDir = fm.temporaryDirectory.appendingPathComponent("ljm_ipa_work_\(UUID().uuidString)", isDirectory: true)
        defer { try? fm.removeItem(at: workDir) }

        let hasSecurityScope = sourceIpaURL.startAccessingSecurityScopedResource()
        defer {
            if hasSecurityScope {
                sourceIpaURL.stopAccessingSecurityScopedResource()
            }
        }

        try ZipArchiveEngine.extractZip(at: sourceIpaURL, to: workDir)

        let payloadDir = workDir.appendingPathComponent("Payload", isDirectory: true)
        guard let items = try? fm.contentsOfDirectory(at: payloadDir, includingPropertiesForKeys: [.isDirectoryKey]),
              let appBundleURL = items.first(where: { $0.pathExtension.lowercased() == "app" }) else {
            throw IPACloneError.payloadNotFound
        }

        let infoPlistURL = appBundleURL.appendingPathComponent("Info.plist")
        guard let plistData = try? Data(contentsOf: infoPlistURL),
              let rawPlist = try? PropertyListSerialization.propertyList(from: plistData, options: .mutableContainersAndLeaves, format: nil),
              var plistDict = rawPlist as? [String: Any] else {
            throw IPACloneError.infoPlistInvalid
        }

        let origBundleId = (plistDict["CFBundleIdentifier"] as? String) ?? "com.unknown.app"
        let origName = (plistDict["CFBundleDisplayName"] as? String)
            ?? (plistDict["CFBundleName"] as? String)
            ?? appBundleURL.deletingPathExtension().lastPathComponent
        let origVersion = (plistDict["CFBundleShortVersionString"] as? String) ?? "1.0"

        let finalCustomName = (customNameOverride?.trimmingCharacters(in: .whitespacesAndNewlines)).flatMap { $0.isEmpty ? nil : $0 }
            ?? "\(origName) #\(cloneIndex)"
        let clonedBundleId = "\(origBundleId).ljm\(cloneIndex)"
        let shortTag = origBundleId.split(separator: ".").last.map(String.init) ?? "app"
        let isolatedScheme = "ljm\(cloneIndex)-\(shortTag.lowercased().filter { $0.isLetter || $0.isNumber })"

        // 1. Rewrite Bundle Identifier & Display Name for OS-level sandbox & IDFV isolation
        plistDict["CFBundleIdentifier"] = clonedBundleId
        plistDict["CFBundleDisplayName"] = finalCustomName
        plistDict["CFBundleName"] = finalCustomName
        plistDict.removeValue(forKey: "UISupportedDevices")

        // 2. Inject dedicated URL Scheme so LingJing Matrix can launch this exact clone instance
        var urlTypes = (plistDict["CFBundleURLTypes"] as? [[String: Any]]) ?? []
        let ljmSchemeEntry: [String: Any] = [
            "CFBundleTypeRole": "Editor",
            "CFBundleURLName": clonedBundleId,
            "CFBundleURLSchemes": [isolatedScheme]
        ]
        urlTypes.append(ljmSchemeEntry)
        plistDict["CFBundleURLTypes"] = urlTypes

        // 3. Save patched binary Info.plist
        let outPlistData = try PropertyListSerialization.data(fromPropertyList: plistDict, format: .binary, options: 0)
        try outPlistData.write(to: infoPlistURL, options: .atomic)

        // 4. Remove conflicting PlugIns & Watch extensions to allow unlimited side-by-side installs
        let plugInsDir = appBundleURL.appendingPathComponent("PlugIns", isDirectory: true)
        if fm.fileExists(atPath: plugInsDir.path) {
            try? fm.removeItem(at: plugInsDir)
        }
        let watchDir = appBundleURL.appendingPathComponent("Watch", isDirectory: true)
        if fm.fileExists(atPath: watchDir.path) {
            try? fm.removeItem(at: watchDir)
        }
        let watchPlaceholderDir = appBundleURL.appendingPathComponent("com.apple.WatchPlaceholder", isDirectory: true)
        if fm.fileExists(atPath: watchPlaceholderDir.path) {
            try? fm.removeItem(at: watchPlaceholderDir)
        }

        // 5. Write per-clone isolation profile marker inside the app bundle
        let profileDict: [String: Any] = [
            "cloneIndex": cloneIndex,
            "sourceBundleId": origBundleId,
            "clonedBundleId": clonedBundleId,
            "isolatedScheme": isolatedScheme,
            "createdAt": ISO8601DateFormatter().string(from: Date())
        ]
        if let profileData = try? JSONSerialization.data(withJSONObject: profileDict, options: [.prettyPrinted]) {
            let profileURL = appBundleURL.appendingPathComponent("ljm_clone_profile.json")
            try? profileData.write(to: profileURL, options: .atomic)
        }

        // 6. Repackage into standalone .ipa
        let safeFileName = "\(origName)_分身\(cloneIndex)_\(Int(Date().timeIntervalSince1970)).ipa"
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: " ", with: "_")
        let outputURL = CloneInstance.clonedIpaDirectory.appendingPathComponent(safeFileName)
        try ZipArchiveEngine.createZip(fromDirectory: workDir, to: outputURL)

        let meta = IPAMetadata(bundleId: origBundleId, displayName: origName, version: origVersion)
        return (meta, clonedBundleId, isolatedScheme, safeFileName)
    }
}
