package me.rerere.rikkahub.data.files

import java.io.File

/** Resolve database paths without allowing traversal or symlinks outside this store. */
internal class ManagedFileRoot(private val root: File) {
    fun relative(path: String): File {
        require(path.isNotBlank() && !File(path).isAbsolute) { "Invalid managed file path" }
        val base = root.canonicalFile
        val file = File(base, path).canonicalFile
        require(file.path.startsWith(base.path + File.separator)) { "Managed file escapes store" }
        return file
    }

    fun folder(name: String): File {
        require(name.isNotBlank() && name != "." && name != ".." && '/' !in name && '\\' !in name) {
            "Invalid managed file folder"
        }
        return relative(name)
    }
}
