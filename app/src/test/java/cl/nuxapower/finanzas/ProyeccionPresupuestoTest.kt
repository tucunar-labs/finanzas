// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Tucunar SpA

package cl.nuxapower.finanzas

import cl.nuxapower.finanzas.data.model.Categoria
import cl.nuxapower.finanzas.data.model.Movimiento
import cl.nuxapower.finanzas.data.model.Tipo
import cl.nuxapower.finanzas.domain.EstadoRitmo
import cl.nuxapower.finanzas.domain.clasificarRitmo
import cl.nuxapower.finanzas.domain.proyectarPresupuesto
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProyeccionPresupuestoTest {
    private val sep = YearMonth.of(2026, 9)
    private val oct = YearMonth.of(2026, 10)
    private val nov = YearMonth.of(2026, 11)
    private val febBisiesto = YearMonth.of(2024, 2)
    private val febNormal = YearMonth.of(2026, 2)

    private val cats = listOf(
        Categoria("super", "Supermercado", "🛒", 0xFF111111, Tipo.GASTO, orden = 0),
        Categoria("ocio", "Ocio", "🎉", 0xFF222222, Tipo.GASTO, orden = 1),
        Categoria("transporte", "Transporte", "🚌", 0xFF333333, Tipo.GASTO, orden = 2),
        Categoria("sin_presup", "Otros", "📦", 0xFF444444, Tipo.GASTO, orden = 3),
        Categoria("viejo", "Viejo", "🗄️", 0xFF555555, Tipo.GASTO, archivada = true, orden = 4),
        Categoria("sueldo", "Sueldo", "💼", 0xFF666666, Tipo.INGRESO, orden = 5),
    )

    private fun gasto(id: String, cat: String, monto: Long, fecha: String) =
        Movimiento(id, Tipo.GASTO, monto, cat, "a", LocalDate.parse(fecha))

    private fun ingreso(id: String, monto: Long, fecha: String) =
        Movimiento(id, Tipo.INGRESO, monto, "sueldo", "a", LocalDate.parse(fecha))

    @Test fun clasificacionDeRitmo() {
        assertEquals(EstadoRitmo.OK, clasificarRitmo(gastado = 0, proyectadoFinMes = 0, presupuesto = 100_000))
        assertEquals(EstadoRitmo.OK, clasificarRitmo(gastado = 50_000, proyectadoFinMes = 100_000, presupuesto = 100_000))
        assertEquals(EstadoRitmo.OK, clasificarRitmo(gastado = 100_000, proyectadoFinMes = 100_000, presupuesto = 100_000))
        assertEquals(EstadoRitmo.ATENCION, clasificarRitmo(gastado = 60_000, proyectadoFinMes = 120_000, presupuesto = 100_000))
        assertEquals(EstadoRitmo.ATENCION, clasificarRitmo(gastado = 100_000, proyectadoFinMes = 200_000, presupuesto = 100_000))
        assertEquals(EstadoRitmo.EXCEDIDO, clasificarRitmo(gastado = 100_001, proyectadoFinMes = 100_001, presupuesto = 100_000))
        assertEquals(EstadoRitmo.EXCEDIDO, clasificarRitmo(gastado = 150_000, proyectadoFinMes = 300_000, presupuesto = 100_000))
        assertEquals(EstadoRitmo.OK, clasificarRitmo(gastado = 0, proyectadoFinMes = 0, presupuesto = 0))
    }

    @Test fun proyeccionMesEnCursoConTresEstados() {
        val movs = listOf(
            // super: en ritmo exacto (150k / 300k al día 15 de 30 -> proyecta 300k -> OK)
            gasto("s1", "super", 150_000, "2026-09-10"),
            // ocio: ritmo acelerado (60k / 100k al día 15 de 30 -> proyecta 120k -> ATENCION)
            gasto("o1", "ocio", 60_000, "2026-09-12"),
            // transporte: ya excedido (90k / 60k al día 15 de 30 -> EXCEDIDO)
            gasto("t1", "transporte", 90_000, "2026-09-05"),
            // categoría sin presupuesto: no debe incluirse
            gasto("x1", "sin_presup", 500_000, "2026-09-08"),
            // ingreso: debe ignorarse
            ingreso("i1", 1_000_000, "2026-09-01"),
            // gasto de otro mes: debe ignorarse
            gasto("s2", "super", 99_000, "2026-08-20"),
        )
        val porMes = mapOf(
            sep to mapOf(
                "super" to 300_000L,
                "ocio" to 100_000L,
                "transporte" to 60_000L,
            ),
        )

        val res = proyectarPresupuesto(movs, cats, porMes, sep, hoy = LocalDate.of(2026, 9, 15))

        assertEquals(sep, res.mes)
        assertEquals(sep, res.origen)
        assertEquals(15, res.diasTranscurridos)
        assertEquals(15, res.diasRestantes)
        assertEquals(30, res.diasDelMes)
        assertEquals(0.5, res.fraccionTiempo, 0.0001)
        assertEquals(listOf("super", "ocio", "transporte"), res.categorias.map { it.categoria.id })

        val superm = res.categorias[0]
        assertEquals(10_000.0, superm.gastoDiarioPromedio, 0.01)
        assertEquals(300_000L, superm.proyectadoFinMes)
        assertEquals(10_000.0, superm.presupuestoDiarioRestante, 0.01)
        assertEquals(10_000.0, superm.presupuestoDiarioObjetivo, 0.01)
        assertEquals(150_000L, superm.gastoEsperadoHastaHoy)
        assertEquals(0L, superm.diferenciaRitmo)
        assertEquals(0L, superm.desvioProyectado)
        assertEquals(150_000L, superm.restante)
        assertEquals(0.5, superm.fraccionGastada, 0.0001)
        assertEquals(1.0, superm.fraccionProyectada, 0.0001)
        assertEquals(EstadoRitmo.OK, superm.estado)

        val ocio = res.categorias[1]
        assertEquals(4_000.0, ocio.gastoDiarioPromedio, 0.01)
        assertEquals(120_000L, ocio.proyectadoFinMes)
        assertEquals(40_000.0 / 15.0, ocio.presupuestoDiarioRestante, 0.01)
        assertEquals(100_000.0 / 30.0, ocio.presupuestoDiarioObjetivo, 0.01)
        assertEquals(50_000L, ocio.gastoEsperadoHastaHoy)
        assertEquals(10_000L, ocio.diferenciaRitmo)
        assertEquals(20_000L, ocio.desvioProyectado)
        assertEquals(40_000L, ocio.restante)
        assertEquals(0.6, ocio.fraccionGastada, 0.0001)
        assertEquals(1.2, ocio.fraccionProyectada, 0.0001)
        assertEquals(EstadoRitmo.ATENCION, ocio.estado)

        val transporte = res.categorias[2]
        assertEquals(6_000.0, transporte.gastoDiarioPromedio, 0.01)
        assertEquals(180_000L, transporte.proyectadoFinMes)
        assertEquals(0.0, transporte.presupuestoDiarioRestante, 0.0001)
        assertEquals(2_000.0, transporte.presupuestoDiarioObjetivo, 0.01)
        assertEquals(30_000L, transporte.gastoEsperadoHastaHoy)
        assertEquals(60_000L, transporte.diferenciaRitmo)
        assertEquals(120_000L, transporte.desvioProyectado)
        assertEquals(-30_000L, transporte.restante)
        assertEquals(1.5, transporte.fraccionGastada, 0.0001)
        assertEquals(3.0, transporte.fraccionProyectada, 0.0001)
        assertEquals(EstadoRitmo.EXCEDIDO, transporte.estado)

        assertEquals(460_000L, res.totalPresupuesto)
        assertEquals(300_000L, res.totalGastado)
        assertEquals(160_000L, res.totalRestante)
        assertEquals(20_000.0, res.totalGastoDiarioPromedio, 0.01)
        assertEquals(600_000L, res.totalProyectadoFinMes)
        assertEquals(140_000L, res.totalDesvioProyectado)
        assertEquals(160_000.0 / 15.0, res.totalPresupuestoDiarioRestante, 0.01)
        assertEquals(460_000.0 / 30.0, res.totalPresupuestoDiarioObjetivo, 0.01)
        assertEquals(230_000L, res.totalGastoEsperadoHastaHoy)
        assertEquals(600_000.0 / 460_000.0, res.fraccionProyectadaGlobal, 0.0001)
        assertEquals(EstadoRitmo.ATENCION, res.estadoGlobal)
        assertEquals(1, res.cantidadOk)
        assertEquals(1, res.cantidadAtencion)
        assertEquals(1, res.cantidadExcedidas)
    }

    @Test fun heredaPresupuestoDeMesAnteriorYPreservaArchivadaConPresupuesto() {
        val porMes = mapOf(
            sep to mapOf("super" to 310_000L, "viejo" to 31_000L),
        )
        val movs = listOf(
            gasto("s1", "super", 10_000, "2026-10-01"),
        )
        val res = proyectarPresupuesto(movs, cats, porMes, oct, hoy = LocalDate.of(2026, 10, 1))

        assertEquals(sep, res.origen)
        assertEquals(1, res.diasTranscurridos)
        assertEquals(30, res.diasRestantes)
        assertEquals(31, res.diasDelMes)
        assertEquals(listOf("super", "viejo"), res.categorias.map { it.categoria.id })

        val superm = res.categorias[0]
        assertEquals(10_000.0, superm.gastoDiarioPromedio, 0.01)
        assertEquals(310_000L, superm.proyectadoFinMes)
        assertEquals(10_000.0, superm.presupuestoDiarioRestante, 0.01)
        assertEquals(EstadoRitmo.OK, superm.estado)

        val viejo = res.categorias[1]
        assertEquals(0.0, viejo.gastoDiarioPromedio, 0.01)
        assertEquals(0L, viejo.proyectadoFinMes)
        assertEquals(31_000.0 / 30.0, viejo.presupuestoDiarioRestante, 0.01)
        assertEquals(EstadoRitmo.OK, viejo.estado)
    }

    @Test fun mesPasadoUsaMesCompletoYSinPermitirGastoDiarioRestante() {
        val porMes = mapOf(
            sep to mapOf("super" to 300_000L, "ocio" to 50_000L),
        )
        val movs = listOf(
            gasto("s1", "super", 240_000, "2026-09-12"),
            gasto("o1", "ocio", 75_000, "2026-09-25"),
        )

        val res = proyectarPresupuesto(movs, cats, porMes, sep, hoy = LocalDate.of(2026, 10, 5))

        assertEquals(30, res.diasTranscurridos)
        assertEquals(0, res.diasRestantes)
        assertEquals(30, res.diasDelMes)
        assertEquals(1.0, res.fraccionTiempo, 0.0001)

        val superm = res.categorias[0]
        assertEquals(240_000L, superm.proyectadoFinMes)
        assertEquals(8_000.0, superm.gastoDiarioPromedio, 0.01)
        assertEquals(0.0, superm.presupuestoDiarioRestante, 0.0001)
        assertEquals(300_000L, superm.gastoEsperadoHastaHoy)
        assertEquals(-60_000L, superm.diferenciaRitmo)
        assertEquals(EstadoRitmo.OK, superm.estado)

        val ocio = res.categorias[1]
        assertEquals(75_000L, ocio.proyectadoFinMes)
        assertEquals(2_500.0, ocio.gastoDiarioPromedio, 0.01)
        assertEquals(0.0, ocio.presupuestoDiarioRestante, 0.0001)
        assertEquals(EstadoRitmo.EXCEDIDO, ocio.estado)

        assertEquals(315_000L, res.totalProyectadoFinMes)
        assertEquals(0.0, res.totalPresupuestoDiarioRestante, 0.0001)
        assertEquals(EstadoRitmo.OK, res.estadoGlobal)
    }

    @Test fun ultimoDiaDelMesCierraProyeccionSinDivisionPorCero() {
        val porMes = mapOf(oct to mapOf("super" to 310_000L))
        val movs = listOf(gasto("s1", "super", 310_000, "2026-10-31"))

        val res = proyectarPresupuesto(movs, cats, porMes, oct, hoy = LocalDate.of(2026, 10, 31))

        assertEquals(31, res.diasTranscurridos)
        assertEquals(0, res.diasRestantes)
        assertEquals(310_000L, res.categorias[0].proyectadoFinMes)
        assertEquals(10_000.0, res.categorias[0].gastoDiarioPromedio, 0.01)
        assertEquals(0.0, res.categorias[0].presupuestoDiarioRestante, 0.0001)
        assertEquals(EstadoRitmo.OK, res.categorias[0].estado)
    }

    @Test fun mesFuturoNoDividePorCeroYDistribuyePresupuestoEntreTodosLosDias() {
        val porMes = mapOf(nov to mapOf("super" to 300_000L))
        val res = proyectarPresupuesto(emptyList(), cats, porMes, nov, hoy = LocalDate.of(2026, 10, 15))

        assertEquals(0, res.diasTranscurridos)
        assertEquals(30, res.diasRestantes)
        assertEquals(30, res.diasDelMes)
        assertEquals(0.0, res.fraccionTiempo, 0.0001)

        val superm = res.categorias[0]
        assertEquals(0.0, superm.gastoDiarioPromedio, 0.0001)
        assertEquals(0L, superm.proyectadoFinMes)
        assertEquals(10_000.0, superm.presupuestoDiarioRestante, 0.01)
        assertEquals(0L, superm.gastoEsperadoHastaHoy)
        assertEquals(EstadoRitmo.OK, superm.estado)
        assertEquals(EstadoRitmo.OK, res.estadoGlobal)
    }

    @Test fun sinPresupuestoDefinidoRetornaResumenVacio() {
        val movs = listOf(gasto("s1", "super", 50_000, "2026-10-10"))
        val res = proyectarPresupuesto(movs, cats, emptyMap(), oct, hoy = LocalDate.of(2026, 10, 10))

        assertNull(res.origen)
        assertTrue(res.categorias.isEmpty())
        assertEquals(0L, res.totalPresupuesto)
        assertEquals(0L, res.totalGastado)
        assertEquals(0.0, res.totalGastoDiarioPromedio, 0.0001)
        assertEquals(0L, res.totalProyectadoFinMes)
        assertEquals(0.0, res.totalPresupuestoDiarioRestante, 0.0001)
        assertEquals(0.0, res.totalPresupuestoDiarioObjetivo, 0.0001)
        assertEquals(0L, res.totalGastoEsperadoHastaHoy)
        assertEquals(0.0, res.fraccionProyectadaGlobal, 0.0001)
        assertEquals(EstadoRitmo.OK, res.estadoGlobal)
        assertEquals(0, res.cantidadOk)
        assertEquals(0, res.cantidadAtencion)
        assertEquals(0, res.cantidadExcedidas)
    }

    @Test fun respetaFebreroBisiestoYNoBisiesto() {
        val movsBisiesto = listOf(gasto("b1", "super", 145_000, "2024-02-10"))
        val porMesBisiesto = mapOf(febBisiesto to mapOf("super" to 290_000L))
        val resBisiesto = proyectarPresupuesto(movsBisiesto, cats, porMesBisiesto, febBisiesto, hoy = LocalDate.of(2024, 2, 15))
        assertEquals(29, resBisiesto.diasDelMes)
        assertEquals(15, resBisiesto.diasTranscurridos)
        assertEquals(14, resBisiesto.diasRestantes)
        assertEquals(280_333L, resBisiesto.categorias[0].proyectadoFinMes)
        assertEquals(150_000L, resBisiesto.categorias[0].gastoEsperadoHastaHoy)
        assertEquals(10_000.0, resBisiesto.categorias[0].presupuestoDiarioObjetivo, 0.01)
        assertEquals(EstadoRitmo.OK, resBisiesto.categorias[0].estado)

        val movsNormal = listOf(gasto("n1", "super", 145_000, "2026-02-10"))
        val porMesNormal = mapOf(febNormal to mapOf("super" to 280_000L))
        val resNormal = proyectarPresupuesto(movsNormal, cats, porMesNormal, febNormal, hoy = LocalDate.of(2026, 2, 14))
        assertEquals(28, resNormal.diasDelMes)
        assertEquals(14, resNormal.diasTranscurridos)
        assertEquals(14, resNormal.diasRestantes)
        assertEquals(290_000L, resNormal.categorias[0].proyectadoFinMes)
        assertEquals(140_000L, resNormal.categorias[0].gastoEsperadoHastaHoy)
        assertEquals(10_000.0, resNormal.categorias[0].presupuestoDiarioObjetivo, 0.01)
        assertEquals(EstadoRitmo.ATENCION, resNormal.categorias[0].estado)
    }

    @Test fun presupuestoAgotadoAMitadDeMesYMesFuturoConGastoExcedido() {
        val porMesSep = mapOf(sep to mapOf("super" to 100_000L))
        val movsSep = listOf(gasto("s1", "super", 100_000, "2026-09-15"))
        val resSep = proyectarPresupuesto(movsSep, cats, porMesSep, sep, hoy = LocalDate.of(2026, 9, 15))
        val superSep = resSep.categorias[0]
        assertEquals(0L, superSep.restante)
        assertEquals(0.0, superSep.presupuestoDiarioRestante, 0.0001)
        assertEquals(200_000L, superSep.proyectadoFinMes)
        assertEquals(EstadoRitmo.ATENCION, superSep.estado)

        val porMesNov = mapOf(nov to mapOf("ocio" to 50_000L))
        val movsNov = listOf(gasto("n1", "ocio", 60_000, "2026-11-02"))
        val resNov = proyectarPresupuesto(movsNov, cats, porMesNov, nov, hoy = LocalDate.of(2026, 10, 15))
        val ocioNov = resNov.categorias[0]
        assertEquals(0, resNov.diasTranscurridos)
        assertEquals(60_000L, ocioNov.proyectadoFinMes)
        assertEquals(0.0, ocioNov.gastoDiarioPromedio, 0.0001)
        assertEquals(0.0, ocioNov.presupuestoDiarioRestante, 0.0001)
        assertEquals(EstadoRitmo.EXCEDIDO, ocioNov.estado)
        assertEquals(EstadoRitmo.EXCEDIDO, resNov.estadoGlobal)
    }
}
