import Foundation

/// The texts in the chosen language, from phone/words: one file for each language, English for what another lacks.
enum Said {
    private static func file(_ code: String) -> [String: Any] {
        guard let u = Bundle.main.url(forResource: code, withExtension: "json", subdirectory: "words"), let d = try? Data(contentsOf: u) else { return [:] }
        return (try? JSONSerialization.jsonObject(with: d)) as? [String: Any] ?? [:]
    }
    private static let english = file("en")
    private static var chosen = file(lang)
    /// The chosen one; until then the first of the device's languages that there is a file for.
    static private(set) var lang = UserDefaults.standard.string(forKey: "lang")
        ?? Locale.preferredLanguages.map { String($0.prefix { $0 != "-" }) }.first { !file($0).isEmpty } ?? "en"
    /// The languages there are with their own names, English first.
    static let all: [(code: String, name: String)] = (Bundle.main.urls(forResourcesWithExtension: "json", subdirectory: "words") ?? [])
        .map { $0.deletingPathExtension().lastPathComponent }.sorted { ($0 == "en" ? "" : $0) < ($1 == "en" ? "" : $1) }.map { ($0, file($0)["language"] as? String ?? $0) }

    static func speak(_ code: String) { lang = code; chosen = file(code); UserDefaults.standard.set(code, forKey: "lang") }
    static func say(_ key: String, _ with: String...) -> String {
        var t = chosen[key] as? String ?? english[key] as? String ?? key
        for (i, w) in with.enumerated() { t = t.replacingOccurrences(of: "{\(i)}", with: w) }
        return t
    }
    /// "1 episode", "3 episodes": the text for this many.
    static func count(_ key: String, _ n: Int) -> String {
        let found = chosen[key] ?? english[key]
        let t = (found as? [String: String]).map { (n == 1 ? $0["one"] : nil) ?? $0["other"] ?? "{0}" } ?? found as? String ?? "{0}"
        return t.replacingOccurrences(of: "{0}", with: "\(n)")
    }
    /// The name of a language that a stream gives as "tr" or "tur".
    static func language(_ code: String) -> String {
        code.isEmpty || code == "und" ? say("language_not_given") : Locale(identifier: lang).localizedString(forLanguageCode: code).map { $0.prefix(1).uppercased(with: Locale(identifier: lang)) + $0.dropFirst() } ?? code
    }
}
