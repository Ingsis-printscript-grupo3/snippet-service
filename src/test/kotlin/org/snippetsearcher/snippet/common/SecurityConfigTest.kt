package org.snippetsearcher.snippet.common

import org.junit.jupiter.api.Test
import org.snippetsearcher.snippet.support.FakeCollaborators
import org.snippetsearcher.snippet.support.asUser
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(FakeCollaborators::class)
class SecurityConfigTest(
    @Autowired private val mockMvc: MockMvc,
) {
    @Test
    fun `without a token nothing about snippets can be asked`() {
        mockMvc.get("/snippets").andExpect { status { isUnauthorized() } }
        mockMvc.get("/rules/format").andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `saying who you are in a header is not enough anymore`() {
        mockMvc
            .get("/snippets") { header("X-User-Id", "auth0|cualquiera") }
            .andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `a token that cannot be verified is rejected`() {
        mockMvc
            .get("/snippets") { header(HttpHeaders.AUTHORIZATION, "Bearer inventado") }
            .andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `a valid token gets in`() {
        mockMvc.get("/snippets") { asUser("auth0|alguien") }.andExpect { status { isOk() } }
    }

    @Test
    fun `the healthcheck and the languages do not need a user`() {
        mockMvc.get("/actuator/health").andExpect { status { isOk() } }
        mockMvc.get("/actuator/health/liveness").andExpect { status { isOk() } }
        mockMvc.get("/file-types").andExpect { status { isOk() } }
    }
}
