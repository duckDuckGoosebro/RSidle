package content.global.idle

import core.api.*
import core.game.interaction.IntType
import core.game.interaction.InteractionListeners
import core.game.node.Node
import core.game.node.entity.combat.equipment.WeaponInterface
import core.game.node.entity.npc.NPC
import core.game.node.entity.player.Player
import core.game.node.item.Item
import core.game.node.scenery.Scenery
import core.game.world.map.RegionManager

/** True while the player is already doing something (skilling script, movement or a pulse). */
fun isBusy(p: Player): Boolean =
    p.pulseManager.hasPulseRunning() || p.scripts.getActiveScript() != null || p.scripts.interactTarget != null || p.walkingQueue.isMoving

internal fun nearestScenery(s: IdleSession, range: Int = 20, pred: (Scenery) -> Boolean): Scenery? {
    val region = RegionManager.forId(s.player.location.regionId)
    var best: Scenery? = null
    var bestDist = Double.MAX_VALUE
    for (n in region.assembleObjectList(s.player.location.z)) {
        val sc = n as? Scenery ?: continue
        if (!sc.isActive || !pred(sc)) continue
        val d = sc.location.getDistance(s.player.location)
        if (d < bestDist && d <= range) { best = sc; bestDist = d }
    }
    return best
}

internal fun nearestNpc(s: IdleSession, range: Int = 20, pred: (NPC) -> Boolean): NPC? {
    var best: NPC? = null
    var bestDist = Double.MAX_VALUE
    for (n in RegionManager.getLocalNPCs(s.player.location, range)) {
        if (!n.isActive || n.isInvisible || !pred(n)) continue
        val d = n.location.getDistance(s.player.location)
        if (d < bestDist) { best = n; bestDist = d }
    }
    return best
}

private fun verbFor(option: String): String = when {
    option.contains("chop", true) -> "Chopping"
    option.contains("mine", true) -> "Mining"
    option.contains("steal", true) -> "Stealing from"
    option.contains("pickpocket", true) -> "Pickpocketing"
    option.equals("net", true) || option.equals("bait", true) || option.equals("lure", true) ||
        option.equals("cage", true) || option.equals("harpoon", true) || option.equals("fish", true) -> "Fishing ($option) at"
    else -> option.replaceFirstChar { it.uppercase() }
}

internal fun tiles(s: IdleSession, n: Node): Int = Math.round(n.location.getDistance(s.player.location)).toInt()

/** Use an object (open a door, climb stairs...) exactly like a click would, with the same fallback gathering uses. */
internal fun useScenery(s: IdleSession, node: Scenery, option: String): Boolean {
    s.lastIssued = s.tickCount
    // standing next to it: run the object's own option handler directly (the walk-then-interact script can stall)
    if (!option.equals("open", true) && !option.equals("close", true) && s.player.location.z == node.location.z && s.player.location.getDistance(node.location) <= 3.6) {
        val h = try { core.cache.def.impl.SceneryDefinition.getOptionHandler(node.id, option.lowercase()) } catch (e: Exception) { null }
        if (h != null) { try { if (h.handle(s.player, node, option.lowercase())) return true } catch (e: Exception) { e.printStackTrace() } }
    }
    if (InteractionListeners.run(node.id, IntType.SCENERY, option, s.player, node)) return true
    val opt = node.interaction.options.firstOrNull { it != null && it.name.equals(option, true) } ?: return false
    node.interaction.handle(s.player, opt)
    return true
}

internal fun interact(s: IdleSession, node: Node, option: String): Boolean {
    s.targetName = node.name
    val type = when (node) { is Scenery -> IntType.SCENERY; is NPC -> IntType.NPC; else -> return false }
    s.lastIssued = s.tickCount
    if (!InteractionListeners.run(node.id, type, option, s.player, node)) {
        val opt = node.interaction.options.firstOrNull { it != null && it.name.equals(option, true) } ?: return false
        node.interaction.handle(s.player, opt)
    }
    return true
}

/** Chop trees, mine rocks, steal from stalls: interact with the nearest matching object. */
class GatherObject(private val ids: Set<Int>, private val option: String, private val bankWhenFull: Boolean = true) : IdleBehaviour {
    override fun work(s: IdleSession): WorkResult {
        val p = s.player
        if (bankWhenFull && p.inventory.isFull) { s.activity = "Inventory full, going to bank"; return WorkResult.NEED_BANK }
        if (isBusy(p)) {
            s.missingTicks = 0
            s.activity = if (p.walkingQueue.isMoving) "Walking to the ${s.targetName} to ${option.lowercase()}" else "${verbFor(option)} ${s.targetName} (inventory ${p.inventory.itemCount()}/28)"
            return WorkResult.CONTINUE
        }
        if (s.tickCount - s.lastIssued < 2) return WorkResult.CONTINUE
        val node = nearestScenery(s) { it.id in ids }
        if (node == null) {
            s.activity = "Looking for something to ${option.lowercase()} here (waiting for respawns)"
            return WorkResult.NO_TARGET
        }
        s.activity = "Moving to ${node.name} (${tiles(s, node)} tiles) to ${option.lowercase()}"
        interact(s, node, option)
        return WorkResult.CONTINUE
    }
}

/** Fishing spots and pickpocketing: interact with the nearest NPC that matches. */
class InteractNpc(
    private val matcher: (NPC) -> Boolean,
    private val option: String,
    private val bankWhenFull: Boolean = true
) : IdleBehaviour {
    override fun work(s: IdleSession): WorkResult {
        val p = s.player
        if (bankWhenFull && p.inventory.isFull) { s.activity = "Inventory full, going to bank"; return WorkResult.NEED_BANK }
        if (isBusy(p)) {
            s.missingTicks = 0
            s.activity = if (p.walkingQueue.isMoving) "Walking to ${s.targetName}" else "${verbFor(option)} ${s.targetName}"
            return WorkResult.CONTINUE
        }
        if (s.tickCount - s.lastIssued < 2) return WorkResult.CONTINUE
        val npc = nearestNpc(s) { matcher(it) }
        if (npc == null) { s.activity = "Looking for ${option.lowercase()} targets here (waiting for them to appear)"; return WorkResult.NO_TARGET }
        s.activity = "Moving to ${npc.name} (${tiles(s, npc)} tiles) to ${option.lowercase()}"
        interact(s, npc, option)
        return WorkResult.CONTINUE
    }
}

/** Fight NPCs by name, pick up loot, optionally bury bones. */
class CombatBehaviour(
    private val npcNames: List<String>,
    private val style: Int,
    private val loot: IntArray = intArrayOf(),
    /** Does this monster leave bones worth picking up? (burying them is the player's "bury bones" toggle) */
    private val bones: Boolean = false
) : IdleBehaviour {
    private val boneIds = content.global.skill.prayer.Bones.values().map { it.itemId }.toSet()
    private val boneList = boneIds.toIntArray()

    override fun onArrive(s: IdleSession) = applyStyle(s.player)
    override fun onBanked(s: IdleSession) = applyStyle(s.player)

    private fun applyStyle(p: Player) {
        val wi = p.getExtension<WeaponInterface>(WeaponInterface::class.java) ?: return
        val styles = wi.weaponInterface.attackStyles
        val idx = styles.indexOfFirst { it.style == style }.let { if (it >= 0) it else styles.indexOfFirst { st -> st.style == WeaponInterface.STYLE_ACCURATE } }
        if (idx >= 0) {
            p.properties.attackStyle = styles[idx]
            p.settings.toggleAttackStyleIndex(idx)
        }
    }

    override fun work(s: IdleSession): WorkResult {
        val p = s.player
        // bury any bones we picked up
        s.lastVictim?.let { v ->
            if (p.inCombat() || p.properties.combatPulse.isAttacking) { if (p.walkingQueue.isMoving.not()) s.lastVictim = null }
            else if (!p.walkingQueue.isMoving && s.tickCount - s.lastVictimTick >= 8) { s.ignored[v] = s.tickCount + 300; s.lastVictim = null }
        }
        val burying = s.tools.getAttribute("idle:bury", true)   // account-wide toggle (Combat tab)
        if (burying && !p.inCombat()) {
            val bone = p.inventory.toArray().firstOrNull { it != null && it.id in boneIds }
            if (bone != null && !p.locks.isInteractionLocked && s.tickCount - s.lastIssued >= 2) {
                s.lastIssued = s.tickCount
                s.activity = "Burying ${getItemName(bone.id)}"
                InteractionListeners.run(bone.id, IntType.ITEM, "bury", p, bone)
                return WorkResult.CONTINUE
            }
        }
        if (p.inventory.isFull && (loot.isNotEmpty() || bones)) { s.activity = "Inventory full, going to bank"; return WorkResult.NEED_BANK }
        if (p.inCombat() || p.properties.combatPulse.isAttacking) {
            s.missingTicks = 0
            val v = p.properties.combatPulse.getVictim()
            s.activity = if (v != null) "Fighting ${v.name} (its HP ${v.skills.lifepoints}/${v.skills.getStaticLevel(core.game.node.entity.skill.Skills.HITPOINTS)})" else "In combat"
            return WorkResult.CONTINUE
        }
        if (s.tickCount - s.lastIssued < 2) return WorkResult.CONTINUE
        // loot first
        if ((loot.isNotEmpty() || bones) && !p.inventory.isFull) {
            for (id in loot) {
                if (s.api.takeNearestGroundItem(id)) { s.lastIssued = s.tickCount; s.activity = "Picking up ${getItemName(id)}"; return WorkResult.CONTINUE }
            }
            if (bones) for (id in boneList) {
                if (s.api.takeNearestGroundItem(id)) { s.lastIssued = s.tickCount; s.activity = "Picking up ${getItemName(id)}"; return WorkResult.CONTINUE }
            }
        }
        // pick up everything the kill left behind, except the drops switched off in the Catalog
        if (!p.inventory.isFull) {
            val mine = npcNames.firstOrNull() ?: ""
            val gi = core.game.node.item.GroundItemManager.getItems()
                .filter { it.isActive && it.location.z == p.location.z && it.location.getDistance(p.location) <= 8.0 &&
                    it.dropper === p && (s.lootTries[it] ?: 0) < 4 && !IdleCatalogData.avoid(p, mine, it.id) && it.id != 0 }
                .minByOrNull { it.location.getDistance(p.location) }
            if (gi != null) {
                s.lastIssued = s.tickCount
                s.lootTries[gi] = (s.lootTries[gi] ?: 0) + 1
                s.activity = "Looting ${getItemName(gi.id)}"
                gi.interaction?.handle(p, gi.interaction[2])
                return WorkResult.CONTINUE
            }
        }
        // walking to a chosen victim: go round fences and through gates instead of bumping into them
        val chase = s.chaseTarget
        if (chase != null) {
            if (!chase.isActive || chase.inCombat() || chase.skills.lifepoints <= 0 || s.tickCount - s.chaseStart > 120) s.chaseTarget = null
            else {
                s.activity = "Walking to the ${chase.name} (${tiles(s, chase)} tiles)"
                s.missingTicks = 0
                s.lastProgressTick = s.tickCount
                if (IdleEngine.approach(s, chase.location, 2) || chase.location.getDistance(p.location) <= 2.5) {
                    s.chaseTarget = null
                    s.lastIssued = s.tickCount
                    s.lastVictim = chase; s.lastVictimTick = s.tickCount
                    p.attack(chase)
                }
                return WorkResult.CONTINUE
            }
        }
        // a finished attack leaves a stale "active script" behind that would make the character look busy forever
        if (!p.walkingQueue.isMoving && !p.pulseManager.hasPulseRunning() && p.scripts.getActiveScript() != null) p.scripts.reset()
        // a finished interaction can also leave a target behind that makes us look busy for ever
        if (!p.walkingQueue.isMoving && !p.pulseManager.hasPulseRunning() && !p.inCombat() && p.scripts.interactTarget != null && s.tickCount - s.lastIssued > 8) { p.scripts.reset(); p.pulseManager.clear() }
        if (isBusy(p)) {
            return WorkResult.CONTINUE
        }
        val target = nearestNpc(s, 15) { n ->
            n.definition.hasAction("attack") && !n.inCombat() && n.skills.lifepoints > 0 && (s.ignored[n] ?: 0) <= s.tickCount &&
                npcNames.any { it.equals(n.name, true) }
        }
        if (target == null) {
            s.activity = "Looking for ${npcNames.joinToString(" / ")} (none in sight)"
            return WorkResult.NO_TARGET
        }
        if (target.location.getDistance(p.location) > 3.5) { s.chaseTarget = target; s.chaseStart = s.tickCount; return WorkResult.CONTINUE }
        s.activity = "Attacking ${target.name} (${tiles(s, target)} tiles away)"
        s.lastIssued = s.tickCount
        s.missingTicks = 0
        s.lastVictim = target; s.lastVictimTick = s.tickCount
        p.attack(target)
        return WorkResult.CONTINUE
    }
}

/**
 * Bank-standing or object-using production: withdraw inputs, then run [action] repeatedly until the inputs are used.
 * [action] is given the session and the number of crafts available; it must start the real skill action.
 */
class BatchBehaviour(
    private val inputIds: IntArray,
    private val needScenery: ((Scenery) -> Boolean)? = null,
    /** Other items that must be in the inventory (thread, coins...); when one runs out the character goes to the bank. */
    private val alsoNeed: IntArray = intArrayOf(),
    private val action: (IdleSession, Int, Scenery?) -> Unit
) : IdleBehaviour {
    override fun work(s: IdleSession): WorkResult {
        val p = s.player
        val have = inputIds.sumOf { p.inventory.getAmount(it) }
        if (have <= 0) { s.activity = "Out of supplies, going to bank"; return WorkResult.NEED_BANK }
        if (alsoNeed.any { p.inventory.getAmount(it) <= 0 }) { s.activity = "Out of ${getItemName(alsoNeed.first { p.inventory.getAmount(it) <= 0 })}, going to bank"; return WorkResult.NEED_BANK }
        s.activity = "Processing items ($have left in this batch)"
        if (s.tickCount - s.lastIssued < 4 || isBusy(p)) return WorkResult.CONTINUE
        val before = have
        var scenery: Scenery? = null
        if (needScenery != null) {
            scenery = nearestScenery(s, 25) { needScenery.invoke(it) } ?: return WorkResult.NO_TARGET
            if (scenery.location.getDistance(p.location) > 2.5) {
                s.activity = "Walking to the ${scenery.name} to use it"
                s.api.walkTo(scenery.location)
                return WorkResult.CONTINUE
            }
        }
        s.lastIssued = s.tickCount
        action(s, before, scenery)
        return WorkResult.CONTINUE
    }
}

/** Walk a fixed list of obstacle ids (agility courses): interact with the nearest obstacle of the next id. */
class AgilityCourse(private val obstacles: List<Pair<Int, String>>) : IdleBehaviour {
    override fun work(s: IdleSession): WorkResult {
        val p = s.player
        if (isBusy(p) || p.locks.isInteractionLocked) return WorkResult.CONTINUE
        if (s.tickCount - s.lastIssued < 3) return WorkResult.CONTINUE
        val (id, opt) = obstacles[s.step % obstacles.size]
        s.activity = "Running the agility course: obstacle ${s.step % obstacles.size + 1} of ${obstacles.size} (${opt.lowercase()})"
        val node = nearestScenery(s, 25) { it.id == id || (id == 2314 && it.id == 2315) || (id == 4058 && it.id == 154) }
        if (node == null) {
            // fall back: try the next one, we may have skipped via a shortcut
            s.step++
            return if (s.step > obstacles.size * 3) WorkResult.NO_TARGET else WorkResult.CONTINUE
        }
        val before = p.location
        interact(s, node, opt)
        s.step++
        return WorkResult.CONTINUE
    }
}

