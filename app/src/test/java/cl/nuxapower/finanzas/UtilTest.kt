package cl.nuxapower.finanzas

import cl.nuxapower.finanzas.util.aFechaUtc
import cl.nuxapower.finanzas.util.aMillisUtc
import cl.nuxapower.finanzas.util.capitalizar
import cl.nuxapower.finanzas.util.formatoDia
import cl.nuxapower.finanzas.util.formatoDiaCorto
import cl.nuxapower.finanzas.util.formatoMes
import cl.nuxapower.finanzas.util.generarCodigoInvitacion
import cl.nuxapower.finanzas.util.normalizarCodigo
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UtilTest {

    @Test fun generarCodigoInvitacionRespetaAlfabetoYLongitud() {
        val prohibidos = setOf('0', 'O', '1', 'I', 'L')
        val permitido = "ABCDEFGHJKMNPQRSTUVWXYZ23456789".toSet()
        repeat(100) {
            val codigo = generarCodigoInvitacion()
            assertEquals(6, codigo.length)
            assertTrue("Código inválido: $codigo", codigo.all { it in permitido })
            assertFalse("Código con carácter ambiguo: $codigo", codigo.any { it in prohibidos })
        }
    }

    @Test fun normalizarCodigoFiltraYRecorta() {
        assertEquals("", normalizarCodigo("  ---  "))
        assertEquals("A1B2", normalizarCodigo("a1-b2"))
        assertEquals("ABCDEF", normalizarCodigo("ab cd ef gh"))
    }

    @Test fun formatoDiaHoyAyerYFecha() {
        val hoy = LocalDate.of(2026, 10, 15)
        assertEquals("Hoy", formatoDia(hoy, hoy))
        assertEquals("Ayer", formatoDia(hoy.minusDays(1), hoy))
        assertEquals("Hoy", formatoDiaCorto(hoy, hoy))
        assertEquals("Ayer", formatoDiaCorto(hoy.minusDays(1), hoy))

        val anterior = formatoDia(LocalDate.of(2026, 10, 4), hoy)
        assertTrue(anterior.first().isUpperCase())
        assertTrue("Esperaba día 4 en '$anterior'", anterior.contains("4"))

        val corto = formatoDiaCorto(LocalDate.of(2026, 10, 4), hoy)
        assertTrue("Esperaba día 4 en '$corto'", corto.contains("4"))
    }

    @Test fun formatoMesYCapitalizar() {
        assertEquals("Hola", "hola".capitalizar())
        assertEquals("", "".capitalizar())
        val mes = formatoMes(YearMonth.of(2026, 10))
        assertTrue(mes.first().isUpperCase())
        assertTrue("Esperaba año 2026 en '$mes'", mes.contains("2026"))
    }

    @Test fun fechaMillisUtcIdaYVuelta() {
        val fecha = LocalDate.of(2026, 10, 15)
        assertEquals(fecha, fecha.aMillisUtc().aFechaUtc())
        assertEquals(0L, LocalDate.of(1970, 1, 1).aMillisUtc())
    }
}
