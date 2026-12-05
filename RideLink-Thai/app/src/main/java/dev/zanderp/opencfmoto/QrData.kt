package dev.zanderp.opencfmoto

import android.net.Uri
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Mirrors net.easyconn.carman.common.base.QrResult.parseResult — the bike's QR is a URL
 * whose query string carries the connection params:
 *
 *   http://www.carbit.com.cn/...?modelid=...&sn=...&action=9
 *     &ssid=CFMOTO-xxxxxx&pwd=xxxxxx&auth=wpa2-psk
 *     &mac=xx:xx:xx:xx:xx:xx&name=CFMOTO-xxxxxx
 *
 * Moto Morini / MotoFun uses a different delimiter style (hash separators — not a URL fragment):
 *
 *   http://admin.motomorini.com/app.html?Wifi=ML174167#12345678#dc0d30da1b6c
 *     &MachineID=dc0d30da1b6c&ProductID=00297
 *
 * Kove / Thinkerride SoftAP uses positional query fields (not ssid=/pwd=):
 *
 *   http://g.thinkerride.com?CQKY_5e1c6cb10&81316044&ap=1
 *
 * `action` is a bitmask: bit0=basic AP, bit1=AP+internet, bit3=Wi-Fi P2P, bit6=BT,
 * bit7=phone-hosts-hotspot (dash is STA; no ssid/pwd in the QR — see [supportsPhoneHotspot]).
 */
data class QrData(
    val ssid: String,
    val pwd: String,
    val auth: String?,
    val mac: String?,
    val name: String?,
    val action: Int,
    val modelId: String?,
    val sn: String?,
    val channel: String?,
) {
    val supportsAp: Boolean get() = (action and 1) != 0 || (action and 2) != 0
    val supportsP2p: Boolean get() = (action and 8) != 0
    val requiresP2p: Boolean get() = supportsP2p && !supportsAp
    /** Bit7 / empty SoftAP creds — rider enables Android hotspot; dash joins the phone. */
    val supportsPhoneHotspot: Boolean
        get() = (action and 128) != 0 || (ssid.isBlank() && !mac.isNullOrBlank())

    companion object {
        /** Decode only QR formats for which the app has a projection transport. */
        fun parseSupportedPairing(raw: String): QrData? {
            val code = raw.trim()
            val address = try {
                java.net.URI(code.substringBefore('?').substringBefore('#'))
            } catch (_: java.net.URISyntaxException) {
                return null
            }
            val host = address.host?.lowercase() ?: return null
            if (address.scheme?.lowercase() !in setOf("http", "https") || address.userInfo != null) return null
            if (hostMatches(host, "thinkerride.com") ||
                host.split('.').any { it == "yunmo" } ||
                address.path.orEmpty().split('/').any { it.equals("yunmo", ignoreCase = true) }
            ) return null

            if (hostMatches(host, "motomorini.com")) {
                val qr = parseMotoMorini(code) ?: return null
                val model = qr.modelId.orEmpty()
                // A MotoFun QR must identify a Carbit/EasyConn dash; Yunmo-only dashes use another backend.
                val knownCarbit = MoriniMlSoftApProfile.matchesModelId(model) ||
                    (model.isEmpty() && qr.ssid.startsWith("MLN_", ignoreCase = true))
                return qr.takeIf { knownCarbit && usableWifiCredentials(qr.ssid, qr.pwd) }
            }

            val fields = queryParams(code, requireUnique = true)
            if (fields.isEmpty() || fields["ssid"]?.startsWith("CQKY_", ignoreCase = true) == true) return null
            val declaredAction = fields["action"]?.toIntOrNull()
            if (fields.containsKey("action") && (declaredAction == null || declaredAction !in 0..255)) return null
            val qr = parseCarbit(code) ?: return null
            val officialCarbit = hostMatches(host, "carbit.com.cn")
            if (!officialCarbit && (host.contains("carbit.com.cn") || host.contains("motomorini.com"))) return null
            // Preserve older OEM links when they carry the recognizable Carbit fields and a known model.
            if (!officialCarbit &&
                (declaredAction == null || !BikeProfiles.recognizesPairingModel(qr.modelId, qr.channel))
            ) return null

            val hasCredentials = usableWifiCredentials(fields["ssid"].orEmpty().trim(), qr.pwd) &&
                supportsPersonalPsk(qr.auth)
            if (qr.requiresP2p) {
                val peer = BikeMemory.normalizeValidUnicastBssid(fields["mac"])
                val hasDirectGroup = hasCredentials && DIRECT_GROUP_NAME.matches(qr.ssid)
                return qr.copy(mac = peer).takeIf { peer != null || hasDirectGroup }
            }
            if (hasCredentials && qr.supportsAp) return qr
            if (hasCredentials && officialCarbit && qr.action == 0) return qr.copy(action = 1)
            return null
        }

        private fun hostMatches(host: String, domain: String): Boolean =
            host == domain || host.endsWith(".$domain")

        private val DIRECT_GROUP_NAME = Regex("^DIRECT-[A-Za-z0-9]{2}.*$")

        private fun supportsPersonalPsk(auth: String?): Boolean =
            auth.orEmpty().trim().lowercase().replace('_', '-') in setOf(
                "", "psk", "wpa", "wpa-psk", "wpapsk", "wpa2", "wpa2-psk", "wpa2psk",
                "wpa/wpa2", "wpa/wpa2-psk", "wpa2/wpa3", "wpa2-psk/wpa3-sae",
            )

        private fun usableWifiCredentials(ssid: String, password: String): Boolean =
            ssid.isNotBlank() && ssid.toByteArray(Charsets.UTF_8).size <= 32 &&
                password.length in 8..63 && password.all { it.code in 32..126 }

        fun parse(raw: String): QrData? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            parseCarbit(trimmed)?.let { return it }
            parseCarbitToken(trimmed)?.let { return it }
            parseMotoMorini(trimmed)?.let { return it }
            parseThinkerride(trimmed)?.let { return it }
            parseStandardWifi(trimmed)?.let { return it }
            parseGenericWifi(trimmed)?.let { return it }
            return null
        }

        /**
         * Standard Wi-Fi QR code: WIFI:S:MySSID;T:WPA;P:password;;
         */
        private fun parseStandardWifi(raw: String): QrData? {
            if (!raw.startsWith("WIFI:", ignoreCase = true)) return null
            val content = raw.substring(5)
            var ssid = ""
            var pwd = ""
            var auth = "wpa2-psk"
            val parts = content.split(';')
            for (part in parts) {
                val clean = part.trim()
                if (clean.startsWith("S:", ignoreCase = true)) {
                    ssid = clean.substring(2).trim()
                } else if (clean.startsWith("P:", ignoreCase = true)) {
                    pwd = clean.substring(2)
                } else if (clean.startsWith("T:", ignoreCase = true)) {
                    auth = clean.substring(2).lowercase()
                }
            }
            if (ssid.isEmpty()) return null
            return QrData(
                ssid = ssid,
                pwd = pwd,
                auth = auth,
                mac = null,
                name = ssid,
                action = 1, // SoftAP
                modelId = null,
                sn = null,
                channel = null,
            )
        }

        /**
         * Generic fallback for any QR that contains ssid and pwd in query string or key-value pairs
         */
        private fun parseGenericWifi(raw: String): QrData? {
            val q = queryParams(raw)
            val ssid = (q["ssid"] ?: q["wifi"] ?: q["name"]).orEmpty().trim()
            val pwd = (q["pwd"] ?: q["password"] ?: q["pass"]).orEmpty()
            if (ssid.isEmpty()) return null
            return QrData(
                ssid = ssid,
                pwd = pwd,
                auth = q["auth"] ?: "wpa2-psk",
                mac = formatMac(q["mac"]) ?: formatMac(q["bm"]),
                name = ssid,
                action = 1,
                modelId = q["modelid"],
                sn = q["sn"],
                channel = q["channel"],
            )
        }

        /**
         * Classic Carbit / EasyConnect query params. SoftAP QRs carry `ssid=` + `pwd=`.
         * Phone-hotspot QRs (Zontes etc.) often only carry `action=128` + `bm=` (MAC) — no ssid/pwd.
         */
        private fun parseCarbit(raw: String): QrData? {
            val q = queryParams(raw)
            val action = q["action"]?.toIntOrNull() ?: 0
            val mac = formatMac(q["mac"]) ?: formatMac(q["bm"])
            val ssid = q["ssid"].orEmpty().trim()
            val pwd = q["pwd"].orEmpty()
            val phoneHotspot = (action and 128) != 0 || (ssid.isEmpty() && mac != null && q.containsKey("bm"))
            // จอ Wi-Fi Direct บางรุ่นมีแค่ชื่อกับ MAC ใน QR และต้องเข้ากลุ่มผ่าน MAC
            val directPeer = !phoneHotspot && pwd.isEmpty() && mac != null &&
                (action and 8) != 0 && (action and 3) == 0 &&
                q["wifi"].isNullOrBlank() && q["password"].isNullOrEmpty() && q["pass"].isNullOrEmpty()
            if (ssid.isEmpty() && !phoneHotspot && !directPeer) return null
            if (pwd.isEmpty() && !phoneHotspot && !directPeer) return null
            val display = q["name"]?.takeIf { it.isNotBlank() }
                ?: if (ssid.isNotEmpty()) null
                else mac?.takeIf { phoneHotspot }?.let { "Phone hotspot (${it.takeLast(8)})" }
            return QrData(
                ssid = ssid.ifEmpty {
                    if (directPeer) display ?: "Wi-Fi Direct"
                    else "PHONE-HOTSPOT-${mac?.replace(":", "").orEmpty().takeLast(6)}"
                },
                pwd = pwd,
                auth = q["auth"],
                mac = mac,
                name = display,
                action = if (phoneHotspot && (action and 128) == 0) action or 128 else action,
                modelId = q["modelid"],
                sn = q["sn"],
                channel = q["channel"],
            )
        }

        /** Opaque `CARBIT` + 12 hex digits printed as a second QR on some Zontes units. */
        private fun parseCarbitToken(raw: String): QrData? {
            val m = Regex("""(?i)^CARBIT([0-9A-F]{12})$""").matchEntire(raw.trim()) ?: return null
            val mac = formatMac(m.groupValues[1]) ?: return null
            return QrData(
                ssid = "PHONE-HOTSPOT-${m.groupValues[1].takeLast(6)}",
                pwd = "",
                auth = null,
                mac = mac,
                name = "Phone hotspot (${mac.takeLast(8)})",
                action = 128,
                modelId = null,
                sn = null,
                channel = null,
            )
        }

        /** Query map from a URL (before `#` fragment). Keys are lower-cased. */
        private fun queryParams(raw: String, requireUnique: Boolean = false): Map<String, String> {
            val query = raw.substringAfter('?', missingDelimiterValue = "")
                .substringBefore('#')
            if (query.isEmpty()) return emptyMap()
            val out = LinkedHashMap<String, String>()
            for (part in query.split('&')) {
                if (part.isEmpty()) continue
                val eq = part.indexOf('=')
                val key = if (eq >= 0) part.substring(0, eq) else part
                val value = if (eq >= 0) part.substring(eq + 1) else ""
                if (key.isEmpty()) continue
                val normalizedKey = key.lowercase()
                if (requireUnique && out.containsKey(normalizedKey)) return emptyMap()
                out[normalizedKey] = try {
                    URLDecoder.decode(value, StandardCharsets.UTF_8.name())
                } catch (_: Exception) {
                    value
                }
            }
            return out
        }

        /**
         * Moto Morini / MotoFun dash QR.
         *
         * Uses `#` as field separators after `Wifi=`, so [Uri] fragment parsing would eat the
         * password — we scan the raw string instead.
         */
        private fun parseMotoMorini(raw: String): QrData? {
            val wifi = Regex("""(?i)(?:^|[?&])Wifi=([^&#\s]+)""").find(raw) ?: return null
            val ssid = wifi.groupValues[1].trim()
            if (ssid.isEmpty()) return null

            // After Wifi=<ssid> expect #<pwd>#<mac>&MachineID=…&ProductID=…
            val after = raw.substring(wifi.range.last + 1)
            if (!after.startsWith('#')) return null
            val hashParts = after.removePrefix("#").split('#', limit = 2)
            val pwd = hashParts.getOrNull(0)?.substringBefore('&')?.trim().orEmpty()
            if (pwd.isEmpty()) return null

            val macToken = hashParts.getOrNull(1)?.substringBefore('&')?.trim()
                ?.takeIf { it.isNotEmpty() }
            val machineId = Regex("""(?i)MachineID=([^&#\s]+)""").find(raw)?.groupValues?.get(1)
            val productId = Regex("""(?i)ProductID=([^&#\s]+)""").find(raw)?.groupValues?.get(1)

            return QrData(
                ssid = ssid,
                pwd = pwd,
                auth = "wpa2-psk",
                mac = formatMac(macToken) ?: formatMac(machineId),
                name = ssid,
                action = 1, // SoftAP
                modelId = productId,
                sn = machineId,
                channel = null,
            )
        }

        /**
         * Kove / Thinkerride SoftAP pairing QR.
         *
         * Query is positional: `?<SSID>&<PWD>&ap=1` (fields often omit `=`). Also accepts a bare
         * `CQKY_…&…&ap=1` token if the host was stripped.
         */
        private fun parseThinkerride(raw: String): QrData? {
            val trimmed = raw.trim()
            val looksThinker = trimmed.contains("thinkerride.com", ignoreCase = true) ||
                Regex("""(?i)^CQKY_[^\s&]+&""").containsMatchIn(trimmed)
            if (!looksThinker) return null

            val query = when {
                trimmed.contains('?') -> trimmed.substringAfter('?').substringBefore('#')
                Regex("""(?i)^CQKY_""").containsMatchIn(trimmed) -> trimmed.substringBefore('#')
                else -> return null
            }
            if (query.isBlank()) return null

            var ssid: String? = null
            var pwd: String? = null
            for (part in query.split('&')) {
                if (part.isEmpty()) continue
                val eq = part.indexOf('=')
                if (eq >= 0) {
                    val key = part.substring(0, eq).trim().lowercase()
                    val value = try {
                        URLDecoder.decode(part.substring(eq + 1), StandardCharsets.UTF_8.name())
                    } catch (_: Exception) {
                        part.substring(eq + 1)
                    }.trim()
                    when (key) {
                        "ssid" -> if (value.isNotEmpty()) ssid = value
                        "pwd", "password", "pass" -> if (value.isNotEmpty()) pwd = value
                        "ap" -> { /* SoftAP flag; pairing QRs always use action=1 */ }
                        else -> {
                            // Unknown key=value — ignore (do not treat as positional SSID).
                        }
                    }
                } else {
                    val token = try {
                        URLDecoder.decode(part, StandardCharsets.UTF_8.name())
                    } catch (_: Exception) {
                        part
                    }.trim()
                    if (token.isEmpty() || token.equals("ap", ignoreCase = true)) continue
                    when {
                        ssid == null -> ssid = token
                        pwd == null -> pwd = token
                    }
                }
            }
            val s = ssid?.trim().orEmpty()
            val p = pwd.orEmpty()
            if (s.isEmpty() || p.isEmpty()) return null
            return QrData(
                ssid = s,
                pwd = p,
                auth = "wpa2-psk",
                mac = null,
                name = s,
                action = 1, // SoftAP
                modelId = null,
                sn = null,
                channel = null,
            )
        }

        /** `aabbccddeeff` / `aa:bb:…` → colon form; null if not 12 hex digits. */
        private fun formatMac(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            val hex = raw.filter { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }
            if (hex.length != 12) {
                // Already colon-separated or other — keep if it looks like a MAC.
                return raw.takeIf { it.contains(':') && it.length >= 11 }
            }
            return hex.chunked(2).joinToString(":") { it.lowercase() }
        }

        /**
         * Hint for failed scans (vehicle-info QR, app-download QR, etc.) — not a pairing code.
         */
        fun parseFailureHint(raw: String): Int? {
            val t = raw.trim()
            when {
                t.contains("motomorini.com", ignoreCase = true) &&
                    !t.contains("Wifi=", ignoreCase = true) ->
                    return R.string.qr_morini
                Regex("""(?i)^code:.*engine:.*vin:""").containsMatchIn(t) ||
                    t.contains("color:", ignoreCase = true) && t.contains("vin:", ignoreCase = true) ->
                    return R.string.qr_vin
                t.contains("carbit.com", ignoreCase = true) &&
                    t.contains("downsdk", ignoreCase = true) &&
                    !t.contains("ssid=", ignoreCase = true) ->
                    return R.string.qr_carbit_link
                t.contains("carbit.com", ignoreCase = true) &&
                    !t.contains("ssid=", ignoreCase = true) &&
                    (t.contains("action=128", ignoreCase = true) || t.contains("bm=", ignoreCase = true)) ->
                    return R.string.qr_hotspot
                Regex("""(?i)^CARBIT[0-9A-F]{12}$""").containsMatchIn(t) ->
                    return R.string.qr_carbit_id
                t.contains("thinkerride.com", ignoreCase = true) ||
                    t.contains("kove", ignoreCase = true) && t.contains("download", ignoreCase = true) ||
                    t.contains("KOVE APP", ignoreCase = true) ->
                    return R.string.qr_kove
                t.startsWith("http", ignoreCase = true) &&
                    !t.contains("ssid=", ignoreCase = true) &&
                    !t.contains("Wifi=", ignoreCase = true) ->
                    return R.string.qr_generic_url
                else -> return null
            }
        }

        /**
         * Synthetic pairing URL for bikes that show SSID + password (e.g. Benelli TRK) instead of
         * a scannable Carbit QR. [action]=1 → SoftAP path (not Wi‑Fi Direct).
         * @return raw URL + parsed [QrData], or null if SSID/password blank.
         */
        fun buildManual(ssid: String, pwd: String, displayName: String? = null): Pair<String, QrData>? {
            val s = ssid.trim()
            val p = pwd // keep internal spaces; only require non-blank
            if (s.isEmpty() || p.isEmpty()) return null
            val name = displayName?.trim()?.takeIf { it.isNotEmpty() } ?: s
            val raw = Uri.Builder()
                .scheme("http")
                .authority("manual.opencfmoto.local")
                .path("/")
                .appendQueryParameter("ssid", s)
                .appendQueryParameter("pwd", p)
                .appendQueryParameter("auth", "wpa2-psk")
                .appendQueryParameter("action", "1")
                .appendQueryParameter("name", name)
                .build()
                .toString()
            val qr = parse(raw) ?: return null
            return raw to qr
        }
    }
}
