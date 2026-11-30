import io.gitlab.arturbosch.detekt.getSupportedKotlinVersion

plugins {
    kotlin("jvm") version "2.3.21"
    kotlin("plugin.spring") version "2.3.21"
    // JPA necesita un constructor sin argumentos en las entidades: este plugin lo genera
    kotlin("plugin.jpa") version "2.3.21"
    id("org.springframework.boot") version "4.1.1"
    id("io.spring.dependency-management") version "1.1.7"
    id("org.jlleitschuh.gradle.ktlint") version "12.1.1"
    id("io.gitlab.arturbosch.detekt") version "1.23.7"
    jacoco
}

group = "org.snippetsearcher"
version = "0.0.1-SNAPSHOT"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    // valida los tokens de Auth0 de cada pedido
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server")
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    // GET /actuator/health: lo usan el compose y quien quiera saber si el servicio esta arriba
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    // RestClient para hablar con printscript-service, permission-service y el asset service
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    // el esquema de la base lo arma Flyway con las migraciones de db/migration, no Hibernate
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    implementation("tools.jackson.module:jackson-module-kotlin")
    // la API del agente de New Relic, para que la traza cruce Redis (ADR-015). Sin el agente, en local y en los
    // tests, sus metodos no hacen nada. Misma version que el agente de la imagen (NEW_RELIC_AGENT_VERSION)
    implementation("com.newrelic.agent.java:newrelic-api:9.5.0")
    runtimeOnly("org.postgresql:postgresql")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit5")
    // los tests usan una base en memoria, asi corren sin levantar Postgres
    testRuntimeOnly("com.h2database:h2")
    // los tests de RedisStreamRunner corren contra un Redis de verdad en un contenedor: ack, reclamo, DLQ y
    // NOGROUP son comportamiento de Redis, y un fake solo probaria lo que el fake cree que hace Redis
    testImplementation("org.testcontainers:testcontainers")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

kotlin {
    compilerOptions {
        freeCompilerArgs.addAll("-Xjsr305=strict", "-Xannotation-default-target=param-property")
    }
}

// Hibernate necesita poder heredar de las entidades para sus proxies, y en Kotlin las clases son final
allOpen {
    annotation("jakarta.persistence.Entity")
}

tasks.withType<Test> {
    useJUnitPlatform()
}

// cada corrida de los tests deja el reporte de coverage en build/reports/jacoco/test/html/index.html
tasks.test {
    finalizedBy(tasks.jacocoTestReport)
}

tasks.jacocoTestReport {
    dependsOn(tasks.test)
    reports {
        html.required = true
    }
}

// check falla si las lineas, los metodos o las ramas cubiertas bajan del 80%. Lineas y metodos son los que pide
// la catedra; ramas, porque es el contador que dice si se probaron los dos caminos de cada if. Van como limites
// separados: un solo numero (el default mide instrucciones) podria tapar a uno por debajo
tasks.jacocoTestCoverageVerification {
    dependsOn(tasks.test)
    violationRules {
        rule {
            limit {
                counter = "LINE"
                minimum = "0.80".toBigDecimal()
            }
            limit {
                counter = "METHOD"
                minimum = "0.80".toBigDecimal()
            }
            limit {
                counter = "BRANCH"
                minimum = "0.80".toBigDecimal()
            }
        }
    }
}

tasks.check {
    dependsOn(tasks.jacocoTestCoverageVerification)
}

// el ktlint que trae el plugin por defecto (1.0.1) no entiende el compilador de Kotlin 2.3
ktlint {
    version.set("1.7.1")
}

detekt {
    config.setFrom("$rootDir/config/detekt/detekt.yml")
    buildUponDefaultConfig = true
}

configurations.matching { it.name == "detekt" }.all {
    resolutionStrategy.eachDependency {
        if (requested.group == "org.jetbrains.kotlin") {
            useVersion(getSupportedKotlinVersion())
        }
    }
}
