package org.snippetsearcher.snippet.snippet

import org.snippetsearcher.snippet.common.InvalidSnippetException
import org.snippetsearcher.snippet.language.LanguageRegistry
import org.snippetsearcher.snippet.language.RuleType
import org.snippetsearcher.snippet.rule.RuleService
import org.springframework.stereotype.Service

// el boton Format de la UI manda lo que hay en el editor, que puede no estar guardado todavia.
// language es obligatorio, como al crear; sin version se usa la por defecto del lenguaje
data class FormatSnippetRequest(
    val language: String,
    val version: String? = null,
    val content: String,
)

data class FormatSnippetResponse(
    val content: String,
)

@Service
class SnippetFormatService(
    private val languages: LanguageRegistry,
    private val rules: RuleService,
) {
    // formatea con las reglas de formato de quien lo pide, que es el owner: la UI solo muestra Format a quien
    // puede editar. No guarda nada: el codigo vuelve al editor y el usuario decide si lo guarda. Si no parsea,
    // 422 con la linea y la columna, igual que al guardar.
    // Sincronico y no por Redis como el formateo masivo: es un solo snippet y el usuario espera en el editor
    fun format(
        userId: String,
        request: FormatSnippetRequest,
    ): FormatSnippetResponse {
        val version = languages.versionOrDefault(request.language, request.version)
        val userRules = rules.buildRulesMap(userId, request.language, RuleType.FORMAT)
        val result = languages.get(request.language).format(version, request.content, userRules)
        return FormatSnippetResponse(result.content ?: throw InvalidSnippetException(result.errors))
    }
}
