package labs.cerberus.plugins.temp

import labs.cerberus.ts.command.*
import labs.cerberus.ts.event.*
import labs.cerberus.ts.music.MusicService
import labs.cerberus.ts.plugin.JavaPlugin
import labs.cerberus.ts.rest.*
import labs.cerberus.ts.web.WebPage

class TempChannelsPlugin : JavaPlugin(), Listener {
    lateinit var manager: TempManager
        private set
    override fun onEnable() {
        saveDefaultConfig()
        val media=getService(MusicService::class.java)
        val gateway=TeamSpeakTempGateway(server.teamSpeak) {
            media.list().filter { it.connected }.map { it.clientId }.toSet()+media.video.list().filter { it.connected }.map { it.clientId }
        }
        manager=own(TempManager(gateway,FileChannelStore(dataFolder.toPath().resolve("channels.properties")),TempSettings.parse(config::get),warn=logger::warning))
        getCommand("temp")!!.setExecutor(TempCommand(manager,::reloadSettings))
        server.pluginManager.registerEvents(this,this)
        server.scheduler.runTaskTimerAsynchronously(this,Runnable { manager.scan() },20,20)
        if(server.web.isAvailable) {
            server.web.registerController(TempController(this))
            server.web.registerPage(WebPage("control","Temp Channels","Eigene Channels erstellen und automatisch aufräumen.","index.js","style.css"),
                mapOf("index.js" to "web/index.js","style.css" to "web/style.css"))
        }
        logger.info("Temp Channels ${description.version} aktiviert.")
    }
    @EventHandler fun onMove(event: ClientMoveEvent) { manager.requestScan() }
    @EventHandler fun onJoin(event: ClientJoinEvent) { manager.requestScan() }
    @EventHandler fun onQuit(event: ClientQuitEvent) { manager.requestScan() }
    @EventHandler fun onDelete(event: ChannelDeleteEvent) { manager.requestScan() }
    @EventHandler fun onConnected(event: ServerConnectedEvent) { manager.requestScan() }
    @EventHandler fun onDisconnected(event: ServerDisconnectedEvent) { manager.requestScan() }
    @Synchronized fun reloadSettings() { reloadConfig(); manager.configure(TempSettings.parse(config::get)) }
    @Synchronized fun saveSettings(values: Map<String,Any?>) {
        require(values.keys==TempSettings().values().keys && values.values.none { it == null }) { "Alle bekannten Einstellungsfelder werden benötigt." }
        val settings=TempSettings.parse(values::get)
        val previous=manager.settings()
        try { settings.values().forEach(config::set); saveConfig() }
        catch(failure: Exception) { previous.values().forEach(config::set); throw failure }
        manager.configure(settings)
    }
    override fun onDisable() { if(::manager.isInitialized)manager.close() }
}

class TempCommand(private val manager: TempManager,private val reload: () -> Unit) : CommandExecutor {
    override fun onCommand(sender: CommandSender,command: Command,label: String,args: Array<String>): Boolean {
        val action=args.firstOrNull()?.lowercase() ?: "info"
        if(action !in setOf("info","reload","name","limit") || (action in setOf("info","reload") && args.size>1) ||
            (action=="name" && args.size<2) || (action=="limit" && args.size!=2))return false
        try {
            when(action) {
                "info" -> {
                    val status=manager.status()
                    sender.sendMessage("Temp Channels: ${if(status["enabled"]==true) "aktiv" else "pausiert"}; Erstellungs-Channel: ${status["launcherId"] ?: "noch nicht aufgelöst"}; Channels: ${(status["channels"] as List<*>).size}.")
                }
                "reload" -> {
                    check(sender.hasPermission("tempchannels.admin")) { "Dir fehlt die Berechtigung tempchannels.admin." }
                    reload(); sender.sendMessage("Temp-Channel-Konfiguration geladen.")
                }
                else -> {
                    check(sender is ClientCommandSender) { "Dieser Befehl benötigt einen TeamSpeak-Client." }
                    sender.sendMessage(manager.ownerAction(sender.uniqueId,sender.clientId,sender.hasPermission("tempchannels.admin"),action,args.drop(1).joinToString(" ")))
                }
            }
        } catch(failure: Exception) { sender.sendMessage("Temp-Channel-Aktion fehlgeschlagen: ${failure.message ?: failure.javaClass.simpleName}") }
        return true
    }
}

@RestController("")
class TempController(private val plugin: TempChannelsPlugin) {
    @RequestMapping(RequestMethod.GET,"/status") fun status()=plugin.manager.status()
    @RequestMapping(RequestMethod.POST,"/reload") fun reload(): Map<String,Any?> = validated { plugin.reloadSettings() }
    @RequestMapping(RequestMethod.PUT,"/settings") fun settings(@RequestBody values: Map<String,Any?>): Map<String,Any?> = validated { plugin.saveSettings(values) }
    private fun validated(action: () -> Unit): Map<String,Any?> {
        try { action() }
        catch(failure: IllegalArgumentException) { throw RestException(400,failure.message ?: "Ungültige Einstellungen.") }
        return status()
    }
}
