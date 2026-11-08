import Foundation
import WebKit

enum IdentityIsolationEngine {
    private static let iosVersions: [(os: String, webkit: String, mobile: String, safari: String)] = [
        ("18_2", "605.1.15", "15E148", "604.1"),
        ("18_1_1", "605.1.15", "15E148", "604.1"),
        ("18_0_1", "605.1.15", "15E148", "604.1"),
        ("17_6_1", "605.1.15", "15E148", "604.1"),
        ("17_5_1", "605.1.15", "15E148", "604.1"),
        ("17_4_1", "605.1.15", "15E148", "604.1")
    ]

    static func userAgent(for clone: CloneInstance) -> String {
        let index = Int(clone.deviceSeed % UInt64(iosVersions.count))
        let v = iosVersions[index]
        let buildSuffix = String(format: "%02X", (clone.deviceSeed >> 8) & 0xFF)
        return "Mozilla/5.0 (iPhone; CPU iPhone OS \(v.os) like Mac OS X) AppleWebKit/\(v.webkit) (KHTML, like Gecko) Version/\(v.os.replacingOccurrences(of: "_", with: ".")) Mobile/\(v.mobile)\(buildSuffix) Safari/\(v.safari)"
    }

    static func makeIsolationUserScript(for clone: CloneInstance) -> WKUserScript {
        let seed = clone.deviceSeed
        let noiseR = Int((seed & 0x03) + 1)
        let noiseG = Int(((seed >> 2) & 0x03) + 1)
        let noiseB = Int(((seed >> 4) & 0x03) + 1)
        let cores = [6, 6, 8][Int(seed % 3)]
        let deviceId = clone.dataStoreId.uuidString.replacingOccurrences(of: "-", with: "").lowercased()

        let js = """
        (function() {
            'use strict';
            const CLONE_ID = '\(deviceId)';
            const NOISE_R = \(noiseR);
            const NOISE_G = \(noiseG);
            const NOISE_B = \(noiseB);

            try {
                Object.defineProperty(navigator, 'hardwareConcurrency', {
                    get: function() { return \(cores); },
                    configurable: true
                });
            } catch (e) {}

            // Deterministic Canvas fingerprint isolation per clone
            try {
                const origToDataURL = HTMLCanvasElement.prototype.toDataURL;
                HTMLCanvasElement.prototype.toDataURL = function() {
                    try {
                        const ctx = this.getContext('2d');
                        if (ctx && this.width > 0 && this.height > 0) {
                            const img = ctx.getImageData(0, 0, 1, 1);
                            img.data[0] = (img.data[0] + NOISE_R) & 0xFF;
                            img.data[1] = (img.data[1] + NOISE_G) & 0xFF;
                            img.data[2] = (img.data[2] + NOISE_B) & 0xFF;
                            ctx.putImageData(img, 0, 0);
                        }
                    } catch (err) {}
                    return origToDataURL.apply(this, arguments);
                };
            } catch (e) {}

            // WebGL renderer parameter isolation per clone
            try {
                const origGetParameter = WebGLRenderingContext.prototype.getParameter;
                WebGLRenderingContext.prototype.getParameter = function(param) {
                    if (param === 37445) return 'Apple Inc.';
                    if (param === 37446) return 'Apple GPU (Slot-' + CLONE_ID.slice(0, 4).toUpperCase() + ')';
                    return origGetParameter.apply(this, arguments);
                };
            } catch (e) {}

            // Window name isolation to prevent cross-navigation tracking
            try {
                if (!window.name || window.name.indexOf('ljm_') !== 0) {
                    window.name = 'ljm_' + CLONE_ID.slice(0, 12);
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
        config.applicationNameForUserAgent = "Mobile/15E148 Safari/604.1 LJM/\(clone.cloneIndex)"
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
}
