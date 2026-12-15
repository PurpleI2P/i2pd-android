package org.purplei2p.i2pd.config

import java.security.SecureRandom

/** Random passwords for options of i2pd.conf and tunnel parameters. */
object Passwords {
    /** Without characters that look alike, the password may have to be typed on another device. */
    private const val ALPHABET = "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private const val LENGTH = 20
    private val random = SecureRandom()

    fun generate(): String = String(CharArray(LENGTH) { ALPHABET[random.nextInt(ALPHABET.length)] })

    /** True for an option or parameter that holds a password: http.pass, i2pcontrol.password, rpcpass... */
    fun isPassword(name: String): Boolean = name.endsWith("pass") || name.endsWith("password")
}
