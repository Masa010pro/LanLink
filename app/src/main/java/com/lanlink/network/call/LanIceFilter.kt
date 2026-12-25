package com.lanlink.network.call

import com.lanlink.domain.security.LanAddressValidator

/**
 * Strictly enforces LAN host-only ICE candidate policy (zero STUN/TURN/relay/public IP leakage).
 *
 * Standard RFC 5245 / RFC 8839 candidate format:
 *   candidate:<foundation> <component-id> <transport> <priority> <connection-address> <port> typ <cand-type> ...
 */
object LanIceFilter {
    fun isLocalLanHostCandidate(
        candidateSdp: String,
        allowLoopbackForTests: Boolean = false
    ): Boolean {
        val tokens = candidateSdp.trim().split(Regex("\\s+"))
        if (tokens.size < 8) return false

        val typIndex = tokens.indexOf("typ")
        if (typIndex == -1 || typIndex + 1 >= tokens.size) return false
        val candidateType = tokens[typIndex + 1].lowercase()

        // Strictly allow ONLY host candidates; reject srflx (STUN), prflx, and relay (TURN).
        if (candidateType != "host") return false

        val ipAddress = tokens[4]
        return LanAddressValidator.isAllowedLanIpv4(ipAddress, allowLoopbackForTests)
    }
}
