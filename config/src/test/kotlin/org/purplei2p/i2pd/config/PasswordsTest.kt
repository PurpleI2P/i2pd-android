package org.purplei2p.i2pd.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PasswordsTest {
    @Test
    fun `password options are recognized by name`() {
        val names = listOf("http.pass", "i2pcontrol.password", "rpcpass", "webircpassword", "http.user", "http.auth", "rpcpath", "keys")
        assertEquals(names.take(4), names.filter(Passwords::isPassword))
    }

    @Test
    fun `generated passwords are random and safe in a config file`() {
        val password = Passwords.generate()
        assertTrue(password, password.matches(Regex("[A-Za-z0-9]{20}")))
        assertNotEquals(password, Passwords.generate())
    }
}
