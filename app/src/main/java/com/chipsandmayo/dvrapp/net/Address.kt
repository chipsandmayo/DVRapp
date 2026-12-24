package com.chipsandmayo.dvrapp.net

import java.net.URI

/** Tidies "192.168.1.20", "https://my.server:9000/" and similar into host:port. */
fun cleanAddress(text: String): String? {
    val trimmed = text.trim()
    if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
    val uri = try { URI(if ("://" in trimmed) trimmed else "https://$trimmed") } catch (e: Exception) { return null }
    if (uri.scheme != "https" || uri.host.isNullOrEmpty() || uri.userInfo != null || uri.port > 65535) return null
    return "${uri.host}:${if (uri.port > 0) uri.port else 8443}"
}

/** A short version of the certificate's fingerprint, the same as the server shows in its Settings. */
fun checkCode(fingerprint: String) = fingerprint.take(20).uppercase().chunked(4).joinToString("-")
