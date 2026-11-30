package org.snippetsearcher.snippet.common

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.boot.WebApplicationType
import org.springframework.boot.builder.SpringApplicationBuilder
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.test.assertEquals

// sin @SpringBootApplication no hay autoconfiguracion: solo interesa como queda el Environment, sin levantar la base.
// Sin @Configuration para que el component scan de los otros tests no la levante
private class EmptyConfig

class DockerSecretPasswordTest {
    // el dir temporal hace de /run/secrets, y el placeholder que se resuelve es el del application.properties real.
    // Prueba que el nombre DB_PASSWORD coincide con el placeholder, que se recorta el salto de linea y el default;
    // la ruta /run/secrets/ del properties no (se probo en un Swarm). Falla si DB_PASSWORD esta exportada: gana.
    // Con y sin salto de linea al final: segun como se cree el secret el archivo puede traerlo
    @ParameterizedTest
    @ValueSource(strings = ["desde-secret", "desde-secret\n"])
    fun `the database password comes from the Docker secret`(
        content: String,
        @TempDir secrets: Path,
    ) {
        secrets.resolve("DB_PASSWORD").writeText(content)

        assertEquals("desde-secret", datasourcePasswordWithSecretsIn(secrets))
    }

    // lo que pasa local: no hay archivo y sigue el default de siempre
    @Test
    fun `without the secret the default password is used`(
        @TempDir secrets: Path,
    ) {
        assertEquals("snippet", datasourcePasswordWithSecretsIn(secrets))
    }

    private fun datasourcePasswordWithSecretsIn(secrets: Path): String? =
        SpringApplicationBuilder(EmptyConfig::class.java)
            .web(WebApplicationType.NONE)
            .run("--spring.config.import=optional:configtree:$secrets/")
            .use { it.environment.getProperty("spring.datasource.password") }
}
