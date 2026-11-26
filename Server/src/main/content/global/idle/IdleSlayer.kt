package content.global.idle

import content.global.skill.slayer.Master
import content.global.skill.slayer.SlayerManager
import content.global.skill.slayer.Tasks
import core.game.node.entity.npc.NPC
import core.game.node.entity.player.Player
import core.game.world.map.Location
import core.game.world.map.RegionManager
import java.util.concurrent.ConcurrentHashMap

/**
 * Slayer in the idle menu: the Slayer masters stand in the Blue Moon Inn in Varrock. The idle task "Slayer task" walks
 * there, takes the best task the character may have (only monsters with a place that can be walked to), walks to the
 * monsters and kills them until the task is done, then goes back for the next one.
 */
object IdleSlayer {
    val INN = Location(3222, 3397, 0)                 // the Blue Moon Inn, ground floor
    private val MASTERS = listOf(Master.TURAEL, Master.MAZCHNA, Master.VANNAKA, Master.CHAELDAR, Master.SUMONA, Master.DURADEL)
    private val spawned = ArrayList<NPC>()
    private val hubCache = ConcurrentHashMap<Tasks, List<Location>>()

    /** The masters stand in the pub (called once at start-up). */
    fun spawnMasters() {
        if (spawned.isNotEmpty()) return
        precompute()
        val spots = listOf(Location(3219, 3397, 0), Location(3221, 3398, 0), Location(3223, 3397, 0), Location(3225, 3398, 0), Location(3220, 3395, 0), Location(3224, 3395, 0))
        for ((i, m) in MASTERS.withIndex()) {
            try {
                val spot = spots[i]
                val n = NPC.create(m.npc, spot)
                n.isWalks = false
                n.init()
                spawned.add(n)
            } catch (e: Exception) { e.printStackTrace() }
        }
        println("[Slayer] ${spawned.size} Slayer masters in the Blue Moon Inn")
    }

    @Volatile var ready = false

    /** Works out, in the background, where each task's monsters can be walked to (never block the game thread on a route). */
    fun precompute() {
        Thread {
            try {
                Thread.sleep(15000)
                for (t in Tasks.values()) {
                    val all = IdleHubs.forNpcIds(t.ids.toList(), 12)
                    val usable = IdleHubs.usable(all).filter { it.z == 0 && it !in IdleHubs.blocked }
                    val ok = ArrayList<Location>()
                    for (h in usable.sortedBy { it.getDistance(INN) }.take(3)) {
                        val route = try { IdlePathing.planAsync(INN, h).get(30, java.util.concurrent.TimeUnit.SECONDS) } catch (e: Exception) { null }
                        if (route != null) ok.add(h)
                    }
                    hubCache[t] = ok
                }
                ready = true
                println("[Slayer] ${hubCache.count { it.value.isNotEmpty() }} of ${Tasks.values().size} tasks have a place that can be walked to")
            } catch (e: Exception) { e.printStackTrace() }
        }.also { it.isDaemon = true }.start()
    }

    fun hubsOf(t: Tasks): List<Location> = hubCache[t] ?: emptyList()

    fun bestMaster(p: Player): Master {
        return MASTERS.filter { it.hasRequirements(p) }.lastOrNull() ?: Master.TURAEL
    }

    /** Takes a new task whose monsters have at least one reachable place; true when the character now has one. */
    fun assign(p: Player): Boolean {
        if (!ready) return false
        val sm = SlayerManager.getInstance(p)
        val m = bestMaster(p)
        for (k in 1..40) {
            sm.generate(m)
            val t = sm.task
            if (t != null && sm.hasTask() && hubsOf(t).isNotEmpty()) return true
            sm.clear()
        }
        return false
    }

    // the gear a task needs: any ONE of the listed items (worn, or carried for the ones that are used on the monster)
    private val GEAR: Map<String, List<Int>> = mapOf(
        "BANSHEE" to listOf(4166, 8901), "ABERRANT" to listOf(4168, 8901), "BASILISK" to listOf(4156), "COCKATRICE" to listOf(4156),
        "DUST_DEVIL" to listOf(4164, 8901), "CAVE_HORROR" to listOf(8923), "GARGOYLE" to listOf(4162), "ROCK_SLUG" to listOf(4161),
        "DESERT_LIZARD" to listOf(6696), "WALL_BEAST" to listOf(4551), "KILLERWATT" to listOf(7159), "MOGRE" to listOf(6664),
        "TUROTH" to listOf(4158), "KURASK" to listOf(4158)
    )
    private val WORN = setOf(4166, 8901, 4168, 4156, 4164, 8923, 4551, 7159, 4158)

    /** The toggle in the Bots tab: buy and use the Slayer equipment a task needs. */
    fun gearOn(p: Player): Boolean = (IdleBots.ownerOf(p) ?: p).getAttribute("idle:slayergear", true)

    /** Makes sure the character has the task's equipment (bought at the exchange when it is not in the bank). True when it is ready. */
    fun ensureGear(s: IdleSession, task: Tasks): Boolean {
        val p = s.player
        if (!gearOn(p)) return true
        val need = GEAR.entries.firstOrNull { task.name.contains(it.key) }?.value ?: return true
        if (need.any { p.equipment.containsAtLeastOneItem(it) || p.inventory.contains(it, 1) && it !in WORN }) return true
        val owner = IdleBots.ownerOf(p) ?: p
        val bank = IdleBots.bankFor(p)
        val id = need.first()
        if (!bank.contains(id, 1)) {
            if (!IdleGE.canAfford(owner, id, 1)) { s.activity = "Slayer: cannot afford the ${core.api.getItemName(id).lowercase()}"; return true }
            IdleGE.buy(owner, id, 1)
            s.activity = "Slayer: bought the ${core.api.getItemName(id).lowercase()} at the exchange"
        }
        if (bank.remove(core.game.node.item.Item(id, 1))) p.inventory.add(core.game.node.item.Item(id, 1))
        if (id in WORN) p.inventory.getItem(core.game.node.item.Item(id))?.let {
            core.game.interaction.InteractionListeners.run(id, core.game.interaction.IntType.ITEM, if (it.definition.hasAction("wield")) "wield" else "wear", p, it)
        }
        p.inventory.refresh(); bank.refresh()
        return true
    }

    fun currentText(p: Player): String {
        val sm = SlayerManager.getInstance(p)
        return if (sm.hasTask()) "${sm.amount} x ${sm.taskName}" else "no task: see a Slayer master (Blue Moon Inn, Varrock)"
    }
}

class SlayerTaskBehaviour : IdleBehaviour {
    override val selfPaced get() = true

    override fun work(s: IdleSession): WorkResult {
        val p = s.player
        val sm = SlayerManager.getInstance(p)
        if (!sm.hasTask()) {
            // to the masters in the Blue Moon Inn, for the next task
            if (!IdleEngine.approach(s, IdleSlayer.INN, 4)) { s.activity = "Walking to the Slayer masters (Blue Moon Inn, Varrock)"; return WorkResult.CONTINUE }
            s.activity = "Asking the Slayer master for a task"
            if (!IdleSlayer.ready) { s.activity = "Slayer: working out where the monsters are"; return WorkResult.CONTINUE }
            return if (IdleSlayer.assign(p)) WorkResult.CONTINUE else WorkResult.NO_TARGET
        }
        val task = sm.task ?: return WorkResult.CONTINUE
        val ids = task.ids.toSet()
        val where = "${sm.amount} x ${sm.taskName}"
        val target = nearestNpc(s, 25) { it.id in ids && it.isActive && !it.inCombat() && it.skills.lifepoints > 0 }
        if (target == null) {
            val hub = IdleSlayer.hubsOf(task).minByOrNull { it.getDistance(p.location) }
            if (hub == null) { sm.clear(); return WorkResult.CONTINUE }
            s.activity = "Slayer task: $where: walking to them"
            IdleEngine.approach(s, hub, 5)
            return WorkResult.CONTINUE
        }
        IdleSlayer.ensureGear(s, task)
        s.activity = "Slayer task: killing $where"
        if (!p.inCombat() && !p.properties.combatPulse.isAttacking && s.tickCount - s.lastIssued >= 3) {
            s.lastIssued = s.tickCount
            p.attack(target)
        }
        return WorkResult.CONTINUE
    }
}
