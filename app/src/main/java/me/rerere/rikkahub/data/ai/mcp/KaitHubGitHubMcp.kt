package me.rerere.rikkahub.data.ai.mcp

import kotlin.uuid.Uuid

internal val kaitHubGitHubMcpId = Uuid.parse("1704ccad-59e1-4aba-a4de-c2548ab79470")
internal const val KAIT_HUB_GITHUB_MCP_URL = "https://api.githubcopilot.com/mcp/"

private val githubReadTools = setOf(
    "get_me", "get_file_contents", "search_repositories", "search_code",
    "list_branches", "list_commits", "get_commit", "issue_read", "list_pull_requests", "pull_request_read",
)
internal val githubWriteTools = setOf("create_branch", "push_files", "create_pull_request")
internal val githubWorkTools = githubReadTools + githubWriteTools

internal fun kaitHubGitHubMcp(ciphertext: String) = McpServerConfig.StreamableHTTPServer(
    id = kaitHubGitHubMcpId,
    commonOptions = McpCommonOptions(name = "GitHub", githubTokenCiphertext = ciphertext),
    url = KAIT_HUB_GITHUB_MCP_URL,
)

internal fun McpServerConfig.githubWorkHeaders(decrypt: (String) -> String): List<Pair<String, String>> {
    // A managed token is usable only with the official HTTPS MCP transport and endpoint.
    require(id == kaitHubGitHubMcpId && this is McpServerConfig.StreamableHTTPServer &&
        url == KAIT_HUB_GITHUB_MCP_URL)
    val token = decrypt(requireNotNull(commonOptions.githubTokenCiphertext))
    return listOf(
        "Authorization" to "Bearer $token",
        "X-MCP-Tools" to githubWorkTools.joinToString(","),
    )
}
