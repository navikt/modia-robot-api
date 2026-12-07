package no.nav.api.dialog.sf

import io.ktor.http.HttpStatusCode
import no.nav.api.dialog.DialogService.*
import no.nav.api.generated.sf.models.MeldingFra.IdentType
import no.nav.plugins.WebStatusException
import java.time.Clock
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

class SFService(
    private val sfClient: SFClient,
    private val clock: Clock = Clock.systemUTC(),
) {
    suspend fun hentMeldinger(
        kjedeId: String,
        robotIdent: String,
        token: String,
    ): List<DialogMelding>? {
        if (robotIdent.isBlank()) throw WebStatusException("Robotident mangler", HttpStatusCode.Unauthorized)
        val henvendelse = sfClient.hentHenvendelse(kjedeId, token) ?: return null
        if (henvendelse.kjedeId != kjedeId) throw leseFeil()

        try {
            val kassert = henvendelse.kasseringsDato?.let { OffsetDateTime.parse(it).toInstant().isBefore(clock.instant()) } == true
            return henvendelse.meldinger
                .orEmpty()
                .filter { it.fra.identType == IdentType.NAVIDENT && it.fra.ident == robotIdent }
                .map { OffsetDateTime.parse(it.sendtDato).toInstant() to it }
                .sortedBy { it.first }
                .map { (_, melding) ->
                    DialogMelding(
                        sendtDato = melding.sendtDato,
                        fra = MeldingFra(melding.fra.identType.value, melding.fra.ident, melding.fra.navEnhet),
                        fritekst = if (kassert) "Innholdet i denne henvendelsen er slettet av NAV." else melding.fritekst,
                        lestDato = melding.lestDato,
                        kanal = melding.kanal?.value,
                        meldingsId = melding.meldingsId,
                        sladding = melding.sladding,
                        sladdet = melding.sladdet,
                    )
                }
        } catch (_: DateTimeParseException) {
            throw leseFeil()
        }
    }

    suspend fun sendSporsmal(
        request: SfMeldingRequest,
        ident: String,
        token: String,
    ): Response {
        val nyHenvendelse = sfClient.sendSporsmal(request, ident, token)
        return Response(nyHenvendelse.kjedeId)
    }

    suspend fun sendInfomelding(
        request: SfMeldingRequest,
        ident: String,
        token: String,
    ): Response {
        val nyHenvendelse = sfClient.sendInfomelding(request, ident, token)
        return Response(nyHenvendelse.kjedeId)
    }

    suspend fun journalforMelding(
        request: JournalforRequest,
        ident: String,
        token: String,
    ) {
        sfClient.journalforMelding(request, ident, token)
    }

    suspend fun lukkTraad(
        kjedeId: String,
        token: String,
    ) {
        sfClient.lukkTraad(kjedeId, token)
    }
}
