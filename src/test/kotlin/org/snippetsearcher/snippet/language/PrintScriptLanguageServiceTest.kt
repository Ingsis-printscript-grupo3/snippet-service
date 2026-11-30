package org.snippetsearcher.snippet.language

import org.junit.jupiter.api.Test
import org.snippetsearcher.snippet.common.DownstreamException
import org.snippetsearcher.snippet.common.InvalidRequestException
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath
import org.springframework.test.web.client.match.MockRestRequestMatchers.method
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withServerError
import org.springframework.test.web.client.response.MockRestResponseCreators.withStatus
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PrintScriptLanguageServiceTest {
    private val builder = RestClient.builder().baseUrl("http://printscript")
    private val server = MockRestServiceServer.bindTo(builder).build()
    private val service = PrintScriptLanguageService(builder.build())

    @Test
    fun `printscript files use the ps extension`() {
        assertEquals("ps", service.extension)
    }

    @Test
    fun `runs the snippet with its inputs in order and reads outputs and errors`() {
        server
            .expect(requestTo("http://printscript/executions"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(jsonPath("$.language").value("printscript"))
            .andExpect(jsonPath("$.inputs[0]").value("a"))
            .andExpect(jsonPath("$.inputs[1]").value("b"))
            .andRespond(
                withSuccess(
                    """{"outputs":["a"],"errors":[{"message":"boom","line":1,"column":2,"endLine":1,"endColumn":3}]}""",
                    MediaType.APPLICATION_JSON,
                ),
            )

        val result = service.execute("1.1", "println(readInput(\"x\"));", listOf("a", "b"))

        assertEquals(listOf("a"), result.outputs)
        assertEquals(listOf(SnippetError("boom", 1, 2, 1, 3)), result.errors)
        // un printscript-service anterior no manda si espera un input: no espera
        assertFalse(result.waitingForInput)
        assertEquals(null, result.inputPrompt)
        server.verify()
    }

    @Test
    fun `reads that the snippet is waiting for an input and what it asked`() {
        server
            .expect(requestTo("http://printscript/executions"))
            .andRespond(
                withSuccess(
                    """{"outputs":["hola"],"errors":[{"message":"Missing input for readInput(\"Name?\")","line":0,"column":0,
                    |"endLine":0,"endColumn":0}],"waitingForInput":true,"inputPrompt":"Name?"}
                    """.trimMargin(),
                    MediaType.APPLICATION_JSON,
                ),
            )

        val result = service.execute("1.1", "println(readInput(\"Name?\"));", emptyList())

        assertTrue(result.waitingForInput)
        assertEquals("Name?", result.inputPrompt)
        assertEquals(listOf("hola"), result.outputs)
        assertEquals(1, result.errors.size)
    }

    @Test
    fun `sends the format rules and reads the formatted code`() {
        server
            .expect(requestTo("http://printscript/formattings"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(jsonPath("$.language").value("printscript"))
            .andExpect(jsonPath("$.rules.indent-inside-if").value(2))
            .andRespond(withSuccess("""{"content":"let a = 1;","errors":[]}""", MediaType.APPLICATION_JSON))

        val result = service.format("1.1", "let a=1;", mapOf("indent-inside-if" to 2))

        assertEquals("let a = 1;", result.content)
        server.verify()
    }

    @Test
    fun `sends the snippet to validations and reads a valid result`() {
        server
            .expect(requestTo("http://printscript/validations"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(jsonPath("$.language").value("printscript"))
            .andExpect(jsonPath("$.version").value("1.1"))
            .andExpect(jsonPath("$.content").value("println(1);"))
            .andRespond(withSuccess("""{"valid":true,"errors":[]}""", MediaType.APPLICATION_JSON))

        val result = service.validate("1.1", "println(1);")

        assertTrue(result.valid)
        server.verify()
    }

    @Test
    fun `an invalid snippet comes back with its position`() {
        server
            .expect(requestTo("http://printscript/validations"))
            .andRespond(
                withSuccess(
                    """{"valid":false,"errors":[{"message":"Expected ';'.","line":2,"column":11,"endLine":2,"endColumn":11}]}""",
                    MediaType.APPLICATION_JSON,
                ),
            )

        val result = service.validate("1.1", "let x: number = 5\nprintln(x)")

        assertEquals(listOf(SnippetError("Expected ';'.", 2, 11, 2, 11)), result.errors)
    }

    @Test
    fun `a 400 from the service is an invalid request with its message`() {
        server
            .expect(requestTo("http://printscript/validations"))
            .andRespond(
                withStatus(HttpStatus.BAD_REQUEST)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("""{"error":"Unsupported PrintScript version: 9.9"}"""),
            )

        val error = assertFailsWith<InvalidRequestException> { service.validate("9.9", "println(1);") }
        assertEquals("Unsupported PrintScript version: 9.9", error.message)
    }

    @Test
    fun `a 5xx from the service is a downstream failure`() {
        server.expect(requestTo("http://printscript/validations")).andRespond(withServerError())

        val error = assertFailsWith<DownstreamException> { service.validate("1.1", "println(1);") }
        assertEquals("printscript-service", error.service)
    }

    @Test
    fun `lint sends the snippet with the rules it is given`() {
        server
            .expect(requestTo("http://printscript/lintings"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(jsonPath("$.content").value("let mi_var: number = 1;"))
            .andExpect(jsonPath("$.rules.identifier_format").value("camel case"))
            .andRespond(
                withSuccess(
                    """{"warnings":[{"message":"Identifier must be camel case","line":1,"column":5}],"errors":[]}""",
                    MediaType.APPLICATION_JSON,
                ),
            )

        val result = service.lint("1.1", "let mi_var: number = 1;", mapOf("identifier_format" to "camel case"))

        assertEquals(listOf(LintWarning("Identifier must be camel case", 1, 5)), result.warnings)
        assertFalse(result.compliant)
    }

    // sin el campo el printscript-service correria las reglas predeterminadas en vez de ninguna
    @Test
    fun `lint sends an empty rules object when every rule is disabled`() {
        server
            .expect(requestTo("http://printscript/lintings"))
            .andExpect(jsonPath("$.rules").isMap)
            .andExpect(jsonPath("$.rules").isEmpty)
            .andRespond(withSuccess("""{"warnings":[],"errors":[]}""", MediaType.APPLICATION_JSON))

        assertTrue(service.lint("1.1", "println(1);", emptyMap()).compliant)
    }
}
