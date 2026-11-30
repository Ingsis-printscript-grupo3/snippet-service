package org.snippetsearcher.snippet.snippet

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.snippetsearcher.snippet.support.FakeCollaborators
import org.snippetsearcher.snippet.support.TestEnvironment
import org.snippetsearcher.snippet.support.asUser
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import java.util.UUID
import kotlin.test.assertEquals

private const val OWNER = "auth0|run-owner"
private const val READER = "auth0|run-reader"
private const val STRANGER = "auth0|run-stranger"
private const val ASKS_NAME = """let name: string = readInput("Name?"); println(name);"""

// el lenguaje falso imprime los inputs que recibe, espera si hay mas readInput que inputs y falla si el codigo
// dice "explota"
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(FakeCollaborators::class)
class SnippetExecutionControllerTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val snippets: SnippetService,
    @Autowired private val environment: TestEnvironment,
) {
    @BeforeEach
    @AfterEach
    fun cleanUp() = environment.reset()

    // el input faltante no se muestra como error: la UI pide el input y vuelve a correr
    @Test
    fun `a snippet that runs out of inputs waits with its prompt and no errors`() {
        val snippet = snippet(ASKS_NAME)

        execute(snippet, "{}").andExpect {
            status { isOk() }
            jsonPath("$.waitingForInput") { value(true) }
            jsonPath("$.inputPrompt") { value("Name?") }
            jsonPath("$.outputs.length()") { value(0) }
            jsonPath("$.errors.length()") { value(0) }
        }
    }

    // la segunda vuelta de la UI: ya respondio el primer input y el snippet pide el siguiente
    @Test
    fun `with one input given it waits for the next prompt and keeps what it printed`() {
        val snippet = snippet("""let a: string = readInput("A?"); println(a); let b: string = readInput("B?");""")

        execute(snippet, """{"inputs":["x"]}""").andExpect {
            status { isOk() }
            jsonPath("$.waitingForInput") { value(true) }
            jsonPath("$.inputPrompt") { value("B?") }
            jsonPath("$.outputs.length()") { value(1) }
            jsonPath("$.outputs[0]") { value("x") }
            jsonPath("$.errors.length()") { value(0) }
        }
    }

    @Test
    fun `an empty prompt comes back empty and not null`() {
        val snippet = snippet("""let name: string = readInput(""); println(name);""")

        execute(snippet, """{"inputs":[]}""").andExpect {
            jsonPath("$.waitingForInput") { value(true) }
            jsonPath("$.inputPrompt") { value("") }
        }
    }

    @Test
    fun `with enough inputs the snippet finishes and prints`() {
        val snippet = snippet(ASKS_NAME)

        execute(snippet, """{"inputs":["Ada"]}""").andExpect {
            status { isOk() }
            jsonPath("$.waitingForInput") { value(false) }
            jsonPath("$.inputPrompt") { value(null) }
            jsonPath("$.outputs[0]") { value("Ada") }
            jsonPath("$.errors.length()") { value(0) }
        }
    }

    @Test
    fun `a user the snippet was shared with can run it`() {
        val snippet = snippet(ASKS_NAME)
        environment.permissions.share(snippet, READER)

        execute(snippet, """{"inputs":["Ada"]}""", READER).andExpect {
            status { isOk() }
            jsonPath("$.outputs[0]") { value("Ada") }
        }
    }

    // como el resto de la API: no se le confirma que el snippet existe
    @Test
    fun `without access the snippet does not exist`() {
        val snippet = snippet(ASKS_NAME)

        execute(snippet, """{"inputs":["Ada"]}""", STRANGER).andExpect { status { isNotFound() } }
        assertEquals(null, environment.language.lastExecution)
    }

    @Test
    fun `without a token it cannot be run`() {
        mockMvc
            .post("/snippets/${snippet(ASKS_NAME)}/executions") {
                contentType = MediaType.APPLICATION_JSON
                content = "{}"
            }.andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `a snippet that fails while running answers 200 with the error and what it printed`() {
        val snippet = snippet("println(explota);")

        execute(snippet, """{"inputs":["a","b"]}""").andExpect {
            status { isOk() }
            jsonPath("$.waitingForInput") { value(false) }
            jsonPath("$.outputs[0]") { value("a") }
            jsonPath("$.errors[0].message") { value("Division by zero.") }
        }
    }

    // lo que corre es lo ultimo guardado, con su version, y los inputs llegan tal cual y en orden
    @Test
    fun `runs the last saved content with exactly the inputs of the request`() {
        val snippet = snippet("println(1);")
        mockMvc
            .patch("/snippets/$snippet") {
                asUser(OWNER)
                contentType = MediaType.APPLICATION_JSON
                content = """{"content":"println(2);"}"""
            }.andExpect { status { isOk() } }

        execute(snippet, """{"inputs":["b","a",""]}""").andExpect { status { isOk() } }

        assertEquals(Triple("1.1", "println(2);", listOf("b", "a", "")), environment.language.lastExecution)
    }

    private fun snippet(content: String): UUID =
        snippets.create(OWNER, CreateSnippetRequest("s", "", "printscript", "1.1", content)).id

    private fun execute(
        snippetId: UUID,
        body: String,
        user: String = OWNER,
    ) = mockMvc.post("/snippets/$snippetId/executions") {
        asUser(user)
        contentType = MediaType.APPLICATION_JSON
        content = body
    }
}
