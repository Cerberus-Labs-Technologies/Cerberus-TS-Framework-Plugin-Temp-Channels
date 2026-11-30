package labs.cerberus.plugins.temp

import labs.cerberus.ts.event.EventBus
import labs.cerberus.ts.query.*
import labs.cerberus.ts.teamspeak.TeamSpeakServer
import kotlin.test.*

class QueryHomeTest {
    private class Connection : QueryConnection {
        override var supportsNotifications=true
        override var isOpen=true
        var location=7;var home=7;var failReturn=false;var failCreate=false
        val moves=mutableListOf<Pair<Int,Int>>()
        override fun execute(command: QueryCommand): QueryResponse {
            val rows=when(command.name) {
                "version" -> listOf(mapOf("version" to "6.0"))
                "whoami" -> listOf(mapOf("client_id" to "99","client_channel_id" to "$location","virtualserver_id" to "1"))
                "channellist" -> { assertEquals(setOf("flags"),command.options);listOf(mapOf("cid" to "$home","channel_flag_default" to "1")) }
                "channelcreate" -> { location=10;check(!failCreate) { "Create failed" };listOf(mapOf("cid" to "10")) }
                "clientmove" -> {
                    check(!failReturn) { "Move denied" };val id=command.parameters.getValue("clid").toInt();val target=command.parameters.getValue("cid").toInt()
                    moves+=id to target;location=target;emptyList()
                }
                else -> emptyList()
            }
            return QueryResponse(rows,QueryError(0,"ok"))
        }
        override fun onNotification(listener: (QueryNotification)->Unit)=AutoCloseable {}
        override fun onDisconnect(listener: (Throwable?)->Unit)=AutoCloseable {}
        override fun close(){isOpen=false}
    }
    private fun fixture(action:(Connection,QueryHome,TeamSpeakServer)->Unit) {
        val c=Connection()
        TeamSpeakServer(ConnectionConfig(password="test"),EventBus()) { c }.use { server -> server.connect();action(c,QueryHome(server),server) }
    }
    @Test fun `creation auto-join is undone and the created ID remains available`()=fixture { c,home,server ->
        val id=home.after { server.execute(command("channelcreate","channel_name" to "Room")).single().getValue("cid") }
        assertEquals("10",id);assertEquals(7,c.location);assertEquals(listOf(99 to 7),c.moves)
    }
    @Test fun `changed defaults and external moves use fresh default flags without moving other clients`()=fixture { c,home,_ ->
        home.restore();assertTrue(c.moves.isEmpty())
        c.location=10;c.home=42;home.restore();assertEquals(listOf(99 to 42),c.moves)
    }
    @Test fun `failed creation still restores and failed restoration never masks a successful create`()=fixture { c,home,server ->
        c.failCreate=true
        assertFailsWith<IllegalStateException> { home.after { server.execute(command("channelcreate","channel_name" to "Room")) } }
        assertEquals(7,c.location)
        c.failCreate=false;c.failReturn=true
        val id=home.after { server.execute(command("channelcreate","channel_name" to "Room")).single().getValue("cid") }
        assertEquals("10",id);assertNotNull(home.error)
        assertFailsWith<IllegalStateException> { home.restore() }
        c.failReturn=false;home.restore();assertNull(home.error);assertEquals(7,c.location)
    }
    @Test fun `HTTP Query has no persistent client and needs no parking commands`()=fixture { c,home,_ ->
        c.supportsNotifications=false;c.location=10;home.restore();assertEquals(10,c.location);assertTrue(c.moves.isEmpty())
    }
}
