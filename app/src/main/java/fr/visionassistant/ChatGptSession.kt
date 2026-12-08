package fr.visionassistant

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.math.BigInteger
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.RSAPublicKeySpec
import java.util.UUID
import java.util.concurrent.TimeUnit

internal class ChatGptSession(private val context: Context) {
    private val storage by lazy { ApiKeyManager(context, "LVision.ChatGPT", "chatgpt-session") }
    private val mutex = Mutex()
    private val http = OkHttpClient.Builder()
        .callTimeout(30, TimeUnit.SECONDS)
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()

    suspend fun connected(): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock { profile()?.has("access_token") == true }
    }

    suspend fun signIn(
        openBrowser: (Uri) -> Unit,
        awaitAppReturn: suspend () -> Unit
    ): String = withContext(Dispatchers.IO) {
        mutex.withLock {
            val existing = step("Impossible de lire la session locale ChatGPT.") { profile() }
            val client = existing?.getString("client_id")
            val prefs = context.getSharedPreferences("chatgpt-host", Context.MODE_PRIVATE)
            val hostId = prefs.getString("id", null) ?: "urn:uuid:${UUID.randomUUID()}".also {
                check(prefs.edit().putString("id", it).commit())
            }
            val nonce = randomValue()
            val state = randomValue()
            val verifier = randomValue()
            val challenge = encode(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
            val (callback, redirect) = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { listener ->
                val redirect = "http://127.0.0.1:${listener.localPort}/auth/callback"
                val auth = Uri.parse("$ISSUER/api/accounts/authorize").buildUpon()
                    .appendQueryParameter("client_id", client ?: "dynamic_agent_client")
                    .appendQueryParameter("ext_agent_host_id", hostId)
                    .appendQueryParameter("response_type", "code")
                    .appendQueryParameter("redirect_uri", redirect)
                    .appendQueryParameter("scope", "openid profile email offline_access resource.invoke $PLAN_SCOPE")
                    .appendQueryParameter("resource", RESOURCE)
                    .appendQueryParameter("state", state)
                    .appendQueryParameter("nonce", nonce)
                    .appendQueryParameter("code_challenge", challenge)
                    .appendQueryParameter("code_challenge_method", "S256")
                if (client == null) auth.appendQueryParameter("agent_name_hint", "LVision")
                step("Impossible d’ouvrir le navigateur pour ChatGPT.") {
                    withContext(Dispatchers.Main) { openBrowser(auth.build()) }
                }
                awaitCallback(listener, redirect, state) to redirect
            }
            if (callback.getQueryParameter("error") != null) {
                throw AiRequestException("ChatGPT n’a pas accordé l’autorisation. Vérifie le compte et l’accès au forfait.")
            }
            val returned = callback.getQueryParameter("client_id")
            val issued = returned ?: client
            if (issued.isNullOrBlank() || issued == "dynamic_agent_client" ||
                (client != null && issued != client)
            ) throw AiRequestException("Inscription ChatGPT incomplète.")
            val code = callback.getQueryParameter("code")
                ?: throw AiRequestException("Autorisation ChatGPT refusée ou annulée.")

            // Chrome can still be in the foreground when its loopback request arrives.
            awaitAppReturn()
            val tokens = step("Échange d’autorisation ChatGPT impossible sur ce Pixel.") {
                tokenRequest(
                    "grant_type" to "authorization_code", "client_id" to issued,
                    "code" to code, "code_verifier" to verifier, "redirect_uri" to redirect
                ).put("client_id", issued)
            }
            val id = step("OpenAI a répondu, mais LVision n’a pas pu vérifier l’identité du compte.") {
                validateIdentity(tokens.getString("id_token"), tokens.getString("client_id"), nonce)
            }
            val subject = id.getString("sub")
            if (existing != null && existing.getString("subject") != subject) {
                throw AiRequestException("Le compte choisi ne correspond pas à cette inscription LVision.")
            }
            validateGrant(tokens)
            tokens.put("subject", subject)
            tokens.put("expires_at", System.currentTimeMillis() + 1000L * tokens.getLong("expires_in"))
            step("Autorisation reçue, mais la session n’a pas pu être enregistrée sur le Pixel.") {
                storage.save(tokens.toString())
            }
            id.optString("email").ifBlank { "Compte ChatGPT connecté" }
        }
    }

    suspend fun credential(): ChatGptCredential? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val saved = profile()?.takeIf { it.has("access_token") } ?: return@withLock null
            val tokens = if (saved.getLong("expires_at") > System.currentTimeMillis() + 60_000) saved else {
                val fresh = tokenRequest(
                    "grant_type" to "refresh_token",
                    "client_id" to saved.getString("client_id"),
                    "refresh_token" to saved.getString("refresh_token")
                )
                for (field in listOf("access_token", "refresh_token", "scope", "token_type")) {
                    if (fresh.has(field)) saved.put(field, fresh.getString(field))
                }
                saved.put("expires_at", System.currentTimeMillis() + 1000L * fresh.getLong("expires_in"))
                validateGrant(saved)
                storage.save(saved.toString())
                saved
            }
            val access = tokens.getString("access_token")
            val model = tokens.optString("model").ifBlank {
                val catalog = requestJson(
                    Request.Builder().url("$RESOURCE/models").header("Authorization", "Bearer $access").build()
                )
                val models = catalog.optJSONArray("models") ?: catalog.optJSONArray("data")
                    ?: throw AiRequestException("Session connectée, mais le catalogue ChatGPT est indisponible.")
                val available = List(models.length()) { models.optJSONObject(it) }
                    .filterNotNull()
                    .filter { it.optString("visibility", "list") == "list" }
                    .map { it.optString("slug").ifBlank { it.optString("id") } }
                listOf("gpt-5.4-mini", "gpt-6.2-sol", "gpt-6.2-astra", "gpt-6.1-sol")
                    .firstOrNull { it in available }
                    ?.also { tokens.put("model", it); storage.save(tokens.toString()) }
                    ?: throw AiRequestException("Aucun modèle vision reconnu dans ce forfait ChatGPT.")
            }
            ChatGptCredential(access, model)
        }
    }

    suspend fun signOut(): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val saved = profile() ?: return@withLock true
            val revoked = runCatching {
                val discovery = requestJson(Request.Builder().url("$ISSUER/.well-known/openid-configuration").build())
                val endpoint = Uri.parse(discovery.getString("revocation_endpoint"))
                check(endpoint.scheme == "https" && endpoint.host == "auth.openai.com")
                val form = FormBody.Builder().add("token", saved.getString("refresh_token"))
                    .add("token_type_hint", "refresh_token").add("client_id", saved.getString("client_id"))
                http.newCall(Request.Builder().url(endpoint.toString()).post(form.build()).build())
                    .execute().use { it.isSuccessful }
            }.getOrDefault(false)
            storage.save(JSONObject().put("client_id", saved.getString("client_id"))
                .put("subject", saved.getString("subject")).toString())
            revoked
        }
    }

    private inline fun <T> step(message: String, action: () -> T): T = try {
        action()
    } catch (error: CancellationException) {
        throw error
    } catch (error: AiRequestException) {
        throw error
    } catch (_: Exception) {
        throw AiRequestException(message)
    }

    private fun profile(): JSONObject? = storage.read()?.let(::JSONObject)

    private suspend fun awaitCallback(listener: ServerSocket, redirect: String, state: String): Uri {
        listener.soTimeout = 500
        val deadline = SystemClock.elapsedRealtime() + 180_000
        while (SystemClock.elapsedRealtime() < deadline) {
            currentCoroutineContext().ensureActive()
            val socket = try { listener.accept() } catch (_: SocketTimeoutException) { continue }
            socket.use {
                it.soTimeout = 1_000
                val line = try {
                    val source = it.getInputStream().buffered()
                    val receivedBy = SystemClock.elapsedRealtime() + 2_000
                    fun readLine(): String? {
                        val line = StringBuilder()
                        while (line.length < 8_192 && SystemClock.elapsedRealtime() < receivedBy) {
                            when (val byte = source.read()) {
                                -1 -> return null
                                10 -> return line.toString().trimEnd('\r')
                                else -> line.append(byte.toChar())
                            }
                        }
                        return null
                    }
                    val requestLine = readLine() ?: return@use
                    var headersComplete = false
                    repeat(64) {
                        if (!headersComplete && (readLine() ?: return@use).isEmpty()) {
                            headersComplete = true
                        }
                    }
                    if (!headersComplete) return@use
                    requestLine
                } catch (_: IOException) { return@use }
                val request = line.trimEnd().split(' ')
                val path = request.getOrNull(1).orEmpty()
                val callback = Uri.parse(redirect.substringBefore("/auth/callback") + path)
                val accepted = request.firstOrNull() == "GET" && callback.path == "/auth/callback" &&
                    callback.getQueryParameter("state") == state
                val response = if (accepted) "200 OK" else "400 Bad Request"
                val message = if (accepted) "Retourne dans LVision pour voir le resultat." else "Requete invalide."
                val bytes = message.toByteArray()
                runCatching {
                    it.getOutputStream().write(
                        ("HTTP/1.1 $response\r\nContent-Type: text/plain; charset=utf-8\r\n" +
                            "Content-Length: ${bytes.size}\r\nCache-Control: no-store\r\n" +
                            "Referrer-Policy: no-referrer\r\nConnection: close\r\n\r\n").toByteArray() + bytes
                    )
                }
                if (accepted) return callback
            }
        }
        throw AiRequestException("La connexion ChatGPT a expiré. Réessaie.")
    }

    private fun tokenRequest(vararg fields: Pair<String, String>): JSONObject {
        val form = FormBody.Builder().add("resource", RESOURCE)
        fields.forEach { (name, value) -> form.add(name, value) }
        return requestJson(Request.Builder().url("$ISSUER/api/accounts/oauth/token").post(form.build()).build())
    }

    private fun requestJson(request: Request): JSONObject {
        val jsonRequest = request.newBuilder().header("Accept", "application/json").build()
        try {
            return http.newCall(jsonRequest).execute().use { response ->
                if (!response.isSuccessful) {
                    val error = runCatching {
                        val body = JSONObject(response.peekBody(4096).string())
                        body.optJSONObject("error")?.optString("code") ?: body.optString("error")
                    }.getOrNull()
                    val reason = when (error) {
                        "invalid_grant" -> "Le code d’autorisation a expiré ou a déjà été utilisé. Relance la connexion."
                        "invalid_client" -> "OpenAI a refusé l’inscription de LVision. Relance la connexion."
                        "access_denied" -> "L’accès au forfait ChatGPT a été refusé."
                        else -> "OpenAI a refusé la connexion (HTTP ${response.code})."
                    }
                    throw AiRequestException(reason)
                }

                val payload = response.body?.string().orEmpty()
                try {
                    JSONObject(payload)
                } catch (_: org.json.JSONException) {
                    throw AiRequestException(
                        if (payload.isBlank()) "OpenAI a renvoyé une réponse vide (HTTP ${response.code})."
                        else "La réponse reçue n’est pas du JSON (HTTP ${response.code}). Vérifie le VPN ou le portail Wi-Fi."
                    )
                }
            }
        } catch (error: AiRequestException) {
            throw error
        } catch (_: java.net.UnknownHostException) {
            throw AiRequestException("Le Pixel ne trouve pas le serveur OpenAI (DNS). Essaie la 4G ou un autre Wi-Fi.")
        } catch (_: javax.net.ssl.SSLException) {
            throw AiRequestException("La connexion sécurisée à OpenAI a échoué (TLS). Vérifie la date du Pixel et le VPN.")
        } catch (_: java.io.InterruptedIOException) {
            throw AiRequestException("OpenAI n’a pas répondu à temps. Réessaie sur le Wi-Fi ou la 4G.")
        } catch (_: IOException) {
            throw AiRequestException("La connexion du Pixel à OpenAI a été interrompue. Essaie un autre réseau.")
        }
    }

    private fun validateGrant(tokens: JSONObject) {
        if (PLAN_SCOPE !in tokens.optString("scope").split(' ') ||
            !tokens.optString("token_type").equals("Bearer", ignoreCase = true) ||
            tokens.optString("access_token").isBlank() || tokens.optString("refresh_token").isBlank()
        ) throw AiRequestException("L’utilisation du forfait ChatGPT n’a pas été autorisée.")
    }

    private fun validateIdentity(token: String, client: String, nonce: String): JSONObject {
        val parts = token.split('.')
        check(parts.size == 3)
        val header = JSONObject(decode(parts[0]).toString(Charsets.UTF_8))
        check(header.getString("alg") == "RS256")
        val keys = requestJson(Request.Builder().url("$ISSUER/.well-known/jwks.json").build()).getJSONArray("keys")
        val jwk = (0 until keys.length()).map(keys::getJSONObject).first {
            it.optString("kid") == header.getString("kid") && it.optString("kty") == "RSA"
        }
        val publicKey = KeyFactory.getInstance("RSA").generatePublic(
            RSAPublicKeySpec(BigInteger(1, decode(jwk.getString("n"))), BigInteger(1, decode(jwk.getString("e"))))
        )
        check(Signature.getInstance("SHA256withRSA").run {
            initVerify(publicKey)
            update("${parts[0]}.${parts[1]}".toByteArray(Charsets.US_ASCII))
            verify(decode(parts[2]))
        })
        val claims = JSONObject(decode(parts[1]).toString(Charsets.UTF_8))
        val audience = claims.get("aud")
        val correctAudience = when (audience) {
            is String -> audience == client
            is JSONArray -> (0 until audience.length()).any { audience.optString(it) == client } &&
                (audience.length() == 1 || claims.optString("azp") == client)
            else -> false
        }
        check(correctAudience && claims.getString("iss") == ISSUER && claims.getString("nonce") == nonce)
        check(claims.getLong("exp") > System.currentTimeMillis() / 1000 && claims.getString("sub").isNotBlank())
        return claims
    }

    private fun randomValue() = encode(ByteArray(32).also(SecureRandom()::nextBytes))
    private fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    private fun decode(value: String) = Base64.decode(value, Base64.URL_SAFE)

    private companion object {
        const val ISSUER = "https://auth.openai.com"
        const val RESOURCE = "https://api.openai.com/v1"
        const val PLAN_SCOPE = "chatgpt.tokens.use.direct"
    }
}

internal class ChatGptCredential(val token: String, val model: String)
