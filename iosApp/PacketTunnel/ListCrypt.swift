import CommonCrypto
import Foundation

/// crypt1, decrypt only: the body a list answers with when its address asks
/// for an encrypted one (`crypt=1`), as the app hands its lists out.
///
/// The wire form is the coordinator's, and the app's (CryptCodec.kt) and the
/// CLI's (cli/crates/gl-links/src/crypt1.rs) reading of it: base64url,
/// unpadded, of `IV(16) | AES-256-CBC/PKCS7 ciphertext | HMAC-SHA256(IV |
/// ciphertext)(32)`, under `sha256("olcrtc-crypt-v1-enc" | master)` and
/// `sha256("olcrtc-crypt-v1-mac" | master)`. All three are held to one set of
/// vectors (sharedUI/src/commonTest/resources/vectors/crypt1.json), this one by
/// iosApp/Tests/ListCryptTests.swift.
///
/// The master is the build's, baked into the app's Kotlin; this process links
/// no Kotlin, so the app hands it over in olcrtc.json
/// (`OlcrtcEngine.Parameters.listKey`), for a list that answers encrypted
/// only. Neither the key nor anything it opens is ever logged.
///
/// CommonCrypto, so its test runs where CommonCrypto is (a Mac:
/// scripts/test-ios-room-list.sh); RoomList, which decides when to ask it,
/// stays Foundation-only.
///
/// ai-generated: the whole file.
struct ListCrypt {
    private static let encLabel = Array("olcrtc-crypt-v1-enc".utf8)
    private static let macLabel = Array("olcrtc-crypt-v1-mac".utf8)
    private static let ivLength = 16
    private static let tagLength = 32

    private let encKey: [UInt8]
    private let macKey: [UInt8]

    /// From the master as the app hands it over: 32 bytes in base64, standard
    /// or url-safe, padded or not. Nil for anything else.
    init?(master: String) {
        guard let raw = Self.bytes(master), raw.count == 32 else { return nil }
        encKey = Self.sha256(Self.encLabel + raw)
        macKey = Self.sha256(Self.macLabel + raw)
    }

    /// The text of one bare blob, or nil: not base64, too short, a tag that
    /// does not verify (another key, a damaged answer), or bad padding. The
    /// tag is compared in constant time, and before anything is decrypted.
    func open(_ blob: String) -> String? {
        guard let raw = Self.bytes(blob),
              raw.count >= Self.ivLength + kCCBlockSizeAES128 + Self.tagLength
        else { return nil }
        let iv = Array(raw[0..<Self.ivLength])
        let ciphertext = Array(raw[Self.ivLength..<(raw.count - Self.tagLength)])
        let tag = Array(raw[(raw.count - Self.tagLength)...])
        guard ciphertext.count % kCCBlockSizeAES128 == 0,
              Self.equalInConstantTime(Self.hmacSha256(key: macKey, iv + ciphertext), tag),
              let plain = Self.aesCbcDecrypt(key: encKey, iv: iv, ciphertext)
        else { return nil }
        // As the app's codec and the CLI read it: not refused for a stray byte.
        return String(decoding: plain, as: UTF8.self)
    }

    /// Base64 in either alphabet, padded or not, with no whitespace inside.
    static func bytes(_ text: String) -> [UInt8]? {
        var standard = text.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "-", with: "+")
            .replacingOccurrences(of: "_", with: "/")
        guard !standard.isEmpty else { return nil }
        let remainder = standard.count % 4
        if remainder != 0 { standard += String(repeating: "=", count: 4 - remainder) }
        guard let data = Data(base64Encoded: standard) else { return nil }
        return [UInt8](data)
    }

    static func equalInConstantTime(_ lhs: [UInt8], _ rhs: [UInt8]) -> Bool {
        guard lhs.count == rhs.count else { return false }
        var difference: UInt8 = 0
        for index in lhs.indices {
            difference |= lhs[index] ^ rhs[index]
        }
        return difference == 0
    }

    private static func sha256(_ data: [UInt8]) -> [UInt8] {
        var digest = [UInt8](repeating: 0, count: Int(CC_SHA256_DIGEST_LENGTH))
        let length = CC_LONG(data.count)
        _ = CC_SHA256(data, length, &digest)
        return digest
    }

    private static func hmacSha256(key: [UInt8], _ message: [UInt8]) -> [UInt8] {
        var mac = [UInt8](repeating: 0, count: Int(CC_SHA256_DIGEST_LENGTH))
        CCHmac(CCHmacAlgorithm(kCCHmacAlgSHA256), key, key.count, message, message.count, &mac)
        return mac
    }

    /// AES-256-CBC with PKCS7 padding; nil when CommonCrypto refuses it (bad
    /// padding, a wrong length).
    private static func aesCbcDecrypt(key: [UInt8], iv: [UInt8], _ ciphertext: [UInt8]) -> [UInt8]? {
        let capacity = ciphertext.count + kCCBlockSizeAES128
        var plain = [UInt8](repeating: 0, count: capacity)
        var moved = 0
        let status = CCCrypt(
            CCOperation(kCCDecrypt),
            CCAlgorithm(kCCAlgorithmAES),
            CCOptions(kCCOptionPKCS7Padding),
            key, key.count,
            iv,
            ciphertext, ciphertext.count,
            &plain, capacity,
            &moved
        )
        guard status == CCCryptorStatus(kCCSuccess) else { return nil }
        return Array(plain.prefix(moved))
    }
}
