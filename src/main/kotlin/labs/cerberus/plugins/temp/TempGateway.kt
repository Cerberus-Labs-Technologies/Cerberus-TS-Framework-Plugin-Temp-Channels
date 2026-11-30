package labs.cerberus.plugins.temp

import labs.cerberus.ts.query.*
import labs.cerberus.ts.teamspeak.TeamSpeakServer

data class TempClient(val id: Int, val uid: String, val databaseId: Int?, val channelId: Int,
    val nickname: String, val query: Boolean, val groups: Set<Int>?) {
    companion object {
        fun from(row: QueryRow) = TempClient(row.getValue("clid").toInt(), row["client_unique_identifier"].orEmpty(),
            row["client_database_id"]?.toIntOrNull(), row["cid"]?.toIntOrNull() ?: 0, row["client_nickname"].orEmpty(),
            row["client_type"] != "0", row["client_servergroups"]?.let { value ->
                val parts = value.split(',').filter(String::isNotBlank)
                parts.mapNotNull(String::toIntOrNull).takeIf { it.size == parts.size }?.toSet()
            })
    }
}
data class TempChannel(val id: Int, val parentId: Int, val name: String, val description: String = "",
    val permanent: Boolean = false, val semiPermanent: Boolean = false) {
    fun matches(record: ManagedChannel) = id == record.id && parentId == record.parentId && !permanent && !semiPermanent &&
        description.lineSequence().any { it == record.marker }
}
data class TempSnapshot(val server: String, val clients: List<TempClient>, val channels: List<TempChannel>)

interface TempGateway {
    val connected: Boolean
    fun snapshot(): TempSnapshot
    fun ensureLauncher(settings: TempSettings, snapshot: TempSnapshot): Int
    fun create(settings: TempSettings, record: ManagedChannel, name: String): Int
    fun move(client: TempClient, target: Int)
    fun grantOwner(client: TempClient, target: Int, group: Int)
    fun inspect(id: Int): TempChannel?
    fun deleteEmpty(record: ManagedChannel): Boolean
    fun edit(record: ManagedChannel, properties: Map<String,String>)
}

class TeamSpeakTempGateway(private val server: TeamSpeakServer, private val protectedIds: () -> Set<Int> = { emptySet() }) : TempGateway {
    private val home = QueryHome(server)
    override val connected get() = server.isConnected
    override fun snapshot(): TempSnapshot {
        // Also evicts a Query client left in an old temp room before counting occupants.
        home.restore()
        val uid = server.serverInfo()["virtualserver_unique_identifier"]?.takeIf(String::isNotBlank)
            ?: error("Server-UID fehlt; keine sichere Channel-Zuordnung möglich.")
        val protected = protectedIds()
        val clients = server.execute(QueryCommand("clientlist",options=setOf("uid","groups"))).checked().rows.map(TempClient::from)
            .map { if (it.id in protected) it.copy(query=true) else it }
        val channels = server.channels(refresh=true).map { TempChannel(it.id,it.parentId,it.name) }
        return TempSnapshot(uid,clients,channels)
    }
    override fun ensureLauncher(settings: TempSettings, snapshot: TempSnapshot): Int {
        require(settings.parentId == 0 || snapshot.channels.any { it.id == settings.parentId }) { "Ziel-Parent-Channel fehlt." }
        if (settings.launcherId > 0) {
            check(snapshot.channels.any { it.id == settings.launcherId }) { "Erstellungs-Channel ${settings.launcherId} fehlt." }
            return settings.launcherId
        }
        val matches = snapshot.channels.filter { it.name == settings.launcherName }
        check(matches.size <= 1) { "Mehrere Erstellungs-Channels mit demselben Namen; feste ID konfigurieren." }
        matches.singleOrNull()?.let { return it.id }
        check(settings.createLauncher) { "Erstellungs-Channel fehlt; ID setzen oder Erstellung aktivieren." }
        val id = home.after { server.execute(command("channelcreate","channel_name" to settings.launcherName,"channel_flag_permanent" to 1)).single().getValue("cid").toInt() }
        server.invalidate(); return id
    }
    override fun create(settings: TempSettings, record: ManagedChannel, name: String): Int {
        TempSettings.validName(name)
        val props = mapOf("channel_name" to name, "cpid" to settings.parentId.toString(),
            "channel_flag_permanent" to "0", "channel_flag_semi_permanent" to "0", "channel_delete_delay" to settings.deleteDelay.toString(),
            "channel_description" to "Temporärer Channel. Mit !temp name und !temp limit verwalten.\n\n${record.marker}") + limit(settings.maxClients)
        val id = home.after { server.execute(QueryCommand("channelcreate",props)).single().getValue("cid").toInt() }
        server.invalidate(); return id
    }
    private fun verifyClient(client: TempClient) {
        check(client.id !in protectedIds()) { "Framework-Medienbots werden nicht verschoben." }
        val fresh = server.execute(command("clientinfo","clid" to client.id)).single()
        check(fresh["client_unique_identifier"] == client.uid && fresh["cid"]?.toIntOrNull() == client.channelId && fresh["client_type"] == "0" &&
            (client.databaseId == null || fresh["client_database_id"]?.toIntOrNull() == client.databaseId)) { "Client-Sitzung oder Channel hat sich geändert." }
    }
    override fun move(client: TempClient, target: Int) {
        home.after { verifyClient(client); server.move(client.id,target).checked() }; server.invalidate()
    }
    override fun grantOwner(client: TempClient, target: Int, group: Int) {
        require(group > 0 && client.databaseId != null && client.databaseId > 0)
        verifyClient(client.copy(channelId=target))
        home.after { server.execute(command("setclientchannelgroup","cgid" to group,"cid" to target,"cldbid" to client.databaseId)).checked() }
    }
    override fun inspect(id: Int): TempChannel? {
        val row = try { server.execute(command("channelinfo","cid" to id)).single() }
        catch (failure: QueryException) { if (failure.error.id == 768) return null else throw failure }
        // Unknown permanence flags are treated as permanent, never as a deletable temporary channel.
        return TempChannel(id,row["pid"]?.toIntOrNull() ?: error("Parent-ID im Channelstatus fehlt."), row["channel_name"].orEmpty(),
            row["channel_description"].orEmpty(), row["channel_flag_permanent"] != "0", row["channel_flag_semi_permanent"] != "0")
    }
    override fun deleteEmpty(record: ManagedChannel): Boolean {
        val channel = inspect(record.id) ?: return true
        check(channel.matches(record)) { "Channel-Eigentumsmarkierung oder Typ hat sich geändert; keine Löschung." }
        check(server.channels(refresh=true).none { it.parentId == record.id }) { "Channel hat Unterchannels; keine Löschung." }
        // force=0 is essential: the server rejects deletion if someone entered after our snapshot.
        server.execute(command("channeldelete","cid" to record.id,"force" to 0)).checked()
        server.invalidate(); return true
    }
    override fun edit(record: ManagedChannel, properties: Map<String,String>) {
        require(properties.isNotEmpty() && properties.keys.all { it in setOf("channel_name","channel_maxclients","channel_flag_maxclients_unlimited") })
        check(inspect(record.id)?.matches(record) == true) { "Dieser Channel wird nicht mehr vom Plugin verwaltet." }
        home.after { server.execute(QueryCommand("channeledit",mapOf("cid" to record.id.toString())+properties)).checked() }; server.invalidate()
    }
    companion object {
        fun limit(value: Int): Map<String,String> = mapOf("channel_maxclients" to value.toString(), "channel_flag_maxclients_unlimited" to if(value==0) "1" else "0")
    }
}
