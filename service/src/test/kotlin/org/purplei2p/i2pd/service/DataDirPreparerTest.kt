package org.purplei2p.i2pd.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream

/** Bundled files as a map of path to content. */
internal class FakeAssets(val files: MutableMap<String, String> = bundled()) : AssetSource {
    override fun list(path: String): List<String> =
        files.keys.filter { it.startsWith("$path/") }.map { it.removePrefix("$path/").substringBefore('/') }.distinct()

    override fun open(path: String): InputStream = files[path]?.byteInputStream() ?: throw FileNotFoundException(path)

    companion object {
        fun bundled() = mutableMapOf(
            "i2pd.conf" to "# bundled\nloglevel = warn\n[http]\nport = 7070\n",
            "tunnels.conf" to "# no tunnels\n",
            "tunnels.d/irc.conf" to "[irc]\ntype = client\nport = 6668\ndestination = irc.i2p\nkeys = irc.dat\n",
            "addressbook/addresses.csv" to "a",
            "certificates/reseed/old.crt" to "old",
            "torrents/web/index.html" to "web 1",
            "torrents/web/app.js" to "js 1",
        )
    }
}

class DataDirPreparerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val assets = FakeAssets()
    private var version = "1 3.0.0"
    private val preparer by lazy { DataDirPreparer(tmp.root, assets) { version } }

    private fun file(path: String) = File(preparer.dataDir, path)

    @Test
    fun `first start copies everything and passes explicit paths`() {
        val params = preparer.prepare()
        for ((path, text) in assets.files) assertEquals(path, text, file(path).readText())
        val root = preparer.dataDir.absolutePath
        assertEquals(root, params.dataDir)
        assertTrue("--conf=$root/i2pd.conf" in params.args)
        assertTrue("--tunnelsdir=$root/tunnels.d" in params.args)
    }

    @Test
    fun `configuration belongs to the user, deleted files do not come back`() {
        preparer.prepare()
        file("i2pd.conf").writeText("mine")
        assertTrue(file("tunnels.d/irc.conf").delete())
        assertTrue(file("torrents/web/app.js").delete())
        preparer.prepare()
        assertEquals("mine", file("i2pd.conf").readText())
        assertFalse(file("tunnels.d/irc.conf").exists())
        assertEquals("the web interface is put back", "js 1", file("torrents/web/app.js").readText())
    }

    @Test
    fun `an update replaces certificates and the web interface only`() {
        preparer.prepare()
        file("i2pd.conf").writeText("mine")
        file("torrents/downloads").mkdirs()
        file("torrents/downloads/film").writeText("data")
        assets.files -= "certificates/reseed/old.crt"
        assets.files += mapOf("certificates/reseed/new.crt" to "new", "torrents/web/index.html" to "web 2", "i2pd.conf" to "bundled 2")
        version = "1 3.0.0-5-gabcdef0" // only the name differs between releases

        preparer.prepare()
        assertFalse(file("certificates/reseed/old.crt").exists())
        assertEquals("new", file("certificates/reseed/new.crt").readText())
        assertEquals("web 2", file("torrents/web/index.html").readText())
        assertEquals("mine", file("i2pd.conf").readText())
        assertEquals("data", file("torrents/downloads/film").readText())
    }

    @Test
    fun `the directory of family keys is there on every start and its keys stay`() {
        preparer.prepare()
        assertTrue(file("family").isDirectory)
        file("family/x.key").writeText("key")
        version = "2 3.0.1"
        preparer.prepare()
        assertEquals("key", file("family/x.key").readText())

        assertTrue(file("family").deleteRecursively())
        preparer.prepare()
        assertTrue(file("family").isDirectory)
    }

    @Test
    fun `directories made before the first start do not keep the bundled files away`() {
        preparer.createUserDirs()
        assertTrue(file("family").isDirectory)
        file("family/x.key").writeText("key")
        preparer.prepare()
        for ((path, text) in assets.files) assertEquals(path, text, file(path).readText())
        assertEquals("key", file("family/x.key").readText())
    }

    @Test
    fun `reset puts back missing configuration but not next to a switched off file`() {
        preparer.prepare()
        assertTrue(file("i2pd.conf").delete())
        assertTrue(file("tunnels.d/irc.conf").renameTo(file("tunnels.d/irc.conf.disabled")))
        preparer.restoreConfiguration()
        assertEquals(assets.files["i2pd.conf"], file("i2pd.conf").readText())
        assertFalse(file("tunnels.d/irc.conf").exists())
    }
}
