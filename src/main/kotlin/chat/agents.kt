package chat

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

/** ===== МОДЕЛИ ДАННЫХ (то, что «пишет» Агент-1 и «читает» Агент-2) ===== */

@Serializable
data class SpecDraft(
    val summary: String,                 // краткое описание
    val goals: List<String>,             // цели
    val requirements: List<String>,      // основные требования
    val risks: List<String> = emptyList(),
    val acceptance: List<String> = emptyList() // критерии приёмки (необязательно)
)

@Serializable
data class ReviewReport(
    val ok: Boolean,                     // прошёл ли чек
    val score: Int,                      // 0..100
    val issues: List<String>,            // найденные проблемы/недочёты
    val suggestions: List<String>        // рекомендации, как улучшить
)

/** ===== АГЕНТ-1: готовит SpecDraft по исходной теме ===== */

open class Agent1SpecBuilder(private val provider: ChatProvider) {

    suspend fun build(topic: String): SpecDraft {
        // Инструкция — строго JSON
        val sys = """
            Ты — системный аналитик. Сформируй краткий черновик требований по теме пользователя.
            Верни СТРОГО валидный JSON-объект со следующими ключами:
            - "summary": строка (краткое описание)
            - "goals": массив строк
            - "requirements": массив строк
            - "risks": массив строк
            - "acceptance": массив строк
            Никакого текста вне JSON.
        """.trimIndent()

        val out = provider.complete(
            listOf(
                Message(Role.system.name, sys),
                Message(Role.user.name, topic)
            )
        ).trim()

        // Попробуем выделить { ... } на случай, если модель болтлива
        val jsonText = Regex("\\{[\\s\\S]*\\}").find(out)?.value ?: out
        return Json { ignoreUnknownKeys = true }.decodeFromString(SpecDraft.serializer(), jsonText)
    }
}

/** ===== АГЕНТ-2: проверяет SpecDraft и выдаёт ReviewReport ===== */

open class Agent2Reviewer(private val provider: ChatProvider) {

    suspend fun review(draft: SpecDraft): ReviewReport {
        val sys = """
            Ты — ревьюер требований. Проверь полноту и качество черновика.
            Верни СТРОГО валидный JSON с ключами:
            - "ok": boolean
            - "score": number 0..100
            - "issues": string[] — конкретные замечания
            - "suggestions": string[] — как улучшить
            Никакого текста вне JSON.
        """.trimIndent()

        val draftJson = Json.encodeToString(SpecDraft.serializer(), draft)
        val out = provider.complete(
            listOf(
                Message(Role.system.name, sys),
                Message(Role.user.name, "Черновик для проверки:\n$draftJson")
            )
        ).trim()

        val jsonText = Regex("\\{[\\s\\S]*\\}").find(out)?.value ?: out
        return Json { ignoreUnknownKeys = true }.decodeFromString(ReviewReport.serializer(), jsonText)
    }
}

/** ===== Эхо-версии для оффлайна/без ключа ===== */

class Agent1SpecBuilderEcho : Agent1SpecBuilder(EchoProvider()) {
    // Переопределять не нужно — EchoProvider вернёт "Эхо: ..." и парсинг упадёт.
    // Поэтому дадим безопасный build(...) без LLM:
    suspend fun buildOffline(topic: String): SpecDraft = SpecDraft(
        summary = "Черновик по теме: $topic",
        goals = listOf("Сформулировать минимальные цели", "Собрать базовые требования"),
        requirements = listOf("Консольный чат отвечает на вопросы", "Логи и сохранение истории"),
        risks = listOf("Недостаточно уточнений", "Внешние API могут быть недоступны"),
        acceptance = listOf("Чат запускается", "Ответ на вопрос корректен")
    )
}

class Agent2ReviewerEcho : Agent2Reviewer(EchoProvider()) {
    suspend fun reviewOffline(draft: SpecDraft): ReviewReport = ReviewReport(
        ok = true,
        score = 70,
        issues = listOf("Формулировки общие", "Не хватает нефункциональных требований"),
        suggestions = listOf("Уточнить ограничения", "Добавить критерии приёмки по метрикам")
    )
}
