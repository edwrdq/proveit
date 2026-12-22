package proveit

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody

/** [status] is 0 without a connection. */
class ServerError(val status: Int, message: String) : Exception(message) {
    val isOffline get() = status == 0
    val isSignedOut get() = status == 401
}

/**
 * Talks to one proveit server. See server/README.md for every route. Calls wait
 * for the answer, so never make them on the thread that draws the screen.
 */
class Server(val address: String, val token: String? = null) {
    @Serializable data class SignedIn(val token: String, val record: Id)
    @Serializable data class Id(val id: String)

    /** The raw request. [path] starts with /api and may carry a query. */
    fun send(method: String, path: String, body: JsonObject? = null): String {
        val url = (address + path).toHttpUrlOrNull() ?: throw ServerError(0, "bad address")
        val needsBody = method == "POST" || method == "PATCH" || method == "PUT"
        val sent = (body?.toString() ?: if (needsBody) "{}" else null)?.toRequestBody(JSON)
        val request = Request.Builder().url(url).method(method, sent).apply { token?.let { header("Authorization", it) } }.build()
        val status: Int
        val text: String
        try {
            client.newCall(request).execute().use { status = it.code; text = it.body.string() }
        } catch (_: IOException) {
            throw ServerError(0, "no connection")
        }
        if (status in 200..299) return text
        val message = runCatching { json.parseToJsonElement(text).jsonObject["message"]?.jsonPrimitive?.contentOrNull }.getOrNull()
        throw ServerError(status, (message ?: "something went wrong").lowercase().trim('.'))
    }

    inline fun <reified T> ask(method: String, path: String, body: JsonObject? = null): T = read(send(method, path, body))

    /** Sends a code by email. The result goes into [signIn]. */
    fun requestCode(email: String): String {
        val answer = send("POST", "/api/collections/users/request-otp", buildJsonObject { put("email", email) })
        return (parse(answer)["otpId"] as? JsonPrimitive)?.contentOrNull ?: throw notOurs()
    }

    fun signIn(request: String, code: String): SignedIn =
        ask("POST", "/api/collections/users/auth-with-otp", buildJsonObject { put("otpId", request); put("password", code) })

    fun refresh(): SignedIn = ask("POST", "/api/collections/users/auth-refresh")

    companion object {
        private val JSON = "application/json".toMediaType()
        internal val client = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build()

        // Videos take as long as they take, as long as something moves.
        private val slow = client.newBuilder().callTimeout(0, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).build()

        /** Sends a file straight to storage, with a link that the server made. */
        internal fun put(url: String, headers: Map<String, String>, file: java.io.File) {
            val type = headers["Content-Type"]?.toMediaType()
            storage(Request.Builder().url(url).put(file.asRequestBody(type)).build()) {}
        }

        /** Reads a small file from storage. */
        fun fetch(url: String): ByteArray = storage(Request.Builder().url(url).build()) { it.bytes() }

        /** Fetches a file from storage. It is only in its place once it is whole. */
        fun fetch(url: String, to: java.io.File) {
            to.absoluteFile.parentFile.mkdirs()
            val draft = java.io.File(to.path + ".part")
            try {
                storage(Request.Builder().url(url).build()) { body -> draft.outputStream().use { body.byteStream().copyTo(it) } }
                java.nio.file.Files.move(draft.toPath(), to.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            } finally { draft.delete() }
        }

        private fun <T> storage(request: Request, read: (okhttp3.ResponseBody) -> T): T = try {
            slow.newCall(request).execute().use { if (!it.isSuccessful) throw ServerError(0, "did not work"); read(it.body) }
        } catch (e: IOException) { throw ServerError(0, "no connection") }

        fun notOurs() = ServerError(0, "not a proveit server")
        internal fun parse(text: String): JsonObject = runCatching { json.parseToJsonElement(text).jsonObject }.getOrElse { throw notOurs() }

        inline fun <reified T> read(text: String): T = decode(kotlinx.serialization.serializer<T>(), text)
        fun <T> decode(type: kotlinx.serialization.KSerializer<T>, text: String): T =
            runCatching { json.decodeFromString(type, text) }.getOrElse { throw notOurs() }

        /** Accepts what people type: "example.com" becomes https://example.com. */
        fun address(text: String): String? {
            val t = text.trim()
            if (t.isEmpty() || t.any { it.isWhitespace() }) return null
            val url: HttpUrl = (if ("://" in t) t else "https://$t").toHttpUrlOrNull() ?: return null
            return url.newBuilder().query(null).fragment(null).build().toString().trimEnd('/')
        }
    }
}
