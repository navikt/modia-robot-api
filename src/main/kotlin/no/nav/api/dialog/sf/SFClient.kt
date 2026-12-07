package no.nav.api.dialog.sf

import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.engine.okhttp.*
import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.serialization.JsonConvertException
import kotlinx.serialization.Serializable
import no.nav.api.dialog.DialogService.*
import no.nav.api.generated.sf.models.Henvendelse
import no.nav.plugins.WebStatusException
import no.nav.utils.*
import java.io.IOException

class SFClient(
    private val sfUrl: String,
    private val oboTokenProvider: BoundedOnBehalfOfTokenClient,
) {
    private val client =
        HttpClient(OkHttp) {
            installContentNegotiationAndIgnoreUnknownKeys()
            engine {
                addInterceptor(XCorrelationIdInterceptor())
                addInterceptor(
                    LoggingInterceptor(
                        name = "sf-henvendelse-api",
                        callIdExtractor = { getCallId() },
                    ),
                )
            }
        }

    internal suspend fun hentHenvendelse(
        kjedeId: String,
        token: String,
    ): Henvendelse? =
        externalServiceCall {
            try {
                val response =
                    client.get(sfUrl) {
                        url { appendPathSegments("henvendelseinfo", "henvendelse", kjedeId) }
                        header(HttpHeaders.Authorization, "Bearer ${oboTokenProvider.exchangeOnBehalfOfToken(token)}")
                    }
                when (response.status) {
                    HttpStatusCode.OK -> {
                        response.body<Henvendelse>()
                    }

                    HttpStatusCode.NotFound -> {
                        null
                    }

                    HttpStatusCode.Forbidden -> {
                        throw WebStatusException("Salesforce avviste tilgang til tråden", HttpStatusCode.Forbidden)
                    }

                    else -> {
                        throw leseFeil()
                    }
                }
            } catch (_: JsonConvertException) {
                throw leseFeil()
            } catch (_: IOException) {
                throw leseFeil()
            }
        }

    @Serializable
    data class HenvendelseDTO(
        val kjedeId: String,
    )

    suspend fun sendSporsmal(
        request: SfMeldingRequest,
        ident: String,
        token: String,
    ): HenvendelseDTO =
        externalServiceCall {
            client
                .post("$sfUrl/henvendelse/ny/melding") {
                    headers {
                        append("Nav-Ident", ident)
                    }
                    header("Authorization", "Bearer ${oboTokenProvider.exchangeOnBehalfOfToken(token)}")
                    contentType(ContentType.Application.Json)
                    setBody(request)
                }.body()
        }

    suspend fun sendInfomelding(
        request: SfMeldingRequest,
        ident: String,
        token: String,
    ): HenvendelseDTO =
        externalServiceCall {
            client
                .post("$sfUrl/henvendelse/ny/melding") {
                    headers {
                        append("Nav-Ident", ident)
                    }
                    header("Authorization", "Bearer ${oboTokenProvider.exchangeOnBehalfOfToken(token)}")
                    contentType(ContentType.Application.Json)
                    setBody(request)
                }.body()
        }

    suspend fun journalforMelding(
        request: JournalforRequest,
        ident: String,
        token: String,
    ): Unit =
        externalServiceCall {
            client.post("$sfUrl/henvendelse/journal") {
                headers {
                    append("Nav-Ident", ident)
                }
                header("Authorization", "Bearer ${oboTokenProvider.exchangeOnBehalfOfToken(token)}")
                contentType(ContentType.Application.Json)
                setBody(request)
            }
        }

    suspend fun lukkTraad(
        kjedeId: String,
        token: String,
    ): Unit =
        externalServiceCall {
            client.post("$sfUrl/henvendelse/meldingskjede/lukk?kjedeId=$kjedeId") {
                header("Authorization", "Bearer ${oboTokenProvider.exchangeOnBehalfOfToken(token)}")
            }
        }
}

internal fun leseFeil() = WebStatusException("Henting av meldinger fra Salesforce feilet", HttpStatusCode.BadGateway)
