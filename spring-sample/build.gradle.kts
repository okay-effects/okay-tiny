plugins {
    java
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

repositories {
    mavenCentral()
}

// the Spring Boot it is built and tested with: the default, or -PspringBoot=4.2.0. CI runs both lines
val springBoot = (findProperty("springBoot") ?: "3.5.16").toString()

// okay-tiny in a Spring Boot service: the library itself depends on nothing of this
dependencies {
    implementation(project(":"))
    implementation(project(":spring"))       // Transactions, a bean by auto-configuration; Seen
    implementation(platform("org.springframework.boot:spring-boot-dependencies:$springBoot"))
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    // a filter chain for /signed/** (Security), method security on the service (SignedPayments)
    implementation("org.springframework.boot:spring-boot-starter-security")
    // a listener of a Kafka topic as an entry point (KafkaPayments); on Boot 4 Kafka's auto-configuration is a
    // module of its own
    implementation(if (springBoot.startsWith("3.")) "org.springframework.kafka:spring-kafka"
        else "org.springframework.boot:spring-boot-starter-kafka")
    testImplementation("org.springframework.kafka:spring-kafka-test")       // a broker in the test's JVM
    runtimeOnly("com.h2database:h2")
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Xlint:-serial", "-Xlint:-processing", "-Werror", "-parameters"))
}

tasks.test {
    useJUnitPlatform()
}
