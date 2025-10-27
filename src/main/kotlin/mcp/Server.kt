package mcp

import io.ktor.server.application.*
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.routing.*
import io.ktor.server.sse.*
import io.ktor.server.response.*

import io.modelcontextprotocol.kotlin.sdk.*
import io.modelcontextprotocol.kotlin.sdk.server.*

import kotlinx.serialization.json.*

fun Application.module() {
    install(SSE) // нужен для SSE-транспорта

    routing {
        // MCP живёт здесь → базовый путь /mcp
        route("mcp") {
            mcp {
                Server(
                    serverInfo = Implementation("kotlin-mcp-server", "1.0.0"),
                    options = ServerOptions(
                        capabilities = ServerCapabilities(
                            tools = ServerCapabilities.Tools(listChanged = true)
                        )
                    )
                ) { "Demo MCP server" }
                    .apply {
                        // ---- инструменты ----
                        addTool(
                            name = "echo",
                            description = "Echoes the provided text",
                            inputSchema = Tool.Input(
                                properties = buildJsonObject {
                                    put("text", buildJsonObject { put("type", "string") })
                                },
                                required = listOf("text")
                            )
                        ) { req ->
                            val text = req.arguments["text"]?.jsonPrimitive?.content.orEmpty()
                            CallToolResult(
                                content = listOf(TextContent(text)),
                                structuredContent = buildJsonObject { put("echo", JsonPrimitive(text)) }
                            )
                        }

                        addTool(
                            name = "add",
                            description = "Add two numbers",
                            inputSchema = Tool.Input(
                                properties = buildJsonObject {
                                    put("a", buildJsonObject { put("type", "number") })
                                    put("b", buildJsonObject { put("type", "number") })
                                },
                                required = listOf("a", "b")
                            )
                        ) { req ->
                            val a = req.arguments["a"]?.jsonPrimitive?.doubleOrNull
                            val b = req.arguments["b"]?.jsonPrimitive?.doubleOrNull
                            if (a == null || b == null) {
                                return@addTool CallToolResult(content = listOf(TextContent("Both 'a' and 'b' are required numbers")))
                            }
                            val sum = a + b
                            CallToolResult(
                                content = listOf(TextContent("sum=$sum")),
                                structuredContent = buildJsonObject { put("sum", JsonPrimitive(sum)) }
                            )
                        }
                        // ---------------------
                    }
            }
        }

        // для быстрой проверки
        get("/health") { call.respondText("OK") }
    }
}

fun main() {
    embeddedServer(Netty, host = "127.0.0.1", port = 8000, module = Application::module).start(wait = true)
}
