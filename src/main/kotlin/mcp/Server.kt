package mcp

import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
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

                        // ======= weather_forecast (Open-Meteo, без ключей) =======
                        addTool(
                            name = "weather_forecast",
                            description = "Прогноз погоды на N дней. Параметры: city ИЛИ (lat, lon), days (1..7), units=metric|imperial",
                            inputSchema = Tool.Input(
                                properties = buildJsonObject {
                                    put("city", buildJsonObject { put("type", "string"); put("description", "Название города, напр. Tbilisi") })
                                    put("lat", buildJsonObject { put("type", "number"); put("description", "Широта") })
                                    put("lon", buildJsonObject { put("type", "number"); put("description", "Долгота") })
                                    put("days", buildJsonObject { put("type", "number"); put("description", "1..7"); put("default", 3) })
                                    put("units", buildJsonObject { put("type", "string"); put("enum", buildJsonArray { add("metric"); add("imperial") }); put("default", "metric") })
                                },
                                required = emptyList()
                            )
                        ) { req ->
                            // импорты сверху файла (если их нет):
                            // import io.ktor.client.*
                            // import io.ktor.client.engine.cio.*
                            // import io.ktor.client.request.*
                            // import io.ktor.http.*
                            // import io.ktor.client.statement.*
                            val http = io.ktor.client.HttpClient(io.ktor.client.engine.cio.CIO)

                            suspend fun geocode(city: String): Pair<Double, Double>? = runCatching {
                                val r = http.get("https://geocoding-api.open-meteo.com/v1/search") {
                                    parameter("name", city); parameter("count", 1); parameter("language", "ru")
                                }.bodyAsText()
                                val je = Json.parseToJsonElement(r).jsonObject
                                val first = je["results"]?.jsonArray?.firstOrNull()?.jsonObject ?: return@runCatching null
                                first["latitude"]!!.jsonPrimitive.double to first["longitude"]!!.jsonPrimitive.double
                            }.getOrNull()

                            val days = (req.arguments["days"]?.jsonPrimitive?.intOrNull ?: 3).coerceIn(1, 7)
                            val units = req.arguments["units"]?.jsonPrimitive?.content?.lowercase() ?: "metric"

                            val lat = req.arguments["lat"]?.jsonPrimitive?.doubleOrNull
                            val lon = req.arguments["lon"]?.jsonPrimitive?.doubleOrNull
                            val city = req.arguments["city"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }

                            val coords = when {
                                lat != null && lon != null -> lat to lon
                                !city.isNullOrBlank() -> geocode(city)
                                else -> null
                            }

                            if (coords == null) {
                                return@addTool CallToolResult(
                                    content = listOf(TextContent("Укажите city ИЛИ lat+lon")),
                                    structuredContent = null
                                )
                            }

                            val (la, lo) = coords
                            val tempUnit = if (units == "imperial") "fahrenheit" else "celsius"
                            val url = "https://api.open-meteo.com/v1/forecast"

                            val text = runCatching {
                                val resp = http.get(url) {
                                    parameter("latitude", la)
                                    parameter("longitude", lo)
                                    parameter("daily", "temperature_2m_max,temperature_2m_min,precipitation_probability_max")
                                    parameter("timezone", "auto")
                                    parameter("forecast_days", days)
                                    parameter("temperature_unit", tempUnit)
                                }.bodyAsText()

                                val j = Json.parseToJsonElement(resp).jsonObject
                                val d = j["daily"]!!.jsonObject
                                val dates = d["time"]!!.jsonArray.map { it.jsonPrimitive.content }
                                val tMax = d["temperature_2m_max"]!!.jsonArray.map { it.jsonPrimitive.double }
                                val tMin = d["temperature_2m_min"]!!.jsonArray.map { it.jsonPrimitive.double }
                                val pPr  = d["precipitation_probability_max"]!!.jsonArray.map { it.jsonPrimitive.int }

                                val items = buildJsonArray {
                                    for (i in dates.indices) add(
                                        buildJsonObject {
                                            put("date", JsonPrimitive(dates[i]))
                                            put("t_max", JsonPrimitive(tMax[i]))
                                            put("t_min", JsonPrimitive(tMin[i]))
                                            put("precip_prob", JsonPrimitive(pPr[i]))
                                        }
                                    )
                                }

                                val human = buildString {
                                    appendLine("Прогноз на $days дн. (${city ?: "${"%.4f".format(la)},${"%.4f".format(lo)}"}, $units)")
                                    for (i in dates.indices) appendLine("${dates[i]}: ${tMin[i]}..${tMax[i]}°, осадки ${pPr[i]}%")
                                }

// 👇 оборачиваем массив в объект
                                val payload = buildJsonObject {
                                    put("meta", buildJsonObject {
                                        if (city != null) put("city", JsonPrimitive(city))
                                        put("lat", JsonPrimitive(la))
                                        put("lon", JsonPrimitive(lo))
                                        put("days", JsonPrimitive(days))
                                        put("units", JsonPrimitive(units))
                                    })
                                    put("list", items)
                                }

                                CallToolResult(
                                    content = listOf(TextContent(human.trim())),
                                    structuredContent = payload          // <-- теперь JsonObject
                                )
                            }.getOrElse {
                                CallToolResult(content = listOf(TextContent("Ошибка запроса погоды: ${it.message}")), structuredContent = null)
                            }

                            http.close()
                            text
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
