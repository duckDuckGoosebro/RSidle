package content.global.idle

import core.api.*
import core.game.node.entity.player.Player
import core.game.node.entity.skill.Skills
import core.game.world.map.Location

enum class IdleCategory(val label: String) {
    SKILLING("Skilling"), COMBAT("Combat"), QUESTS("Quests"), BANKS("Banks"), TRAVEL("Travel"), BOTS("Bots"), CATALOG("Catalog"), EXCHANGE("Exchange")
}

/** An item the task consumes. [perCycle] = how many one action needs, [perTrip] = how many to withdraw per bank trip. */
class IdleInput(val ids: IntArray, val perCycle: Int = 1, val perTrip: Int = 28)

interface IdleBehaviour {
    fun work(s: IdleSession): WorkResult
    /** The behaviour talks to NPCs itself: the engine must not close dialogues for it. */
    val usesDialogue: Boolean get() = false
    /** The behaviour walks and waits on its own (quests): no "nothing is happening here, move on" timeout. */
    val selfPaced: Boolean get() = false
    fun onArrive(s: IdleSession) {}
    fun onBanked(s: IdleSession) {}
    fun onStop(s: IdleSession) {}
}

/**
 * One entry of the idle menu.
 * Blue in the menu = [blockedReason] is null (level reached, tools + supplies owned in inventory, equipment or bank).
 * Black = something is missing.
 */
class IdleTask(
    val id: Int,
    val category: IdleCategory,
    val group: String,
    val name: String,
    val skill: Int,
    val level: Int,
    val hubs: List<Location>,
    val behaviour: IdleBehaviour,
    val tools: List<IntArray> = emptyList(),
    val inputs: List<IdleInput> = emptyList(),
    val needsFood: Boolean = false,
    val extraLevels: List<Pair<Int, Int>> = emptyList(),
    /** Currency to take out of the bank before starting (shop trips). */
    val currency: Int = 0,
    /** Deposit the inventory at the bank first (false for shop trips). */
    val deposit: Boolean = true,
    /** Set on the "Auto" entries: do whatever is best for the level in this group with the items owned. */
    val autoGroup: String? = null,
    /** Set on quest entries. */
    val quest: content.data.Quests? = null,
    /** A quest that must be complete before this can be done (e.g. Rune Mysteries for the runecrafting altars). */
    val needsQuest: content.data.Quests? = null
) {
    fun keepIds(): Set<Int> = tools.flatMap { it.toList() }.toSet() + (if (currency > 0) setOf(currency) else emptySet())

    private fun hasTool(p: Player, owner: Player, group: IntArray) =
        group.any { p.equipment.containsAtLeastOneItem(it) || p.inventory.contains(it, 1) || owner.bank.contains(it, 1) ||
            (owner !== p && (owner.inventory.contains(it, 1) || owner.equipment.containsAtLeastOneItem(it))) }

    private fun hasToolNoBank(p: Player, group: IntArray) =
        group.any { p.equipment.containsAtLeastOneItem(it) || p.inventory.contains(it, 1) }

    /** Why this task can't be started right now (null = can). Considers the bank. */
    fun blockedReason(p: Player, owner: Player = p): String? {
        if (quest != null && p.questRepository.getStage(quest) >= 100) return "already completed"
        if (needsQuest != null && p.questRepository.getStage(needsQuest) < 100) return "needs the quest ${needsQuest.questName}"
        if (autoGroup != null) return if (IdleAuto.best(p, owner, autoGroup) == null) "nothing here is doable yet (level or items missing)" else null
        if (skill >= 0 && p.skills.getStaticLevel(skill) < level)
            return "needs ${Skills.SKILL_NAME[skill]} level $level"
        for ((sk, lv) in extraLevels) if (p.skills.getStaticLevel(sk) < lv) return "needs ${Skills.SKILL_NAME[sk]} level $lv"
        for (g in tools) if (!hasTool(p, owner, g)) return "needs ${getItemName(g[0])}"
        for (i in inputs) {
            // carried, worn (the arrows in the ammo slot) or in the bank; Long: a maxed bank stack plus carried items overflows an Int
            val total = i.ids.maxOf { p.inventory.getAmount(it).toLong() + p.equipment.getAmount(it).toLong() + owner.bank.getAmount(it).toLong() }
            if (total < i.perCycle) return if (i.ids.size > 1 && i.ids.all { getItemName(it).endsWith(" arrow", true) || getItemName(it).endsWith(" arrows", true) }) "needs arrows" else "needs ${getItemName(i.ids[0])}"
        }
        return null
    }

    /** Re-check while working (do not consider the bank for tools we should already carry). */
    fun blockedReasonNoBank(p: Player): String? {
        if (skill >= 0 && p.skills.getStaticLevel(skill) < level) return "your ${Skills.SKILL_NAME[skill]} level is too low"
        // a cannon that stands in the field has its parts out of the inventory
        if (p.getAttribute<Any?>("dmc", null) == null) for (g in tools) if (!hasToolNoBank(p, g)) return "you lost your ${getItemName(g[0])}"
        return null
    }

    fun hasInputsReady(p: Player): Boolean = inputs.all { i -> i.ids.any { p.inventory.getAmount(it) >= i.perCycle } }

    val allSupplyNames: String get() = inputs.joinToString { getItemName(it.ids[0]) }
}
