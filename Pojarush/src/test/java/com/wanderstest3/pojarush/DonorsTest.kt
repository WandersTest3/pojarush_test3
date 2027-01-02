package com.wanderstest3.pojarush

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DonorsTest {
    @Test
    fun launcherIdHashMatchesTheBackend() {
        val hash = "9748598e17461cb4e11f1950571d0406214b97dfcd05461da1eb069a1566f664"
        assertEquals(hash, LauncherId.hash("PJ-7K3M-QX2D-9WFT-A1B2"))
        assertEquals(hash, LauncherId.hash("pj 7k3m qx2d 9wft a1b2"))
        assertEquals("PJ1K0M", LauncherId.normalize("pj-lk-om"))
    }

    @Test
    fun donorsParseWithTheirMonth() {
        val text = """
            {"donors": [
              {"id": "russoviller-20261214", "grant": "", "name": "RussoViller", "message": "Nascido para governar os 7 mares",
               "amountUsd": 11.78, "amount": "R$ 1.067,67", "skin": "skins/russoviller-20261214.png", "slim": false,
               "start": "2026-12-14T07:28:16Z", "end": "2027-01-14T07:28:16Z"},
              {"id": "bad", "name": "X", "message": "y", "skin": "../evil.png", "start": "2026-12-14T07:28:16Z", "end": "2027-01-14T07:28:16Z"}
            ]}
        """.trimIndent()
        val donors = Donors.parse(text)
        assertEquals(1, donors.size)
        val d = donors.single()
        assertEquals("RussoViller", d.name)
        assertEquals("Nascido para governar os 7 mares", d.message)
        assertEquals(11.78, d.amountUsd, 0.0001)
        assertEquals(1067.67, d.amountBrl, 0.0001)
        assertFalse(d.slim)
        assertEquals(1797233296000L, d.start)
        assertEquals(1799911696000L, d.end)
        assertEquals(31, d.daysLeft(d.start))
        assertEquals(1, d.daysLeft(d.end - 1000))
        assertEquals(0, d.daysLeft(d.end))
        assertTrue(Donors.parse("not json").isEmpty())
    }

    @Test
    fun grantsKnowWhenTheyAreClaimed() {
        val grants = Donors.parseGrants(
            """{"grants": [{"id": "g-1", "hash": "ABC", "amountUsd": 4.35, "claimed": null},
                           {"id": "g-2", "hash": "abc", "amountUsd": 2, "claimed": "2026-12-14T07:26:45Z"}]}"""
        )
        assertEquals(listOf("g-1", "g-2"), grants.map { it.id })
        assertEquals("abc", grants[0].hash)
        assertFalse(grants[0].claimed)
        assertTrue(grants[1].claimed)
    }
}
