package no.nav.api.dialog.sf

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

@Serializable
data class DialogMelding(
    val sendtDato: String,
    val fra: MeldingFra,
    val fritekst: String? = null,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val lestDato: String? = null,
    val kanal: String? = null,
    val meldingsId: String? = null,
    val sladding: Boolean? = null,
    val sladdet: Boolean? = null,
)

@Serializable
data class MeldingFra(
    val identType: String,
    val ident: String? = null,
    val navEnhet: String? = null,
)
