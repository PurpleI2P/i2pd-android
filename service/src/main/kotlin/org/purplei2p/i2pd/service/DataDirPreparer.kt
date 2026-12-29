package org.purplei2p.i2pd.service

import android.content.Context
import android.content.res.AssetManager
import android.os.Build
import android.util.Log
import androidx.core.content.pm.PackageInfoCompat
import org.purplei2p.i2pd.daemon.api.StartParams
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Locale

/** Files bundled with the app; a separate interface for tests. */
internal interface AssetSource {
    /** Names in the directory [path], empty for a file. */
    fun list(path: String): List<String>

    fun open(path: String): InputStream
}

/**
 * Prepares the private data directory (filesDir/i2pd) and builds i2pd start parameters.
 *
 * Bundled assets: on the first start of an installation all of them are copied; an app update
 * only replaces the certificates and the web interface of torrents tunnels (torrents/web, from
 * i2pd contrib). An update is a new version code or name: builds between releases keep the code
 * and differ by the name ("git describe"), and may bring another i2pd with another web interface.
 * Configuration and the address book belong to the user from then on, files deleted
 * or switched off by the user do not come back; downloads in torrents/ are not touched.
 */
class DataDirPreparer internal constructor(
    internal val filesDir: File,
    private val assets: AssetSource,
    private val appVersion: () -> String,
) {
    constructor(context: Context) : this(context.filesDir, AppAssets(context.assets), { appVersion(context) })

    val dataDir: File get() = File(filesDir, DATA_DIR_NAME)

    fun prepare(): StartParams {
        val root = dataDir
        if (!root.isDirectory && !root.mkdirs()) throw IOException("Cannot create $root")

        val stamp = File(root, ASSETS_STAMP)
        val version = appVersion()
        when (stamp.takeIf { it.exists() }?.readText()?.trim()) {
            version -> Unit
            null -> {
                Log.i(TAG, "Copying bundled assets to $root")
                for (asset in ASSETS) copyAsset(asset, root)
                stamp.writeText(version)
            }
            else -> {
                Log.i(TAG, "App updated, replacing certificates and torrents web interface in $root")
                replaceCertificates()
                replaceAsset(TORRENTS_WEB)
                stamp.writeText(version)
            }
        }

        // Missing files of the torrents web interface are put back on every start: installations made
        // before it was bundled get it without a version change, and it is not user data
        copyAsset(TORRENTS_WEB, root)

        createUserDirs()

        return StartParams(
            dataDir = root.absolutePath,
            args = listOf(
                "--datadir=${root.absolutePath}",
                "--conf=${File(root, "i2pd.conf").absolutePath}",
                "--tunconf=${File(root, "tunnels.conf").absolutePath}",
                "--tunnelsdir=${File(root, "tunnels.d").absolutePath}",
                "--certsdir=${File(root, CERTIFICATES).absolutePath}",
            ),
            language = Locale.getDefault().getDisplayLanguage(Locale.ENGLISH).lowercase(Locale.ROOT),
        )
    }

    /**
     * Creates the directories the user puts files into: i2pd reads family/NAME.key but does not create
     * the directory, and the file browser uploads only into existing ones. Also called when the app is
     * opened, before the first start of the router; the bundled files are still copied by [prepare] then.
     */
    fun createUserDirs() {
        File(dataDir, FAMILY).mkdirs()
    }

    /**
     * Copies an asset file or directory; existing files are left untouched, and so are files
     * the user switched off (tunnel files renamed to *.disabled).
     */
    private fun copyAsset(path: String, root: File) {
        val children = assets.list(path)
        val target = File(root, path)
        if (children.isEmpty()) {
            if (target.exists() || File(target.path + DISABLED_SUFFIX).exists()) return
            target.parentFile?.mkdirs()
            val tmp = File(target.path + ".tmp")
            assets.open(path).use { input -> tmp.outputStream().use { input.copyTo(it) } }
            if (!tmp.renameTo(target)) throw IOException("Cannot create $target")
        } else {
            target.mkdirs()
            for (child in children) copyAsset("$path/$child", root)
        }
    }

    /** Copies the bundled configuration files that are missing (after "reset to bundled"). */
    fun restoreConfiguration() {
        for (asset in CONFIG_ASSETS) copyAsset(asset, dataDir)
    }

    /** Deletes the certificates and copies the bundled ones. */
    fun replaceCertificates() = replaceAsset(CERTIFICATES)

    private fun replaceAsset(path: String) {
        File(dataDir, path).deleteRecursively()
        copyAsset(path, dataDir)
    }

    private companion object {
        const val TAG = "i2pd-datadir"
        const val DATA_DIR_NAME = "i2pd"
        const val ASSETS_STAMP = ".assets-version"
        const val CERTIFICATES = "certificates"
        /** Private keys of router families (CreateFamilySignature). */
        const val FAMILY = "family"
        const val DISABLED_SUFFIX = ".disabled"
        val CONFIG_ASSETS = listOf("i2pd.conf", "tunnels.conf", "tunnels.d")
        /** Web interface the torrents RPC server serves when "web" is on (TorrentsRPCSession::HandleWeb). */
        const val TORRENTS_WEB = "torrents/web"
        val ASSETS = CONFIG_ASSETS + listOf("addressbook", CERTIFICATES, TORRENTS_WEB)

        /** Version code and name, e.g. "3000003 3.0.0-27-g1c555ea". */
        @Suppress("DEPRECATION")
        fun appVersion(context: Context): String {
            val info = if (Build.VERSION.SDK_INT >= 33) {
                context.packageManager.getPackageInfo(context.packageName, android.content.pm.PackageManager.PackageInfoFlags.of(0))
            } else {
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            return "${PackageInfoCompat.getLongVersionCode(info)} ${info.versionName.orEmpty()}"
        }
    }
}

private class AppAssets(private val assets: AssetManager) : AssetSource {
    override fun list(path: String): List<String> = assets.list(path).orEmpty().toList()

    override fun open(path: String): InputStream = assets.open(path)
}
