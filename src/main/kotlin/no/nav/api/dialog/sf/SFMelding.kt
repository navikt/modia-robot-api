package no.nav.api.dialog.sf

import kotlinx.serialization.Serializable

@Serializable
data class DialogMelding(
    val sendtDato: String,
    val fra: MeldingFra,
    val fritekst: String? = null,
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
