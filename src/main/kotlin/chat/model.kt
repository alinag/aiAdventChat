package chat

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

enum class Role { system, user, assistant }

@Serializable
data class Message(
    val role: String,
    val content: String
)

@Serializable
data class AppConfig(
    val apiBaseUrl: String,
    val apiKey: String?,
    val model: String,
    val endpointPath: String = "/v1/chat/completions",
    val requestTemperature: Double? = null,
    val maxHistory: Int = 30
)

interface ChatProvider {
    suspend fun complete(messages: List<Message>): String
}
