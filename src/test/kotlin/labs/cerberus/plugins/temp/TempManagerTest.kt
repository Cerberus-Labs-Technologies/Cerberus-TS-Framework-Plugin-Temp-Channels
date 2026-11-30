package labs.cerberus.plugins.temp

import java.time.*
import java.util.concurrent.*
import kotlin.test.*

class TempManagerTest {
    private class Time : Clock() {
        var time=1_000_000L
        override fun getZone(): ZoneId = ZoneId.of("UTC")
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = Instant.ofEpochMilli(time)
        override fun millis()=time
    }
    private class Store : ChannelStore {
        var records=emptyList<ManagedChannel>(); var fail=false
        override fun load()=records.toList()
        override fun save(channels: List<ManagedChannel>) { check(!fail) { "Disk full" }; records=channels.toList() }
    }
    private class Gateway : TempGateway {
        override var connected=true
        var server="server-one"
        val clients=mutableListOf<TempClient>()
        val channels=linkedMapOf(1 to TempChannel(1,0,"Lobby",permanent=true), 2 to TempChannel(2,0,"➕ Channel erstellen",permanent=true))
        var beforeSnapshot: (() -> Unit)?=null
        var nextId=10;var failCreate=false;var failMove=false;var failDelete=false;var failGrant=false;var scans=0
        val moves=mutableListOf<Pair<Int,Int>>();val deleted=mutableListOf<Int>();val edits=mutableListOf<Pair<Int,Map<String,String>>>()
        override fun snapshot(): TempSnapshot { beforeSnapshot?.invoke(); scans++; return TempSnapshot(server,clients.toList(),channels.values.toList()) }
        override fun ensureLauncher(settings: TempSettings,snapshot: TempSnapshot)=settings.launcherId.takeIf { it>0 } ?: 2
        override fun create(settings: TempSettings,record: ManagedChannel,name: String): Int {
            check(!failCreate) { "Create denied" };val id=nextId++;channels[id]=TempChannel(id,settings.parentId,name,record.marker);return id
        }
        override fun move(client: TempClient,target: Int) {
            check(!failMove) { "Move denied" };check(target in channels)
            val index=clients.indexOfFirst { it.id==client.id && it.uid==client.uid && it.channelId==client.channelId };check(index>=0)
            clients[index]=client.copy(channelId=target);moves+=client.id to target
        }
        override fun grantOwner(client: TempClient,target: Int,group: Int) { check(!failGrant) { "Group denied" } }
        override fun inspect(id: Int)=channels[id]
        override fun deleteEmpty(record: ManagedChannel): Boolean {
            check(!failDelete && clients.none { it.channelId==record.id }) { "Channel occupied" }
            check(channels[record.id]?.matches(record)==true)
            channels.remove(record.id);deleted+=record.id;return true
        }
        override fun edit(record: ManagedChannel,properties: Map<String,String>) {
            check(channels[record.id]?.matches(record)==true);edits+=record.id to properties
            properties["channel_name"]?.let { channels[record.id]=channels.getValue(record.id).copy(name=it) }
        }
    }
    private val time=Time();private val store=Store();private val gateway=Gateway()
    private val settings=TempSettings(deleteDelay=5,cooldown=5)
    private val manager=TempManager(gateway,store,settings,time)
    private fun client(id: Int=1)=TempClient(id,"uid-$id",id,2,"Name $id",false,setOf(8))
    private fun scan(seconds: Int=5) { time.time+=seconds*1000; manager.scan() }

    @Test fun `joining launcher creates a durably owned channel and moves the user`() {
        gateway.clients+=client();manager.scan()
        val record=store.records.single();assertEquals(10,record.id);assertEquals("uid-1",record.ownerUid)
        assertTrue(gateway.channels.getValue(10).matches(record));assertEquals(listOf(1 to 10),gateway.moves)
        assertEquals("Name 1s Channel",gateway.channels.getValue(10).name)
    }
    @Test fun `owner reentering launcher reuses room even when guests are present`() {
        gateway.clients+=client();manager.scan();gateway.clients+=client(2).copy(channelId=10)
        gateway.clients[0]=client();scan()
        assertEquals(1,store.records.size);assertEquals(listOf(1 to 10,1 to 10),gateway.moves)
    }
    @Test fun `two sessions with the same UID cannot create two rooms in one scan`() {
        gateway.clients+=listOf(client(),client(2).copy(uid="uid-1"));manager.scan()
        assertEquals(1,store.records.size);assertEquals(listOf(1 to 10),gateway.moves)
        scan();assertEquals(1,store.records.size);assertEquals(2 to 10,gateway.moves.last())
    }
    @Test fun `distinct owners get separate channels and name collisions get suffixes`() {
        gateway.clients+=listOf(client(),client(2).copy(nickname="Name 1"));manager.scan()
        assertEquals(2,store.records.size);assertEquals(setOf("Name 1s Channel","Name 1s Channel · 2"),store.records.map { gateway.channels.getValue(it.id).name }.toSet())
    }
    @Test fun `occupied rooms remain and empty rooms are deleted after delay`() {
        gateway.clients+=client();manager.scan();scan(20);assertTrue(gateway.deleted.isEmpty())
        gateway.clients.clear();scan();scan(4);assertTrue(gateway.deleted.isEmpty());scan(1)
        assertEquals(listOf(10),gateway.deleted);assertTrue(store.records.isEmpty())
    }
    @Test fun `rejoining cancels an empty countdown`() {
        gateway.clients+=client();manager.scan();gateway.clients.clear();scan()
        gateway.clients+=client().copy(channelId=10);scan();gateway.clients.clear();scan()
        scan(4);assertTrue(gateway.deleted.isEmpty());scan(1);assertEquals(listOf(10),gateway.deleted)
    }
    @Test fun `delete race retains ownership and retries without affecting occupants`() {
        gateway.clients+=client();manager.scan();gateway.clients.clear();scan();gateway.failDelete=true;scan()
        assertEquals(1,store.records.size);assertTrue(gateway.deleted.isEmpty());assertNotNull(manager.status()["error"])
        gateway.failDelete=false;scan();assertTrue(store.records.isEmpty())
    }
    @Test fun `native deletion is forgotten while reused IDs or altered channels are never deleted`() {
        for(change in listOf<((TempChannel)->TempChannel)?> (null,{it.copy(description="Unrelated")},{it.copy(permanent=true)},{it.copy(parentId=42)})) {
            val g=Gateway();val s=Store();val m=TempManager(g,s,settings,time);g.clients+=client();m.scan();g.clients.clear()
            if(change==null)g.channels.remove(10) else g.channels[10]=change(g.channels.getValue(10))
            time.time+=10000;m.scan();assertTrue(s.records.isEmpty());assertTrue(g.deleted.isEmpty())
        }
    }
    @Test fun `ownership survives plugin restart and other server records remain untouched`() {
        gateway.clients+=client();manager.scan();manager.close()
        val restored=TempManager(gateway,store,settings,time)
        gateway.clients[0]=client();time.time+=10000;restored.scan();assertEquals(1,store.records.size)
        gateway.server="server-two";gateway.clients.clear();time.time+=10000;restored.scan()
        assertEquals(1,store.records.size);assertTrue(gateway.deleted.isEmpty())
    }
    @Test fun `creation cap and query media UID and group exceptions are respected`() {
        manager.configure(settings.copy(maxChannels=1,ignoredGroups=setOf(42),ignoredUids=setOf("uid-4")))
        gateway.clients+=listOf(client().copy(query=true),client(2).copy(groups=setOf(42)),client(3).copy(groups=null),client(4),client(5),client(6))
        manager.scan();assertEquals(listOf(5 to 10),gateway.moves);assertEquals(1,store.records.size)
    }
    @Test fun `failed creation and persistence never move users and safe rollback removes empty orphans`() {
        gateway.clients+=client();gateway.failCreate=true;manager.scan();assertTrue(store.records.isEmpty());assertTrue(gateway.moves.isEmpty())
        gateway.failCreate=false;store.fail=true;scan();assertTrue(store.records.isEmpty());assertEquals(listOf(10),gateway.deleted);assertTrue(gateway.moves.isEmpty())
    }
    @Test fun `failed move is rolled back and failed optional group assignment retains a usable room`() {
        gateway.clients+=client();gateway.failMove=true;manager.scan();assertTrue(store.records.isEmpty());assertEquals(listOf(10),gateway.deleted)
        gateway.failMove=false;gateway.failGrant=true;manager.configure(settings.copy(ownerGroupId=5));scan()
        assertEquals(1,store.records.size);assertEquals(1 to 11,gateway.moves.single());assertNotNull(manager.status()["error"])
    }
    @Test fun `owner commands require actual owner or administrator in a currently managed room`() {
        gateway.clients+=client();manager.scan();gateway.clients+=client(2).copy(channelId=10)
        assertFailsWith<IllegalStateException> { manager.ownerAction("uid-2",2,false,"name","Stolen") }
        assertFailsWith<IllegalStateException> { manager.ownerAction("old-uid",1,true,"name","Stolen") }
        manager.ownerAction("uid-1",1,false,"name","My Room")
        manager.ownerAction("uid-2",2,true,"limit","0")
        assertEquals("My Room",gateway.channels.getValue(10).name)
        assertEquals("1",gateway.edits.last().second["channel_flag_maxclients_unlimited"])
        assertFailsWith<IllegalArgumentException> { manager.ownerAction("uid-1",1,false,"limit","-1") }
        assertFailsWith<IllegalArgumentException> { manager.ownerAction("uid-1",1,false,"name", "x".repeat(41)) }
        assertFailsWith<IllegalArgumentException> { manager.ownerAction("uid-1",1,false,"name",settings.launcherName) }
    }
    @Test fun `pause and close stop creation and cleanup while keeping ownership`() {
        gateway.clients+=client();manager.scan();gateway.clients.clear();manager.configure(settings.copy(enabled=false));scan(20)
        assertTrue(gateway.deleted.isEmpty());assertEquals(1,store.records.size)
        manager.close();gateway.clients+=client(2);scan(20);assertEquals(1,store.records.size);assertEquals(1,gateway.moves.size)
    }
    @Test fun `reload retains original delete delay and creation polling is bounded`() {
        gateway.clients+=client();manager.scan();val count=gateway.scans
        repeat(4) { time.time+=1000;manager.scan() };assertEquals(count,gateway.scans)
        manager.configure(settings.copy(deleteDelay=300));gateway.clients.clear();scan();scan()
        assertEquals(listOf(10),gateway.deleted)
    }
    @Test fun `web status stays responsive during a blocked Query and disable stops the pending scan`() {
        val entered=CountDownLatch(1);val release=CountDownLatch(1)
        gateway.beforeSnapshot={ entered.countDown();release.await() }
        gateway.clients+=client()
        val executor=Executors.newFixedThreadPool(3)
        try {
            val scan=executor.submit { manager.scan() }
            assertTrue(entered.await(2,TimeUnit.SECONDS))
            assertEquals(true,executor.submit<Map<String,Any?>> { manager.status() }.get(1,TimeUnit.SECONDS)["enabled"])
            val closing=executor.submit { manager.close() }
            val deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(2)
            while(manager.status()["enabled"]==true && System.nanoTime()<deadline)Thread.yield()
            assertEquals(false,manager.status()["enabled"])
            release.countDown();scan.get(2,TimeUnit.SECONDS);closing.get(2,TimeUnit.SECONDS)
            assertTrue(gateway.moves.isEmpty());assertTrue(store.records.isEmpty())
        } finally { release.countDown();executor.shutdownNow() }
    }
    @Test fun `channel names are bounded without splitting surrogate pairs`() {
        val name=TempManager.uniqueName("😀".repeat(30),emptySet())
        assertTrue(name.length<=40);assertFalse(name.last().isHighSurrogate())
        assertEquals("Room · 3",TempManager.uniqueName("Room",setOf("Room","Room · 2")))
    }
}
