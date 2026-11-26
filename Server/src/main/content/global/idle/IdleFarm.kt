package content.global.idle

import content.global.skill.farming.FarmingPatch
import core.game.node.entity.player.Player
import core.game.world.map.Location

/** The farming tab: every patch, what grows on it and when it is ready. (Plants never get diseased and never die here.) */
object IdleFarm {
    class Spot(val patch: FarmingPatch, val place: String, val loc: Location)
    private fun s(p: FarmingPatch, place: String, x: Int, y: Int) = Spot(p, place, Location(x, y, 0))
    val SPOTS: List<Spot> = listOf(
        s(FarmingPatch.S_FALADOR_ALLOTMENT_NW, "Falador (south) allotment", 3050, 3307), s(FarmingPatch.S_FALADOR_ALLOTMENT_SE, "Falador (south) allotment 2", 3055, 3303),
        s(FarmingPatch.S_FALADOR_HERB_NE, "Falador (south) herbs", 3058, 3311), s(FarmingPatch.S_FALADOR_FLOWER_C, "Falador (south) flowers", 3054, 3307),
        s(FarmingPatch.CATHERBY_ALLOTMENT_N, "Catherby allotment", 2805, 3466), s(FarmingPatch.CATHERBY_ALLOTMENT_S, "Catherby allotment 2", 2805, 3459),
        s(FarmingPatch.CATHERBY_HERB_CE, "Catherby herbs", 2813, 3463), s(FarmingPatch.CATHERBY_FLOWER_C, "Catherby flowers", 2809, 3463),
        s(FarmingPatch.ARDOUGNE_ALLOTMENT_N, "Ardougne allotment", 2663, 3378), s(FarmingPatch.ARDOUGNE_ALLOTMENT_S, "Ardougne allotment 2", 2663, 3372),
        s(FarmingPatch.ARDOUGNE_HERB_CE, "Ardougne herbs", 2670, 3374), s(FarmingPatch.ARDOUGNE_FLOWER_C, "Ardougne flowers", 2666, 3375),
        s(FarmingPatch.PORT_PHAS_ALLOTMENT_NW, "Port Phasmatys allotment", 3598, 3524), s(FarmingPatch.PORT_PHAS_ALLOTMENT_SE, "Port Phasmatys allotment 2", 3602, 3520),
        s(FarmingPatch.PORT_PHAS_HERB_NE, "Port Phasmatys herbs", 3605, 3529), s(FarmingPatch.PORT_PHAS_FLOWER_C, "Port Phasmatys flowers", 3601, 3525),
        s(FarmingPatch.LUMBRIDGE_TREE, "Lumbridge trees", 3193, 3231), s(FarmingPatch.VARROCK_TREE, "Varrock trees", 3229, 3459),
        s(FarmingPatch.N_FALADOR_TREE, "Falador (north) trees", 3003, 3372), s(FarmingPatch.TAVERLY_TREE, "Taverley trees", 2936, 3438),
        s(FarmingPatch.GNOME_STRONGHOLD_TREE, "Gnome Stronghold trees", 2436, 3415),
        s(FarmingPatch.CATHERBY_FRUIT_TREE, "Catherby fruit trees", 2860, 3433), s(FarmingPatch.GNOME_STRONGHOLD_FRUIT_TREE, "Gnome Stronghold fruit trees", 2476, 3446),
        s(FarmingPatch.TREE_GNOME_VILLAGE_FRUIT_TREE, "Tree Gnome Village fruit trees", 2489, 3180), s(FarmingPatch.BRIMHAVEN_FRUIT_TREE, "Brimhaven fruit trees", 2764, 3212),
        s(FarmingPatch.LUMBRIDGE_HOPS, "Lumbridge hops", 3226, 3314), s(FarmingPatch.YANILLE_HOPS, "Yanille hops", 2574, 3103),
        s(FarmingPatch.MCGRUBOR_HOPS, "McGrubor hops", 2666, 3524), s(FarmingPatch.ENTRANA_HOPS, "Entrana hops", 2810, 3335),
        s(FarmingPatch.CHAMPIONS_GUILD_BUSH, "Champions' Guild bushes", 3182, 3358), s(FarmingPatch.RIMMINGTON_BUSH, "Rimmington bushes", 2940, 3224),
        s(FarmingPatch.ARDOUGNE_BUSH, "Ardougne bushes", 2616, 3225), s(FarmingPatch.ETCETERIA_BUSH, "Etceteria bushes", 2591, 3863),
        s(FarmingPatch.DRAYNOR_BELLADONNA, "Draynor belladonna", 3086, 3354), s(FarmingPatch.CANIFIS_MUSHROOM, "Canifis mushrooms", 3451, 3472),
        s(FarmingPatch.ALKHARID_CACTUS, "Al Kharid cactus", 3315, 3202), s(FarmingPatch.CALQUAT_TREE, "Calquat tree (Karamja)", 2796, 3101)
    )

    private fun ms(m: Long): String {
        val mins = (m + 59_999) / 60_000
        return if (mins >= 60) "${mins / 60}h ${mins % 60}m" else "${mins}m"
    }

    /** One line for the tab: what grows on the patch and how long until it is ready. */
    fun status(who: Player, sp: Spot): String {
        val pa = try { sp.patch.getPatchFor(who, false) } catch (e: Exception) { return "no data" }
        val pl = pa.plantable ?: return if (pa.isEmptyAndWeeded()) "empty, weeded: ready to plant" else "weeds: rake it"
        val name = pl.displayName.removeSuffix(" seed").removeSuffix(" sapling")
        if (pa.isGrown()) return "$name: READY to harvest"
        val left = pl.stages - pa.currentGrowthStage
        val nowMs = System.currentTimeMillis()
        val first = maxOf(0L, pa.nextGrowth - nowMs)
        val total = first + (left - 1).coerceAtLeast(0) * pa.getStageGrowthMinutes() * 60_000L
        return "$name: stage ${pa.currentGrowthStage}/${pl.stages}, ready in ${ms(total)}"
    }
}

/**
 * A farming run: visits every patch of one kind (allotments, herbs, ...), rakes the weeds, plants a seed, harvests what is ready,
 * and stops when everything left is still growing (the Farm tab shows the timers).
 */
class FarmRunBehaviour(private val type: content.global.skill.farming.PatchType) : IdleBehaviour {
    override val selfPaced get() = true
    private val spots get() = IdleFarm.SPOTS.filter { it.patch.type == type }

    private fun patchObject(p: Player, sp: IdleFarm.Spot): core.game.node.scenery.Scenery? {
        val reg = core.game.world.map.RegionManager.forId(Location(sp.loc.x, sp.loc.y, 0).regionId)
        try { core.game.world.map.Region.load(reg) } catch (e: Throwable) { return null }
        return reg.assembleObjectList(0).filter { it.isActive && it.location.getDistance(sp.loc) < 40 && try { it.definition.varbitID == sp.patch.varbit } catch (e: Exception) { false } }
            .minByOrNull { it.location.getDistance(sp.loc) }
    }

    override fun work(s: IdleSession): WorkResult {
        val p = s.player
        val list = spots
        if (list.isEmpty()) return WorkResult.NO_TARGET
        var i = p.getAttribute("idle:farm-i", 0)
        if (i >= list.size) { p.setAttribute("idle:farm-i", 0); IdleEngine.stop(p, "every ${type.name.lowercase().replace('_', ' ')} is planted or growing: check the Farm tab for the timers"); return WorkResult.FINISHED }
        val sp = list[i]
        val next = { p.setAttribute("idle:farm-i", i + 1); p.removeAttribute("idle:farm-t") }
        s.activity = "Farming run: ${sp.place}"
        // a patch that cannot be walked to (like Port Phasmatys before Priest in Peril) is left for later
        if (s.noRoute && s.noRouteFor == sp.loc) { IdleEngine.clearRoute(s); next(); return WorkResult.CONTINUE }
        if (p.location.z != 0 || p.location.getDistance(sp.loc) > 8.0) { IdleEngine.approach(s, sp.loc, 3); return WorkResult.CONTINUE }
        val obj = patchObject(p, sp)
        if (obj == null) { if (System.getProperty("idlescape.autotest") != null) println("[Farm] no patch object for ${sp.place} near ${sp.loc} (varbit ${sp.patch.varbit})"); next(); return WorkResult.CONTINUE }
        if (System.getProperty("idlescape.autotest") != null && s.tickCount % 40 == 0) println("[Farm] ${sp.place}: busy=${isBusy(p)} pulse=${p.pulseManager.hasPulseRunning()} script=${p.scripts.getActiveScript() != null} target=${p.scripts.interactTarget != null} moving=${p.walkingQueue.isMoving} issued=${s.tickCount - s.lastIssued}")
        // a finished use-with leaves a stale "active script" behind that would look busy for ever
        if (!p.pulseManager.hasPulseRunning() && !p.walkingQueue.isMoving && s.tickCount - s.lastIssued >= 8 && p.scripts.getActiveScript() != null) { p.scripts.reset(); p.pulseManager.clear() }
        if (s.tickCount - s.lastIssued < 4 || isBusy(p)) return WorkResult.CONTINUE
        val pa = sp.patch.getPatchFor(p)
        if (p.location.getDistance(obj.location) > 6.0) { IdleEngine.approach(s, obj.location, 3); return WorkResult.CONTINUE }
        // at the patch: a patch that does not change after many tries is left alone
        val stuck = p.getAttribute("idle:farm-t", 0) + 1
        p.setAttribute("idle:farm-t", stuck)
        if (stuck > 25) { next(); return WorkResult.CONTINUE }
        s.lastIssued = s.tickCount
        val target = obj      // the patch object itself (the use-with handlers are registered on it, not on its varbit child)
        val pl = pa.plantable
        when {
            pl == null && pa.isWeedy() -> {
                val rake = p.inventory.getItem(core.game.node.item.Item(5341)) ?: run { IdleEngine.stop(p, "you need a rake"); return WorkResult.FINISHED }
                s.activity = "Raking the weeds (${sp.place})"
                val ok = core.game.interaction.InteractionListeners.run(rake, target, core.game.interaction.IntType.SCENERY, p); if (System.getProperty("idlescape.autotest") != null) println("[Farm] rake on ${target.id} at ${target.location}: $ok")
            }
            pl == null -> {
                val seed = content.global.skill.farming.Plantable.values().filter { it.applicablePatch == type && p.inventory.contains(it.itemID, 1) && p.skills.getStaticLevel(core.game.node.entity.skill.Skills.FARMING) >= it.requiredLevel }
                    .maxByOrNull { it.requiredLevel }
                if (seed == null) { IdleEngine.stop(p, "you have no seeds for these patches (or your Farming level is too low)"); return WorkResult.FINISHED }
                s.activity = "Planting ${seed.displayName} (${sp.place})"
                core.game.interaction.InteractionListeners.run(p.inventory.getItem(core.game.node.item.Item(seed.itemID)), target, core.game.interaction.IntType.SCENERY, p)
            }
            pa.isCheckHealth -> { s.activity = "Checking the tree's health"; interact(s, obj, "check-health") }
            pa.isGrown() -> {
                s.activity = "Harvesting ${pl.displayName.removeSuffix(" seed")} (${sp.place})"
                val opt = obj.definition.options?.filterNotNull()?.firstOrNull { it.equals("harvest", true) || it.equals("pick", true) || it.equals("pick-fruit", true) } ?: "harvest"
                interact(s, obj, opt)
            }
            else -> next()
        }
        return WorkResult.CONTINUE
    }
}
