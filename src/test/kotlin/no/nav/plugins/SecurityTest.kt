package no.nav.plugins

import com.auth0.jwk.Jwk
import com.auth0.jwk.JwkProvider
import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.auth.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.server.testing.*
import io.mockk.mockk
import io.mockk.verify
import kotlinx.serialization.json.Json
import no.nav.Env
import no.nav.mock.MockEnv
import no.nav.utils.getJWTPrincipalIdent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.time.Instant
import java.util.Base64
import java.util.Date

class SecurityTest {
    private val beskyttetHandling = mockk<() -> Unit>(relaxed = true)

    @Test
    fun `foretrekker NAVident fremfor sub og klientstyrt ident`() =
        testApplication {
            configureProtectedApplication()

            val response =
                client.get(PATH) {
                    bearerAuth(token(subject = ANNEN_ROBOT))
                    header("Nav-Ident", ANNEN_ROBOT)
                    parameter("robotIdent", ANNEN_ROBOT)
                }

            assertEquals(HttpStatusCode.OK, response.status)
            assertEquals(ROBOT, response.bodyAsText())
            verify(exactly = 1) { beskyttetHandling() }
        }

    @ParameterizedTest
    @ValueSource(strings = ["r123456", "R123456"])
    fun `bruker normalisert sub naar NAVident mangler`(subject: String) =
        testApplication {
            configureProtectedApplication()

            val response = client.get(PATH) { bearerAuth(token(ident = null, subject = subject)) }

            assertEquals(HttpStatusCode.OK, response.status)
            assertEquals(ROBOT, response.bodyAsText())
            verify(exactly = 1) { beskyttetHandling() }
        }

    @ParameterizedTest
    @EnumSource(Avvisning::class)
    fun `avviser ugyldig autentisering foer beskyttet handling`(tilfelle: Avvisning) =
        testApplication {
            configureProtectedApplication()
            val response =
                client.get(PATH) {
                    when (tilfelle) {
                        Avvisning.MANGLER_TOKEN -> Unit
                        Avvisning.FEIL_AUTH_SCHEME -> header(HttpHeaders.Authorization, "Basic syntetisk-verdi")
                        else ->
                            bearerAuth(
                                when (tilfelle) {
                                    Avvisning.UGYLDIG_TOKEN -> "ugyldig-token"
                                    Avvisning.FEIL_ISSUER -> token(issuer = "https://annen-issuer.example.test")
                                    Avvisning.MANGLER_ISSUER -> token(issuer = null)
                                    Avvisning.FEIL_AUDIENCE -> token(audience = "et-annet-api")
                                    Avvisning.MANGLER_AUDIENCE -> token(audience = null)
                                    Avvisning.UKJENT_IDENT -> token(ident = "R999999", subject = ROBOT)
                                    Avvisning.TOM_IDENT -> token(ident = "", subject = ROBOT)
                                    Avvisning.BLANK_IDENT -> token(ident = " ", subject = ROBOT)
                                    Avvisning.MANGLER_IDENT -> token(ident = null, subject = null)
                                    Avvisning.UTLOPT_TOKEN -> token(utloper = Instant.now().minusSeconds(120))
                                    Avvisning.MANGLER_UTLOP -> token(utloper = null)
                                    Avvisning.FEIL_SIGNATUR ->
                                        token(algorithm = Algorithm.RSA256(null, annetNokkelpar.private as RSAPrivateKey))
                                    Avvisning.USIGNERT_TOKEN -> token(algorithm = Algorithm.none())
                                    Avvisning.FEIL_ALGORITME -> token(algorithm = Algorithm.HMAC256("syntetisk-testnokkel"))
                                    Avvisning.MANGLER_TOKEN, Avvisning.FEIL_AUTH_SCHEME -> error("Håndteres uten bearer-token")
                                },
                            )
                    }
                }

            assertEquals(HttpStatusCode.Unauthorized, response.status)
            assertEquals(UGYLDIG_TOKEN, Json.decodeFromString<HttpErrorResponse>(response.bodyAsText()))
            verify(exactly = 0) { beskyttetHandling() }
        }

    private fun TestApplicationBuilder.configureProtectedApplication() {
        application {
            configureSecurity(disableSecurity = false, env = env, jwkProvider = jwkProvider)
            configureSerialization()
            configureExceptionHandling()
            routing {
                authenticate(SECURITY_SCHEME_NAME) {
                    get(PATH) {
                        beskyttetHandling()
                        call.respondText(call.getJWTPrincipalIdent())
                    }
                }
            }
        }
    }

    private fun token(
        issuer: String? = MockEnv.azureIssuer,
        audience: String? = MockEnv.azureAppClientId,
        ident: String? = ROBOT,
        subject: String? = "subject-is-not-a-navident",
        utloper: Instant? = Instant.now().plusSeconds(120),
        algorithm: Algorithm = Algorithm.RSA256(offentligNokkel, nokkelpar.private as RSAPrivateKey),
    ): String =
        JWT
            .create()
            .withKeyId("test-key")
            .apply {
                if (issuer != null) withIssuer(issuer)
                if (audience != null) withAudience(audience)
                if (subject != null) withSubject(subject)
                if (ident != null) withClaim(NAV_IDENT_CLAIM, ident)
                if (utloper != null) withExpiresAt(Date.from(utloper))
            }.sign(algorithm)

    enum class Avvisning {
        MANGLER_TOKEN,
        FEIL_AUTH_SCHEME,
        UGYLDIG_TOKEN,
        FEIL_ISSUER,
        MANGLER_ISSUER,
        FEIL_AUDIENCE,
        MANGLER_AUDIENCE,
        UKJENT_IDENT,
        TOM_IDENT,
        BLANK_IDENT,
        MANGLER_IDENT,
        UTLOPT_TOKEN,
        MANGLER_UTLOP,
        FEIL_SIGNATUR,
        USIGNERT_TOKEN,
        FEIL_ALGORITME,
    }

    private companion object {
        const val PATH = "/beskyttet"
        const val ROBOT = "R123456"
        const val ANNEN_ROBOT = "R654321"
        val nokkelpar = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val annetNokkelpar = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val offentligNokkel = nokkelpar.public as RSAPublicKey
        val jwkProvider =
            JwkProvider {
                Jwk.fromValues(
                    mapOf(
                        "kty" to "RSA",
                        "alg" to "RS256",
                        "kid" to "test-key",
                        "n" to Base64.getUrlEncoder().withoutPadding().encodeToString(offentligNokkel.modulus.toByteArray()),
                        "e" to Base64.getUrlEncoder().withoutPadding().encodeToString(offentligNokkel.publicExponent.toByteArray()),
                    ),
                )
            }
        val env =
            object : Env by MockEnv {
                override val identAllowList = listOf(ROBOT, ANNEN_ROBOT, "")
            }
    }
}
