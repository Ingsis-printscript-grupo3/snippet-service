package org.snippetsearcher.snippet

import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SnippetServiceApplicationTests(
    @Autowired private val mockMvc: MockMvc,
) {
    // levanta el contexto con los clientes reales: si falta una property o un bean, falla aca
    @Test
    fun `health is up`() {
        mockMvc.get("/actuator/health").andExpect {
            status { isOk() }
            jsonPath("$.status") { value("UP") }
        }
    }

    // es la ruta a la que apunta el HEALTHCHECK de la imagen. Cuando entre el SecurityConfig de
    // Auth0, este test falla si deja pasar /actuator/health como ruta exacta en vez de /**
    @Test
    fun `el health de liveness responde sin token`() {
        mockMvc.get("/actuator/health/liveness").andExpect {
            status { isOk() }
            jsonPath("$.status") { value("UP") }
        }
    }
}
