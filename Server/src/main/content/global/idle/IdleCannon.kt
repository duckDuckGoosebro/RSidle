package content.global.idle

import content.region.kandarin.quest.dwarfcannon.dmc.DMCHandler
import content.region.kandarin.quest.dwarfcannon.dmc.DwarfMultiCannonPlugin
import core.api.getItemName
import core.game.node.entity.combat.equipment.WeaponInterface
import core.game.node.entity.player.Player
import core.game.node.entity.skill.Skills
import core.game.node.item.Item
import core.game.system.task.Pulse
import core.game.world.map.Location

/** The Dwarf multicannon in the idle menu: buying it, making its cannonballs, and killing monsters with it. */
object IdleCannon {
    val PARTS = intArrayOf(6, 8, 10, 12)              // base, stand, barrels, furnace
    const val BALL = 2
    const val MOULD = 4
    const val STEEL_BAR = 2353
    val NULODION = Location(3013, 3452, 0)
    const val PRICE = 750_000

    /**
     * Where to cannon. Level spots give the most Ranged experience for the monster's strength, money spots drop the best loot.
     * (name of the monster in the catalog, what it is good for)
     */
    val SPOTS = listOf(
        "Scorpion" to "level", "Al-Kharid warrior" to "level", "Barbarian" to "level", "Hobgoblin" to "level",
        "Skeleton" to "level", "Zombie" to "level", "Black knight" to "level", "Ice warrior" to "level",
        "Hill Giant" to "money", "Dark wizard" to "money", "Lesser demon" to "money", "Guard" to "money"
    )

    fun hasParts(p: Player, owner: Player = p) = PARTS.all { p.inventory.contains(it, 1) || owner.bank.contains(it, 1) }

    fun handlerOf(p: Player): DMCHandler? = p.getAttribute<DMCHandler?>("dmc", null)
}

/** The steel bar to cannonballs at a furnace (the same steps as using a steel bar with the ammo mould on a furnace, four balls a bar). */
class CannonballPulse(private val p: Player, private var bars: Int) : Pulse(1, p) {
    private var tick = 0
    override fun pulse(): Boolean {
        when (tick++) {
            0 -> { core.api.sendMessage(p, "You heat the steel bar into a liquid state."); core.api.animate(p, 3243) }
            3 -> { core.api.sendMessage(p, "You pour the molten metal into your cannonball mould."); core.api.animate(p, 827) }
            4 -> core.api.sendMessage(p, "The molten metal cools slowly to form 4 cannonballs.")
            7 -> {
                if (p.inventory.remove(Item(IdleCannon.STEEL_BAR, 1))) {
                    p.inventory.add(Item(IdleCannon.BALL, 4))
                    core.api.rewardXP(p, Skills.SMITHING, 25.6)
                }
                core.api.animate(p, 827)
            }
            10 -> { if (--bars <= 0 || !p.inventory.contains(IdleCannon.STEEL_BAR, 1)) return true; tick = 0 }
        }
        return false
    }
}

/** Buy the cannon from Nulodion (750,000 gp). The quest has to be done. */
class BuyCannonBehaviour : IdleBehaviour {
    override val usesDialogue get() = true
    override val selfPaced get() = true
    private val prefer = listOf("take a cannon", "I'll take a cannon", "Yes", "sell a cannon", "How much")

    override fun work(s: IdleSession): WorkResult {
        val p = s.player
        if (IdleCannon.PARTS.all { p.inventory.contains(it, 1) }) {
            IdleEngine.stop(p, "you have a Dwarf cannon now")
            return WorkResult.FINISHED
        }
        if (IdleDialogue.drive(s, prefer)) return WorkResult.CONTINUE
        if (p.walkingQueue.isMoving) return WorkResult.CONTINUE
        if (p.inventory.getAmount(995) < IdleCannon.PRICE) {
            IdleEngine.stop(p, "the cannon costs ${"%,d".format(IdleCannon.PRICE)} gp")
            return WorkResult.FINISHED
        }
        QuestCtx(s).talk("Nulodion", IdleCannon.NULODION)
        return WorkResult.CONTINUE
    }
}

/**
 * Kill monsters with the cannon: set it up where the monsters are, load it, keep it firing and loaded, and fight what comes
 * at the character as well (like a player does). The cannon is taken down again when the task ends or before it decays.
 */
class CannonCombat(names: List<String>, loot: IntArray) : IdleBehaviour {
    private val inner = CombatBehaviour(names, WeaponInterface.STYLE_ACCURATE, loot, true)

    override fun onArrive(s: IdleSession) { inner.onArrive(s) }
    override fun onBanked(s: IdleSession) { inner.onBanked(s) }

    override fun onStop(s: IdleSession) {
        // pick the cannon up again (parts and unused balls go back to the inventory)
        val h = IdleCannon.handlerOf(s.player) ?: return
        try { if (h.cannon != null && h.cannon.isActive) h.clear(true) else s.player.removeAttribute("dmc") } catch (e: Exception) { s.player.removeAttribute("dmc") }
        inner.onStop(s)
    }

    override fun work(s: IdleSession): WorkResult {
        val p = s.player
        var h = IdleCannon.handlerOf(p)
        val broken = h != null && (h.cannon == null || !h.cannon.isActive)
        if (broken) { p.removeAttribute("dmc"); h = null }
        val failed = p.getAttribute("idle:cannon-fail", 0)
        if (h == null) {
            if (failed < 3) {
                if (!IdleCannon.PARTS.all { p.inventory.contains(it, 1) }) { s.activity = "Cannon: fetching the cannon parts"; return WorkResult.NEED_BANK }
                if (!p.inventory.contains(IdleCannon.BALL, 1)) { s.activity = "Cannon: out of cannonballs, going to the bank"; return WorkResult.NEED_BANK }
                if (isBusy(p) || p.inCombat() || p.locks.isInteractionLocked) return inner.work(s)
                if (s.tickCount - s.lastIssued < 12) return WorkResult.CONTINUE
                s.lastIssued = s.tickCount
                s.activity = "Cannon: setting it up"
                DMCHandler.construct(p)
                if (p.getAttribute<DMCHandler?>("dmc", null) == null) p.setAttribute("idle:cannon-fail", failed + 1)
                return WorkResult.CONTINUE
            }
            // no room / not allowed here: just fight them
            s.activity = "Cannon: cannot set it up here, fighting by hand"
            return inner.work(s)
        }
        // the cannon stands: keep it loaded and firing, then fight what comes
        val t = h.timer
        if (t == null) { s.activity = "Cannon: setting it up"; return WorkResult.CONTINUE }   // still being put together
        if (s.tickCount % 3 == 0) {
            val inv = p.inventory.getAmount(IdleCannon.BALL)
            if (h.cannonballs < 10 && inv > 0) {
                val add = minOf(30 - h.cannonballs, inv)
                if (add > 0 && p.inventory.remove(Item(IdleCannon.BALL, add))) { h.cannonballs = h.cannonballs + add; s.activity = "Cannon: loading $add cannonballs" }
            }
            if (h.cannonballs < 1 && p.inventory.getAmount(IdleCannon.BALL) < 1) {
                // empty: take it down, restock, and set it up again
                s.activity = "Cannon: out of cannonballs, taking it down"
                if (p.inventory.freeSlots() >= 5) DwarfMultiCannonPlugin().handle(p, h.cannon, "pick-up")
                return WorkResult.NEED_BANK
            }
            if (t.ticksUntilDecay < 400) {
                s.activity = "Cannon: taking it down before it decays"
                if (p.inventory.freeSlots() >= 5) DwarfMultiCannonPlugin().handle(p, h.cannon, "pick-up")
                return WorkResult.CONTINUE
            }
            if (!t.isFiring && h.cannonballs > 0) h.startFiring()
        }
        if (s.activity.startsWith("Cannon")) s.activity = "Cannon: firing (${h.cannonballs} cannonballs in it)"
        return inner.work(s)
    }
}

/**
 * The cannonball runner: takes cannonballs from the bank to another bot of the same owner that is cannoning, hands them over
 * (a trade) and leaves. The cannoning bot loads them into its cannon by itself.
 */
class CannonRunnerBehaviour : IdleBehaviour {
    override val selfPaced get() = true

    private fun customer(p: Player): Player? {
        val owner = IdleBots.ownerOf(p) ?: return null
        val party = IdleBots.partyOrNull(owner) ?: return null
        return party.live.values.filter { it !== p && it.isActive && IdleEngine.active(it)?.task?.behaviour is CannonCombat }
            .minByOrNull { it.location.getDistance(p.location) }
    }

    override fun work(s: IdleSession): WorkResult {
        val p = s.player
        // the bank trip takes the whole stack; the amount to bring is the owner's choice (::idlerunballs), 0 = all of it
        val owner = IdleBots.ownerOf(p) ?: p
        val want = owner.getAttribute("idle:runballs", 0)
        var balls = p.inventory.getAmount(IdleCannon.BALL)
        if (want in 1 until balls) {
            // too many: the rest goes straight back into the bank
            val extra = balls - want
            if (p.inventory.remove(Item(IdleCannon.BALL, extra))) IdleBots.bankFor(p).add(Item(IdleCannon.BALL, extra))
            balls = p.inventory.getAmount(IdleCannon.BALL)
        }
        if (balls <= 0) { s.activity = "Fetching cannonballs from the bank"; return WorkResult.NEED_BANK }
        val target = customer(p)
        if (target == null) {
            s.activity = "None of your bots is using a cannon"
            IdleEngine.stop(p, "none of your other bots is using a cannon right now")
            return WorkResult.FINISHED
        }
        if (target.location.z != p.location.z || target.location.getDistance(p.location) > 2.5) {
            s.activity = "Running $balls cannonballs to ${target.username}"
            IdleEngine.approach(s, target.location, 1)
            return WorkResult.CONTINUE
        }
        if (s.tickCount - s.lastIssued < 4) return WorkResult.CONTINUE
        s.lastIssued = s.tickCount
        // the trade: face each other, the cannonballs change hands
        p.faceLocation(target.location); target.faceLocation(p.location)
        if (!target.inventory.hasSpaceFor(Item(IdleCannon.BALL, balls))) {
            IdleEngine.stop(p, "${target.username} has no room for the cannonballs")
            return WorkResult.FINISHED
        }
        if (p.inventory.remove(Item(IdleCannon.BALL, balls))) target.inventory.add(Item(IdleCannon.BALL, balls))
        p.sendChat("Here are $balls cannonballs, ${target.username}!")
        target.sendChat("Thanks!")
        idleNotice(IdleBots.ownerOf(p) ?: p, "${p.username} gave ${target.username} $balls cannonballs.")
        IdleEngine.stop(p, "delivered $balls cannonballs to ${target.username}")
        return WorkResult.FINISHED
    }
}
