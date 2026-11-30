package org.snippetsearcher.snippet.streams

import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.springframework.data.domain.Range
import org.springframework.data.redis.connection.RedisStandaloneConfiguration
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory
import org.springframework.data.redis.connection.stream.Consumer
import org.springframework.data.redis.connection.stream.ReadOffset
import org.springframework.data.redis.connection.stream.RecordId
import org.springframework.data.redis.connection.stream.StreamOffset
import org.springframework.data.redis.connection.stream.StreamReadOptions
import org.springframework.data.redis.core.StringRedisTemplate
import org.testcontainers.containers.GenericContainer
import org.testcontainers.utility.DockerImageName
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// El runner contra un Redis de verdad, en un contenedor. El ack, el reclamo de pendientes, la DLQ y el NOGROUP
// son comportamiento de Redis: con un fake se probaria lo que el fake cree que hace Redis. Necesita Docker.
//
// El runner no corre solo: el poll automatico arranca recien a la hora, y cada test llama a pollAll() cuando
// quiere. Asi no hay sleeps ni carreras. La excepcion es el test del scheduler, que espera con un timeout.
//
// El runner es el mismo codigo en snippet-service y en printscript-service, y este test tambien: los dos archivos
// solo difieren en el package. Si se cambia uno, cambiar el otro.
class RedisStreamRunnerTest {
    private val runners = mutableListOf<RedisStreamRunner>()

    @AfterEach
    fun cleanUp() {
        runners.forEach { it.stop() }
        redis.connectionFactory!!.connection.use { it.serverCommands().flushAll() }
    }

    @Test
    fun `a handled message is acknowledged`() {
        val handler = RecordingHandler()
        val runner = startedRunner(handler)

        publish("hello")
        pollUntil(runner) { handler.handled.isNotEmpty() }

        assertEquals(listOf("hello"), handler.handled)
        assertEquals(0, pendingCount())
    }

    @Test
    fun `a message that always fails ends in the dlq after the last delivery`() {
        val handler = RecordingHandler(failuresBeforeSuccess = mapOf("broken" to Int.MAX_VALUE))
        val runner = startedRunner(handler)

        publish("broken")
        pollUntil(runner) { dlqPayloads().isNotEmpty() }

        assertEquals(listOf("broken"), dlqPayloads())
        assertEquals(MAX_DELIVERIES, handler.attemptsOf("broken"))
        assertEquals(0, pendingCount())
    }

    // el consumidor que no define DLQ no tira nada: el mensaje sigue pendiente y se vuelve a intentar
    @Test
    fun `without a dlq a message that keeps failing stays pending instead of being dropped`() {
        val handler = RecordingHandler(dlqStream = null, failuresBeforeSuccess = mapOf("broken" to Int.MAX_VALUE))
        val runner = startedRunner(handler)

        publish("broken")
        repeat(MAX_POLLS) { runner.pollAll() }

        assertEquals(1, pendingCount())
        assertTrue(handler.attemptsOf("broken") > MAX_DELIVERIES)
        assertTrue(dlqPayloads().isEmpty())
    }

    @Test
    fun `a message that fails once is retried and does not reach the dlq`() {
        val handler = RecordingHandler(failuresBeforeSuccess = mapOf("flaky" to 1))
        val runner = startedRunner(handler)

        publish("flaky")
        pollUntil(runner) { handler.handled.isNotEmpty() }

        assertEquals(listOf("flaky"), handler.handled)
        assertEquals(0, pendingCount())
        assertTrue(dlqPayloads().isEmpty())
    }

    // el caso de la defensa: un worker se cae despues de leer un mensaje y antes de confirmarlo
    @Test
    fun `a message left by a worker that crashed midway is taken over by another one`() {
        val handler = RecordingHandler()
        val runner = startedRunner(handler)
        val id = publish("job")
        deliverToCrashedWorker(id, times = 1)

        pollUntil(runner) { handler.handled.isNotEmpty() }

        assertEquals(listOf("job"), handler.handled)
        assertEquals(0, pendingCount())
    }

    @Test
    fun `a failing message does not hold back the ones behind it`() {
        val handler = RecordingHandler(failuresBeforeSuccess = mapOf("broken" to Int.MAX_VALUE))
        val runner = startedRunner(handler)

        publish("broken")
        publish("fine")
        pollUntil(runner) { handler.handled.isNotEmpty() }

        assertEquals(listOf("fine"), handler.handled)
    }

    // un servicio consume varios streams con el mismo runner: que uno falle no puede dejar a los demas sin leer
    @Test
    fun `a stream that keeps failing does not stop the others from being consumed`() {
        val broken = RecordingHandler(stream = OTHER_STREAM)
        val healthy = RecordingHandler()
        val runner = runner(broken, healthy).also { it.start() }
        // la clave deja de ser un stream: cada lectura de ese stream falla con WRONGTYPE
        redis.opsForValue().set(OTHER_STREAM, "not a stream anymore")

        publish("hello")
        pollUntil(runner) { healthy.handled.isNotEmpty() }

        assertEquals(listOf("hello"), healthy.handled)
    }

    @Test
    fun `a record without payload is acknowledged without reaching the handler`() {
        val handler = RecordingHandler()
        val runner = startedRunner(handler)

        redis.opsForStream<String, String>().add(STREAM, mapOf("something-else" to "x"))
        publish("behind it")
        pollUntil(runner) { handler.handled.isNotEmpty() }

        assertEquals(listOf("behind it"), handler.attempts)
        assertEquals(0, pendingCount())
    }

    @Test
    fun `a message published while the service was down is handled when it starts`() {
        val handler = RecordingHandler()
        publish("queued")

        val runner = startedRunner(handler)
        pollUntil(runner) { handler.handled.isNotEmpty() }

        assertEquals(listOf("queued"), handler.handled)
    }

    // el caso de un Redis que se reinicia sin datos: el stream y el grupo desaparecen, y el poll siguiente
    // recibe NOGROUP
    @Test
    fun `when redis loses the stream the group is created again and consuming goes on`() {
        val handler = RecordingHandler()
        val runner = startedRunner(handler)
        redis.delete(STREAM)

        publish("after the restart")
        pollUntil(runner) { handler.handled.isNotEmpty() }

        assertEquals(listOf("after the restart"), handler.handled)
    }

    // en produccion min-idle es de 30 s: un mensaje que fallo no se reintenta en el acto, se le da tiempo
    @Test
    fun `a failed message is not retried before it has been idle long enough`() {
        val handler = RecordingHandler(failuresBeforeSuccess = mapOf("broken" to Int.MAX_VALUE))
        val runner = runner(handler, minIdleMs = ONE_HOUR_MS).also { it.start() }

        publish("broken")
        repeat(MAX_POLLS) { runner.pollAll() }

        assertEquals(1, handler.attemptsOf("broken"))
        assertEquals(1, pendingCount())
        assertTrue(dlqPayloads().isEmpty())
    }

    // el camino a la DLQ no pasa por XCLAIM, que es el que respeta min-idle en el reintento: sin esperar, un mensaje
    // que otro worker todavia esta procesando en su ultima entrega se iria a la DLQ
    @Test
    fun `a message on its last delivery waits until idle before going to the dlq`() {
        val handler = RecordingHandler(failuresBeforeSuccess = mapOf("broken" to Int.MAX_VALUE))
        val runner = runner(handler, minIdleMs = ONE_HOUR_MS, maxDeliveries = 1).also { it.start() }

        publish("broken")
        repeat(MAX_POLLS) { runner.pollAll() }

        assertTrue(dlqPayloads().isEmpty())
        assertEquals(1, pendingCount())
    }

    // el recorte de los streams puede borrar un mensaje que todavia estaba pendiente: cuando le toca la DLQ no hay
    // nada que copiar, pero igual tiene que salir de pendientes para no reclamarse para siempre
    @Test
    fun `a message trimmed from the stream before reaching the dlq is dropped`() {
        val handler = RecordingHandler()
        val runner = startedRunner(handler)
        val id = publish("broken")
        deliverToCrashedWorker(id, times = MAX_DELIVERIES)
        redis.opsForStream<String, String>().delete(STREAM, id)

        pollUntil(runner) { pendingCount() == 0L }

        assertTrue(dlqPayloads().isEmpty())
        assertTrue(handler.attempts.isEmpty())
    }

    @Test
    fun `a service with no consumers does not start polling`() {
        val runner = runner(pollDelayMs = FAST_POLL_MS)

        runner.start()

        assertFalse(runner.isRunning)
    }

    @Test
    fun `once started the runner polls on its own`() {
        val handled = CountDownLatch(1)
        val handler = RecordingHandler(onHandled = { handled.countDown() })
        val runner = runner(handler, pollDelayMs = FAST_POLL_MS).also { it.start() }

        publish("hello")

        assertTrue(runner.isRunning)
        assertTrue(handled.await(WAIT_SECONDS, TimeUnit.SECONDS), "the runner did not handle the message on its own")
    }

    // ADR-015: el pedido HTTP que publico el mensaje y el worker que lo procesa quedan en la misma traza
    @Test
    fun `a message published inside a trace is handled in a transaction that continues that trace`() {
        val tracing = RecordingTraceContext(outgoing = TRACE)
        val handledIn = CopyOnWriteArrayList<RecordingTraceContext.Transaction?>()
        val handler = RecordingHandler(onHandled = { handledIn += tracing.active })
        val runner = runner(handler, traceContext = tracing).also { it.start() }

        RedisStreamProducer(redis, jacksonObjectMapper(), tracing).publish(STREAM, "hello")
        pollUntil(runner) { handler.handled.isNotEmpty() }

        assertEquals(
            listOf<RecordingTraceContext.Transaction?>(RecordingTraceContext.Transaction(STREAM, TRACE)),
            handledIn.toList(),
        )
    }

    // los campos de la traza van al lado de payload: un consumidor que solo lee payload no nota la diferencia
    @Test
    fun `the trace travels next to the payload, which is written as before`() {
        val producer = RedisStreamProducer(redis, jacksonObjectMapper(), RecordingTraceContext(outgoing = TRACE))

        producer.publish(STREAM, mapOf("snippetId" to "s1"))

        assertEquals(listOf(TRACE + ("payload" to """{"snippetId":"s1"}""")), records(STREAM))
    }

    @Test
    fun `without the new relic agent a message is published with only its payload`() {
        RedisStreamProducer(redis, jacksonObjectMapper(), NewRelicTraceContext()).publish(STREAM, "hello")

        assertEquals(listOf(mapOf("payload" to "hello")), records(STREAM))
    }

    @Test
    fun `a message taken over from a crashed worker continues the trace it was published with`() {
        val tracing = RecordingTraceContext()
        val handledIn = CopyOnWriteArrayList<RecordingTraceContext.Transaction?>()
        val handler = RecordingHandler(onHandled = { handledIn += tracing.active })
        val runner = runner(handler, traceContext = tracing).also { it.start() }
        val id = publish("job", trace = TRACE)
        deliverToCrashedWorker(id, times = 1)

        pollUntil(runner) { handler.handled.isNotEmpty() }

        assertEquals(
            listOf<RecordingTraceContext.Transaction?>(RecordingTraceContext.Transaction(STREAM, TRACE)),
            handledIn.toList(),
        )
    }

    // asi el fallo cuenta en el error rate del servicio en APM, y no queda solo como una linea de log
    @Test
    fun `a failing message is reported as an error of its own transaction`() {
        val tracing = RecordingTraceContext()
        val handler = RecordingHandler(failuresBeforeSuccess = mapOf("flaky" to 1))
        val runner = runner(handler, traceContext = tracing).also { it.start() }

        publish("flaky", trace = TRACE)
        pollUntil(runner) { handler.handled.isNotEmpty() }

        val (transaction, error) = tracing.errors.single()
        assertEquals(RecordingTraceContext.Transaction(STREAM, TRACE), transaction)
        assertEquals("fails on purpose", error.message)
    }

    // quien lea la DLQ sigue en la traza del pedido original, no en una nueva
    @Test
    fun `a message moved to the dlq keeps the trace it was published with`() {
        val handler = RecordingHandler(failuresBeforeSuccess = mapOf("broken" to Int.MAX_VALUE))
        val runner = runner(handler, traceContext = RecordingTraceContext()).also { it.start() }

        publish("broken", trace = TRACE)
        pollUntil(runner) { dlqPayloads().isNotEmpty() }

        assertEquals(listOf(TRACE + ("payload" to "broken")), records(DLQ))
    }

    // una transaccion por mensaje y no por poll: el poll corre cuatro veces por segundo aunque no haya nada
    @Test
    fun `polling an empty stream opens no transaction`() {
        val tracing = RecordingTraceContext()
        val runner = runner(RecordingHandler(), traceContext = tracing).also { it.start() }

        repeat(MAX_POLLS) { runner.pollAll() }

        assertTrue(tracing.transactions.isEmpty())
    }

    private fun runner(
        vararg handlers: StreamHandler,
        pollDelayMs: Long = ONE_HOUR_MS,
        // 0: un mensaje sin ack se puede reclamar en el mismo poll, sin esperar los 30 s de produccion
        minIdleMs: Long = 0,
        maxDeliveries: Int = MAX_DELIVERIES,
        // por defecto el de produccion, sin agente: es el caso de local y de los tests, donde no hace nada
        traceContext: TraceContext = NewRelicTraceContext(),
    ): RedisStreamRunner =
        RedisStreamRunner(
            redis = redis,
            traceContext = traceContext,
            handlers = handlers.toList(),
            minIdleMs = minIdleMs,
            maxDeliveries = maxDeliveries.toLong(),
            pollDelayMs = pollDelayMs,
        ).also { runners += it }

    // start() crea los grupos. El poll automatico queda para dentro de una hora: lo maneja el test
    private fun startedRunner(handler: StreamHandler): RedisStreamRunner = runner(handler).also { it.start() }

    // cuantos polls hacen falta es asunto del runner, no del test: se espera el resultado, con un tope
    private fun pollUntil(
        runner: RedisStreamRunner,
        done: () -> Boolean,
    ) {
        repeat(MAX_POLLS) {
            if (done()) return
            runner.pollAll()
        }
        check(done()) { "the expected state was not reached after $MAX_POLLS polls" }
    }

    // otro consumidor del grupo lee el mensaje y nunca lo confirma, como un worker que se cayo a mitad de camino.
    // Cada entrega extra es un XCLAIM, que es lo que suma al contador de entregas de Redis
    private fun deliverToCrashedWorker(
        id: RecordId,
        times: Int,
    ) {
        val ops = redis.opsForStream<String, String>()
        ops.read(
            Consumer.from(GROUP, CRASHED_WORKER),
            StreamReadOptions.empty().count(1),
            StreamOffset.create(STREAM, ReadOffset.lastConsumed()),
        )
        repeat(times - 1) { ops.claim(STREAM, GROUP, CRASHED_WORKER, Duration.ZERO, id) }
    }

    // trace: los campos que el productor agrega cuando publica dentro de una traza
    private fun publish(
        payload: String,
        trace: Map<String, String> = emptyMap(),
    ): RecordId {
        val id = redis.opsForStream<String, String>().add(STREAM, trace + ("payload" to payload))
        return checkNotNull(id) { "redis did not return an id for the message" }
    }

    private fun pendingCount(): Long = redis.opsForStream<String, String>().pending(STREAM, GROUP).totalPendingMessages

    private fun dlqPayloads(): List<String?> =
        redis.opsForStream<String, String>().range(DLQ, Range.unbounded<String>())!!.map { it.value["payload"] }

    private fun records(stream: String): List<Map<String, String>> =
        redis.opsForStream<String, String>().range(stream, Range.unbounded<String>())!!.map { it.value }

    // falla las primeras N veces que recibe cada payload; despues lo procesa
    private class RecordingHandler(
        override val stream: String = STREAM,
        override val dlqStream: String? = DLQ,
        private val failuresBeforeSuccess: Map<String, Int> = emptyMap(),
        private val onHandled: () -> Unit = {},
    ) : StreamHandler {
        override val group = GROUP

        // el test del scheduler los lee desde otro hilo
        val attempts = CopyOnWriteArrayList<String>()
        val handled = CopyOnWriteArrayList<String>()

        fun attemptsOf(payload: String): Int = attempts.count { it == payload }

        override fun handle(payload: String) {
            attempts += payload
            check(attemptsOf(payload) > failuresBeforeSuccess.getOrDefault(payload, 0)) { "fails on purpose" }
            handled += payload
            onHandled()
        }
    }

    // GenericContainer pide su propio tipo como parametro: una subclase es la forma de nombrarlo en Kotlin
    private class RedisContainer : GenericContainer<RedisContainer>(DockerImageName.parse("redis:7-alpine"))

    companion object {
        // nombres neutros: no son streams de produccion, y asi el archivo es igual en los dos servicios
        private const val STREAM = "runner-test"
        private const val OTHER_STREAM = "runner-test-other"
        private const val GROUP = "runner-test-group"
        private const val DLQ = "runner-test-dlq"
        private const val CRASHED_WORKER = "crashed-worker"
        private const val MAX_DELIVERIES = 3
        private const val MAX_POLLS = 10
        private const val ONE_HOUR_MS = 3_600_000L
        private const val FAST_POLL_MS = 50L
        private const val WAIT_SECONDS = 10L
        private const val REDIS_PORT = 6379

        // como los que escribe el agente: traceparent es W3C Trace Context, newrelic es el formato propio
        private val TRACE =
            mapOf(
                "traceparent" to "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01",
                "newrelic" to "eyJ2IjpbMCwxXX0=",
            )

        // la misma imagen que corre en el stack
        private val container = RedisContainer().withExposedPorts(REDIS_PORT)
        private lateinit var connectionFactory: LettuceConnectionFactory
        private lateinit var redis: StringRedisTemplate

        @JvmStatic
        @BeforeAll
        fun startRedis() {
            container.start()
            val address = RedisStandaloneConfiguration(container.host, container.getMappedPort(REDIS_PORT))
            connectionFactory = LettuceConnectionFactory(address)
            connectionFactory.afterPropertiesSet()
            connectionFactory.start()
            redis = StringRedisTemplate(connectionFactory)
        }

        @JvmStatic
        @AfterAll
        fun stopRedis() {
            connectionFactory.destroy()
            container.stop()
        }
    }
}
