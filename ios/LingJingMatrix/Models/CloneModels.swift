import Foundation
import SwiftUI

enum AppCategory: String, CaseIterable, Identifiable {
    case all = "全部应用"
    case commerce = "电商闲置"
    case social = "社交通讯"
    case lifestyle = "内容生活"

    var id: String { rawValue }
}

enum CloneMode: String, Codable {
    case isolatedContainer = "container"
    case nativeIpaClone = "native_ipa"
}

struct AppTemplate: Identifiable, Hashable {
    let id: String // sourceBundleId
    let name: String
    let subtitle: String
    let category: AppCategory
    let workspaceURL: String
    let nativeScheme: String
    let iconText: String
    let brandColorHex: String

    var sourceBundleId: String { id }
}

struct CloneInstance: Identifiable, Codable, Equatable {
    let id: UUID
    let sourceBundleId: String
    let appName: String
    var customName: String
    let cloneIndex: Int
    let clonedBundleId: String
    let isolatedURLScheme: String
    var workspaceURL: String
    let iconText: String
    let brandColorHex: String
    var dataStoreId: UUID
    var deviceSeed: UInt64
    var nativeIpaFileName: String?
    var cloneMode: CloneMode
    let createdAt: Date
    var lastLaunchedAt: Date?

    var hasNativeIpa: Bool {
        guard let fileName = nativeIpaFileName, !fileName.isEmpty else { return false }
        let url = CloneInstance.clonedIpaDirectory.appendingPathComponent(fileName)
        return FileManager.default.fileExists(atPath: url.path)
    }

    var nativeIpaURL: URL? {
        guard let fileName = nativeIpaFileName, !fileName.isEmpty else { return nil }
        let url = CloneInstance.clonedIpaDirectory.appendingPathComponent(fileName)
        return FileManager.default.fileExists(atPath: url.path) ? url : nil
    }

    static var clonedIpaDirectory: URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let dir = docs.appendingPathComponent("ClonedIPAs", isDirectory: true)
        if !FileManager.default.fileExists(atPath: dir.path) {
            try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        }
        return dir
    }
}

enum PresetAppCatalog {
    static let templates: [AppTemplate] = [
        AppTemplate(
            id: "com.taobao.fleamarket",
            name: "闲鱼",
            subtitle: "闲置交易 · 独立账号空间",
            category: .commerce,
            workspaceURL: "https://www.goofish.com/",
            nativeScheme: "fleamarket",
            iconText: "闲",
            brandColorHex: "#FFCC00"
        ),
        AppTemplate(
            id: "com.tencent.xin",
            name: "微信",
            subtitle: "微信严禁使用第三方分身，可能封号",
            category: .social,
            workspaceURL: "https://wx.qq.com/",
            nativeScheme: "weixin",
            iconText: "微",
            brandColorHex: "#07C160"
        ),
        AppTemplate(
            id: "com.tencent.mqq",
            name: "QQ",
            subtitle: "即时通讯 · 独立分身空间",
            category: .social,
            workspaceURL: "https://qzone.qq.com/",
            nativeScheme: "mqq",
            iconText: "Q",
            brandColorHex: "#12B7F5"
        ),
        AppTemplate(
            id: "com.alipay.iphoneclient",
            name: "支付宝",
            subtitle: "生活服务 · 独立分身空间",
            category: .commerce,
            workspaceURL: "https://www.alipay.com/",
            nativeScheme: "alipay",
            iconText: "支",
            brandColorHex: "#1677FF"
        ),
        AppTemplate(
            id: "com.taobao.taobao4iphone",
            name: "手机淘宝",
            subtitle: "电商购物 · 多账号同时在线",
            category: .commerce,
            workspaceURL: "https://main.m.taobao.com/",
            nativeScheme: "taobao",
            iconText: "淘",
            brandColorHex: "#FF5000"
        ),
        AppTemplate(
            id: "com.xunmeng.pinduoduo",
            name: "拼多多",
            subtitle: "团购电商 · 多账号独立登录",
            category: .commerce,
            workspaceURL: "https://mobile.yangkeduo.com/",
            nativeScheme: "pinduoduo",
            iconText: "拼",
            brandColorHex: "#E02E24"
        ),
        AppTemplate(
            id: "com.360buy.jdmobile",
            name: "京东",
            subtitle: "综合电商 · 独立会话容器",
            category: .commerce,
            workspaceURL: "https://m.jd.com/",
            nativeScheme: "openapp.jdmobile",
            iconText: "京",
            brandColorHex: "#E1251B"
        ),
        AppTemplate(
            id: "com.xingin.discover",
            name: "小红书",
            subtitle: "社区种草 · 多号矩阵运营",
            category: .lifestyle,
            workspaceURL: "https://www.xiaohongshu.com/explore",
            nativeScheme: "xhsdiscover",
            iconText: "红",
            brandColorHex: "#FF2442"
        ),
        AppTemplate(
            id: "com.ss.iphone.ugc.Aweme",
            name: "抖音",
            subtitle: "短视频 · 多账号矩阵管理",
            category: .lifestyle,
            workspaceURL: "https://www.douyin.com/",
            nativeScheme: "snssdk1128",
            iconText: "抖",
            brandColorHex: "#FE2C55"
        ),
        AppTemplate(
            id: "com.jiangjia.gif",
            name: "快手",
            subtitle: "短视频直播 · 独立登录态",
            category: .lifestyle,
            workspaceURL: "https://www.kuaishou.com/",
            nativeScheme: "kwai",
            iconText: "快",
            brandColorHex: "#FF4906"
        ),
        AppTemplate(
            id: "com.sina.weibo",
            name: "微博",
            subtitle: "社交媒体 · 多账号秒切不串号",
            category: .social,
            workspaceURL: "https://m.weibo.cn/",
            nativeScheme: "sinaweibo",
            iconText: "博",
            brandColorHex: "#FF8200"
        ),
        AppTemplate(
            id: "tv.danmaku.bilianime",
            name: "哔哩哔哩",
            subtitle: "弹幕视频 · 独立沙盒会话",
            category: .lifestyle,
            workspaceURL: "https://m.bilibili.com/",
            nativeScheme: "bilibili",
            iconText: "B",
            brandColorHex: "#FB7299"
        ),
        AppTemplate(
            id: "com.zhihu.ios",
            name: "知乎",
            subtitle: "问答社区 · 独立账号空间",
            category: .lifestyle,
            workspaceURL: "https://www.zhihu.com/",
            nativeScheme: "zhihu",
            iconText: "知",
            brandColorHex: "#0066FF"
        ),
        AppTemplate(
            id: "com.meituan.imeituan",
            name: "美团",
            subtitle: "本地生活 · 独立账号容器",
            category: .lifestyle,
            workspaceURL: "https://i.meituan.com/",
            nativeScheme: "imeituan",
            iconText: "美",
            brandColorHex: "#FFC300"
        )
    ]
}

extension Color {
    init(hex: String) {
        let cleaned = hex.trimmingCharacters(in: CharacterSet.alphanumerics.inverted)
        var int: UInt64 = 0
        Scanner(string: cleaned).scanHexInt64(&int)
        let a, r, g, b: UInt64
        switch cleaned.count {
        case 3:
            (a, r, g, b) = (255, (int >> 8) * 17, (int >> 4 & 0xF) * 17, (int & 0xF) * 17)
        case 6:
            (a, r, g, b) = (255, int >> 16, int >> 8 & 0xFF, int & 0xFF)
        case 8:
            (a, r, g, b) = (int >> 24, int >> 16 & 0xFF, int >> 8 & 0xFF, int & 0xFF)
        default:
            (a, r, g, b) = (255, 0, 229, 255)
        }
        self.init(
            .sRGB,
            red: Double(r) / 255,
            green: Double(g) / 255,
            blue: Double(b) / 255,
            opacity: Double(a) / 255
        )
    }
}
