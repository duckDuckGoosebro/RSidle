package content.global.idle

import core.game.bots.AIPlayer
import core.game.node.entity.player.Player
import core.game.node.item.Item
import core.game.world.map.Location
import core.game.world.map.Region
import core.game.world.map.RegionManager
import java.util.Random

/**
 * The Order of the Cabbage (an event, switched on in the NPC tab): more than a hundred followers of Brassica Prime, the cabbage god,
 * wander the Falador cabbage fields in their green robes, pick cabbages and sing the praises of the leaf.
 */
object IdleCult {
    private val rnd = Random()
    const val COUNT = 120
    private val members = ArrayList<AIPlayer>()
    private val next = HashMap<String, Int>()
    private var center = Location(3052, 3296, 0)
    private var cabbages: List<core.game.node.scenery.Scenery> = emptyList()

    // the outfit of the Order: a green mask, and the green dragonhide of the Brassican faithful
    private val OUTFIT = intArrayOf(1053, 1135, 1099, 1065)

    private val SHOUTS = listOf(
        "All hail Brassica Prime!", "Kah bah gee!", "Praise the leaf!", "Cabbage is life.", "Join the Order of the Cabbage!",
        "The cabbage god sees all.", "Brassica Prime provides.", "Every leaf is sacred.", "One more cabbage for the Prime!", "Have you heard the good word of the cabbage?",
        "Layer upon layer, we grow.", "Blessed be the crisp and the green.", "Fear not the coleslaw, brother.", "A sacred cabbage waits for the devout.",
        "The Brassican way is the only way.", "Enlightenment is a round green thing.", "Green is the colour of the faithful.", "Our god returned, and so did the cabbage.",
        "Pick with reverence!", "Whoever picks a hundred, finds peace.", "The Order grows!", "I pledge my leaves to Brassica Prime."
    )
    private val TALKS = listOf(
        listOf("Brother, how many cabbages today?", "Forty and one. The Prime is pleased.", "Praise the leaf!"),
        listOf("Did you hear? A sacred cabbage was seen near Falador.", "Truly? Then the harvest is blessed.", "Kah bah gee!"),
        listOf("My cabbage robes itch.", "That is the Prime testing your faith.", "I shall endure."),
        listOf("Are you new to the Order?", "I came for the cabbages and stayed for the faith.", "Welcome, sibling of the leaf."),
        listOf("Who is your favourite follower of the Prime?", "The Brassican mages, of course.", "Wise choice. They wear it best.")
    )

    private val FIRST = listOf("Cabbager", "Brassican", "Leaf", "Kale", "Savoy", "Greenhood", "Crisp", "Headsman")

    val active get() = members.isNotEmpty()
    fun membersForTest(): List<AIPlayer> = members

    fun set(on: Boolean) {
        if (on && members.isEmpty()) spawn()
        else if (!on && members.isNotEmpty()) clear()
    }

    private fun findField() {
        try {
            val found = ArrayList<core.game.node.scenery.Scenery>()
            for (rx in 46..48) for (ry in 49..52) {
                val reg = RegionManager.forId((rx shl 8) or ry)
                try { Region.load(reg) } catch (e: Throwable) { continue }
                for (o in reg.assembleObjectList(0)) if (o.isActive && o.name.equals("Cabbage", true) && o.location.getDistance(center) < 80) found.add(o)
            }
            if (found.isNotEmpty()) {
                cabbages = found
                center = Location(found.sumOf { it.location.x } / found.size, found.sumOf { it.location.y } / found.size, 0)
            }
        } catch (e: Exception) { e.printStackTrace() }
    }

    private fun spawn() {
        findField()
        for (i in 0 until COUNT) {
            val name = FIRST[rnd.nextInt(FIRST.size)] + (100 + i)
            val b = AIPlayer.createNamed(if (name.length <= 12) name else name.take(12), Location(center.x + rnd.nextInt(13) - 6, center.y + rnd.nextInt(13) - 6, 0))
            b.setAttribute("tutorial:complete", true)
            dress(b)
            members.add(b); next[b.name] = rnd.nextInt(30)
        }
        println("[Cult] the Order of the Cabbage: ${members.size} followers at $center (${cabbages.size} cabbage plants found)")
    }

    private fun dress(b: Player) {
        for (id in OUTFIT) try {
            if (b.equipment.containsAtLeastOneItem(id)) continue
            val slot = Item(id).definition.getConfiguration(core.game.system.config.ItemConfigParser.EQUIP_SLOT, -1)
            if (slot >= 0) b.equipment.replace(Item(id, 1), slot)
        } catch (e: Exception) { e.printStackTrace() }
        b.equipment.refresh(); b.appearance.sync()
    }

    private fun clear() {
        for (b in members) { try { AIPlayer.deregister(b.uid) } catch (e: Exception) { } }
        members.clear(); next.clear()
    }

    private fun pick(b: Player) {
        val sc = cabbages.filter { it.isActive && it.location.getDistance(b.location) < 12 }.randomOrNull() ?: return
        try {
            b.faceLocation(sc.location)
            content.global.handlers.scenery.FieldPickingPlugin().handle(b, sc, "pick")
        } catch (e: Exception) { }
    }

    fun tick(tickNo: Int) {
        if (members.isEmpty()) return
        for (b in members) {
            if (!b.isActive) continue
            if ((next[b.name] ?: 0) > tickNo) continue
            next[b.name] = tickNo + 6 + rnd.nextInt(24)
            if (!b.equipment.containsAtLeastOneItem(OUTFIT[1])) dress(b)         // the outfit is put on again if a login or default look took it off
            if (b.inventory.isFull) b.inventory.clear()      // the faithful give their cabbages to the god
            val r = rnd.nextInt(100)
            when {
                r < 45 -> { val l = Location(center.x + rnd.nextInt(25) - 12, center.y + rnd.nextInt(25) - 12, 0); core.game.world.map.path.Pathfinder.find(b, l).walk(b) }
                r < 80 -> pick(b)
                r < 92 -> b.sendChat(SHOUTS[rnd.nextInt(SHOUTS.size)])
                else -> {
                    // two followers talk: the nearest neighbour answers
                    val mate = members.filter { it !== b && it.location.getDistance(b.location) < 6 }.randomOrNull()
                    val t = TALKS[rnd.nextInt(TALKS.size)]
                    b.sendChat(t[0])
                    if (mate != null) {
                        next[mate.name] = tickNo + 14
                        core.game.world.GameWorld.Pulser.submit(object : core.game.system.task.Pulse(3) {
                            var n = 0
                            override fun pulse(): Boolean { when (n++) { 0 -> mate.sendChat(t[1]); 1 -> { b.sendChat(t[2]); return true } }; return false }
                        })
                    }
                }
            }
        }
    }
}
