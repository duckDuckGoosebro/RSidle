package content.global.idle

import core.game.node.entity.player.Player
import core.game.node.entity.skill.Skills
import core.game.world.map.Location
import core.game.world.repository.Repository

/**
 * Auto progression (toggle, on the owner): when a character's levels allow better gear and the account can pay for it, the character
 * stops, walks to the Grand Exchange, buys every upgrade (a better weapon, armour, axe, pickaxe), and goes back to what it was doing.
 * The next restock at the bank puts the new gear on.
 */
object IdleProgress {
    fun on(owner: Player) = owner.getAttribute("idle:autoprog", false)

    private fun owns(who: Player, owner: Player, id: Int): Boolean =
        who.equipment.containsAtLeastOneItem(id) || who.inventory.contains(id, 1) || IdleBots.bankFor(who).contains(id, 1) ||
            owner.equipment.containsAtLeastOneItem(id) || owner.inventory.contains(id, 1)

    private fun upgrade(who: Player, owner: Player, list: List<Pair<Int, Int>>, skill: Int, out: MutableList<Int>) {
        val lvl = who.skills.getStaticLevel(skill)
        val pick = list.filter { it.second <= lvl }.maxByOrNull { it.second } ?: return
        if (pick.second < 5) return                       // bronze and iron are not worth a trip
        val have = list.filter { owns(who, owner, it.first) }.maxOfOrNull { it.second } ?: 0
        if (pick.second > have) out.add(pick.first)
    }

    /** What would make [who] better right now: the best weapon, armour and tools its levels allow, when it has none that good. */
    fun wanted(who: Player, owner: Player): List<Int> {
        val out = ArrayList<Int>()
        upgrade(who, owner, IdleGear.SCIMITARS, Skills.ATTACK, out)
        for (l in listOf(IdleGear.HELMS, IdleGear.BODIES, IdleGear.LEGS, IdleGear.SHIELDS)) upgrade(who, owner, l, Skills.DEFENCE, out)
        upgrade(who, owner, IdleGear.AXES, Skills.WOODCUTTING, out)
        upgrade(who, owner, IdleGear.PICKS, Skills.MINING, out)
        return out
    }

    private val busy = HashSet<String>()

    private fun tripFor(prev: IdleTask?, ids: List<Int>) =
        IdleTask(-7, IdleCategory.TRAVEL, "Progress", "Gear upgrade at the Grand Exchange", -1, 1, listOf(IdleGE.LOCATION), UpgradeBehaviour(prev, ids), deposit = false)

    /** Called from the world tick. */
    fun tick(tickNo: Int) {
        if (tickNo % 300 != 0) return
        for (owner in Repository.players.filter { it.isActive && !it.isArtificial && on(it) }) {
            val who = ArrayList<Player>()
            who.add(owner)
            IdleBots.partyOrNull(owner)?.let { pt -> who.addAll(pt.recs.mapNotNull { pt.live[it] }) }
            for (c in who) {
                if (c.name in busy || !c.isActive) continue
                if (IdleEngine.active(c)?.task?.name == "Gear upgrade at the Grand Exchange") continue
                val ids = wanted(c, owner).filter { IdleGE.canAfford(owner, it, 1) }
                if (ids.isEmpty()) continue
                // all of it or nothing: the trip is only made when the whole list can be paid
                if (IdleGE.coinsOf(owner) < ids.sumOf { IdleGE.buyPrice(it).toLong() } + 2000) continue
                val prev = IdleEngine.active(c)?.task
                busy.add(c.name)
                IdleEngine.start(c, tripFor(prev, ids), 0, quiet = true, noBank = true)
                idleNotice(owner, "${c.username} has the levels for better gear: off to the Grand Exchange to buy it.")
            }
        }
    }

    fun done(who: Player) { busy.remove(who.name) }
}

class UpgradeBehaviour(private val prev: IdleTask?, private val ids: List<Int>) : IdleBehaviour {
    override val selfPaced get() = true
    override fun work(s: IdleSession): WorkResult {
        val p = s.player
        val owner = IdleBots.ownerOf(p) ?: p
        if (p.location.z != 0 || p.location.getDistance(IdleGE.LOCATION) > 8.0) { s.activity = "Walking to the Grand Exchange to buy better gear"; IdleEngine.approach(s, IdleGE.LOCATION, 4); return WorkResult.CONTINUE }
        s.activity = "Buying better gear at the Grand Exchange"
        val bought = ArrayList<String>()
        for (id in ids) if (IdleGE.canAfford(owner, id, 1) && IdleGE.buy(owner, id, 1) == null) bought.add(core.api.getItemName(id))
        if (bought.isNotEmpty()) idleNotice(owner, "${p.username} bought: ${bought.joinToString()}.")
        IdleProgress.done(p)
        IdleEngine.stop(p, null)
        if (prev != null) IdleEngine.start(p, prev, -1, quiet = true)           // back to idling
        return WorkResult.FINISHED
    }
}
