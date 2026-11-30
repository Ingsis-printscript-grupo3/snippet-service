package org.snippetsearcher.snippet.streams

import org.springframework.data.redis.connection.stream.RecordId
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import tools.jackson.databind.ObjectMapper

interface StreamProducer {
    fun publish(
        stream: String,
        payload: Any,
    ): RecordId?
}

// onPublished corre recien cuando el mensaje salio a Redis: ahi va el log de "encolado". Si la transaccion
// hace rollback el mensaje no sale, y un log escrito antes diria algo que no paso
fun StreamProducer.publishAfterCommit(
    stream: String,
    payload: Any,
    onPublished: () -> Unit = {},
) {
    if (!TransactionSynchronizationManager.isActualTransactionActive()) {
        publish(stream, payload)
        onPublished()
        return
    }
    TransactionSynchronizationManager.registerSynchronization(
        object : TransactionSynchronization {
            override fun afterCommit() {
                publish(stream, payload)
                onPublished()
            }
        },
    )
}

@Component
class RedisStreamProducer(
    private val redis: StringRedisTemplate,
    private val objectMapper: ObjectMapper,
    private val traceContext: TraceContext,
) : StreamProducer {
    // los campos de la traza van al lado de payload, no adentro: un consumidor que solo lee payload los ignora
    override fun publish(
        stream: String,
        payload: Any,
    ): RecordId? {
        val json = if (payload is String) payload else objectMapper.writeValueAsString(payload)
        val fields = traceContext.outgoingFields() + ("payload" to json)
        return redis.opsForStream<String, String>().add(stream, fields)
    }
}
