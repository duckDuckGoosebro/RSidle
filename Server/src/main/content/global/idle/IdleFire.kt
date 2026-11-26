package content.global.idle

import content.global.skill.firemaking.FireMakingPulse
import core.game.node.item.Item
import core.game.world.map.Location
import core.game.world.map.RegionManager

/**
 * Firemaking the way a player does it: take logs out of the bank (Varrock), walk away from the bank to a spot nobody has burnt yet,
 * and light a line of fires there; when the logs are gone, back to the bank for more and then off to somewhere else.
 */
class FireRunBehaviour(private val logId: Int) : IdleBehaviour {
    override val selfPaced get() = true
    private val rnd = java.util.Random()

    private fun free(l: Location): Boolean = RegionManager.getClippingFlag(l) and 0x220100 == 0 && RegionManager.getObject(l) == null

    private fun pickSpot(from: Location): Location? {
        repeat(40) {
            val a = rnd.nextDouble() * Math.PI * 2; val r = 10 + rnd.nextInt(16)
            val l = Location(from.x + (Math.cos(a) * r).toInt(), from.y + (Math.sin(a) * r).toInt(), 0)
            if (free(l) && free(Location(l.x - 1, l.y, 0)) && free(Location(l.x - 2, l.y, 0))) return l
        }
        return null
    }

    override fun work(s: IdleSession): WorkResult {
        val p = s.player
        if (!p.inventory.contains(logId, 1) || !p.inventory.contains(590, 1)) { s.activity = "Out of logs: back to the bank for more"; p.removeAttribute("idle:fire-spot"); return WorkResult.NEED_BANK }
        var spot = p.getAttribute<Location?>("idle:fire-spot", null)
        val lit = p.getAttribute("idle:fire-n", 0)
        if (spot == null || lit >= 6) {
            spot = pickSpot(s.task.hubs.firstOrNull() ?: p.location) ?: return WorkResult.NO_TARGET
            p.setAttribute("idle:fire-spot", spot); p.setAttribute("idle:fire-n", 0)
        }
        if (p.location.z != 0 || p.location.getDistance(spot) > 1.5 && p.getAttribute("idle:fire-n", 0) == 0) {
            s.activity = "Walking away from the bank to light a fire (${Math.round(p.location.getDistance(spot))} tiles)"
            val w = p.getAttribute("idle:fire-w", 0) + 1
            p.setAttribute("idle:fire-w", w)
            if (w > 40) { p.removeAttribute("idle:fire-spot"); p.setAttribute("idle:fire-w", 0); return WorkResult.CONTINUE }      // cannot get there: another spot
            IdleEngine.approach(s, spot, 1)
            return WorkResult.CONTINUE
        }
        p.setAttribute("idle:fire-w", 0)
        if (isBusy(p) || s.tickCount - s.lastIssued < 3) return WorkResult.CONTINUE
        val item = p.inventory.getItem(Item(logId)) ?: return WorkResult.NEED_BANK
        s.lastIssued = s.tickCount
        p.setAttribute("idle:fire-n", lit + 1)
        s.activity = "Lighting a fire (${lit + 1} of 6 here)"
        core.api.submitIndividualPulse(p, FireMakingPulse(p, item, null))
        return WorkResult.CONTINUE
    }
}
