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
        // Keep CFBundleName unchanged so Swift module / Storyboard / SceneDelegate class resolution never black-screens!
        plistDict["CFBundleIdentifier"] = clonedBundleId
        plistDict["CFBundleDisplayName"] = finalCustomName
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
            "virtualVendorId": UUID().uuidString,
            "engineVersion": "1.9.0",
            "createdAt": ISO8601DateFormatter().string(from: Date())
        ]
        if let profileData = try? JSONSerialization.data(withJSONObject: profileDict, options: [.prettyPrinted]) {
            let profileURL = appBundleURL.appendingPathComponent("ljm_clone_profile.json")
            try? profileData.write(to: profileURL, options: .atomic)
        }

        // 5b. Inject runtime BundleID & IDFV self-healing dylib so SecurityGuard / Mtop SDKs pass bundle checks
        if let hookDylibURL = Bundle.main.url(forResource: "libLjmIosHook", withExtension: "dylib") {
            let destDylibURL = appBundleURL.appendingPathComponent("libLjmIosHook.dylib")
            try? fm.removeItem(at: destDylibURL)
            try? fm.copyItem(at: hookDylibURL, to: destDylibURL)
            if let execName = plistDict["CFBundleExecutable"] as? String {
                let execURL = appBundleURL.appendingPathComponent(execName)
                injectWeakDylibLoadCommand(intoMachOAt: execURL, dylibInstallName: "@executable_path/libLjmIosHook.dylib")
            }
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

    /// Injects an `LC_LOAD_WEAK_DYLIB` load command into a 64-bit Mach-O binary header if spare header padding is available.
    private static func injectWeakDylibLoadCommand(intoMachOAt executableURL: URL, dylibInstallName: String) {
        guard var data = try? Data(contentsOf: executableURL), data.count > 64 else { return }

        let magic = readUInt32LE(data, offset: 0)
        // MH_MAGIC_64 = 0xFEEDFACF
        guard magic == 0xFEEDFACF else { return }

        let ncmds = readUInt32LE(data, offset: 16)
        let sizeofcmds = readUInt32LE(data, offset: 20)
        let headerSize = 32
        let insertOffset = headerSize + Int(sizeofcmds)

        let nameBytes = Array(dylibInstallName.utf8) + [0]
        let rawCmdSize = 24 + nameBytes.count
        let alignedCmdSize = (rawCmdSize + 7) & ~7

        guard insertOffset + alignedCmdSize < data.count else { return }

        // Scan existing load commands to ensure we don't duplicate LC_LOAD_WEAK_DYLIB or overwrite any Mach-O section
        var cmdOffset = headerSize
        var minSectionOffset = data.count
        for _ in 0..<ncmds {
            guard cmdOffset + 8 <= data.count else { return }
            let cmd = readUInt32LE(data, offset: cmdOffset)
            let cmdsize = Int(readUInt32LE(data, offset: cmdOffset + 4))
            guard cmdsize >= 8, cmdOffset + cmdsize <= data.count else { return }

            // LC_LOAD_DYLIB (0x0C) or LC_LOAD_WEAK_DYLIB (0x80000018)
            if (cmd == 0x0C || cmd == 0x80000018), cmdsize > 24 {
                let strOffset = Int(readUInt32LE(data, offset: cmdOffset + 8))
                if strOffset >= 24, strOffset < cmdsize {
                    let strSlice = data[(cmdOffset + strOffset)..<(cmdOffset + cmdsize)]
                    if let existingName = String(bytes: strSlice.prefix(while: { $0 != 0 }), encoding: .utf8),
                       existingName == dylibInstallName {
                        return
                    }
                }
            }

            // LC_SEGMENT_64 = 0x19
            if cmd == 0x19, cmdsize >= 72 {
                let nsects = Int(readUInt32LE(data, offset: cmdOffset + 64))
                var sectOffset = cmdOffset + 72
                for _ in 0..<nsects {
                    guard sectOffset + 80 <= cmdOffset + cmdsize else { break }
                    let fileOff = Int(readUInt32LE(data, offset: sectOffset + 48))
                    if fileOff > 0 && fileOff < minSectionOffset {
                        minSectionOffset = fileOff
                    }
                    sectOffset += 80
                }
            }
            cmdOffset += cmdsize
        }

        guard insertOffset + alignedCmdSize + 16 <= minSectionOffset else { return }

        // Verify the padding area immediately after existing load commands is all zero
        for i in 0..<alignedCmdSize {
            if data[insertOffset + i] != 0 {
                return
            }
        }

        var cmdBuf = Data(count: alignedCmdSize)
        // LC_LOAD_WEAK_DYLIB = 0x80000018
        writeUInt32LE(&cmdBuf, offset: 0, value: 0x80000018)
        writeUInt32LE(&cmdBuf, offset: 4, value: UInt32(alignedCmdSize))
        writeUInt32LE(&cmdBuf, offset: 8, value: 24)          // name offset
        writeUInt32LE(&cmdBuf, offset: 12, value: 2)          // timestamp
        writeUInt32LE(&cmdBuf, offset: 16, value: 0x00010000) // current_version 1.0.0
        writeUInt32LE(&cmdBuf, offset: 20, value: 0x00010000) // compatibility_version 1.0.0
        for (idx, b) in nameBytes.enumerated() {
            cmdBuf[24 + idx] = b
        }

        data.replaceSubrange(insertOffset..<(insertOffset + alignedCmdSize), with: cmdBuf)
        writeUInt32LE(&data, offset: 16, value: ncmds + 1)
        writeUInt32LE(&data, offset: 20, value: sizeofcmds + UInt32(alignedCmdSize))

        try? data.write(to: executableURL, options: .atomic)
    }

    private static func readUInt32LE(_ data: Data, offset: Int) -> UInt32 {
        return UInt32(data[offset])
            | (UInt32(data[offset + 1]) << 8)
            | (UInt32(data[offset + 2]) << 16)
            | (UInt32(data[offset + 3]) << 24)
    }

    private static func writeUInt32LE(_ data: inout Data, offset: Int, value: UInt32) {
        data[offset]     = UInt8(value & 0xFF)
        data[offset + 1] = UInt8((value >> 8) & 0xFF)
        data[offset + 2] = UInt8((value >> 16) & 0xFF)
        data[offset + 3] = UInt8((value >> 24) & 0xFF)
    }
}
