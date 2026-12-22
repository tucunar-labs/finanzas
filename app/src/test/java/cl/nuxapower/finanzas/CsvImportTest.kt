// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Tucunar SpA

package cl.nuxapower.finanzas

import cl.nuxapower.finanzas.data.model.Categoria
import cl.nuxapower.finanzas.data.model.Movimiento
import cl.nuxapower.finanzas.data.model.Persona
import cl.nuxapower.finanzas.data.model.Tipo
import cl.nuxapower.finanzas.domain.generarCsv
import cl.nuxapower.finanzas.domain.parsearCsvMovimientos
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CsvImportTest {

    private val cats = listOf(
        Categoria("super", "Supermercado", "🛒", 1, Tipo.GASTO),
        Categoria("ocio", "Ocio; \"Cine\"", "🎉", 2, Tipo.GASTO, archivada = true),
        Categoria("sueldo", "Sueldo", "💼", 3, Tipo.INGRESO),
    )

    private val pers = listOf(
        Persona("a", "Alonso", 1),
        Persona("c", "Cata; \"Casa\"", 2),
    )

    private fun mov(
        id: String,
        tipo: Tipo,
        monto: Long,
        cat: String,
        per: String,
        fecha: String,
        nota: String = "",
        creadoPor: String = per,
        creadoEn: Instant? = null,
    ) = Movimiento(id, tipo, monto, cat, per, LocalDate.parse(fecha), nota, creadoPor, creadoEn)

    @Test fun roundTripCompleto() {
        val originales = listOf(
            mov(
                id = "1",
                tipo = Tipo.INGRESO,
                monto = 1_250_000L,
                cat = "sueldo",
                per = "a",
                fecha = "2026-10-01",
                nota = "Café con ñ 🛒🎉",
                creadoPor = "a",
                creadoEn = Instant.parse("2026-10-01T10:00:00Z"),
            ),
            mov(
                id = "2",
                tipo = Tipo.GASTO,
                monto = 10_000L,
                cat = "ocio",
                per = "c",
                fecha = "2026-10-03",
                nota = "cine; \"pop\"",
                creadoPor = "c",
                creadoEn = Instant.parse("2026-10-03T12:00:00Z"),
            ),
            mov(
                id = "3",
                tipo = Tipo.GASTO,
                monto = 25_000L,
                cat = "super",
                per = "a",
                fecha = "2026-10-03",
                nota = "línea 1\r\nlínea 2\nlínea 3\rlínea 4",
                creadoPor = "a",
                creadoEn = Instant.parse("2026-10-03T13:00:00Z"),
            ),
            mov(
                id = "4",
                tipo = Tipo.GASTO,
                monto = 5_500L,
                cat = "inexistente",
                per = "inexistente",
                fecha = "2026-10-04",
                nota = " nota con espacios ",
                creadoPor = "",
            ),
            mov(
                id = "5",
                tipo = Tipo.GASTO,
                monto = 1_200L,
                cat = "super",
                per = "a",
                fecha = "2026-10-05",
                nota = "",
                creadoPor = "a",
            ),
        )

        val csv = generarCsv(originales, cats, pers)
        val res = parsearCsvMovimientos(csv)

        assertTrue(res.valido)
        assertTrue(res.errores.isEmpty())
        assertEquals(5, res.filas.size)

        val f0 = res.filas[0]
        assertEquals(2, f0.linea)
        assertEquals(LocalDate.of(2026, 10, 1), f0.fecha)
        assertEquals(Tipo.INGRESO, f0.tipo)
        assertEquals(1_250_000L, f0.monto)
        assertEquals("Sueldo", f0.categoria)
        assertEquals("Alonso", f0.persona)
        assertEquals("Café con ñ 🛒🎉", f0.nota)
        assertEquals("Alonso", f0.creadoPor)

        val f1 = res.filas[1]
        assertEquals(3, f1.linea)
        assertEquals(LocalDate.of(2026, 10, 3), f1.fecha)
        assertEquals(Tipo.GASTO, f1.tipo)
        assertEquals(10_000L, f1.monto)
        assertEquals("Ocio; \"Cine\"", f1.categoria)
        assertEquals("Cata; \"Casa\"", f1.persona)
        assertEquals("cine; \"pop\"", f1.nota)
        assertEquals("Cata; \"Casa\"", f1.creadoPor)

        val f2 = res.filas[2]
        assertEquals(4, f2.linea)
        assertEquals("línea 1\r\nlínea 2\nlínea 3\rlínea 4", f2.nota)

        // La nota de f2 contiene 3 saltos internos (\r\n, \n, \r), así que f3 parte en la línea 8.
        val f3 = res.filas[3]
        assertEquals(8, f3.linea)
        assertEquals("", f3.categoria)
        assertEquals("", f3.persona)
        assertEquals(" nota con espacios ", f3.nota)
        assertEquals("", f3.creadoPor)

        val f4 = res.filas[4]
        assertEquals(9, f4.linea)
        assertEquals("", f4.nota)
    }

    @Test fun roundTripSinBom() {
        val movs = listOf(mov("1", Tipo.GASTO, 30_000L, "super", "a", "2026-10-02", "pan"))
        val csvSinBom = generarCsv(movs, cats, pers).removePrefix("\uFEFF")

        val res = parsearCsvMovimientos(csvSinBom)

        assertTrue(res.valido)
        assertEquals(1, res.filas.size)
        assertEquals(30_000L, res.filas[0].monto)
        assertEquals("pan", res.filas[0].nota)
    }

    @Test fun soportaSaltosDeLineaUnix() {
        val csv = "fecha;tipo;monto;categoria;persona;nota;creado_por\n" +
            "2026-10-02;Gasto;15000;Supermercado;Alonso;fruta;Alonso\n" +
            "2026-10-03;Ingreso;50000;Sueldo;Alonso;;Alonso"

        val res = parsearCsvMovimientos(csv)

        assertTrue(res.valido)
        assertEquals(2, res.filas.size)
        assertEquals(2, res.filas[0].linea)
        assertEquals(3, res.filas[1].linea)
        assertEquals(Tipo.INGRESO, res.filas[1].tipo)
        assertEquals(50_000L, res.filas[1].monto)
    }

    @Test fun omiteLineasEnBlanco() {
        val csv = "\uFEFF\r\n" +
            "fecha;tipo;monto;categoria;persona;nota;creado_por\r\n" +
            "   \r\n" +
            "2026-10-02;Gasto;1500;Supermercado;Alonso;café;Alonso\r\n" +
            "\n" +
            "   \n"

        val res = parsearCsvMovimientos(csv)

        assertTrue(res.valido)
        assertEquals(1, res.filas.size)
        assertEquals(4, res.filas[0].linea)
    }

    @Test fun soloEncabezadoDevuelveListaVacia() {
        val resConBom = parsearCsvMovimientos("\uFEFFfecha;tipo;monto;categoria;persona;nota;creado_por\r\n")
        assertTrue(resConBom.valido)
        assertTrue(resConBom.filas.isEmpty())

        val resSinSalto = parsearCsvMovimientos("fecha;tipo;monto;categoria;persona;nota;creado_por")
        assertTrue(resSinSalto.valido)
        assertTrue(resSinSalto.filas.isEmpty())
    }

    @Test fun archivoVacioReportaError() {
        for (entrada in listOf("", "\uFEFF", "\uFEFF\r\n", "   \n\r\n")) {
            val res = parsearCsvMovimientos(entrada)
            assertFalse(res.valido)
            assertTrue(res.filas.isEmpty())
            assertEquals(1, res.errores.size)
            assertEquals(1, res.errores[0].linea)
        }
    }

    @Test fun encabezadoInvalidoReportaError() {
        val conComas = parsearCsvMovimientos("fecha,tipo,monto,categoria,persona,nota,creado_por\r\n")
        assertFalse(conComas.valido)
        assertEquals(1, conComas.errores.size)
        assertEquals(1, conComas.errores[0].linea)
        assertTrue(conComas.errores[0].mensaje.contains("','"))

        val faltanColumnas = parsearCsvMovimientos("fecha;tipo;monto\r\n2026-10-01;Gasto;1000\r\n")
        assertFalse(faltanColumnas.valido)
        assertTrue(faltanColumnas.filas.isEmpty())
        assertEquals(1, faltanColumnas.errores.size)

        val reordenado = parsearCsvMovimientos("tipo;fecha;monto;categoria;persona;nota;creado_por\r\n")
        assertFalse(reordenado.valido)
        assertEquals(1, reordenado.errores.size)

        val columnaExtra = parsearCsvMovimientos("fecha;tipo;monto;categoria;persona;nota;creado_por;extra\r\n")
        assertFalse(columnaExtra.valido)
        assertEquals(1, columnaExtra.errores.size)
    }

    @Test fun encabezadoYTipoAceptanMayusculasYEspacios() {
        val csv = " Fecha ; TIPO ; Monto ; Categoria ; Persona ; Nota ; Creado_Por \r\n" +
            " 2026-10-01 ; gasto ; 1000 ; Supermercado ; Alonso ; pan ; Alonso \r\n" +
            "2026-10-02; INGRESO ;2000;Sueldo;Alonso;;Alonso\r\n"

        val res = parsearCsvMovimientos(csv)

        assertTrue(res.valido)
        assertEquals(2, res.filas.size)
        assertEquals(Tipo.GASTO, res.filas[0].tipo)
        assertEquals(1_000L, res.filas[0].monto)
        assertEquals(Tipo.INGRESO, res.filas[1].tipo)
        assertEquals(2_000L, res.filas[1].monto)
    }

    @Test fun camposEntreComillasComplejos() {
        val csv = "fecha;tipo;monto;categoria;persona;nota;creado_por\r\n" +
            "2026-10-01;Gasto;100;\"Supermercado\";\"Alonso\";\"\"\"\";\"\"\r\n" +
            "2026-10-02;Gasto;200;Supermercado;Alonso;\";\";Alonso\r\n" +
            "2026-10-03;Gasto;300;Supermercado;Alonso;\"a; \"\"b\"\"\r\n\r\nc\";Alonso\r\n"

        val res = parsearCsvMovimientos(csv)

        assertTrue(res.valido)
        assertEquals(3, res.filas.size)
        assertEquals("\"", res.filas[0].nota)
        assertEquals("", res.filas[0].creadoPor)
        assertEquals(";", res.filas[1].nota)
        assertEquals("a; \"b\"\r\n\r\nc", res.filas[2].nota)
    }

    @Test fun lineaDeErrorExactaTrasCampoMultilinea() {
        val csv = "fecha;tipo;monto;categoria;persona;nota;creado_por\r\n" +
            "2026-10-01;Gasto;1000;Supermercado;Alonso;\"l1\r\n" +
            "l2\r\n" +
            "l3\";Alonso\r\n" +
            "fecha-mala;Gasto;500;Supermercado;Alonso;;Alonso\r\n"

        val res = parsearCsvMovimientos(csv)

        assertFalse(res.valido)
        assertEquals(1, res.filas.size)
        assertEquals(1, res.errores.size)
        assertEquals(5, res.errores[0].linea)
    }

    @Test fun erroresDeValidacionPorLineaYContinuaParseando() {
        val csv = "fecha;tipo;monto;categoria;persona;nota;creado_por\r\n" +
            "2026-10-01;Gasto;1000;Supermercado;Alonso;ok;Alonso\r\n" + // linea 2: valida
            "2026-10-02;Gasto;500\r\n" + // linea 3: columnas insuficientes
            "03-10-2026;Gasto;500;Supermercado;Alonso;;Alonso\r\n" + // linea 4: formato fecha
            "2026-02-30;Gasto;500;Supermercado;Alonso;;Alonso\r\n" + // linea 5: fecha inexistente
            "2026-10-03;Transferencia;500;Supermercado;Alonso;;Alonso\r\n" + // linea 6: tipo invalido
            "2026-10-03;Gasto;12.500;Supermercado;Alonso;;Alonso\r\n" + // linea 7: separador miles
            "2026-10-03;Gasto;0;Supermercado;Alonso;;Alonso\r\n" + // linea 8: monto cero
            "2026-10-03;Gasto;-100;Supermercado;Alonso;;Alonso\r\n" + // linea 9: monto negativo
            "2026-10-03;Gasto;+500;Supermercado;Alonso;;Alonso\r\n" + // linea 10: signo mas
            "2026-10-03;Gasto;99999999999999999999;Supermercado;Alonso;;Alonso\r\n" + // linea 11: overflow
            ";Otro;;Supermercado;Alonso;;Alonso\r\n" + // linea 12: 3 errores en la misma fila
            "2026-10-04;Ingreso;2500;Sueldo;Alonso;ok2;Alonso\r\n" // linea 13: valida

        val res = parsearCsvMovimientos(csv)

        assertFalse(res.valido)
        assertEquals(listOf(2, 13), res.filas.map { it.linea })
        assertEquals(
            listOf(3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 12, 12),
            res.errores.map { it.linea },
        )
    }

    @Test fun comillaSinCerrarReportaError() {
        val csv = "fecha;tipo;monto;categoria;persona;nota;creado_por\r\n" +
            "2026-10-01;Gasto;1000;Supermercado;Alonso;\"sin cerrar\r\n" +
            "segunda linea"

        val res = parsearCsvMovimientos(csv)

        assertFalse(res.valido)
        assertTrue(res.filas.isEmpty())
        assertEquals(1, res.errores.size)
        assertEquals(2, res.errores[0].linea)
        assertTrue(res.errores[0].mensaje.contains("Comilla sin cerrar"))
    }

    @Test fun comillasMalformadasReportanErrorYSiguen() {
        val csv = "fecha;tipo;monto;categoria;persona;nota;creado_por\r\n" +
            "2026-10-01;Gasto;1000;Supermercado;Alonso;\"abc\"def;Alonso\r\n" +
            "2026-10-02;Gasto;1000;Supermercado;Alonso;foo\"bar;Alonso\r\n" +
            "2026-10-03;Gasto;2000;Supermercado;Alonso;ok;Alonso\r\n"

        val res = parsearCsvMovimientos(csv)

        assertFalse(res.valido)
        assertEquals(listOf(4), res.filas.map { it.linea })
        assertEquals(listOf(2, 3), res.errores.map { it.linea })
    }

    @Test fun camposVaciosAlFinalSinSaltoDeLinea() {
        val csvSinComillas = "fecha;tipo;monto;categoria;persona;nota;creado_por\n" +
            "2026-10-01;Gasto;1000;Supermercado;Alonso;pan;"
        val res1 = parsearCsvMovimientos(csvSinComillas)
        assertTrue(res1.valido)
        assertEquals(1, res1.filas.size)
        assertEquals("", res1.filas[0].creadoPor)

        val csvConComillas = "fecha;tipo;monto;categoria;persona;nota;creado_por\n" +
            "2026-10-01;Gasto;1000;Supermercado;Alonso;\"pan\";"
        val res2 = parsearCsvMovimientos(csvConComillas)
        assertTrue(res2.valido)
        assertEquals(1, res2.filas.size)
        assertEquals("pan", res2.filas[0].nota)
        assertEquals("", res2.filas[0].creadoPor)
    }

    @Test fun encabezadoConComillaSinCerrarReportaError() {
        val res = parsearCsvMovimientos("\"fecha;tipo;monto")

        assertFalse(res.valido)
        assertTrue(res.filas.isEmpty())
        assertEquals(1, res.errores.size)
        assertEquals(1, res.errores[0].linea)
    }
}
