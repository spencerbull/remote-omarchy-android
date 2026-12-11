package com.omarchy.gliff.transport

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class TransportMode {
    SSH,
    TCP,
}

enum class SshAuthMode {
    /** Try Tailscale SSH (`none`), then configured SSH key, then password if supplied. */
    AUTO,
    PRIVATE_KEY,
    PASSWORD,
    TAILSCALE_SSH,
}

enum class DisplayMode {
    /** Mirror whichever output currently has focus (`--output auto`, server default). */
    MIRROR_FOCUSED,
    /** Mirror a specific named output (`--output DP-1`). */
    MIRROR_NAMED,
    /** Dedicated virtual Hyprland output sized & scaled to this Android screen (`--headless`). */
    HEADLESS,
}

data class HostProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val transport: TransportMode = TransportMode.SSH,
    /** Tailscale MagicDNS name, Tailscale IP (100.x.y.z), or LAN hostname/IP. */
    val host: String = "",
    val port: Int = 22,
    val username: String = "",
    val authMode: SshAuthMode = SshAuthMode.AUTO,
    val sshKeyId: String? = null,
    val password: String = "",
    val displayMode: DisplayMode = DisplayMode.HEADLESS,
    val outputName: String = "",
    /** Request Dual420 (4:4:4 sharp text) when supported by server. */
    val preferFullChroma: Boolean = true,
    /** Pass `--low-bandwidth` to server to start in single 4:2:0 stream. */
    val lowBandwidth: Boolean = false,
    val serverBin: String = "gliff-server",
    val lastConnectedMs: Long = 0L,
    /** Cached Omarchy theme name detected over SSH (e.g. "solitude", "tokyo-night"). */
    val lastThemeName: String = "",
    /** Cached raw `colors.toml` detected over SSH so Home cards & reconnect preview the host's palette. */
    val lastColorsToml: String = "",
) {
    val displayTitle: String
        get() = name.ifBlank {
            if (transport == TransportMode.SSH && username.isNotBlank()) "$username@$host"
            else if (transport == TransportMode.TCP) "$host:$port"
            else host
        }

    val endpointSubtitle: String
        get() = when (transport) {
            TransportMode.SSH -> buildString {
                if (username.isNotBlank()) append("$username@")
                append(host)
                if (port != 22) append(":$port")
            }
            TransportMode.TCP -> "$host:$port"
        }

    fun buildServerCommand(): String {
        val bin = serverBin.trim().ifEmpty { "gliff-server" }
        val args = mutableListOf("--stdio")
        when (displayMode) {
            DisplayMode.MIRROR_FOCUSED -> Unit
            DisplayMode.MIRROR_NAMED -> {
                if (outputName.isNotBlank()) {
                    args.add("--output")
                    args.add(shellQuote(outputName.trim()))
                }
            }
            DisplayMode.HEADLESS -> args.add("--headless")
        }
        if (lowBandwidth) {
            args.add("--low-bandwidth")
        }
        return "$bin ${args.joinToString(" ")}"
    }

    companion object {
        /**
         * Parse a quick-connect string like:
         * - `user@omarchy-box` -> SSH
         * - `user@100.64.0.10:2222` -> SSH
         * - `tcp://100.64.0.10:9000` -> Direct TCP
         * - `100.64.0.10:9000` -> Direct TCP when port != 22 and no `@`
         */
        fun parseQuickAddress(raw: String): HostProfile? {
            val s = raw.trim()
            if (s.isEmpty()) return null
            if (s.startsWith("tcp://", ignoreCase = true)) {
                val rest = s.substring(6)
                val (h, p) = splitHostPort(rest, 9000)
                if (h.isBlank()) return null
                return HostProfile(
                    transport = TransportMode.TCP,
                    host = h,
                    port = p,
                )
            }
            val cleaned = s.removePrefix("ssh://")
            val atIdx = cleaned.indexOf('@')
            if (atIdx > 0) {
                val user = cleaned.substring(0, atIdx)
                val (h, p) = splitHostPort(cleaned.substring(atIdx + 1), 22)
                if (h.isBlank()) return null
                return HostProfile(
                    transport = TransportMode.SSH,
                    username = user,
                    host = h,
                    port = p,
                )
            }
            val (h, p) = splitHostPort(cleaned, 22)
            if (h.isBlank()) return null
            val hasExplicitNonSshPort = cleaned.contains(':') && p != 22
            return HostProfile(
                transport = if (hasExplicitNonSshPort) TransportMode.TCP else TransportMode.SSH,
                host = h,
                port = p,
            )
        }

        private fun splitHostPort(input: String, defaultPort: Int): Pair<String, Int> {
            // Handle IPv6 bracket notation [::1]:9000
            if (input.startsWith("[")) {
                val close = input.indexOf(']')
                if (close > 0) {
                    val host = input.substring(1, close)
                    val rest = input.substring(close + 1)
                    val port = if (rest.startsWith(":")) {
                        rest.substring(1).toIntOrNull() ?: defaultPort
                    } else {
                        defaultPort
                    }
                    return host to port
                }
            }
            val colon = input.lastIndexOf(':')
            if (colon > 0 && input.indexOf(':') == colon) {
                val p = input.substring(colon + 1).toIntOrNull()
                if (p != null && p in 1..65535) {
                    return input.substring(0, colon) to p
                }
            }
            return input to defaultPort
        }

        internal fun shellQuote(arg: String): String =
            "'" + arg.replace("'", "'\\''") + "'"
    }
}

class HostStore(context: Context) {
    private val file = File(context.filesDir, "hosts.json")

    fun loadAll(): List<HostProfile> {
        if (!file.exists()) return emptyList()
        return try {
            val arr = JSONArray(file.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    add(fromJson(arr.getJSONObject(i)))
                }
            }.sortedByDescending { it.lastConnectedMs }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveAll(hosts: List<HostProfile>) {
        val arr = JSONArray()
        hosts.forEach { arr.put(toJson(it)) }
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(arr.toString(2))
        tmp.renameTo(file)
    }

    fun upsert(profile: HostProfile): List<HostProfile> {
        val list = loadAll().toMutableList()
        val idx = list.indexOfFirst { it.id == profile.id }
        if (idx >= 0) list[idx] = profile else list.add(0, profile)
        saveAll(list)
        return list.sortedByDescending { it.lastConnectedMs }
    }

    fun delete(id: String): List<HostProfile> {
        val list = loadAll().filterNot { it.id == id }
        saveAll(list)
        return list
    }

    fun markConnected(id: String): List<HostProfile> {
        val now = System.currentTimeMillis()
        val list = loadAll().map {
            if (it.id == id) it.copy(lastConnectedMs = now) else it
        }
        saveAll(list)
        return list.sortedByDescending { it.lastConnectedMs }
    }

    fun updateTheme(id: String, themeName: String, colorsToml: String): List<HostProfile> {
        val list = loadAll().map {
            if (it.id == id) {
                it.copy(lastThemeName = themeName, lastColorsToml = colorsToml)
            } else {
                it
            }
        }
        saveAll(list)
        return list.sortedByDescending { it.lastConnectedMs }
    }

    private fun toJson(p: HostProfile): JSONObject = JSONObject().apply {
        put("id", p.id)
        put("name", p.name)
        put("transport", p.transport.name)
        put("host", p.host)
        put("port", p.port)
        put("username", p.username)
        put("authMode", p.authMode.name)
        if (p.sshKeyId != null) put("sshKeyId", p.sshKeyId)
        put("password", p.password)
        put("displayMode", p.displayMode.name)
        put("outputName", p.outputName)
        put("preferFullChroma", p.preferFullChroma)
        put("lowBandwidth", p.lowBandwidth)
        put("serverBin", p.serverBin)
        put("lastConnectedMs", p.lastConnectedMs)
        if (p.lastThemeName.isNotEmpty()) put("lastThemeName", p.lastThemeName)
        if (p.lastColorsToml.isNotEmpty()) put("lastColorsToml", p.lastColorsToml)
    }

    private fun fromJson(o: JSONObject): HostProfile = HostProfile(
        id = o.optString("id", UUID.randomUUID().toString()),
        name = o.optString("name", ""),
        transport = runCatching { TransportMode.valueOf(o.optString("transport", "SSH")) }
            .getOrDefault(TransportMode.SSH),
        host = o.optString("host", ""),
        port = o.optInt("port", 22),
        username = o.optString("username", ""),
        authMode = runCatching { SshAuthMode.valueOf(o.optString("authMode", "AUTO")) }
            .getOrDefault(SshAuthMode.AUTO),
        sshKeyId = o.optString("sshKeyId", "").ifBlank { null },
        password = o.optString("password", ""),
        displayMode = runCatching { DisplayMode.valueOf(o.optString("displayMode", "HEADLESS")) }
            .getOrDefault(DisplayMode.HEADLESS),
        outputName = o.optString("outputName", ""),
        preferFullChroma = o.optBoolean("preferFullChroma", true),
        lowBandwidth = o.optBoolean("lowBandwidth", false),
        serverBin = o.optString("serverBin", "gliff-server"),
        lastConnectedMs = o.optLong("lastConnectedMs", 0L),
        lastThemeName = o.optString("lastThemeName", ""),
        lastColorsToml = o.optString("lastColorsToml", ""),
    )
}
