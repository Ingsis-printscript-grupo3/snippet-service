package org.snippetsearcher.snippet.support

import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.http.HttpHeaders
import org.springframework.security.oauth2.jwt.BadJwtException
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
import java.util.Base64

// en los tests no hay Auth0: el "token" es el id del usuario en base64, y el decoder falso lo lee.
// Todo lo demas (el filtro que exige el token y de donde sale el usuario) es lo de verdad
private const val PREFIX = "usuario:"

fun bearerOf(userId: String): String =
    "Bearer " + Base64.getUrlEncoder().withoutPadding().encodeToString((PREFIX + userId).toByteArray())

fun MockHttpServletRequestDsl.asUser(userId: String) {
    header(HttpHeaders.AUTHORIZATION, bearerOf(userId))
}

@TestConfiguration
class FakeAuth {
    @Bean
    fun fakeJwtDecoder(): JwtDecoder =
        JwtDecoder { token ->
            val decoded = runCatching { String(Base64.getUrlDecoder().decode(token)) }.getOrDefault("")
            if (!decoded.startsWith(PREFIX)) throw BadJwtException("token invalido")
            Jwt
                .withTokenValue(token)
                .header("alg", "none")
                .subject(decoded.removePrefix(PREFIX))
                .build()
        }
}
