package org.purplei2p.i2pd.service

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** Fragment of the describeOptions output. */
internal val TEST_OPTIONS = listOf(
    "loglevel\tstring\t1\twarn\tLevel of logging",
    "http.enabled\tbool\t1\ttrue\tEnable webconsole",
    "http.port\tuint16\t1\t7070\tWebconsole port",
    "httpproxy.enabled\tbool\t1\ttrue\tEnable HTTP Proxy",
    "httpproxy.port\tuint16\t1\t4444\tHTTP Proxy port",
    "httpproxy.keys\tstring\t1\ttransient-proxy\tKeys",
    "sam.port\tuint16\t1\t7656\tSAM port",
).joinToString("\n")

class RouterConfigTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val preparer by lazy { DataDirPreparer(tmp.root, FakeAssets()) { "1" } }
    private var described = 0
    private var i2pd = "3.0.0"
    private fun config() = RouterConfig(preparer, { i2pd }) { described++; TEST_OPTIONS }
    private val config by lazy { config() }
    private val file get() = File(preparer.dataDir, "i2pd.conf")

    @Test
    fun `changes made at the same time do not undo each other`() = runBlocking {
        config.load()
        val changes = mapOf("loglevel" to "info", "http.port" to "7071", "httpproxy.port" to "4445", "sam.port" to "7657")
        repeat(20) { round ->
            changes.map { (name, value) ->
                launch(Dispatchers.Default) { config.update { it.set(name, if (name == "loglevel") value else "${value.toInt() + round}") } }
            }.forEach { it.join() }
            val saved = config.load()
            assertEquals("${7071 + round}", saved.effectiveValue("http.port"))
            assertEquals("${4445 + round}", saved.effectiveValue("httpproxy.port"))
            assertEquals("${7657 + round}", saved.effectiveValue("sam.port"))
            assertEquals("info", saved.effectiveValue("loglevel"))
        }
        assertTrue("comments stay", file.readText().startsWith("# bundled\n"))
    }

    @Test
    fun `a failed change saves nothing and does not block the next one`() = runBlocking {
        config.load()
        val before = file.readText()
        val error = runCatching {
            config.update {
                it.set("http.port", "1")
                throw IOException("no")
            }
        }.exceptionOrNull()
        assertTrue(error is IOException)
        assertEquals(before, file.readText())
        config.update { it.set("http.port", "7072") }
        assertEquals("7072", config.load().effectiveValue("http.port"))
    }

    @Test
    fun `the first save of a session keeps the previous file`() = runBlocking {
        val original = config.loadText()
        config.save("loglevel = info\n")
        config.save("loglevel = debug\n")
        assertEquals(original, File(preparer.dataDir, "i2pd.conf.bak").readText())
        assertEquals("loglevel = debug\n", file.readText())
        assertFalse(File(preparer.dataDir, "i2pd.conf.tmp").exists())
    }

    @Test
    fun `pending changes compare effective values with the started config`() = runBlocking {
        val state = MutableStateFlow(RouterState(lifecycle = Lifecycle.Running))
        val pending = config.pendingChanges(state)
        config.load()
        config.onRouterStarting()
        assertEquals(emptyList<Any>(), pending.first())

        config.save("[http]\nport = 7070\n") // defaults left out, another layout
        assertEquals(emptyList<Any>(), pending.first())

        config.update { it.set("http.port", "7071") }
        assertEquals(listOf("http.port"), pending.first().map { it.name })
        assertEquals("7070", config.loadStarted().effectiveValue("http.port"))

        state.value = RouterState(lifecycle = Lifecycle.Stopped)
        assertEquals(emptyList<Any>(), pending.first())

        config.revertToStarted()
        assertEquals("7070", config.load().effectiveValue("http.port"))
    }

    @Test
    fun `options are read from the library once per i2pd version`() = runBlocking {
        config().schema()
        config().schema()
        assertEquals(1, described)
        i2pd = "3.0.1"
        config().schema()
        assertEquals(2, described)
        assertEquals(listOf("schema-3.0.1.tsv"), tmp.root.list().orEmpty().filter { it.startsWith("schema-") })
    }
}
