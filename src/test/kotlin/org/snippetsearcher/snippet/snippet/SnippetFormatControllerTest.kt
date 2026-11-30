package org.snippetsearcher.snippet.snippet

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.snippetsearcher.snippet.language.PRINTSCRIPT
import org.snippetsearcher.snippet.rule.RuleConfig
import org.snippetsearcher.snippet.rule.RuleConfigId
import org.snippetsearcher.snippet.rule.RuleConfigRepository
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
import org.springframework.test.web.servlet.post
import tools.jackson.databind.ObjectMapper
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val USER = "auth0|format-user"
private const val OTHER_USER = "auth0|format-other"

// el formateador falso agrega una linea con las reglas que recibio: "// " solo es "ninguna regla habilitada"
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(FakeCollaborators::class)
class SnippetFormatControllerTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val rules: RuleConfigRepository,
    @Autowired private val environment: TestEnvironment,
    @Autowired private val json: ObjectMapper,
) {
    @BeforeEach
    @AfterEach
    fun cleanUp() = environment.reset()

    @Test
    fun `formats with the rules of whoever asks`() {
        rules.save(RuleConfig(RuleConfigId(USER, PRINTSCRIPT, "FORMAT", "enforce-spacing-around-equals"), true))

        format(USER, "let a=1;").andExpect {
            status { isOk() }
            jsonPath("$.content") { value("let a=1;\n// enforce-spacing-around-equals") }
        }
        format(OTHER_USER, "let a=1;").andExpect {
            status { isOk() }
            jsonPath("$.content") { value("let a=1;\n// ") }
        }
    }

    @Test
    fun `code that does not parse answers 422 with line and column`() {
        format(USER, "let a = error").andExpect {
            status { isUnprocessableContent() }
            jsonPath("$.errors[0].line") { value(2) }
            jsonPath("$.errors[0].column") { value(11) }
        }
    }

    @Test
    fun `without version it uses the default version of the language`() {
        format(USER, "let a=1;", version = null).andExpect { status { isOk() } }

        assertEquals("1.1", environment.language.lastFormatVersion)
    }

    @Test
    fun `the requested version is the one used`() {
        format(USER, "let a=1;", version = "1.0").andExpect { status { isOk() } }

        assertEquals("1.0", environment.language.lastFormatVersion)
    }

    @Test
    fun `language is required and must be supported`() {
        post(USER, mapOf("content" to "let a=1;")).andExpect { status { isBadRequest() } }
        format(USER, "let a=1;", language = "cobol").andExpect { status { isBadRequest() } }
    }

    @Test
    fun `without a token it is rejected`() {
        post(null, mapOf("language" to PRINTSCRIPT, "content" to "let a=1;"))
            .andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `formatting saves, stores and enqueues nothing`() {
        format(USER, "let a=1;").andExpect { status { isOk() } }

        assertEquals(0, environment.committedRows("snippet"))
        assertTrue(environment.contents.contents.isEmpty())
        assertTrue(environment.producer.published.isEmpty())
    }

    private fun format(
        user: String,
        code: String,
        language: String = PRINTSCRIPT,
        version: String? = "1.1",
    ) = post(user, mapOf("language" to language, "version" to version, "content" to code).filterValues { it != null })

    private fun post(
        user: String?,
        body: Map<String, String?>,
    ) = mockMvc.post("/snippets/format") {
        user?.let { asUser(it) }
        contentType = MediaType.APPLICATION_JSON
        content = json.writeValueAsString(body)
    }
}
