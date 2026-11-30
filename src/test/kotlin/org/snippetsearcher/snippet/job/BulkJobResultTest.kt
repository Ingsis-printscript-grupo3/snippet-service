package org.snippetsearcher.snippet.job

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.snippetsearcher.snippet.language.LintWarning
import org.snippetsearcher.snippet.language.SnippetError
import org.snippetsearcher.snippet.snippet.LintStatus
import org.snippetsearcher.snippet.snippet.Snippet
import org.snippetsearcher.snippet.snippet.SnippetRepository
import org.snippetsearcher.snippet.streams.FormatRequestMessage
import org.snippetsearcher.snippet.streams.FormatResultMessage
import org.snippetsearcher.snippet.streams.LintRequestMessage
import org.snippetsearcher.snippet.streams.LintResultMessage
import org.snippetsearcher.snippet.streams.TestRequestMessage
import org.snippetsearcher.snippet.streams.TestResultMessage
import org.snippetsearcher.snippet.support.FakeCollaborators
import org.snippetsearcher.snippet.support.TestEnvironment
import org.snippetsearcher.snippet.test.SnippetTest
import org.snippetsearcher.snippet.test.SnippetTestRepository
import org.snippetsearcher.snippet.test.TestStatus
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.data.repository.findByIdOrNull
import org.springframework.test.context.ActiveProfiles
import java.time.Instant
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

// Como se aplican los resultados que vuelven de printscript-service por Redis. Redis entrega cada mensaje al menos
// una vez, y un mensaje puede llegar tarde: despues de que el snippet cambio, o despues de que su item ya se
// resolvio. Estos tests fijan que esos casos no pisan un estado mas nuevo.
@SpringBootTest
@ActiveProfiles("test")
@Import(FakeCollaborators::class)
class BulkJobResultTest(
    @Autowired private val results: BulkJobResultService,
    @Autowired private val snippets: SnippetRepository,
    @Autowired private val jobs: BulkJobRepository,
    @Autowired private val items: BulkJobItemRepository,
    @Autowired private val tests: SnippetTestRepository,
    @Autowired private val environment: TestEnvironment,
) {
    @BeforeEach
    @AfterEach
    fun cleanUp() = environment.reset()

    @Test
    fun `only the first lint result of an item counts`() {
        val snippet = seedSnippet()
        val jobId = runningJobFor("LINT", snippet)

        results.applyLintResult(LintResultMessage(jobId, snippet.id, snippet.updatedAt, emptyList(), emptyList()))
        results.applyLintResult(LintResultMessage(jobId, snippet.id, snippet.updatedAt, listOf(WARNING), emptyList()))

        assertEquals(LintStatus.COMPLIANT, lintStatusOf(snippet))
        assertEquals(1, job(jobId).done)
    }

    @Test
    fun `a lint dlq copy that arrives after the result does not fail the snippet`() {
        val snippet = seedSnippet()
        val jobId = runningJobFor("LINT", snippet)

        results.applyLintResult(LintResultMessage(jobId, snippet.id, snippet.updatedAt, emptyList(), emptyList()))
        results.applyLintDlq(LintRequestMessage(jobId, USER, snippet.id, snippet.updatedAt, LANGUAGE, VERSION, ""))

        assertEquals(LintStatus.COMPLIANT, lintStatusOf(snippet))
        assertEquals(0, job(jobId).failed)
    }

    @Test
    fun `a format result that reports errors fails the item and keeps no formatted copy`() {
        val snippet = seedSnippet()
        val jobId = runningJobFor("FORMAT", snippet)

        results.applyFormatResult(FormatResultMessage(jobId, snippet.id, snippet.updatedAt, null, listOf(ERROR)))

        assertEquals(1, job(jobId).failed)
        assertNull(snippets.findByIdOrNull(snippet.id)!!.formattedKey)
    }

    @Test
    fun `a format result for an old version of the snippet is not stored`() {
        val snippet = seedSnippet()
        val jobId = runningJobFor("FORMAT", snippet)
        val oldVersion = snippet.updatedAt.minusSeconds(10)

        results.applyFormatResult(FormatResultMessage(jobId, snippet.id, oldVersion, FORMATTED, emptyList()))

        assertNull(snippets.findByIdOrNull(snippet.id)!!.formattedKey)
        assertEquals(BulkJobStatus.DONE, job(jobId).status)
    }

    @Test
    fun `a format dlq copy that arrives after the result does not fail the item`() {
        val snippet = seedSnippet()
        val jobId = runningJobFor("FORMAT", snippet)

        results.applyFormatResult(FormatResultMessage(jobId, snippet.id, snippet.updatedAt, FORMATTED, emptyList()))
        results.applyFormatDlq(FormatRequestMessage(jobId, USER, snippet.id, snippet.updatedAt, LANGUAGE, VERSION, ""))

        assertEquals(1, job(jobId).done)
        assertEquals(0, job(jobId).failed)
    }

    @Test
    fun `a test result for an old version of the snippet is ignored`() {
        val snippet = seedSnippet()
        val test = seedTest(snippet)
        val oldVersion = snippet.updatedAt.minusSeconds(10)

        results.applyTestResult(TestResultMessage(null, snippet.id, oldVersion, test.id, "FAILED", listOf("2")))

        assertEquals(TestStatus.PENDING, tests.findByIdOrNull(test.id)!!.status)
    }

    // el usuario puede borrar un test mientras printscript-service lo esta corriendo
    @Test
    fun `a test result for a test deleted meanwhile is dropped`() {
        val snippet = seedSnippet()
        val otherTest = seedTest(snippet)
        val result = TestResultMessage(null, snippet.id, snippet.updatedAt, UUID.randomUUID(), "PASSED", emptyList())

        results.applyTestResult(result)

        // el resultado no reaparece como test nuevo ni le cae a otro test del mismo snippet
        assertEquals(1, tests.count())
        assertEquals(TestStatus.PENDING, tests.findByIdOrNull(otherTest.id)!!.status)
    }

    @Test
    fun `a test whose request ends in the dlq is marked as error`() {
        val snippet = seedSnippet()
        val test = seedTest(snippet)

        results.applyTestDlq(testRequest(snippet, test, snippet.updatedAt))

        val saved = tests.findByIdOrNull(test.id)!!
        assertEquals(TestStatus.ERROR, saved.status)
        assertNotNull(saved.lastRunAt)
    }

    @Test
    fun `a test dlq copy for an old version of the snippet is ignored`() {
        val snippet = seedSnippet()
        val test = seedTest(snippet)

        results.applyTestDlq(testRequest(snippet, test, snippet.updatedAt.minusSeconds(10)))

        assertEquals(TestStatus.PENDING, tests.findByIdOrNull(test.id)!!.status)
    }

    private fun seedSnippet(): Snippet {
        val now = Instant.now()
        return snippets.save(
            Snippet(
                id = UUID.randomUUID(),
                name = "s-${UUID.randomUUID()}",
                description = "",
                language = LANGUAGE,
                version = VERSION,
                ownerId = USER,
                createdAt = now,
                updatedAt = now,
                lintStatus = LintStatus.PENDING,
            ),
        )
    }

    // un job con un solo item pendiente: el del snippet
    private fun runningJobFor(
        type: String,
        snippet: Snippet,
    ): UUID {
        val jobId = UUID.randomUUID()
        jobs.save(BulkJob(jobId, USER, type, LANGUAGE, total = 1, createdAt = Instant.now()))
        items.save(BulkJobItem(BulkJobItemId(jobId, snippet.id), BulkJobItemStatus.PENDING))
        return jobId
    }

    private fun seedTest(snippet: Snippet): SnippetTest =
        tests.save(SnippetTest(UUID.randomUUID(), snippet.id, "t1", "[]", """["1"]""", TestStatus.PENDING))

    private fun testRequest(
        snippet: Snippet,
        test: SnippetTest,
        version: Instant,
    ) = TestRequestMessage(null, USER, snippet.id, version, test.id, LANGUAGE, VERSION, "")

    private fun job(id: UUID): BulkJob = jobs.findByIdOrNull(id)!!

    private fun lintStatusOf(snippet: Snippet): LintStatus = snippets.findByIdOrNull(snippet.id)!!.lintStatus

    companion object {
        private const val USER = "auth0|owner"
        private const val LANGUAGE = "printscript"
        private const val VERSION = "1.0"
        private const val FORMATTED = "let x: number = 1;"
        private val WARNING = LintWarning("identifier not in camelCase", 1, 5)
        private val ERROR = SnippetError("expected ';'", 1, 10, 1, 11)
    }
}
