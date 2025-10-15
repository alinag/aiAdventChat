package chat

import io.ktor.client.*
import kotlinx.coroutines.runBlocking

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
