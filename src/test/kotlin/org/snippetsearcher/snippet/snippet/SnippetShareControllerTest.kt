package org.snippetsearcher.snippet.snippet

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.snippetsearcher.snippet.common.USER_HEADER
import org.snippetsearcher.snippet.permission.Access
import org.snippetsearcher.snippet.support.FakeCollaborators
import org.snippetsearcher.snippet.support.TestEnvironment
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import java.util.UUID
import kotlin.test.assertEquals

private const val OWNER = "auth0|share-owner"
private const val FRIEND = "auth0|share-friend"
private const val STRANGER = "auth0|share-stranger"

// US7
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(FakeCollaborators::class)
class SnippetShareControllerTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val snippets: SnippetService,
    @Autowired private val environment: TestEnvironment,
) {
    @BeforeEach
    @AfterEach
    fun cleanUp() = environment.reset()

    @Test
    fun `the friend gets the snippet in the shared list and can read and download it`() {
        val snippet = snippet()

        share(snippet, FRIEND).andExpect {
            status { isOk() }
            jsonPath("$.id") { value(snippet.toString()) }
        }

        mockMvc
            .get("/snippets") {
                header(USER_HEADER, FRIEND)
                param("relation", "SHARED")
            }.andExpect { jsonPath("$[0].ownerId") { value(OWNER) } }
        mockMvc.get("/snippets/$snippet") { header(USER_HEADER, FRIEND) }.andExpect { status { isOk() } }
        mockMvc.get("/snippets/$snippet/download") { header(USER_HEADER, FRIEND) }.andExpect { status { isOk() } }
    }

    @Test
    fun `reading does not allow to modify, delete or share again`() {
        val snippet = snippet()
        share(snippet, FRIEND)

        mockMvc
            .patch("/snippets/$snippet") {
                header(USER_HEADER, FRIEND)
                contentType = MediaType.APPLICATION_JSON
                content = """{"name":"otro"}"""
            }.andExpect { status { isForbidden() } }
        mockMvc.delete("/snippets/$snippet") { header(USER_HEADER, FRIEND) }.andExpect { status { isForbidden() } }
        share(snippet, STRANGER, by = FRIEND).andExpect { status { isForbidden() } }
        assertEquals(Access.NONE, environment.permissions.accessOf(snippet, STRANGER))
    }

    @Test
    fun `sharing twice is not an error`() {
        val snippet = snippet()
        share(snippet, FRIEND)

        share(snippet, FRIEND).andExpect { status { isOk() } }

        assertEquals(Access.READ, environment.permissions.accessOf(snippet, FRIEND))
    }

    @Test
    fun `who has no access cannot share it and does not learn that it exists`() {
        share(snippet(), FRIEND, by = STRANGER).andExpect { status { isNotFound() } }
    }

    @Test
    fun `sharing needs another user that exists`() {
        val snippet = snippet()
        environment.permissions.unknownUsers.add("nadie")

        share(snippet, "").andExpect { status { isBadRequest() } }
        share(snippet, OWNER).andExpect { status { isBadRequest() } }
        share(snippet, "nadie").andExpect {
            status { isBadRequest() }
            jsonPath("$.error") { value("El usuario 'nadie' no existe") }
        }
        assertEquals(Access.OWNER, environment.permissions.accessOf(snippet, OWNER))
    }

    private fun snippet(): UUID =
        snippets.create(OWNER, CreateSnippetRequest("s", "", "printscript", "1.1", "println(1);")).id

    private fun share(
        id: UUID,
        with: String,
        by: String = OWNER,
    ) = mockMvc.post("/snippets/$id/share") {
        header(USER_HEADER, by)
        contentType = MediaType.APPLICATION_JSON
        content = """{"userId":"$with"}"""
    }
}
