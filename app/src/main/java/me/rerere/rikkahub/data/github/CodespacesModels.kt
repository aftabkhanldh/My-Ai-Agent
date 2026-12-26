package me.rerere.rikkahub.data.github

data class CodespaceInfo(
    val id: Long,
    val name: String,
    val displayName: String,
    val state: String,
    val repositoryFullName: String,
    val branch: String,
    val machineName: String,
    val machineDisplayName: String,
    val webUrl: String,
    val createdAt: String,
    val lastUsedAt: String,
) {
    val isAvailable: Boolean get() = state.equals("Available", ignoreCase = true)
    val isStopped: Boolean get() = state.equals("Shutdown", ignoreCase = true) || state.equals("Stopped", ignoreCase = true)
    val isTransitioning: Boolean
        get() = state.equals("Starting", ignoreCase = true) ||
            state.equals("Stopping", ignoreCase = true) ||
            state.equals("Provisioning", ignoreCase = true) ||
            state.equals("Rebuilding", ignoreCase = true) ||
            state.equals("Queued", ignoreCase = true)

    /**
     * Private Codespaces forwarded port URL for ttyd (configured with visibility=private in devcontainer.json).
     * Opens in Chrome Custom Tab so GitHub's login session cookie protects the port.
     */
    fun privateWebTerminalUrl(port: Int = DEFAULT_TTYD_PORT): String? {
        if (name.isBlank() || !isAvailable) return null
        return "https://${name.trim()}-${port}.app.github.dev"
    }

    companion object {
        const val DEFAULT_TTYD_PORT = 7681
    }
}

data class CodespaceMachine(
    val name: String,
    val displayName: String,
    val cpus: Int,
    val memoryBytes: Long,
    val storageBytes: Long,
) {
    val summary: String
        get() {
            val ramGb = (memoryBytes / (1024L * 1024L * 1024L)).coerceAtLeast(1)
            val diskGb = (storageBytes / (1024L * 1024L * 1024L)).coerceAtLeast(1)
            return "$cpus-core · ${ramGb}GB RAM · ${diskGb}GB disk"
        }
}
