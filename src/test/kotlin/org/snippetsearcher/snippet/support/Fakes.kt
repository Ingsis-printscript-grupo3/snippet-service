package org.snippetsearcher.snippet.support

import org.snippetsearcher.snippet.common.DownstreamException
import org.snippetsearcher.snippet.common.InvalidRequestException
import org.snippetsearcher.snippet.language.ExecutionResult
import org.snippetsearcher.snippet.language.FormattingResult
import org.snippetsearcher.snippet.language.LanguageRegistry
import org.snippetsearcher.snippet.language.LanguageService
import org.snippetsearcher.snippet.language.LintResult
import org.snippetsearcher.snippet.language.LintWarning
import org.snippetsearcher.snippet.language.PRINTSCRIPT
import org.snippetsearcher.snippet.language.RuleDefinition
import org.snippetsearcher.snippet.language.RuleType
import org.snippetsearcher.snippet.language.RuleValueType
import org.snippetsearcher.snippet.language.SnippetError
import org.snippetsearcher.snippet.language.ValidationResult
import org.snippetsearcher.snippet.permission.Access
import org.snippetsearcher.snippet.permission.PermissionClient
import org.snippetsearcher.snippet.permission.Relation
import org.snippetsearcher.snippet.storage.ContentStore
import org.snippetsearcher.snippet.streams.StreamProducer
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.data.redis.connection.stream.RecordId
import java.util.UUID

const val OTHER_LANGUAGE = "otrolenguaje"

private val CAMEL_CASE_NAME = Regex("[a-z][A-Z]")

// la palabra const sola: un identificador como "constante" no cuenta
private val CONST_KEYWORD = Regex("\\bconst\\b")

// un readInput con su pregunta, que puede ser vacia
private val READ_INPUT = Regex("readInput\\(\"([^\"]*)\"\\)")

// reemplazan a los tres servicios de afuera en los tests: los de controller corren sin red

// un snippet es invalido si contiene la palabra "error", y el error siempre esta en la linea 2, columna 11.
// El linteo imita la regla identifier_format de PrintScript: con "camel case" molesta un "_", con
// "snake case" molesta una mayuscula en medio de un nombre (miVar), y si la regla no viene no se chequea
class FakeLanguageService : LanguageService {
    override val defaultVersion = "1.1"
    override val extension = "ps"
    var failLint = false
    var failRules = false

    // con que version se pidio el ultimo formateo, para ver que version elige quien llama
    var lastFormatVersion: String? = null

    // con que se pidio la ultima ejecucion: version, codigo e inputs, para ver que corre quien llama
    var lastExecution: Triple<String, String, List<String>>? = null

    fun reset() {
        failLint = false
        failRules = false
        lastFormatVersion = null
        lastExecution = null
    }

    override fun lint(
        version: String,
        content: String,
        rules: Map<String, Any?>,
    ): LintResult {
        if (failLint) throw DownstreamException("printscript-service")
        val warning =
            when (rules["identifier_format"]) {
                "camel case" -> "Identifier must be camel case".takeIf { content.contains("_") }
                "snake case" -> "Identifier must be snake case".takeIf { CAMEL_CASE_NAME.containsMatchIn(content) }
                else -> null
            }
        return LintResult(listOfNotNull(warning).map { LintWarning(it, 1, 5) }, emptyList())
    }

    override fun validate(
        version: String,
        content: String,
    ): ValidationResult =
        if (content.contains("error")) {
            ValidationResult(false, listOf(SnippetError("Expected ';'.", 2, 11, 2, 11)))
        } else if (version == "1.0" && CONST_KEYWORD.containsMatchIn(content)) {
            // como en PrintScript: const recien existe en 1.1
            ValidationResult(false, listOf(SnippetError("Unexpected 'const'.", 1, 1, 1, 6)))
        } else {
            ValidationResult(true, emptyList())
        }

    // el "programa" imprime los inputs que recibe. Si el codigo dice "explota", falla despues del primero.
    // Cada readInput("...") del codigo pide un input: si faltan, espera con la pregunta del primero sin
    // responder y, como el printscript-service, deja el input faltante tambien como error
    override fun execute(
        version: String,
        content: String,
        inputs: List<String>,
    ): ExecutionResult {
        lastExecution = Triple(version, content, inputs)
        val prompts = READ_INPUT.findAll(content).map { it.groupValues[1] }.toList()
        return when {
            inputs.size < prompts.size ->
                ExecutionResult(
                    inputs,
                    // el mismo error que el printscript-service: sin posicion, todo en 0
                    listOf(SnippetError("Missing input for readInput(\"${prompts[inputs.size]}\")", 0, 0, 0, 0)),
                    waitingForInput = true,
                    inputPrompt = prompts[inputs.size],
                )
            content.contains("explota") ->
                ExecutionResult(inputs.take(1), listOf(SnippetError("Division by zero.", 1, 1, 1, 2)))
            else -> ExecutionResult(inputs, emptyList())
        }
    }

    // "formatear" agrega una linea con las reglas recibidas, asi el test ve con cuales se formateo.
    // Un codigo con "error" no parsea
    override fun format(
        version: String,
        content: String,
        rules: Map<String, Any?>,
    ): FormattingResult {
        lastFormatVersion = version
        return if (content.contains("error")) {
            FormattingResult(null, listOf(SnippetError("Expected ';'.", 2, 11, 2, 11)))
        } else {
            FormattingResult("$content\n// ${rules.keys.sorted().joinToString()}", emptyList())
        }
    }

    override fun rules(type: RuleType): List<RuleDefinition> {
        if (failRules) throw DownstreamException("printscript-service")
        return definitions(type)
    }

    private fun definitions(type: RuleType): List<RuleDefinition> =
        when (type) {
            RuleType.FORMAT ->
                listOf(
                    RuleDefinition(
                        "enforce-spacing-around-equals",
                        RuleType.FORMAT,
                        RuleValueType.BOOLEAN,
                        false,
                        exclusiveWith = listOf("enforce-no-spacing-around-equals"),
                    ),
                    RuleDefinition(
                        "enforce-no-spacing-around-equals",
                        RuleType.FORMAT,
                        RuleValueType.BOOLEAN,
                        false,
                        exclusiveWith = listOf("enforce-spacing-around-equals"),
                    ),
                    RuleDefinition(
                        "line-breaks-after-println",
                        RuleType.FORMAT,
                        RuleValueType.INTEGER,
                        false,
                        "0",
                        0,
                        2,
                    ),
                    RuleDefinition("indent-inside-if", RuleType.FORMAT, RuleValueType.INTEGER, false, "0", 0, null),
                    RuleDefinition(
                        "if-brace-same-line",
                        RuleType.FORMAT,
                        RuleValueType.BOOLEAN,
                        false,
                        exclusiveWith = listOf("if-brace-below-line"),
                    ),
                    RuleDefinition(
                        "if-brace-below-line",
                        RuleType.FORMAT,
                        RuleValueType.BOOLEAN,
                        false,
                        exclusiveWith = listOf("if-brace-same-line"),
                    ),
                )
            RuleType.LINT ->
                listOf(
                    RuleDefinition(
                        "identifier_format",
                        RuleType.LINT,
                        RuleValueType.ENUM,
                        true,
                        "camel case",
                        allowedValues = listOf("camel case", "snake case"),
                    ),
                    RuleDefinition(
                        "mandatory-variable-or-literal-in-println",
                        RuleType.LINT,
                        RuleValueType.BOOLEAN,
                        true,
                    ),
                    RuleDefinition(
                        "mandatory-variable-or-literal-in-readInput",
                        RuleType.LINT,
                        RuleValueType.BOOLEAN,
                        true,
                        onlyVersions = listOf("1.1"),
                    ),
                )
        }
}

class FakePermissionClient : PermissionClient {
    private val permissions = mutableMapOf<Pair<UUID, String>, Access>()
    var failGrant = false

    // usuarios que el directorio no conoce
    val unknownUsers = mutableSetOf<String>()

    override fun grantRead(
        snippetId: UUID,
        userId: String,
    ) {
        if (failGrant) throw DownstreamException("permission-service")
        if (userId in unknownUsers) throw InvalidRequestException("El usuario '$userId' no existe")
        permissions.putIfAbsent(snippetId to userId, Access.READ)
    }

    fun share(
        snippetId: UUID,
        userId: String,
    ) {
        permissions[snippetId to userId] = Access.READ
    }

    fun accessOf(
        snippetId: UUID,
        userId: String,
    ): Access = permissions[snippetId to userId] ?: Access.NONE

    fun reset() {
        permissions.clear()
        unknownUsers.clear()
        failGrant = false
    }

    override fun grantOwner(
        snippetId: UUID,
        userId: String,
    ) {
        if (failGrant) throw DownstreamException("permission-service")
        permissions[snippetId to userId] = Access.OWNER
    }

    override fun check(
        snippetId: UUID,
        userId: String,
    ): Access = accessOf(snippetId, userId)

    override fun snippetIds(
        userId: String,
        relation: Relation,
    ): List<UUID> =
        permissions
            .filter { (key, access) ->
                key.second == userId &&
                    when (relation) {
                        Relation.OWNED -> access == Access.OWNER
                        Relation.SHARED -> access == Access.READ
                        Relation.ALL -> true
                    }
            }.map { (key, _) -> key.first }

    override fun deleteAll(snippetId: UUID) {
        permissions.keys.removeIf { it.first == snippetId }
    }
}

class FakeContentStore : ContentStore {
    val contents = mutableMapOf<String, String>()

    override fun put(
        key: String,
        content: String,
    ) {
        contents[key] = content
    }

    override fun get(key: String): String = contents[key] ?: throw DownstreamException("asset-service")

    override fun delete(key: String) {
        contents.remove(key)
    }
}

class FakeStreamProducer : StreamProducer {
    val published = mutableListOf<Pair<String, Any>>()

    // para mirar el estado del sistema en el instante en que un mensaje sale a la cola
    var onPublish: (stream: String) -> Unit = {}

    override fun publish(
        stream: String,
        payload: Any,
    ): RecordId {
        onPublish(stream)
        published.add(stream to payload)
        return RecordId.of("1-0")
    }

    fun reset() {
        published.clear()
        onPublish = {}
    }
}

// TestEnvironment va aca y no en cada test: un @Import distinto por clase levantaria otro contexto de Spring
@TestConfiguration
@Import(TestEnvironment::class, FakeAuth::class)
class FakeCollaborators {
    @Bean
    @Primary
    fun fakeStreamProducer(): FakeStreamProducer = FakeStreamProducer()

    @Bean
    fun fakeLanguageService(): FakeLanguageService = FakeLanguageService()

    @Bean
    @Primary
    fun fakeLanguageRegistry(language: FakeLanguageService): LanguageRegistry =
        // un segundo lenguaje, solo para poder probar el orden por lenguaje del listado
        LanguageRegistry(mapOf(PRINTSCRIPT to language, OTHER_LANGUAGE to language))

    @Bean
    @Primary
    fun fakePermissionClient(): FakePermissionClient = FakePermissionClient()

    @Bean
    @Primary
    fun fakeContentStore(): FakeContentStore = FakeContentStore()
}
