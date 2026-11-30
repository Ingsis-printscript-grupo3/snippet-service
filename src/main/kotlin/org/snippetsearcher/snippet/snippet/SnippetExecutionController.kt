package org.snippetsearcher.snippet.snippet

import org.snippetsearcher.snippet.common.CurrentUser
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

// correr un snippet: basta con poder verlo, como los tests (US7). /executions es tambien el nombre del contrato
// interno de printscript-service, pero aca cuelga del snippet porque corre lo que esta guardado
@RestController
@RequestMapping("/snippets/{snippetId}/executions")
class SnippetExecutionController(
    private val service: SnippetExecutionService,
) {
    // 200 aunque el snippet falle al correr: lo que se pidio fue correrlo, y el resultado va adentro
    @PostMapping
    fun execute(
        @CurrentUser userId: String,
        @PathVariable snippetId: UUID,
        @RequestBody request: ExecuteSnippetRequest,
    ): ExecuteSnippetResponse = service.execute(userId, snippetId, request)
}
