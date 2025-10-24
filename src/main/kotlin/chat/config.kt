package chat

import io.github.cdimascio.dotenv.dotenv

object ConfigLoader {
    fun load(): AppConfig {
        val env = runCatching { dotenv { ignoreIfMissing = true } }.getOrNull()
        fun e(key: String): String? = System.getenv(key) ?: env?.get(key)

        val apiBase = e("API_BASE_URL") ?: "https://api.openai.com"
        val apiKey  = e("OPENAI_API_KEY") ?: e("LLM_API_KEY") ?: e("API_KEY")
        val model   = e("MODEL") ?: "gpt-3.5-turbo"
        val endpoint = e("ENDPOINT_PATH") ?: "/v1/chat/completions"
        val temperature = e("TEMPERATURE")?.toDoubleOrNull()
        val maxHistory = e("MAX_HISTORY")?.toIntOrNull() ?: 30

        // 👇 читаем отдельные модели (необязательно)
        val m1 = e("MODEL_AGENT1")
        val m2 = e("MODEL_AGENT2")

        if (apiKey.isNullOrBlank()) {
            println(gray("[внимание] Не найден API ключ. Можно использовать Echo режим (--provider=echo)."))
        }

        return AppConfig(
            apiBaseUrl = apiBase,
            apiKey = apiKey,
            model = model,
            endpointPath = endpoint,
            requestTemperature = temperature,
            maxHistory = maxHistory,
            modelAgent1 = m1,
            modelAgent2 = m2
        )
    }
}
