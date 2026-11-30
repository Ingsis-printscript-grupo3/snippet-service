package org.snippetsearcher.snippet.snippet

import org.snippetsearcher.snippet.common.CurrentUser
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

// Cuelga de /snippets porque nginx y el proxy de Vite ya mandan esa ruta a snippet-service.
// Una ruta nueva, como /formattings, obligaria a tocar el template de nginx a mano en cada VM:
// el template se monta desde el clon de infra de la VM y no viaja con el deploy
@RestController
@RequestMapping("/snippets")
class SnippetFormatController(
    private val service: SnippetFormatService,
) {
    @PostMapping("/format")
    fun format(
        @CurrentUser userId: String,
        @RequestBody request: FormatSnippetRequest,
    ): FormatSnippetResponse = service.format(userId, request)
}
