package labs.cerberus.plugins.temp

import java.time.Clock
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** Scheduler and owner actions share one lock; notification callbacks only request a scan. */
class TempManager(private val gateway: TempGateway, private val store: ChannelStore, settings: TempSettings,
    private val clock: Clock = Clock.systemUTC(), private val warn: (String) -> Unit = {}) : AutoCloseable {
    @Volatile private var settings = settings
    private var records = store.load()
    private val dirty = AtomicBoolean(true)
    @Volatile private var closed = false
    private var nextScan = 0L
    @Volatile private var launcher: Int? = null
    private var currentServer: String? = null
    @Volatile private var error: String? = null
    @Volatile private var lastScan: Long? = null
    private val emptySince = mutableMapOf<String,Long>()
    private val cooldown = mutableMapOf<String,Long>()
    @Volatile private var visible: List<Map<String,Any?>> = emptyList()
    private fun key(record: ManagedChannel) = "${record.server}:${record.id}"
    private fun ownerKey(server: String, uid: String) = "$server:$uid"
    fun requestScan() { dirty.set(true) }
    @Synchronized fun configure(value: TempSettings) { check(!closed); settings=value; launcher=null; requestScan() }
    fun settings(): TempSettings = settings
    private fun commit(value: List<ManagedChannel>) { store.save(value); records=value }
    private fun forget(record: ManagedChannel) { commit(records.filterNot { it == record }); emptySince.remove(key(record)) }
    private fun report(message: String) { if(error!=message)warn(message); error=message }
    private fun eligible(client: TempClient) = !client.query && client.uid.isNotBlank() && client.uid !in settings.ignoredUids &&
        (settings.ignoredGroups.isEmpty() || client.groups!=null && client.groups.none { it in settings.ignoredGroups })

    @Synchronized fun scan() {
        if(closed || !gateway.connected)return
        val now=clock.millis()
        val requested=dirty.getAndSet(false)
        if(!requested && now<nextScan)return
        nextScan=now+5000
        try {
            val snapshot=gateway.snapshot()
            if(closed || !gateway.connected)return
            if(currentServer!=snapshot.server) { emptySince.clear(); cooldown.clear() }
            currentServer=snapshot.server
            var failed=false
            val managed=mutableListOf<Pair<ManagedChannel,TempChannel>>()
            for(record in records.filter { it.server==snapshot.server }) {
                if(closed)return
                val channel=gateway.inspect(record.id)
                if(channel==null) { forget(record); continue }
                if(!channel.matches(record)) {
                    // A reused ID or an operator's converted/moved channel is never adopted or deleted.
                    forget(record); report("Channel ${record.id} wurde verändert und wird nicht mehr verwaltet."); failed=true; continue
                }
                val occupants=snapshot.clients.count { it.channelId==record.id }
                if(occupants>0)emptySince.remove(key(record))
                else {
                    val since=emptySince.getOrPut(key(record)) { now }
                    if(now-since>=record.deleteDelay*1000L && settings.enabled) {
                        try {
                            if(gateway.deleteEmpty(record)) { forget(record); continue }
                        } catch(failure: Exception) { failed=true; report("Channel ${record.id} konnte nicht aufgeräumt werden: ${failure.message}") }
                    }
                }
                managed += record to channel
            }
            visible=managed.map { (record,channel) -> mapOf("id" to record.id,"name" to channel.name,"owner" to record.ownerName,
                "clients" to snapshot.clients.count { it.channelId==record.id },"created" to record.created,"parentId" to record.parentId) }
            // Paused mode keeps monitoring ownership but creates/deletes nothing itself.
            if(settings.enabled && !closed) {
                launcher=gateway.ensureLauncher(settings,snapshot)
                for(client in snapshot.clients.filter { it.channelId==launcher && eligible(it) }) {
                    if(closed)return
                    val own=records.firstOrNull { it.server==snapshot.server && it.ownerUid==client.uid }
                    val owner=ownerKey(snapshot.server,client.uid)
                    if((cooldown[owner] ?: 0)>now)continue
                    cooldown[owner]=now+settings.cooldown*1000L
                    try {
                        if(own!=null)gateway.move(client,own.id)
                        else {
                            check(records.count { it.server==snapshot.server }<settings.maxChannels) { "Maximale Anzahl temporärer Channels erreicht." }
                            check(records.size<1000) { "Zustandsdatei enthält zu viele Channels aus anderen Servern." }
                            val candidate=ManagedChannel(snapshot.server,0,settings.parentId,client.uid,client.nickname,UUID.randomUUID().toString(),now,settings.deleteDelay)
                            val channelName=uniqueName(settings.nameTemplate.replace("{name}",client.nickname).replace("{id}",client.id.toString()),
                                snapshot.channels.map { it.name }.toSet()+visible.map { it.getValue("name").toString() })
                            val created=candidate.copy(id=gateway.create(settings,candidate,channelName))
                            try { commit(records+created) }
                            catch(failure: Exception) {
                                // No move without durable ownership. Cleanup is still guarded and non-forced.
                                runCatching { gateway.deleteEmpty(created) }; throw failure
                            }
                            emptySince[key(created)]=now
                            try { gateway.move(client,created.id) }
                            catch(failure: Exception) {
                                runCatching { if(gateway.deleteEmpty(created))forget(created) }; throw failure
                            }
                            emptySince.remove(key(created))
                            visible=visible+mapOf("id" to created.id,"name" to channelName,"owner" to client.nickname,"clients" to 1,
                                "created" to now,"parentId" to created.parentId)
                            if(settings.ownerGroupId>0)gateway.grantOwner(client,created.id,settings.ownerGroupId)
                        }
                    } catch(failure: Exception) { failed=true; report("Aktion für ${client.nickname} fehlgeschlagen: ${failure.message ?: failure.javaClass.simpleName}") }
                }
            }
            val activeUids=snapshot.clients.map { ownerKey(snapshot.server,it.uid) }.toSet()
            cooldown.keys.retainAll(activeUids)
            lastScan=now
            if(!failed)error=null
        } catch(failure: Exception) { launcher=null; report(failure.message ?: failure.javaClass.simpleName) }
        finally { nextScan=clock.millis()+5000 }
    }

    @Synchronized fun ownerAction(uid: String, clientId: Int, administrator: Boolean, action: String, argument: String): String {
        check(!closed && gateway.connected) { "TeamSpeak ist nicht verbunden." }
        check(settings.enabled) { "Temp Channels ist pausiert." }
        val snapshot=gateway.snapshot()
        val client=snapshot.clients.singleOrNull { it.id==clientId && it.uid==uid && !it.query }
            ?: error("Deine Sitzung ist nicht mehr verbunden.")
        val record=records.singleOrNull { it.server==snapshot.server && it.id==client.channelId }
            ?: error("Du befindest dich in keinem verwalteten Temp-Channel.")
        check(record.ownerUid==uid || administrator) { "Nur der Ersteller oder ein Temp-Channel-Admin darf diesen Channel ändern." }
        check(!closed) { "Plugin wurde deaktiviert." }
        when(action) {
            "name" -> {
                TempSettings.validName(argument)
                require(argument!=settings.launcherName) { "Der Name des Erstellungs-Channels ist reserviert." }
                gateway.edit(record,mapOf("channel_name" to argument))
            }
            "limit" -> {
                val value=argument.toIntOrNull()?.takeIf { it in 0..100 } ?: throw IllegalArgumentException("Limit: 0–100 verwenden (0 = unbegrenzt).")
                gateway.edit(record,TeamSpeakTempGateway.limit(value))
            }
            else -> error("Unbekannte Channel-Aktion.")
        }
        requestScan(); return "Temp-Channel aktualisiert."
    }
    // Reading status must remain responsive while a scan waits on ServerQuery.
    fun status(): Map<String,Any?> = mapOf("enabled" to (!closed && settings.enabled),"connected" to gateway.connected,
        "launcherId" to launcher,"lastScan" to lastScan,"error" to error,"channels" to visible,"settings" to settings.values())
    override fun close() { closed=true; synchronized(this) { visible=emptyList() } }
    companion object {
        fun uniqueName(raw: String, names: Set<String>): String {
            fun shorten(value: String, length: Int): String = value.take(length).let { if(it.lastOrNull()?.isHighSurrogate()==true)it.dropLast(1) else it }
            val base=raw.filterNot(Char::isISOControl).trim().ifBlank { "Temp-Channel" }
            var name=shorten(base,40)
            var suffix=2
            while(name in names) { val tail=" · ${suffix++}"; name=shorten(base,40-tail.length)+tail }
            return name
        }
    }
}
