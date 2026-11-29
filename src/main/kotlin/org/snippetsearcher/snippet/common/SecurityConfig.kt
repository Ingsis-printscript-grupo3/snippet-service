package org.snippetsearcher.snippet.common

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpMethod
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.invoke
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.web.SecurityFilterChain

// el servicio es un resource server: valida el JWT de Auth0 (firma con las claves del tenant, iss, aud y exp)
// y toma al usuario del claim sub. No guarda sesiones: cada pedido trae su token
@Configuration
class SecurityConfig {
    @Bean
    fun securityFilterChain(http: HttpSecurity): SecurityFilterChain {
        http {
            // sin cookies no hay CSRF: el navegador nunca agrega el token por su cuenta
            csrf { disable() }
            // usa lo de CorsConfig, y deja pasar el OPTIONS previo, que viaja sin token
            cors { }
            sessionManagement { sessionCreationPolicy = SessionCreationPolicy.STATELESS }
            authorizeHttpRequests {
                // el healthcheck del contenedor no tiene usuario. /** y no la ruta exacta: el HEALTHCHECK
                // pega a /actuator/health/liveness, y sin esto daria 401 y el deploy haria rollback
                authorize("/actuator/health/**", permitAll)
                // los lenguajes soportados son los mismos para todos
                authorize(HttpMethod.GET, "/file-types", permitAll)
                // sin esto, un error inesperado se veria como 401 en vez de 500
                authorize("/error", permitAll)
                authorize(anyRequest, authenticated)
            }
            oauth2ResourceServer { jwt { } }
        }
        return http.build()
    }
}
