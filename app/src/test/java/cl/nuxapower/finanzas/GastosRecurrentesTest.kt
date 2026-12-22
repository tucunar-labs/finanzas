// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Tucunar SpA

package cl.nuxapower.finanzas

import cl.nuxapower.finanzas.data.model.Categoria
import cl.nuxapower.finanzas.data.model.Movimiento
import cl.nuxapower.finanzas.data.model.Tipo
import cl.nuxapower.finanzas.domain.detectarRecurrentes
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GastosRecurrentesTest {

    private val cats = listOf(
        Categoria("arriendo", "Arriendo", "🏠", 0xFF111111, Tipo.GASTO),
        Categoria("streaming", "Streaming", "🎬", 0xFF222222, Tipo.GASTO),
        Categoria("luz", "Luz", "💡", 0xFF333333, Tipo.GASTO),
        Categoria("super", "Supermercado", "🛒", 0xFF444444, Tipo.GASTO),
        Categoria("ocio", "Ocio", "🎉", 0xFF555555, Tipo.GASTO, archivada = true),
        Categoria("sueldo", "Sueldo", "💼", 0xFF666666, Tipo.INGRESO),
        Categoria("freelance", "Freelance", "💻", 0xFF777777, Tipo.INGRESO),
    )

    private fun mov(id: String, tipo: Tipo, monto: Long, cat: String, fecha: String) =
        Movimiento(id, tipo, monto, cat, "a", LocalDate.parse(fecha), "", "a")

    @Test fun listaVaciaRetornaResumenVacio() {
        val r = detectarRecurrentes(emptyList(), cats)

        assertTrue(r.gastos.isEmpty())
        assertTrue(r.ingresos.isEmpty())
        assertTrue(r.todos.isEmpty())
        assertEquals(0L, r.totalGastoMensualComprometido)
        assertEquals(0L, r.totalIngresoMensualEstimado)
        assertEquals(0L, r.balanceMensualRecurrente)
        assertEquals(0L, r.gastoAnualComprometido)
        assertEquals(0L, r.ingresoAnualEstimado)
    }

    @Test fun detectaGastosEIngresosRecurrentesYCalculaTotales() {
        val movs = listOf(
            // Arriendo exacto 3 meses seguidos
            mov("a1", Tipo.GASTO, 450_000, "arriendo", "2026-01-05"),
            mov("a2", Tipo.GASTO, 450_000, "arriendo", "2026-02-05"),
            mov("a3", Tipo.GASTO, 450_000, "arriendo", "2026-03-05"),
            // Luz con pequeña variación dentro de tolerancia por defecto (10%): prom = 30.000
            mov("l1", Tipo.GASTO, 29_000, "luz", "2026-01-12"),
            mov("l2", Tipo.GASTO, 30_000, "luz", "2026-02-14"),
            mov("l3", Tipo.GASTO, 31_000, "luz", "2026-03-13"),
            // Gasto único en supermercado (no recurrente)
            mov("s1", Tipo.GASTO, 80_000, "super", "2026-02-18"),
            // Sueldo mensual recurrente
            mov("i1", Tipo.INGRESO, 1_500_000, "sueldo", "2026-01-01"),
            mov("i2", Tipo.INGRESO, 1_500_000, "sueldo", "2026-02-01"),
            mov("i3", Tipo.INGRESO, 1_500_000, "sueldo", "2026-03-01"),
            // Freelance puntual (no recurrente)
            mov("f1", Tipo.INGRESO, 300_000, "freelance", "2026-02-20"),
        )

        val r = detectarRecurrentes(movs, cats, toleranciaMonto = 0.10, minimoOcurrencias = 2)

        assertEquals(listOf("arriendo", "luz"), r.gastos.map { it.categoriaId })
        assertEquals(listOf("sueldo"), r.ingresos.map { it.categoriaId })
        assertEquals(listOf("sueldo", "arriendo", "luz"), r.todos.map { it.categoriaId })

        val arriendo = r.gastos[0]
        assertEquals(Tipo.GASTO, arriendo.tipo)
        assertEquals("Arriendo", arriendo.nombreCategoria)
        assertEquals("🏠", arriendo.iconoCategoria)
        assertEquals(0xFF111111, arriendo.colorCategoria)
        assertEquals(450_000L, arriendo.montoPromedio)
        assertEquals(450_000L, arriendo.montoMinimo)
        assertEquals(450_000L, arriendo.montoMaximo)
        assertEquals(5, arriendo.diaEstimado)
        assertEquals(3, arriendo.ocurrencias)
        assertTrue(arriendo.esConsecutivo)
        assertEquals(
            listOf(YearMonth.of(2026, 1), YearMonth.of(2026, 2), YearMonth.of(2026, 3)),
            arriendo.meses,
        )
        assertEquals(LocalDate.parse("2026-03-05"), arriendo.ultimaFecha)
        assertEquals(LocalDate.parse("2026-04-05"), arriendo.proximaFechaEstimada)
        assertEquals(listOf("a1", "a2", "a3"), arriendo.movimientos.map { it.id })

        val luz = r.gastos[1]
        assertEquals(30_000L, luz.montoPromedio)
        assertEquals(29_000L, luz.montoMinimo)
        assertEquals(31_000L, luz.montoMaximo)
        assertEquals(13, luz.diaEstimado)
        assertEquals(LocalDate.parse("2026-04-13"), luz.proximaFechaEstimada)

        assertEquals(480_000L, r.totalGastoMensualComprometido)
        assertEquals(1_500_000L, r.totalIngresoMensualEstimado)
        assertEquals(1_020_000L, r.balanceMensualRecurrente)
        assertEquals(5_760_000L, r.gastoAnualComprometido)
        assertEquals(18_000_000L, r.ingresoAnualEstimado)
    }

    @Test fun noConfundeVariasOcurrenciasEnElMismoMesConRecurrenciaMensual() {
        val movs = listOf(
            mov("1", Tipo.GASTO, 10_000, "super", "2026-01-03"),
            mov("2", Tipo.GASTO, 10_000, "super", "2026-01-12"),
            mov("3", Tipo.GASTO, 10_000, "super", "2026-01-25"),
        )

        val r = detectarRecurrentes(movs, cats, minimoOcurrencias = 2)
        assertTrue(r.gastos.isEmpty())
        assertEquals(0L, r.totalGastoMensualComprometido)
    }

    @Test fun separaSuscripcionesDistintasEIdenticasEnLaMismaCategoria() {
        val movs = listOf(
            // Netflix 10k
            mov("n1", Tipo.GASTO, 10_000, "streaming", "2026-01-05"),
            mov("n2", Tipo.GASTO, 10_000, "streaming", "2026-02-05"),
            mov("n3", Tipo.GASTO, 10_000, "streaming", "2026-03-05"),
            // Spotify 4.5k (misma categoría, monto distinto)
            mov("sp1", Tipo.GASTO, 4_500, "streaming", "2026-01-10"),
            mov("sp2", Tipo.GASTO, 4_500, "streaming", "2026-02-10"),
            mov("sp3", Tipo.GASTO, 4_500, "streaming", "2026-03-10"),
            // Dos suscripciones idénticas de 6.000 en días distintos del mes
            mov("d1a", Tipo.GASTO, 6_000, "streaming", "2026-01-02"),
            mov("d1b", Tipo.GASTO, 6_000, "streaming", "2026-01-20"),
            mov("d2a", Tipo.GASTO, 6_000, "streaming", "2026-02-02"),
            mov("d2b", Tipo.GASTO, 6_000, "streaming", "2026-02-20"),
            mov("d3a", Tipo.GASTO, 6_000, "streaming", "2026-03-02"),
            mov("d3b", Tipo.GASTO, 6_000, "streaming", "2026-03-20"),
        )

        val r = detectarRecurrentes(movs, cats, toleranciaMonto = 0.10, minimoOcurrencias = 3)

        assertEquals(4, r.gastos.size)
        assertEquals(listOf(10_000L, 6_000L, 6_000L, 4_500L), r.gastos.map { it.montoPromedio })
        assertEquals(listOf(5, 2, 20, 10), r.gastos.map { it.diaEstimado })
        assertEquals(26_500L, r.totalGastoMensualComprometido)
    }

    @Test fun respetaToleranciaMontoCeroYConfigurable() {
        val movs = listOf(
            mov("1", Tipo.GASTO, 100_000, "luz", "2026-01-10"),
            mov("2", Tipo.GASTO, 110_000, "luz", "2026-02-10"), // exactamente +10%
            mov("3", Tipo.GASTO, 111_000, "luz", "2026-03-10"), // +11% respecto a 100k, pero +5.7% respecto a 105k
        )

        // Tolerancia 0%: exige monto exacto -> ningún grupo alcanza 2 ocurrencias
        assertTrue(detectarRecurrentes(movs, cats, toleranciaMonto = 0.0, minimoOcurrencias = 2).gastos.isEmpty())

        // Tolerancia 5%: solo 110k y 111k son similares (111k vs 110k = +0.91%)
        val t5 = detectarRecurrentes(movs, cats, toleranciaMonto = 0.05, minimoOcurrencias = 2)
        assertEquals(1, t5.gastos.size)
        assertEquals(2, t5.gastos[0].ocurrencias)
        assertEquals(110_500L, t5.gastos[0].montoPromedio)
        assertEquals(listOf("2", "3"), t5.gastos[0].movimientos.map { it.id })

        // Tolerancia 10%: los 3 se agrupan en un solo patrón (100k -> 110k [10%], 111k vs 105k [5.7%])
        val t10 = detectarRecurrentes(movs, cats, toleranciaMonto = 0.10, minimoOcurrencias = 2)
        assertEquals(1, t10.gastos.size)
        assertEquals(3, t10.gastos[0].ocurrencias)
        assertEquals(107_000L, t10.gastos[0].montoPromedio)
        assertEquals(100_000L, t10.gastos[0].montoMinimo)
        assertEquals(111_000L, t10.gastos[0].montoMaximo)
    }

    @Test fun respetaMinimoOcurrencias() {
        val movs = listOf(
            mov("1", Tipo.GASTO, 20_000, "streaming", "2026-01-15"),
            mov("2", Tipo.GASTO, 20_000, "streaming", "2026-02-15"),
            mov("3", Tipo.GASTO, 45_000, "luz", "2026-01-10"),
            mov("4", Tipo.GASTO, 45_000, "luz", "2026-02-10"),
            mov("5", Tipo.GASTO, 45_000, "luz", "2026-03-10"),
        )

        val min2 = detectarRecurrentes(movs, cats, minimoOcurrencias = 2)
        assertEquals(listOf("luz", "streaming"), min2.gastos.map { it.categoriaId })
        assertEquals(65_000L, min2.totalGastoMensualComprometido)

        val min3 = detectarRecurrentes(movs, cats, minimoOcurrencias = 3)
        assertEquals(listOf("luz"), min3.gastos.map { it.categoriaId })
        assertEquals(45_000L, min3.totalGastoMensualComprometido)

        val min4 = detectarRecurrentes(movs, cats, minimoOcurrencias = 4)
        assertTrue(min4.gastos.isEmpty())
    }

    @Test fun detectaMesesNoConsecutivosYCruceDeAnio() {
        val movs = listOf(
            mov("1", Tipo.GASTO, 15_000, "streaming", "2025-11-28"),
            // Diciembre 2025 ausente
            mov("2", Tipo.GASTO, 15_000, "streaming", "2026-01-28"),
        )

        val r = detectarRecurrentes(movs, cats, minimoOcurrencias = 2)
        assertEquals(1, r.gastos.size)
        val patron = r.gastos.single()
        assertFalse(patron.esConsecutivo)
        assertEquals(listOf(YearMonth.of(2025, 11), YearMonth.of(2026, 1)), patron.meses)
        assertEquals(LocalDate.parse("2026-02-28"), patron.proximaFechaEstimada)
    }

    @Test fun ajustaProximaFechaParaFinDeMesEnFebreroNormalYBisiesto() {
        val movs2026 = listOf(
            mov("1", Tipo.GASTO, 100_000, "arriendo", "2025-12-31"),
            mov("2", Tipo.GASTO, 100_000, "arriendo", "2026-01-31"),
        )
        val r2026 = detectarRecurrentes(movs2026, cats)
        assertEquals(31, r2026.gastos.single().diaEstimado)
        assertEquals(LocalDate.parse("2026-02-28"), r2026.gastos.single().proximaFechaEstimada)

        val movs2024 = listOf(
            mov("1", Tipo.GASTO, 100_000, "arriendo", "2023-12-31"),
            mov("2", Tipo.GASTO, 100_000, "arriendo", "2024-01-31"),
        )
        val r2024 = detectarRecurrentes(movs2024, cats)
        assertEquals(LocalDate.parse("2024-02-29"), r2024.gastos.single().proximaFechaEstimada)
    }

    @Test fun soportaCategoriaArchivadaDesconocidaEIgnoraMontosNoPositivos() {
        val movs = listOf(
            // Archivada
            mov("o1", Tipo.GASTO, 12_000, "ocio", "2026-01-04"),
            mov("o2", Tipo.GASTO, 12_000, "ocio", "2026-02-04"),
            // Desconocida
            mov("d1", Tipo.GASTO, 8_000, "inexistente", "2026-01-06"),
            mov("d2", Tipo.GASTO, 8_000, "inexistente", "2026-02-06"),
            // Montos cero / negativos ignorados
            mov("z1", Tipo.GASTO, 0, "super", "2026-01-01"),
            mov("z2", Tipo.GASTO, 0, "super", "2026-02-01"),
            mov("n1", Tipo.GASTO, -5_000, "super", "2026-01-02"),
            mov("n2", Tipo.GASTO, -5_000, "super", "2026-02-02"),
        )

        val r = detectarRecurrentes(movs, cats)
        assertEquals(listOf("ocio", "inexistente"), r.gastos.map { it.categoriaId })
        assertEquals("Ocio", r.gastos[0].nombreCategoria)
        assertEquals("Sin categoría", r.gastos[1].nombreCategoria)
        assertEquals("❔", r.gastos[1].iconoCategoria)
        assertEquals(0xFF9E9E9E, r.gastos[1].colorCategoria)
        assertEquals(20_000L, r.totalGastoMensualComprometido)
    }

    @Test fun noMezclaGastoEIngresoConLaMismaCategoria() {
        val movs = listOf(
            mov("g1", Tipo.GASTO, 50_000, "compartida", "2026-01-10"),
            mov("i1", Tipo.INGRESO, 50_000, "compartida", "2026-02-10"),
        )

        val r = detectarRecurrentes(movs, cats)
        assertTrue(r.gastos.isEmpty())
        assertTrue(r.ingresos.isEmpty())
    }

    @Test fun compraExtraDelMismoMontoEnUnMesNoContaminaPatron() {
        val movs = listOf(
            mov("1", Tipo.GASTO, 10_000, "streaming", "2026-01-05"),
            mov("2", Tipo.GASTO, 10_000, "streaming", "2026-02-05"),
            mov("extra", Tipo.GASTO, 10_000, "streaming", "2026-02-22"),
            mov("3", Tipo.GASTO, 10_000, "streaming", "2026-03-05"),
        )

        val r = detectarRecurrentes(movs, cats, minimoOcurrencias = 2)
        assertEquals(1, r.gastos.size)
        val patron = r.gastos.single()
        assertEquals(3, patron.ocurrencias)
        assertEquals(listOf("1", "2", "3"), patron.movimientos.map { it.id })
        assertEquals(5, patron.diaEstimado)
        assertEquals(10_000L, r.totalGastoMensualComprometido)
    }

    @Test fun ordenDeterministicoIndependienteDelOrdenDeEntrada() {
        val movs = listOf(
            mov("b2", Tipo.GASTO, 25_000, "luz", "2026-02-10"),
            mov("a2", Tipo.GASTO, 25_000, "arriendo", "2026-02-05"),
            mov("b1", Tipo.GASTO, 25_000, "luz", "2026-01-10"),
            mov("a1", Tipo.GASTO, 25_000, "arriendo", "2026-01-05"),
        )

        val r = detectarRecurrentes(movs, cats)
        // Empate en monto (25k) y ocurrencias (2): Arriendo va antes que Luz alfabéticamente.
        assertEquals(listOf("arriendo", "luz"), r.gastos.map { it.categoriaId })
        assertEquals(listOf("a1", "a2"), r.gastos[0].movimientos.map { it.id })
        assertEquals(listOf("b1", "b2"), r.gastos[1].movimientos.map { it.id })
    }

    @Test(expected = IllegalArgumentException::class)
    fun rechazaToleranciaNegativa() {
        detectarRecurrentes(emptyList(), cats, toleranciaMonto = -0.01)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rechazaToleranciaMayorAUno() {
        detectarRecurrentes(emptyList(), cats, toleranciaMonto = 1.01)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rechazaToleranciaNaN() {
        detectarRecurrentes(emptyList(), cats, toleranciaMonto = Double.NaN)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rechazaMinimoOcurrenciasMenorADos() {
        detectarRecurrentes(emptyList(), cats, minimoOcurrencias = 1)
    }
}
