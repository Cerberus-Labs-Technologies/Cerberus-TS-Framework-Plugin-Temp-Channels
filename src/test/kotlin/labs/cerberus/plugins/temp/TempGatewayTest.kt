package labs.cerberus.plugins.temp

import labs.cerberus.ts.event.EventBus
import labs.cerberus.ts.query.*
import labs.cerberus.ts.teamspeak.TeamSpeakServer
import java.util.UUID
import kotlin.test.*

class TempGatewayTest {
    private val record=ManagedChannel("server",10,0,"uid","Name",UUID.randomUUID().toString(),1000)
    private class Connection : QueryConnection {
        override val supportsNotifications=false
        override var isOpen=true
        val commands=mutableListOf<QueryCommand>()
        var row=mapOf("pid" to "0","channel_name" to "Room","channel_flag_permanent" to "0","channel_flag_semi_permanent" to "0")
        var info=mapOf("cid" to "2","client_unique_identifier" to "uid","client_database_id" to "1","client_type" to "0")
        var channels=listOf(mapOf("cid" to "2","pid" to "0","channel_name" to "➕ Channel erstellen"))
        var error: QueryError?=null
        override fun execute(command: QueryCommand): QueryResponse {
            commands+=command
            val rows=when(command.name) {
                "version" -> listOf(mapOf("version" to "6.0"))
                "whoami" -> listOf(mapOf("client_id" to "99","virtualserver_id" to "1"))
                "serverinfo" -> listOf(mapOf("virtualserver_unique_identifier" to "server"))
                "channellist" -> channels
                "channelinfo" -> if(error!=null)throw QueryException(error!!) else listOf(row)
                "clientinfo" -> listOf(info)
                "clientlist" -> listOf(mapOf("clid" to "1","cid" to "2","client_unique_identifier" to "uid","client_database_id" to "1","client_nickname" to "Name","client_type" to "0","client_servergroups" to "8"))
                "channelcreate" -> listOf(mapOf("cid" to "10"))
                else -> emptyList()
            }
            return QueryResponse(rows,QueryError(0,"ok"))
        }
        override fun onNotification(listener: (QueryNotification)->Unit)=AutoCloseable {}
        override fun onDisconnect(listener: (Throwable?)->Unit)=AutoCloseable {}
        override fun close() { isOpen=false }
    }
    private fun fixture(action: (TeamSpeakTempGateway,Connection)->Unit) {
        val connection=Connection()
        TeamSpeakServer(ConnectionConfig(password="test"),EventBus()) { connection }.use { server -> server.connect();action(TeamSpeakTempGateway(server),connection) }
    }
    @Test fun `snapshot binds to server UID and launcher lookup never guesses duplicates`()=fixture { gateway,c ->
        val snapshot=gateway.snapshot();assertEquals("server",snapshot.server);assertEquals("uid",snapshot.clients.single().uid)
        assertEquals(setOf("uid","groups"),c.commands.first { it.name=="clientlist" }.options)
        assertEquals(2,gateway.ensureLauncher(TempSettings(),snapshot))
        assertFailsWith<IllegalStateException> { gateway.ensureLauncher(TempSettings(launcherId=42),snapshot) }
        assertFailsWith<IllegalStateException> { gateway.ensureLauncher(TempSettings(),snapshot.copy(channels=snapshot.channels+TempChannel(3,0,"➕ Channel erstellen"))) }
    }
    @Test fun `creation uses genuine temporary flags delay limit and ownership marker`()=fixture { gateway,c ->
        gateway.create(TempSettings(maxClients=5,deleteDelay=30),record,"Name")
        val params=c.commands.last().parameters
        assertEquals("0",params["channel_flag_permanent"]);assertEquals("0",params["channel_flag_semi_permanent"])
        assertEquals("30",params["channel_delete_delay"]);assertEquals("5",params["channel_maxclients"])
        assertContains(params.getValue("channel_description"),record.marker)
    }
    @Test fun `delete always uses force zero and validates marker type parent and child channels`()=fixture { gateway,c ->
        c.row=c.row+("channel_description" to record.marker)
        assertTrue(gateway.deleteEmpty(record));assertEquals("0",c.commands.last().parameters["force"])
        val baseline=c.commands.count { it.name=="channeldelete" }
        for(change in listOf("channel_description" to "unrelated","channel_flag_permanent" to "1","channel_flag_semi_permanent" to "1","pid" to "42")) {
            val original=c.row;c.row=c.row+change
            assertFailsWith<IllegalStateException> { gateway.deleteEmpty(record) };c.row=original
        }
        c.channels=c.channels+mapOf("cid" to "11","pid" to "10","channel_name" to "Child")
        assertFailsWith<IllegalStateException> { gateway.deleteEmpty(record) }
        assertEquals(baseline,c.commands.count { it.name=="channeldelete" })
    }
    @Test fun `missing channels are normal but permission errors are not treated as deleted`()=fixture { gateway,c ->
        c.error=QueryError(768,"invalid channelID");assertNull(gateway.inspect(10))
        c.error=QueryError(2568,"insufficient permission");assertFailsWith<QueryException> { gateway.inspect(10) }
    }
    @Test fun `fresh UID database identity and current channel are checked before a move`()=fixture { gateway,c ->
        val client=gateway.snapshot().clients.single();gateway.move(client,10)
        assertEquals("clientmove",c.commands.last().name)
        val baseline=c.commands.count { it.name=="clientmove" }
        for(change in listOf("client_unique_identifier" to "reused","cid" to "3","client_type" to "1","client_database_id" to "2")) {
            val old=c.info;c.info=c.info+change;assertFailsWith<IllegalStateException> { gateway.move(client,10) };c.info=old
        }
        assertEquals(baseline,c.commands.count { it.name=="clientmove" })
    }
    @Test fun `owner group targets the database identity and edits accept only bounded properties`()=fixture { gateway,c ->
        val client=gateway.snapshot().clients.single();c.info=c.info+("cid" to "10")
        gateway.grantOwner(client,10,5)
        assertEquals(mapOf("cgid" to "5","cid" to "10","cldbid" to "1"),c.commands.last().parameters)
        c.row=c.row+("channel_description" to record.marker)
        gateway.edit(record,mapOf("channel_name" to "New"));assertEquals("channeledit",c.commands.last().name)
        assertFailsWith<IllegalArgumentException> { gateway.edit(record,mapOf("channel_flag_permanent" to "1")) }
    }
    @Test fun `protected framework media clients cannot be moved`() {
        val c=Connection()
        TeamSpeakServer(ConnectionConfig(password="test"),EventBus()) { c }.use { server ->
            server.connect();val gateway=TeamSpeakTempGateway(server) { setOf(1) };val client=gateway.snapshot().clients.single()
            assertTrue(client.query);assertFailsWith<IllegalStateException> { gateway.move(client,10) }
        }
    }
}
