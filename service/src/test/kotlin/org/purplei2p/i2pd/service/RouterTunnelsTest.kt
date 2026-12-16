package org.purplei2p.i2pd.service

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class RouterTunnelsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val preparer by lazy { DataDirPreparer(tmp.root, FakeAssets()) { "1" } }
    private val tunnels by lazy { RouterTunnels(preparer, RouterConfig(preparer, { "3.0.0" }) { TEST_OPTIONS }) }
    private val state = MutableStateFlow(RouterState(lifecycle = Lifecycle.Running))

    private val client = listOf("type" to "client", "port" to "7000", "destination" to "a.i2p", "keys" to "a.dat")
    private val irc = "tunnels.d/irc.conf"

    private fun file(path: String) = File(preparer.dataDir, path)
    private suspend fun pending() = tunnels.pendingApply(state).first()
    private suspend fun start() {
        tunnels.load()
        tunnels.onRouterStarting()
    }

    @Test
    fun `new tunnels get their own files and are offered to a running router`() = runBlocking {
        start()
        assertEquals(TunnelsApply.NONE, pending())
        assertEquals("tunnels.d/my_site.conf", tunnels.create("my site", client))
        assertEquals("tunnels.d/my_site-2.conf", tunnels.create("my site", client))
        assertEquals(listOf("my site"), tunnels.load().file("tunnels.d/my_site.conf")!!.tunnels.map { it.name })
        assertEquals(TunnelsApply.RELOAD, pending())

        for (lifecycle in listOf(Lifecycle.Starting, Lifecycle.Stopping, Lifecycle.Stopped)) {
            state.value = RouterState(lifecycle = lifecycle)
            assertEquals("$lifecycle", TunnelsApply.NONE, pending())
        }
        state.value = RouterState(lifecycle = Lifecycle.Running)
        tunnels.markApplied()
        assertEquals(TunnelsApply.NONE, pending())
    }

    @Test
    fun `undoing a change clears the banner`() = runBlocking {
        start()
        val off = tunnels.setEnabled(irc, false)
        assertEquals("$irc.disabled", off)
        assertEquals(TunnelsApply.RELOAD, pending())
        assertEquals(irc, tunnels.setEnabled(off, true))
        assertEquals(TunnelsApply.NONE, pending())

        val text = file(irc).readText()
        tunnels.setTunnelEnabled(irc, "irc", false)
        assertEquals(TunnelsApply.RELOAD, pending())
        tunnels.setTunnelEnabled(irc, "irc", true)
        assertEquals(text, file(irc).readText())
        assertEquals(TunnelsApply.NONE, pending())
    }

    @Test
    fun `torrents tunnels need a restart`() = runBlocking {
        start()
        val path = tunnels.create("t", listOf("type" to "torrents", "keys" to "t.dat", "rpcport" to "9191"))
        assertEquals(TunnelsApply.RESTART, pending())
        tunnels.deleteTunnel(path, "t")
        assertFalse("a file left without tunnels is deleted", file(path).exists())
        assertEquals(TunnelsApply.NONE, pending())
    }

    @Test
    fun `changes of a file made at the same time are all kept`() = runBlocking {
        tunnels.load()
        (1..20).map { n -> launch(Dispatchers.Default) { tunnels.update(irc) { it.set("irc", "x$n", "$n") } } }.forEach { it.join() }
        val values = tunnels.load().file(irc)!!["irc"]!!.values
        assertEquals((1..20).map { "$it" }, (1..20).map { values["x$it"] })
        assertEquals("6668", values["port"])
    }

    @Test
    fun `only tunnel files can be changed`() = runBlocking {
        tunnels.load()
        for (path in listOf("i2pd.conf", "../x.conf", "tunnels.d/../i2pd.conf", "tunnels.d/sub/x.conf")) {
            assertTrue(path, runCatching { tunnels.saveText(path, "x") }.exceptionOrNull() is IOException)
        }
        assertTrue(runCatching { tunnels.deleteFile("tunnels.conf") }.exceptionOrNull() is IOException)
        assertTrue(runCatching { tunnels.append(irc, "irc", client) }.exceptionOrNull() is IOException)
        assertFalse(File(tmp.root, "x.conf").exists())
        assertTrue(file("i2pd.conf").readText().startsWith("# bundled"))
    }

    @Test
    fun `set shows what the main config contributes`() = runBlocking {
        val set = tunnels.load()
        assertEquals(mapOf("httpproxy" to "transient-proxy"), set.proxyKeys)
        assertEquals(mapOf("http" to 7070, "httpproxy" to 4444), set.servicePorts)
        assertNull(tunnels.address("irc.dat", encrypted = false, clientAuth = false))
    }
}
