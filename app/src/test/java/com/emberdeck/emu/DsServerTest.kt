package com.emberdeck.emu

import com.emberdeck.emu.model.DsServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DsServerTest {
    @Test
    fun readsAddresses() {
        for (server in DsServer.entries) assertEquals(server.dns, DsServer.address(server.dns))
        assertEquals("167.235.1.36", DsServer.address(" 167.235.001.036 "))
        for (wrong in listOf("", "1.2.3", "1.2.3.4.5", "1.2.3.256", "1.2.3.x", "0.0.0.0", "1..2.3", "-1.2.3.4", "wfc.example")) assertNull(wrong, DsServer.address(wrong))
    }

    @Test
    fun knowsItsServers() {
        assertEquals(DsServer.WIILINK, DsServer.of("5.161.56.11"))
        assertNull(DsServer.of("1.1.1.1"))
    }
}
