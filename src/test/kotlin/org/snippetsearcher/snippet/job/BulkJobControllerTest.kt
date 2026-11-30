package org.snippetsearcher.snippet.job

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
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import java.time.Instant
import java.util.UUID

private const val OWNER = "auth0|owner"
private const val STRANGER = "auth0|stranger"

// GET /jobs/{id}: el progreso de un cambio de reglas, para el que lo pidio y para nadie mas
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(FakeCollaborators::class)
class BulkJobControllerTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val jobs: BulkJobRepository,
    @Autowired private val environment: TestEnvironment,
) {
    @BeforeEach
    @AfterEach
    fun cleanUp() = environment.reset()

    @Test
    fun `the user who started a job sees its progress`() {
        val job = jobOf(OWNER, total = 3, done = 2)

        mockMvc
            .get("/jobs/${job.id}") { asUser(OWNER) }
            .andExpect {
                status { isOk() }
                jsonPath("$.total") { value(3) }
                jsonPath("$.done") { value(2) }
                jsonPath("$.status") { value("RUNNING") }
            }
    }

    // 404 y no 403: decir "existe pero no es tuyo" ya le cuenta algo a quien no deberia saberlo
    @Test
    fun `the job of another user is reported as not found`() {
        val job = jobOf(OWNER)

        mockMvc
            .get("/jobs/${job.id}") { asUser(STRANGER) }
            .andExpect { status { isNotFound() } }
    }

    @Test
    fun `an unknown job is not found`() {
        mockMvc
            .get("/jobs/${UUID.randomUUID()}") { asUser(OWNER) }
            .andExpect { status { isNotFound() } }
    }

    private fun jobOf(
        userId: String,
        total: Int = 0,
        done: Int = 0,
    ): BulkJob {
        val job = BulkJob(UUID.randomUUID(), userId, "LINT", "printscript", total, done, createdAt = Instant.now())
        return jobs.save(job)
    }
}
