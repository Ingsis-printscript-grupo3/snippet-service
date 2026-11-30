package org.snippetsearcher.snippet.snippet

import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.snippetsearcher.snippet.permission.Access
import org.snippetsearcher.snippet.support.FakeCollaborators
import org.snippetsearcher.snippet.support.FakeContentStore
import org.snippetsearcher.snippet.support.FakeLanguageService
import org.snippetsearcher.snippet.support.FakePermissionClient
import org.snippetsearcher.snippet.support.OTHER_LANGUAGE
import org.snippetsearcher.snippet.support.asUser
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val OWNER = "auth0|owner"
private const val READER = "auth0|reader"
private const val STRANGER = "auth0|stranger"

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(FakeCollaborators::class)
class SnippetControllerTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val service: SnippetService,
    @Autowired private val repository: SnippetRepository,
    @Autowired private val permissions: FakePermissionClient,
    @Autowired private val contents: FakeContentStore,
    @Autowired private val language: FakeLanguageService,
) {
    @BeforeEach
    fun cleanUp() {
        repository.deleteAll()
        permissions.reset()
        contents.contents.clear()
        language.failLint = false
    }

    @Test
    fun `creating a valid snippet from the editor stores it and makes the user its owner`() {
        val json =
            """{"name":"suma","description":"suma dos numeros","language":"printscript",""" +
                """"version":"1.1","content":"let x: number = 5;"}"""

        val response =
            mockMvc
                .post("/snippets") {
                    asUser(OWNER)
                    contentType = MediaType.APPLICATION_JSON
                    content = json
                }.andExpect {
                    status { isOk() }
                    jsonPath("$.name") { value("suma") }
                    jsonPath("$.ownerId") { value(OWNER) }
                    jsonPath("$.content") { value("let x: number = 5;") }
                }.andReturn()

        val id = UUID.fromString(JsonPath.read(response.response.contentAsString, "$.id"))
        assertTrue(repository.existsById(id))
        assertEquals("let x: number = 5;", contents.contents[id.toString()])
        assertEquals(Access.OWNER, permissions.accessOf(id, OWNER))
    }

    @Test
    fun `creating a snippet from a file uses the file as its content`() {
        mockMvc
            .multipart("/snippets") {
                file(MockMultipartFile("file", "suma.ps", "text/plain", "println(1);".toByteArray()))
                param("name", "suma")
                param("language", "printscript")
                param("version", "1.0")
                asUser(OWNER)
            }.andExpect {
                status { isOk() }
                jsonPath("$.content") { value("println(1);") }
                jsonPath("$.description") { value("") }
            }
    }

    // el cuerpo tal cual lo manda el test de home de la catedra: sin version y con un extension de mas
    @Test
    fun `the request sent by the course cypress test is accepted with the default version`() {
        mockMvc
            .post("/snippets") {
                asUser(OWNER)
                contentType = MediaType.APPLICATION_JSON
                content = """{"name":"Test name","content":"println(1);","language":"printscript","extension":".ps"}"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.id") { exists() }
                jsonPath("$.name") { value("Test name") }
                jsonPath("$.content") { value("println(1);") }
                jsonPath("$.language") { value("printscript") }
                jsonPath("$.version") { value("1.1") }
            }
    }

    @Test
    fun `a file upload without version gets the default one`() {
        mockMvc
            .multipart("/snippets") {
                file(MockMultipartFile("file", "suma.ps", "text/plain", "println(1);".toByteArray()))
                param("name", "suma")
                param("language", "printscript")
                asUser(OWNER)
            }.andExpect {
                status { isOk() }
                jsonPath("$.version") { value("1.1") }
            }
    }

    // omitirla esta bien; mandarla vacia es un error del que llama
    @Test
    fun `a blank version is still rejected`() {
        mockMvc
            .post("/snippets") {
                asUser(OWNER)
                contentType = MediaType.APPLICATION_JSON
                content = """{"name":"x","language":"printscript","version":" ","content":"println(1);"}"""
            }.andExpect {
                status { isBadRequest() }
                jsonPath("$.error") { value("El campo 'version' no puede estar vacío") }
            }
    }

    @Test
    fun `an invalid snippet returns 422 with the rule line and column and stores nothing`() {
        mockMvc
            .post("/snippets") {
                asUser(OWNER)
                contentType = MediaType.APPLICATION_JSON
                content = """{"name":"roto","language":"printscript","version":"1.1","content":"error"}"""
            }.andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.errors.length()") { value(1) }
                jsonPath("$.errors[0].message") { value("Expected ';'.") }
                jsonPath("$.errors[0].line") { value(2) }
                jsonPath("$.errors[0].column") { value(11) }
            }

        assertEquals(0, repository.count())
        assertTrue(contents.contents.isEmpty())
    }

    @Test
    fun `an unsupported language returns 400`() {
        mockMvc
            .post("/snippets") {
                asUser(OWNER)
                contentType = MediaType.APPLICATION_JSON
                content = """{"name":"x","language":"python","version":"3","content":"print(1)"}"""
            }.andExpect {
                status { isBadRequest() }
            }
    }

    @Test
    fun `a blank name returns 400`() {
        mockMvc
            .post("/snippets") {
                asUser(OWNER)
                contentType = MediaType.APPLICATION_JSON
                content = """{"name":" ","language":"printscript","version":"1.1","content":"println(1);"}"""
            }.andExpect {
                status { isBadRequest() }
                jsonPath("$.error") { value("El campo 'name' no puede estar vacío") }
            }
    }

    @Test
    fun `a request without user returns 401`() {
        mockMvc.get("/snippets").andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `if the permission cannot be granted nothing is left behind and it returns 502`() {
        permissions.failGrant = true

        mockMvc
            .post("/snippets") {
                asUser(OWNER)
                contentType = MediaType.APPLICATION_JSON
                content = """{"name":"x","language":"printscript","version":"1.1","content":"println(1);"}"""
            }.andExpect {
                status { isBadGateway() }
                jsonPath("$.error") { value("permission-service no responde") }
            }

        assertEquals(0, repository.count())
        assertTrue(contents.contents.isEmpty())
    }

    @Test
    fun `the owner and a shared user can see a snippet but a stranger gets 404`() {
        val id = createSnippet("suma", "println(1);")
        permissions.share(id, READER)

        for (user in listOf(OWNER, READER)) {
            mockMvc
                .get("/snippets/$id") { asUser(user) }
                .andExpect {
                    status { isOk() }
                    jsonPath("$.content") { value("println(1);") }
                }
        }
        mockMvc.get("/snippets/$id") { asUser(STRANGER) }.andExpect { status { isNotFound() } }
    }

    @Test
    fun `the owner can update the content from the editor`() {
        val id = createSnippet("suma", "println(1);")

        mockMvc
            .patch("/snippets/$id") {
                asUser(OWNER)
                contentType = MediaType.APPLICATION_JSON
                content = """{"name":"suma nueva","content":"println(2);"}"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.name") { value("suma nueva") }
                jsonPath("$.content") { value("println(2);") }
            }

        assertEquals("println(2);", contents.contents[id.toString()])
        assertEquals("suma nueva", repository.findById(id).get().name)
    }

    @Test
    fun `the owner can update the content from a file`() {
        val id = createSnippet("suma", "println(1);")

        mockMvc
            .multipart(HttpMethod.PATCH, "/snippets/$id") {
                file(MockMultipartFile("file", "suma.ps", "text/plain", "println(3);".toByteArray()))
                asUser(OWNER)
            }.andExpect {
                status { isOk() }
                jsonPath("$.name") { value("suma") }
                jsonPath("$.content") { value("println(3);") }
            }
    }

    @Test
    fun `an invalid update returns 422 and keeps the previous content`() {
        val id = createSnippet("suma", "println(1);")

        mockMvc
            .patch("/snippets/$id") {
                asUser(OWNER)
                contentType = MediaType.APPLICATION_JSON
                content = """{"content":"error"}"""
            }.andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.errors[0].line") { value(2) }
            }

        assertEquals("println(1);", contents.contents[id.toString()])
    }

    @Test
    fun `a shared user cannot update or delete the snippet`() {
        val id = createSnippet("suma", "println(1);")
        permissions.share(id, READER)

        mockMvc
            .patch("/snippets/$id") {
                asUser(READER)
                contentType = MediaType.APPLICATION_JSON
                content = """{"name":"mio"}"""
            }.andExpect { status { isForbidden() } }
        mockMvc.delete("/snippets/$id") { asUser(READER) }.andExpect { status { isForbidden() } }
    }

    @Test
    fun `the list filters by relation and name and is sorted by name`() {
        val mine = createSnippet("b suma", "println(1);")
        createSnippet("a resta", "println(2);")
        val shared = createSnippet("c suma ajena", "println(3);", owner = STRANGER)
        permissions.share(shared, OWNER)

        mockMvc
            .get("/snippets") {
                asUser(OWNER)
                param("relation", "ALL")
            }.andExpect {
                status { isOk() }
                jsonPath("$.length()") { value(3) }
                jsonPath("$[0].name") { value("a resta") }
            }
        mockMvc
            .get("/snippets") {
                asUser(OWNER)
                param("relation", "OWNED")
                param("name", "SUMA")
            }.andExpect {
                jsonPath("$.length()") { value(1) }
                jsonPath("$[0].id") { value(mine.toString()) }
            }
        mockMvc
            .get("/snippets") {
                asUser(OWNER)
                param("relation", "SHARED")
            }.andExpect {
                jsonPath("$.length()") { value(1) }
                jsonPath("$[0].id") { value(shared.toString()) }
            }
    }

    @Test
    fun `the owner can delete a snippet and it disappears from everywhere`() {
        val id = createSnippet("suma", "println(1);")

        mockMvc.delete("/snippets/$id") { asUser(OWNER) }.andExpect { status { isNoContent() } }

        assertNull(repository.findById(id).orElse(null))
        assertTrue(contents.contents.isEmpty())
        assertEquals(Access.NONE, permissions.accessOf(id, OWNER))
    }

    @Test
    fun `deleting a snippet also deletes the copy left by the bulk formatting`() {
        val id = createSnippet("suma", "println(1);")
        storeFormattedCopy(id)

        mockMvc.delete("/snippets/$id") { asUser(OWNER) }.andExpect { status { isNoContent() } }

        assertTrue(contents.contents.isEmpty())
    }

    // editar el codigo olvida la copia formateada (formattedKey = null) pero el blob sigue en el bucket
    @Test
    fun `deleting a snippet edited after being formatted also deletes the old formatted copy`() {
        val id = createSnippet("suma", "println(1);")
        storeFormattedCopy(id)
        mockMvc
            .patch("/snippets/$id") {
                asUser(OWNER)
                contentType = MediaType.APPLICATION_JSON
                content = """{"content":"println(2);"}"""
            }.andExpect { status { isOk() } }
        assertNull(repository.findById(id).get().formattedKey)

        mockMvc.delete("/snippets/$id") { asUser(OWNER) }.andExpect { status { isNoContent() } }

        assertTrue(contents.contents.isEmpty())
    }

    @Test
    fun `a new snippet says whether it complies with the lint rules`() {
        mockMvc
            .post("/snippets") {
                asUser(OWNER)
                contentType = MediaType.APPLICATION_JSON
                content =
                    """{"name":"ok","language":"printscript","version":"1.1","content":"let miVar: number = 1;"}"""
            }.andExpect { jsonPath("$.lintStatus") { value("COMPLIANT") } }
        mockMvc
            .post("/snippets") {
                asUser(OWNER)
                contentType = MediaType.APPLICATION_JSON
                content =
                    """{"name":"mal","language":"printscript","version":"1.1","content":"let mi_var: number = 1;"}"""
            }.andExpect { jsonPath("$.lintStatus") { value("NOT_COMPLIANT") } }
    }

    @Test
    fun `if linting fails the snippet is still created as pending`() {
        language.failLint = true

        mockMvc
            .post("/snippets") {
                asUser(OWNER)
                contentType = MediaType.APPLICATION_JSON
                content = """{"name":"x","language":"printscript","version":"1.1","content":"println(1);"}"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.lintStatus") { value("PENDING") }
            }
        assertEquals(1, repository.count())
    }

    @Test
    fun `updating the content lints the snippet again`() {
        val id = createSnippet("suma", "println(1);")

        mockMvc
            .patch("/snippets/$id") {
                asUser(OWNER)
                contentType = MediaType.APPLICATION_JSON
                content = """{"content":"let mi_var: number = 1;"}"""
            }.andExpect { jsonPath("$.lintStatus") { value("NOT_COMPLIANT") } }

        assertEquals(LintStatus.NOT_COMPLIANT, repository.findById(id).get().lintStatus)
    }

    @Test
    fun `renaming a snippet keeps its lint status`() {
        val id = createSnippet("suma", "let mi_var: number = 1;")
        // si el rename volviera a lintear, con printscript-service caido el snippet quedaria PENDING
        language.failLint = true

        mockMvc
            .patch("/snippets/$id") {
                asUser(OWNER)
                contentType = MediaType.APPLICATION_JSON
                content = """{"name":"suma con otro nombre"}"""
            }.andExpect { status { isOk() } }

        assertEquals(LintStatus.NOT_COMPLIANT, repository.findById(id).get().lintStatus)
    }

    @Test
    fun `changing only the version validates the stored code against the new version`() {
        val id = createSnippet("constante", "const x: number = 1;")

        mockMvc
            .patch("/snippets/$id") {
                asUser(OWNER)
                contentType = MediaType.APPLICATION_JSON
                content = """{"version":"1.0"}"""
            }.andExpect { status { isUnprocessableContent() } }

        assertEquals("1.1", repository.findById(id).get().version)
    }

    @Test
    fun `the list filters by language without caring about case`() {
        createSnippet("suma", "println(1);")

        mockMvc
            .get("/snippets") {
                asUser(OWNER)
                param("language", "PrintScript")
            }.andExpect { jsonPath("$.length()") { value(1) } }
        mockMvc
            .get("/snippets") {
                asUser(OWNER)
                param("language", "python")
            }.andExpect { jsonPath("$.length()") { value(0) } }
    }

    @Test
    fun `the list shows the lint status and filters by it`() {
        createSnippet("cumple", "println(1);")
        val failing = createSnippet("no cumple", "let mi_var: number = 1;")

        mockMvc
            .get("/snippets") { asUser(OWNER) }
            .andExpect {
                jsonPath("$[0].name") { value("cumple") }
                jsonPath("$[0].lintStatus") { value("COMPLIANT") }
            }
        mockMvc
            .get("/snippets") {
                asUser(OWNER)
                param("lintStatus", "NOT_COMPLIANT")
            }.andExpect {
                jsonPath("$.length()") { value(1) }
                jsonPath("$[0].id") { value(failing.toString()) }
            }
    }

    @Test
    fun `the list can be sorted by lint status`() {
        createSnippet("a", "let mi_var: number = 1;")
        createSnippet("b", "println(1);")

        mockMvc
            .get("/snippets") {
                asUser(OWNER)
                param("sort", "LINT_STATUS")
            }.andExpect {
                jsonPath("$[0].name") { value("b") }
                jsonPath("$[1].name") { value("a") }
            }
    }

    @Test
    fun `the list can be sorted by language in descending order`() {
        createSnippet("a", "println(1);")
        createSnippet("b", "println(2);", language = OTHER_LANGUAGE)

        mockMvc
            .get("/snippets") {
                asUser(OWNER)
                param("sort", "LANGUAGE")
                param("direction", "DESC")
            }.andExpect {
                jsonPath("$[0].language") { value("printscript") }
                jsonPath("$[1].language") { value(OTHER_LANGUAGE) }
            }
    }

    @Test
    fun `an unknown sort field returns 400`() {
        mockMvc
            .get("/snippets") {
                asUser(OWNER)
                param("sort", "fecha")
            }.andExpect { status { isBadRequest() } }
    }

    private fun createSnippet(
        name: String,
        content: String,
        owner: String = OWNER,
        language: String = "printscript",
    ): UUID = service.create(owner, CreateSnippetRequest(name, "", language, "1.1", content)).id

    // lo mismo que deja un formateo masivo terminado
    private fun storeFormattedCopy(id: UUID) {
        val snippet = repository.findById(id).get()
        contents.put(snippet.formattedContentKey, "println(1);\n")
        snippet.formattedKey = snippet.formattedContentKey
        repository.save(snippet)
    }
}
