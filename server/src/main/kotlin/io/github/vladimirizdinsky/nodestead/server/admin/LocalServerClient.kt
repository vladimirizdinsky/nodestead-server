package io.github.vladimirizdinsky.nodestead.server.admin

import io.github.vladimirizdinsky.nodestead.server.Paths
import io.github.vladimirizdinsky.nodestead.server.users.CreateInvitationRequest
import io.github.vladimirizdinsky.nodestead.server.users.InvitationResponse
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/** [InvitationClient] calling the internal endpoint of the server at [baseUrl] (loopback). */
class LocalServerClient(private val baseUrl: String) : InvitationClient {
    private val http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build()
    private val json = Json { ignoreUnknownKeys = true }

    override fun createInvitation(request: CreateInvitationRequest): InvitationResponse {
        val httpRequest = HttpRequest.newBuilder(URI.create(baseUrl + Paths.INTERNAL_INVITATIONS))
            .timeout(TIMEOUT)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json.encodeToString(request)))
            .build()
        val response = try {
            http.send(httpRequest, HttpResponse.BodyHandlers.ofString())
        } catch (e: IOException) {
            throw AdminException("The server at $baseUrl is not reachable (${e.message ?: e.javaClass.simpleName}).", e)
        }
        if (response.statusCode() != HTTP_CREATED) {
            val status = response.statusCode()
            throw AdminException("The server refused the invitation (HTTP $status). ${response.body()}".trim())
        }
        return try {
            json.decodeFromString<InvitationResponse>(response.body())
        } catch (e: SerializationException) {
            throw AdminException("Unexpected answer from the server: ${e.message}", e)
        }
    }

    private companion object {
        val TIMEOUT: Duration = Duration.ofSeconds(10)
        const val HTTP_CREATED = 201
    }
}
