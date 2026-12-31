plugins {
    java
}

group = "net.zerexa"
version = "2.2.0"

repositories {
    mavenCentral()
    maven("https://repo.bacteriawa.com/repository/maven-public/")
    maven("https://jitpack.io")
}

dependencies {
    compileOnly("fun.bm.lophine:lophine-api:26.3.build.1133-stable")
    compileOnly("com.github.MilkBowl:VaultAPI:1.7.1")
    // ZerexaNations API: 先构建 https://github.com/ZerexaNet/ZerexaNations,
    // 将其 jar 放到 libs/ 或用环境变量 NATIONS_JAR 指定路径
    compileOnly(files(System.getenv("NATIONS_JAR") ?: fileTree("libs") { include("ZerexaNations-*.jar") }))
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
}

tasks.jar {
    archiveBaseName.set("ZerexaMetro")
}
