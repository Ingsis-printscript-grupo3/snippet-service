package org.snippetsearcher.snippet.snippet

import org.snippetsearcher.snippet.common.InvalidSnippetException
import org.snippetsearcher.snippet.language.LanguageRegistry
import org.snippetsearcher.snippet.language.PRINTSCRIPT
import org.snippetsearcher.snippet.language.RuleType
import org.snippetsearcher.snippet.rule.RuleService
import org.springframework.stereotype.Service

// el boton Format de la UI manda lo que hay en el editor, que puede no estar guardado todavia
data class FormatSnippetRequest(
    val language: String = PRINTSCRIPT,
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
    // formatea con las reglas de formato de quien lo pide. No guarda nada: el codigo vuelve al editor
    // y el usuario decide si lo guarda. Si no parsea, 422 con la linea y la columna, igual que al guardar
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
