// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Tucunar SpA

package cl.nuxapower.finanzas

import cl.nuxapower.finanzas.domain.EstadoMetaAhorro
import cl.nuxapower.finanzas.domain.MetaAhorro
import cl.nuxapower.finanzas.domain.evaluarMetaAhorro
import cl.nuxapower.finanzas.domain.evaluarMetasAhorro
import java.time.Year
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MetaAhorroTest {

    private val mesBase = YearMonth.of(2026, 6)

    @Test fun metaCompletadaExactaYConAhorroCero() {
        val meta = MetaAhorro(
            id = "emergencia",
            nombre = "Fondo de emergencia",
            montoObjetivo = 1_000_000L,
            montoActual = 1_000_000L,
            mesObjetivo = YearMonth.of(2026, 5), // ya vencida, pero completada igual gana
        )

        val eval = evaluarMetaAhorro(meta, ahorroMensual = 0L, mesActual = mesBase)

        assertEquals(EstadoMetaAhorro.COMPLETADA, eval.estado)
        assertTrue(eval.estaCompletada)
        assertFalse(eval.estaSobreFinanciada)
        assertEquals(0L, eval.montoRestante)
        assertEquals(0L, eval.excedente)
        assertEquals(100.0, eval.progresoPorcentaje, 1e-9)
        assertEquals(100.0, eval.progresoAcotado, 1e-9)
        assertEquals(-1L, eval.mesesRestantes)
        assertTrue(eval.plazoVencido)
        assertEquals(0L, eval.ahorroMensualRequerido)
        assertEquals(0L, eval.mesesProyectados)
        assertEquals(mesBase, eval.mesEstimadoCumplimiento)
        assertEquals(0L, eval.brechaMensual)
    }

    @Test fun metaSobreFinanciadaExponeProgresoExplicitoYAcotado() {
        val meta = MetaAhorro(
            id = "vacaciones",
            nombre = "Vacaciones",
            montoObjetivo = 500_000L,
            montoActual = 625_000L,
            mesObjetivo = YearMonth.of(2026, 12),
        )

        val eval = evaluarMetaAhorro(meta, ahorroMensual = 50_000L, mesActual = mesBase)

        assertEquals(EstadoMetaAhorro.COMPLETADA, eval.estado)
        assertTrue(eval.estaCompletada)
        assertTrue(eval.estaSobreFinanciada)
        assertEquals(0L, eval.montoRestante)
        assertEquals(125_000L, eval.excedente)
        assertEquals(125.0, eval.progresoPorcentaje, 1e-9)
        assertEquals(100.0, eval.progresoAcotado, 1e-9)
        assertEquals(6L, eval.mesesRestantes)
        assertFalse(eval.plazoVencido)
        assertEquals(0L, eval.ahorroMensualRequerido)
        assertEquals(0L, eval.mesesProyectados)
        assertEquals(mesBase, eval.mesEstimadoCumplimiento)
        assertEquals(50_000L, eval.brechaMensual)
    }

    @Test fun metaEnCaminoExactoEnLimite() {
        val meta = MetaAhorro(
            id = "pie",
            nombre = "Pie depto",
            montoObjetivo = 1_000_000L,
            montoActual = 400_000L,
            mesObjetivo = YearMonth.of(2026, 9), // 3 meses restantes
        )

        val eval = evaluarMetaAhorro(meta, ahorroMensual = 200_000L, mesActual = mesBase)

        assertEquals(EstadoMetaAhorro.EN_CAMINO, eval.estado)
        assertFalse(eval.estaCompletada)
        assertEquals(600_000L, eval.montoRestante)
        assertEquals(0L, eval.excedente)
        assertEquals(40.0, eval.progresoPorcentaje, 1e-9)
        assertEquals(40.0, eval.progresoAcotado, 1e-9)
        assertEquals(3L, eval.mesesRestantes)
        assertFalse(eval.plazoVencido)
        assertEquals(200_000L, eval.ahorroMensualRequerido)
        assertEquals(3L, eval.mesesProyectados)
        assertEquals(YearMonth.of(2026, 9), eval.mesEstimadoCumplimiento)
        assertEquals(0L, eval.brechaMensual)
    }

    @Test fun metaAtrasadaRedondeaRequeridoYMesesProyectadosHaciaArriba() {
        val meta = MetaAhorro(
            id = "auto",
            nombre = "Auto",
            montoObjetivo = 1_000_000L,
            montoActual = 999_000L,
            mesObjetivo = YearMonth.of(2026, 9), // 3 meses, faltan 1_000 -> requiere 334/mes
        )

        val eval = evaluarMetaAhorro(meta, ahorroMensual = 333L, mesActual = mesBase)

        assertEquals(EstadoMetaAhorro.ATRASADA, eval.estado)
        assertEquals(1_000L, eval.montoRestante)
        assertEquals(334L, eval.ahorroMensualRequerido)
        assertEquals(4L, eval.mesesProyectados) // ceil(1000 / 333) = 4
        assertEquals(YearMonth.of(2026, 10), eval.mesEstimadoCumplimiento)
        assertEquals(-1L, eval.brechaMensual)
    }

    @Test fun metaVenceEnElMesActualConYAhorroInsuficiente() {
        val meta = MetaAhorro(
            id = "curso",
            nombre = "Curso",
            montoObjetivo = 200_000L,
            montoActual = 100_000L,
            mesObjetivo = mesBase,
        )

        val enCamino = evaluarMetaAhorro(meta, ahorroMensual = 100_000L, mesActual = mesBase)
        assertEquals(0L, enCamino.mesesRestantes)
        assertFalse(enCamino.plazoVencido)
        assertEquals(100_000L, enCamino.ahorroMensualRequerido)
        assertEquals(1L, enCamino.mesesProyectados)
        assertEquals(YearMonth.of(2026, 7), enCamino.mesEstimadoCumplimiento)
        assertEquals(0L, enCamino.brechaMensual)
        assertEquals(EstadoMetaAhorro.EN_CAMINO, enCamino.estado)

        val atrasada = evaluarMetaAhorro(meta, ahorroMensual = 99_999L, mesActual = mesBase)
        assertEquals(EstadoMetaAhorro.ATRASADA, atrasada.estado)
        assertEquals(-1L, atrasada.brechaMensual)
        assertEquals(2L, atrasada.mesesProyectados)
    }

    @Test fun metaConPlazoVencidoYConAhorroPositivoEsAtrasada() {
        val meta = MetaAhorro(
            id = "viaje",
            nombre = "Viaje sur",
            montoObjetivo = 400_000L,
            montoActual = 250_000L,
            mesObjetivo = YearMonth.of(2026, 4), // 2 meses vencida
        )

        val eval = evaluarMetaAhorro(meta, ahorroMensual = 300_000L, mesActual = mesBase)

        assertEquals(EstadoMetaAhorro.ATRASADA, eval.estado)
        assertEquals(-2L, eval.mesesRestantes)
        assertTrue(eval.plazoVencido)
        assertEquals(150_000L, eval.montoRestante)
        assertEquals(150_000L, eval.ahorroMensualRequerido)
        assertEquals(1L, eval.mesesProyectados)
        assertEquals(YearMonth.of(2026, 7), eval.mesEstimadoCumplimiento)
        assertEquals(150_000L, eval.brechaMensual)
    }

    @Test fun metaSinAhorroPorTasaCeroONegativa() {
        val meta = MetaAhorro(
            id = "pc",
            nombre = "Computador",
            montoObjetivo = 900_000L,
            montoActual = 300_000L,
            mesObjetivo = YearMonth.of(2026, 9),
        )

        val cero = evaluarMetaAhorro(meta, ahorroMensual = 0L, mesActual = mesBase)
        assertEquals(EstadoMetaAhorro.SIN_AHORRO, cero.estado)
        assertEquals(600_000L, cero.montoRestante)
        assertEquals(200_000L, cero.ahorroMensualRequerido)
        assertNull(cero.mesesProyectados)
        assertNull(cero.mesEstimadoCumplimiento)
        assertEquals(-200_000L, cero.brechaMensual)

        val negativo = evaluarMetaAhorro(meta, ahorroMensual = -150_000L, mesActual = mesBase)
        assertEquals(EstadoMetaAhorro.SIN_AHORRO, negativo.estado)
        assertNull(negativo.mesesProyectados)
        assertNull(negativo.mesEstimadoCumplimiento)
        assertEquals(-200_000L, negativo.brechaMensual)

        val vencidaSinAhorro = evaluarMetaAhorro(
            meta.copy(mesObjetivo = YearMonth.of(2026, 1)),
            ahorroMensual = 0L,
            mesActual = mesBase,
        )
        assertEquals(EstadoMetaAhorro.SIN_AHORRO, vencidaSinAhorro.estado)
        assertTrue(vencidaSinAhorro.plazoVencido)
    }

    @Test fun metaSinFechaLimiteEvaluaSegunAhorroMensual() {
        val meta = MetaAhorro(
            id = "libre",
            nombre = "Reserva libre",
            montoObjetivo = 1_000_000L,
            montoActual = 250_000L,
            mesObjetivo = null,
        )

        val conAhorro = evaluarMetaAhorro(meta, ahorroMensual = 200_000L, mesActual = mesBase)
        assertEquals(EstadoMetaAhorro.EN_CAMINO, conAhorro.estado)
        assertNull(conAhorro.mesesRestantes)
        assertFalse(conAhorro.plazoVencido)
        assertNull(conAhorro.ahorroMensualRequerido)
        assertNull(conAhorro.brechaMensual)
        assertEquals(4L, conAhorro.mesesProyectados) // ceil(750_000 / 200_000) = 4
        assertEquals(YearMonth.of(2026, 10), conAhorro.mesEstimadoCumplimiento)

        val sinAhorro = evaluarMetaAhorro(meta, ahorroMensual = 0L, mesActual = mesBase)
        assertEquals(EstadoMetaAhorro.SIN_AHORRO, sinAhorro.estado)
        assertNull(sinAhorro.mesesProyectados)
        assertNull(sinAhorro.mesEstimadoCumplimiento)
    }

    @Test fun manejaObjetivoCeroONegativoYMontoActualNegativoSinErrores() {
        val objetivoCero = MetaAhorro("z", "Cero", montoObjetivo = 0L, montoActual = 50_000L, mesObjetivo = YearMonth.of(2026, 8))
        val evalCero = evaluarMetaAhorro(objetivoCero, ahorroMensual = 10_000L, mesActual = mesBase)
        assertEquals(EstadoMetaAhorro.SIN_AHORRO, evalCero.estado)
        assertEquals(0L, evalCero.montoRestante)
        assertEquals(0L, evalCero.excedente)
        assertEquals(0.0, evalCero.progresoPorcentaje, 1e-9)
        assertEquals(0.0, evalCero.progresoAcotado, 1e-9)
        assertEquals(0L, evalCero.ahorroMensualRequerido)
        assertNull(evalCero.mesesProyectados)
        assertNull(evalCero.mesEstimadoCumplimiento)

        val objetivoNegativo = MetaAhorro("n", "Neg", montoObjetivo = -100_000L, montoActual = -50_000L, mesObjetivo = null)
        val evalNeg = evaluarMetaAhorro(objetivoNegativo, ahorroMensual = -5_000L, mesActual = mesBase)
        assertEquals(EstadoMetaAhorro.SIN_AHORRO, evalNeg.estado)
        assertEquals(0L, evalNeg.montoRestante)
        assertEquals(0.0, evalNeg.progresoPorcentaje, 1e-9)
        assertNull(evalNeg.ahorroMensualRequerido)
        assertNull(evalNeg.brechaMensual)

        val saldoNegativo = MetaAhorro("s", "Saldo neg", montoObjetivo = 100_000L, montoActual = -40_000L, mesObjetivo = YearMonth.of(2026, 8))
        val evalSaldo = evaluarMetaAhorro(saldoNegativo, ahorroMensual = 50_000L, mesActual = mesBase)
        assertEquals(EstadoMetaAhorro.EN_CAMINO, evalSaldo.estado)
        assertEquals(100_000L, evalSaldo.montoRestante)
        assertEquals(0.0, evalSaldo.progresoPorcentaje, 1e-9)
        assertEquals(50_000L, evalSaldo.ahorroMensualRequerido)
        assertEquals(2L, evalSaldo.mesesProyectados)
    }

    @Test fun operacionesSonSegurasAnteOverflowDeLongYFechaMaxima() {
        val casiLlena = MetaAhorro(
            id = "max1",
            nombre = "Casi máxima",
            montoObjetivo = Long.MAX_VALUE,
            montoActual = Long.MAX_VALUE - 1L,
            mesObjetivo = YearMonth.of(2026, 8),
        )
        val evalCasi = evaluarMetaAhorro(casiLlena, ahorroMensual = 1L, mesActual = mesBase)
        assertEquals(EstadoMetaAhorro.EN_CAMINO, evalCasi.estado)
        assertEquals(1L, evalCasi.montoRestante)
        assertTrue(evalCasi.progresoPorcentaje < 100.0)
        assertEquals(1L, evalCasi.ahorroMensualRequerido)
        assertEquals(1L, evalCasi.mesesProyectados)

        val extrema = MetaAhorro(
            id = "max2",
            nombre = "Extrema",
            montoObjetivo = Long.MAX_VALUE,
            montoActual = Long.MIN_VALUE,
            mesObjetivo = YearMonth.of(2026, 8), // 2 meses
        )
        val evalExtrema = evaluarMetaAhorro(extrema, ahorroMensual = 1L, mesActual = mesBase)
        assertEquals(EstadoMetaAhorro.ATRASADA, evalExtrema.estado)
        assertEquals(Long.MAX_VALUE, evalExtrema.montoRestante)
        assertEquals(4_611_686_018_427_387_904L, evalExtrema.ahorroMensualRequerido)
        assertEquals(Long.MAX_VALUE, evalExtrema.mesesProyectados)
        assertNull(evalExtrema.mesEstimadoCumplimiento)
        assertEquals(-4_611_686_018_427_387_903L, evalExtrema.brechaMensual)

        val sinOverflowFecha = evaluarMetaAhorro(
            extrema.copy(mesObjetivo = null),
            ahorroMensual = 1L,
            mesActual = YearMonth.of(Year.MAX_VALUE, 12),
        )
        assertNull(sinOverflowFecha.mesEstimadoCumplimiento)

        val conAhorroMin = evaluarMetaAhorro(extrema, ahorroMensual = Long.MIN_VALUE, mesActual = mesBase)
        assertEquals(EstadoMetaAhorro.SIN_AHORRO, conAhorroMin.estado)
        assertEquals(-4_611_686_018_427_387_904L, conAhorroMin.brechaMensual)

        val loteSaturado = evaluarMetasAhorro(
            metas = listOf(
                MetaAhorro("a", "A", montoObjetivo = Long.MAX_VALUE, montoActual = Long.MAX_VALUE),
                MetaAhorro("b", "B", montoObjetivo = Long.MAX_VALUE, montoActual = Long.MAX_VALUE),
            ),
            ahorroMensual = Long.MAX_VALUE,
            mesActual = mesBase,
        )
        assertEquals(Long.MAX_VALUE, loteSaturado.totalObjetivo)
        assertEquals(Long.MAX_VALUE, loteSaturado.totalAhorrado)
        assertEquals(0L, loteSaturado.totalRestante)
        assertEquals(100.0, loteSaturado.progresoGlobalPorcentaje, 1e-9)
    }

    @Test fun loteVacioRetornaResumenEnCero() {
        val resumen = evaluarMetasAhorro(emptyList(), ahorroMensual = -50_000L, mesActual = mesBase)

        assertTrue(resumen.estaVacio)
        assertEquals(0, resumen.totalMetas)
        assertEquals(mesBase, resumen.mesReferencia)
        assertEquals(0L, resumen.ahorroMensualEvaluado)
        assertEquals(0L, resumen.totalObjetivo)
        assertEquals(0L, resumen.totalAhorrado)
        assertEquals(0L, resumen.totalRestante)
        assertEquals(0.0, resumen.progresoGlobalPorcentaje, 1e-9)
        assertEquals(0.0, resumen.progresoGlobalAcotado, 1e-9)
        assertEquals(0, resumen.cantidadCompletadas)
        assertEquals(0, resumen.cantidadEnCamino)
        assertEquals(0, resumen.cantidadAtrasadas)
        assertEquals(0, resumen.cantidadSinAhorro)
    }

    @Test fun loteOrdenaPorUrgenciaFechaYRestanteYNoCompensaDeficitsConExcedentes() {
        val metas = listOf(
            MetaAhorro("comp", "Completada", 100_000L, 150_000L, YearMonth.of(2026, 7)),
            MetaAhorro("enc_sin_fecha", "Sin fecha", 300_000L, 100_000L, null),
            MetaAhorro("enc_tarde", "En camino tarde", 500_000L, 100_000L, YearMonth.of(2026, 12)),
            MetaAhorro("enc_pronto", "En camino pronto", 200_000L, 100_000L, YearMonth.of(2026, 8)),
            MetaAhorro("atr_tarde", "Atrasada tarde", 500_000L, 100_000L, YearMonth.of(2026, 9)),
            MetaAhorro("atr_pronto_menor", "Atrasada menor", 200_000L, 10_000L, YearMonth.of(2026, 5)),
            MetaAhorro("atr_pronto_mayor", "Atrasada mayor", 300_000L, 10_000L, YearMonth.of(2026, 5)),
            MetaAhorro("sin_obj", "Sin objetivo", 0L, 50_000L, YearMonth.of(2026, 4)),
        )

        val resumen = evaluarMetasAhorro(metas, ahorroMensual = 100_000L, mesActual = mesBase)
        val ordenEsperado = listOf(
            "atr_pronto_mayor", // ATRASADA, 2026-05, restante 290_000
            "atr_pronto_menor", // ATRASADA, 2026-05, restante 190_000
            "atr_tarde",        // ATRASADA, 2026-09, restante 400_000
            "sin_obj",          // SIN_AHORRO (objetivo <= 0)
            "enc_pronto",       // EN_CAMINO, 2026-08
            "enc_tarde",        // EN_CAMINO, 2026-12
            "enc_sin_fecha",    // EN_CAMINO, sin fecha
            "comp",             // COMPLETADA
        )

        assertEquals(ordenEsperado, resumen.evaluaciones.map { it.meta.id })
        assertEquals(8, resumen.totalMetas)
        assertEquals(1, resumen.cantidadCompletadas)
        assertEquals(3, resumen.cantidadEnCamino)
        assertEquals(3, resumen.cantidadAtrasadas)
        assertEquals(1, resumen.cantidadSinAhorro)

        // Excluye objetivo <= 0 de los totales monetarios
        assertEquals(2_100_000L, resumen.totalObjetivo)
        assertEquals(570_000L, resumen.totalAhorrado)
        // No resta el excedente de 50_000 de "comp" al faltante de las demás
        assertEquals(1_580_000L, resumen.totalRestante)
        assertEquals(570_000.0 * 100.0 / 2_100_000.0, resumen.progresoGlobalPorcentaje, 1e-9)
        assertEquals(resumen.progresoGlobalPorcentaje, resumen.progresoGlobalAcotado, 1e-9)
    }

    @Test fun ordenDelLoteEsDeterministaAntePermutaciones() {
        val m1 = MetaAhorro("a", "Alpha", 200_000L, 100_000L, YearMonth.of(2026, 7))
        val m2 = MetaAhorro("b", "Alpha", 200_000L, 100_000L, YearMonth.of(2026, 7))
        val m3 = MetaAhorro("c", "Beta", 200_000L, 100_000L, YearMonth.of(2026, 7))

        val r1 = evaluarMetasAhorro(listOf(m3, m2, m1), ahorroMensual = 100_000L, mesActual = mesBase)
        val r2 = evaluarMetasAhorro(listOf(m1, m3, m2), ahorroMensual = 100_000L, mesActual = mesBase)

        assertEquals(listOf("a", "b", "c"), r1.evaluaciones.map { it.meta.id })
        assertEquals(r1, r2)
    }
}
