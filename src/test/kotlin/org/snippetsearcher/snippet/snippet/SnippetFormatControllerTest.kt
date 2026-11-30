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
import kotlin.test.assertEquals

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
) {
    @BeforeEach
    @AfterEach
    fun cleanUp() = environment.reset()

    @Test
    fun `formats with the rules of whoever asks`() {
        rules.save(RuleConfig(RuleConfigId(USER, PRINTSCRIPT, "FORMAT", "enforce-spacing-around-equals"), true))

        format("let a=1;", USER).andExpect {
            status { isOk() }
            jsonPath("$.content") { value("let a=1;\n// enforce-spacing-around-equals") }
        }
        format("let a=1;", OTHER_USER).andExpect {
            jsonPath("$.content") { value("let a=1;\n// ") }
        }
    }

    @Test
    fun `code that does not parse answers 422 with line and column`() {
        format("let a = error", USER).andExpect {
            status { isUnprocessableContent() }
            jsonPath("$.errors[0].line") { value(2) }
            jsonPath("$.errors[0].column") { value(11) }
        }
    }

    @Test
    fun `without language and version it formats as printscript with its default version`() {
        mockMvc
            .post("/snippets/format") {
                asUser(USER)
                contentType = MediaType.APPLICATION_JSON
                content = """{"content":"let a=1;"}"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.content") { value("let a=1;\n// ") }
            }
    }

    @Test
    fun `an unknown language is a bad request`() {
        mockMvc
            .post("/snippets/format") {
                asUser(USER)
                contentType = MediaType.APPLICATION_JSON
                content = """{"language":"cobol","content":"x"}"""
            }.andExpect { status { isBadRequest() } }
    }

    @Test
    fun `without a token it is rejected`() {
        mockMvc
            .post("/snippets/format") {
                contentType = MediaType.APPLICATION_JSON
                content = """{"content":"let a=1;"}"""
            }.andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `formatting saves nothing`() {
        format("let a=1;", USER)

        assertEquals(0, environment.committedRows("snippet"))
    }

    private fun format(
        code: String,
        user: String,
    ) = mockMvc.post("/snippets/format") {
        asUser(user)
        contentType = MediaType.APPLICATION_JSON
        content = """{"language":"printscript","version":"1.1","content":${quote(code)}}"""
    }

    private fun quote(text: String): String = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}
