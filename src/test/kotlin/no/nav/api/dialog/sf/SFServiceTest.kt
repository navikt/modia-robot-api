package no.nav.api.dialog.sf

import io.ktor.http.HttpStatusCode
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import no.nav.api.generated.sf.models.Henvendelse
import no.nav.api.generated.sf.models.Melding
import no.nav.api.generated.sf.models.MeldingFra.IdentType
import no.nav.api.generated.sf.models.MeldingFra as SfMeldingFra
import no.nav.plugins.WebStatusException
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class SFServiceTest {
    private val client = mockk<SFClient>()
    private val service = SFService(client, Clock.fixed(Instant.parse("2026-01-01T12:00:00Z"), ZoneOffset.UTC))

    @Test
    fun `returnerer bare innringers egne NAVIDENT-meldinger`() =
        runBlocking {
            val egen = melding("egen")
            svar(
                meldinger =
                    listOf(
                        egen,
                        melding("annen-robot", ident = "R654321"),
                        melding("veileder", ident = "Z123456"),
                        melding("bruker", type = IdentType.AKTORID, ident = ROBOT),
                        melding("system", type = IdentType.SYSTEM, ident = ROBOT),
                        melding("uten-ident", ident = null),
                        melding("blank-ident", ident = ""),
                    ),
            )

            val resultat = service.hentMeldinger(TRAAD, ROBOT, TOKEN).orEmpty()
            assertEquals(listOf("egen"), resultat.map { it.meldingsId })
            assertEquals(ROBOT, resultat.single().fra.ident)
        }

    @Test
    fun `bevarer alle meldingsfeltene og sorterer paa faktisk tidspunkt`() =
        runBlocking {
            val forst =
                melding("forst", dato = "2026-01-01T11:00:00+02:00").copy(
                    lestDato = "2026-01-01T13:00:00+02:00",
                    kanal = Melding.Kanal.DIGITAL,
                    sladding = true,
                    sladdet = false,
                    fra = SfMeldingFra(IdentType.NAVIDENT, ROBOT, "4100"),
                )
            val sist = melding("sist", dato = "2026-01-01T10:00:00Z").copy(sladding = false, sladdet = true)
            val samtidig = melding("samtidig", dato = "2026-01-01T09:00:00Z")
            svar(meldinger = listOf(sist, forst, samtidig))

            assertEquals(
                listOf(
                    DialogMelding(
                        sendtDato = "2026-01-01T11:00:00+02:00",
                        fra = MeldingFra("NAVIDENT", ROBOT, "4100"),
                        fritekst = "Tekst forst",
                        meldingsId = "forst",
                        lestDato = "2026-01-01T13:00:00+02:00",
                        kanal = "DIGITAL",
                        sladding = true,
                        sladdet = false,
                    ),
                    DialogMelding("2026-01-01T09:00:00Z", MeldingFra("NAVIDENT", ROBOT), "Tekst samtidig", meldingsId = "samtidig"),
                    DialogMelding(
                        "2026-01-01T10:00:00Z",
                        MeldingFra("NAVIDENT", ROBOT),
                        "Tekst sist",
                        meldingsId = "sist",
                        sladding = false,
                        sladdet = true,
                    ),
                ),
                service.hentMeldinger(TRAAD, ROBOT, TOKEN),
            )
        }

    @Test
    fun `returnerer tom liste uten egne meldinger og null for ukjent traad`() =
        runBlocking {
            svar(meldinger = listOf(melding("annen", ident = "R654321")))
            assertEquals(emptyList<DialogMelding>(), service.hentMeldinger(TRAAD, ROBOT, TOKEN))

            svar(meldinger = null)
            assertEquals(emptyList<DialogMelding>(), service.hentMeldinger(TRAAD, ROBOT, TOKEN))

            coEvery { client.hentHenvendelse(TRAAD, TOKEN) } returns null
            assertNull(service.hentMeldinger(TRAAD, ROBOT, TOKEN))
        }

    @Test
    fun `skjermer kassert tekst men bevarer andre felter`() =
        runBlocking {
            val egen = melding("egen").copy(sladding = true, sladdet = true)
            svar(meldinger = listOf(egen, melding("annen", ident = "R654321")), kassert = "2026-01-01T12:59:59+01:00")

            assertEquals(
                listOf(
                    DialogMelding(
                        sendtDato = "2026-01-01T10:00:00Z",
                        fra = MeldingFra("NAVIDENT", ROBOT),
                        fritekst = "Innholdet i denne henvendelsen er slettet av NAV.",
                        meldingsId = "egen",
                        sladding = true,
                        sladdet = true,
                    ),
                ),
                service.hentMeldinger(TRAAD, ROBOT, TOKEN),
            )

            svar(meldinger = listOf(egen), kassert = "2026-01-01T13:00:01+01:00")
            assertEquals("Tekst egen", service.hentMeldinger(TRAAD, ROBOT, TOKEN)?.single()?.fritekst)
        }

    @Test
    fun `avviser annet traadsvar og ugyldige datoer uten aa eksponere innhold`() {
        val ugyldig = "PRIVAT_MARKOR_UGYLDIG_DATO"
        val svar =
            listOf(
                henvendelse(meldinger = listOf(melding("egen"))).copy(kjedeId = "annen-traad"),
                henvendelse(meldinger = listOf(melding("egen")), kassert = ugyldig),
                henvendelse(meldinger = listOf(melding("egen", dato = ugyldig))),
            )
        svar.forEach {
            coEvery { client.hentHenvendelse(TRAAD, TOKEN) } returns it
            val feil = assertThrows(WebStatusException::class.java) { runBlocking { service.hentMeldinger(TRAAD, ROBOT, TOKEN) } }
            assertEquals(HttpStatusCode.BadGateway, feil.status)
            assertFalse(feil.stackTraceToString().contains(ugyldig))
            assertNull(feil.cause)
        }
    }

    @Test
    fun `avviser blank robotident uten aa hente meldinger`() {
        val feil = assertThrows(WebStatusException::class.java) { runBlocking { service.hentMeldinger(TRAAD, " ", TOKEN) } }
        assertEquals(HttpStatusCode.Unauthorized, feil.status)
        coVerify(exactly = 0) { client.hentHenvendelse(any(), any()) }
    }

    private fun svar(
        meldinger: List<Melding>?,
        kassert: String? = null,
    ) {
        coEvery { client.hentHenvendelse(TRAAD, TOKEN) } returns henvendelse(meldinger, kassert)
    }

    private fun henvendelse(
        meldinger: List<Melding>?,
        kassert: String? = null,
    ) = Henvendelse(
        henvendelseType = Henvendelse.HenvendelseType.MELDINGSKJEDE,
        fnr = "SYNTETISK_FNR",
        aktorId = "SYNTETISK_AKTORID",
        opprettetDato = "2026-01-01T10:00:00Z",
        feilsendt = false,
        kjedeId = TRAAD,
        kasseringsDato = kassert,
        meldinger = meldinger,
    )

    private fun melding(
        id: String,
        ident: String? = ROBOT,
        type: IdentType = IdentType.NAVIDENT,
        dato: String = "2026-01-01T10:00:00Z",
    ) = Melding(sendtDato = dato, fra = SfMeldingFra(type, ident), fritekst = "Tekst $id", meldingsId = id)

    private companion object {
        const val TRAAD = "a0J3N000004dUBJUA2"
        const val ROBOT = "R123456"
        const val TOKEN = "syntetisk-token"
    }
}
