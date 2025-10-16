package chat

import io.ktor.client.*
import kotlinx.coroutines.runBlocking
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

private const val HELP = """
Команды:
/exit                 — выйти
/clear                — очистить контекст
/system <текст>       — задать системный промпт
/retry                — повторить последний вопрос
/save json <file>     — сохранить историю в JSON
/save md <file>       — сохранить историю в Markdown
/help                 — показать помощь

Многострочный ввод:
введите строку ровно из символов <<<, затем сообщение построчно, завершите >>>.
"""

fun main(args: Array<String>) = runBlocking {
    println("kotlin-terminal-chat-agent v1.0.0")
    val cfg = ConfigLoader.load()

    val providerName = args.firstOrNull { it.startsWith("--provider=") }
        ?.substringAfter("=") ?: if (cfg.apiKey.isNullOrBlank()) "echo" else "llm"

    val client: HttpClient? = when (providerName) {
        "llm" -> buildHttpClient()
        else -> null
    }

    val provider: ChatProvider = when (providerName) {
        "llm" -> LLMHttpProvider(client!!, cfg)
        "echo" -> EchoProvider()
        else -> {
            println(gray("[неизвестный провайдер $providerName, переключаюсь на echo]"))
            EchoProvider()
        }
    }

    val session = ChatSession(provider, cfg)
    println(gray("Провайдер: $providerName | Модель: ${cfg.model} | База: ${cfg.apiBaseUrl}${cfg.endpointPath}"))
    println(gray("Введите сообщение. /help — список команд."))

    loop@ while (true) {
        print(cyan("you> "))
        val line = readlnOrNull() ?: break
        val input = if (line.trim() == "<<<") readMultiline() else line

        when {
            input.equals("/exit", ignoreCase = true) -> break@loop
            input.equals("/help", ignoreCase = true) -> println(HELP)
            input.equals("/clear", ignoreCase = true) -> session.clear()
            input.startsWith("/system ") -> session.setSystem(input.removePrefix("/system ").trim())
            input.equals("/retry", ignoreCase = true) -> {
                runCatching { session.retryLast() }
                    .onSuccess { println(green("bot> $it")) }
                    .onFailure { println(gray("[ошибка /retry: ${it.message}]")) }
            }

            input.startsWith("/save ") -> {
                when {
                    input.startsWith("/save json ") -> {
                        val path = input.removePrefix("/save json ").trim().ifBlank { "chat.json" }
                        session.saveJson(path)
                    }

                    input.startsWith("/save md ") -> {
                        val path = input.removePrefix("/save md ").trim().ifBlank { "chat.md" }
                        session.saveMarkdown(path)
                    }

                    else -> println(gray("[уточните: /save json <file> | /save md <file>]"))
                }
            }

            input.startsWith("/json") -> {
                val query = input.removePrefix("/json").trim()
                if (query.isBlank()) {
                    println(gray("[подсказка] Использование: /json <вопрос>"))
                    continue@loop
                }

                val systemJson = """
        Вы — сервис, который отвечает только валидным JSON-объектом.
        Ключи (строго эти и только они):
        - "answer": краткий полезный ответ по-русски.
        - "category": 1–3 слова — суть вопроса.
        - "image": абсолютный URL https://...; если нет конкретного — дайте ссылку поиска картинок по теме (Google Images).
        Правила:
        - Никакого текста вне JSON; без Markdown, без комментариев.
        - Все значения — строки.
    """.trimIndent()

                // Если включён EchoProvider — сформируем JSON локально.
                if (provider is EchoProvider) {
                    val topic = query.split(Regex("\\s+")).take(2).joinToString(" ").ifBlank { "общая тема" }
                    val url = "https://www.google.com/search?tbm=isch&q=" +
                            URLEncoder.encode(topic, StandardCharsets.UTF_8)
                    val json = """{"ответ":"Эхо: ${
                        query.replace(
                            "\"",
                            "\\\""
                        )
                    }","тема вопроса в двух словах":"$topic","ссылка на изображение по теме":"$url"}"""
                    println(green("bot> $json"))
                } else {
                    val msgs = listOf(
                        Message(Role.system.name, systemJson),
                        Message(Role.user.name, query)
                    )
                    runCatching { provider.complete(msgs) }
                        .onSuccess { raw ->
                            val out = raw.trim()
                            // Если модель вдруг прислала текст вокруг JSON — вытащим первую {...}
                            val jsonOnly = Regex("\\{[\\s\\S]*\\}").find(out)?.value ?: out
                            println(green("bot> $jsonOnly"))
                        }
                        .onFailure { println(gray("[ошибка /json: ${it.message}]")) }
                }
            }

            input.isBlank() -> Unit
            else -> {
                runCatching { session.sendAndReceive(input) }
                    .onSuccess { println(green("bot> $it")) }
                    .onFailure { println(gray("[ошибка: ${it.message}]")) }
            }
        }
    }

    client?.close()
    println(gray("Пока!"))
}

private fun readMultiline(): String {
    println(gray("многострочный ввод (закончите >>>)"))
    val lines = mutableListOf<String>()
    while (true) {
        val l = readlnOrNull() ?: break
        if (l.trim() == ">>>") break
        lines += l
    }
    return lines.joinToString("\n")
}
