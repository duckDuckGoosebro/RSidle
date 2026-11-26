package content.global.idle

import core.game.node.entity.player.Player
import core.game.node.entity.skill.Skills
import core.game.world.repository.Repository

/** The server's hi-scores: you, your characters and the living NPCs, ranked overall or by any one skill; click a name to see all their levels. */
object IdleHiscores {
    class Row(val name: String, val total: Int, val xp: Long, val combat: Int, val quests: Int, val who: String, val levels: IntArray, val xps: DoubleArray)

    fun rows(viewer: Player, skill: Int = -1): List<Row> {
        val seen = HashSet<String>()
        val out = ArrayList<Row>()
        val worldOwner = IdleWorld.ownerPlayer()
        fun add(p: Player, who: String) {
            if (!p.isActive || !seen.add(p.name)) return
            val lv = IntArray(Skills.NUM_SKILLS) { p.skills.getStaticLevel(it) }
            val xs = DoubleArray(Skills.NUM_SKILLS) { p.skills.getExperience(it) }
            out.add(Row(p.username, p.skills.totalLevel, xs.sum().toLong(), p.properties.currentCombatLevel, p.questRepository.points, who, lv, xs))
        }
        if (viewer !== worldOwner) add(viewer, "you")          // the account that owns the living NPCs is not a character
        for (b in IdleWorld.live()) add(b, "NPC")
        IdleBots.partyOrNull(viewer)?.let { pt -> pt.recs.mapNotNull { pt.live[it] }.forEach { add(it, "your bot") } }
        for (p in Repository.players) if (!p.isArtificial && p !== worldOwner) add(p, "player")
        return if (skill in 0 until Skills.NUM_SKILLS) out.sortedWith(compareByDescending<Row> { it.xps[skill] })
        else out.sortedWith(compareByDescending<Row> { it.total }.thenByDescending { it.xp })
    }
}
