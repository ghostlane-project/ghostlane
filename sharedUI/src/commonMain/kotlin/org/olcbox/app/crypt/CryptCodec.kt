package org.olcbox.app.crypt

import org.olcbox.app.GeneratedAppInfo

/**
 * crypt1 decrypt-only codec. Wire format matches the coordinator's crypt_link
 * service exactly (see docs/superpowers/plans/2026-07-18-olcbox-hidden-settings-crypt-links.md).
 * Detection is marker-only, so plain links/bodies are never mis-decrypted.
 */
class CryptCodec(masterKey: ByteArray) {
    private val encKey: ByteArray
    private val macKey: ByteArray

    init {
        require(masterKey.size == 32) { "crypt1 master key must be 32 bytes" }
        encKey = PlatformCrypto.sha256(ENC_LABEL + masterKey)
        macKey = PlatformCrypto.sha256(MAC_LABEL + masterKey)
    }

    /** `olcrtc://crypt1/<blob>` → decrypted payload (a URL or olcrtc lines), else null. */
    fun decryptLink(text: String): String? {
        val trimmed = text.trim()
        if (!trimmed.startsWith(LINK_PREFIX)) return null // marker-only
        return decryptBlob(trimmed.removePrefix(LINK_PREFIX))?.decodeToString()
    }

    /** A bare crypt1 blob (encrypted `/sub` body) → plaintext, else null. */
    fun decryptBody(text: String): String? = decryptBlob(text.trim())?.decodeToString()

    private fun decryptBlob(blob: String): ByteArray? {
        val raw = Base64Url.decode(blob) ?: return null
        return open(encKey, macKey, raw)
    }

    companion object {
        private const val LINK_PREFIX = "olcrtc://crypt1/"

        /** `IV(16) | AES-256-CBC/PKCS7 text | HMAC-SHA256(IV | text)(32)` in the clear, or null when the tag is another's. */
        internal fun open(encKey: ByteArray, macKey: ByteArray, raw: ByteArray): ByteArray? {
            if (raw.size < 16 + 32) return null
            val iv = raw.copyOfRange(0, 16)
            val tag = raw.copyOfRange(raw.size - 32, raw.size)
            val ct = raw.copyOfRange(16, raw.size - 32)
            val expected = PlatformCrypto.hmacSha256(macKey, iv + ct)
            if (!constantTimeEquals(expected, tag)) return null
            return PlatformCrypto.aesCbcDecrypt(encKey, iv, ct)
        }

        private val ENC_LABEL = "olcrtc-crypt-v1-enc".encodeToByteArray()
        private val MAC_LABEL = "olcrtc-crypt-v1-mac".encodeToByteArray()

        /** Built from the baked key; null when unset (crypt disabled in this build). */
        fun default(): CryptCodec? {
            val key = decodeMaster(GeneratedAppInfo.CRYPT_KEY_V1) ?: return null
            return CryptCodec(key)
        }

        /**
         * Marker-only: is this one of our encrypted links, or one a provider hid
         * ([HiddenLinks])? Answers without a key, because the answer is needed even
         * in a build that cannot open the link.
         */
        fun isCryptLink(text: String): Boolean =
            text.trim().startsWith(LINK_PREFIX) || HiddenLinks.isHiddenLink(text)

        /**
         * Is [text] an encrypted link, or the address of an encrypted list, that
         * this build has no key for? The keys are baked into our own releases and
         * are not in the repository, so a build anyone makes from source has none.
         */
        fun lacksKeyFor(
            text: String,
            bakedV1: String = GeneratedAppInfo.CRYPT_KEY_V1,
            bakedV2: String = GeneratedAppInfo.CRYPT_KEY_V2
        ): Boolean =
            if (HiddenLinks.isHiddenLink(text)) HiddenLinks.default(bakedV2) == null
            else (isCryptLink(text) || asksEncryptedBody(text)) && decodeMaster(bakedV1) == null

        /**
         * Whether the list at [url] answers with an encrypted body: its address asks
         * for one (`crypt=1`). The list fetch decrypts by this mark alone, never by a
         * guess at the body, and so do the room refreshes that re-read the list while
         * connected ([forList], [listKeyFor]).
         */
        fun asksEncryptedBody(url: String?): Boolean = url?.contains("crypt=1") == true

        /**
         * The master key, base64 as baked, for a reader of the list at [url] that
         * cannot ask [default] itself: the iPhone's tunnel extension, which links no
         * Kotlin and re-reads the list while the app sleeps. Null unless [url] asks
         * for an encrypted body and [baked] is a key. It goes into the App Group's
         * olcrtc.json beside the line's own key, and into no log.
         */
        fun listKeyFor(url: String?, baked: String = GeneratedAppInfo.CRYPT_KEY_V1): String? =
            baked.trim().takeIf { asksEncryptedBody(url) && decodeMaster(it) != null }

        /**
         * The codec for the answer of the list at [url]: one only when the list
         * answers encrypted ([asksEncryptedBody]) and this build has the key.
         */
        fun forList(url: String?, baked: String = GeneratedAppInfo.CRYPT_KEY_V1): CryptCodec? =
            listKeyFor(url, baked)?.let(::decodeMaster)?.let(::CryptCodec)

        /** Accept standard or url-safe base64, padded or not; must decode to 32 bytes. */
        fun decodeMaster(b64: String): ByteArray? {
            if (b64.isBlank()) return null
            val urlsafe = b64.trim().replace('+', '-').replace('/', '_')
            val bytes = Base64Url.decode(urlsafe) ?: return null
            return if (bytes.size == 32) bytes else null
        }
    }
}
