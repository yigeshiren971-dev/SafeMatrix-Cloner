import Foundation
import zlib

enum ZipArchiveError: LocalizedError {
    case invalidArchive(String)
    case decompressionFailed(String)
    case writeFailed(String)

    var errorDescription: String? {
        switch self {
        case .invalidArchive(let msg): return "无效的 IPA 归档文件: \(msg)"
        case .decompressionFailed(let msg): return "解压 IPA 失败: \(msg)"
        case .writeFailed(let msg): return "打包独立分身 IPA 失败: \(msg)"
        }
    }
}

enum ZipArchiveEngine {
    /// Extracts a ZIP / IPA archive to a destination directory using Central Directory parsing.
    static func extractZip(at sourceURL: URL, to destinationURL: URL) throws {
        let data = try Data(contentsOf: sourceURL, options: .mappedIfSafe)
        let bytes = [UInt8](data)
        let totalLen = bytes.count
        guard totalLen >= 22 else {
            throw ZipArchiveError.invalidArchive("文件过小")
        }

        // Find End of Central Directory (EOCD) signature 0x06054b50
        var eocdOffset = -1
        let minSearch = max(0, totalLen - 65557)
        for i in stride(from: totalLen - 22, through: minSearch, by: -1) {
            if bytes[i] == 0x50 && bytes[i + 1] == 0x4B && bytes[i + 2] == 0x05 && bytes[i + 3] == 0x06 {
                eocdOffset = i
                break
            }
        }
        guard eocdOffset >= 0 else {
            throw ZipArchiveError.invalidArchive("未找到 ZIP 中央目录签名")
        }

        let entryCount = Int(readUInt16LE(bytes, eocdOffset + 10))
        let cdOffset = Int(readUInt32LE(bytes, eocdOffset + 16))
        var cursor = cdOffset

        let fm = FileManager.default
        try fm.createDirectory(at: destinationURL, withIntermediateDirectories: true)

        for _ in 0..<entryCount {
            guard cursor + 46 <= totalLen else { break }
            let sig = readUInt32LE(bytes, cursor)
            guard sig == 0x02014B50 else { break }

            let compressionMethod = readUInt16LE(bytes, cursor + 10)
            let compressedSize = Int(readUInt32LE(bytes, cursor + 20))
            let uncompressedSize = Int(readUInt32LE(bytes, cursor + 24))
            let nameLen = Int(readUInt16LE(bytes, cursor + 28))
            let extraLen = Int(readUInt16LE(bytes, cursor + 30))
            let commentLen = Int(readUInt16LE(bytes, cursor + 32))
            let externalAttrs = readUInt32LE(bytes, cursor + 38)
            let localHeaderOffset = Int(readUInt32LE(bytes, cursor + 42))

            let nameStart = cursor + 46
            guard nameStart + nameLen <= totalLen else { break }
            let entryName = String(bytes: bytes[nameStart..<(nameStart + nameLen)], encoding: .utf8) ?? ""
            cursor = nameStart + nameLen + extraLen + commentLen

            if entryName.isEmpty || entryName.contains("..") { continue }

            let targetPath = destinationURL.appendingPathComponent(entryName)
            if entryName.hasSuffix("/") {
                try fm.createDirectory(at: targetPath, withIntermediateDirectories: true)
                continue
            }

            try fm.createDirectory(at: targetPath.deletingLastPathComponent(), withIntermediateDirectories: true)

            guard localHeaderOffset + 30 <= totalLen else { continue }
            let lNameLen = Int(readUInt16LE(bytes, localHeaderOffset + 26))
            let lExtraLen = Int(readUInt16LE(bytes, localHeaderOffset + 28))
            let dataStart = localHeaderOffset + 30 + lNameLen + lExtraLen
            guard dataStart + compressedSize <= totalLen else { continue }

            let slice = Data(bytes[dataStart..<(dataStart + compressedSize)])
            let outData: Data
            if compressionMethod == 0 {
                outData = slice
            } else if compressionMethod == 8 {
                outData = try inflateRawDeflate(slice, expectedSize: max(uncompressedSize, 1))
            } else {
                continue
            }

            try outData.write(to: targetPath, options: .atomic)

            let unixPerm = Int((externalAttrs >> 16) & 0x01FF)
            if unixPerm != 0 {
                try? fm.setAttributes([.posixPermissions: unixPerm], ofItemAtPath: targetPath.path)
            } else if !entryName.contains(".") || entryName.hasSuffix(".dylib") {
                try? fm.setAttributes([.posixPermissions: 0o755], ofItemAtPath: targetPath.path)
            }
        }
    }

    /// Creates a ZIP / IPA archive from a source directory (e.g. directory containing `Payload/`).
    static func createZip(fromDirectory sourceDir: URL, to outputZipURL: URL) throws {
        let fm = FileManager.default
        if fm.fileExists(atPath: outputZipURL.path) {
            try fm.removeItem(at: outputZipURL)
        }

        guard let enumerator = fm.enumerator(at: sourceDir, includingPropertiesForKeys: [.isDirectoryKey]) else {
            throw ZipArchiveError.writeFailed("无法遍历目录")
        }

        struct CentralDirRecord {
            let nameBytes: [UInt8]
            let method: UInt16
            let crc: UInt32
            let compSize: UInt32
            let uncompSize: UInt32
            let localOffset: UInt32
            let externalAttr: UInt32
        }

        var archiveData = Data()
        var centralRecords: [CentralDirRecord] = []
        let basePrefix = sourceDir.standardizedFileURL.path + "/"

        for case let fileURL as URL in enumerator {
            let stdPath = fileURL.standardizedFileURL.path
            guard stdPath.hasPrefix(basePrefix) else { continue }
            let relPath = String(stdPath.dropFirst(basePrefix.count))
            if relPath.isEmpty { continue }

            let resourceValues = try fileURL.resourceValues(forKeys: [.isDirectoryKey])
            let isDir = resourceValues.isDirectory ?? false
            let entryName = isDir ? (relPath.hasSuffix("/") ? relPath : relPath + "/") : relPath
            let nameBytes = [UInt8](entryName.utf8)
            let localOffset = UInt32(archiveData.count)

            if isDir {
                var lfh = Data()
                appendUInt32LE(&lfh, 0x04034B50)
                appendUInt16LE(&lfh, 20)
                appendUInt16LE(&lfh, 0)
                appendUInt16LE(&lfh, 0)
                appendUInt16LE(&lfh, 0)
                appendUInt16LE(&lfh, 0)
                appendUInt32LE(&lfh, 0)
                appendUInt32LE(&lfh, 0)
                appendUInt32LE(&lfh, 0)
                appendUInt16LE(&lfh, UInt16(nameBytes.count))
                appendUInt16LE(&lfh, 0)
                lfh.append(contentsOf: nameBytes)
                archiveData.append(lfh)

                centralRecords.append(CentralDirRecord(
                    nameBytes: nameBytes,
                    method: 0,
                    crc: 0,
                    compSize: 0,
                    uncompSize: 0,
                    localOffset: localOffset,
                    externalAttr: UInt32(0o040755) << 16
                ))
            } else {
                let rawData = try Data(contentsOf: fileURL)
                let uncompSize = UInt32(rawData.count)
                let crc = computeCRC32(rawData)
                let deflated = deflateRaw(rawData)
                let useDeflate = deflated != nil && deflated!.count < rawData.count
                let payload = useDeflate ? deflated! : rawData
                let method: UInt16 = useDeflate ? 8 : 0
                let compSize = UInt32(payload.count)
                let itemAttrs = try? fm.attributesOfItem(atPath: fileURL.path)
                let posixVal = (itemAttrs?[.posixPermissions] as? Int) ?? 0o644
                let perms = UInt32(posixVal)
                let extAttr = (UInt32(0o100000) | (perms & 0o777)) << 16

                var lfh = Data()
                appendUInt32LE(&lfh, 0x04034B50)
                appendUInt16LE(&lfh, 20)
                appendUInt16LE(&lfh, 0)
                appendUInt16LE(&lfh, method)
                appendUInt16LE(&lfh, 0)
                appendUInt16LE(&lfh, 0)
                appendUInt32LE(&lfh, crc)
                appendUInt32LE(&lfh, compSize)
                appendUInt32LE(&lfh, uncompSize)
                appendUInt16LE(&lfh, UInt16(nameBytes.count))
                appendUInt16LE(&lfh, 0)
                lfh.append(contentsOf: nameBytes)
                archiveData.append(lfh)
                archiveData.append(payload)

                centralRecords.append(CentralDirRecord(
                    nameBytes: nameBytes,
                    method: method,
                    crc: crc,
                    compSize: compSize,
                    uncompSize: uncompSize,
                    localOffset: localOffset,
                    externalAttr: extAttr
                ))
            }
        }

        let cdStartOffset = UInt32(archiveData.count)
        for rec in centralRecords {
            var cdh = Data()
            appendUInt32LE(&cdh, 0x02014B50)
            appendUInt16LE(&cdh, 0x031E)
            appendUInt16LE(&cdh, 20)
            appendUInt16LE(&cdh, 0)
            appendUInt16LE(&cdh, rec.method)
            appendUInt16LE(&cdh, 0)
            appendUInt16LE(&cdh, 0)
            appendUInt32LE(&cdh, rec.crc)
            appendUInt32LE(&cdh, rec.compSize)
            appendUInt32LE(&cdh, rec.uncompSize)
            appendUInt16LE(&cdh, UInt16(rec.nameBytes.count))
            appendUInt16LE(&cdh, 0)
            appendUInt16LE(&cdh, 0)
            appendUInt16LE(&cdh, 0)
            appendUInt16LE(&cdh, 0)
            appendUInt32LE(&cdh, rec.externalAttr)
            appendUInt32LE(&cdh, rec.localOffset)
            cdh.append(contentsOf: rec.nameBytes)
            archiveData.append(cdh)
        }

        let cdSize = UInt32(archiveData.count) - cdStartOffset
        var eocd = Data()
        appendUInt32LE(&eocd, 0x06054B50)
        appendUInt16LE(&eocd, 0)
        appendUInt16LE(&eocd, 0)
        appendUInt16LE(&eocd, UInt16(centralRecords.count))
        appendUInt16LE(&eocd, UInt16(centralRecords.count))
        appendUInt32LE(&eocd, cdSize)
        appendUInt32LE(&eocd, cdStartOffset)
        appendUInt16LE(&eocd, 0)
        archiveData.append(eocd)

        try archiveData.write(to: outputZipURL, options: .atomic)
    }

    private static func inflateRawDeflate(_ data: Data, expectedSize: Int) throws -> Data {
        if data.isEmpty { return Data() }
        var stream = z_stream()
        let initStatus = inflateInit2_(&stream, -MAX_WBITS, ZLIB_VERSION, Int32(MemoryLayout<z_stream>.size))
        guard initStatus == Z_OK else {
            throw ZipArchiveError.decompressionFailed("zlib 初始化失败")
        }
        defer { inflateEnd(&stream) }

        var output = Data(capacity: max(expectedSize, data.count * 2))
        let chunkSize = 65536
        var buffer = [UInt8](repeating: 0, count: chunkSize)

        try data.withUnsafeBytes { rawBuffer in
            guard let baseAddress = rawBuffer.bindMemory(to: Bytef.self).baseAddress else { return }
            stream.next_in = UnsafeMutablePointer<Bytef>(mutating: baseAddress)
            stream.avail_in = uInt(data.count)

            repeat {
                let status: Int32 = buffer.withUnsafeMutableBufferPointer { outBuf in
                    stream.next_out = outBuf.baseAddress
                    stream.avail_out = uInt(chunkSize)
                    return inflate(&stream, Z_NO_FLUSH)
                }
                let have = chunkSize - Int(stream.avail_out)
                if have > 0 {
                    output.append(buffer, count: have)
                }
                if status == Z_STREAM_END { break }
                if status != Z_OK {
                    throw ZipArchiveError.decompressionFailed("zlib 状态码 \(status)")
                }
            } while stream.avail_out == 0
        }
        return output
    }

    private static func deflateRaw(_ data: Data) -> Data? {
        if data.isEmpty { return nil }
        var stream = z_stream()
        let initStatus = deflateInit2_(
            &stream,
            Z_DEFAULT_COMPRESSION,
            Z_DEFLATED,
            -MAX_WBITS,
            8,
            Z_DEFAULT_STRATEGY,
            ZLIB_VERSION,
            Int32(MemoryLayout<z_stream>.size)
        )
        guard initStatus == Z_OK else { return nil }
        defer { deflateEnd(&stream) }

        var output = Data()
        let chunkSize = 65536
        var buffer = [UInt8](repeating: 0, count: chunkSize)

        data.withUnsafeBytes { rawBuffer in
            guard let baseAddress = rawBuffer.bindMemory(to: Bytef.self).baseAddress else { return }
            stream.next_in = UnsafeMutablePointer<Bytef>(mutating: baseAddress)
            stream.avail_in = uInt(data.count)

            repeat {
                buffer.withUnsafeMutableBufferPointer { outBuf in
                    stream.next_out = outBuf.baseAddress
                    stream.avail_out = uInt(chunkSize)
                    _ = deflate(&stream, Z_FINISH)
                }
                let have = chunkSize - Int(stream.avail_out)
                if have > 0 {
                    output.append(buffer, count: have)
                }
            } while stream.avail_out == 0
        }
        return output
    }

    private static func computeCRC32(_ data: Data) -> UInt32 {
        return data.withUnsafeBytes { rawBuf -> UInt32 in
            guard let base = rawBuf.bindMemory(to: Bytef.self).baseAddress else { return 0 }
            return UInt32(crc32(0, base, uInt(data.count)))
        }
    }

    private static func readUInt16LE(_ b: [UInt8], _ offset: Int) -> UInt16 {
        return UInt16(b[offset]) | (UInt16(b[offset + 1]) << 8)
    }

    private static func readUInt32LE(_ b: [UInt8], _ offset: Int) -> UInt32 {
        return UInt32(b[offset])
            | (UInt32(b[offset + 1]) << 8)
            | (UInt32(b[offset + 2]) << 16)
            | (UInt32(b[offset + 3]) << 24)
    }

    private static func appendUInt16LE(_ data: inout Data, _ v: UInt16) {
        var le = v.littleEndian
        withUnsafeBytes(of: &le) { data.append(contentsOf: $0) }
    }

    private static func appendUInt32LE(_ data: inout Data, _ v: UInt32) {
        var le = v.littleEndian
        withUnsafeBytes(of: &le) { data.append(contentsOf: $0) }
    }
}
