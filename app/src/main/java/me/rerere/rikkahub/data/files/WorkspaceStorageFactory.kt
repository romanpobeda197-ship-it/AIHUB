package me.rerere.rikkahub.data.files

import android.content.Context
import java.io.File
import me.rerere.workspace.ProotShellRunner
import me.rerere.workspace.WorkspaceBindMount
import me.rerere.workspace.WorkspaceManager

/** All workspace paths and PRoot mounts must share the same owner root. */
internal object WorkspaceStorageFactory {
    fun create(context: Context, filesRoot: File = context.filesDir): WorkspaceManager {
        val root = ManagedFileRoot(filesRoot)
        return WorkspaceManager(
            baseDir = root.folder("workspaces"),
            shellRunner = ProotShellRunner(
                nativeLibraryDir = File(context.applicationInfo.nativeLibraryDir),
            ),
            bindMounts = listOf(
                WorkspaceBindMount(
                    source = root.folder(FileFolders.SKILLS).apply { mkdirs() },
                    target = "/skills",
                    writable = true,
                ),
                WorkspaceBindMount(
                    source = root.folder(FileFolders.BUILTIN_SKILLS).apply { mkdirs() },
                    target = "/builtin_skills",
                ),
                WorkspaceBindMount(
                    source = root.folder(FileFolders.TOOL_OUTPUTS).apply { mkdirs() },
                    target = "/tool_outputs",
                ),
                WorkspaceBindMount(
                    source = root.folder(FileFolders.UPLOAD).apply { mkdirs() },
                    target = "/upload",
                ),
            ),
        )
    }
}
