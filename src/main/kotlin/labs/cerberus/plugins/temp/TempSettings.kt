package labs.cerberus.plugins.temp

/** Flat keys are identical in config.yml and the authenticated settings API. */
data class TempSettings(
    val enabled: Boolean = true,
    val launcherId: Int = 0,
    val launcherName: String = "➕ Channel erstellen",
    val createLauncher: Boolean = true,
    val parentId: Int = 0,
    val nameTemplate: String = "{name}s Channel",
    val maxClients: Int = 10,
    val deleteDelay: Int = 30,
    val maxChannels: Int = 25,
    val cooldown: Int = 15,
    val ownerGroupId: Int = 0,
    val ignoredGroups: Set<Int> = emptySet(),
    val ignoredUids: Set<String> = emptySet()
) {
    init {
        require(launcherId >= 0 && parentId >= 0 && ownerGroupId >= 0) { "Channel- und Gruppen-IDs müssen mindestens 0 sein." }
        validName(launcherName)
        require(nameTemplate.isNotBlank() && nameTemplate.length <= 100 && nameTemplate.none(Char::isISOControl)) { "Namensvorlage: 1–100 Zeichen ohne Steuerzeichen." }
        require(maxClients in 0..100) { "default-max-clients: 0–100 verwenden (0 = unbegrenzt)." }
        require(deleteDelay in 5..3600) { "delete-delay-seconds: 5–3600 verwenden." }
        require(maxChannels in 1..100) { "max-channels: 1–100 verwenden." }
        require(cooldown in 5..300) { "creation-cooldown-seconds: 5–300 verwenden." }
        require(ignoredGroups.size <= 100 && ignoredGroups.all { it > 0 }) { "Ausnahmen benötigen maximal 100 positive Gruppen-IDs." }
        require(ignoredUids.size <= 500 && ignoredUids.all { it.isNotBlank() && it.length <= 128 && it.none(Char::isISOControl) }) { "UID-Ausnahmen sind ungültig." }
    }
    fun values(): Map<String, Any> = linkedMapOf(
        "enabled" to enabled, "launcher-channel-id" to launcherId, "launcher-channel-name" to launcherName,
        "create-launcher" to createLauncher, "parent-channel-id" to parentId, "channel-name-template" to nameTemplate,
        "default-max-clients" to maxClients, "delete-delay-seconds" to deleteDelay, "max-channels" to maxChannels,
        "creation-cooldown-seconds" to cooldown, "owner-channel-group-id" to ownerGroupId,
        "ignore-server-group-ids" to ignoredGroups.sorted(), "ignore-unique-ids" to ignoredUids.sorted())
    companion object {
        fun validName(value: String) {
            require(value.isNotBlank() && value.length <= 40 && value.none(Char::isISOControl)) { "Channelname: 1–40 Zeichen ohne Steuerzeichen." }
        }
        fun parse(read: (String) -> Any?): TempSettings {
            val defaults = TempSettings().values()
            fun value(key: String): Any = read(key) ?: defaults.getValue(key)
            fun bool(key: String): Boolean = value(key).let { require(it is Boolean) { "$key muss true oder false sein." }; it }
            fun integer(key: String): Int = value(key).let {
                require(it is Number && it.toString().toIntOrNull() != null) { "$key muss eine ganze Zahl sein." }; it.toInt()
            }
            fun string(key: String): String = value(key).let { require(it is String) { "$key muss ein Text sein." }; it }
            fun list(key: String): List<*> = value(key).let { require(it is List<*>) { "$key muss eine Liste sein." }; it }
            val groups = list("ignore-server-group-ids").map {
                require(it is Number && it.toString().toIntOrNull() != null) { "Gruppen-IDs müssen ganze Zahlen sein." }; it.toInt()
            }.toSet()
            val uids = list("ignore-unique-ids").map { require(it is String) { "UIDs müssen Texte sein." }; it }.toSet()
            return TempSettings(bool("enabled"), integer("launcher-channel-id"), string("launcher-channel-name"), bool("create-launcher"),
                integer("parent-channel-id"), string("channel-name-template"), integer("default-max-clients"), integer("delete-delay-seconds"),
                integer("max-channels"), integer("creation-cooldown-seconds"), integer("owner-channel-group-id"), groups, uids)
        }
    }
}
