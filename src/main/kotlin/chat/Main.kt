package chat

import io.ktor.client.*
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.client.WebSocketClientTransport
import io.modelcontextprotocol.kotlin.sdk.client.SSEClientTransport
import io.modelcontextprotocol.kotlin.sdk.client.StdioClientTransport
import io.modelcontextprotocol.kotlin.sdk.Implementation
import kotlinx.io.asSink
import kotlinx.io.asSource
import kotlinx.io.buffered
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.sse.SSE
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject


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

    fun printUsageIfAny() {
        if (provider is LLMHttpProvider) {
            provider.lastUsage?.let {
                println(gray("[tokens: prompt=${it.prompt}, completion=${it.completion}, total=${it.total}]"))
            }
        }
    }


    val session = ChatSession(provider, cfg)

    var clarify: ClarifyState? = null

    fun askNext(state: ClarifyState) {
        println(green("bot> ${state.nextQuestion()}"))
        println(gray("[ответьте текстом; /cancel — отмена]"))
    }

    fun printSpec(d: SpecDraft) {
        println(green("bot> [Агент-1] Черновик"))
        println("- summary: ${d.summary}")
        println("- goals:")
        d.goals.forEach { println("  • $it") }
        println("- requirements:")
        d.requirements.forEach { println("  • $it") }
        if (d.risks.isNotEmpty()) {
            println("- risks:"); d.risks.forEach { println("  • $it") }
        }
        if (d.acceptance.isNotEmpty()) {
            println("- acceptance:"); d.acceptance.forEach { println("  • $it") }
        }
    }

    fun printReview(r: ReviewReport) {
        println(green("bot> [Агент-2] Проверка"))
        println("- ok: ${r.ok}  | score: ${r.score}")
        if (r.issues.isNotEmpty()) {
            println("- issues:"); r.issues.forEach { println("  • $it") }
        }
        if (r.suggestions.isNotEmpty()) {
            println("- suggestions:"); r.suggestions.forEach { println("  • $it") }
        }
    }


    println(gray("Провайдер: $providerName | Температура: ${cfg.requestTemperature} | База: ${cfg.apiBaseUrl}${cfg.endpointPath}"))
    println(green("| Температура: ${cfg.requestTemperature} |"))
    println(green("| Модель: ${cfg.model} |"))
    println(gray("Введите сообщение. /help — список команд."))

    loop@ while (true) {
        print(cyan("you> "))
        val line = readlnOrNull() ?: break
        val input = if (line.trim() == "<<<") readMultiline() else line

        if (clarify != null && !input.startsWith("/")) {
            val state = clarify!!
            val answer = input.trim()
            if (answer.isNotEmpty()) state.answers += answer

            if (state.hasNext) {
                askNext(state)
            } else {
                // Все ответы собраны — просим модель выдать финальный ответ на исходный вопрос
                val qa = state.questions.indices.joinToString("\n") { i ->
                    val q = state.questions[i]
                    val a = state.answers.getOrNull(i).orEmpty()
                    "${i + 1}) Вопрос: $q\n   Ответ: $a"
                }

                val synthesis = """
            Ты — компетентный ассистент. На основе исходного запроса и уточняющих ответов пользователя
            дай ПРЯМОЙ очень подробный финальный ответ на исходный вопрос пользователя. 
            
           Ответ: основная рекомендация/решение/разъяснение.
            
            Исходный запрос:
            "${state.topic}"

            Уточнения пользователя:
            $qa
        """.trimIndent()

                runCatching { session.sendAndReceive(synthesis) }
                    .onSuccess { println(green("bot> $it")) }
                    .onFailure { println(gray("[ошибка финализации: ${it.message}]")) }

                clarify = null
            }
            continue@loop
        }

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

            input.startsWith("/agents") -> {
                val topic = input.removePrefix("/agents").trim()
                if (topic.isBlank()) {
                    println(gray("[подсказка] Использование: /agents <тема/исходный запрос>"))
                    continue@loop
                }

                // Готовим провайдеры отдельно — можно указать разные модели для агентов
                val prov1: ChatProvider
                val prov2: ChatProvider
                if (providerName == "llm") {
                    // создаём отдельные клиенты (или переиспользуй один — как удобно)
                    val client1 = buildHttpClient()
                    val client2 = buildHttpClient()
                    val cfg1 = cfg.copy(model = (cfg.modelAgent1 ?: cfg.model))
                    val cfg2 = cfg.copy(model = (cfg.modelAgent2 ?: cfg.model))
                    prov1 = LLMHttpProvider(client1, cfg1)
                    prov2 = LLMHttpProvider(client2, cfg2)
                } else {
                    prov1 = EchoProvider()
                    prov2 = EchoProvider()
                }

                // АГЕНТ-1
                val draft: SpecDraft? = if (prov1 is EchoProvider) {
                    Agent1SpecBuilderEcho().buildOffline(topic)
                } else {
                    runCatching { Agent1SpecBuilder(prov1).build(topic) }
                        .onFailure { println(gray("[Агент-1 ошибка]: ${it.message}")) }
                        .getOrNull()
                }

                if (draft == null) continue@loop
                printSpec(draft)

                // АГЕНТ-2
                val review: ReviewReport? = if (prov2 is EchoProvider) {
                    Agent2ReviewerEcho().reviewOffline(draft)
                } else {
                    runCatching { Agent2Reviewer(prov2).review(draft) }
                        .onFailure { println(gray("[Агент-2 ошибка]: ${it.message}")) }
                        .getOrNull()
                }

                if (review != null) {
                    printReview(review)
                    // простой итог для задания: второй агент проверил работу первого
                    println(green("bot> Итог: работа первого агента ${if (review.ok) "принята" else "требует доработки"} (score=${review.score})."))
                }
            }

            input.startsWith("/mcp-tools") -> {
                val arg = input.removePrefix("/mcp-tools").trim()
                if (arg.isBlank()) {
                    println(gray("[подсказка] /mcp-tools <ws://.. | http://.. | команда_для_STDIO_сервера>"))
                    println(gray("Примеры:"))
                    println(gray("  /mcp-tools ws://localhost:8000/mcp"))
                    println(gray("  /mcp-tools http://localhost:8000/mcp"))
                    println(gray("  /mcp-tools uv run server fastmcp_quickstart stdio"))
                    continue@loop
                }
                runCatching { listMcpTools(arg) }
                    .onFailure { println(gray("[MCP ошибка] ${it.message}")) }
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

            input.startsWith("/вопрос") -> {
                val arg = input.removePrefix("/вопрос").trim()
                if (arg.isBlank()) {
                    println(gray("[подсказка] Использование: /вопрос <исходный вопрос/тема>"))
                    continue@loop
                }
                val query = arg
                if (clarify != null) {
                    println(gray("[замечание] Предыдущий опрос будет перезапущен.]"))
                    clarify = null
                }

                val instr = """
        Ты — ассистент, который сначала уточняет требования вопроса пользователя, а затем отвечает.
        Пользовательский вопрос/тема: "$query".
        Сформируй НЕ БОЛЕЕ 5 коротких уточняющих вопросов, от общих к частным.
        Ответь СТРОГО одним JSON-массивом строк: ["вопрос 1", "вопрос 2", ...].
        Никакого текста вне JSON.
    """.trimIndent()

                val reply = runCatching { session.sendAndReceive(instr) }
                    .onFailure { println(gray("[ошибка /вопрос: ${it.message}]")) }
                    .getOrNull()

                if (reply == null) continue@loop

                val questions: List<String> = runCatching {
                    val je = Json.parseToJsonElement(reply.trim())
                    je.jsonArray.map { it.jsonPrimitive.content.trim() }.filter { it.isNotBlank() }.take(5)
                }.getOrElse {
                    // Fallback: выдернем вопросы из текста
                    reply.lines()
                        .map { it.trim().trimStart('-', '*').trim() }
                        .filter { it.endsWith("?") && it.length > 2 }
                        .take(5)
                }

                if (questions.isEmpty()) {
                    println(gray("[/вопрос] Модель не вернула понятных вопросов. Исходный ответ ниже:"))
                    println(green("bot> ${reply.trim()}"))
                    continue@loop
                }

                clarify = ClarifyState(topic = query, questions = questions.toList())
                askNext(clarify!!)
            }

            input.startsWith("/mcp_weather") -> {
                val rest = input.removePrefix("/mcp_weather").trim()
                if (rest.isBlank()) {
                    println(gray("[подсказка] /weather <mcp-url> <город | lat,lon> [days] [units: metric|imperial]"))
                    println(gray("пример: /mcp_weather http://127.0.0.1:8000 Tbilisi 4 metric"))
                    continue@loop
                }

                // 1) URL MCP + остальная строка
                val sp = rest.split(Regex("\\s+"), limit = 2)
                if (sp.size < 2) {
                    println(gray("[ошибка] укажите MCP URL и местоположение"))
                    continue@loop
                }
                val url = sp[0]
                var tail = sp[1].trim()

                // 2) Считаем из хвоста units и days (если есть)
                var units: String? = null
                var days: Int? = null

                val tokens = tail.split(Regex("\\s+"))
                if (tokens.isNotEmpty()) {
                    val last = tokens.last()
                    if (last.equals("metric", true) || last.equals("imperial", true)) {
                        units = last.lowercase()
                        tail = tokens.dropLast(1).joinToString(" ")
                    }
                }
                val tokens2 = tail.split(Regex("\\s+"))
                if (tokens2.isNotEmpty()) {
                    val last2 = tokens2.last()
                    val d = last2.toIntOrNull()
                    if (d != null) {
                        days = d
                        tail = tokens2.dropLast(1).joinToString(" ")
                    }
                }

                // 3) Формируем JSON-аргументы для инструмента
                val args: JsonObject = if (tail.contains(",")) {
                    val parts = tail.split(",")
                    val lat = parts.getOrNull(0)?.trim()?.toDoubleOrNull()
                    val lon = parts.getOrNull(1)?.trim()?.toDoubleOrNull()
                    if (lat == null || lon == null) {
                        println(gray("[ошибка] координаты должны быть в формате lat,lon"))
                        continue@loop
                    }
                    buildJsonObject {
                        put("lat", JsonPrimitive(lat))
                        put("lon", JsonPrimitive(lon))
                        days?.let { put("days", JsonPrimitive(it.coerceIn(1, 7))) }
                        units?.let { put("units", JsonPrimitive(it)) }
                    }
                } else {
                    val city = tail.trim()
                    if (city.isBlank()) {
                        println(gray("[ошибка] укажите город или координаты"))
                        continue@loop
                    }
                    buildJsonObject {
                        put("city", JsonPrimitive(city))
                        days?.let { put("days", JsonPrimitive(it.coerceIn(1, 7))) }
                        units?.let { put("units", JsonPrimitive(it)) }
                    }
                }

                // 4) Вызов MCP-инструмента
                val struct: JsonObject? = try {
                    mcpCall(url, "weather_forecast", args)
                } catch (t: Throwable) {
                    println(gray("[MCP ошибка] ${t.message}"))
                    null
                }

                // 5) Красивая печать structuredContent: { meta: {..}, list: [ ... ] }
                if (struct != null) {
                    val obj = struct.jsonObject
                    val arr = obj["list"]?.jsonArray
                    if (arr != null && arr.isNotEmpty()) {
                        println(green("bot> Краткая сводка:"))
                        for (day in arr) {
                            val o = day.jsonObject
                            val date = o["date"]?.jsonPrimitive?.content ?: "—"
                            val tMin = o["t_min"]?.jsonPrimitive?.doubleOrNull
                            val tMax = o["t_max"]?.jsonPrimitive?.doubleOrNull
                            val p = o["precip_prob"]?.jsonPrimitive?.intOrNull
                            println(" • $date: ${tMin ?: "?"}..${tMax ?: "?"}°, осадки ${p ?: 0}%")
                        }
                    }
                }
            }


            input.isBlank() -> Unit
            else -> {
                val startTime = System.currentTimeMillis()
//                println(gray("timestamp: " + System.currentTimeMillis()))
                runCatching { session.sendAndReceive(input) }
                    .onSuccess {
                        println(green("bot> $it"))
                        printUsageIfAny()
                        println(gray("time: " + (System.currentTimeMillis() - startTime) + " milliseconds"))
                    }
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

suspend fun listMcpTools(conn: String) {
    val client = Client(clientInfo = Implementation(name = "kotlin-console-client", version = "1.0.0"))

    var http: HttpClient? = null
    var proc: Process? = null

    val transport = when {
        // ws(s)://  -> WebSocket
        conn.startsWith("ws://", ignoreCase = true) || conn.startsWith("wss://", ignoreCase = true) -> {
            http = HttpClient(CIO) { install(WebSockets) }
            WebSocketClientTransport(http, conn) // (client, urlString)
        }

        // http(s):// -> SSE
        conn.startsWith("http://", ignoreCase = true) || conn.startsWith("https://", ignoreCase = true) -> {
            http = HttpClient(CIO) { install(SSE) }
            SSEClientTransport(http, conn) // (client, urlString)
        }

        else -> {
            // STDIO: запускаем локальный MCP-сервер как процесс
            val cmd = Regex("\\s+").split(conn).filter { it.isNotBlank() }
            proc = ProcessBuilder(cmd).redirectErrorStream(true).start()
            // позиционные параметры: input, output (при необходимости — ещё и charset)
            StdioClientTransport(proc.inputStream.asSource().buffered(), proc.outputStream.asSink().buffered())
        }
    }

    try {
        client.connect(transport)
        val tools = client.listTools().tools
        if (tools.isEmpty()) {
            println(gray("[MCP] Инструментов не найдено"))
        } else {
            println(green("bot> Доступные инструменты (${tools.size}):"))
            tools.forEach { t ->
                val desc = t.description?.let { " — $it" } ?: ""
                println(" • ${t.name}$desc")
            }
        }
    } finally {
        client.close()
        http?.close()
        proc?.destroy()
    }
}

suspend fun mcpCall(url: String, tool: String, args: JsonObject): JsonObject? {
    val client = Client(clientInfo = Implementation("kotlin-console-client","1.0.0"))
    var http: HttpClient? = null
    var proc: Process? = null

    val transport = when {
        url.startsWith("ws://", true) || url.startsWith("wss://", true) -> {
            http = HttpClient(CIO) { install(WebSockets) }
            WebSocketClientTransport(http!!, url)
        }
        url.startsWith("http://", true) || url.startsWith("https://", true) -> {
            http = HttpClient(CIO) { install(SSE) }
            SSEClientTransport(http!!, url)
        }
        else -> {
            val cmd = Regex("\\s+").split(url).filter { it.isNotBlank() }
            proc = ProcessBuilder(cmd).redirectErrorStream(true).start()
            val inSrc = proc!!.inputStream.asSource().buffered()
            val outSnk = proc!!.outputStream.asSink().buffered()
            StdioClientTransport(inSrc, outSnk)
        }
    }

    return try {
        client.connect(transport)
        val res = client.callTool(tool, args)
        // печать человеко-понятного ответа
        val text = res?.content?.filterIsInstance<io.modelcontextprotocol.kotlin.sdk.TextContent>()?.firstOrNull()?.text
        val struct = res?.structuredContent
        if (!text.isNullOrBlank()) println(green("bot> $text"))
        if (struct != null) println(gray(struct.toString()))
        struct
    } finally {
        client.close(); http?.close(); proc?.destroy()
    }
}
