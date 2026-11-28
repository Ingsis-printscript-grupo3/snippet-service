package org.snippetsearcher.snippet.snippet

import org.snippetsearcher.snippet.common.CurrentUser
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/snippets")
class SnippetShareController(
    private val service: SnippetShareService,
) {
    // US7. La ruta y el body son los que ya usa la UI. 200 tambien si ya estaba compartido
    @PostMapping("/{id}/share")
    fun share(
        @CurrentUser userId: String,
        @PathVariable id: UUID,
        @RequestBody request: ShareSnippetRequest,
    ): SnippetResponse = service.share(userId, id, request)
}
