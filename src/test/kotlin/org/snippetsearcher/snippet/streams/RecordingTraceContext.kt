package org.snippetsearcher.snippet.streams

import java.util.concurrent.CopyOnWriteArrayList

// Un spy (Meszaros) del agente de New Relic: el agente no es nuestro, asi que se dobla; Redis no se dobla, va
// de verdad. Da campos de traza fijos al publicar y anota en que transaccion
// paso cada cosa. El agente de verdad solo existe en la imagen de Docker.
//
// Igual en snippet-service y en printscript-service, salvo el package. Si se cambia uno, cambiar el otro.
class RecordingTraceContext(
    private val outgoing: Map<String, String> = emptyMap(),
) : TraceContext {
    data class Transaction(
        val stream: String,
        val fields: Map<String, String>,
    )

    // los tests del scheduler los leen desde otro hilo
    val transactions = CopyOnWriteArrayList<Transaction>()
    val errors = CopyOnWriteArrayList<Pair<Transaction?, Throwable>>()
    val attributes = CopyOnWriteArrayList<Map<String, Any?>>()

    // la transaccion abierta en este momento, null fuera de un mensaje
    @Volatile
    var active: Transaction? = null
        private set

    override fun outgoingFields(): Map<String, String> = outgoing

    override fun <T> inMessageTransaction(
        stream: String,
        fields: Map<String, String>,
        block: () -> T,
    ): T {
        val transaction = Transaction(stream, fields)
        transactions += transaction
        active = transaction
        try {
            return block()
        } finally {
            active = null
        }
    }

    override fun noticeError(error: Throwable) {
        errors += active to error
    }

    override fun addAttributes(attributes: Map<String, Any?>) {
        this.attributes += attributes
    }
}
