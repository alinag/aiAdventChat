package chat

import io.ktor.client.*
import io.ktor.client.call.body
import io.ktor.client.plugins.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.plugins.logging.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.delay
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

class EchoProvider : ChatProvider {
    override suspend fun complete(messages: List<Message>): String {
        val last = messages.lastOrNull { it.role == Role.user.name }?.content ?: "..."
        return "Эхо: $last"
    }
}

class LLMHttpProvider(
    private val client: HttpClient,
    private val config: AppConfig
) : ChatProvider {

    // последняя статистика токенов (для чтения из Main.kt)
    var lastUsage: TokenUsage? = null
        private set

    @Serializable
    private data class ChatCompletionRequest(
        val model: String,
        val messages: List<Message>,
        val temperature: Double? = null,
        val stream: Boolean = false
    )

    @Serializable
    private data class ChatCompletionResponse(
        val id: String? = null,
        @SerialName("object") val objectType: String? = null,
        val created: Long? = null,
        val choices: List<Choice> = emptyList(),
        val usage: Usage? = null,                 // 👈 добавили
        val error: ApiError? = null
    ) {
        @Serializable data class Choice(
            val index: Int,
            val message: Message? = null,
            val finish_reason: String? = null
        )
        @Serializable data class ApiError(val message: String? = null, val type: String? = null)

        // поле usage из API (OpenAI-/Groq-/OpenRouter-совместимое)
        @Serializable
        data class Usage(
            @SerialName("prompt_tokens") val promptTokens: Int = 0,
            @SerialName("completion_tokens") val completionTokens: Int = 0,
            @SerialName("total_tokens") val totalTokens: Int = 0
        )
    }

    override suspend fun complete(messages: List<Message>): String {
        return retry(times = 3, baseDelayMs = 300) {
            val url = config.apiBaseUrl.trimEnd('/') + config.endpointPath
            val request = ChatCompletionRequest(config.model, messages, config.requestTemperature, false)
            val resp: HttpResponse = client.post(url) {
                contentType(ContentType.Application.Json)
                accept(ContentType.Application.Json)
                setBody(request)
                config.apiKey?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            }

            if (!resp.status.isSuccess()) {
                val bodyText = runCatching { resp.bodyAsText() }.getOrElse { "<no body>" }
                throw ResponseException(resp, "HTTP ${resp.status.value}: $bodyText")
            }

            val parsed: ChatCompletionResponse = resp.body()

            // 👇 запоминаем usage (если провайдер его вернул)
            lastUsage = parsed.usage?.let {
                TokenUsage(
                    prompt = it.promptTokens,
                    completion = it.completionTokens,
                    total = it.totalTokens
                )
            }

            parsed.error?.message?.let { throw RuntimeException("API error: $it") }

            parsed.choices.firstOrNull()?.message?.content
                ?: throw IllegalStateException("Пустой ответ модели")
        }
    }
}

data class TokenUsage(val prompt: Int, val completion: Int, val total: Int)

private suspend fun <T> retry(times: Int, baseDelayMs: Long, block: suspend () -> T): T {
    var attempt = 0
    var lastError: Throwable? = null
    while (attempt < times) {
        try {
            return block()
        } catch (t: Throwable) {
            lastError = t
            val delayMs = baseDelayMs * (1L shl attempt)
            delay(delayMs)
            attempt++
        }
    }
    throw lastError ?: RuntimeException("Unknown error")
}

fun buildHttpClient(): HttpClient =
    HttpClient {
        install(ContentNegotiation) {
            json(
                Json {
                    encodeDefaults = true
                    ignoreUnknownKeys = true
                    prettyPrint = false
                }
            )
        }
        install(Logging) {
            level = LogLevel.NONE // Поменяй на BODY для отладки
        }
        install(HttpTimeout) {
            requestTimeoutMillis = 30_000
            connectTimeoutMillis = 10_000
            socketTimeoutMillis = 30_000
        }
        expectSuccess = false
    }
