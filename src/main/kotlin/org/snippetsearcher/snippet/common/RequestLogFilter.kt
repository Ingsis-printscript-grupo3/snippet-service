package org.snippetsearcher.snippet.common

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

// una linea por pedido atendido. Se escribe dentro del request, asi que el agente de New Relic le
// pega el trace.id y el log queda visible desde la traza
@Component
class RequestLogFilter : OncePerRequestFilter() {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        val start = System.nanoTime()
        try {
            filterChain.doFilter(request, response)
        } finally {
            val millis = (System.nanoTime() - start) / NANOS_PER_MILLI
            val message = "${request.method} ${request.requestURI} - ${response.status} (${millis}ms)"
            when {
                response.status >= SERVER_ERROR -> log.error(message)
                response.status >= CLIENT_ERROR -> log.warn(message)
                else -> log.info(message)
            }
        }
    }

    // el healthcheck de Docker pega cada 10 segundos: loguearlo taparia todo lo demas
    override fun shouldNotFilter(request: HttpServletRequest): Boolean = request.requestURI.startsWith("/actuator")

    private companion object {
        const val NANOS_PER_MILLI = 1_000_000
        const val CLIENT_ERROR = 400
        const val SERVER_ERROR = 500
    }
}
