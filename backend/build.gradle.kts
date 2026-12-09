import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm") version "2.5.0"
    kotlin("plugin.serialization") version "2.5.0"
    application
}

group = "com.techpulse"
version = "1.0.0"

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
        freeCompilerArgs.add("-Xjdk-release=21")
    }
}

application {
    mainClass.set("com.techpulse.MainKt")
    applicationName = "techpulse"
}

dependencies {
    implementation(platform("io.ktor:ktor-bom:3.6.2"))
    implementation("io.ktor:ktor-server-core")
    implementation("io.ktor:ktor-server-netty")
    implementation("io.ktor:ktor-server-content-negotiation")
    implementation("io.ktor:ktor-server-auth")
    implementation("io.ktor:ktor-server-status-pages")
    implementation("io.ktor:ktor-server-call-logging")
    implementation("io.ktor:ktor-server-call-id")
    implementation("io.ktor:ktor-server-rate-limit")
    implementation("io.ktor:ktor-server-default-headers")
    implementation("io.ktor:ktor-server-forwarded-header")
    implementation("io.ktor:ktor-serialization-kotlinx-json")

    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")

    implementation("org.postgresql:postgresql:42.7.15")
    implementation("com.zaxxer:HikariCP:7.1.0")
    implementation("org.flywaydb:flyway-core:13.13.0")
    implementation("org.flywaydb:flyway-database-postgresql:13.13.0")

    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("com.rometools:rome:2.1.0")
    implementation("org.jsoup:jsoup:1.24.1")
    implementation("com.google.firebase:firebase-admin:9.12.0")

    implementation("ch.qos.logback:logback-classic:1.6.8")
    implementation("net.logstash.logback:logstash-logback-encoder:9.0")

    testImplementation(kotlin("test"))
    testImplementation("io.ktor:ktor-server-test-host")
    testImplementation("io.ktor:ktor-client-content-negotiation")
    testImplementation("com.squareup.okhttp3:mockwebserver3:5.5.1")
    testImplementation("io.zonky.test:embedded-postgres:2.2.3")
    testImplementation(enforcedPlatform("io.zonky.test.postgres:embedded-postgres-binaries-bom:17.12.0"))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// Manual smoke test against live sources (not run in CI): ./gradlew liveSmoke
tasks.register<JavaExec>("liveSmoke") {
    group = "verification"
    description = "Collects all registry sources from the live internet into an embedded PostgreSQL"
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.techpulse.LiveSmokeKt")
}

// Manual check of the configured AI provider(s) with real keys: ./gradlew aiSmoke
tasks.register<JavaExec>("aiSmoke") {
    group = "verification"
    description = "Summarizes three sample items through the real AI providers (no database writes)"
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.techpulse.AiSmokeKt")
}
