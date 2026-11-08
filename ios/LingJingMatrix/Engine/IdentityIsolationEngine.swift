import Foundation
import WebKit

enum IdentityIsolationEngine {
    private static let iosVersions: [(os: String, version: String, webkit: String, mobile: String, safari: String)] = [
        ("18_2", "18.2", "605.1.15", "15E148", "604.1"),
        ("18_1_1", "18.1.1", "605.1.15", "15E148", "604.1"),
        ("18_0_1", "18.0.1", "605.1.15", "15E148", "604.1"),
        ("17_6_1", "17.6", "605.1.15", "15E148", "604.1"),
        ("17_5_1", "17.5", "605.1.15", "15E148", "604.1"),
        ("17_4_1", "17.4.1", "605.1.15", "15E148", "604.1")
    ]

    static func userAgent(for clone: CloneInstance, desktopMode: Bool = false) -> String {
        if desktopMode {
            return "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.2 Safari/605.1.15"
        }
        let index = Int(clone.deviceSeed % UInt64(iosVersions.count))
        let v = iosVersions[index]
        return "Mozilla/5.0 (iPhone; CPU iPhone OS \(v.os) like Mac OS X) AppleWebKit/\(v.webkit) (KHTML, like Gecko) Version/\(v.version) Mobile/\(v.mobile) Safari/\(v.safari)"
    }

    static func makeIsolationUserScript(for clone: CloneInstance) -> WKUserScript {
        let seed = clone.deviceSeed
        let cores = [6, 6, 8][Int(seed % 3)]
        let deviceId = clone.dataStoreId.uuidString.replacingOccurrences(of: "-", with: "").lowercased()

        let js = """
        (function() {
            'use strict';
            const CLONE_ID = '\(deviceId)';

            // Ensure webdriver flag is false so Mtop / Baxia / anti-bot SDKs treat WebView as normal Safari
            try {
                if (navigator.webdriver) {
                    Object.defineProperty(navigator, 'webdriver', {
                        get: function() { return false; },
                        configurable: true
                    });
                }
            } catch (e) {}

            try {
                Object.defineProperty(navigator, 'hardwareConcurrency', {
                    get: function() { return \(cores); },
                    configurable: true
                });
            } catch (e) {}

            // Seed per-clone isolated storage token without touching window.name or breaking native function toString
            try {
                if (window === window.top && window.localStorage) {
                    if (!window.localStorage.getItem('__ljm_device_slot_id')) {
                        window.localStorage.setItem('__ljm_device_slot_id', CLONE_ID);
                    }
                }
            } catch (e) {}
        })();
        """

        return WKUserScript(
            source: js,
            injectionTime: .atDocumentStart,
            forMainFrameOnly: false
        )
    }

    @MainActor
    static func makeWebViewConfiguration(for clone: CloneInstance) -> WKWebViewConfiguration {
        let config = WKWebViewConfiguration()

        if #available(iOS 17.0, *) {
            config.websiteDataStore = WKWebsiteDataStore(forIdentifier: clone.dataStoreId)
        } else {
            config.websiteDataStore = WKWebsiteDataStore.nonPersistent()
        }

        let contentController = WKUserContentController()
        contentController.addUserScript(makeIsolationUserScript(for: clone))
        config.userContentController = contentController
        config.allowsInlineMediaPlayback = true
        config.applicationNameForUserAgent = "Version/18.2 Mobile/15E148 Safari/604.1"
        config.preferences.javaScriptCanOpenWindowsAutomatically = true
        config.defaultWebpagePreferences.allowsContentJavaScript = true

        return config
    }

    @MainActor
    static func clearCloneDataStore(for clone: CloneInstance) async {
        if #available(iOS 17.0, *) {
            let store = WKWebsiteDataStore(forIdentifier: clone.dataStoreId)
            let types = WKWebsiteDataStore.allWebsiteDataTypes()
            let records = await store.dataRecords(ofTypes: types)
            await store.removeData(ofTypes: types, for: records)
            try? await WKWebsiteDataStore.remove(forIdentifier: clone.dataStoreId)
        }
    }

    /// Clears only transient network/Mtop anti-bot cookies & caches while preserving login session cookies if needed,
    /// or repairs corrupted `_m_h5_tk` / `x5sec` tokens when a web view reports network issues.
    @MainActor
    static func repairNetworkSession(for clone: CloneInstance, webView: WKWebView?) async {
        if #available(iOS 17.0, *) {
            let store = WKWebsiteDataStore(forIdentifier: clone.dataStoreId)
            let cacheTypes: Set<String> = [
                WKWebsiteDataTypeDiskCache,
                WKWebsiteDataTypeMemoryCache,
                WKWebsiteDataTypeOfflineWebApplicationCache,
                WKWebsiteDataTypeFetchCache,
                WKWebsiteDataTypeServiceWorkerRegistrations
            ]
            let records = await store.dataRecords(ofTypes: cacheTypes)
            await store.removeData(ofTypes: cacheTypes, for: records)

            let cookieStore = store.httpCookieStore
            let cookies = await cookieStore.allCookies()
            for cookie in cookies {
                let name = cookie.name.lowercased()
                if name.contains("_m_h5_tk") || name.contains("x5sec") || name.contains("xlly") || name.contains("tfstk") || name.contains("isg") {
                    await cookieStore.deleteCookie(cookie)
                }
            }
        }
        if let webView = webView {
            webView.customUserAgent = userAgent(for: clone, desktopMode: false)
            webView.reloadFromOrigin()
        }
    }
}
