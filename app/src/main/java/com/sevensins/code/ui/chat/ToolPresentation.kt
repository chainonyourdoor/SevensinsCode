package com.sevensins.code.ui.chat

import com.sevensins.code.data.ToolCallState
import org.json.JSONObject

enum class ToolActivityKind { READ, SEARCH, EDIT, COMMAND, VERIFY, WEB, QUESTION, SUBAGENT, MEMORY, OTHER }

data class ToolPresentation(
    val title: String,
    val activeTitle: String,
    val detail: String? = null,
    val kind: ToolActivityKind = ToolActivityKind.OTHER,
    val filePath: String? = null
)

enum class ExploreVerb { READ, SEARCH, LIST, WEB, MEMORY, OTHER }

enum class VerifyCheckStatus { PASSED, FAILED, STALE }

data class VerificationSummary(
    val command: String,
    val status: VerifyCheckStatus
)

sealed interface ToolTimelineSlot {
    data class ExploreGroup(val key: String, val tools: List<ToolCallState>) : ToolTimelineSlot
    data class Single(val tool: ToolCallState) : ToolTimelineSlot
}

object AgentActivityFormatter {
    private val verifyCmdRegex = Regex(
        "(?:^|\\s)(?:cargo\\s+(?:test|check|build)|(?:\\./)?gradlew?\\s+\\S*(?:test|check|assemble|lint)|npm\\s+(?:test|run\\s+(?:test|build|lint))|pytest|go\\s+test|make\\s+test|tsc\\b)",
        RegexOption.IGNORE_CASE
    )
    private val editTools = setOf(
        "write_file", "edit_file", "multi_edit", "apply_patch", "patch_file", "create_file", "delete_file", "move_file"
    )
    private val standaloneTools = setOf(
        "task", "subagent", "compact", "doctor", "cost", "ask_user", "todo_write", "update_plan", "memory_write", "remember",
        "android_shell", "android_notify", "android_clipboard", "android_open_url"
    )

    fun present(tool: ToolCallState): ToolPresentation {
        val shown = describe(tool)
        if (tool.status != "cancelled") return shown
        return shown.copy(title = "Canceled: ${shown.title.substringAfter(' ')}")
    }

    private fun describe(tool: ToolCallState): ToolPresentation {
        val args = runCatching {
            val raw = tool.rawInput.trim()
            if (raw.startsWith("{")) JSONObject(raw) else null
        }.getOrNull()

        fun arg(vararg keys: String): String? {
            for (k in keys) {
                val v = args?.optString(k, "")?.trim()
                if (!v.isNullOrEmpty() && v != "null") return v
            }
            return null
        }

        fun leaf(path: String): String = path.trimEnd('/').substringAfterLast('/').ifBlank { path }

        val running = tool.status == "in_progress" || tool.status == "running"
        val failed = tool.status == "failed" || tool.status == "error"
        val name = tool.name.lowercase()

        return when {
            name == "read_file" || name == "view_file" -> {
                val path = arg("path", "file_path") ?: tool.title.removePrefix("Read ").trim().ifBlank { "file" }
                ToolPresentation(
                    title = if (failed) "Failed reading ${leaf(path)}" else "Read ${leaf(path)}",
                    activeTitle = "Reading ${leaf(path)}…",
                    detail = path,
                    kind = ToolActivityKind.READ,
                    filePath = path
                )
            }
            name == "list_dir" || name == "list_directory" -> {
                val path = arg("path", "dir") ?: "."
                ToolPresentation(
                    title = "Listed ${leaf(path)}",
                    activeTitle = "Listing ${leaf(path)}…",
                    detail = path,
                    kind = ToolActivityKind.READ
                )
            }
            name == "write_file" || name == "create_file" -> {
                val path = arg("path", "file_path") ?: "file"
                ToolPresentation(
                    title = when {
                        running -> "Creating ${leaf(path)}"
                        failed -> "Failed creating ${leaf(path)}"
                        else -> "Created ${leaf(path)}"
                    },
                    activeTitle = "Creating ${leaf(path)}…",
                    detail = path,
                    kind = ToolActivityKind.EDIT,
                    filePath = path
                )
            }
            name == "edit_file" || name == "multi_edit" || name == "patch_file" || name == "apply_patch" -> {
                val path = arg("path", "file_path")
                val label = path?.let(::leaf) ?: "files"
                ToolPresentation(
                    title = when {
                        running -> "Editing $label"
                        failed -> "Edit failed: $label"
                        else -> "Edited $label"
                    },
                    activeTitle = "Editing $label…",
                    detail = path,
                    kind = ToolActivityKind.EDIT,
                    filePath = path
                )
            }
            name == "grep" || name == "grep_search" || name == "search_content" -> {
                val pat = arg("pattern", "query") ?: "code"
                val hits = countNonEmptyLines(tool.rawOutput)
                ToolPresentation(
                    title = if (hits != null && !running && !failed) "Found $hits matches" else "Searched code",
                    activeTitle = "Searching for ${pat.take(36)}…",
                    detail = pat,
                    kind = ToolActivityKind.SEARCH
                )
            }
            name == "glob" || name == "search_files" || name == "find_files" -> {
                val pat = arg("pattern", "glob", "query") ?: "files"
                val hits = countNonEmptyLines(tool.rawOutput)
                ToolPresentation(
                    title = if (hits != null && !running && !failed) "Found $hits files" else "Searched files",
                    activeTitle = "Finding ${pat.take(36)}…",
                    detail = pat,
                    kind = ToolActivityKind.SEARCH
                )
            }
            name.contains("codegraph") || name == "repo_map" -> {
                val q = arg("query", "symbol", "name")
                ToolPresentation(
                    title = "Explored code graph",
                    activeTitle = "Analyzing code graph…",
                    detail = q,
                    kind = ToolActivityKind.SEARCH
                )
            }
            name == "shell" || name == "shell_exec" || name == "bash" || name == "run_command" || name == "exec" || name == "android_shell" -> {
                val cmd = arg("command", "cmd") ?: tool.title
                val isVerify = verifyCmdRegex.containsMatchIn(cmd)
                val shortCmd = cmd.lineSequence().firstOrNull()?.take(48)?.ifBlank { "command" } ?: "command"
                ToolPresentation(
                    title = when {
                        isVerify && running -> "Running tests"
                        isVerify && failed -> "Tests failed"
                        isVerify -> "Tests passed"
                        running -> "Run $shortCmd"
                        failed -> "Command failed"
                        else -> "Ran $shortCmd"
                    },
                    activeTitle = if (isVerify) "Running tests…" else "Running $shortCmd…",
                    detail = cmd.takeIf { it.isNotBlank() },
                    kind = if (isVerify) ToolActivityKind.VERIFY else ToolActivityKind.COMMAND
                )
            }
            name == "compact" -> ToolPresentation(
                title = tool.title.ifBlank { "Context compacted" },
                activeTitle = "Compacting context…",
                detail = if (tool.rawOutput.isNotBlank()) "Tap to read the summary" else null,
                kind = ToolActivityKind.MEMORY
            )
            name == "git_status" -> ToolPresentation("Checked git status", "Checking git status…", kind = ToolActivityKind.READ)
            name == "git_diff" -> ToolPresentation("Read git diff", "Reading git diff…", arg("path"), ToolActivityKind.READ)
            name == "git_log" || name == "git_show" -> ToolPresentation("Read git history", "Reading git history…", kind = ToolActivityKind.READ)
            name == "git_commit" -> ToolPresentation(
                if (failed) "Commit failed" else "Committed changes",
                "Committing changes…",
                arg("message"),
                ToolActivityKind.EDIT
            )
            name == "web_search" -> {
                val q = arg("query") ?: ""
                ToolPresentation("Searched web", "Searching web: ${q.take(36)}…", q, ToolActivityKind.WEB)
            }
            name == "web_fetch" || name == "http_request" -> {
                val url = arg("url") ?: ""
                ToolPresentation("Fetched page", "Fetching ${url.take(36)}…", url, ToolActivityKind.WEB)
            }
            name == "browser_inspect" -> {
                val url = arg("url") ?: ""
                val act = arg("action") ?: "open"
                val title = when (act) {
                    "screenshot" -> "Captured browser screenshot"
                    "eval" -> "Evaluated page JS"
                    else -> "Inspected browser page"
                }
                ToolPresentation(title, "Opening ${url.take(36)}…", url, ToolActivityKind.WEB)
            }
            name == "task" || name == "subagent" || name.contains("subagent") -> {
                val role = arg("name", "role", "title") ?: "subagent"
                ToolPresentation(
                    title = if (running) "Running $role" else "Delegated $role",
                    activeTitle = "Delegating $role…",
                    detail = arg("prompt", "task")?.take(80),
                    kind = ToolActivityKind.SUBAGENT
                )
            }
            name.contains("memory") || name == "remember" || name == "recall" -> {
                val write = name.contains("write") || name == "remember" || name.contains("save")
                ToolPresentation(
                    title = if (write) "Saved memory" else "Recalled memory",
                    activeTitle = if (write) "Saving memory…" else "Searching memory…",
                    kind = ToolActivityKind.MEMORY
                )
            }
            name == "ask_user" -> ToolPresentation("Asked a question", "Waiting for your answer…", kind = ToolActivityKind.QUESTION)
            else -> ToolPresentation(
                title = tool.title.ifBlank { tool.name },
                activeTitle = "Running ${tool.title.ifBlank { tool.name }}…",
                detail = if (tool.title != tool.name) tool.name else null,
                kind = ToolActivityKind.OTHER
            )
        }
    }

    fun isExploreTool(tool: ToolCallState): Boolean {
        val n = tool.name.lowercase()
        if (n in editTools || n in standaloneTools) return false
        val k = present(tool).kind
        return k == ToolActivityKind.READ || k == ToolActivityKind.SEARCH || k == ToolActivityKind.WEB || k == ToolActivityKind.MEMORY
    }

    fun isEditTool(tool: ToolCallState): Boolean =
        tool.name.lowercase() in editTools || present(tool).kind == ToolActivityKind.EDIT

    fun groupTools(tools: List<ToolCallState>): List<ToolTimelineSlot> {
        val slots = mutableListOf<ToolTimelineSlot>()
        val openExplore = mutableListOf<ToolCallState>()
        fun flush() {
            if (openExplore.size >= 2) {
                slots.add(ToolTimelineSlot.ExploreGroup("exp-${openExplore.first().toolCallId}", openExplore.toList()))
            } else if (openExplore.size == 1) {
                slots.add(ToolTimelineSlot.Single(openExplore.first()))
            }
            openExplore.clear()
        }
        for (t in tools) {
            if (isExploreTool(t)) {
                openExplore.add(t)
            } else {
                flush()
                slots.add(ToolTimelineSlot.Single(t))
            }
        }
        flush()
        return slots
    }

    fun exploreSummary(tools: List<ToolCallState>): String {
        val counts = linkedMapOf<ExploreVerb, Int>()
        for (t in tools) {
            val n = t.name.lowercase()
            val v = when {
                n == "list_dir" || n == "list_directory" -> ExploreVerb.LIST
                n == "grep" || n == "grep_search" || n == "glob" || n == "search_files" || n.contains("codegraph") -> ExploreVerb.SEARCH
                n == "web_search" || n == "web_fetch" || n == "http_request" -> ExploreVerb.WEB
                n.contains("memory") || n == "recall" -> ExploreVerb.MEMORY
                n == "read_file" || n == "view_file" || n.startsWith("git_") -> ExploreVerb.READ
                else -> ExploreVerb.OTHER
            }
            counts[v] = (counts[v] ?: 0) + 1
        }
        val parts = counts.entries.sortedBy { it.key.ordinal }.map { (v, c) ->
            when (v) {
                ExploreVerb.READ -> if (c == 1) "read 1 file" else "read $c files"
                ExploreVerb.SEARCH -> if (c == 1) "searched 1 time" else "searched $c times"
                ExploreVerb.LIST -> if (c == 1) "listed 1 folder" else "listed $c folders"
                ExploreVerb.WEB -> if (c == 1) "checked 1 web source" else "checked $c web sources"
                ExploreVerb.MEMORY -> if (c == 1) "checked memory" else "checked memory $c times"
                ExploreVerb.OTHER -> if (c == 1) "1 check" else "$c checks"
            }
        }
        return parts.joinToString(", ").replaceFirstChar { it.uppercase() }.ifBlank { "Explored workspace" }
    }

    fun collectVerificationEvidence(tools: List<ToolCallState>): List<VerificationSummary> {
        val map = linkedMapOf<String, VerificationSummary>()
        for (t in tools) {
            val p = present(t)
            val failed = t.status == "failed" || t.status == "error"
            val running = t.status == "in_progress" || t.status == "running"
            if (isEditTool(t) && !failed && !running) {
                map.replaceAll { _, cur ->
                    if (cur.status == VerifyCheckStatus.PASSED) cur.copy(status = VerifyCheckStatus.STALE) else cur
                }
            } else if (p.kind == ToolActivityKind.VERIFY && !running) {
                val cmd = p.detail?.lineSequence()?.firstOrNull()?.take(48) ?: p.title
                map[cmd] = VerificationSummary(
                    command = cmd,
                    status = if (failed) VerifyCheckStatus.FAILED else VerifyCheckStatus.PASSED
                )
            }
        }
        return map.values.toList()
    }

    private fun countNonEmptyLines(output: String): Int? {
        if (output.isBlank()) return null
        val n = output.lineSequence().count { line ->
            val t = line.trim()
            t.isNotEmpty() && !t.startsWith("[") && t != "(no matches)"
        }
        return n.takeIf { it > 0 }
    }
}
