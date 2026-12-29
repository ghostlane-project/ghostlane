package org.olcbox.app.crypt

import org.olcbox.app.GeneratedAppInfo

/**
 * `ghostlane://crypt2/<blob>`: a list's address that any provider hides by itself,
 * with the public key the provider guide (`docs/site/en/providers/encrypted.md`) prints, for the app alone to open.
 *
 * The blob is base64url of `public key of this link(32) | IV(16) |
 * AES-256-CBC/PKCS7 text | HMAC-SHA256(IV | text)(32)`. The provider's program
 * makes a key pair for the one link and forgets its private half; both sides
 * reach the same secret by X25519, and the two keys are
 * `sha256(label | secret | the link's public key | the app's public key)`.
 *
 * What it opens is what a paste accepts, and the list counts as encrypted from
 * then on (`listSettingsHidden`): neither its address nor its servers are shown,
 * shared or logged.
 */
class HiddenLinks(private val key: ByteArray) {
    private val own = X25519.publicKey(key)

    /** What [link] hides, or null: another link, one damaged on the way, or made for another key. */
    fun open(link: String): String? {
        if (!isHiddenLink(link)) return null
        val raw = Base64Url.decode(link.trim().substring(PREFIX.length)) ?: return null
        if (raw.size < X25519.SIZE) return null
        val theirs = raw.copyOf(X25519.SIZE)
        val secret = X25519.multiply(key, theirs) + theirs + own
        return CryptCodec.open(
            encKey = PlatformCrypto.sha256(ENC_LABEL + secret),
            macKey = PlatformCrypto.sha256(MAC_LABEL + secret),
            raw = raw.copyOfRange(X25519.SIZE, raw.size)
        )?.decodeToString()
    }

    companion object {
        const val PREFIX = "ghostlane://crypt2/"

        /** The half providers have; the provider guide and the programs in `docs/providers/` print it. */
        const val PUBLIC_KEY = "wTJrFbsBqTQ+QwCODPXAPFMYMuVCopdNDJeWmvwnSjI="
        private val ENC_LABEL = "ghostlane-crypt2-enc".encodeToByteArray()
        private val MAC_LABEL = "ghostlane-crypt2-mac".encodeToByteArray()

        /** By its mark alone, for a build without the key as well. */
        fun isHiddenLink(text: String): Boolean = text.trim().startsWith(PREFIX, ignoreCase = true)

        /** From the key baked in; null in a build without one, or with one that is not [PUBLIC_KEY]'s. */
        fun default(baked: String = GeneratedAppInfo.CRYPT_KEY_V2): HiddenLinks? {
            val key = CryptCodec.decodeMaster(baked) ?: return null
            return HiddenLinks(key).takeIf { it.own.contentEquals(CryptCodec.decodeMaster(PUBLIC_KEY)) }
        }
    }
}
