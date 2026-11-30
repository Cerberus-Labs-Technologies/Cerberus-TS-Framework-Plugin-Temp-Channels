package labs.cerberus.plugins.temp

import labs.cerberus.ts.query.QueryCommand
import labs.cerberus.ts.query.command
import labs.cerberus.ts.teamspeak.TeamSpeakServer

/** Works with the original API snapshot as well as newer framework versions. Never guesses channel 1. */
class QueryHome(private val server: TeamSpeakServer) {
    @Volatile var error: String? = null
        private set

    fun restore() {
        // HTTP Query has no persistent client to move.
        if (!server.supportsNotifications) return
        try {
            val who = server.execute(command("whoami")).single()
            val ownId = who["client_id"]?.toIntOrNull()?.takeIf { it > 0 } ?: error("Query-Client-ID fehlt.")
            val current = who["client_channel_id"]?.toIntOrNull() ?: error("Aktueller Query-Channel fehlt.")
            val defaults = server.execute(QueryCommand("channellist", options=setOf("flags"))).checked().rows
                .filter { it["channel_flag_default"] == "1" }
            check(defaults.size == 1) { "Default-Channel konnte nicht eindeutig ermittelt werden." }
            val target = defaults.single().getValue("cid").toInt().also { require(it > 0) }
            if (current != target) {
                server.move(ownId,target).checked()
                server.invalidate()
            }
            error = null
        } catch (failure: Exception) {
            error = "Query-Bot konnte nicht in den Default-Channel zurückkehren: ${failure.message ?: failure.javaClass.simpleName}"
            throw IllegalStateException(error,failure)
        }
    }

    /** A successful creation must still return its ID if returning home fails, so ownership is saved. */
    fun <T> after(action: () -> T): T {
        try { return action() }
        finally { try { restore() } catch (_: Exception) { /* Exposed by restore() and retried before the next snapshot. */ } }
    }
}
