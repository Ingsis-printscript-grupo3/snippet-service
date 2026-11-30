package org.snippetsearcher.snippet.job

import org.snippetsearcher.snippet.streams.BulkJobRequestMessage
import org.snippetsearcher.snippet.streams.FormatRequestMessage
import org.snippetsearcher.snippet.streams.FormatResultMessage
import org.snippetsearcher.snippet.streams.LintRequestMessage
import org.snippetsearcher.snippet.streams.LintResultMessage
import org.snippetsearcher.snippet.streams.StreamHandler
import org.snippetsearcher.snippet.streams.StreamNames
import org.snippetsearcher.snippet.streams.TestRequestMessage
import org.snippetsearcher.snippet.streams.TestResultMessage
import org.snippetsearcher.snippet.streams.TraceContext
import org.snippetsearcher.snippet.streams.addMessageIds
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper

// Cada handler deja los ids del mensaje como atributos de la transaccion en la que lo procesa el runner

@Component
class BulkJobFanOutHandler(
    private val fanOut: BulkJobFanOutService,
    private val objectMapper: ObjectMapper,
    private val traceContext: TraceContext,
) : StreamHandler {
    override val stream = StreamNames.BULK_JOB_REQUESTS
    override val group = StreamNames.SNIPPET_SERVICE_GROUP

    override fun handle(payload: String) {
        val msg = objectMapper.readValue(payload, BulkJobRequestMessage::class.java)
        traceContext.addMessageIds(jobId = msg.jobId)
        fanOut.fanOut(msg)
    }
}

@Component
class LintResultHandler(
    private val results: BulkJobResultService,
    private val objectMapper: ObjectMapper,
    private val traceContext: TraceContext,
) : StreamHandler {
    override val stream = StreamNames.LINT_RESULTS
    override val group = StreamNames.SNIPPET_SERVICE_GROUP

    override fun handle(payload: String) {
        val msg = objectMapper.readValue(payload, LintResultMessage::class.java)
        traceContext.addMessageIds(msg.snippetId, msg.jobId)
        results.applyLintResult(msg)
    }
}

@Component
class FormatResultHandler(
    private val results: BulkJobResultService,
    private val objectMapper: ObjectMapper,
    private val traceContext: TraceContext,
) : StreamHandler {
    override val stream = StreamNames.FORMAT_RESULTS
    override val group = StreamNames.SNIPPET_SERVICE_GROUP

    override fun handle(payload: String) {
        val msg = objectMapper.readValue(payload, FormatResultMessage::class.java)
        traceContext.addMessageIds(msg.snippetId, msg.jobId)
        results.applyFormatResult(msg)
    }
}

@Component
class TestResultHandler(
    private val results: BulkJobResultService,
    private val objectMapper: ObjectMapper,
    private val traceContext: TraceContext,
) : StreamHandler {
    override val stream = StreamNames.TEST_RESULTS
    override val group = StreamNames.SNIPPET_SERVICE_GROUP

    override fun handle(payload: String) {
        val msg = objectMapper.readValue(payload, TestResultMessage::class.java)
        traceContext.addMessageIds(msg.snippetId, msg.jobId, msg.testId)
        results.applyTestResult(msg)
    }
}

@Component
class LintDlqHandler(
    private val results: BulkJobResultService,
    private val objectMapper: ObjectMapper,
    private val traceContext: TraceContext,
) : StreamHandler {
    override val stream = StreamNames.LINT_REQUESTS_DLQ
    override val group = StreamNames.SNIPPET_SERVICE_GROUP

    override fun handle(payload: String) {
        val msg = objectMapper.readValue(payload, LintRequestMessage::class.java)
        traceContext.addMessageIds(msg.snippetId, msg.jobId)
        results.applyLintDlq(msg)
    }
}

@Component
class FormatDlqHandler(
    private val results: BulkJobResultService,
    private val objectMapper: ObjectMapper,
    private val traceContext: TraceContext,
) : StreamHandler {
    override val stream = StreamNames.FORMAT_REQUESTS_DLQ
    override val group = StreamNames.SNIPPET_SERVICE_GROUP

    override fun handle(payload: String) {
        val msg = objectMapper.readValue(payload, FormatRequestMessage::class.java)
        traceContext.addMessageIds(msg.snippetId, msg.jobId)
        results.applyFormatDlq(msg)
    }
}

@Component
class TestDlqHandler(
    private val results: BulkJobResultService,
    private val objectMapper: ObjectMapper,
    private val traceContext: TraceContext,
) : StreamHandler {
    override val stream = StreamNames.TEST_REQUESTS_DLQ
    override val group = StreamNames.SNIPPET_SERVICE_GROUP

    override fun handle(payload: String) {
        val msg = objectMapper.readValue(payload, TestRequestMessage::class.java)
        traceContext.addMessageIds(msg.snippetId, msg.jobId, msg.testId)
        results.applyTestDlq(msg)
    }
}
