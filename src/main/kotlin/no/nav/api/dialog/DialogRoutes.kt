package no.nav.api.dialog

import io.bkbn.kompendium.core.metadata.GetInfo
import io.bkbn.kompendium.core.metadata.PostInfo
import io.bkbn.kompendium.core.metadata.ResponseInfo
import io.bkbn.kompendium.core.plugin.NotarizedRoute
import io.bkbn.kompendium.json.schema.definition.TypeDefinition
import io.bkbn.kompendium.oas.payload.Parameter
import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import no.nav.api.CommonModels
import no.nav.api.dialog.DialogService.*
import no.nav.api.dialog.sf.DialogMelding
import no.nav.plugins.HttpErrorResponse
import no.nav.utils.getJWT
import no.nav.utils.getJWTPrincipalIdent
import no.nav.utils.getJWTPrincipalSubject
import kotlin.reflect.typeOf

fun Route.configureDialogRoutes(dialogService: DialogService) {
    route("dialog") {
        route("melding/{traadId}") {
            install(NotarizedRoute()) {
                get = Api.hentMeldinger
            }
            get {
                val traadId =
                    call.parameters["traadId"]
                        ?.takeIf { it.matches(Regex("[A-Za-z0-9_-]+")) && "---" !in it }
                        ?: throw BadRequestException("Ugyldig tråd-ID")
                val meldinger =
                    dialogService.hentMeldinger(
                        traadId,
                        call.getJWTPrincipalIdent(),
                        call.getJWT(),
                    )
                if (meldinger == null) {
                    call.respond(HttpStatusCode.NotFound)
                } else {
                    call.respond(meldinger)
                }
            }
        }
        route("sendinfomelding") {
            install(NotarizedRoute()) {
                post = Api.sendInfoMelding
            }
            post {
                val payload = call.getJWT()
                val request: MeldingRequestV2 = call.receive()
                val ident = call.getJWTPrincipalSubject()
                call.respond(
                    dialogService.sendInfomelding(
                        request.fnr,
                        request,
                        ident,
                        payload,
                        request.tildelMeg,
                    ),
                )
            }
        }
        route("sendsporsmal") {
            install(NotarizedRoute()) {
                post = Api.sendSporsmal
            }
            post {
                val payload = call.getJWT()
                val request: MeldingRequestV2 = call.receive()
                val ident = call.getJWTPrincipalSubject()
                call.respond(
                    dialogService.sendSporsmal(
                        request.fnr,
                        request,
                        ident,
                        payload,
                        request.tildelMeg,
                    ),
                )
            }
        }
    }
}

private object Api {
    val hentMeldinger =
        GetInfo.builder {
            summary("Henter robotens egne meldinger i en tråd")
            description(
                "Hentes direkte fra Salesforce. Bare meldinger med innlogget robotident som avsender returneres. " +
                    "Kassert innhold skjermes. Det gjøres ingen ekstra kontroll av tilgang til journalførte temaer.",
            )
            request {
                parameters(
                    Parameter(
                        name = "traadId",
                        `in` = Parameter.Location.path,
                        schema = TypeDefinition.STRING,
                        required = true,
                        description = "Trådens kjedeId fra Salesforce",
                    ),
                )
            }
            response {
                responseType(typeOf<List<DialogMelding>>())
                responseCode(HttpStatusCode.OK)
                description("Robotens egne meldinger i kronologisk rekkefølge. Tom liste hvis roboten ikke har sendt meldinger i tråden.")
            }
            tags("Dialog")
            canRespond(
                CommonModels.standardResponses +
                    CommonModels.badRequestResponse +
                    CommonModels.forbiddenResponse +
                    CommonModels.notFoundResponse +
                    ResponseInfo.builder {
                        responseCode(HttpStatusCode.BadGateway)
                        responseType(typeOf<HttpErrorResponse>())
                        description("Salesforce-oppslaget feilet eller returnerte et ugyldig svar. Ingen meldinger returneres.")
                    },
            )
        }

    val sendInfoMelding =
        PostInfo.builder {
            summary("Sender infomelding til bruker")
            description("")
            request {
                requestType(typeOf<MeldingRequestV2>())
                description(
                    """
                    Innholdet i meldingen, temaet meldingen skal knyttes til, enheten som sender meldingen og tildelMeg 
                    som angir om meldingen skal tildeles innlogget veileder. Standardverdi er false.
                    Tekster som inneholder referanser til brukers navn og fødselsnummer (og kun disse) vil bli omgjort med riktig verdier
                    før innsending. Eksempel på referanse: [bruker.fornavn], [bruker.etternavn] etc.
                    """.trimIndent(),
                )
            }
            response {
                responseType(typeOf<Response>())
                responseCode(HttpStatusCode.OK)
                description("Referanse til meldingen som ble sendt til bruker")
            }
            tags("Dialog")
            canRespond(CommonModels.standardResponses + CommonModels.badRequestResponse)
        }

    val sendSporsmal =
        PostInfo.builder {
            summary("Sender spørsmål til bruker")
            description("")
            request {
                requestType(typeOf<MeldingRequestV2>())
                description(
                    """
                    Innholdet i meldingen, temaet meldingen skal knyttes til, enheten som sender meldingen og tildelMeg 
                    som angir om meldingen skal tildeles innlogget veileder. Standardverdi er false.
                    Tekster som inneholder referanser til brukers navn og fødselsnummer (og kun disse) vil bli omgjort med riktig verdier
                    før innsending. Eksempel på referanse: [bruker.fornavn], [bruker.etternavn] etc.
                    """.trimIndent(),
                )
            }
            response {
                responseType(typeOf<Response>())
                responseCode(HttpStatusCode.OK)
                description("Referanse til meldingen som ble sendt til bruker")
            }
            tags("Dialog")
            canRespond(CommonModels.standardResponses + CommonModels.badRequestResponse)
        }
}
