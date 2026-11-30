package org.snippetsearcher.snippet.snippet

import org.snippetsearcher.snippet.language.LanguageRegistry
import org.snippetsearcher.snippet.language.SnippetError
import org.snippetsearcher.snippet.storage.ContentStore
import org.springframework.stereotype.Service
import java.util.UUID

// el boton Run de la UI: inputs son todos los que el usuario escribio hasta ahora, en orden
data class ExecuteSnippetRequest(
    val inputs: List<String> = emptyList(),
)

// waitingForInput dice que la UI tiene que pedir otro input y volver a correr con todos
data class ExecuteSnippetResponse(
    val outputs: List<String>,
    val errors: List<SnippetError>,
    val waitingForInput: Boolean,
    val inputPrompt: String?,
)

@Service
class SnippetExecutionService(
    private val access: SnippetAccess,
    private val languages: LanguageRegistry,
    private val contents: ContentStore,
) {
    // corre lo ultimo guardado, como los tests: lo que hay sin guardar en el editor no se ejecuta.
    // Cada input nuevo vuelve a correr todo desde cero (ADR-012 sin streaming): PrintScript no tiene loops
    // y arranca con el entorno vacio, asi que los mismos inputs dan la misma salida.
    // Sin transaccion: no escribe nada y no hay que retener una conexion mientras se espera la ejecucion
    fun execute(
        userId: String,
        snippetId: UUID,
        request: ExecuteSnippetRequest,
    ): ExecuteSnippetResponse {
        val snippet = access.readable(snippetId, userId)
        val content = contents.get(snippet.contentKey)
        val result = languages.get(snippet.language).execute(snippet.version, content, request.inputs)
        // el input faltante viene como error para que un test quede en ERROR; aca no es un error, es esperar
        val errors = if (result.waitingForInput) emptyList() else result.errors
        return ExecuteSnippetResponse(result.outputs, errors, result.waitingForInput, result.inputPrompt)
    }
}
