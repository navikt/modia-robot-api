package no.nav.utils

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.auth.*
import io.ktor.server.auth.jwt.JWTPrincipal
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.server.testing.*
import no.nav.plugins.NAV_IDENT_CLAIM
import no.nav.plugins.configureExceptionHandling
import no.nav.plugins.configureSerialization
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class TokenUtilsTest {
    @Test
    fun `NAVident overstyrer subject`() =
        testApplication {
            val response = hentIdent(principal(ident = "R123456", subject = "syntetisk-subject"))

            assertEquals(HttpStatusCode.OK, response.status)
            assertEquals("R123456", response.bodyAsText())
        }

    @ParameterizedTest
    @ValueSource(strings = ["r123456", "R123456"])
    fun `bruker normalisert subject naar NAVident mangler`(subject: String) =
        testApplication {
            val response = hentIdent(principal(subject = subject))

            assertEquals(HttpStatusCode.OK, response.status)
            assertEquals("R123456", response.bodyAsText())
        }

    @ParameterizedTest
    @ValueSource(strings = ["", " "])
    fun `blank NAVident gir ikke fallback til subject`(ident: String) =
        testApplication {
            val response = hentIdent(principal(ident = ident, subject = "R123456"))

            assertEquals(HttpStatusCode.Unauthorized, response.status)
        }

    @Test
    fun `avviser principal uten ident eller subject`() =
        testApplication {
            val response = hentIdent(principal())

            assertEquals(HttpStatusCode.Unauthorized, response.status)
        }

    @Test
    fun `avviser manglende principal`() =
        testApplication {
            val response = hentIdent(null)

            assertEquals(HttpStatusCode.Unauthorized, response.status)
        }

    private suspend fun ApplicationTestBuilder.hentIdent(jwtPrincipal: JWTPrincipal?): HttpResponse {
        application {
            configureSerialization()
            configureExceptionHandling()
            routing {
                get("/ident") {
                    if (jwtPrincipal != null) call.authentication.principal(jwtPrincipal)
                    call.respondText(call.getJWTPrincipalIdent())
                }
            }
        }
        return client.get("/ident")
    }

    private fun principal(
        ident: String? = null,
        subject: String? = null,
    ): JWTPrincipal {
        val token =
            JWT
                .create()
                .apply {
                    if (ident != null) withClaim(NAV_IDENT_CLAIM, ident)
                    if (subject != null) withSubject(subject)
                }.sign(Algorithm.none())
        return JWTPrincipal(JWT.decode(token))
    }
}
