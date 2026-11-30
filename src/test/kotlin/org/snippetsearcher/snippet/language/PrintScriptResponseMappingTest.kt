package org.snippetsearcher.snippet.language

import org.junit.jupiter.api.Test
import org.snippetsearcher.snippet.support.FakeCollaborators
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// con el RestClient.Builder de Spring Boot, el mismo que usa ClientsConfig: lo que importa es como lee las
// respuestas el mapper de la aplicacion, no el de un builder suelto. Los servicios de afuera cambian por su
// cuenta: un campo que todavia no conocemos no puede romper la lectura, y uno que no llega toma su default.
// Las mismas anotaciones que los tests de controller: asi se reusa el contexto de Spring ya levantado
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(FakeCollaborators::class)
class PrintScriptResponseMappingTest(
    @Autowired builder: RestClient.Builder,
) {
    private val configured = builder.clone().baseUrl("http://printscript")
    private val server = MockRestServiceServer.bindTo(configured).build()
    private val service = PrintScriptLanguageService(configured.build())

    @Test
    fun `a response without the waiting fields does not wait`() {
        respond("""{"outputs":["a"],"errors":[]}""")

        val result = service.execute("1.1", "println(1);", emptyList())

        assertEquals(listOf("a"), result.outputs)
        assertFalse(result.waitingForInput)
        assertEquals(null, result.inputPrompt)
    }

    @Test
    fun `a response with the waiting fields and one we do not know is read`() {
        respond("""{"outputs":[],"errors":[],"waitingForInput":true,"inputPrompt":"","campoNuevo":42}""")

        val result = service.execute("1.1", "readInput(\"\");", emptyList())

        assertTrue(result.waitingForInput)
        assertEquals("", result.inputPrompt)
    }

    private fun respond(body: String) {
        server
            .expect(
                requestTo("http://printscript/executions"),
            ).andRespond(withSuccess(body, MediaType.APPLICATION_JSON))
    }
}
