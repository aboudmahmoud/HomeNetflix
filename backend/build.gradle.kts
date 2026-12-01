import org.springframework.boot.gradle.plugin.SpringBootPlugin

plugins {
    java
    id("org.springframework.boot") version "4.2.0"
}

group = "app.nexus"
version = "0.1.0-SNAPSHOT"

repositories {
    mavenCentral()
}

dependencies {
    implementation(platform(SpringBootPlugin.BOM_COORDINATES))
    implementation(platform("org.springframework.modulith:spring-modulith-bom:2.2.0"))

    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.modulith:spring-modulith-starter-core")
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-api:3.2.1")

    implementation("org.xerial:sqlite-jdbc")
    implementation("org.hibernate.orm:hibernate-community-dialects")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.modulith:spring-modulith-starter-test")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<JavaCompile>().configureEach {
    options.release = 21
    options.encoding = "UTF-8"
    options.compilerArgs.add("-parameters")
}

springBoot {
    buildInfo()
}

tasks.bootJar {
    archiveFileName = "nexus-backend.jar"
}

tasks.test {
    useJUnitPlatform()
    // ./gradlew test -PupdateOpenApi rewrites shared/api/openapi.json instead of failing on drift.
    systemProperty("nexus.openapi.update", project.hasProperty("updateOpenApi").toString())
    systemProperty("nexus.openapi.file", rootDir.resolve("../shared/api/openapi.json").canonicalPath)
}

// The web app is built and packed into the jar (served from static/), so every device on the network can open
// http://<server-pc>:8420. -PskipWeb builds the jar without it (API only).
val webDir = rootDir.resolve("../web").canonicalFile
val buildWeb by tasks.registering(Exec::class) {
    description = "Builds the web app (npm run build in ../web)."
    workingDir = webDir
    val npm = if (System.getProperty("os.name").lowercase().contains("windows")) "npm.cmd" else "npm"
    commandLine(npm, "run", "build")
    inputs.dir(webDir.resolve("src"))
    inputs.files(webDir.resolve("package.json"), webDir.resolve("index.html"), webDir.resolve("vite.config.ts"),
        rootDir.resolve("../shared/api/openapi.json"))
    outputs.dir(webDir.resolve("dist"))
}

tasks.bootJar {
    if (!project.hasProperty("skipWeb")) {
        dependsOn(buildWeb)
        from(webDir.resolve("dist")) { into("BOOT-INF/classes/static") }
    }
}
