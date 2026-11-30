package labs.cerberus.plugins.temp

import java.nio.file.*
import java.util.Properties
import java.util.UUID

data class ManagedChannel(val server: String, val id: Int, val parentId: Int, val ownerUid: String,
    val ownerName: String, val token: String, val created: Long, val deleteDelay: Int = 30) {
    val marker get() = "Cerberus-Temp:$token"
}
interface ChannelStore {
    fun load(): List<ManagedChannel>
    fun save(channels: List<ManagedChannel>)
}

/** Ownership is saved before moving a user. The marker also prevents deletion after channel-ID reuse. */
class FileChannelStore(private val path: Path) : ChannelStore {
    override fun load(): List<ManagedChannel> {
        if (!Files.exists(path)) return emptyList()
        require(!Files.isSymbolicLink(path) && Files.isRegularFile(path) && Files.size(path) <= 1024 * 1024) { "Ungültige Channel-Zustandsdatei." }
        val props = Properties().apply { Files.newInputStream(path).use(::load) }
        require(props.getProperty("version") == "1") { "Unbekanntes Format der Channel-Zustandsdatei." }
        val count = props.getProperty("count").toInt().also { require(it in 0..1000) }
        fun get(index: Int, field: String): String = requireNotNull(props.getProperty("$index.$field"))
        return (0 until count).map { i ->
            ManagedChannel(get(i,"server"), get(i,"id").toInt(), get(i,"parent").toInt(), get(i,"owner"),
                get(i,"name"), get(i,"token"), get(i,"created").toLong(), get(i,"delay").toInt()).also {
                require(it.server.isNotBlank() && it.id > 0 && it.parentId >= 0 && it.ownerUid.isNotBlank() && it.created > 0 && it.deleteDelay in 5..3600)
                require(UUID.fromString(it.token).toString() == it.token)
            }
        }.also { require(it.map { channel -> channel.server to channel.id }.distinct().size == it.size) }
    }
    override fun save(channels: List<ManagedChannel>) {
        require(channels.size <= 1000 && !Files.isSymbolicLink(path))
        val props = Properties().apply { setProperty("version","1"); setProperty("count",channels.size.toString()) }
        channels.forEachIndexed { i, channel ->
            mapOf("server" to channel.server, "id" to channel.id.toString(), "parent" to channel.parentId.toString(),
                "owner" to channel.ownerUid, "name" to channel.ownerName, "token" to channel.token, "created" to channel.created.toString(), "delay" to channel.deleteDelay.toString())
                .forEach { (key,value) -> props.setProperty("$i.$key",value) }
        }
        val target = path.toAbsolutePath()
        Files.createDirectories(target.parent)
        val temporary = Files.createTempFile(target.parent,".channels-",".properties")
        try {
            Files.newOutputStream(temporary).use { props.store(it,"Cerberus Temp Channels ownership") }
            try { Files.move(temporary,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING) }
            catch (_: AtomicMoveNotSupportedException) { Files.move(temporary,target,StandardCopyOption.REPLACE_EXISTING) }
        } finally { Files.deleteIfExists(temporary) }
    }
}
