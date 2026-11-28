package org.snippetsearcher.snippet.snippet

import org.snippetsearcher.snippet.common.InvalidRequestException
import org.snippetsearcher.snippet.storage.ContentStore
import org.springframework.stereotype.Service
import java.util.UUID

data class ShareSnippetRequest(
    val userId: String = "",
)

// US7. Compartir da lectura: el otro usuario ve el snippet, lo descarga y corre sus tests, pero no
// lo modifica ni lo vuelve a compartir. El permiso vive en el permission-service, aca no se guarda nada
@Service
class SnippetShareService(
    private val access: SnippetAccess,
    private val contents: ContentStore,
) {
    fun share(
        userId: String,
        id: UUID,
        request: ShareSnippetRequest,
    ): SnippetResponse {
        if (request.userId.isBlank()) throw InvalidRequestException("El campo 'userId' no puede estar vacío")
        val snippet = access.owned(id, userId, "Solo el owner puede compartir el snippet")
        if (request.userId == snippet.ownerId) {
            throw InvalidRequestException("No se puede compartir un snippet con su propio owner")
        }
        access.grantRead(snippet.id, request.userId)
        return snippet.toResponse(contents.get(snippet.contentKey))
    }
}
