package org.snippetsearcher.snippet.snippet

import org.snippetsearcher.snippet.common.CurrentUser
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

// Formatear es una operacion sobre snippets, por eso cuelga de /snippets. /formattings es el nombre del
// contrato interno de printscript-service, que no se expone. No es /snippets/{id}/format porque el editor
// puede tener cambios sin guardar; lo guardado ya se baja formateado con /download?version=FORMATTED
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
