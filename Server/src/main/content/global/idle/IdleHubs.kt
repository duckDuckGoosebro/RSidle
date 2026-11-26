package content.global.idle

import core.ServerConstants
import core.cache.def.impl.NPCDefinition
import core.game.node.scenery.Scenery
import core.game.world.map.Location
import core.game.world.map.Region
import core.game.world.map.RegionManager
import org.json.simple.JSONArray
import org.json.simple.JSONObject
import org.json.simple.parser.JSONParser
import java.io.File
import java.io.FileReader
import java.io.FileWriter

/**
 * Where things are in the world, so a task can offer every place it can be done.
 *
 *  - Objects (trees, rocks, stalls, banks, ranges, furnaces): found once by scanning the map ([scan], dev command
 *    `::idlescan`) and stored in `data/configs/idle_hubs.json`.
 *  - NPCs (monsters, fishing spots, pickpocket targets): taken straight from the spawn table.
 *
 * Every list is sorted nearest-to-Lumbridge first, so low-level characters default to Lumbridge.
 */
object IdleHubs {
    val LUMBRIDGE = Location(3222, 3218, 0)

    private val file get() = File(ServerConstants.CONFIG_PATH + "idle_hubs.json")

    // ---- scanned object data ----
    private val objects: Map<Int, List<Location>> by lazy { loadObjects("objects") }
    val banks: List<Location> by lazy {
        val b = loadPoints("banks")
        if (b.isNotEmpty()) b.sortedBy { it.getDistance(LUMBRIDGE) } else IDLE_BANKS
    }
    val ranges: List<Location> by lazy { loadPoints("ranges").sortedBy { it.getDistance(LUMBRIDGE) } }
    val furnaces: List<Location> by lazy { loadPoints("furnaces").sortedBy { it.getDistance(LUMBRIDGE) } }
    val anvils: List<Location> by lazy { loadPoints("anvils").sortedBy { it.getDistance(LUMBRIDGE) } }

    private fun read(): JSONObject? = try { if (file.exists()) JSONParser().parse(FileReader(file)) as JSONObject else null } catch (e: Exception) { null }

    private fun toLoc(a: JSONArray) = Location(a[0].toString().toInt(), a[1].toString().toInt(), a[2].toString().toInt())

    private fun loadObjects(key: String): Map<Int, List<Location>> {
        val out = HashMap<Int, List<Location>>()
        val root = read() ?: return out
        val o = root[key] as? JSONObject ?: return out
        for ((k, v) in o) out[k.toString().toInt()] = (v as JSONArray).map { toLoc(it as JSONArray) }
        return out
    }

    private fun loadPoints(key: String): List<Location> {
        val root = read() ?: return emptyList()
        val a = root[key] as? JSONArray ?: return emptyList()
        return a.map { toLoc(it as JSONArray) }
    }

    /** Merge points that are close together, keep the first (sorted order) of each group. */
    private fun spread(sorted: List<Location>, min: Int = 24, max: Int = 14): List<Location> {
        val out = ArrayList<Location>()
        for (l in sorted) {
            if (out.size >= max) break
            if (out.none { it.z == l.z && it.getDistance(l) < min }) out.add(l)
        }
        return out
    }

    fun forObjects(ids: Collection<Int>, fallback: List<Location> = emptyList()): List<Location> {
        val pts = ids.flatMap { objects[it] ?: emptyList() }
        if (pts.isEmpty()) return fallback
        return spread(pts.sortedBy { it.getDistance(LUMBRIDGE) })
    }

    /** Work sites the tour proved cannot be walked to from Lumbridge (enclosed pockets of the map); never offered. */
    val blocked: Set<Location> by lazy {
        try {
            val f = File(ServerConstants.CONFIG_PATH + "idle_blocked_hubs.json")
            if (!f.exists()) emptySet() else (JSONParser().parse(FileReader(f)) as JSONArray).map { toLoc(it as JSONArray) }.toSet()
        } catch (e: Exception) { emptySet() }
    }

    /** The free-to-play part of the map (surface: Falador to Al Kharid, Karamja's Musa Point to the Wilderness; underground: the F2P dungeons). */
    fun inF2pArea(l: Location): Boolean =
        if (l.y >= 6400) l.x in 2990..3330 && l.y in 9400..9990 else l.x in 2900..3440 && l.y in 3070..3960

    /**
     * Work sites that are offered: not blocked, free-to-play, and on the ground (upper floors, like the Lumbridge castle roof,
     * are not work sites). If that would leave nothing, the next best list is used.
     */
    fun usable(hubs: List<Location>): List<Location> {
        val ok = hubs.filter { it !in blocked }
        if (IdleCatalog.members) return ok.filter { it.z == 0 }.ifEmpty { ok }.ifEmpty { hubs }   // members mode: the whole world
        return ok.filter { it.z == 0 && inF2pArea(it) }.ifEmpty { ok.filter { it.z == 0 } }.ifEmpty { ok }.ifEmpty { hubs }
    }

    // ---- NPC data ----
    private val npcNames: Map<Int, String> by lazy {
        val m = HashMap<Int, String>()
        try {
            val arr = JSONParser().parse(FileReader(ServerConstants.CONFIG_PATH + "npc_configs.json")) as JSONArray
            for (o in arr) { val j = o as JSONObject; m[j["id"].toString().toInt()] = j["name"]?.toString() ?: "" }
        } catch (e: Exception) { e.printStackTrace() }
        m
    }

    private val spawns: Map<Int, List<Location>> by lazy {
        val out = HashMap<Int, MutableList<Location>>()
        try {
            val arr = JSONParser().parse(FileReader(ServerConstants.CONFIG_PATH + "npc_spawns.json")) as JSONArray
            for (o in arr) {
                val j = o as JSONObject
                val id = j["npc_id"].toString().toInt()
                val list = out.getOrPut(id) { ArrayList() }
                for (tok in j["loc_data"].toString().split('-')) {
                    val t = tok.replace("{", "").replace("}", "").split(',')
                    if (t.size >= 3) list.add(Location(t[0].trim().toInt(), t[1].trim().toInt(), t[2].trim().toInt()))
                }
            }
        } catch (e: Exception) { e.printStackTrace() }
        out
    }

    /** Cluster raw spawn points into work sites; busiest clusters first, then nearest to Lumbridge. */
    private fun cluster(points: List<Location>, cell: Int = 20, max: Int = 6): List<Location> {
        if (points.isEmpty()) return emptyList()
        val groups = points.groupBy { Triple(it.x / cell, it.y / cell, it.z) }.values.sortedByDescending { it.size }
        val centers = groups.take(max * 3).map { g ->
            Location(g.sumOf { it.x } / g.size, g.sumOf { it.y } / g.size, g[0].z) to g.size
        }
        val big = centers.maxOfOrNull { it.second } ?: 1
        val good = centers.filter { it.second >= maxOf(1, big / 6) }.map { it.first }
        return spread(good.sortedBy { it.getDistance(LUMBRIDGE) }, 30, max)
    }

    fun forNpcNames(names: Collection<String>, max: Int = 6): List<Location> {
        val ids = npcNames.filter { e -> names.any { it.equals(e.value, true) } }.keys
        return cluster(ids.flatMap { spawns[it] ?: emptyList() }, 20, max)
    }

    fun forNpcIds(ids: Collection<Int>, max: Int = 6): List<Location> = cluster(ids.flatMap { spawns[it] ?: emptyList() }, 20, max)

    /** Fishing spots that offer [option] ("net", "bait", "cage", "harpoon", "lure", ...). */
    fun forFishing(option: String): List<Location> {
        val ids = npcNames.filter { it.value.equals("Fishing spot", true) }.keys.filter {
            try { NPCDefinition.forId(it).hasAction(option) } catch (e: Exception) { false }
        }
        return cluster(ids.flatMap { spawns[it] ?: emptyList() }, 24, 8)
    }

    // ---- the scan (dev command ::idlescan) ----
    /** Loads every map region and records where the interesting objects are. Takes a minute or two. */
    fun scan(interesting: Set<Int>, log: (String) -> Unit) {
        val byId = HashMap<Int, MutableList<Location>>()
        val banks = ArrayList<Location>(); val ranges = ArrayList<Location>()
        val furnaces = ArrayList<Location>(); val anvils = ArrayList<Location>()
        val nameCache = HashMap<Int, String>()
        val boxes = listOf((34..56) to (40..60), (40..54) to (144..160))
        var done = 0
        for ((xs, ys) in boxes) for (rx in xs) for (ry in ys) {
            val r = RegionManager.forId((rx shl 8) or ry)
            try { Region.load(r) } catch (e: Throwable) { continue }
            for (z in 0..3) {
                for (s: Scenery in r.assembleObjectList(z)) {
                    val id = s.id
                    if (id in interesting) byId.getOrPut(id) { ArrayList() }.add(s.location)
                    val name = nameCache.getOrPut(id) { try { s.definition.name.lowercase() } catch (e: Exception) { "" } }
                    when {
                        name == "bank booth" || name == "bank chest" -> banks.add(s.location)
                        name.contains("range") && !name.contains("ranger") || name == "stove" -> ranges.add(s.location)
                        name == "furnace" -> furnaces.add(s.location)
                        name == "anvil" -> anvils.add(s.location)
                    }
                }
            }
            if (++done % 25 == 0) log("scanned $done regions")
        }
        val root = JSONObject()
        val objs = JSONObject()
        for ((id, locs) in byId) {
            val cs = clusterObjects(locs, 12, 80)
            objs[id.toString()] = JSONArray().also { a -> cs.forEach { a.add(arr(it)) } }
        }
        root["objects"] = objs
        root["banks"] = JSONArray().also { a -> clusterObjects(banks, 8, 400).forEach { a.add(arr(it)) } }
        root["ranges"] = JSONArray().also { a -> clusterObjects(ranges, 10, 200).forEach { a.add(arr(it)) } }
        root["furnaces"] = JSONArray().also { a -> clusterObjects(furnaces, 10, 100).forEach { a.add(arr(it)) } }
        root["anvils"] = JSONArray().also { a -> clusterObjects(anvils, 10, 100).forEach { a.add(arr(it)) } }
        FileWriter(file).use { it.write(root.toJSONString()) }
        log("scan finished: ${byId.size} object ids, ${banks.size} bank booths")
    }

    private fun arr(l: Location) = JSONArray().also { it.add(l.x); it.add(l.y); it.add(l.z) }

    private fun clusterObjects(points: List<Location>, cell: Int = 14, max: Int = 10): List<Location> {
        val groups = points.groupBy { Triple(it.x / cell, it.y / cell, it.z) }.values.sortedByDescending { it.size }
        val out = ArrayList<Location>()
        for (g in groups) {
            if (out.size >= max) break
            val c = Location(g.sumOf { it.x } / g.size, g.sumOf { it.y } / g.size, g[0].z)
            if (out.none { it.z == c.z && it.getDistance(c) < cell * 1.6 }) out.add(c)
        }
        return out
    }
}
