package no.nav.api.dialog.sf

import com.sun.net.httpserver.HttpServer
import io.ktor.http.*
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import no.nav.api.generated.sf.models.Henvendelse
import no.nav.api.generated.sf.models.Melding
import no.nav.api.generated.sf.models.MeldingFra
import no.nav.plugins.WebStatusException
import no.nav.utils.BoundedOnBehalfOfTokenClient
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class SFClientTest {
    private val tokenProvider =
        mockk<BoundedOnBehalfOfTokenClient> {
            every { exchangeOnBehalfOfToken("innkommende-token") } returns "obo-token"
        }
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val foresporsler = LinkedBlockingQueue<Foresporsel>()

    @BeforeEach
    fun startServer() {
        server.start()
    }

    @AfterEach
    fun stoppServer() {
        server.stop(0)
    }

    @Test
    fun `henter riktig traad med OBO og korrelasjonsheader`() =
        runBlocking {
            val sfClient = client(body = GYLDIG_SVAR)

            val svar = requireNotNull(sfClient.hentHenvendelse(TRAAD, "innkommende-token"))
            assertEquals(TRAAD, svar.kjedeId)
            assertEquals(Henvendelse.HenvendelseType.MELDINGSKJEDE, svar.henvendelseType)
            assertEquals(
                Melding(
                    sendtDato = "2026-01-01T10:00:00Z",
                    fra = MeldingFra(MeldingFra.IdentType.NAVIDENT, "R123456", "4100"),
                    fritekst = "Syntetisk melding",
                    lestDato = "2026-01-01T11:00:00Z",
                    kanal = Melding.Kanal.DIGITAL,
                    meldingsId = "melding-1",
                    sladding = false,
                    sladdet = true,
                ),
                svar.meldinger?.single(),
            )
            val request = requireNotNull(foresporsler.poll(5, TimeUnit.SECONDS))
            assertEquals("/api/henvendelseinfo/henvendelse/$TRAAD", request.path)
            assertEquals("GET", request.metode)
            assertEquals("Bearer obo-token", request.authorization)
            assertFalse(request.korrelasjonsId.isNullOrBlank())
        }

    @Test
    fun `skiller ukjent traad fra tilgangsfeil og andre upstream-feil`() {
        listOf(
            HttpStatusCode.NotFound,
            HttpStatusCode.Forbidden,
            HttpStatusCode.Unauthorized,
            HttpStatusCode.BadRequest,
            HttpStatusCode.InternalServerError,
            HttpStatusCode.Found,
        ).forEach { status ->
            val sfClient = client(status, "SYNTETISK_UPSTREAM_BODY")
            if (status == HttpStatusCode.NotFound) {
                assertNull(runBlocking { sfClient.hentHenvendelse(TRAAD, "innkommende-token") })
            } else {
                val feil =
                    assertThrows(WebStatusException::class.java) {
                        runBlocking { sfClient.hentHenvendelse(TRAAD, "innkommende-token") }
                    }
                assertEquals(if (status == HttpStatusCode.Forbidden) status else HttpStatusCode.BadGateway, feil.status)
                assertFalse(feil.stackTraceToString().contains("SYNTETISK_UPSTREAM_BODY"))
            }
            server.removeContext("/api")
        }
    }

    @Test
    fun `saniterer ugyldig JSON og manglende paakrevde kontraktfelt`() {
        val gyldig = Json.parseToJsonElement(GYLDIG_SVAR).jsonObject
        listOf(
            "",
            "SYNTETISK_UGYLDIG_JSON",
            JsonObject(gyldig - "kjedeId").toString(),
            JsonObject(gyldig + ("kjedeId" to JsonNull)).toString(),
            JsonObject(gyldig - "henvendelseType").toString(),
        ).forEach { body ->
            val sfClient = client(body = body)
            val feil =
                assertThrows(WebStatusException::class.java) {
                    runBlocking { sfClient.hentHenvendelse(TRAAD, "innkommende-token") }
                }
            assertEquals(HttpStatusCode.BadGateway, feil.status)
            assertNull(feil.cause)
            assertFalse(feil.stackTraceToString().contains("SYNTETISK_UGYLDIG_JSON"))
            server.removeContext("/api")
        }
    }

    @Test
    fun `avviser avsender og kanal som ikke finnes i kontrakten`() {
        listOf(
            GYLDIG_SVAR.replace("\"NAVIDENT\"", "\"UKJENT\""),
            GYLDIG_SVAR.replace("\"DIGITAL\"", "\"UKJENT\""),
        ).forEach { body ->
            val sfClient = client(body = body)
            val feil =
                assertThrows(WebStatusException::class.java) {
                    runBlocking { sfClient.hentHenvendelse(TRAAD, "innkommende-token") }
                }
            assertEquals(HttpStatusCode.BadGateway, feil.status)
            assertNull(feil.cause)
            assertFalse(feil.stackTraceToString().contains("Syntetisk melding"))
            server.removeContext("/api")
        }
    }

    @Test
    fun `gir 502 ved nettverksfeil`() {
        val sfClient = client(body = "{}")
        server.stop(0)

        val feil =
            assertThrows(WebStatusException::class.java) {
                runBlocking { sfClient.hentHenvendelse(TRAAD, "innkommende-token") }
            }
        assertEquals(HttpStatusCode.BadGateway, feil.status)
        assertNull(feil.cause)
    }

    @Test
    fun `lar kansellering stoppe kallet`() {
        val kansellering = CancellationException("Avbrutt")
        every { tokenProvider.exchangeOnBehalfOfToken(any()) } throws kansellering
        val sfClient = client(body = "{}")

        assertThrows(CancellationException::class.java) {
            runBlocking { sfClient.hentHenvendelse(TRAAD, "innkommende-token") }
        }
        assertTrue(foresporsler.isEmpty())
    }

    private fun client(
        status: HttpStatusCode = HttpStatusCode.OK,
        body: String,
    ): SFClient {
        server.createContext("/api") { exchange ->
            exchange.use {
                foresporsler.add(
                    Foresporsel(
                        path = it.requestURI.toString(),
                        metode = it.requestMethod,
                        authorization = it.requestHeaders.getFirst("Authorization"),
                        korrelasjonsId = it.requestHeaders.getFirst("X-Correlation-ID"),
                    ),
                )
                val bytes = body.toByteArray(Charsets.UTF_8)
                it.responseHeaders.add("Content-Type", "application/json")
                it.sendResponseHeaders(status.value, if (bytes.isEmpty()) -1 else bytes.size.toLong())
                it.responseBody.write(bytes)
            }
        }
        return SFClient("http://127.0.0.1:${server.address.port}/api", tokenProvider)
    }

    private data class Foresporsel(
        val path: String,
        val metode: String,
        val authorization: String?,
        val korrelasjonsId: String?,
    )

    private companion object {
        const val TRAAD = "a0J3N000004dUBJUA2"
        const val GYLDIG_SVAR = """{
            "henvendelseType":"MELDINGSKJEDE",
            "fnr":"SYNTETISK_FNR",
            "aktorId":"SYNTETISK_AKTORID",
            "opprettetDato":"2026-01-01T10:00:00Z",
            "feilsendt":false,
            "kjedeId":"$TRAAD",
            "ekstraFelt":"ignoreres",
            "meldinger":[{
                "sendtDato":"2026-01-01T10:00:00Z",
                "fra":{"identType":"NAVIDENT","ident":"R123456","navEnhet":"4100"},
                "fritekst":"Syntetisk melding",
                "lestDato":"2026-01-01T11:00:00Z",
                "kanal":"DIGITAL",
                "meldingsId":"melding-1",
                "sladding":false,
                "sladdet":true
            }]
        }"""
    }
}
