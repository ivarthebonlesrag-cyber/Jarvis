package com.example.security

import java.net.InetAddress
import java.net.URI

sealed interface UrlValidationResult {
  data class Valid(val uri: URI, val host: String) : UrlValidationResult

  data class Invalid(val reason: String) : UrlValidationResult
}

object UrlAndHostValidator {

  private val BLOCKED_SCHEMES = setOf("javascript", "file", "content", "data", "intent", "vbscript")
  private val BLOCKED_HOSTS = setOf("localhost", "localhost.localdomain", "ip6-localhost", "ip6-loopback")

  fun validateHttpsEndpoint(rawUrl: String): UrlValidationResult {
    val trimmed = rawUrl.trim()
    if (trimmed.isEmpty()) {
      return UrlValidationResult.Invalid("Endpoint URL cannot be empty.")
    }
    val uri =
        try {
          URI(trimmed)
        } catch (e: Exception) {
          return UrlValidationResult.Invalid("Malformed URL: ${e.message ?: "invalid syntax"}")
        }

    val scheme = uri.scheme?.lowercase().orEmpty()
    if (scheme in BLOCKED_SCHEMES || scheme != "https") {
      return UrlValidationResult.Invalid("Only HTTPS endpoints are permitted (found '$scheme').")
    }
    if (!uri.userInfo.isNullOrBlank()) {
      return UrlValidationResult.Invalid("Embedded credentials in URL are not allowed.")
    }
    val host = uri.host?.lowercase()?.trimEnd('.')
        ?: return UrlValidationResult.Invalid("URL must specify a valid hostname.")

    if (host in BLOCKED_HOSTS || host.endsWith(".local") || host.endsWith(".internal")) {
      return UrlValidationResult.Invalid("Local or internal hostnames are blocked ($host).")
    }
    if (isPrivateOrLoopbackLiteral(host)) {
      return UrlValidationResult.Invalid("Private, loopback, or link-local IP addresses are blocked ($host).")
    }
    return UrlValidationResult.Valid(uri, host)
  }

  fun validateNavigationUrl(rawUrl: String): UrlValidationResult {
    val normalized =
        if (!rawUrl.contains("://") && !rawUrl.contains(":")) {
          "https://${rawUrl.trim()}"
        } else {
          rawUrl.trim()
        }
    return validateHttpsEndpoint(normalized)
  }

  private fun isPrivateOrLoopbackLiteral(host: String): Boolean {
    val bare = host.removePrefix("[").removeSuffix("]")
    // Fast regex check for IPv4 literals or IPv6 literals to avoid DNS resolution on main thread
    val ipv4Regex = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")
    val match = ipv4Regex.matchEntire(bare)
    if (match != null) {
      val octets = match.groupValues.drop(1).mapNotNull { it.toIntOrNull() }
      if (octets.size != 4 || octets.any { it !in 0..255 }) return true
      val (a, b, _, _) = octets
      return when {
        a == 0 -> true
        a == 10 -> true
        a == 127 -> true
        a == 169 && b == 254 -> true
        a == 172 && b in 16..31 -> true
        a == 192 && b == 168 -> true
        a == 100 && b in 64..127 -> true
        a >= 224 -> true
        else -> false
      }
    }
    if (bare.contains(":")) {
      return try {
        val addr = InetAddress.getByName(bare)
        addr.isLoopbackAddress ||
            addr.isSiteLocalAddress ||
            addr.isLinkLocalAddress ||
            addr.isAnyLocalAddress ||
            addr.isMulticastAddress
      } catch (_: Exception) {
        true
      }
    }
    return false
  }
}
