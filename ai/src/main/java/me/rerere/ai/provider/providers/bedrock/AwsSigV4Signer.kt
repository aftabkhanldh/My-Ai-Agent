package me.rerere.ai.provider.providers.bedrock

import java.net.URLEncoder
import java.security.MessageDigest
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal object AwsSigV4Signer {
    private const val ALGORITHM = "AWS4-HMAC-SHA256"
    private val dateFormatter = DateTimeFormatter.ofPattern("yyyyMMdd")
    private val timestampFormatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")

    data class Credentials(
        val accessKeyId: String,
        val secretAccessKey: String,
        val sessionToken: String? = null,
    )

    fun signHeaders(
        credentials: Credentials,
        region: String,
        service: String,
        method: String,
        host: String,
        encodedCanonicalUri: String,
        queryParams: Map<String, String> = emptyMap(),
        headers: Map<String, String> = emptyMap(),
        payload: ByteArray = ByteArray(0),
        now: ZonedDateTime = ZonedDateTime.now(ZoneOffset.UTC),
    ): Map<String, String> {
        val dateStamp = now.format(dateFormatter)
        val amzDate = now.format(timestampFormatter)
        val payloadHash = payload.sha256Hex()

        val allHeaders = sortedMapOf<String, String>()
        headers.forEach { (k, v) -> allHeaders[k.lowercase()] = v.trim() }
        allHeaders["host"] = host
        allHeaders["x-amz-date"] = amzDate
        allHeaders["x-amz-content-sha256"] = payloadHash
        credentials.sessionToken?.trim()?.takeIf { it.isNotEmpty() }?.let {
            allHeaders["x-amz-security-token"] = it
        }

        val signedHeaders = allHeaders.keys.joinToString(";")
        val canonicalHeaders = buildString {
            allHeaders.forEach { (k, v) ->
                append(k).append(':').append(v.replace(Regex("\\s+"), " ")).append('\n')
            }
        }

        val canonicalQuery = queryParams.entries
            .sortedWith(compareBy({ it.key.awsEncode() }, { it.value.awsEncode() }))
            .joinToString("&") { "${it.key.awsEncode()}=${it.value.awsEncode()}" }

        val canonicalUri = encodedCanonicalUri.ifEmpty { "/" }
        val canonicalRequest = listOf(
            method.uppercase(),
            canonicalUri,
            canonicalQuery,
            canonicalHeaders,
            signedHeaders,
            payloadHash,
        ).joinToString("\n")

        val credentialScope = "$dateStamp/$region/$service/aws4_request"
        val stringToSign = listOf(
            ALGORITHM,
            amzDate,
            credentialScope,
            canonicalRequest.toByteArray(Charsets.UTF_8).sha256Hex(),
        ).joinToString("\n")

        val signingKey = deriveSigningKey(credentials.secretAccessKey, dateStamp, region, service)
        val signature = hmacSha256(signingKey, stringToSign).toHex()

        val authHeader =
            "$ALGORITHM Credential=${credentials.accessKeyId}/$credentialScope, " +
                "SignedHeaders=$signedHeaders, Signature=$signature"

        return buildMap {
            putAll(allHeaders)
            put("authorization", authHeader)
        }
    }

    /** Encodes a single URI path segment per AWS SigV4 (RFC 3986 unreserved characters only). */
    fun awsEncodeSegment(segment: String): String = segment.awsEncode()

    /** Canonicalizes a raw path where segments may contain `:` or `.` (e.g. Bedrock model IDs). */
    fun canonicalizePath(path: String): String {
        if (path.isEmpty() || path == "/") return "/"
        return path.split("/").joinToString("/") { segment ->
            if (segment.isEmpty()) "" else segment.awsEncode()
        }
    }

    private fun deriveSigningKey(
        secretAccessKey: String,
        dateStamp: String,
        region: String,
        service: String,
    ): ByteArray {
        val kDate = hmacSha256("AWS4$secretAccessKey".toByteArray(Charsets.UTF_8), dateStamp)
        val kRegion = hmacSha256(kDate, region)
        val kService = hmacSha256(kRegion, service)
        return hmacSha256(kService, "aws4_request")
    }

    private fun hmacSha256(key: ByteArray, data: String): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data.toByteArray(Charsets.UTF_8))
    }

    private fun ByteArray.sha256Hex(): String =
        MessageDigest.getInstance("SHA-256").digest(this).toHex()

    private fun ByteArray.toHex(): String = buildString(size * 2) {
        for (b in this@toHex) {
            append(((b.toInt() ushr 4) and 0xF).toString(16))
            append((b.toInt() and 0xF).toString(16))
        }
    }

    private fun String.awsEncode(): String =
        URLEncoder.encode(this, "UTF-8")
            .replace("+", "%20")
            .replace("*", "%2A")
            .replace("%7E", "~")
}
