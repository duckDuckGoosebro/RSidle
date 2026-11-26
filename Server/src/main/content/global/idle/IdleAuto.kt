package content.global.idle

import core.game.node.entity.player.Player

/** Picks the best task of a menu group for a character: highest level requirement it meets, with the items in hand or in the bank. */
object IdleAuto {
    /** Tasks that just failed to start or run (no route, nothing to fight there): not picked for a while. */
    private val bad = java.util.concurrent.ConcurrentHashMap<Int, Long>()
    fun markBad(id: Int) { bad[id] = System.currentTimeMillis() + 45 * 60_000L }
    fun isBad(id: Int): Boolean { val e = bad[id] ?: return false; if (e < System.currentTimeMillis()) { bad.remove(id); return false }; return true }

    fun best(p: Player, owner: Player, group: String): IdleTask? {
        var best: IdleTask? = null
        var bestScore = -1L
        for (t in IdleCatalog.tasks) {
            if (t.autoGroup != null || t.group != group) continue
            if (isBad(t.id)) continue
            if (t.category != IdleCategory.SKILLING && t.category != IdleCategory.COMBAT) continue
            if (t.blockedReason(p, owner) != null) continue
            // higher level first; among equals the one with the most supplies on hand
            val supplies = t.inputs.sumOf { i -> i.ids.maxOf { p.inventory.getAmount(it).toLong() + IdleBots.bankFor(p).getAmount(it).toLong() } }
            val score = t.level * 1_000_000_000L + minOf(supplies, 999_999_999L)
            if (score > bestScore) { best = t; bestScore = score }
        }
        return best
    }
}
