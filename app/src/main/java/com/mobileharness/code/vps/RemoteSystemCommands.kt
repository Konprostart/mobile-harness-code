package com.mobileharness.code.vps

/**
 * Generic VPS management command builders.
 *
 * Every builder is **discovery-first**: it detects what the server actually has (`systemd` vs other
 * init, `apt` vs `dnf` vs `apk`, Docker, PostgreSQL/SQLite/…) and degrades gracefully instead of
 * assuming a specific distribution. All output is marked with `MHC_*`/section headers so the agent can
 * reason about what was actually found, and every command is validated by [RemoteSystemCommands.build]
 * against strict argument rules so nothing user-supplied can be injected into the shell.
 *
 * Multi-line scripts are wrapped in a *quoted* heredoc (`sh <<'MHC_EOF'`), never in `sh -c '...'`:
 * the script bodies contain single quotes and `$`, which a `sh -c '...'` wrapper would break — the
 * exact class of bug that produced "Unterminated quoted string" in the inventory tool.
 */
object RemoteSystemCommands {

    const val HOST_RESOURCES = "ssh_resources"
    const val HOST_PORTS = "ssh_ports"
    const val SERVICES = "ssh_services"
    const val NETWORK = "ssh_network"
    const val DATABASES = "ssh_db"
    const val TOOLCHAIN = "ssh_toolchain"
    const val TLS = "ssh_tls"
    const val DNS = "ssh_dns"

    const val SERVICE_ACTION = "ssh_service_action"
    const val DB_BACKUP = "ssh_db_backup"
    const val FIREWALL = "ssh_firewall"

    /** Builds the command for [toolName], or `null` when the arguments are invalid. */
    fun build(toolName: String, arguments: org.json.JSONObject): String? {
        return when (toolName) {
        HOST_RESOURCES -> heredoc(RESOURCES_SCRIPT)
        HOST_PORTS -> heredoc(PORTS_SCRIPT)
        SERVICES -> heredoc(SERVICES_SCRIPT)
        NETWORK -> heredoc(NETWORK_SCRIPT)
        DATABASES -> heredoc(DATABASE_SCRIPT)
        TOOLCHAIN -> heredoc(TOOLCHAIN_SCRIPT)
        TLS -> {
            val host = unitToken(arguments.optString("host")) ?: return null
            val port = arguments.optInt("port", 443).coerceIn(1, 65535)
            "echo | openssl s_client -connect $host:$port -servername $host 2>/dev/null | " +
                "openssl x509 -noout -subject -issuer -dates 2>/dev/null || " +
                "echo \"MHC_TLS:unavailable (openssl missing or host unreachable)\""
        }
        DNS -> {
            val name = hostname(arguments.optString("name")) ?: return null
            "if command -v getent >/dev/null 2>&1; then getent hosts $name; " +
                "elif command -v dig >/dev/null 2>&1; then dig +short $name; " +
                "elif command -v host >/dev/null 2>&1; then host $name; " +
                "else echo \"MHC_DNS:unavailable\"; fi"
        }
        SERVICE_ACTION -> {
            val unit = unitName(arguments.optString("unit")) ?: return null
            val action = arguments.optString("action").trim()
            if (action !in setOf("start", "stop", "restart", "reload", "enable", "disable", "status")) return null
            servicesCommand(unit, action)
        }
        DB_BACKUP -> {
            val engine = arguments.optString("engine").trim().lowercase()
            if (engine !in setOf("postgres", "postgresql", "mysql", "mariadb", "mongo", "mongodb", "sqlite", "sqlite3")) {
                return null
            }
            val database = identifier(arguments.optString("database")) ?: return null
            val dest = arguments.optString("directory").trim().ifBlank { "/root/mhc-backups" }
            val safeDir = RemotePaths.normalizeRoot(dest) ?: return null
            databaseBackupCommand(engine, database, safeDir)
        }
        FIREWALL -> {
            val action = arguments.optString("action").trim()
            when (action) {
                "status" -> heredoc(FIREWALL_STATUS_SCRIPT)
                "open", "close" -> {
                    val port = arguments.optInt("port", -1)
                    if (port !in 1..65535) return null
                    val proto = arguments.optString("protocol", "tcp").trim().lowercase()
                    if (proto !in setOf("tcp", "udp")) return null
                    firewallChangeCommand(action, port, proto)
                }
                else -> null
            }
        }
        else -> null
        }
    }

    /** `true` when [toolName] is a read-only management/discovery tool. */
    fun isReadOnly(toolName: String): Boolean = toolName in setOf(
        HOST_RESOURCES,
        HOST_PORTS,
        SERVICES,
        NETWORK,
        DATABASES,
        TOOLCHAIN,
        TLS,
        DNS,
    )

    /** `true` when the tool can change the server and must be approved. */
    fun isDestructive(toolName: String, arguments: org.json.JSONObject): Boolean = when (toolName) {
        FIREWALL -> arguments.optString("action") in setOf("open", "close")
        SERVICE_ACTION -> arguments.optString("action") in setOf("stop", "disable")
        else -> false
    }

    // ---- command construction ---------------------------------------------------------------

    private fun heredoc(script: String): String = "sh <<'MHC_EOF'\n" + script.trim() + "\nMHC_EOF"

    private fun servicesCommand(unit: String, action: String): String = buildString {
        append("if command -v systemctl >/dev/null 2>&1; then systemctl ").append(action).append(" -- ").append(unit)
        append(" 2>&1; elif command -v rc-service >/dev/null 2>&1; then rc-service ")
        append(if (action == "status") "status" else action).append(" ").append(unit).append(" 2>&1; ")
        append("else echo \"MHC_SERVICE:no-supported-service-manager\"; fi")
    }

    private fun databaseBackupCommand(engine: String, database: String, directory: String): String? {
        val stamp = "\$(date +%Y%m%d-%H%M%S)"
        return when (engine) {
            "postgres", "postgresql" ->
                "mkdir -p $directory && pg_dump -Fc -d ${ShellQuote.single(database)} " +
                    "> $directory/postgres-$database-$stamp.dump && echo MHC_BACKUP:ok"
            "mysql", "mariadb" ->
                "mkdir -p $directory && mysqldump --single-transaction --databases " +
                    "${ShellQuote.single(database)} | gzip > $directory/mysql-$database-$stamp.sql.gz && echo MHC_BACKUP:ok"
            "mongo", "mongodb" ->
                "mkdir -p $directory && mongodump --db ${ShellQuote.single(database)} " +
                    "--out $directory/mongo-$database-$stamp && echo MHC_BACKUP:ok"
            "sqlite", "sqlite3" -> {
                val path = RemotePaths.normalizeAbsolute(database) ?: return "echo MHC_BACKUP:invalid-sqlite-path"
                "mkdir -p $directory && sqlite3 " + ShellQuote.single(path) + " \".backup " +
                    ShellQuote.single("$directory/sqlite-$stamp.db") + "\" && echo MHC_BACKUP:ok"
            }
            else -> null
        }
    }

    private fun firewallChangeCommand(action: String, port: Int, proto: String): String = buildString {
        append("if command -v ufw >/dev/null 2>&1; then ")
        if (action == "open") append("ufw allow $port/$proto 2>&1 && echo MHC_FIREWALL:opened")
        else append("ufw delete allow $port/$proto 2>&1 && echo MHC_FIREWALL:closed")
        append("; elif command -v firewall-cmd >/dev/null 2>&1; then ")
        if (action == "open") {
            append("firewall-cmd --add-port=$port/$proto --permanent 2>&1 && firewall-cmd --reload 2>&1 && echo MHC_FIREWALL:opened")
        } else {
            append("firewall-cmd --remove-port=$port/$proto --permanent 2>&1 && firewall-cmd --reload 2>&1 && echo MHC_FIREWALL:closed")
        }
        append("; else echo \"MHC_FIREWALL:no-supported-firewall (refusing to guess iptables rules)\"; fi")
    }

    // ---- argument validation ----------------------------------------------------------------

    /** `[A-Za-z0-9._-]` limited token (hostnames, ports already numeric). */
    private fun unitToken(raw: String): String? {
        val value = raw.trim()
        if (value.isEmpty() || value.length > 253) return null
        if (!value.matches(Regex("[A-Za-z0-9.-]+"))) return null
        return value
    }

    private fun hostname(raw: String): String? = unitToken(raw)

    /** Service unit names: letters, digits and `. @ : _ -`. */
    private fun unitName(raw: String): String? {
        val value = raw.trim()
        if (value.isEmpty() || value.length > 128) return null
        if (!value.matches(Regex("[A-Za-z0-9][A-Za-z0-9_.@:-]*"))) return null
        return value
    }

    private fun identifier(raw: String): String? {
        val value = raw.trim()
        if (value.isEmpty() || value.length > 128) return null
        if (!value.matches(Regex("[A-Za-z0-9_.-]+"))) return null
        return value
    }

    // ---- scripts ----------------------------------------------------------------------------

    private val RESOURCES_SCRIPT = """
        echo MHC_SECTION:resources
        echo "cpus=${'$'}(nproc 2>/dev/null || echo ?)"
        echo "load=${'$'}(cat /proc/loadavg 2>/dev/null || echo ?)"
        echo "uptime=${'$'}(uptime 2>/dev/null || echo ?)"
        echo MHC_SECTION:memory
        (free -m 2>/dev/null || cat /proc/meminfo 2>/dev/null | head -n 5) || true
        echo MHC_SECTION:disk
        (df -h 2>/dev/null | head -n 20) || true
        echo MHC_SECTION:top-memory-processes
        (ps -eo pid,pcpu,pmem,rss,comm --sort=-rss 2>/dev/null | head -n 6 ||
         ps aux 2>/dev/null | head -n 6) || true
        echo MHC_SECTION:top-cpu-processes
        (ps -eo pid,pcpu,pmem,comm --sort=-pcpu 2>/dev/null | head -n 6) || true
        echo MHC_END
    """.trimIndent()

    private val PORTS_SCRIPT = """
        echo MHC_SECTION:listening-sockets
        if command -v ss >/dev/null 2>&1; then ss -tulpn 2>/dev/null
        elif command -v netstat >/dev/null 2>&1; then netstat -tulpn 2>/dev/null
        else echo "no ss/netstat available"; fi
        echo MHC_END
    """.trimIndent()

    private val SERVICES_SCRIPT = """
        echo MHC_SECTION:init
        if [ -d /run/systemd/system ]; then echo "systemd"
        elif command -v rc-service >/dev/null 2>&1; then echo "openrc"
        elif command -v supervisorctl >/dev/null 2>&1; then echo "supervisor"
        else echo "unknown"; fi
        echo MHC_SECTION:failed-units
        if command -v systemctl >/dev/null 2>&1; then
          systemctl list-units --state=failed --no-pager 2>/dev/null | head -n 20
        fi
        echo MHC_SECTION:running-services
        if command -v systemctl >/dev/null 2>&1; then
          systemctl list-units --type=service --state=running --no-pager 2>/dev/null | head -n 40
        elif command -v rc-service >/dev/null 2>&1; then
          rc-status --servicelist 2>/dev/null | head -n 40
        fi
        echo MHC_END
    """.trimIndent()

    private val NETWORK_SCRIPT = """
        echo MHC_SECTION:interfaces
        (ip -brief addr 2>/dev/null || ifconfig -a 2>/dev/null | head -n 40) || true
        echo MHC_SECTION:routes
        (ip route 2>/dev/null || route -n 2>/dev/null) || true
        echo MHC_SECTION:firewall
        if command -v ufw >/dev/null 2>&1; then ufw status verbose 2>&1 | head -n 30
        elif command -v firewall-cmd >/dev/null 2>&1; then firewall-cmd --state 2>&1
        elif command -v iptables >/dev/null 2>&1; then iptables -S 2>/dev/null | head -n 30
        else echo "no supported firewall tooling detected"; fi
        echo MHC_END
    """.trimIndent()

    private val DATABASE_SCRIPT = """
        echo MHC_SECTION:engines
        for e in postgres psql mysql mariadb mongod mongosh sqlite3 redis-server; do
          if command -v "${'$'}e" >/dev/null 2>&1; then echo "MHC_DB:${'$'}e:present"; else echo "MHC_DB:${'$'}e:absent"; fi
        done
        echo MHC_SECTION:running
        if command -v systemctl >/dev/null 2>&1; then
          for u in postgresql mysql mariadb mongod redis-server; do
            state=${'$'}(systemctl is-active "${'$'}u" 2>/dev/null)
            [ -n "${'$'}state" ] && echo "MHC_DBUNIT:${'$'}u:${'$'}state"
          done
        fi
        echo MHC_SECTION:sqlite-files
        find / -maxdepth 4 -name '*.sqlite' -o -maxdepth 4 -name '*.db' 2>/dev/null | head -n 20
        echo MHC_END
    """.trimIndent()

    private val TOOLCHAIN_SCRIPT = """
        echo MHC_SECTION:toolchains
        for t in git curl wget node npm pnpm yarn python3 pip3 java javac gradle rustc cargo go docker docker-compose podman; do
          if command -v "${'$'}t" >/dev/null 2>&1; then
            v=${'$'}("${'$'}t" --version 2>&1 | head -n 1)
            echo "MHC_TOOL:${'$'}t:${'$'}v"
          else
            echo "MHC_TOOL:${'$'}t:absent"
          fi
        done
        echo MHC_SECTION:docker
        if command -v docker >/dev/null 2>&1; then
          if docker info >/dev/null 2>&1; then echo "MHC_DOCKER:usable"; else echo "MHC_DOCKER:present-but-not-usable"; fi
        else echo "MHC_DOCKER:absent"; fi
        echo MHC_SECTION:packaging
        if command -v apt-get >/dev/null 2>&1; then echo "MHC_PKG:apt"
        elif command -v dnf >/dev/null 2>&1; then echo "MHC_PKG:dnf"
        elif command -v yum >/dev/null 2>&1; then echo "MHC_PKG:yum"
        elif command -v apk >/dev/null 2>&1; then echo "MHC_PKG:apk"
        elif command -v pacman >/dev/null 2>&1; then echo "MHC_PKG:pacman"
        else echo "MHC_PKG:unknown"; fi
        echo MHC_END
    """.trimIndent()

    private val FIREWALL_STATUS_SCRIPT = """
        echo MHC_SECTION:firewall
        if command -v ufw >/dev/null 2>&1; then ufw status verbose 2>&1 | head -n 40
        elif command -v firewall-cmd >/dev/null 2>&1; then firewall-cmd --list-all 2>&1 | head -n 40
        elif command -v iptables >/dev/null 2>&1; then iptables -S 2>/dev/null | head -n 60
        else echo "no supported firewall tooling detected"; fi
        echo MHC_END
    """.trimIndent()
}
