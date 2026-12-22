// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Tucunar SpA

package cl.nuxapower.finanzas

import cl.nuxapower.finanzas.data.model.Categoria
import cl.nuxapower.finanzas.data.model.Movimiento
import cl.nuxapower.finanzas.data.model.Tipo
import cl.nuxapower.finanzas.domain.AnalisisTendencias
import cl.nuxapower.finanzas.domain.EstadoRitmo
import cl.nuxapower.finanzas.domain.NivelSaludFinanciera
import cl.nuxapower.finanzas.domain.ResumenProyeccionPresupuesto
import cl.nuxapower.finanzas.domain.ResumenRecurrentes
import cl.nuxapower.finanzas.domain.SeveridadAlerta
import cl.nuxapower.finanzas.domain.TipoAlertaFinanciera
import cl.nuxapower.finanzas.domain.analizarTendenciasMensuales
import cl.nuxapower.finanzas.domain.calcularResumenEjecutivo
import cl.nuxapower.finanzas.domain.construirResumenEjecutivo
import cl.nuxapower.finanzas.domain.detectarRecurrentes
import cl.nuxapower.finanzas.domain.proyectarPresupuesto
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ResumenEjecutivoTest {

    private val cats = listOf(
        Categoria("arriendo", "Arriendo", "🏠", 0xFF111111, Tipo.GASTO),
        Categoria("luz", "Luz", "💡", 0xFF222222, Tipo.GASTO),
        Categoria("super", "Supermercado", "🛒", 0xFF333333, Tipo.GASTO),
        Categoria("ocio", "Ocio", "🎉", 0xFF444444, Tipo.GASTO),
        Categoria("sueldo", "Sueldo", "💼", 0xFF555555, Tipo.INGRESO),
    )

    private fun mov(id: String, tipo: Tipo, monto: Long, cat: String, fecha: String) =
        Movimiento(id, tipo, monto, cat, "a", LocalDate.parse(fecha), "", "a")

    @Test fun hogarVacioRetornaSaludableSinAlertas() {
        val mes = YearMonth.of(2026, 3)
        val r = calcularResumenEjecutivo(
            movimientos = emptyList(),
            categorias = cats,
            presupuestosPorMes = emptyMap(),
            mes = mes,
            hoy = LocalDate.of(2026, 3, 15),
        )

        assertEquals(mes, r.mes)
        assertEquals(0L, r.ingresosMes)
        assertEquals(0L, r.gastosMes)
        assertEquals(0L, r.balanceMes)
        assertNull(r.tasaAhorroMes)
        assertNull(r.desvioTasaAhorroPuntos)
        assertNull(r.tasaAhorroPeriodo)
        assertNull(r.ratioPresupuestoUsado)
        assertNull(r.ratioPresupuestoProyectado)

        assertEquals(0L, r.desgloseGasto.gastoTotal)
        assertEquals(0L, r.desgloseGasto.gastoFijoComprometido)
        assertEquals(0L, r.desgloseGasto.gastoFijo)
        assertEquals(0L, r.desgloseGasto.gastoVariable)
        assertEquals(0L, r.desgloseGasto.pendienteFijoEstimado)
        assertEquals(0.0, r.desgloseGasto.fraccionFijo, 1e-9)
        assertEquals(0.0, r.desgloseGasto.fraccionVariable, 1e-9)
        assertNull(r.desgloseGasto.ratioFijoVariable)
        assertNull(r.desgloseGasto.cargaFijaSobreIngreso)

        assertEquals(0L, r.flujoLibreDiscrecional)
        assertEquals(0L, r.flujoLibreDespuesDeCompromisos)
        assertEquals(0L, r.ingresoRecurrenteEstimado)
        assertEquals(0L, r.balanceMensualRecurrente)
        assertFalse(r.tieneAlertas)
        assertTrue(r.alertas.isEmpty())
        assertEquals(NivelSaludFinanciera.SALUDABLE, r.nivelSalud)
    }

    @Test fun hogarSaludableCombinaTendenciasPresupuestoYRecurrentes() {
        val movs = listOf(
            // Enero
            mov("i1", Tipo.INGRESO, 2_000_000, "sueldo", "2026-01-01"),
            mov("a1", Tipo.GASTO, 500_000, "arriendo", "2026-01-05"),
            mov("l1", Tipo.GASTO, 40_000, "luz", "2026-01-12"),
            mov("s1", Tipo.GASTO, 180_000, "super", "2026-01-18"),
            // Febrero
            mov("i2", Tipo.INGRESO, 2_000_000, "sueldo", "2026-02-01"),
            mov("a2", Tipo.GASTO, 500_000, "arriendo", "2026-02-05"),
            mov("l2", Tipo.GASTO, 40_000, "luz", "2026-02-12"),
            mov("s2", Tipo.GASTO, 380_000, "super", "2026-02-20"),
            // Marzo (mes cerrado para evaluación)
            mov("i3", Tipo.INGRESO, 2_000_000, "sueldo", "2026-03-01"),
            mov("a3", Tipo.GASTO, 500_000, "arriendo", "2026-03-05"),
            mov("l3", Tipo.GASTO, 40_000, "luz", "2026-03-12"),
            mov("s3", Tipo.GASTO, 260_000, "super", "2026-03-15"),
            mov("o3", Tipo.GASTO, 100_000, "ocio", "2026-03-22"),
        )
        val presupuestos = mapOf(
            YearMonth.of(2026, 3) to mapOf("super" to 350_000L, "ocio" to 150_000L),
        )

        val r = calcularResumenEjecutivo(
            movimientos = movs,
            categorias = cats,
            presupuestosPorMes = presupuestos,
            mes = YearMonth.of(2026, 3),
            hoy = LocalDate.of(2026, 4, 2),
            cantidadMesesTendencia = 3,
        )

        assertEquals(2_000_000L, r.ingresosMes)
        assertEquals(900_000L, r.gastosMes)
        assertEquals(1_100_000L, r.balanceMes)
        assertEquals(55.0, r.tasaAhorroMes!!, 1e-9)
        assertEquals(35.0, r.desvioTasaAhorroPuntos!!, 1e-9)
        assertEquals(3, r.tendencias.meses.size)

        // Recurrentes: arriendo (500k) + luz (40k) = 540k
        assertEquals(540_000L, r.desgloseGasto.gastoFijoComprometido)
        assertEquals(540_000L, r.desgloseGasto.gastoFijo)
        assertEquals(360_000L, r.desgloseGasto.gastoVariable)
        assertEquals(0L, r.desgloseGasto.pendienteFijoEstimado)
        assertEquals(540_000.0 / 900_000.0, r.desgloseGasto.fraccionFijo, 1e-9)
        assertEquals(360_000.0 / 900_000.0, r.desgloseGasto.fraccionVariable, 1e-9)
        assertEquals(1.0, r.desgloseGasto.fraccionFijo + r.desgloseGasto.fraccionVariable, 1e-9)
        assertEquals(1.5, r.desgloseGasto.ratioFijoVariable!!, 1e-9)
        assertEquals(0.27, r.desgloseGasto.cargaFijaSobreIngreso!!, 1e-9)

        assertEquals(1_460_000L, r.flujoLibreDiscrecional)
        assertEquals(1_100_000L, r.flujoLibreDespuesDeCompromisos)
        assertEquals(2_000_000L, r.ingresoRecurrenteEstimado)
        assertEquals(1_460_000L, r.balanceMensualRecurrente)

        assertEquals(360_000.0 / 500_000.0, r.ratioPresupuestoUsado!!, 1e-9)
        assertEquals(360_000.0 / 500_000.0, r.ratioPresupuestoProyectado!!, 1e-9)

        assertTrue(r.alertas.isEmpty())
        assertEquals(NivelSaludFinanciera.SALUDABLE, r.nivelSalud)
    }

    @Test fun mesEnCursoReservaGastosFijosPendientesYAcotaGastoFijoAlReal() {
        val movs = listOf(
            // Historial recurrente: arriendo 500k
            mov("i1", Tipo.INGRESO, 1_500_000, "sueldo", "2026-01-01"),
            mov("a1", Tipo.GASTO, 500_000, "arriendo", "2026-01-05"),
            mov("i2", Tipo.INGRESO, 1_500_000, "sueldo", "2026-02-01"),
            mov("a2", Tipo.GASTO, 500_000, "arriendo", "2026-02-05"),
            // Marzo día 2: solo sueldo y 80k de super, arriendo aún no pagado
            mov("i3", Tipo.INGRESO, 1_500_000, "sueldo", "2026-03-01"),
            mov("s3", Tipo.GASTO, 80_000, "super", "2026-03-02"),
        )

        val r = calcularResumenEjecutivo(
            movimientos = movs,
            categorias = cats,
            presupuestosPorMes = emptyMap(),
            mes = YearMonth.of(2026, 3),
            hoy = LocalDate.of(2026, 3, 2),
        )

        assertEquals(500_000L, r.desgloseGasto.gastoFijoComprometido)
        assertEquals(80_000L, r.desgloseGasto.gastoFijo)
        assertEquals(0L, r.desgloseGasto.gastoVariable)
        assertEquals(420_000L, r.desgloseGasto.pendienteFijoEstimado)
        assertEquals(1.0, r.desgloseGasto.fraccionFijo, 1e-9)
        assertEquals(0.0, r.desgloseGasto.fraccionVariable, 1e-9)
        assertNull(r.desgloseGasto.ratioFijoVariable)
        assertEquals(1_000_000L, r.flujoLibreDiscrecional)
        assertEquals(1_000_000L, r.flujoLibreDespuesDeCompromisos)
    }

    @Test fun soloGastosVariablesRetornaRatioCero() {
        val movs = listOf(
            mov("i1", Tipo.INGRESO, 1_000_000, "sueldo", "2026-03-01"),
            mov("s1", Tipo.GASTO, 250_000, "super", "2026-03-10"),
        )

        val r = calcularResumenEjecutivo(
            movimientos = movs,
            categorias = cats,
            presupuestosPorMes = emptyMap(),
            mes = YearMonth.of(2026, 3),
            hoy = LocalDate.of(2026, 4, 1),
        )

        assertEquals(0L, r.desgloseGasto.gastoFijo)
        assertEquals(250_000L, r.desgloseGasto.gastoVariable)
        assertEquals(0.0, r.desgloseGasto.fraccionFijo, 1e-9)
        assertEquals(1.0, r.desgloseGasto.fraccionVariable, 1e-9)
        assertEquals(0.0, r.desgloseGasto.ratioFijoVariable!!, 1e-9)
        assertEquals(0.0, r.desgloseGasto.cargaFijaSobreIngreso!!, 1e-9)
        assertEquals(NivelSaludFinanciera.SALUDABLE, r.nivelSalud)
    }

    @Test fun generaAlertasDePresupuestoExcedidoYEnRitmoOrdenadasPorSeveridadEImpacto() {
        val movs = listOf(
            mov("i1", Tipo.INGRESO, 2_000_000, "sueldo", "2026-03-01"),
            // Supermercado: 220k de 200k => EXCEDIDO (+20k)
            mov("s1", Tipo.GASTO, 220_000, "super", "2026-03-10"),
            // Ocio: 60k al día 10 de 31 => proyecta ~186k frente a 100k => ATENCION (+86k)
            mov("o1", Tipo.GASTO, 60_000, "ocio", "2026-03-10"),
        )
        val presupuestos = mapOf(
            YearMonth.of(2026, 3) to mapOf("super" to 200_000L, "ocio" to 100_000L),
        )

        val r = calcularResumenEjecutivo(
            movimientos = movs,
            categorias = cats,
            presupuestosPorMes = presupuestos,
            mes = YearMonth.of(2026, 3),
            hoy = LocalDate.of(2026, 3, 10),
        )

        assertEquals(NivelSaludFinanciera.CRITICO, r.nivelSalud)
        assertEquals(2, r.alertas.size)
        assertEquals(1, r.alertasCriticas.size)
        assertEquals(1, r.alertasAdvertencia.size)

        // CRITICA primero aunque el impacto proyectado de ATENCION sea mayor
        val primera = r.alertas[0]
        assertEquals(TipoAlertaFinanciera.PRESUPUESTO_EXCEDIDO, primera.tipo)
        assertEquals(SeveridadAlerta.CRITICA, primera.severidad)
        assertEquals("super", primera.categoriaId)
        assertEquals(20_000L, primera.montoImpacto)

        val segunda = r.alertas[1]
        assertEquals(TipoAlertaFinanciera.RITMO_PRESUPUESTO_EXCEDIDO, segunda.tipo)
        assertEquals(SeveridadAlerta.ADVERTENCIA, segunda.severidad)
        assertEquals("ocio", segunda.categoriaId)
        assertTrue(segunda.montoImpacto > 80_000L)
        assertEquals(EstadoRitmo.ATENCION, r.proyeccionPresupuesto.categorias.first { it.categoria.id == "ocio" }.estado)
    }

    @Test fun soloAdvertenciasResultaEnNivelAtencion() {
        val movs = listOf(
            // Historial con arriendo fijo de 600k (60% de 1M > umbral 50%)
            mov("i1", Tipo.INGRESO, 1_000_000, "sueldo", "2026-01-01"),
            mov("a1", Tipo.GASTO, 600_000, "arriendo", "2026-01-05"),
            mov("i2", Tipo.INGRESO, 1_000_000, "sueldo", "2026-02-01"),
            mov("a2", Tipo.GASTO, 600_000, "arriendo", "2026-02-05"),
            // Marzo: gasto 850k sobre 1M -> tasa ahorro 15% (< 20%) y carga fija 60% (> 50%)
            mov("i3", Tipo.INGRESO, 1_000_000, "sueldo", "2026-03-01"),
            mov("a3", Tipo.GASTO, 600_000, "arriendo", "2026-03-05"),
            mov("s3", Tipo.GASTO, 250_000, "super", "2026-03-15"),
        )

        val r = calcularResumenEjecutivo(
            movimientos = movs,
            categorias = cats,
            presupuestosPorMes = emptyMap(),
            mes = YearMonth.of(2026, 3),
            hoy = LocalDate.of(2026, 4, 1),
        )

        assertEquals(NivelSaludFinanciera.ATENCION, r.nivelSalud)
        assertTrue(r.alertasCriticas.isEmpty())
        assertEquals(2, r.alertasAdvertencia.size)

        val alertaCarga = r.alertas.first { it.tipo == TipoAlertaFinanciera.COMPROMISOS_ALTOS }
        assertEquals(100_000L, alertaCarga.montoImpacto)

        val alertaAhorro = r.alertas.first { it.tipo == TipoAlertaFinanciera.TASA_AHORRO_BAJA }
        assertEquals(50_000L, alertaAhorro.montoImpacto)
        assertEquals(-5.0, r.desvioTasaAhorroPuntos!!, 1e-9)

        // Impacto 100k antes que 50k
        assertEquals(TipoAlertaFinanciera.COMPROMISOS_ALTOS, r.alertas[0].tipo)
        assertEquals(TipoAlertaFinanciera.TASA_AHORRO_BAJA, r.alertas[1].tipo)
    }

    @Test fun deficitMensualNoDuplicaAlertaDeAhorroBajo() {
        val movs = listOf(
            mov("i1", Tipo.INGRESO, 500_000, "sueldo", "2026-03-01"),
            mov("s1", Tipo.GASTO, 700_000, "super", "2026-03-10"),
        )

        val r = calcularResumenEjecutivo(
            movimientos = movs,
            categorias = cats,
            presupuestosPorMes = emptyMap(),
            mes = YearMonth.of(2026, 3),
            hoy = LocalDate.of(2026, 4, 1),
        )

        assertEquals(-200_000L, r.balanceMes)
        assertEquals(-40.0, r.tasaAhorroMes!!, 1e-9)
        assertEquals(NivelSaludFinanciera.CRITICO, r.nivelSalud)
        assertEquals(listOf(TipoAlertaFinanciera.DEFICIT_MENSUAL), r.alertas.map { it.tipo })
        assertEquals(200_000L, r.alertas.first().montoImpacto)
    }

    @Test fun compromisosMayoresAlIngresoGeneranCriticaYNoAdvertenciaDeCargaAlta() {
        val movs = listOf(
            mov("i1", Tipo.INGRESO, 1_000_000, "sueldo", "2026-01-01"),
            mov("a1", Tipo.GASTO, 700_000, "arriendo", "2026-01-05"),
            mov("i2", Tipo.INGRESO, 1_000_000, "sueldo", "2026-02-01"),
            mov("a2", Tipo.GASTO, 700_000, "arriendo", "2026-02-05"),
            // En marzo bajaron los ingresos a 600k, menor que el arriendo recurrente de 700k
            mov("i3", Tipo.INGRESO, 600_000, "sueldo", "2026-03-01"),
            mov("a3", Tipo.GASTO, 50_000, "super", "2026-03-02"),
        )

        val r = calcularResumenEjecutivo(
            movimientos = movs,
            categorias = cats,
            presupuestosPorMes = emptyMap(),
            mes = YearMonth.of(2026, 3),
            hoy = LocalDate.of(2026, 3, 2),
        )

        assertEquals(-100_000L, r.flujoLibreDiscrecional)
        assertEquals(700_000.0 / 600_000.0, r.desgloseGasto.cargaFijaSobreIngreso!!, 1e-9)
        assertEquals(NivelSaludFinanciera.CRITICO, r.nivelSalud)
        assertTrue(r.alertas.any { it.tipo == TipoAlertaFinanciera.SIN_FLUJO_DISCRECIONAL && it.montoImpacto == 100_000L })
        assertFalse(r.alertas.any { it.tipo == TipoAlertaFinanciera.COMPROMISOS_ALTOS })
    }

    @Test fun ceroIngresosConGastosGeneraDeficitSinDividirPorCero() {
        val movs = listOf(
            mov("s1", Tipo.GASTO, 120_000, "super", "2026-03-10"),
        )

        val r = calcularResumenEjecutivo(
            movimientos = movs,
            categorias = cats,
            presupuestosPorMes = emptyMap(),
            mes = YearMonth.of(2026, 3),
            hoy = LocalDate.of(2026, 4, 1),
        )

        assertNull(r.tasaAhorroMes)
        assertNull(r.desgloseGasto.cargaFijaSobreIngreso)
        assertEquals(NivelSaludFinanciera.CRITICO, r.nivelSalud)
        assertEquals(listOf(TipoAlertaFinanciera.DEFICIT_MENSUAL), r.alertas.map { it.tipo })
        assertEquals(120_000L, r.alertas.first().montoImpacto)
    }

    @Test fun respetaUmbralesExactosSinFalsosPositivos() {
        val movs = listOf(
            mov("i1", Tipo.INGRESO, 1_000_000, "sueldo", "2026-01-01"),
            mov("a1", Tipo.GASTO, 500_000, "arriendo", "2026-01-05"),
            mov("i2", Tipo.INGRESO, 1_000_000, "sueldo", "2026-02-01"),
            mov("a2", Tipo.GASTO, 500_000, "arriendo", "2026-02-05"),
            // Exactamente 50% carga fija (500k/1M) y exactamente 20% ahorro (200k/1M)
            mov("i3", Tipo.INGRESO, 1_000_000, "sueldo", "2026-03-01"),
            mov("a3", Tipo.GASTO, 500_000, "arriendo", "2026-03-05"),
            mov("s3", Tipo.GASTO, 300_000, "super", "2026-03-15"),
        )

        val r = calcularResumenEjecutivo(
            movimientos = movs,
            categorias = cats,
            presupuestosPorMes = emptyMap(),
            mes = YearMonth.of(2026, 3),
            hoy = LocalDate.of(2026, 4, 1),
            tasaAhorroObjetivo = 20.0,
            umbralCargaFijaMaxima = 0.50,
        )

        assertEquals(0.50, r.desgloseGasto.cargaFijaSobreIngreso!!, 1e-9)
        assertEquals(20.0, r.tasaAhorroMes!!, 1e-9)
        assertEquals(0.0, r.desvioTasaAhorroPuntos!!, 1e-9)
        assertTrue(r.alertas.isEmpty())
        assertEquals(NivelSaludFinanciera.SALUDABLE, r.nivelSalud)
    }

    @Test fun aislaDatosFuturosEnInstantaneaHistorica() {
        val movs = listOf(
            mov("i1", Tipo.INGRESO, 1_500_000, "sueldo", "2026-02-01"),
            mov("s1", Tipo.GASTO, 100_000, "super", "2026-02-10"),
            // En marzo y abril aparece un arriendo recurrente que NO debe filtrarse a febrero
            mov("a3", Tipo.GASTO, 600_000, "arriendo", "2026-03-05"),
            mov("a4", Tipo.GASTO, 600_000, "arriendo", "2026-04-05"),
        )

        val feb = calcularResumenEjecutivo(
            movimientos = movs,
            categorias = cats,
            presupuestosPorMes = emptyMap(),
            mes = YearMonth.of(2026, 2),
            hoy = LocalDate.of(2026, 4, 15),
        )

        assertEquals(0L, feb.desgloseGasto.gastoFijoComprometido)
        assertTrue(feb.recurrentes.gastos.isEmpty())
        assertEquals(100_000L, feb.desgloseGasto.gastoVariable)
    }

    @Test fun construirResumenEjecutivoManejaMesAusenteEnTendencias() {
        val tendencias = analizarTendenciasMensuales(
            movimientos = listOf(mov("i1", Tipo.INGRESO, 1_000_000, "sueldo", "2026-01-01")),
            categorias = cats,
            hasta = YearMonth.of(2026, 1),
            cantidadMeses = 1,
        )
        val proyeccion = proyectarPresupuesto(
            movimientos = emptyList(),
            categorias = cats,
            porMes = emptyMap(),
            mes = YearMonth.of(2026, 3),
            hoy = LocalDate.of(2026, 3, 15),
        )
        val recurrentes = detectarRecurrentes(emptyList(), cats)

        val r = construirResumenEjecutivo(tendencias, proyeccion, recurrentes)

        assertEquals(YearMonth.of(2026, 3), r.mes)
        assertEquals(0L, r.ingresosMes)
        assertEquals(0L, r.gastosMes)
        assertNull(r.tasaAhorroMes)
        assertEquals(NivelSaludFinanciera.SALUDABLE, r.nivelSalud)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rechazaTasaAhorroObjetivoFueraDeRango() {
        construirResumenEjecutivo(
            tendencias = AnalisisTendencias(emptyList(), emptyList(), 0L, 0L),
            proyeccionPresupuesto = ResumenProyeccionPresupuesto(
                mes = YearMonth.of(2026, 3),
                origen = null,
                diasTranscurridos = 15,
                diasRestantes = 16,
                diasDelMes = 31,
                categorias = emptyList(),
                totalPresupuesto = 0L,
                totalGastado = 0L,
                totalGastoDiarioPromedio = 0.0,
                totalProyectadoFinMes = 0L,
                totalPresupuestoDiarioRestante = 0.0,
                totalPresupuestoDiarioObjetivo = 0.0,
                totalGastoEsperadoHastaHoy = 0L,
                estadoGlobal = EstadoRitmo.OK,
            ),
            recurrentes = ResumenRecurrentes(emptyList(), emptyList(), 0L, 0L),
            tasaAhorroObjetivo = 105.0,
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rechazaUmbralCargaFijaFueraDeRango() {
        construirResumenEjecutivo(
            tendencias = AnalisisTendencias(emptyList(), emptyList(), 0L, 0L),
            proyeccionPresupuesto = ResumenProyeccionPresupuesto(
                mes = YearMonth.of(2026, 3),
                origen = null,
                diasTranscurridos = 15,
                diasRestantes = 16,
                diasDelMes = 31,
                categorias = emptyList(),
                totalPresupuesto = 0L,
                totalGastado = 0L,
                totalGastoDiarioPromedio = 0.0,
                totalProyectadoFinMes = 0L,
                totalPresupuestoDiarioRestante = 0.0,
                totalPresupuestoDiarioObjetivo = 0.0,
                totalGastoEsperadoHastaHoy = 0L,
                estadoGlobal = EstadoRitmo.OK,
            ),
            recurrentes = ResumenRecurrentes(emptyList(), emptyList(), 0L, 0L),
            umbralCargaFijaMaxima = -0.1,
        )
    }
}
