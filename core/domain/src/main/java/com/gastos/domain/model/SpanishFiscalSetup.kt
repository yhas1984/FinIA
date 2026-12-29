package com.gastos.domain.model

import kotlinx.serialization.Serializable

/** Territorio a efectos de IRPF o del impuesto indirecto (IVA/IGIC/IPSI/foral). */
@Serializable
enum class FiscalTerritory {
    COMUN, CANARIAS, CEUTA, MELILLA, BIZKAIA, GIPUZKOA, ALAVA, NAVARRA
}

/** Tipo de contribuyente del perfil fiscal. */
@Serializable
enum class FiscalContributorType {
    PARTICULAR, AUTONOMO_PF, SOCIEDAD, ENTIDAD_ATRIBUCION
}

/** Actividad económica principal. */
@Serializable
enum class FiscalActivityType {
    PROFESIONAL, EMPRESARIAL, AGRICOLA, MIXTA
}

/** Régimen de IRPF por el que se calcula el pago fraccionado. */
@Serializable
enum class IrpfRegime {
    ED_NORMAL, ED_SIMPLIFICADA, MODULOS
}

/** Régimen de IVA/IGIC/IPSI con el que tributa la actividad. */
@Serializable
enum class VatRegime {
    GENERAL, SIMPLIFICADO, RECARGO, REAGP, CRITERIO_CAJA, REDA
}

/** Operaciones que el MVP no calcula y que apagan el bloque de modelos. */
@Serializable
enum class SpecialOperation {
    INTRACOMUNITARIA, EXPORTACION, ISP, OSS, EXENTAS_ART20, PRORRATA,
    CERO_GRAVADO, CLIENTES_CANARIAS_CEUTA_MELILLA, CLIENTES_FUERA_ESPANA
}

/**
 * Situación fiscal declarada por el usuario. Nunca se deduce de Play, del idioma, de la moneda
 * ni del país de los documentos: solo cuenta lo que el usuario confirma.
 *
 * Los dos flags son internos y separados: el 303 y el 130 pueden activarse por separado.
 * [confirmedAt] nulo significa «sin contestar» y deja el libro en genérico.
 */
@Serializable
enum class ReferenceTurnover {
    NO_ACTIVITY, BELOW_85000, FROM_85000_TO_249999, AT_LEAST_250000
}

@Serializable
data class SpanishFiscalSetup(
    /** País fiscal elegido. Solo España habilita los modelos estatales. */
    val country: String? = null,
    val territory: FiscalTerritory? = null,
    val indirectTerritory: FiscalTerritory? = null,
    val contributorType: FiscalContributorType? = null,
    val activity: FiscalActivityType? = null,
    val irpfRegime: IrpfRegime? = null,
    val vatRegime: VatRegime? = null,
    val exempt130By70: Boolean? = null,
    val specialOperations: List<SpecialOperation> = emptyList(),
    /** Rendimiento neto del año anterior, para la casilla 13 del 130. */
    val previousYearNetIncome: Double? = null,
    /** Pagos 130 presentados que el usuario corrige a mano (casilla 05). */
    val prior130PaidOverride: Double? = null,
    /** Negativos de 130 anteriores pendientes (casilla 15). */
    val prior130NegativeBalance: Double? = null,
    val year: Int = 2026,
    /** Marca de elección explícita. Null = no contestado. */
    val confirmedAt: Long? = null,
    val turnover2025: ReferenceTurnover? = null,
    val fullRefund2025: Boolean? = null,
    val specialPayment036: Boolean? = null,
    /** Confirmed snapshots only. Each stored profile has an empty history. */
    val history: Map<Int, SpanishFiscalSetup> = emptyMap()
) {
    private val common get() = territory == FiscalTerritory.COMUN && indirectTerritory == FiscalTerritory.COMUN

    /**
     * El 0 % gravado (150–152) y las exentas del art. 20 son operaciones normales del 303:
     * no apagan el bloque. Solo las operaciones que el MVP no sabe casar (59/60/120/122/123/124,
     * prorrata, OSS, ISP, clientes de fuera del territorio común) lo apagan.
     */
    private val unsupportedOperations get() = specialOperations.any {
        it !in setOf(SpecialOperation.EXENTAS_ART20, SpecialOperation.CERO_GRAVADO)
    }

    /** La exención del 70 % solo puede eximir el 130 a profesionales (o agrícolas). */
    private val exemptionApplies get() = activity in setOf(
        FiscalActivityType.PROFESIONAL, FiscalActivityType.AGRICOLA
    )

    /** 303 solo con territorio común, autónomo PF, ED/EDS, IVA general y operaciones soportadas. */
    fun forYear(target: Int): SpanishFiscalSetup? = if (year == target) this
        else history[target]?.takeIf { it.year == target && it.isConfirmed }

    fun withHistoryFrom(saved: SpanishFiscalSetup): SpanishFiscalSetup {
        val snapshots = (saved.history + (saved.year to saved)).filter { (key, profile) ->
            key != year && profile.year == key && profile.isConfirmed
        }
        return copy(history = snapshots.mapValues { it.value.copy(history = emptyMap()) })
    }

    fun draftForYear(target: Int): SpanishFiscalSetup = forYear(target)?.copy(history = history)
        ?: copy(year = target, confirmedAt = null, previousYearNetIncome = null,
            prior130PaidOverride = null, prior130NegativeBalance = null, exempt130By70 = null,
            turnover2025 = null, fullRefund2025 = null, specialPayment036 = null)

    val requiresRefundAnswer get() = year == 2027 && turnover2025 == ReferenceTurnover.BELOW_85000
    val requires036Answer get() = year == 2027 && (turnover2025 == ReferenceTurnover.FROM_85000_TO_249999 ||
        (requiresRefundAnswer && fullRefund2025 == false))
    val referenceComplete get() = year != 2027 || (turnover2025 != null &&
        (!requiresRefundAnswer || fullRefund2025 != null) && (!requires036Answer || specialPayment036 != null))
    val rate130: Int? get() = when {
        year == 2026 -> 20
        year != 2027 || !referenceComplete -> null
        requiresRefundAnswer && fullRefund2025 == true -> null
        requires036Answer && specialPayment036 == true -> null
        turnover2025 == ReferenceTurnover.AT_LEAST_250000 -> 20
        else -> 19
    }

    val supports303: Boolean
        get() = confirmedAt != null && country.equals("ES", ignoreCase = true) && common &&
            contributorType == FiscalContributorType.AUTONOMO_PF &&
            irpfRegime in setOf(IrpfRegime.ED_NORMAL, IrpfRegime.ED_SIMPLIFICADA) &&
            vatRegime == VatRegime.GENERAL && !unsupportedOperations && year == 2026

    /**
     * 130 con territorio común, autónomo PF, ED normal o simplificada, IVA general y sin exención
     * del 70 %. La actividad agrícola y la mixta con componente agrícola (08–11) quedan fuera del
     * MVP; módulos, recargo, simplificado, REAGP, criterio de caja y REDA van a libro genérico.
     */
    val supports130: Boolean
        get() = confirmedAt != null && country.equals("ES", ignoreCase = true) && common &&
            contributorType == FiscalContributorType.AUTONOMO_PF &&
            irpfRegime in setOf(IrpfRegime.ED_NORMAL, IrpfRegime.ED_SIMPLIFICADA) &&
            vatRegime == VatRegime.GENERAL &&
            activity in setOf(FiscalActivityType.PROFESIONAL, FiscalActivityType.EMPRESARIAL) &&
            !(exempt130By70 == true && exemptionApplies) && !unsupportedOperations && rate130 != null

    val supportsAnyModel: Boolean get() = supports303 || supports130

    val isConfirmed: Boolean get() = confirmedAt != null

    /**
     * Aviso específico cuando el bloque de modelos queda apagado. Nombra el motivo y el modelo
     * que sí correspondería. Null si no hay nada que avisar.
     */
    fun modelWarning(): String? {
        if (!isConfirmed) return "Confirma tu situación fiscal para ver el 303/130 estimado."
        if (!country.equals("ES", ignoreCase = true)) return null
        return when {
            territory != null && territory != FiscalTerritory.COMUN -> when (territory) {
                FiscalTerritory.CANARIAS -> "En Canarias el impuesto indirecto es el IGIC (420/421). Este libro no calcula IGIC ni el 130 estatal."
                FiscalTerritory.CEUTA, FiscalTerritory.MELILLA -> "En Ceuta y Melilla el impuesto indirecto es el IPSI (001/420), no el IVA. Este libro no lo calcula."
                FiscalTerritory.BIZKAIA, FiscalTerritory.GIPUZKOA, FiscalTerritory.ALAVA, FiscalTerritory.NAVARRA ->
                    "Tu territorio tiene IVA e IRPF forales (303/300/F-69 y 130 foral). Este libro no calcula modelos forales."
            }
            indirectTerritory != null && indirectTerritory != FiscalTerritory.COMUN ->
                "El territorio del IVA no coincide con el de IRPF. Revisa tu domicilio fiscal con un gestor."
            contributorType != null && contributorType != FiscalContributorType.AUTONOMO_PF ->
                "Este libro cubre autónomos persona física. Sociedades y entidades en atribución tienen otros modelos."
            vatRegime != null && vatRegime != VatRegime.GENERAL -> when (vatRegime) {
                VatRegime.SIMPLIFICADO -> "El IVA simplificado se declara en el 303 con las casillas 47–58. Este libro no lo calcula: el bloque 303/130 queda en modo genérico."
                VatRegime.RECARGO -> "Como minorista en recargo de equivalencia no liquidas el 303 por esas ventas y el 130 no se calcula con este perfil. El libro queda en modo genérico."
                VatRegime.REAGP -> "En el régimen especial agrario no repercutes IVA y el 130 usa el apartado agrícola 08–11. Este libro no lo calcula: el bloque 303/130 queda en modo genérico."
                VatRegime.CRITERIO_CAJA -> "El criterio de caja exige las casillas 62/63/74/75 y devengo por cobro/pago. Este libro no lo calcula: el bloque 303/130 queda en modo genérico."
                VatRegime.REDA -> "El REDA sustituye los 303 trimestrales por una declaración anual. El bloque 303/130 queda en modo genérico."
            }
            irpfRegime == IrpfRegime.MODULOS -> "En módulos el pago fraccionado es el 131, no el 130, y el 303 no se calcula con este perfil. El libro queda en modo genérico."
            activity == FiscalActivityType.AGRICOLA ->
                "El 130 agrícola usa las casillas 08–11 (2 % del volumen). Este libro no lo calcula."
            activity == FiscalActivityType.MIXTA ->
                "Si tu actividad mixta incluye la parte agrícola, el 130 necesita 08–11. Este libro no la calcula; el 130 queda desactivado."
            specialOperations.any { it !in setOf(SpecialOperation.EXENTAS_ART20, SpecialOperation.CERO_GRAVADO) } ->
                "Has marcado operaciones fuera del MVP (" +
                    specialOperations.filter { it !in setOf(SpecialOperation.EXENTAS_ART20, SpecialOperation.CERO_GRAVADO) }
                        .joinToString(", ") { it.humanLabel() } +
                    "). Esas casillas no se calculan; consulta 59/60/120/122/123/124 y 349/369 con tu gestor."
            exempt130By70 == true && exemptionApplies ->
                "No estás obligado al 130 si el 70 % de tus ingresos profesionales del año anterior tuvo retención." +
                    if (supports303) " Se muestra solo el 303." else ""
            year == 2027 && !referenceComplete ->
                "Confirma los datos de referencia de 2025 y la opción de pago para estimar el 130 de 2027."
            requiresRefundAnswer && fullRefund2025 == true ->
                "Exoneración del 130 de 2027 por cifra de negocios y devolución en 2025."
            requires036Answer && specialPayment036 == true ->
                "Modalidad especial elegida en el 036. Consulta el pago domiciliado en la AEAT."
            year == 2027 -> "Estimación del 130 de 2027 con referencia a 2025. El 303 de 2027 queda fuera del alcance."
            year != 2026 -> "Ejercicio $year fuera del alcance del cálculo."
            else -> null
        }
    }
}

private fun SpecialOperation.humanLabel(): String = when (this) {
    SpecialOperation.INTRACOMUNITARIA -> "intracomunitarias"
    SpecialOperation.EXPORTACION -> "exportaciones"
    SpecialOperation.ISP -> "inversión del sujeto pasivo"
    SpecialOperation.OSS -> "OSS"
    SpecialOperation.EXENTAS_ART20 -> "exentas art. 20"
    SpecialOperation.PRORRATA -> "prorrata"
    SpecialOperation.CERO_GRAVADO -> "0 % gravado"
    SpecialOperation.CLIENTES_CANARIAS_CEUTA_MELILLA -> "clientes Canarias/Ceuta/Melilla"
    SpecialOperation.CLIENTES_FUERA_ESPANA -> "clientes fuera de España"
}

/** Etiquetas cortas para la tarjeta de ajustes. */
fun FiscalTerritory.label(): String = when (this) {
    FiscalTerritory.COMUN -> DisplayRegion.text("Común (Península y Baleares)", "Common territory (mainland and Balearic Islands)")
    FiscalTerritory.CANARIAS -> DisplayRegion.text("Canarias", "Canary Islands")
    FiscalTerritory.CEUTA -> "Ceuta"
    FiscalTerritory.MELILLA -> "Melilla"
    FiscalTerritory.BIZKAIA -> "Bizkaia"
    FiscalTerritory.GIPUZKOA -> "Gipuzkoa"
    FiscalTerritory.ALAVA -> "Álava"
    FiscalTerritory.NAVARRA -> "Navarra"
}

fun FiscalContributorType.label(): String = when (this) {
    FiscalContributorType.PARTICULAR -> DisplayRegion.text("Particular", "Individual")
    FiscalContributorType.AUTONOMO_PF -> DisplayRegion.text("Autónomo persona física", "Self-employed individual")
    FiscalContributorType.SOCIEDAD -> DisplayRegion.text("Sociedad", "Company")
    FiscalContributorType.ENTIDAD_ATRIBUCION -> DisplayRegion.text("Entidad en atribución", "Income attribution entity")
}

fun FiscalActivityType.label(): String = when (this) {
    FiscalActivityType.PROFESIONAL -> DisplayRegion.text("Profesional", "Professional")
    FiscalActivityType.EMPRESARIAL -> DisplayRegion.text("Empresarial", "Business")
    FiscalActivityType.AGRICOLA -> DisplayRegion.text("Agrícola, ganadera o pesquera", "Farming, livestock or fishing")
    FiscalActivityType.MIXTA -> DisplayRegion.text("Mixta", "Mixed")
}

fun IrpfRegime.label(): String = when (this) {
    IrpfRegime.ED_NORMAL -> DisplayRegion.text("Estimación directa normal", "Standard direct assessment")
    IrpfRegime.ED_SIMPLIFICADA -> DisplayRegion.text("Estimación directa simplificada", "Simplified direct assessment")
    IrpfRegime.MODULOS -> DisplayRegion.text("Módulos", "Objective assessment")
}

fun VatRegime.label(): String = when (this) {
    VatRegime.GENERAL -> DisplayRegion.text("IVA general", "General VAT")
    VatRegime.SIMPLIFICADO -> DisplayRegion.text("IVA simplificado", "Simplified VAT")
    VatRegime.RECARGO -> DisplayRegion.text("Recargo de equivalencia", "Equivalence surcharge")
    VatRegime.REAGP -> DisplayRegion.text("Régimen especial agrario (REAGP)", "Special agricultural scheme (REAGP)")
    VatRegime.CRITERIO_CAJA -> DisplayRegion.text("Criterio de caja", "Cash accounting")
    VatRegime.REDA -> "REDA 2027"
}

fun SpecialOperation.label(): String = when (this) {
    SpecialOperation.INTRACOMUNITARIA -> DisplayRegion.text("Intracomunitarias", "Intra-EU transactions")
    SpecialOperation.EXPORTACION -> DisplayRegion.text("Exportaciones", "Exports")
    SpecialOperation.ISP -> "ISP"
    SpecialOperation.OSS -> "OSS"
    SpecialOperation.EXENTAS_ART20 -> DisplayRegion.text("Exentas art. 20", "Art. 20 exemptions")
    SpecialOperation.PRORRATA -> DisplayRegion.text("Prorrata", "Pro rata")
    SpecialOperation.CERO_GRAVADO -> DisplayRegion.text("0 % gravado", "Zero-rated")
    SpecialOperation.CLIENTES_CANARIAS_CEUTA_MELILLA -> DisplayRegion.text("Clientes Canarias/Ceuta/Melilla", "Customers in Canary Islands, Ceuta or Melilla")
    SpecialOperation.CLIENTES_FUERA_ESPANA -> DisplayRegion.text("Clientes fuera de España", "Customers outside Spain")
}
