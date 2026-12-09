package no.nav.api.dialog

import io.ktor.client.HttpClient
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.auth.*
import io.ktor.server.routing.*
import io.ktor.server.testing.*
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.serialization.json.*
import no.nav.api.dialog.sf.*
import no.nav.api.generated.sf.models.Henvendelse
import no.nav.api.generated.sf.models.Melding
import no.nav.api.generated.sf.models.MeldingFra.IdentType
import no.nav.mock.MockEnv
import no.nav.plugins.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import no.nav.api.generated.sf.models.MeldingFra as SfMeldingFra

class DialogRoutesTest {
    private val sfClient = mockk<SFClient>()
    private val dialogService = DialogService(mockk(), SFService(sfClient), mockk())

    @Test
    fun `returnerer bare egne meldinger med alle avtalte felter`() =
        testApplication {
            val client = configureDialogApplication()
            val egen =
                Melding(
                    sendtDato = "2026-01-01T10:00:00Z",
                    fra = SfMeldingFra(IdentType.NAVIDENT, ROBOT, "4100"),
                    fritekst = "Egen melding",
                    meldingsId = "egen",
                    lestDato = "2026-01-01T11:00:00Z",
                    kanal = Melding.Kanal.DIGITAL,
                    sladding = true,
                    sladdet = false,
                )
            coEvery { sfClient.hentHenvendelse(TRAAD, any()) } returns
                henvendelse(
                    meldinger =
                        listOf(
                            egen,
                            egen.copy(fritekst = "ANNEN_ROBOTS_TEKST", fra = SfMeldingFra(IdentType.NAVIDENT, ANNEN_ROBOT)),
                        ),
                )

            val response = client.get(PATH)

            assertEquals(HttpStatusCode.OK, response.status)
            val body = response.bodyAsText()
            val melding =
                Json
                    .parseToJsonElement(body)
                    .jsonArray
                    .single()
                    .jsonObject
            assertEquals(
                setOf("fritekst", "sendtDato", "lestDato", "kanal", "meldingsId", "sladding", "sladdet", "fra"),
                melding.keys,
            )
            assertEquals("Egen melding", melding.getValue("fritekst").jsonPrimitive.content)
            assertEquals(
                ROBOT,
                melding
                    .getValue("fra")
                    .jsonObject
                    .getValue("ident")
                    .jsonPrimitive.content,
            )
            assertEquals(
                listOf(
                    DialogMelding(
                        sendtDato = "2026-01-01T10:00:00Z",
                        fra = MeldingFra("NAVIDENT", ROBOT, "4100"),
                        fritekst = "Egen melding",
                        meldingsId = "egen",
                        lestDato = "2026-01-01T11:00:00Z",
                        kanal = "DIGITAL",
                        sladding = true,
                        sladdet = false,
                    ),
                ),
                Json.decodeFromString<List<DialogMelding>>(body),
            )
            assertFalse(body.contains("ANNEN_ROBOTS_TEKST"))
            assertFalse(body.contains("kjedeId"))
            assertFalse(body.contains("fnr"))
            assertFalse(body.contains("aktorId"))
        }

    @Test
    fun `returnerer lestDato ogsaa naar verdien er null`() =
        testApplication {
            val client = configureDialogApplication()
            coEvery { sfClient.hentHenvendelse(TRAAD, any()) } returns
                henvendelse(
                    meldinger =
                        listOf(
                            Melding(
                                sendtDato = "2026-01-01T10:00:00Z",
                                fra = SfMeldingFra(IdentType.NAVIDENT, ROBOT),
                                lestDato = null,
                            ),
                        ),
                )

            val response = client.get(PATH)

            assertEquals(HttpStatusCode.OK, response.status)
            val melding =
                Json
                    .parseToJsonElement(response.bodyAsText())
                    .jsonArray
                    .single()
                    .jsonObject
            assertEquals(JsonNull, melding.getValue("lestDato"))
        }

    @Test
    fun `avviser farlige eller sammensatte path-verdier foer oppslag`() =
        testApplication {
            val client = configureDialogApplication()
            listOf("ugyldig.id", "a---b", "a%252Fb", "a%3Fb", "a%23b", "a%5Cb", "a%20b").forEach { id ->
                val response = client.get("/api/dialog/melding/$id")
                assertEquals(HttpStatusCode.BadRequest, response.status)
            }
            coVerify(exactly = 0) { sfClient.hentHenvendelse(any(), any()) }
        }

    @Test
    fun `skiller tomt resultat fra ukjent traad`() =
        testApplication {
            val client = configureDialogApplication()
            coEvery { sfClient.hentHenvendelse(TRAAD, any()) } returns henvendelse(meldinger = emptyList())
            val tom = client.get(PATH)
            assertEquals(HttpStatusCode.OK, tom.status)
            assertEquals("[]", tom.bodyAsText())

            coEvery { sfClient.hentHenvendelse(TRAAD, any()) } returns null
            val ukjent = client.get(PATH)
            assertEquals(HttpStatusCode.NotFound, ukjent.status)
            assertEquals("", ukjent.bodyAsText())
        }

    @Test
    fun `Salesforce-feil gir sanitert feilrespons`() =
        testApplication {
            coEvery { sfClient.hentHenvendelse(TRAAD, any()) } throws leseFeil()
            val client = configureDialogApplication()

            val response = client.get(PATH)

            assertEquals(HttpStatusCode.BadGateway, response.status)
            val feil = Json.decodeFromString<HttpErrorResponse>(response.bodyAsText())
            assertEquals("Henting av meldinger fra Salesforce feilet", feil.message)
            assertEquals("no.nav.plugins.WebStatusException: Henting av meldinger fra Salesforce feilet", feil.cause)
        }

    private fun ApplicationTestBuilder.configureDialogApplication(service: DialogService = dialogService): HttpClient {
        application {
            configureOpenApi()
            configureSecurity(disableSecurity = true, env = MockEnv)
            configureSerialization()
            configureExceptionHandling()
            routing {
                authenticate(SECURITY_SCHEME_NAME) {
                    route("api") { configureDialogRoutes(service) }
                }
            }
        }
        return createClient {
            defaultRequest { bearerAuth("mock-token") }
        }
    }

    private fun henvendelse(meldinger: List<Melding>) =
        Henvendelse(
            henvendelseType = Henvendelse.HenvendelseType.MELDINGSKJEDE,
            fnr = "SYNTETISK_FNR",
            aktorId = "SYNTETISK_AKTORID",
            opprettetDato = "2026-01-01T10:00:00Z",
            feilsendt = false,
            kjedeId = TRAAD,
            meldinger = meldinger,
        )

    private companion object {
        const val TRAAD = "a0J3N000004dUBJUA2"
        const val PATH = "/api/dialog/melding/$TRAAD"
        const val ROBOT = "Z999999"
        const val ANNEN_ROBOT = "R654321"
    }
}
