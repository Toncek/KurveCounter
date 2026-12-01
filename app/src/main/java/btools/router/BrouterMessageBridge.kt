package btools.router

object BrouterMessageBridge {
    fun extractWayKeyValuesPerNode(track: OsmTrack): List<String?> {
        val nodes = track.nodes ?: return emptyList()
        return nodes.map { it.message?.wayKeyValues }
    }
}
