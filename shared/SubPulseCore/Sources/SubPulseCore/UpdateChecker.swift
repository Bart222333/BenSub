import Foundation

public struct ReleaseInfo: Equatable, Sendable {
    public let version: String
    public let notes: String
    public let downloadURL: String

    public init(version: String, notes: String, downloadURL: String) {
        self.version = version
        self.notes = notes
        self.downloadURL = downloadURL
    }
}

public enum UpdateChecker {
    public static let manifestURL = "https://raw.githubusercontent.com/Bart222333/app-updates/main/versions.json"
    public static let publicUpdatesRepo = "Bart222333/app-updates"
    public static let fallbackRepos = ["Bart222333/BenSub", "Bart222333/SubPulse"]

    public static var currentVersion: String {
        Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "1.7.0"
    }

    public static func isNewer(remote: String, local: String) -> Bool {
        let rParts = parseSemverParts(remote)
        let lParts = parseSemverParts(local)
        guard !rParts.isEmpty else { return false }
        let count = max(rParts.count, lParts.count)
        for i in 0..<count {
            let rv = i < rParts.count ? rParts[i] : 0
            let lv = i < lParts.count ? lParts[i] : 0
            if rv != lv { return rv > lv }
        }
        return false
    }

    private static func parseSemverParts(_ raw: String) -> [Int] {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            .trimmingCharacters(in: CharacterSet(charactersIn: "vV"))
        let core = trimmed.split(separator: "-", maxSplits: 1, omittingEmptySubsequences: false).first.map(String.init) ?? trimmed
        let segments = core.split(separator: ".")
        guard !segments.isEmpty else { return [] }
        var result: [Int] = []
        for seg in segments {
            guard let val = Int(seg) else { return [] }
            result.append(val)
        }
        return result
    }

    /// 根据目标资产文件名映射 versions.json 中的可选平台直链字段名与规范化资产名
    public static func platformFieldKey(for assetName: String) -> (field: String, canonicalAsset: String) {
        let lower = assetName.lowercased()
        if lower.contains("arm64") && lower.hasSuffix(".zip") {
            return ("macos_arm64_url", "BenSub-arm64.app.zip")
        } else if lower.contains("universal") && lower.hasSuffix(".zip") {
            return ("macos_universal_url", "BenSub-Universal.app.zip")
        } else if lower.hasSuffix(".ipa") {
            return ("ipa_url", "BenSub.ipa")
        } else if lower.hasSuffix(".apk") {
            return ("apk_url", "BenSub.apk")
        } else {
            return ("download_url", assetName)
        }
    }

    /// 解析公开免鉴权清单 versions.json（优先读取 apps["BenSub"]，兼容回退 apps["SubPulse"]）
    public static func parseManifest(data: Data, assetName: String) throws -> ReleaseInfo {
        guard let root = try JSONSerialization.jsonObject(with: data) as? [String: Any],
              let apps = root["apps"] as? [String: Any] else {
            throw NSError(domain: "UpdateChecker", code: -1, userInfo: [NSLocalizedDescriptionKey: "更新清单格式无效"])
        }
        guard let entry = (apps["BenSub"] as? [String: Any]) ?? (apps["SubPulse"] as? [String: Any]) else {
            throw NSError(domain: "UpdateChecker", code: 404, userInfo: [NSLocalizedDescriptionKey: "更新清单中未找到 BenSub 条目"])
        }
        let rawVer = (entry["version"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let version = rawVer.trimmingCharacters(in: CharacterSet(charactersIn: "vV"))
        guard !parseSemverParts(version).isEmpty else {
            throw NSError(domain: "UpdateChecker", code: -2, userInfo: [NSLocalizedDescriptionKey: "更新清单版本号无效"])
        }

        let notes = (entry["notes"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let (fieldKey, canonicalAsset) = platformFieldKey(for: assetName)

        let directPlatformURL = (entry[fieldKey] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let genericDownloadURL = (entry["download_url"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let defaultReleaseAssetURL = "https://github.com/\(publicUpdatesRepo)/releases/download/BenSub-v\(version)/\(canonicalAsset)"

        let resolvedURL: String
        if !directPlatformURL.isEmpty {
            resolvedURL = directPlatformURL
        } else if !genericDownloadURL.isEmpty {
            resolvedURL = genericDownloadURL
        } else {
            resolvedURL = defaultReleaseAssetURL
        }

        return ReleaseInfo(version: version, notes: notes, downloadURL: resolvedURL)
    }

    public static func fetchLatestRelease(
        assetName: String,
        fallbackAssetNames: [String] = [],
        userAgent: String
    ) async throws -> ReleaseInfo {
        // 1. 优先请求公开免鉴权清单 app-updates/versions.json
        if let url = URL(string: manifestURL) {
            var req = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 12)
            req.setValue(userAgent, forHTTPHeaderField: "User-Agent")
            do {
                let (data, resp) = try await URLSession.shared.data(for: req)
                if let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode) {
                    return try parseManifest(data: data, assetName: assetName)
                } else {
                    let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
                    fputs("[BenSub UpdateChecker] versions.json HTTP \(code)，回退 GitHub Releases 检查\n", stderr)
                }
            } catch {
                fputs("[BenSub UpdateChecker] 请求 versions.json 失败（\(error.localizedDescription)），回退 GitHub Releases 检查\n", stderr)
            }
        }

        // 2. 回退 GitHub Releases（兼容新旧仓库名与资产文件名）
        let candidateAssets = [assetName] + fallbackAssetNames
        var lastError: Error?
        for repo in fallbackRepos {
            do {
                return try await fetchFromGitHubRelease(repo: repo, candidateAssets: candidateAssets, userAgent: userAgent)
            } catch {
                fputs("[BenSub UpdateChecker] 回退检查 \(repo) 失败：\(error.localizedDescription)\n", stderr)
                lastError = error
            }
        }
        throw lastError ?? NSError(domain: "UpdateChecker", code: 404, userInfo: [NSLocalizedDescriptionKey: "检查更新失败，请稍后重试"])
    }

    private static func fetchFromGitHubRelease(
        repo: String,
        candidateAssets: [String],
        userAgent: String
    ) async throws -> ReleaseInfo {
        // 优先尝试 GitHub Releases API 以精确匹配新旧资产名与发行说明
        if let apiURL = URL(string: "https://api.github.com/repos/\(repo)/releases/latest") {
            var apiReq = URLRequest(url: apiURL, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 12)
            apiReq.setValue("application/vnd.github+json", forHTTPHeaderField: "Accept")
            apiReq.setValue(userAgent, forHTTPHeaderField: "User-Agent")
            if let (data, resp) = try? await URLSession.shared.data(for: apiReq),
               let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode),
               let obj = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
               let rawTag = obj["tag_name"] as? String {
                let version = rawTag.trimmingCharacters(in: CharacterSet(charactersIn: "vV"))
                let notes = (obj["body"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                let assets = (obj["assets"] as? [[String: Any]]) ?? []
                var matchedURL: String?
                for candidate in candidateAssets {
                    if let hit = assets.first(where: { ($0["name"] as? String)?.caseInsensitiveCompare(candidate) == .orderedSame }),
                       let dl = hit["browser_download_url"] as? String, !dl.isEmpty {
                        matchedURL = dl
                        break
                    }
                }
                let fallbackPage = (obj["html_url"] as? String)
                    ?? "https://github.com/\(repo)/releases/download/\(rawTag)/\(candidateAssets.first ?? "BenSub.zip")"
                return ReleaseInfo(version: version, notes: notes, downloadURL: matchedURL ?? fallbackPage)
            }
        }

        // 若 API 受限流影响，再尝试 HEAD 重定向获取 tag
        guard let url = URL(string: "https://github.com/\(repo)/releases/latest") else {
            throw URLError(.badURL)
        }
        var request = URLRequest(url: url)
        request.httpMethod = "HEAD"
        request.setValue(userAgent, forHTTPHeaderField: "User-Agent")
        request.timeoutInterval = 12

        let (_, response) = try await URLSession.shared.data(for: request)
        guard let finalURL = response.url?.absoluteString,
              let range = finalURL.range(of: "/releases/tag/") else {
            throw NSError(domain: "UpdateChecker", code: 404, userInfo: [NSLocalizedDescriptionKey: "暂无已发布的版本"])
        }
        let rawTag = String(finalURL[range.upperBound...]).components(separatedBy: "?").first ?? ""
        let version = rawTag.trimmingCharacters(in: CharacterSet(charactersIn: "vV"))
        let primaryAsset = candidateAssets.first ?? "BenSub-Universal.app.zip"
        let dlURL = "https://github.com/\(repo)/releases/download/\(rawTag)/\(primaryAsset)"
        return ReleaseInfo(version: version, notes: "", downloadURL: dlURL)
    }
}
