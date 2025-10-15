package chat

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

class ChatSession(
    private val provider: ChatProvider,
    private val config: AppConfig
) {
    private val history: MutableList<Message> = mutableListOf()
    private var systemPrompt: String? = "Ты — доброжелательный помощник в терминале. Отвечай кратко и по делу."
    private var lastUserMessage: String? = null

    fun clear() {
        history.clear()
        lastUserMessage = null
        println(gray("[контекст очищен]"))
    }

    fun setSystem(prompt: String) {
        systemPrompt = prompt.ifBlank { null }
        println(gray("[system prompt обновлён]"))
    }

    fun printHistoryMarkdown() {
        println("---- История ----")
        history.forEach {
            val prefix = when (it.role) {
                Role.user.name -> "### you"
                Role.assistant.name -> "### bot"
                else -> "### system"
            }
            println("$prefix\n${it.content}\n")
        }
        println("-----------------")
    }

    private fun buildMessagesForRequest(): List<Message> {
        val msgs = mutableListOf<Message>()
        systemPrompt?.let { msgs += Message(Role.system.name, it) }
        msgs += history
        val startIdx = (msgs.size - config.maxHistory).coerceAtLeast(0)
        return msgs.drop(startIdx)
    }

    suspend fun sendAndReceive(userText: String): String {
        val trimmed = userText.trim()
        require(trimmed.isNotEmpty())
        lastUserMessage = trimmed
        history += Message(Role.user.name, trimmed)

        val reply = provider.complete(buildMessagesForRequest())
        history += Message(Role.assistant.name, reply)
        return reply
    }

    /** Повторяем последний запрос пользователя, не меняя текст */
    suspend fun retryLast(): String {
        val last = lastUserMessage ?: error("нет последнего сообщения для /retry")
        // удалим предыдущий ответ ассистента (если он был)
        if (history.isNotEmpty() && history.last().role == Role.assistant.name) {
            history.removeLast()
        }
        val reply = provider.complete(buildMessagesForRequest())
        history += Message(Role.assistant.name, reply)
        return reply
    }

    fun saveJson(path: String) {
        val out = mutableListOf<Message>()
        systemPrompt?.let { out += Message(Role.system.name, it) }
        out += history
        val text = Json { prettyPrint = true }.encodeToString(out)
        File(path).writeText(text)
        println(gray("[история сохранена в $path]"))
    }

    fun saveMarkdown(path: String) {
        val dt = LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
        val sb = StringBuilder("# Chat transcript ($dt)\n\n")
        systemPrompt?.let { sb.append("### system\n$it\n\n") }
        history.forEach { msg ->
            val who = when (msg.role) {
                Role.user.name -> "you"
                Role.assistant.name -> "bot"
                else -> "system"
            }
            sb.append("### $who\n${msg.content}\n\n")
        }
        File(path).writeText(sb.toString())
        println(gray("[история сохранена в $path]"))
    }
}

fun gray(s: String) = "\u001B[90m$s\u001B[0m"
fun cyan(s: String) = "\u001B[36m$s\u001B[0m"
fun green(s: String) = "\u001B[32m$s\u001B[0m"
