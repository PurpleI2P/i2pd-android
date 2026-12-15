package org.purplei2p.i2pd.config

import java.io.File

/**
 * Key files that tunnels and proxies refer to with "keys = ...": they may have any name and place in
 * the data directory, so only the configuration tells them from other files.
 */
object KeyFiles {
    private const val DISABLED = ".disabled"
    private val PROXIES = setOf("httpproxy", "socksproxy")

    /**
     * Paths of the key files, relative to the data directory, by the configuration in [root]; tunnels
     * switched off count too. Absolute paths are looked up in [dataDir], the ones outside are left out.
     */
    fun of(root: File, dataDir: File = root): Set<String> {
        val keys = mutableListOf<String>()
        val tunnelFiles = listOf("tunnels.conf", "tunnels.conf$DISABLED").map { File(root, it) } +
            File(root, "tunnels.d").listFiles().orEmpty().filter { it.name.removeSuffix(DISABLED).endsWith(".conf") }
        for (file in tunnelFiles.filter { it.isFile }) {
            val tunnels = TunnelFile.parse(file.name, file.readText())
            tunnels.tunnels.mapNotNullTo(keys) { it.keys }
            tunnels.commentedTunnels.mapNotNullTo(keys) { it.values["keys"] }
        }
        File(root, "i2pd.conf").takeIf { it.isFile }?.let { file ->
            for (entry in IniDocument.parse(file.readText()).entries) {
                val name = if (entry.section.isEmpty()) entry.key else "${entry.section}.${entry.key}"
                if (PROXIES.any { name == "$it.keys" }) keys += entry.value
            }
        }
        return keys.map { it.trim() }.filter(TunnelFile::isSharedKeys).mapNotNullTo(mutableSetOf()) { relative(it, dataDir) }
    }

    private fun relative(path: String, dataDir: File): String? {
        val file = File(path)
        if (!file.isAbsolute) return DataLayout.safePath(path)
        val base = dataDir.canonicalFile
        return file.canonicalFile.takeIf { it.path.startsWith(base.path + File.separator) }?.relativeTo(base)?.invariantSeparatorsPath
    }
}
