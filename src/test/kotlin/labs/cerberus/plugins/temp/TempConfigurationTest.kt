package labs.cerberus.plugins.temp

import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import org.junit.jupiter.api.io.TempDir
import kotlin.test.*

class TempConfigurationTest {
    @TempDir lateinit var directory: Path
    @Test fun `settings roundtrip and malformed inputs are rejected`() {
        val defaults=TempSettings();assertEquals(defaults,TempSettings.parse { null })
        assertEquals(defaults,TempSettings.parse(defaults.values()::get))
        for((key,value) in listOf("enabled" to "false","launcher-channel-id" to -1,"default-max-clients" to 101,
            "delete-delay-seconds" to 0,"max-channels" to 0,"creation-cooldown-seconds" to 1.5,
            "ignore-server-group-ids" to listOf("6"),"ignore-unique-ids" to listOf(42),"launcher-channel-name" to "")) {
            val values=defaults.values()+(key to value)
            assertFailsWith<IllegalArgumentException>(key) { TempSettings.parse(values::get) }
        }
    }
    @Test fun `ownership file roundtrips special characters and multiple server bindings`() {
        val store=FileChannelStore(directory.resolve("channels.properties"));assertTrue(store.load().isEmpty())
        val records=listOf(ManagedChannel("server-one",10,0,"uid=1","Änne | Test",UUID.randomUUID().toString(),1000,15),
            ManagedChannel("server-two",10,5,"uid-2","Other",UUID.randomUUID().toString(),2000,30))
        store.save(records);assertEquals(records,store.load());store.save(emptyList());assertTrue(store.load().isEmpty())
        assertEquals(listOf("channels.properties"),Files.list(directory).use { files -> files.map { it.fileName.toString() }.toList() })
    }
    @Test fun `corrupt unsupported and duplicate state entries fail instead of adopting channels`() {
        val path=directory.resolve("channels.properties");val store=FileChannelStore(path)
        Files.writeString(path,"version=99\ncount=0\n")
        assertFailsWith<IllegalArgumentException> { store.load() }
        Files.writeString(path,"version=1\ncount=1001\n")
        assertFailsWith<IllegalArgumentException> { store.load() }
        val record=ManagedChannel("server-one",10,0,"uid","Name",UUID.randomUUID().toString(),1000)
        store.save(listOf(record,record))
        assertFailsWith<IllegalArgumentException> { store.load() }
    }
}
