package chat

import io.github.cdimascio.dotenv.dotenv

object ConfigLoader {
    fun load(): AppConfig {
        val env = runCatching { dotenv { ignoreIfMissing = true } }.getOrNull()
        fun e(key: String): String? = System.getenv(key) ?: env?.get(key)

        val apiBase = e("API_BASE_URL") ?: "https://api.openai.com"
        val apiKey = e("OPENAI_API_KEY") ?: e("LLM_API_KEY") ?: e("API_KEY")
        val model  = e("MODEL") ?: "gpt-3.5-turbo"
        val endpoint = e("ENDPOINT_PATH") ?: "/v1/chat/completions"
        val temperature = e("TEMPERATURE")?.toDoubleOrNull()
        val maxHistory = e("MAX_HISTORY")?.toIntOrNull() ?: 30

        if (apiKey.isNullOrBlank()) {
            println(
                gray(
                    """
                    [внимание] Не найден API ключ (env: OPENAI_API_KEY/LLM_API_KEY/API_KEY).
                    Можно поработать с Echo режимом: запусти с аргументом --provider=echo
                    """.trimIndent()
                )
            )
        }

        return AppConfig(
            apiBaseUrl = apiBase,
            apiKey = apiKey,
            model = model,
            endpointPath = endpoint,
            requestTemperature = temperature,
            maxHistory = maxHistory
        )
    }
}
