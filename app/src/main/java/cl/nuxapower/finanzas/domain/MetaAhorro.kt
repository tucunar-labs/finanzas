// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Tucunar SpA

package cl.nuxapower.finanzas.domain

import java.time.Year
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/** Estado de avance de una meta de ahorro respecto a su plazo y tasa mensual de ahorro. */
enum class EstadoMetaAhorro {
    /** El monto ahorrado alcanzó o superó el objetivo. */
    COMPLETADA,

    /** Progresa a un ritmo que permite alcanzar la meta en plazo (o ahorra positivamente sin fecha límite). */
    EN_CAMINO,

    /** Tiene ahorro mensual positivo, pero el ritmo actual no basta para la fecha límite o el plazo ya venció. */
    ATRASADA,

    /** No registra ahorro mensual positivo ni ha completado la meta (o su objetivo no es positivo). */
    SIN_AHORRO,
}

/** Definición pura de una meta de ahorro en CLP. */
data class MetaAhorro(
    val id: String,
    val nombre: String,
    /** Monto objetivo en CLP (valores <= 0 se manejan de forma segura sin división por cero). */
    val montoObjetivo: Long,
    /** Monto actualmente ahorrado en CLP (valores negativos se acotan a 0 para el cálculo de avance). */
    val montoActual: Long,
    /** Mes objetivo de cumplimiento; `null` si la meta no tiene fecha límite. */
    val mesObjetivo: YearMonth? = null,
)

/** Resultado de evaluar una [MetaAhorro] frente a un mes de referencia y un ahorro mensual estimado. */
data class EvaluacionMetaAhorro(
    val meta: MetaAhorro,
    /** Monto faltante para completar la meta en CLP (0 si ya se completó o el objetivo no es positivo). */
    val montoRestante: Long,
    /** Excedente ahorrado por sobre el objetivo en CLP (0 si aún no se supera o el objetivo no es positivo). */
    val excedente: Long,
    /** Progreso explícito en porcentaje (0.0..100.0+; puede superar 100.0 si la meta está sobre-financiada). */
    val progresoPorcentaje: Double,
    /** Progreso acotado al rango 0.0..100.0 para barras de avance. */
    val progresoAcotado: Double,
    /**
     * Meses entre el mes de referencia y [MetaAhorro.mesObjetivo]:
     * - `null` si la meta no tiene fecha límite.
     * - `0L` si la fecha límite es el mismo mes de referencia.
     * - Negativo si la fecha límite ya pasó.
     */
    val mesesRestantes: Long?,
    /** Indica si [MetaAhorro.mesObjetivo] es estrictamente anterior al mes de referencia. */
    val plazoVencido: Boolean,
    /**
     * Ahorro mensual mínimo requerido (redondeado hacia arriba en CLP) para cumplir la meta
     * en plazo. Es `0L` si ya está completada o el objetivo no es positivo, `null` si no tiene
     * fecha límite, y coincide con [montoRestante] si vence este mes o ya venció.
     */
    val ahorroMensualRequerido: Long?,
    /**
     * Meses necesarios (redondeados hacia arriba) para alcanzar la meta con el ahorro mensual
     * evaluado. Es `0L` si ya está completada, o `null` si no hay ahorro positivo o el objetivo
     * no es positivo.
     */
    val mesesProyectados: Long?,
    /**
     * Mes estimado de cumplimiento según [mesesProyectados]; `null` si no es alcanzable con el
     * ritmo actual o excede el rango representable de [YearMonth].
     */
    val mesEstimadoCumplimiento: YearMonth?,
    /**
     * Diferencia mensual entre el ahorro disponible (>= 0) y [ahorroMensualRequerido].
     * Positivo indica superávit; negativo indica déficit. `null` si no hay fecha límite.
     */
    val brechaMensual: Long?,
    val estado: EstadoMetaAhorro,
) {
    val estaCompletada: Boolean get() = estado == EstadoMetaAhorro.COMPLETADA
    val estaSobreFinanciada: Boolean get() = excedente > 0L
}

/** Consolidado de evaluación para un conjunto de metas de ahorro. */
data class ResumenMetasAhorro(
    val mesReferencia: YearMonth,
    /** Ahorro mensual considerado en la evaluación (acotado a >= 0). */
    val ahorroMensualEvaluado: Long,
    /** Evaluaciones ordenadas por urgencia: ATRASADA, SIN_AHORRO, EN_CAMINO, COMPLETADA. */
    val evaluaciones: List<EvaluacionMetaAhorro>,
    /** Suma saturada de los montos objetivo positivos de las metas evaluadas. */
    val totalObjetivo: Long,
    /** Suma saturada de los montos ahorrados (>= 0) de las metas con objetivo positivo. */
    val totalAhorrado: Long,
    /** Suma saturada de los montos faltantes individuales (no compensa déficits con excedentes). */
    val totalRestante: Long,
    /** Progreso agregado explícito (0.0..100.0+) calculado sobre [totalAhorrado] y [totalObjetivo]. */
    val progresoGlobalPorcentaje: Double,
    /** Progreso agregado acotado al rango 0.0..100.0. */
    val progresoGlobalAcotado: Double,
    val cantidadCompletadas: Int,
    val cantidadEnCamino: Int,
    val cantidadAtrasadas: Int,
    val cantidadSinAhorro: Int,
) {
    val totalMetas: Int get() = evaluaciones.size
    val estaVacio: Boolean get() = evaluaciones.isEmpty()
}

private val comparadorEvaluacionesMeta: Comparator<EvaluacionMetaAhorro> =
    compareBy<EvaluacionMetaAhorro> { prioridadEstado(it.estado) }
        .thenBy { it.meta.mesObjetivo == null }
        .thenBy { it.meta.mesObjetivo }
        .thenByDescending { it.montoRestante }
        .thenBy { it.meta.nombre }
        .thenBy { it.meta.id }

/**
 * Evalúa el progreso, el monto restante, el ahorro mensual requerido, los meses proyectados
 * y el estado de una [MetaAhorro] respecto a [mesActual] y una tasa de ahorro mensual.
 *
 * Todas las operaciones enteras están protegidas contra overflow en [Long].
 */
fun evaluarMetaAhorro(
    meta: MetaAhorro,
    ahorroMensual: Long,
    mesActual: YearMonth = YearMonth.now(),
): EvaluacionMetaAhorro {
    val ahorroEfectivo = ahorroMensual.coerceAtLeast(0L)
    val mesesRestantes = meta.mesObjetivo?.let { ChronoUnit.MONTHS.between(mesActual, it) }
    val plazoVencido = mesesRestantes != null && mesesRestantes < 0L

    if (meta.montoObjetivo <= 0L) {
        val requerido = if (meta.mesObjetivo != null) 0L else null
        return EvaluacionMetaAhorro(
            meta = meta,
            montoRestante = 0L,
            excedente = 0L,
            progresoPorcentaje = 0.0,
            progresoAcotado = 0.0,
            mesesRestantes = mesesRestantes,
            plazoVencido = plazoVencido,
            ahorroMensualRequerido = requerido,
            mesesProyectados = null,
            mesEstimadoCumplimiento = null,
            brechaMensual = requerido?.let { ahorroEfectivo },
            estado = EstadoMetaAhorro.SIN_AHORRO,
        )
    }

    val actualEfectivo = meta.montoActual.coerceAtLeast(0L)
    val progresoPorcentaje = calcularProgresoPorcentaje(actualEfectivo, meta.montoObjetivo)
    val progresoAcotado = progresoPorcentaje.coerceIn(0.0, 100.0)

    if (actualEfectivo >= meta.montoObjetivo) {
        val excedente = restarSaturado(actualEfectivo, meta.montoObjetivo)
        val requerido = if (meta.mesObjetivo != null) 0L else null
        return EvaluacionMetaAhorro(
            meta = meta,
            montoRestante = 0L,
            excedente = excedente,
            progresoPorcentaje = progresoPorcentaje,
            progresoAcotado = progresoAcotado,
            mesesRestantes = mesesRestantes,
            plazoVencido = plazoVencido,
            ahorroMensualRequerido = requerido,
            mesesProyectados = 0L,
            mesEstimadoCumplimiento = mesActual,
            brechaMensual = requerido?.let { ahorroEfectivo },
            estado = EstadoMetaAhorro.COMPLETADA,
        )
    }

    val montoRestante = restarSaturado(meta.montoObjetivo, actualEfectivo)
    val ahorroMensualRequerido = when {
        mesesRestantes == null -> null
        mesesRestantes <= 0L -> montoRestante
        else -> dividirRedondeandoArriba(montoRestante, mesesRestantes)
    }
    val mesesProyectados = if (ahorroEfectivo > 0L) {
        dividirRedondeandoArriba(montoRestante, ahorroEfectivo)
    } else {
        null
    }
    val mesEstimadoCumplimiento = mesesProyectados?.let { sumarMesesSeguro(mesActual, it) }
    val brechaMensual = ahorroMensualRequerido?.let { restarSaturado(ahorroEfectivo, it) }

    val estado = when {
        ahorroEfectivo <= 0L -> EstadoMetaAhorro.SIN_AHORRO
        plazoVencido -> EstadoMetaAhorro.ATRASADA
        ahorroMensualRequerido == null -> EstadoMetaAhorro.EN_CAMINO
        ahorroEfectivo >= ahorroMensualRequerido -> EstadoMetaAhorro.EN_CAMINO
        else -> EstadoMetaAhorro.ATRASADA
    }

    return EvaluacionMetaAhorro(
        meta = meta,
        montoRestante = montoRestante,
        excedente = 0L,
        progresoPorcentaje = progresoPorcentaje,
        progresoAcotado = progresoAcotado,
        mesesRestantes = mesesRestantes,
        plazoVencido = plazoVencido,
        ahorroMensualRequerido = ahorroMensualRequerido,
        mesesProyectados = mesesProyectados,
        mesEstimadoCumplimiento = mesEstimadoCumplimiento,
        brechaMensual = brechaMensual,
        estado = estado,
    )
}

/**
 * Evalúa un lote de metas de ahorro y retorna un [ResumenMetasAhorro] con totales agregados
 * seguros ante overflow y las evaluaciones ordenadas de forma determinista por urgencia.
 */
fun evaluarMetasAhorro(
    metas: List<MetaAhorro>,
    ahorroMensual: Long,
    mesActual: YearMonth = YearMonth.now(),
): ResumenMetasAhorro {
    val ahorroEfectivo = ahorroMensual.coerceAtLeast(0L)
    if (metas.isEmpty()) {
        return ResumenMetasAhorro(
            mesReferencia = mesActual,
            ahorroMensualEvaluado = ahorroEfectivo,
            evaluaciones = emptyList(),
            totalObjetivo = 0L,
            totalAhorrado = 0L,
            totalRestante = 0L,
            progresoGlobalPorcentaje = 0.0,
            progresoGlobalAcotado = 0.0,
            cantidadCompletadas = 0,
            cantidadEnCamino = 0,
            cantidadAtrasadas = 0,
            cantidadSinAhorro = 0,
        )
    }

    val evaluaciones = metas
        .map { evaluarMetaAhorro(it, ahorroEfectivo, mesActual) }
        .sortedWith(comparadorEvaluacionesMeta)

    var totalObjetivo = 0L
    var totalAhorrado = 0L
    var totalRestante = 0L
    var completadas = 0
    var enCamino = 0
    var atrasadas = 0
    var sinAhorro = 0

    for (eval in evaluaciones) {
        if (eval.meta.montoObjetivo > 0L) {
            totalObjetivo = sumarSaturado(totalObjetivo, eval.meta.montoObjetivo)
            totalAhorrado = sumarSaturado(totalAhorrado, eval.meta.montoActual.coerceAtLeast(0L))
            totalRestante = sumarSaturado(totalRestante, eval.montoRestante)
        }
        when (eval.estado) {
            EstadoMetaAhorro.COMPLETADA -> completadas++
            EstadoMetaAhorro.EN_CAMINO -> enCamino++
            EstadoMetaAhorro.ATRASADA -> atrasadas++
            EstadoMetaAhorro.SIN_AHORRO -> sinAhorro++
        }
    }

    val progresoGlobal = calcularProgresoPorcentaje(totalAhorrado, totalObjetivo)

    return ResumenMetasAhorro(
        mesReferencia = mesActual,
        ahorroMensualEvaluado = ahorroEfectivo,
        evaluaciones = evaluaciones,
        totalObjetivo = totalObjetivo,
        totalAhorrado = totalAhorrado,
        totalRestante = totalRestante,
        progresoGlobalPorcentaje = progresoGlobal,
        progresoGlobalAcotado = progresoGlobal.coerceIn(0.0, 100.0),
        cantidadCompletadas = completadas,
        cantidadEnCamino = enCamino,
        cantidadAtrasadas = atrasadas,
        cantidadSinAhorro = sinAhorro,
    )
}

private fun prioridadEstado(estado: EstadoMetaAhorro): Int = when (estado) {
    EstadoMetaAhorro.ATRASADA -> 0
    EstadoMetaAhorro.SIN_AHORRO -> 1
    EstadoMetaAhorro.EN_CAMINO -> 2
    EstadoMetaAhorro.COMPLETADA -> 3
}

private fun calcularProgresoPorcentaje(actual: Long, objetivo: Long): Double {
    if (objetivo <= 0L || actual <= 0L) return 0.0
    val porcentaje = (actual.toDouble() / objetivo.toDouble()) * 100.0
    return when {
        actual < objetivo && porcentaje >= 100.0 -> Math.nextDown(100.0)
        actual == objetivo -> 100.0
        else -> porcentaje
    }
}

private fun dividirRedondeandoArriba(dividendo: Long, divisor: Long): Long {
    val cociente = dividendo / divisor
    val resto = dividendo % divisor
    return if (resto > 0L) cociente + 1L else cociente
}

private fun sumarSaturado(a: Long, b: Long): Long {
    val suma = a + b
    if (((a xor suma) and (b xor suma)) < 0L) {
        return if (a >= 0L) Long.MAX_VALUE else Long.MIN_VALUE
    }
    return suma
}

private fun restarSaturado(a: Long, b: Long): Long {
    val resta = a - b
    if (((a xor b) and (a xor resta)) < 0L) {
        return if (a >= 0L) Long.MAX_VALUE else Long.MIN_VALUE
    }
    return resta
}

private fun sumarMesesSeguro(mes: YearMonth, meses: Long): YearMonth? {
    val maxMesesAdelante = (Year.MAX_VALUE.toLong() - mes.year.toLong()) * 12L + (12 - mes.monthValue)
    return if (meses > maxMesesAdelante) null else mes.plusMonths(meses)
}
