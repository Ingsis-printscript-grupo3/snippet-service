package org.snippetsearcher.snippet.common

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtException
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.net.InetSocketAddress
import java.time.Instant
import java.util.Date
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

private const val AUDIENCE = "https://snippet-searcher-api"

// el resto de los tests usa un decoder falso. Este usa el que arma Spring con la configuracion de
// application.properties, cambiando solo el emisor: en vez de Auth0, uno levantado aca con su propia clave
@SpringBootTest
@ActiveProfiles("test")
class JwtValidationTest(
    @Autowired private val decoder: JwtDecoder,
) {
    @Test
    fun `a token of the issuer for this api is accepted`() {
        assertEquals("auth0|alguien", decoder.decode(token()).subject)
    }

    @Test
    fun `a token for another api is rejected`() {
        assertFailsWith<JwtException> { decoder.decode(token(audience = "https://otra-api")) }
    }

    @Test
    fun `a token of another issuer is rejected`() {
        assertFailsWith<JwtException> { decoder.decode(token(from = "https://otro-tenant.test/")) }
    }

    @Test
    fun `an expired token is rejected`() {
        assertFailsWith<JwtException> { decoder.decode(token(expiresAt = Instant.now().minusSeconds(3600))) }
    }

    private fun token(
        from: String = issuer,
        audience: String = AUDIENCE,
        expiresAt: Instant = Instant.now().plusSeconds(3600),
    ): String {
        val claims =
            JWTClaimsSet
                .Builder()
                .subject("auth0|alguien")
                .issuer(from)
                .audience(audience)
                .expirationTime(Date.from(expiresAt))
                .build()
        val header = JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.keyID).build()
        return SignedJWT(header, claims).apply { sign(RSASSASigner(key)) }.serialize()
    }

    companion object {
        private val key = RSAKeyGenerator(2048).keyID("test").generate()

        // lo minimo que Spring le pide a un emisor: donde estan sus claves publicas, y las claves
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        private val issuer = "http://127.0.0.1:${server.address.port}/"

        init {
            serve("/.well-known/openid-configuration", """{"issuer":"$issuer","jwks_uri":"${issuer}jwks"}""")
            serve("/jwks", JWKSet(key.toPublicJWK()).toString())
            server.start()
        }

        private fun serve(
            path: String,
            body: String,
        ) {
            server.createContext(path) { exchange ->
                val bytes = body.toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
        }

        @JvmStatic
        @DynamicPropertySource
        fun issuerUri(registry: DynamicPropertyRegistry) {
            registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri") { issuer }
        }
    }
}
