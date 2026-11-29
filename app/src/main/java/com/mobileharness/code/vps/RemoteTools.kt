package com.mobileharness.code.vps

import org.json.JSONObject

/**
 * The controlled bridge between AI agents and remote VPS servers.
 *
 * Agents never get a raw `ssh` binary; they get a small, validated set of [RemoteTool]s whose
 * commands this layer builds with shell-quoting and bounded payloads, and whose side-effects are
 * gated by an injected [authorize] callback (the Android layer wires this to the central
 * [com.mobileharness.code.permission.PermissionController]). The actual transport is supplied as a
 * [RemoteCommandRunner] fun-interface, so the entire layer is unit-testable with a fake runner and
 * no network.
 */

/** Outcome of one remote command, normalized identically to the SSH layer. */
sealed interface RemoteExecResult {
    data class Success(val stdout: String, val stderr: String, val exitStatus: Int) : RemoteExecResult
    data class Failure(val message: String) : RemoteExecResult
}

/** Runs one command on one server; the Android adapter delegates to `SshController.runCommand`. */
fun interface RemoteCommandRunner {
    fun exec(profileId: String, command: String): RemoteExecResult
}

/** A single remote tool in the agent-facing catalog. */
data class RemoteTool(
    val name: String,
    val description: String,
    val inputSchema: String,
    val mutating: Boolean,
    val destructive: Boolean = false,
)

/** The authorization request for one concrete remote action. */
data class RemoteAuthorizationRequest(
    val profileId: String,
    val toolName: String,
    val command: String,
    val mutating: Boolean,
    val destructive: Boolean,
)

/** Outcome of the [RemoteTools.authorize] gate. */
sealed interface RemoteAuthorization {
    object Allowed : RemoteAuthorization
    data class Denied(val reason: String) : RemoteAuthorization
}

/** Result of a tool execution, safe to render and audit. */
sealed interface RemoteToolResult {
    data class Success(val text: String) : RemoteToolResult
    data class Denied(val reason: String) : RemoteToolResult
    data class Failure(val message: String) : RemoteToolResult
}

/** The agent-facing tool catalog (names are stable; the set is deliberately small and validated). */
object RemoteToolCatalog {
    const val SSH_EXEC = "ssh_exec"
    const val SSH_READ = "ssh_read"
    const val SSH_WRITE = "ssh_write"
    const val SSH_SYSTEMD = "ssh_systemd"
    const val SSH_PACKAGE = "ssh_package"
    const val SSH_DOCKER = "ssh_docker"
    const val SSH_INVENTORY = "ssh_inventory"
    const val SSH_LOGS = "ssh_logs"
    const val SSH_BACKUP = "ssh_backup"
    const val SSH_RESTORE = "ssh_restore"

    private val TOOLS = listOf(
        RemoteTool(
            SSH_EXEC,
            "Run a shell command on the target server. Use for diagnostics and read-only checks; prefer the specialized tools for installs and file changes.",
            """{"type":"object","properties":{"command":{"type":"string","description":"The shell command to run"}},"required":["command"]}""",
            mutating = true,
        ),
        RemoteTool(
            SSH_READ,
            "Read a text file on the server (bounded). Read-only.",
            """{"type":"object","properties":{"path":{"type":"string","description":"Absolute file path"}},"required":["path"]}""",
            mutating = false,
        ),
        RemoteTool(
            SSH_WRITE,
            "Write text content to a file on the server, creating parent directories. Mutating.",
            """{"type":"object","properties":{"path":{"type":"string"},"content":{"type":"string"}},"required":["path","content"]}""",
            mutating = true,
        ),
        RemoteTool(
            SSH_SYSTEMD,
            "Manage a systemd service: status, start, stop, restart, enable, disable. status is read-only.",
            """{"type":"object","properties":{"unit":{"type":"string"},"action":{"type":"string","enum":["status","start","stop","restart","enable","disable"]}},"required":["unit","action"]}""",
            mutating = true,
        ),
        RemoteTool(
            SSH_PACKAGE,
            "Manage packages: install, remove, update. Uses the detected package manager (apt/dnf/apk).",
            """{"type":"object","properties":{"action":{"type":"string","enum":["install","remove","update"]},"package":{"type":"string"}},"required":["action"]}""",
            mutating = true,
        ),
        RemoteTool(
            SSH_DOCKER,
            "Inspect or manage Docker (ps, logs, compose). Only when Docker is present.",
            """{"type":"object","properties":{"command":{"type":"string","description":"docker subcommand, e.g. 'ps -a' or 'compose ps'"}},"required":["command"]}""",
            mutating = true,
        ),
        RemoteTool(
            SSH_INVENTORY,
            "Discover the server: OS, hardware, software, Docker, services, ports and security. Read-only.",
            """{"type":"object","properties":{}}""",
            mutating = false,
        ),
        RemoteTool(
            SSH_LOGS,
            "Read the tail of a log file or journald unit. Read-only.",
            """{"type":"object","properties":{"unit":{"type":"string","description":"systemd unit name"},"file":{"type":"string","description":"absolute log file path"},"lines":{"type":"integer"}},"required":[]}""",
            mutating = false,
        ),
        RemoteTool(
            SSH_BACKUP,
            "Create a timestamped tarball backup of a path into /root/mhc-backups. Mutating.",
            """{"type":"object","properties":{"path":{"type":"string","description":"absolute path to back up"}},"required":["path"]}""",
            mutating = true,
        ),
        RemoteTool(
            SSH_RESTORE,
            "Restore a tarball backup created by ssh_backup into a target directory. Destructive — always requires explicit approval.",
            """{"type":"object","properties":{"archive":{"type":"string","description":"absolute path to the .tar.gz"},"target":{"type":"string","description":"absolute target directory"}},"required":["archive","target"]}""",
            mutating = true,
            destructive = true,
        ),
        RemoteTool(
            RemoteSystemCommands.HOST_RESOURCES,
            "Report CPU count, load, memory, disk usage and the top processes. Read-only.",
            """{"type":"object","properties":{}}""",
            mutating = false,
        ),
        RemoteTool(
            RemoteSystemCommands.HOST_PORTS,
            "List listening sockets and the processes that own them (ss/netstat). Read-only.",
            """{"type":"object","properties":{}}""",
            mutating = false,
        ),
        RemoteTool(
            RemoteSystemCommands.SERVICES,
            "Detect the init system and list running/failed services (systemd or OpenRC). Read-only.",
            """{"type":"object","properties":{}}""",
            mutating = false,
        ),
        RemoteTool(
            RemoteSystemCommands.NETWORK,
            "Show interfaces, routes and firewall status (ufw/firewalld/iptables). Read-only.",
            """{"type":"object","properties":{}}""",
            mutating = false,
        ),
        RemoteTool(
            RemoteSystemCommands.DATABASES,
            "Detect installed and running database engines and find SQLite files. Read-only.",
            """{"type":"object","properties":{}}""",
            mutating = false,
        ),
        RemoteTool(
            RemoteSystemCommands.TOOLCHAIN,
            "Detect the development toolchain (git, node, python, java, gradle, rust, go, docker) and the package manager. Read-only.",
            """{"type":"object","properties":{}}""",
            mutating = false,
        ),
        RemoteTool(
            RemoteSystemCommands.TLS,
            "Read the TLS certificate subject, issuer and validity dates for a host and port. Read-only.",
            """{"type":"object","properties":{"host":{"type":"string"},"port":{"type":"integer"}},"required":["host"]}""",
            mutating = false,
        ),
        RemoteTool(
            RemoteSystemCommands.DNS,
            "Resolve a domain name on the server (A/AAAA via getent, dig or host). Read-only.",
            """{"type":"object","properties":{"name":{"type":"string"}},"required":["name"]}""",
            mutating = false,
        ),
        RemoteTool(
            RemoteSystemCommands.SERVICE_ACTION,
            "Start, stop, restart, reload, enable or disable a service unit. Mutating; stop/disable are destructive.",
            """{"type":"object","properties":{"unit":{"type":"string"},"action":{"type":"string","enum":["start","stop","restart","reload","enable","disable","status"]}},"required":["unit","action"]}""",
            mutating = true,
        ),
        RemoteTool(
            RemoteSystemCommands.DB_BACKUP,
            "Create a logical backup (pg_dump/mysqldump/mongodump/sqlite .backup) of one database into a directory. Mutating.",
            """{"type":"object","properties":{"engine":{"type":"string","enum":["postgres","mysql","mariadb","mongo","sqlite"]},"database":{"type":"string","description":"database name (or absolute file path for sqlite)"},"directory":{"type":"string","description":"absolute destination directory (default /root/mhc-backups)"}},"required":["engine","database"]}""",
            mutating = true,
        ),
        RemoteTool(
            RemoteSystemCommands.FIREWALL,
            "Read firewall status (action=status) or open/close a port. open/close are destructive and require explicit approval.",
            """{"type":"object","properties":{"action":{"type":"string","enum":["status","open","close"]},"port":{"type":"integer"},"protocol":{"type":"string","enum":["tcp","udp"]}},"required":["action"]}""",
            mutating = true,
        ),
    )

    fun catalog(): List<RemoteTool> = TOOLS

    fun find(name: String): RemoteTool? = TOOLS.firstOrNull { it.name == name }
}

/**
 * Pure command building + gated execution for remote tools. No Android or network dependencies:
 * [runner] is injected and [authorize] is a callback so the app can bind the real
 * [com.mobileharness.code.permission.PermissionController] while tests use in-memory doubles.
 */
object RemoteTools {

    /** Max length of a user-supplied command/payload before the tool refuses it. */
    const val MAX_PAYLOAD_CHARS = 8 * 1024

    fun execute(
        profileId: String,
        toolName: String,
        arguments: JSONObject,
        runner: RemoteCommandRunner,
        authorize: (RemoteAuthorizationRequest) -> RemoteAuthorization,
    ): RemoteToolResult {
        val tool = RemoteToolCatalog.find(toolName)
            ?: return RemoteToolResult.Failure("Unknown remote tool \"$toolName\".")
        val command = buildCommand(toolName, arguments)
            ?: return RemoteToolResult.Failure("Invalid arguments for \"$toolName\".")
        val destructive = tool.destructive ||
            RemoteSystemCommands.isDestructive(toolName, arguments) ||
            com.mobileharness.code.permission.DestructiveOpClassifier.isDestructive(toolName, command)
        return when (val auth = authorize(
            RemoteAuthorizationRequest(profileId, toolName, command, tool.mutating, destructive),
        )) {
            is RemoteAuthorization.Denied -> RemoteToolResult.Denied(auth.reason)
            RemoteAuthorization.Allowed -> when (val result = runner.exec(profileId, command)) {
                is RemoteExecResult.Success -> {
                    val body = buildString {
                        append(result.stdout)
                        if (result.stderr.isNotBlank()) append("\n[stderr]\n").append(result.stderr)
                    }.trim()
                    if (result.exitStatus == 0) RemoteToolResult.Success(body)
                    else RemoteToolResult.Failure("Command exited ${result.exitStatus}.\n${body.take(4_000)}")
                }
                is RemoteExecResult.Failure -> RemoteToolResult.Failure(result.message)
            }
        }
    }

    /** Builds a validated, shell-quoted command for a tool; null when arguments are invalid. */
    fun buildCommand(toolName: String, arguments: JSONObject): String? {
        return when (toolName) {
            RemoteToolCatalog.SSH_EXEC -> {
                val command = arguments.optString("command").trim()
                if (command.isBlank() || command.length > MAX_PAYLOAD_CHARS) return null
                command
            }
            RemoteToolCatalog.SSH_READ -> {
                val path = safePath(arguments.optString("path")) ?: return null
                "cat -- $path 2>/dev/null | head -c 64000"
            }
            RemoteToolCatalog.SSH_WRITE -> {
                val path = safePath(arguments.optString("path")) ?: return null
                val content = arguments.optString("content")
                if (content.length > MAX_PAYLOAD_CHARS) return null
                val encoded = java.util.Base64.getEncoder().encodeToString(content.toByteArray(Charsets.UTF_8))
                "mkdir -p -- `dirname $path` && printf '%s' \"$encoded\" | base64 -d > $path"
            }
            RemoteToolCatalog.SSH_SYSTEMD -> {
                val unit = arguments.optString("unit").trim()
                val action = arguments.optString("action").trim()
                if (unit.isBlank() || !unit.matches(Regex("[A-Za-z0-9_.@:\\\\-]+"))) return null
                if (action !in setOf("status", "start", "stop", "restart", "enable", "disable")) return null
                "systemctl $action -- $unit"
            }
            RemoteToolCatalog.SSH_PACKAGE -> {
                val action = arguments.optString("action").trim()
                val pkg = arguments.optString("package").trim()
                if (action !in setOf("install", "remove", "update")) return null
                when (action) {
                    "update" -> "apt-get update -y 2>&1 || dnf check-update 2>&1 || apk update 2>&1"
                    else -> {
                        if (pkg.isBlank() || !pkg.matches(Regex("[A-Za-z0-9_.+\\\\-]+"))) return null
                        if (action == "install") "apt-get install -y -- $pkg 2>&1 || dnf install -y $pkg 2>&1 || apk add $pkg 2>&1"
                        else "apt-get remove -y -- $pkg 2>&1 || dnf remove -y $pkg 2>&1 || apk del $pkg 2>&1"
                    }
                }
            }
            RemoteToolCatalog.SSH_DOCKER -> {
                val sub = arguments.optString("command").trim()
                if (sub.isBlank() || sub.length > MAX_PAYLOAD_CHARS) return null
                if (Regex("""^[\s]*[A-Za-z0-9_./:\\\\-]+""").containsMatchIn(sub) == false) return null
                "docker $sub 2>&1"
            }
            RemoteToolCatalog.SSH_INVENTORY -> VpsInventoryCommands.buildInventoryCommand()
            RemoteToolCatalog.SSH_LOGS -> {
                val lines = arguments.optInt("lines", 100).coerceIn(1, 500)
                val unit = arguments.optString("unit").trim()
                val file = arguments.optString("file").trim()
                when {
                    unit.isNotBlank() && unit.matches(Regex("[A-Za-z0-9_.@:\\\\-]+")) ->
                        "journalctl -u $unit -n $lines --no-pager 2>&1 | tail -n $lines"
                    file.isNotBlank() -> {
                        val path = safePath(file) ?: return null
                        "tail -n $lines -- $path 2>&1"
                    }
                    else -> return null
                }
            }
            RemoteToolCatalog.SSH_BACKUP -> {
                val path = safePath(arguments.optString("path")) ?: return null
                "mkdir -p /root/mhc-backups && tar -czf /root/mhc-backups/backup-`date +%Y%m%d-%H%M%S`.tar.gz -C `dirname $path` `basename $path` 2>&1"
            }
            RemoteToolCatalog.SSH_RESTORE -> {
                val archive = safePath(arguments.optString("archive")) ?: return null
                val target = safePath(arguments.optString("target")) ?: return null
                "mkdir -p -- $target && tar -xzf $archive -C $target 2>&1"
            }
            // Generic server-management tools (resources, ports, services, network, databases,
            // toolchain, TLS, DNS, service actions, DB backup, firewall).
            else -> RemoteSystemCommands.build(toolName, arguments)
        }
    }

    /** Rejects blank/relative paths and anything that is not a plain absolute POSIX path. */
    private fun safePath(raw: String): String? {
        val path = raw.trim()
        if (path.isEmpty() || !path.startsWith('/') || path.length > MAX_PAYLOAD_CHARS) return null
        if (path.any { it == '\u0000' || it == '\n' || it == '\r' || it == '`' || it == '$' }) return null
        return path
    }
}
