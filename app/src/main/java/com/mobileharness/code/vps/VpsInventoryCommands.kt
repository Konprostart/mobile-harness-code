package com.mobileharness.code.vps

/**
 * Builds the remote discovery command and parses its output into [VpsInventory].
 *
 * The command emits machine-readable `MHC_KEY=VALUE` lines (plus `MHC_SERVICE=`/`MHC_PORT=`/
 * `MHC_SEC=` repeatable lines). Using a delimiter the app fully controls — instead of parsing raw
 * `df -h` / `/proc` output — keeps discovery robust across distributions and unit-testable without
 * a live server. Every probe is guarded so a missing binary (e.g. no Docker) degrades to an empty
 * value instead of failing the whole inventory.
 *
 * ## Transport (why a quoted heredoc, not `sh -c '...'`)
 *
 * The script is a raw POSIX `sh` program fed to `sh` through a quoted heredoc:
 *
 * ```
 * sh <<'MHC_EOF'
 * printf "MHC_HOSTNAME=%s\n" "$(hostname)"
 * ...
 * MHC_EOF
 * ```
 *
 * The previous `sh -c '...'` wrapper broke because the script body contains single quotes of its
 * own (`awk '...'`, `sed 's/^ //'`, `tr -d '"'`, `printf 'unknown'`). Those embedded quotes
 * terminated the outer single-quoted string mid-command, producing
 * `Syntax error: Unterminated quoted string` / `syntax error near unexpected token 'fi'`.
 *
 * A *quoted* heredoc (`<<'MHC_EOF'`) is the safe fix: the quoted delimiter disables all shell
 * expansion inside the body, so every `$`, backtick and quote in the script is passed verbatim to
 * `sh`, and `sh` pins execution to a POSIX shell regardless of the user's login shell. It also
 * stays within [com.mobileharness.code.network.ssh.SshCommand.MAX_COMMAND_CHARS] (unlike a
 * base64 round-trip, which inflates the payload past that limit).
 */
object VpsInventoryCommands {

    /** The discovery script as a raw POSIX `sh` program (no outer wrapper). */
    val INVENTORY_SCRIPT: String = """
        printf "MHC_HOSTNAME=%s\n" "$(hostname)"
        if [ -r /etc/os-release ]; then
          printf "MHC_OS_NAME=%s\n" "$(grep -m1 "^NAME=" /etc/os-release | cut -d= -f2- | tr -d '"')"
          printf "MHC_OS_VERSION=%s\n" "$(grep -m1 "^VERSION=" /etc/os-release | cut -d= -f2- | tr -d '"')"
        fi
        printf "MHC_KERNEL=%s\n" "$(uname -r)"
        printf "MHC_ARCH=%s\n" "$(uname -m)"
        printf "MHC_CPU_MODEL=%s\n" "$(grep -m1 "model name" /proc/cpuinfo | cut -d: -f2- | sed 's/^ //')"
        printf "MHC_CPU_CORES=%s\n" "$(nproc)"
        printf "MHC_TOTAL_RAM_MB=%s\n" "$(awk '/MemTotal/{print int(${'$'}2/1024)}' /proc/meminfo)"
        printf "MHC_FREE_RAM_MB=%s\n" "$(awk '/MemAvailable/{print int(${'$'}2/1024)}' /proc/meminfo)"
        printf "MHC_TOTAL_DISK_MB=%s\n" "$(df -k / | awk 'NR==2{print int(${'$'}2/1024)}')"
        printf "MHC_FREE_DISK_MB=%s\n" "$(df -k / | awk 'NR==2{print int(${'$'}4/1024)}')"
        printf "MHC_LOAD_AVG=%s\n" "$(cat /proc/loadavg | cut -d" " -f1-3)"
        if command -v apt-get >/dev/null 2>&1; then printf "MHC_PKG_MANAGER=apt\n"
        elif command -v dnf >/dev/null 2>&1; then printf "MHC_PKG_MANAGER=dnf\n"
        elif command -v yum >/dev/null 2>&1; then printf "MHC_PKG_MANAGER=yum\n"
        elif command -v apk >/dev/null 2>&1; then printf "MHC_PKG_MANAGER=apk\n"
        else printf "MHC_PKG_MANAGER=unknown\n"; fi
        if command -v dpkg-query >/dev/null 2>&1; then
          printf "MHC_PACKAGE_COUNT=%s\n" "$(dpkg-query -f . -W 2>/dev/null | wc -l)"
        elif command -v rpm >/dev/null 2>&1; then
          printf "MHC_PACKAGE_COUNT=%s\n" "$(rpm -qa 2>/dev/null | wc -l)"
        else printf "MHC_PACKAGE_COUNT=0\n"; fi
        if command -v docker >/dev/null 2>&1; then
          printf "MHC_DOCKER_INSTALLED=1\n"
          printf "MHC_DOCKER_VERSION=%s\n" "$(docker version --format '{{.Server.Version}}' 2>/dev/null)"
          if command -v docker-compose >/dev/null 2>&1; then printf "MHC_DOCKER_COMPOSE=%s\n" "$(docker-compose version --short 2>/dev/null)"
          elif docker compose version >/dev/null 2>&1; then printf "MHC_DOCKER_COMPOSE=%s\n" "$(docker compose version --short 2>/dev/null)"; fi
          printf "MHC_DOCKER_CONTAINERS=%s\n" "$(docker ps -a --format '{{.ID}}' 2>/dev/null | wc -l)"
          printf "MHC_DOCKER_RUNNING=%s\n" "$(docker ps --format '{{.ID}}' 2>/dev/null | wc -l)"
          printf "MHC_DOCKER_IMAGES=%s\n" "$(docker images --format '{{.ID}}' 2>/dev/null | wc -l)"
          printf "MHC_DOCKER_VOLUMES=%s\n" "$(docker volume ls -q 2>/dev/null | wc -l)"
          printf "MHC_DOCKER_NETWORKS=%s\n" "$(docker network ls -q 2>/dev/null | wc -l)"
        else
          printf "MHC_DOCKER_INSTALLED=0\n"
        fi
        if command -v systemctl >/dev/null 2>&1; then
          for s in $(systemctl list-units --type=service --state=running --no-legend --no-pager 2>/dev/null | awk '{print ${'$'}1}' | head -40); do
            printf "MHC_SERVICE=%s\n" "${'$'}s"
          done
        fi
        if command -v ss >/dev/null 2>&1; then
          for p in $(ss -tuln 2>/dev/null | awk 'NR>1{gsub(/.*:/,"",${'$'}5); print ${'$'}1" "${'$'}5}' | sort -u | head -40); do
            printf "MHC_PORT=%s\n" "${'$'}p"
          done
        elif command -v netstat >/dev/null 2>&1; then
          for p in $(netstat -tuln 2>/dev/null | awk 'NR>2{gsub(/.*:/,"",${'$'}4); print ${'$'}1" "${'$'}4}' | sort -u | head -40); do
            printf "MHC_PORT=%s\n" "${'$'}p"
          done
        fi
        if command -v fail2ban-client >/dev/null 2>&1; then printf "MHC_SEC=fail2ban:active\n"; else printf "MHC_SEC=fail2ban:not-detected\n"; fi
        if command -v ufw >/dev/null 2>&1; then printf "MHC_SEC=ufw:%s\n" "$(ufw status 2>/dev/null | head -1)"; fi
        printf "MHC_SEC=unattended-upgrades:%s\n" "$(systemctl is-active unattended-upgrades 2>/dev/null || printf 'unknown')"
        printf "MHC_END\n"
    """.trimIndent()

    /**
     * Builds the command to run remotely: a POSIX `sh` heredoc with a quoted delimiter. The quoted
     * delimiter means the body is never expanded by the login shell, so the script's quotes,
     * `${'$'}` and backticks survive the SSH `exec` channel byte-for-byte.
     */
    fun buildInventoryCommand(): String =
        "sh <<'MHC_EOF'\n" + INVENTORY_SCRIPT + "\nMHC_EOF"

    /**
     * Parses the discovery script output into an [VpsInventory]. Unknown/absent values degrade to
     * defaults (never throws); only `MHC_*` lines are considered so unrelated shell noise is
     * ignored. `collectedAtMillis` is the phone-side timestamp.
     */
    fun parseInventory(raw: String, collectedAtMillis: Long = System.currentTimeMillis()): VpsInventory {
        val values = HashMap<String, String>()
        val services = mutableListOf<String>()
        val ports = mutableListOf<String>()
        val security = mutableListOf<String>()
        for (line in raw.lineSequence()) {
            val trimmed = line.trim()
            if (!trimmed.startsWith("MHC_")) continue
            val key = trimmed.substringBefore('=').removePrefix("MHC_")
            val value = trimmed.substringAfter('=', missingDelimiterValue = "")
            when (key) {
                "SERVICE" -> services += value
                "PORT" -> ports += value
                "SEC" -> security += value
                else -> values[key] = value
            }
        }
        val system = VpsSystemInfo(
            hostname = values["HOSTNAME"].orEmpty(),
            osName = values["OS_NAME"].orEmpty(),
            osVersion = values["OS_VERSION"].orEmpty(),
            kernel = values["KERNEL"].orEmpty(),
            arch = values["ARCH"].orEmpty(),
            cpuModel = values["CPU_MODEL"].orEmpty(),
            cpuCores = values["CPU_CORES"]?.toIntOrNull() ?: 0,
            totalRamMb = values["TOTAL_RAM_MB"]?.toLongOrNull() ?: 0,
            freeRamMb = values["FREE_RAM_MB"]?.toLongOrNull() ?: 0,
            totalDiskMb = values["TOTAL_DISK_MB"]?.toLongOrNull() ?: 0,
            freeDiskMb = values["FREE_DISK_MB"]?.toLongOrNull() ?: 0,
            loadAvg = values["LOAD_AVG"].orEmpty(),
            packageManager = values["PKG_MANAGER"].orEmpty(),
        )
        val docker = DockerInfo(
            installed = values["DOCKER_INSTALLED"] == "1",
            engineVersion = values["DOCKER_VERSION"].orEmpty(),
            composeVersion = values["DOCKER_COMPOSE"].orEmpty(),
            containerCount = values["DOCKER_CONTAINERS"]?.toIntOrNull() ?: 0,
            runningCount = values["DOCKER_RUNNING"]?.toIntOrNull() ?: 0,
            imageCount = values["DOCKER_IMAGES"]?.toIntOrNull() ?: 0,
            volumeCount = values["DOCKER_VOLUMES"]?.toIntOrNull() ?: 0,
            networkCount = values["DOCKER_NETWORKS"]?.toIntOrNull() ?: 0,
        )
        return VpsInventory(
            system = system,
            docker = docker,
            packageCount = values["PACKAGE_COUNT"]?.toIntOrNull() ?: 0,
            services = services,
            listeningPorts = ports,
            securityFindings = security,
            collectedAtMillis = collectedAtMillis,
        )
    }
}
