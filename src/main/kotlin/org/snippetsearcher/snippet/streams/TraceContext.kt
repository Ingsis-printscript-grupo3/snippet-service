package org.snippetsearcher.snippet.streams

import com.newrelic.api.agent.ConcurrentHashMapHeaders
import com.newrelic.api.agent.HeaderType
import com.newrelic.api.agent.NewRelic
import com.newrelic.api.agent.Trace
import com.newrelic.api.agent.TransportType
import org.springframework.stereotype.Component
import java.util.UUID

// Lo que los streams necesitan del agente de New Relic para que una traza cruce Redis (ADR-015).
// Redis no tiene headers como HTTP: el mensaje es un mapa de campos, y la traza viaja en campos propios
// (traceparent, tracestate, newrelic) al lado de payload. El JSON de payload no cambia.
interface TraceContext {
    // los campos que identifican la traza actual, para escribirlos en el mensaje. Vacio si no hay traza
    fun outgoingFields(): Map<String, String>

    // procesa un mensaje en una transaccion propia que continua la traza de quien lo publico
    fun <T> inMessageTransaction(
        stream: String,
        fields: Map<String, String>,
        block: () -> T,
    ): T

    // marca el error en la transaccion actual, para que cuente en el error rate del servicio
    fun noticeError(error: Throwable)

    // atributos de negocio en la transaccion actual (snippetId, jobId, testId), para buscar trazas por ellos
    fun addAttributes(attributes: Map<String, Any?>)
}

// Sin el agente (en local y en los tests) los metodos de la API no hacen nada: no hay campos que escribir,
// el bloque corre igual y el mensaje sale como siempre. Por eso no hace falta preguntar si el agente esta
@Component
class NewRelicTraceContext : TraceContext {
    override fun outgoingFields(): Map<String, String> {
        val headers = ConcurrentHashMapHeaders.build(HeaderType.MESSAGE)
        NewRelic.getAgent().transaction.insertDistributedTraceHeaders(headers)
        return headers.mapCopy.mapValues { (_, values) -> values.first() }
    }

    // dispatcher = true: el agente abre una transaccion al entrar, aunque este hilo no venga de un pedido HTTP.
    // Una por mensaje y no por poll: el poll corre cuatro veces por segundo aunque no haya nada.
    // No puede ser inline: el agente instrumenta este metodo, y un inline se copia en quien lo llama
    @Trace(dispatcher = true)
    override fun <T> inMessageTransaction(
        stream: String,
        fields: Map<String, String>,
        block: () -> T,
    ): T {
        NewRelic.setTransactionName(TRANSACTION_CATEGORY, "/$stream")
        val headers = ConcurrentHashMapHeaders.buildFromFlatMap(HeaderType.MESSAGE, fields)
        NewRelic.getAgent().transaction.acceptDistributedTraceHeaders(TransportType.Queue, headers)
        return block()
    }

    override fun noticeError(error: Throwable) = NewRelic.noticeError(error)

    override fun addAttributes(attributes: Map<String, Any?>) {
        attributes.forEach { (key, value) -> if (value != null) NewRelic.addCustomParameter(key, value.toString()) }
    }

    companion object {
        // la transaccion se ve en APM como OtherTransaction/RedisStream/<stream>
        private const val TRANSACTION_CATEGORY = "RedisStream"
    }
}

// los ids de negocio de un mensaje, como atributos de la transaccion: permiten buscar en New Relic las trazas de
// un snippet. Los que no tiene el mensaje (null) no se agregan
fun TraceContext.addMessageIds(
    snippetId: UUID? = null,
    jobId: UUID? = null,
    testId: UUID? = null,
) = addAttributes(mapOf("snippetId" to snippetId, "jobId" to jobId, "testId" to testId))
