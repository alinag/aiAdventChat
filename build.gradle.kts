import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    kotlin("jvm") version "2.2.21"
    kotlin("plugin.serialization") version "2.2.21"
    application
    id("com.github.johnrengelman.shadow") version "8.1.1"
}

group = "chat"
version = "1.0.0"

repositories {
    mavenCentral()
}

tasks.register<JavaExec>("runMcpServer") {
    group = "application"
    description = "Run MCP server (HTTP/SSE) on :8000"
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("mcp.ServerKt")
    // если нужен другой порт: args("--port", "9000") и обработать в main()
}

val ktorVersion = "3.3.1"

dependencies {
    implementation("io.ktor:ktor-client-core:$ktorVersion")
    implementation("io.ktor:ktor-client-cio:$ktorVersion")
    implementation("io.ktor:ktor-client-content-negotiation:$ktorVersion")
    implementation("io.ktor:ktor-serialization-kotlinx-json:$ktorVersion")
    implementation("io.ktor:ktor-client-logging:$ktorVersion")
    implementation("io.modelcontextprotocol:kotlin-sdk:0.7.4")
    implementation("io.ktor:ktor-server-netty:$ktorVersion")
    implementation("io.ktor:ktor-server-sse:$ktorVersion")
    implementation("org.jetbrains.kotlinx:kotlinx-io-core:0.8.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("io.github.cdimascio:dotenv-kotlin:6.4.1")
    implementation("org.slf4j:slf4j-simple:2.0.12")
    testImplementation(kotlin("test"))
    implementation(kotlin("stdlib-jdk8"))
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(17))
    }
}

kotlin {
    jvmToolchain(17) // JDK 17
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        // при желании:
        // freeCompilerArgs.addAll("-Xjsr305=strict")
    }
}
application {
    mainClass.set("chat.MainKt")
}

tasks.shadowJar {
    archiveBaseName.set("chat-agent")
    archiveClassifier.set("")
    archiveVersion.set(version.toString())
}
