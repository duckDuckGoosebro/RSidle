package content.global.idle

import core.game.interaction.IntType
import core.game.interaction.InteractionListeners
import core.game.node.entity.npc.NPC
import core.game.node.entity.player.Player
import core.game.node.item.GroundItemManager
import core.game.world.map.Location
import core.game.world.map.RegionManager
import core.game.world.repository.Repository
import core.net.packet.`in`.Packet
import org.json.simple.JSONArray
import org.json.simple.JSONObject
import org.json.simple.parser.JSONParser
import java.io.File
import java.io.FileReader
import java.io.FileWriter

/**
 * The Custom tab: press Record, do something by hand (click trees, rocks, NPCs, banks, walk), press Stop and give it a name.
 * The clicks become a new task that any of your characters can repeat for ever from the Custom tab.
 */
object IdleRecorder {
    /** One recorded click. kind: walk, scenery, npc, ground, useScenery, useNpc. */
    class Step(val kind: String, val id: Int, val x: Int, val y: Int, val z: Int, val opt: String, val item: Int = -1) {
        fun text(): String = when (kind) {
            "walk" -> "walk to $x,$y"
            "scenery" -> "$opt ${try { core.cache.def.impl.SceneryDefinition.forId(id).name } catch (e: Exception) { "object" }}"
            "npc" -> "$opt ${NPCNameOf(id)}"
            "ground" -> "$opt ${core.api.getItemName(id).lowercase()}"
            "useScenery" -> "use ${core.api.getItemName(item).lowercase()} on an object"
            else -> "use ${core.api.getItemName(item).lowercase()} on ${NPCNameOf(id)}"
        }
    }
    private fun NPCNameOf(id: Int) = try { core.cache.def.impl.NPCDefinition.forId(id).name } catch (e: Exception) { "an NPC" }

    class Custom(val name: String, val start: Location, val steps: List<Step>)

    private class Rec(val steps: ArrayList<Step>, val start: Location, val wasOff: Boolean)
    private val recs = HashMap<String, Rec>()

    fun recording(p: Player) = recs.containsKey(p.name)
    fun stepCount(p: Player) = recs[p.name]?.steps?.size ?: 0

    fun start(p: Player) {
        if (recs.containsKey(p.name)) return
        recs[p.name] = Rec(ArrayList(), p.location, p.getAttribute("idle:off", false))
        IdleEngine.stop(p, null)
        p.setAttribute("/save:idle:off", true)       // idle mode off: the world can be clicked
    }

    private fun restoreMode(p: Player, r: Rec) { p.setAttribute("/save:idle:off", r.wasOff) }

    fun cancel(p: Player) { recs.remove(p.name)?.let { restoreMode(p, it) } }

    /** Stops recording and saves the clicks as a task called [name]. Returns an error text or null. */
    fun save(p: Player, name: String): String? {
        val r = recs.remove(p.name) ?: return "You are not recording."
        restoreMode(p, r)
        val clean = name.trim().take(24)
        if (clean.isEmpty()) return "Give the task a name."
        if (r.steps.isEmpty()) return "Nothing was recorded: click something first."
        val list = customs(p)
        list.removeAll { it.name.equals(clean, true) }
        list.add(Custom(clean, r.start, ArrayList(r.steps)))
        write(p, list)
        return null
    }

    // ---- recording the clicks (called for every incoming packet) ----
    fun capture(pkt: Packet) {
        val p = when (pkt) {
            is Packet.SceneryAction -> pkt.player; is Packet.NpcAction -> pkt.player; is Packet.GroundItemAction -> pkt.player
            is Packet.UseWithScenery -> pkt.player; is Packet.UseWithNpc -> pkt.player
            is Packet.WorldspaceWalk -> pkt.player; is Packet.MinimapWalk -> pkt.player
            else -> return
        }
        val r = recs[p.name] ?: return
        try {
            when (pkt) {
                is Packet.SceneryAction -> {
                    val sc = RegionManager.getObject(pkt.x, pkt.y, p.location.z, pkt.id, null) ?: return
                    val opt = sc.getChild(p).interaction[pkt.optIndex]?.name ?: return
                    r.steps.add(Step("scenery", pkt.id, pkt.x, pkt.y, p.location.z, opt))
                }
                is Packet.NpcAction -> {
                    val npc = Repository.npcs[pkt.npcIndex] ?: return
                    val opt = npc.getShownNPC(p).interaction[pkt.optIndex]?.name ?: return
                    r.steps.add(Step("npc", npc.id, npc.location.x, npc.location.y, npc.location.z, opt))
                }
                is Packet.GroundItemAction -> {
                    val gi = GroundItemManager.get(pkt.id, Location.create(pkt.x, pkt.y, p.location.z), p) ?: return
                    val opt = gi.interaction[pkt.optIndex]?.name ?: return
                    r.steps.add(Step("ground", pkt.id, pkt.x, pkt.y, p.location.z, opt))
                }
                is Packet.UseWithScenery -> r.steps.add(Step("useScenery", pkt.sceneryId, pkt.x, pkt.y, p.location.z, "use", pkt.itemId))
                is Packet.UseWithNpc -> {
                    val npc = Repository.npcs[pkt.npcIndex] ?: return
                    r.steps.add(Step("useNpc", npc.id, npc.location.x, npc.location.y, npc.location.z, "use", pkt.itemId))
                }
                is Packet.WorldspaceWalk -> addWalk(r, pkt.destX, pkt.destY, p.location.z)
                is Packet.MinimapWalk -> addWalk(r, pkt.destX, pkt.destY, p.location.z)
                else -> {}
            }
        } catch (e: Exception) { }
    }

    private fun addWalk(r: Rec, x: Int, y: Int, z: Int) {
        // consecutive walks collapse into the last one
        if (r.steps.lastOrNull()?.kind == "walk") r.steps.removeAt(r.steps.size - 1)
        r.steps.add(Step("walk", 0, x, y, z, ""))
    }

    // ---- saved tasks ----
    private fun file(p: Player) = File("data/idlebots/custom_${p.name.lowercase().replace(Regex("[^a-z0-9]"), "_")}.json")
    private val cache = HashMap<String, MutableList<Custom>>()

    fun customs(p: Player): MutableList<Custom> = cache.getOrPut(p.name) {
        val out = ArrayList<Custom>()
        try {
            val f = file(p)
            if (f.exists()) {
                val arr = JSONParser().parse(FileReader(f)) as JSONArray
                for (o in arr) {
                    o as JSONObject
                    val st = (o["steps"] as JSONArray).map { s -> s as JSONObject; Step(s["k"] as String, (s["id"] as Long).toInt(), (s["x"] as Long).toInt(), (s["y"] as Long).toInt(), (s["z"] as Long).toInt(), s["o"] as String, (s["i"] as Long).toInt()) }
                    out.add(Custom(o["name"] as String, Location((o["sx"] as Long).toInt(), (o["sy"] as Long).toInt(), (o["sz"] as Long).toInt()), st))
                }
            }
        } catch (e: Exception) { e.printStackTrace() }
        out
    }

    fun write(p: Player, list: List<Custom>) {
        try {
            val arr = JSONArray()
            for (c in list) {
                val o = JSONObject(); o["name"] = c.name; o["sx"] = c.start.x.toLong(); o["sy"] = c.start.y.toLong(); o["sz"] = c.start.z.toLong()
                val st = JSONArray()
                for (s in c.steps) { val j = JSONObject(); j["k"] = s.kind; j["id"] = s.id.toLong(); j["x"] = s.x.toLong(); j["y"] = s.y.toLong(); j["z"] = s.z.toLong(); j["o"] = s.opt; j["i"] = s.item.toLong(); st.add(j) }
                o["steps"] = st; arr.add(o)
            }
            val f = file(p); f.parentFile.mkdirs(); FileWriter(f).use { it.write(arr.toJSONString()) }
        } catch (e: Exception) { e.printStackTrace() }
    }

    fun delete(p: Player, index: Int) { val l = customs(p); if (index in l.indices) { l.removeAt(index); write(p, l) } }

    /** The task for a recording: the character goes to where it was recorded, then repeats the clicks for ever. */
    fun taskFor(c: Custom): IdleTask =
        IdleTask(-(1000 + (c.name.hashCode() and 0xFFFF)), IdleCategory.SKILLING, "Custom", c.name, -1, 1, listOf(c.start), CustomBehaviour(c.steps), deposit = false)   // the bank trip must not take the tools the recording uses
}

/** Repeats recorded clicks, in order, for ever. */
class CustomBehaviour(private val steps: List<IdleRecorder.Step>) : IdleBehaviour {
    override val selfPaced get() = true

    override fun work(s: IdleSession): WorkResult {
        val p = s.player
        if (steps.isEmpty()) return WorkResult.FINISHED
        if (p.dialogueInterpreter.dialogue != null) { s.activity = "In a conversation"; return WorkResult.CONTINUE }
        if (isBusy(p) || s.tickCount - s.lastIssued < 3) return WorkResult.CONTINUE
        var i = p.getAttribute("idle:custom-i", 0)
        if (i >= steps.size) i = 0
        val st = steps[i]
        val advance = { p.setAttribute("idle:custom-i", (i + 1) % steps.size); s.lastIssued = s.tickCount }
        val here = p.location
        s.activity = "Custom task: step ${i + 1} of ${steps.size}: ${st.text()}"
        when (st.kind) {
            "walk" -> { if (here.getDistance(Location(st.x, st.y, here.z)) > 2.0) IdleEngine.approach(s, Location(st.x, st.y, st.z), 1) else advance() }
            "scenery", "useScenery" -> {
                val sc = RegionManager.getObject(st.x, st.y, st.z, st.id, null)
                if (sc == null) { advance(); return WorkResult.CONTINUE }
                if (here.z != st.z || here.getDistance(sc.location) > 2.5) { IdleEngine.approach(s, sc.location, 2); return WorkResult.CONTINUE }
                if (st.kind == "useScenery") {
                    val it = p.inventory.getItem(core.game.node.item.Item(st.item))
                    if (it != null) InteractionListeners.run(it, sc, IntType.SCENERY, p)
                } else { val ok = interact(s, sc, st.opt.lowercase()); if (System.getProperty("idlescape.autotest") != null) println("[Custom] ${st.opt} on ${sc.id} ${sc.name} at ${sc.location}: $ok busy=${isBusy(p)} axe=${p.inventory.contains(1351,1)}") }
                advance()
            }
            "npc", "useNpc" -> {
                val npc: NPC? = nearestNpc(s, 30) { it.id == st.id && it.isActive }
                if (npc == null) { advance(); return WorkResult.CONTINUE }
                if (npc.location.z != here.z || npc.location.getDistance(here) > 3.0) { IdleEngine.approach(s, npc.location, 2); return WorkResult.CONTINUE }
                if (st.kind == "useNpc") {
                    val it = p.inventory.getItem(core.game.node.item.Item(st.item))
                    if (it != null) InteractionListeners.run(it, npc, IntType.NPC, p)
                } else {
                    val opt = npc.interaction.options.firstOrNull { it != null && it.name.equals(st.opt, true) }
                    if (st.opt.equals("talk-to", true) && p.dialogueInterpreter.open(npc.id, npc)) { } else if (opt != null) interact(s, npc, st.opt.lowercase())
                }
                advance()
            }
            "ground" -> {
                val gi = GroundItemManager.get(st.id, Location(st.x, st.y, st.z), p)
                if (gi == null) { advance(); return WorkResult.CONTINUE }
                if (here.z != st.z || here.getDistance(gi.location) > 1.5) { IdleEngine.approach(s, gi.location, 1); return WorkResult.CONTINUE }
                gi.interaction?.handle(p, gi.interaction[2])
                advance()
            }
            else -> advance()
        }
        return WorkResult.CONTINUE
    }
}
