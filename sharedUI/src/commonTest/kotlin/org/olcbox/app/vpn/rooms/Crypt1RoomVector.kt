package org.olcbox.app.vpn.rooms

import org.olcbox.app.crypt.CryptCodec

/**
 * An encrypted list for the room refresh's tests: the case `two-lines` of
 * vectors/crypt1.json, the vectors the app's codec, the CLI's crypt1 port and the
 * iPhone tunnel's (iosApp/Tests/ListCryptTests.swift) are held to, under the vectors'
 * fixed test master; [OTHER_MASTER] is the case `wrong-key`'s. LinkVectorsTest holds
 * these to the file. Its two lines are one room `r` under the key `k`, of the carriers
 * `a` and `b`.
 *
 * ai-generated: the whole file.
 */
object Crypt1RoomVector {
    const val MASTER = "AAcOFRwjKjE4P0ZNVFtiaXB3foWMk5qhqK+2vcTL0tk="
    const val BLOB =
        "AgICAgICAgICAgICAgICAqMATpU-FB81NO1aJblbriLWsUv_SbjNxYbS5W37FlqNH7i0S3kbDD3xyAx_5GzUSfIy" +
            "-9WdSvfu-k2gksMCz_iZKON33DwT414A29OXUtsxoacQqbH7Rfkk3hwsyrGXow"
    const val PLAIN = "olcrtc://a?vp8channel@r#k\$x\nolcrtc://b?vp8channel@r#k\$y\n"
    const val OTHER_MASTER = "AQAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="

    fun codec(master: String = MASTER): CryptCodec = CryptCodec(requireNotNull(CryptCodec.decodeMaster(master)))
}
