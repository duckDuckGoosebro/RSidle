package content.global.idle

import content.global.skill.slayer.Master
import core.game.node.entity.combat.ImpactHandler.HitsplatType
import core.game.node.entity.npc.NPC
import core.game.node.entity.player.Player
import core.game.world.map.Location
import core.game.world.map.path.Pathfinder
import core.game.world.repository.Repository
import java.util.Random

/**
 * The Falador Massacre (an event, on while the living NPCs are on). In RuneScape lore it happened on 6 June 2006 in World 111: a glitch
 * let the player Durial321 kill everyone in Falador Park, and the dead lost everything they carried. Here, now and then, Durial321 appears in
 * Falador Park and marches on the town. Everybody in town has a few seconds: they run to the bank and deposit everything, then Durial321
 * reaches them, they die, and they wake up at their spawn point with nothing lost.
 */
object IdleMassacre {
    private val rnd = Random()
    private val BANK = Location(2946, 3368, 0)                       // the Falador west bank
    private val PARK = Location(2998, 3380, 0)                      // Falador Park, where the real massacre began
    private val ROUTE = listOf(Location(2985, 3378, 0), Location(2970, 3376, 0), Location(2958, 3372, 0), Location(2948, 3369, 0))
    private const val X0 = 2925; private const val X1 = 3015; private const val Y0 = 3355; private const val Y1 = 3400   // the town

    private class Victim(val p: Player, var phase: Int = 0, var since: Int = 0)
    private var duradel: NPC? = null
    private var victims = ArrayList<Victim>()
    private var leg = 0
    private var startedAt = 0
    private var lastEnd = -100000
    var running = false

    private fun inTown(l: Location) = l.z == 0 && l.x in X0..X1 && l.y in Y0..Y1

    /** Random start: about once an hour of game time, never twice within half an hour. */
    fun tick(tickNo: Int) {
        if (running) { run(tickNo); return }
        if (tickNo % 100 == 0 && tickNo - lastEnd > 3000 && rnd.nextInt(60) == 0) start(tickNo)
    }

    fun start(tickNo: Int): Boolean {
        if (running) return false
        val who = Repository.players.filter { it.isActive && inTown(it.location) }
        if (who.isEmpty()) return false          // nobody in Falador: no massacre
        running = true; startedAt = tickNo; leg = 0
        victims = ArrayList(who.map { Victim(it) })
        try {
            val n = NPC.create(Master.DURADEL.npc, PARK)
            n.isWalks = false; n.init(); n.name = "Durial321"; duradel = n
            n.sendChat("Free party at Falador Park!")
        } catch (e: Exception) { e.printStackTrace() }
        for (p in Repository.players.filter { it.isActive && !it.isArtificial }) {
            core.api.sendMessage(p, "<col=ff0000>Durial321 has turned up in Falador Park!</col> It is World 111 all over again: get to the bank NOW.")
            idleNotice(p, "THE FALADOR MASSACRE: Durial321 is loose in Falador Park (6 June 2006, World 111). Run to the bank and deposit everything!")
        }
        // everyone in town is told to run to the bank
        for (v in victims) { if (IdleEngine.active(v.p) != null) IdleEngine.stop(v.p, null); v.p.walkingQueue.reset(); v.p.pulseManager.clear() }
        return true
    }

    /** Walks toward [dest] in hops of at most 20 tiles (the pathfinder refuses longer ones). */
    private fun hop(p: core.game.node.entity.Entity, dest: Location) {
        val d = p.location.getDistance(dest)
        val to = if (d <= 20.0) dest else Location(p.location.x + ((dest.x - p.location.x) * 20.0 / d).toInt(), p.location.y + ((dest.y - p.location.y) * 20.0 / d).toInt(), dest.z)
        Pathfinder.find(p, to).walk(p)
    }

    private fun bankOf(p: Player) = if (p.isArtificial) IdleBots.bankFor(p) else p.bank

    private fun depositAll(p: Player) {
        try {
            val bank = bankOf(p)
            for (it in p.inventory.toArray()) if (it != null) bank.add(it)
            p.inventory.clear(); p.inventory.refresh()
            for (it in p.equipment.toArray()) if (it != null) bank.add(it)
            p.equipment.clear(); p.equipment.refresh(); p.appearance.sync()
            bank.refresh()
        } catch (e: Exception) { e.printStackTrace() }
    }

    private fun run(tickNo: Int) {
        val d = duradel
        val t = tickNo - startedAt
        // Durial321 marches from the park to the bank
        if (d != null && d.isActive) {
            if (leg < ROUTE.size) {
                val target = ROUTE[leg]
                if (d.location.getDistance(target) < 3.0) leg++
                else if (!d.walkingQueue.isMoving) hop(d, target)
            }
            if (t % 12 == 0) d.sendChat(listOf("Everyone is invited to the party!", "Nobody leaves World 111!", "666!", "Stand still, it will be quick.", "Cursed You says hi!")[rnd.nextInt(5)])
        }
        for (v in victims) {
            val p = v.p
            if (!p.isActive || p.skills.lifepoints <= 0) { v.phase = 3; continue }
            when (v.phase) {
                0 -> {      // to the bank, quickly
                    if (p.location.getDistance(BANK) > 3.0 && t < 40) { if (!p.walkingQueue.isMoving && t % 3 == 0) { hop(p, BANK) } }
                    else { depositAll(p); v.phase = 1; v.since = t; core.api.sendMessage(p, "You deposit everything in the bank. Durial321 is coming...") }
                }
                1 -> {      // waits for Duradel (or for the time to run out)
                    val close = d != null && d.location.getDistance(p.location) < 9.0
                    if (close || t - v.since > 40 || t > 140) {
                        p.sendChat("Aaaargh!")
                        try { p.impactHandler.manualHit(d ?: p, p.skills.lifepoints, HitsplatType.NORMAL) } catch (e: Exception) { p.skills.lifepoints = 0 }
                        v.phase = 2; v.since = t
                    }
                }
                2 -> { if (t - v.since > 12) v.phase = 3 }
            }
        }
        // over: Duradel has left town and nobody is left to kill
        val end = (leg >= ROUTE.size && victims.all { it.phase >= 2 }) || t > 260
        if (end) {
            for (v in victims) if (v.phase < 2 && v.p.isActive) { try { v.p.impactHandler.manualHit(d ?: v.p, v.p.skills.lifepoints, HitsplatType.NORMAL) } catch (e: Exception) { } }
            try { duradel?.clear() } catch (e: Exception) { }
            duradel = null; victims.clear(); running = false; lastEnd = tickNo
            for (p in Repository.players.filter { it.isActive && !it.isArtificial }) idleNotice(p, "Durial321 has gone. The fallen woke at their spawn point with everything they banked.")
        }
    }
}
