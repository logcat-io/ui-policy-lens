import org.springframework.boot.gradle.plugin.SpringBootPlugin

plugins {
    kotlin("jvm") version "2.4.21"
    kotlin("plugin.spring") version "2.4.21"
    id("org.springframework.boot") version "4.2.0"
}

repositories { mavenCentral() }
kotlin { jvmToolchain(21) }

val codegen: SourceSet by sourceSets.creating
val integrationTest: SourceSet by sourceSets.creating {
    compileClasspath += sourceSets.main.get().output
    runtimeClasspath += sourceSets.main.get().output
}
configurations[integrationTest.implementationConfigurationName].extendsFrom(configurations.testImplementation.get())
configurations[integrationTest.runtimeOnlyConfigurationName].extendsFrom(configurations.testRuntimeOnly.get())

dependencies {
    val bom = platform(SpringBootPlugin.BOM_COORDINATES)
    implementation(bom)
    "codegenImplementation"(bom)

    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-jooq")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("tools.jackson.module:jackson-module-kotlin")
    implementation(kotlin("reflect"))
    runtimeOnly("org.postgresql:postgresql")

    "codegenImplementation"("org.jooq:jooq-codegen")
    "codegenImplementation"("org.flywaydb:flyway-core")
    "codegenImplementation"("org.flywaydb:flyway-database-postgresql")
    "codegenImplementation"("org.testcontainers:testcontainers-postgresql")
    "codegenImplementation"("org.postgresql:postgresql")
    "codegenRuntimeOnly"("org.slf4j:slf4j-simple")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation(kotlin("test-junit5"))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

// migration 파일 하나를 앱·테스트·codegen이 함께 쓴다.
val migrations = layout.projectDirectory.dir("src/main/resources/db/migration")
val jooqOutput = layout.buildDirectory.dir("generated/jooq")

val generateJooq by tasks.registering(JavaExec::class) {
    description = "빈 PostgreSQL 컨테이너에 migration을 적용하고 jOOQ 메타모델을 생성한다."
    classpath = codegen.runtimeClasspath
    mainClass.set("lens.codegen.GenerateJooqKt")
    inputs.dir(migrations)
    outputs.dir(jooqOutput)
    args(migrations.asFile.absolutePath, jooqOutput.get().asFile.absolutePath)
}
// 이미지 빌드처럼 Docker daemon이 없는 곳에서는 e1/codegen.sh가 만든 검증된 생성물을 받는다.
val pregenerated = providers.gradleProperty("jooqPregenerated")
if (pregenerated.isPresent) {
    sourceSets.main { java.srcDir(pregenerated.get()) }
} else {
    sourceSets.main { java.srcDir(jooqOutput) }
    tasks.named("compileKotlin") { dependsOn(generateJooq) }
    tasks.named("compileJava") { dependsOn(generateJooq) }
}

// .git이 없는 이미지 빌드는 -PlensBuildSha=<커밋>으로 준다.
val buildSha = providers.gradleProperty("lensBuildSha").orElse(providers.exec {
    commandLine("git", "describe", "--always", "--dirty", "--abbrev=12")
    isIgnoreExitValue = true
}.standardOutput.asText.map { it.trim().ifEmpty { "unknown" } })

tasks.processResources {
    inputs.property("buildSha", buildSha)
    filesMatching("application.yaml") { filter { it.replace("@buildSha@", buildSha.get()) } }
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    testLogging { events("passed", "failed", "skipped") }
}

// 독립성 검사는 소스 글자를 읽는다. 주석만 바뀌어도 다시 돌아야 한다.
tasks.test {
    inputs.dir("src/main")
    inputs.dir("src/codegen")
    inputs.file("build.gradle.kts")
    inputs.file(rootProject.file("settings.gradle.kts"))
}

val integrationTestTask = tasks.register<Test>("integrationTest") {
    description = "실제 PostgreSQL 컨테이너와 실제 HTTP 세션으로 정책을 검사한다."
    group = "verification"
    testClassesDirs = integrationTest.output.classesDirs
    classpath = integrationTest.runtimeClasspath
    shouldRunAfter(tasks.test)
}
tasks.check { dependsOn(integrationTestTask) }

// 화면 산출물은 같은 origin에서 제공한다. 먼저 `npm run build`가 필요하다.
tasks.bootJar {
    archiveFileName.set("app.jar")
    from(rootProject.file("frontend/dist")) { into("BOOT-INF/classes/static") }
}
