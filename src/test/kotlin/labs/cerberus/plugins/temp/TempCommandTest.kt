package labs.cerberus.plugins.temp

import labs.cerberus.ts.command.Command
import labs.cerberus.ts.command.CommandSender
import kotlin.test.*

class TempCommandTest {
    private class Sender(var allowed: Boolean=false) : CommandSender {
        override val name="CONSOLE";val messages=mutableListOf<String>()
        override fun hasPermission(permission: String)=allowed
        override fun sendMessage(message: String) { messages+=message }
    }
    private val gateway=object : TempGateway {
        override val connected=true
        override fun snapshot()=TempSnapshot("server",emptyList(),emptyList())
        override fun ensureLauncher(settings: TempSettings,snapshot: TempSnapshot)=2
        override fun create(settings: TempSettings,record: ManagedChannel,name: String)=error("Unexpected")
        override fun move(client: TempClient,target: Int)=error("Unexpected")
        override fun grantOwner(client: TempClient,target: Int,group: Int)=error("Unexpected")
        override fun inspect(id: Int): TempChannel?=null
        override fun deleteEmpty(record: ManagedChannel)=error("Unexpected")
        override fun edit(record: ManagedChannel,properties: Map<String,String>)=error("Unexpected")
    }
    private val store=object : ChannelStore {
        override fun load()=emptyList<ManagedChannel>()
        override fun save(channels: List<ManagedChannel>) {}
    }
    private val command=Command("temp","","",emptyList(),null)
    @Test fun `info works but reload requires admin and personal edits require a client`() {
        val sender=Sender();var reloads=0;val executor=TempCommand(TempManager(gateway,store,TempSettings())) { reloads++ }
        assertTrue(executor.onCommand(sender,command,"temp",emptyArray()));assertContains(sender.messages.last(),"Temp Channels: aktiv")
        executor.onCommand(sender,command,"temp",arrayOf("reload"));assertEquals(0,reloads);assertContains(sender.messages.last(),"Berechtigung")
        sender.allowed=true;executor.onCommand(sender,command,"temp",arrayOf("reload"));assertEquals(1,reloads)
        executor.onCommand(sender,command,"temp",arrayOf("name","Room"));assertContains(sender.messages.last(),"TeamSpeak-Client")
    }
    @Test fun `unknown subcommands and invalid argument counts delegate usage without actions`() {
        val sender=Sender();val executor=TempCommand(TempManager(gateway,store,TempSettings())) { error("Unexpected") }
        for(args in listOf(arrayOf("unknown"),arrayOf("name"),arrayOf("limit"),arrayOf("limit","2","3"),arrayOf("reload","extra"))) {
            assertFalse(executor.onCommand(sender,command,"tempchannel",args))
        }
        assertTrue(sender.messages.isEmpty())
    }
}
