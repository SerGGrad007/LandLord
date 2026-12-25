plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
    application
}

kotlin {
    jvmToolchain(21)
}

val ktorVersion = "3.6.2"

dependencies {
    implementation(project(":shared"))
    implementation("io.ktor:ktor-server-core:$ktorVersion")
    implementation("io.ktor:ktor-server-netty:$ktorVersion")
    implementation("io.ktor:ktor-server-content-negotiation:$ktorVersion")
    implementation("io.ktor:ktor-serialization-kotlinx-json:$ktorVersion")
    implementation("io.ktor:ktor-server-status-pages:$ktorVersion")
    implementation("org.postgresql:postgresql:42.7.15")
    implementation("com.zaxxer:HikariCP:7.1.0")
    implementation("ch.qos.logback:logback-classic:1.5.21")

    testImplementation(kotlin("test-junit5"))
    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("io.ktor:ktor-server-test-host:$ktorVersion")
    testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

application {
    mainClass.set("ru.serggrad.platform.ApplicationKt")
}

tasks.named<JavaExec>("run") {
    workingDir(rootProject.projectDir)
}

val webAssets by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
}

dependencies {
    webAssets(project(path = ":web", configuration = "webDistribution"))
}

tasks.processResources {
    from(webAssets) { into("web") }
}

tasks.test {
    useJUnitPlatform { excludeTags("database") }
}

tasks.register<Test>("databaseTest") {
    description = "Tests PostgreSQL persistence in a temporary isolated schema."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform { includeTags("database") }
    shouldRunAfter(tasks.test)
    outputs.upToDateWhen { false }
}
