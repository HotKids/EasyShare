package me.pipi.easyshare.utils

object ArchiveEntryNames {
    private val windowsDrivePrefix = Regex("^[A-Za-z]:/")

    fun validate(path: String, allowRootPrefix: Boolean = false) {
        require(path.isNotBlank()) { "Archive entry name is blank" }
        require('\u0000' !in path) { "Archive entry contains NUL" }
        val separators = path.replace('\\', '/')
        val normalized = if (allowRootPrefix) separators.removePrefix("/") else separators
        require(!normalized.startsWith('/') && !windowsDrivePrefix.containsMatchIn(normalized)) {
            "Archive entry uses an absolute path"
        }

        val segments = normalized.split('/')
        require(segments.none { it == ".." }) { "Archive entry escapes its destination" }
    }

    fun safeFileName(path: String, allowRootPrefix: Boolean = false): String {
        validate(path, allowRootPrefix)
        val normalized = path.replace('\\', '/')
        val segments = normalized.split('/')
        return segments.lastOrNull()
            ?.takeIf { it.isNotBlank() && it != "." && it != ".." }
            ?: throw IllegalArgumentException("Archive entry has no file name")
    }
}
