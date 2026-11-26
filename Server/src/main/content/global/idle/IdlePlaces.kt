package content.global.idle

import core.game.node.entity.player.Player
import core.game.world.map.Location

/** Places you can send a character to from the Travel tab ("go everywhere"). */
object IdlePlaces {
    /** Banks (F2P): the Banks tab walks you to one of these. */
    val banks: List<Pair<String, Location>> = listOf(
        "Lumbridge Castle bank (top floor)" to Location(3208, 3221, 2),
        "Draynor Village bank" to Location(3092, 3243, 0),
        "Al Kharid bank" to Location(3269, 3167, 0),
        "Varrock west bank" to Location(3185, 3436, 0),
        "Varrock east bank" to Location(3253, 3420, 0),
        "Grand Exchange (Varrock)" to Location(3165, 3487, 0),
        "Edgeville bank" to Location(3094, 3491, 0),
        "Falador west bank" to Location(2946, 3368, 0),
        "Falador east bank" to Location(3013, 3355, 0)
    )

    /** Every free-to-play area worth walking to. */
    val all: List<Pair<String, Location>> = listOf(
        "Lumbridge (home)" to Location(3222, 3218, 0),
        "Lumbridge Swamp" to Location(3230, 3148, 0),
        "Lumbridge cows" to Location(3258, 3270, 0),
        "Lumbridge chickens" to Location(3233, 3295, 0),
        "Lumbridge goblins" to Location(3250, 3240, 0),
        "Draynor Village" to Location(3093, 3244, 0),
        "Draynor fishing spots" to Location(3087, 3228, 0),
        "Draynor Manor" to Location(3109, 3330, 0),
        "Wizards' Tower" to Location(3109, 3162, 0),
        "Port Sarim" to Location(3023, 3208, 0),
        "Rimmington" to Location(2957, 3214, 0),
        "Falador" to Location(2965, 3380, 0),
        "Falador mine (underground)" to Location(3040, 9738, 0),
        "Barbarian Village" to Location(3082, 3420, 0),
        "Edgeville" to Location(3094, 3491, 0),
        "Edgeville Dungeon" to Location(3097, 9868, 0),
        "Varrock" to Location(3213, 3428, 0),
        "Varrock south-east mine" to Location(3285, 3366, 0),
        "Varrock sewers / Moss giants" to Location(3158, 9904, 0),
        "Grand Exchange" to Location(3165, 3487, 0),
        "Al Kharid" to Location(3293, 3174, 0),
        "Al Kharid mine" to Location(3299, 3300, 0)
    )
}

/** Run to a place and stop there. */
object IdleTravel {
    fun go(target: Player, name: String, loc: Location, openExchange: Boolean = false, openShop: Int = 0) {
        val task = IdleTask(
            id = 0, category = IdleCategory.TRAVEL, group = "Travel", name = "Go to $name",
            skill = -1, level = 0, hubs = listOf(loc), behaviour = TravelTrip(name, openExchange, openShop), deposit = false
        )
        IdleEngine.start(target, task)
    }
}

class TravelTrip(private val label: String, private val openExchange: Boolean = false, private val openShop: Int = 0) : IdleBehaviour {
    override fun work(s: IdleSession): WorkResult {
        val p = s.player
        IdleEngine.stop(p, null)
        IdleBots.ownerOf(p)?.let { IdleBots.remember(it, p, null, 0) }
        idleNotice(p, "You arrive: $label.")
        if (openExchange) IdleBots.viewerFor(p)?.let { content.global.handlers.iface.ge.StockMarket.openFor(it) }      // the real Grand Exchange window, as if you had clicked Exchange
        else if (openShop > 0) { if (!p.isArtificial) core.game.shops.Shops.openId(p, openShop) }
        else IdleHere.offer(p, label)
        return WorkResult.FINISHED
    }
}

/** After a trip from the Travel tab: what can be done right here with what is already in the inventory (no bank trip first). */
object IdleHere {
    fun nearby(p: Player): List<Pair<IdleTask, Int>> {
        val out = ArrayList<Pair<IdleTask, Int>>()
        val here = p.location
        for (t in IdleCatalog.tasks) {
            if (t.autoGroup != null || t.hubs.isEmpty()) continue
            if (t.category != IdleCategory.SKILLING && t.category != IdleCategory.COMBAT) continue
            val k = t.hubs.indexOfFirst { it.z == here.z && it.getDistance(here) <= 22.0 }
            if (k < 0) continue
            if (t.blockedReasonNoBank(p) != null) continue
            if (!t.hasInputsReady(p) && t.inputs.isNotEmpty()) continue
            out.add(t to k)
        }
        // a few of every kind of activity (the two with the highest level first), not just the first alphabetically
        return out.groupBy { it.first.group }.toSortedMap().values.flatMap { g -> g.sortedByDescending { it.first.level }.take(2) }.take(12)
    }

    fun offer(p: Player, label: String) {
        val v = IdleBots.viewerFor(p) ?: return
        val list = nearby(p)
        if (list.isEmpty()) return
        idleRaw(v, "${IDLE_MSG}H|$label")
        for (o in list) idleRaw(v, "${IDLE_MSG}h|${o.first.id}|${o.second}|${o.first.group}: ${o.first.name}".replace("^", ""))
    }

    /** The picked task starts at once, from where the character stands. */
    fun start(p: Player, id: Int, hub: Int) {
        val t = IdleCatalog.tasks.firstOrNull { it.id == id } ?: return
        IdleEngine.start(p, t, hub, quiet = false, noBank = true)
    }
}
