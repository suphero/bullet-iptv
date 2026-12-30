import Foundation
import os
import Security

/// The only place of an Apple TV app that is sure to stay.
final class Defaults: Kept {
    func read(_ name: String) -> String { UserDefaults.standard.string(forKey: name) ?? "" }
    func write(_ name: String, _ text: String) { UserDefaults.standard.set(text, forKey: name) }
}

/// The keychain, for the addresses of the lists.
final class Vault: Kept {
    private func item(_ name: String) -> [CFString: Any] { [kSecClass: kSecClassGenericPassword, kSecAttrService: "com.bulletiptv.app", kSecAttrAccount: name] }
    func read(_ name: String) -> String {
        var out: CFTypeRef?
        let q = item(name).merging([kSecReturnData: true]) { $1 }
        return SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess ? String(decoding: out as? Data ?? Data(), as: UTF8.self) : ""
    }
    func write(_ name: String, _ text: String) {
        SecItemDelete(item(name) as CFDictionary)
        if text.isEmpty { return }
        SecItemAdd(item(name).merging([kSecValueData: Data(text.utf8), kSecAttrAccessible: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly]) { $1 } as CFDictionary, nil)
    }
}

/// One line for the log: numbers only, never a name or an address.
private let log = Logger(subsystem: "com.bulletiptv.app", category: "tv")
func note(_ line: String) { log.notice("\(line, privacy: .public)") }
@_cdecl("app_note") func app_note(_ line: UnsafePointer<UInt8>, _ n: Int) { note(String(decoding: UnsafeBufferPointer(start: line, count: n), as: UTF8.self)) }

func after(_ ms: Int, _ run: @escaping () -> Void) -> () -> Void { let w = DispatchWorkItem(block: run); DispatchQueue.main.asyncAfter(deadline: .now() + .milliseconds(ms), execute: w); return w.cancel }
func clock() -> Int64 { Int64(Date().timeIntervalSince1970 * 1000) }
