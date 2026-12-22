// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Tucunar SpA

package cl.nuxapower.finanzas.domain

import cl.nuxapower.finanzas.data.model.Categoria
import cl.nuxapower.finanzas.data.model.Movimiento
import cl.nuxapower.finanzas.util.formatoClp
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private const val TASA_AHORRO_OBJETIVO_DEFECTO = 20.0
private const val UMBRAL_CARGA_FIJA_DEFECTO = 0.50
private const val EPSILON_UMBRAL = 1e-9

/** Nivel global de salud financiera del hogar para el mes analizado. */
enum class NivelSaludFinanciera {
    /** Flujo positivo, tasa de ahorro saludable, sin excesos de presupuesto ni alertas. */
    SALUDABLE,

    /** Sin déficit ni topes rotos, pero con advertencias de ritmo, ahorro o compromisos fijos. */
    ATENCION,

    /** Existen alertas críticas: déficit mensual, presupuestos excedidos o compromisos mayores al ingreso. */
    CRITICO,
}

/** Severidad de una alerta financiera. */
enum class SeveridadAlerta {
    ADVERTENCIA,
    CRITICA,
}

/** Causa específica de una alerta financiera del resumen ejecutivo. */
enum class TipoAlertaFinanciera {
    DEFICIT_MENSUAL,
    PRESUPUESTO_EXCEDIDO,
    RITMO_PRESUPUESTO_EXCEDIDO,
    COMPROMISOS_ALTOS,
    SIN_FLUJO_DISCRECIONAL,
    TASA_AHORRO_BAJA,
}

/** Alerta accionable derivada de tendencias, presupuesto o gastos recurrentes. */
data class AlertaFinanciera(
    val tipo: TipoAlertaFinanciera,
    val severidad: SeveridadAlerta,
    val titulo: String,
    val detalle: String,
    val categoriaId: String? = null,
    /** Monto de desvío, exceso o déficit relevante en CLP (siempre >= 0). */
    val montoImpacto: Long = 0L,
)

/**
 * Descomposición del gasto mensual entre compromisos fijos (recurrentes) y gasto variable.
 *
 * Invariantes:
 * - `gastoFijo + gastoVariable == gastoTotal`
 * - `gastoFijo + pendienteFijoEstimado == gastoFijoComprometido`
 * - Si `gastoTotal > 0`, `fraccionFijo + fraccionVariable == 1.0`.
 */
data class DesgloseFijoVariable(
    /** Gasto real total registrado en el mes. */
    val gastoTotal: Long,
    /** Total mensual comprometido según patrones recurrentes detectados. */
    val gastoFijoComprometido: Long,
    /** Porción fija efectiva del gasto real del mes (`min(gastoTotal, gastoFijoComprometido)`). */
    val gastoFijo: Long,
    /** Porción variable del gasto real del mes (`gastoTotal - gastoFijo`). */
    val gastoVariable: Long,
    /** Compromiso fijo estimado aún no reflejado en el gasto real del mes. */
    val pendienteFijoEstimado: Long,
    /** Fracción fija sobre el gasto total del mes (0.0..1.0; 0.0 si no hubo gastos). */
    val fraccionFijo: Double,
    /** Fracción variable sobre el gasto total del mes (0.0..1.0; 0.0 si no hubo gastos). */
    val fraccionVariable: Double,
    /** Razón `gastoFijo / gastoVariable`; null si `gastoVariable == 0`. */
    val ratioFijoVariable: Double?,
    /** Proporción del ingreso mensual comprometida en gastos fijos; null si `ingresosMes <= 0`. */
    val cargaFijaSobreIngreso: Double?,
)

/** Instantánea ejecutiva de la salud financiera del hogar para un mes específico. */
data class ResumenEjecutivo(
    val mes: YearMonth,
    val ingresosMes: Long,
    val gastosMes: Long,
    val tasaAhorroObjetivo: Double,
    val umbralCargaFijaMaxima: Double,
    val desgloseGasto: DesgloseFijoVariable,
    /** Ingreso del mes menos compromisos fijos recurrentes (`ingresosMes - gastoFijoComprometido`). */
    val flujoLibreDiscrecional: Long,
    /**
     * Ingreso del mes menos compromisos fijos totales y gasto variable ya ejecutado.
     * Reserva los gastos fijos aún pendientes para no sobrestimar el margen real disponible.
     */
    val flujoLibreDespuesDeCompromisos: Long,
    val ingresoRecurrenteEstimado: Long,
    val balanceMensualRecurrente: Long,
    val tendenciaMes: TendenciaMensual,
    val tendencias: AnalisisTendencias,
    val proyeccionPresupuesto: ResumenProyeccionPresupuesto,
    val recurrentes: ResumenRecurrentes,
    /** Alertas ordenadas por severidad (CRITICA primero) y monto de impacto descendente. */
    val alertas: List<AlertaFinanciera>,
    val nivelSalud: NivelSaludFinanciera,
) {
    /** Balance neto real del mes (`ingresosMes - gastosMes`). */
    val balanceMes: Long get() = ingresosMes - gastosMes

    /**
     * Tasa de ahorro del mes como porcentaje (p. ej. 25.0 = 25%).
     * Null si no hubo ingresos positivos en el mes.
     */
    val tasaAhorroMes: Double? get() = calcularTasaAhorro(ingresosMes, gastosMes)

    /** Diferencia en puntos porcentuales entre la tasa de ahorro del mes y la meta. */
    val desvioTasaAhorroPuntos: Double? get() = tasaAhorroMes?.let { it - tasaAhorroObjetivo }

    /** Tasa de ahorro acumulada de la ventana de tendencias. */
    val tasaAhorroPeriodo: Double? get() = tendencias.tasaAhorroPeriodo

    val alertasCriticas: List<AlertaFinanciera>
        get() = alertas.filter { it.severidad == SeveridadAlerta.CRITICA }

    val alertasAdvertencia: List<AlertaFinanciera>
        get() = alertas.filter { it.severidad == SeveridadAlerta.ADVERTENCIA }

    val tieneAlertas: Boolean get() = alertas.isNotEmpty()

    /** Fracción del presupuesto mensual efectivamente gastada; null si no hay presupuesto. */
    val ratioPresupuestoUsado: Double?
        get() = if (proyeccionPresupuesto.totalPresupuesto > 0L) {
            proyeccionPresupuesto.totalGastado.toDouble() / proyeccionPresupuesto.totalPresupuesto
        } else {
            null
        }

    /** Fracción del presupuesto mensual proyectada al cierre; null si no hay presupuesto. */
    val ratioPresupuestoProyectado: Double?
        get() = if (proyeccionPresupuesto.totalPresupuesto > 0L) {
            proyeccionPresupuesto.totalProyectadoFinMes.toDouble() / proyeccionPresupuesto.totalPresupuesto
        } else {
            null
        }
}

private val comparadorAlertas: Comparator<AlertaFinanciera> =
    compareBy<AlertaFinanciera> { if (it.severidad == SeveridadAlerta.CRITICA) 0 else 1 }
        .thenByDescending { it.montoImpacto }
        .thenBy { it.tipo.ordinal }
        .thenBy { it.titulo }
        .thenBy { it.categoriaId.orEmpty() }

/**
 * Combina análisis ya calculados de tendencias mensuales, ritmo de presupuesto y movimientos
 * recurrentes en un [ResumenEjecutivo] de salud financiera del hogar.
 *
 * El mes de referencia es [proyeccionPresupuesto.mes]. Si [tendencias] no incluye ese mes,
 * se utiliza una tendencia mensual vacía (ingresos y gastos en 0) para ese mes.
 */
fun construirResumenEjecutivo(
    tendencias: AnalisisTendencias,
    proyeccionPresupuesto: ResumenProyeccionPresupuesto,
    recurrentes: ResumenRecurrentes,
    tasaAhorroObjetivo: Double = TASA_AHORRO_OBJETIVO_DEFECTO,
    umbralCargaFijaMaxima: Double = UMBRAL_CARGA_FIJA_DEFECTO,
): ResumenEjecutivo {
    require(tasaAhorroObjetivo in 0.0..100.0) { "tasaAhorroObjetivo debe estar entre 0.0 y 100.0" }
    require(umbralCargaFijaMaxima in 0.0..1.0) { "umbralCargaFijaMaxima debe estar entre 0.0 y 1.0" }

    val mes = proyeccionPresupuesto.mes
    val tendenciaMes = tendencias.meses.find { it.mes == mes } ?: TendenciaMensual(
        mes = mes,
        ingresos = 0L,
        gastos = 0L,
        topCategoriasGasto = emptyList(),
        deltaAnterior = null,
    )

    val ingresosMes = tendenciaMes.ingresos
    val gastosMes = tendenciaMes.gastos
    val balanceMes = ingresosMes - gastosMes
    val tasaAhorroMes = calcularTasaAhorro(ingresosMes, gastosMes)

    val gastoFijoComprometido = recurrentes.totalGastoMensualComprometido.coerceAtLeast(0L)
    val gastoFijo = minOf(gastosMes.coerceAtLeast(0L), gastoFijoComprometido)
    val gastoVariable = (gastosMes - gastoFijo).coerceAtLeast(0L)
    val pendienteFijo = (gastoFijoComprometido - gastoFijo).coerceAtLeast(0L)

    val desglose = DesgloseFijoVariable(
        gastoTotal = gastosMes,
        gastoFijoComprometido = gastoFijoComprometido,
        gastoFijo = gastoFijo,
        gastoVariable = gastoVariable,
        pendienteFijoEstimado = pendienteFijo,
        fraccionFijo = if (gastosMes > 0L) gastoFijo.toDouble() / gastosMes else 0.0,
        fraccionVariable = if (gastosMes > 0L) gastoVariable.toDouble() / gastosMes else 0.0,
        ratioFijoVariable = if (gastoVariable > 0L) gastoFijo.toDouble() / gastoVariable else null,
        cargaFijaSobreIngreso = if (ingresosMes > 0L) gastoFijoComprometido.toDouble() / ingresosMes else null,
    )

    val flujoLibreDiscrecional = ingresosMes - gastoFijoComprometido
    val flujoLibreDespuesDeCompromisos = ingresosMes - (gastoFijoComprometido + gastoVariable)

    val alertas = generarAlertas(
        ingresosMes = ingresosMes,
        gastosMes = gastosMes,
        balanceMes = balanceMes,
        tasaAhorroMes = tasaAhorroMes,
        tasaAhorroObjetivo = tasaAhorroObjetivo,
        umbralCargaFijaMaxima = umbralCargaFijaMaxima,
        desglose = desglose,
        flujoLibreDiscrecional = flujoLibreDiscrecional,
        proyeccionPresupuesto = proyeccionPresupuesto,
    )

    val nivelSalud = when {
        alertas.any { it.severidad == SeveridadAlerta.CRITICA } -> NivelSaludFinanciera.CRITICO
        alertas.any { it.severidad == SeveridadAlerta.ADVERTENCIA } -> NivelSaludFinanciera.ATENCION
        else -> NivelSaludFinanciera.SALUDABLE
    }

    return ResumenEjecutivo(
        mes = mes,
        ingresosMes = ingresosMes,
        gastosMes = gastosMes,
        tasaAhorroObjetivo = tasaAhorroObjetivo,
        umbralCargaFijaMaxima = umbralCargaFijaMaxima,
        desgloseGasto = desglose,
        flujoLibreDiscrecional = flujoLibreDiscrecional,
        flujoLibreDespuesDeCompromisos = flujoLibreDespuesDeCompromisos,
        ingresoRecurrenteEstimado = recurrentes.totalIngresoMensualEstimado,
        balanceMensualRecurrente = recurrentes.balanceMensualRecurrente,
        tendenciaMes = tendenciaMes,
        tendencias = tendencias,
        proyeccionPresupuesto = proyeccionPresupuesto,
        recurrentes = recurrentes,
        alertas = alertas,
        nivelSalud = nivelSalud,
    )
}

/**
 * Calcula un [ResumenEjecutivo] completo para [mes] a partir de los datos base del hogar,
 * aislando la detección de recurrentes a movimientos hasta [mes] (inclusive) para mantener
 * una instantánea determinista y sin fuga de datos futuros.
 */
fun calcularResumenEjecutivo(
    movimientos: List<Movimiento>,
    categorias: List<Categoria>,
    presupuestosPorMes: Map<YearMonth, Map<String, Long>>,
    mes: YearMonth,
    hoy: LocalDate = LocalDate.now(),
    cantidadMesesTendencia: Int = 6,
    topNCategorias: Int = 5,
    toleranciaMontoRecurrentes: Double = 0.10,
    minimoOcurrenciasRecurrentes: Int = 2,
    tasaAhorroObjetivo: Double = TASA_AHORRO_OBJETIVO_DEFECTO,
    umbralCargaFijaMaxima: Double = UMBRAL_CARGA_FIJA_DEFECTO,
): ResumenEjecutivo {
    val movimientosHastaMes = movimientos.filter { YearMonth.from(it.fecha) <= mes }

    val tendencias = analizarTendenciasMensuales(
        movimientos = movimientosHastaMes,
        categorias = categorias,
        hasta = mes,
        cantidadMeses = cantidadMesesTendencia,
        topN = topNCategorias,
    )
    val proyeccion = proyectarPresupuesto(
        movimientos = movimientosHastaMes,
        categorias = categorias,
        porMes = presupuestosPorMes,
        mes = mes,
        hoy = hoy,
    )
    val recurrentes = detectarRecurrentes(
        movimientos = movimientosHastaMes,
        categorias = categorias,
        toleranciaMonto = toleranciaMontoRecurrentes,
        minimoOcurrencias = minimoOcurrenciasRecurrentes,
    )

    return construirResumenEjecutivo(
        tendencias = tendencias,
        proyeccionPresupuesto = proyeccion,
        recurrentes = recurrentes,
        tasaAhorroObjetivo = tasaAhorroObjetivo,
        umbralCargaFijaMaxima = umbralCargaFijaMaxima,
    )
}

private fun generarAlertas(
    ingresosMes: Long,
    gastosMes: Long,
    balanceMes: Long,
    tasaAhorroMes: Double?,
    tasaAhorroObjetivo: Double,
    umbralCargaFijaMaxima: Double,
    desglose: DesgloseFijoVariable,
    flujoLibreDiscrecional: Long,
    proyeccionPresupuesto: ResumenProyeccionPresupuesto,
): List<AlertaFinanciera> {
    val alertas = mutableListOf<AlertaFinanciera>()

    if (gastosMes > ingresosMes) {
        val deficit = gastosMes - ingresosMes
        alertas.add(
            AlertaFinanciera(
                tipo = TipoAlertaFinanciera.DEFICIT_MENSUAL,
                severidad = SeveridadAlerta.CRITICA,
                titulo = "Déficit mensual",
                detalle = "Los gastos superan a los ingresos en ${formatoClp(deficit)}.",
                montoImpacto = deficit,
            ),
        )
    }

    for (cat in proyeccionPresupuesto.categorias) {
        when (cat.estado) {
            EstadoRitmo.EXCEDIDO -> {
                val exceso = (cat.gastado - cat.presupuesto).coerceAtLeast(0L)
                alertas.add(
                    AlertaFinanciera(
                        tipo = TipoAlertaFinanciera.PRESUPUESTO_EXCEDIDO,
                        severidad = SeveridadAlerta.CRITICA,
                        titulo = "${cat.categoria.nombre} excedió su presupuesto",
                        detalle = "Gastado ${formatoClp(cat.gastado)} de ${formatoClp(cat.presupuesto)} (${formatoClp(exceso)} sobre el tope).",
                        categoriaId = cat.categoria.id,
                        montoImpacto = exceso,
                    ),
                )
            }
            EstadoRitmo.ATENCION -> {
                val excesoProyectado = (cat.proyectadoFinMes - cat.presupuesto).coerceAtLeast(0L)
                alertas.add(
                    AlertaFinanciera(
                        tipo = TipoAlertaFinanciera.RITMO_PRESUPUESTO_EXCEDIDO,
                        severidad = SeveridadAlerta.ADVERTENCIA,
                        titulo = "${cat.categoria.nombre} va sobre ritmo",
                        detalle = "Al ritmo actual proyecta cerrar en ${formatoClp(cat.proyectadoFinMes)} frente a ${formatoClp(cat.presupuesto)}.",
                        categoriaId = cat.categoria.id,
                        montoImpacto = excesoProyectado,
                    ),
                )
            }
            EstadoRitmo.OK -> Unit
        }
    }

    if (ingresosMes > 0L && flujoLibreDiscrecional < 0L) {
        val brecha = -flujoLibreDiscrecional
        alertas.add(
            AlertaFinanciera(
                tipo = TipoAlertaFinanciera.SIN_FLUJO_DISCRECIONAL,
                severidad = SeveridadAlerta.CRITICA,
                titulo = "Compromisos fijos superan el ingreso",
                detalle = "Los gastos recurrentes (${formatoClp(desglose.gastoFijoComprometido)}) exceden el ingreso del mes en ${formatoClp(brecha)}.",
                montoImpacto = brecha,
            ),
        )
    } else if (
        desglose.cargaFijaSobreIngreso != null &&
        desglose.cargaFijaSobreIngreso > umbralCargaFijaMaxima + EPSILON_UMBRAL
    ) {
        val topeRecomendado = (ingresosMes * umbralCargaFijaMaxima).roundToLong()
        val excesoFijo = (desglose.gastoFijoComprometido - topeRecomendado).coerceAtLeast(0L)
        val pctActual = (desglose.cargaFijaSobreIngreso * 100.0).roundToInt()
        val pctMax = (umbralCargaFijaMaxima * 100.0).roundToInt()
        alertas.add(
            AlertaFinanciera(
                tipo = TipoAlertaFinanciera.COMPROMISOS_ALTOS,
                severidad = SeveridadAlerta.ADVERTENCIA,
                titulo = "Carga fija elevada",
                detalle = "Los gastos recurrentes comprometen $pctActual% del ingreso (umbral $pctMax%).",
                montoImpacto = excesoFijo,
            ),
        )
    }

    if (
        tasaAhorroMes != null &&
        tasaAhorroMes >= 0.0 &&
        tasaAhorroMes < tasaAhorroObjetivo - EPSILON_UMBRAL
    ) {
        val ahorroObjetivo = (ingresosMes * (tasaAhorroObjetivo / 100.0)).roundToLong()
        val brechaAhorro = (ahorroObjetivo - balanceMes).coerceAtLeast(0L)
        val pctAhorro = tasaAhorroMes.roundToInt()
        val pctMeta = tasaAhorroObjetivo.roundToInt()
        alertas.add(
            AlertaFinanciera(
                tipo = TipoAlertaFinanciera.TASA_AHORRO_BAJA,
                severidad = SeveridadAlerta.ADVERTENCIA,
                titulo = "Tasa de ahorro bajo la meta",
                detalle = "Ahorro actual de $pctAhorro% frente a una meta de $pctMeta% (faltan ${formatoClp(brechaAhorro)}).",
                montoImpacto = brechaAhorro,
            ),
        )
    }

    return alertas.sortedWith(comparadorAlertas)
}
