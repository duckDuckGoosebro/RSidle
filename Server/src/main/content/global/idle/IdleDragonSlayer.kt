package content.global.idle

import core.game.interaction.IntType
import core.game.interaction.InteractionListeners
import core.game.node.item.Item
import core.game.world.map.Location
import core.game.world.map.RegionManager

/** Dragon Slayer, from the map pieces to Elvarg (the first half is in IdleQuests). */
object IdleDragonSlayer {
    private val GUILDMASTER = Location(3191, 3363, 0)
    private val OZIACH = Location(3067, 3516, 0)
    private val ZONE_GROUND = Location(2933, 3247, 0)
    private val ZONE_GHOSTS = Location(2927, 3252, 1)
    private val ZONE_SKELETONS = Location(2928, 3254, 2)
    private val LADDER = Location(2932, 3241, 0)
    private val ZOMBIES = Location(2931, 9641, 0)
    private val MELZAR = Location(2929, 9648, 0)
    private val DEMON = Location(2936, 9651, 0)
    private val CHEST = Location(2935, 9657, 0)
    private const val RED = 1543; private const val ORANGE = 1544; private const val YELLOW = 1545
    private const val BLUE = 1546; private const val PURPLE = 1547; private const val GREEN = 1548
    private val DOOR_ITEMS = listOf("lobster" to 301, "bowl" to 1791, "silk" to 950, "wizard" to 1907)
    private val NED_DRAYNOR = Location(3098, 3257, 0)
    private val SHIP_DECK = Location(3047, 3207, 1)
    private val WALL = Location(2845, 9636, 0)

    /** Holds [n] of [id] in the inventory; fetches them from the bank when they were put away on a restock trip. */
    private fun hold(c: QuestCtx, id: Int, n: Int = 1): Boolean {
        if (c.has(id, n)) return true
        if (c.bankHas(id, n)) c.fetchN(listOf(id to n))
        return false
    }
    private fun owns(c: QuestCtx, id: Int) = c.has(id) || c.bankHas(id) || c.p.equipment.containsAtLeastOneItem(id)

    // ---- only three bots at a time hunt the maze monsters (the others wait for a free place) ----
    private var placesAt = 0L
    private var places = 5
    /** How many bots hunt the maze monsters at once: 5, or the number in data/idlebots/ds_places.txt (read again every half minute). */
    private fun mazePlaces(): Int {
        val now = System.currentTimeMillis()
        if (now - placesAt > 30_000L) {
            placesAt = now
            try { java.io.File("data/idlebots/ds_places.txt").takeIf { it.exists() }?.readText()?.trim()?.toIntOrNull()?.let { places = it.coerceIn(1, 50) } } catch (e: Exception) { }
        }
        return places
    }
    private val mazeSlots = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private fun mazePlace(c: QuestCtx): Boolean {
        val now = System.currentTimeMillis()
        mazeSlots.entries.removeIf { now - it.value > 5 * 60_000L }      // a place its bot has not used for 5 minutes (it stopped, died or left) is free again
        val me = c.p.name
        if (mazeSlots.containsKey(me)) { mazeSlots[me] = now; return true }
        if (mazeSlots.size < mazePlaces()) { mazeSlots[me] = now; return true }
        return false
    }

    private fun leaveMaze(c: QuestCtx) { mazeSlots.remove(c.p.name) }

    /** Melzar's Maze: a key from each floor's monsters opens the next door, down to the chest in the basement. */
    private fun mazePiece(c: QuestCtx) {
        val p = c.p
        val here = p.location
        if (System.getProperty("idlescape.autotest") != null && c.s.tickCount % 40 == 0) println("[Maze] ${p.username} at ${p.location} keys red=${c.has(RED)} orange=${c.has(ORANGE)} yellow=${c.has(YELLOW)} blue=${c.has(BLUE)} purple=${c.has(PURPLE)} green=${c.has(GREEN)} mazeKey=${c.has(1542)} bankOrange=${c.s.bank.getAmount(ORANGE)} invKeys=${p.inventory.toArray().filterNotNull().filter { it.id in 1535..1546 }.map { it.id }} groundDone=${p.getAttribute("ds:ground-done", false)} piece=${c.has(1535)}")
        if (!mazePlace(c)) { c.s.activity = "Waiting for a free place in Melzar's Maze (${mazePlaces()} at a time)"; return }
        for (k in listOf(1542, RED, ORANGE, YELLOW, BLUE, PURPLE, GREEN)) if (!c.has(k) && c.bankHas(k)) { c.fetchN(listOf(k to c.s.bank.getAmount(k).coerceAtMost(3))); return }
        if (!owns(c, 1542) && here.y < 5000) { c.talk("Guildmaster", GUILDMASTER); return }
        if (here.y > 5000) {
            when {
                !c.has(BLUE) && here.y < 9644 && !p.getAttribute("ds:blue-used", false) -> c.killIdsFor(setOf(75), ZOMBIES, BLUE, 1, "zombie")
                !c.has(PURPLE) && here.y < 9652 -> { p.setAttribute("ds:blue-used", true); c.killIdsFor(setOf(753), MELZAR, PURPLE, 1, "Melzar") }
                !c.has(GREEN) && here.y < 9655 -> c.killIdsFor(setOf(82), DEMON, GREEN, 1, "lesser demon")
                else -> {
                    val chest = RegionManager.getObject(CHEST)
                    if (chest == null && System.getProperty("idlescape.autotest") != null && c.s.tickCount % 40 == 0) println("[Chest] no object at $CHEST; near: " + RegionManager.forId(here.regionId).assembleObjectList(0).filter { it.location.getDistance(CHEST) < 4 }.joinToString { "${it.id}:${it.name}@${it.location}" })
                    if (here.getDistance(CHEST) > 3.0 && !c.goto(CHEST, 2, "the chest in the maze")) return
                    if (chest != null && c.s.tickCount - c.s.lastIssued >= 3 && !isBusy(p)) {
                        c.s.lastIssued = c.s.tickCount; c.s.activity = "Searching the chest in the maze"
                        p.faceLocation(chest.location); if (System.getProperty("idlescape.autotest") != null) println("[Chest] ${p.username} chest ${chest.id} opts=${chest.definition.options?.filterNotNull()} at ${chest.location} me=${p.location}"); if (chest.id == 2603) core.game.node.scenery.SceneryBuilder.replace(chest, chest.transform(2604))      // open it
                        else if (!c.has(1535)) { if (!p.inventory.add(Item(1535))) core.game.node.item.GroundItemManager.create(Item(1535), p) }   // search it: the map piece
                    }
                }
            }
            return
        }
        when {
            here.z == 0 && !p.getAttribute("ds:ground-done", false) -> {
                if (!c.has(RED, 1)) { c.killIdsFor(setOf(6088, 6089, 6090), ZONE_GROUND, RED, 1, "zombie rat"); return }
                c.goto(ZONE_GHOSTS, 3, "the first floor of the maze")
            }
            here.z == 0 -> {
                val lad = listOf(Location(2932, 3241, 0), Location(2932, 3240, 0), Location(2931, 3241, 0), Location(2933, 3241, 0), Location(2932, 3242, 0)).firstNotNullOfOrNull { RegionManager.getObject(it)?.takeIf { o -> o.definition.options?.any { op -> op != null && op.contains("climb", true) } == true } }
                if (System.getProperty("idlescape.autotest") != null && c.s.tickCount % 40 == 0) println("[Lad] ${p.username} objects: " + RegionManager.forId(here.regionId).assembleObjectList(0).filter { it.location.getDistance(LADDER) < 4.5 }.joinToString { "${it.id}:${it.name}@${it.location} ${it.definition.options?.filterNotNull()}" })
                if (here.getDistance(LADDER) > 3.0 && !c.goto(LADDER, 2, "the ladder to the maze basement")) return
                if (lad != null && c.s.tickCount - (p.getAttribute("ds:lad-t", -99)) >= 4) {
                    p.setAttribute("ds:lad-t", c.s.tickCount); c.s.activity = "Climbing down into the maze basement"
                    p.walkingQueue.reset(); p.pulseManager.clear()
                    if (p.location.getDistance(lad.location) > 1.5) { p.properties.teleportLocation = LADDER; return }   // the tile in front of the ladder is not on any route: step onto it
                    p.faceLocation(lad.location)
                    core.game.global.action.ClimbActionHandler.climb(p, core.game.world.update.flag.context.Animation(827), Location(2933, 9640, 0))   // what the maze ladder does
                } else if (lad == null) c.s.activity = "Looking for the ladder to the maze basement"
            }
            here.z == 1 -> {
                if (p.getAttribute("ds:ground-done", false)) {
                    // the doors behind us took their keys: the way back down goes through them, so climb down the first-floor ladder straight away
                    c.s.activity = "Climbing back down through the maze"
                    if (c.s.tickCount - c.s.lastIssued >= 6) { c.s.lastIssued = c.s.tickCount; p.walkingQueue.reset(); p.pulseManager.clear(); p.properties.teleportLocation = Location(2923, 3241, 0) }
                    return
                }
                // the orange door takes the key as it opens (like in the game): once the key has been held, the ghosts are done
                if (c.has(ORANGE, 1)) p.setAttribute("ds:orange-used", true)
                if (!p.getAttribute("ds:orange-used", false)) { c.killIdsFor(setOf(103), ZONE_GHOSTS, ORANGE, 1, "ghost"); return }
                c.goto(ZONE_SKELETONS, 3, "the second floor of the maze")
            }
            else -> {
                // the yellow door takes its key too: once the key has been held (ground-done), only the way down is left
                if (!p.getAttribute("ds:ground-done", false)) {
                    if (!c.has(YELLOW, 1)) { c.killIdsFor(setOf(90), ZONE_SKELETONS, YELLOW, 1, "skeleton"); return }
                    p.setAttribute("ds:ground-done", true)
                }
                c.s.activity = "Climbing back down through the maze"
                if (c.s.tickCount - c.s.lastIssued >= 6) { c.s.lastIssued = c.s.tickCount; p.walkingQueue.reset(); p.pulseManager.clear(); p.properties.teleportLocation = Location(2923, 3241, 0) }
            }
        }
    }

    /** The Oracle's map piece in the Dwarven Mine: four items in the magic door, then the chest behind it. */
    private fun magicPiece(c: QuestCtx) {
        val p = c.p
        val qd = p.savedData.questData
        val missing = DOOR_ITEMS.filter { !qd.getDragonSlayerItem(it.first) }
        if (missing.isNotEmpty()) {
            val need = missing.filter { !c.has(it.second) }
            if (System.getProperty("idlescape.autotest") != null && c.s.tickCount % 40 == 0) println("[DSdbg] ${p.username} magic: missing=${missing.map { it.first }} need=${need.map { it.first }} bank=${need.map { c.s.bank.getAmount(it.second) }}")
            if (need.isNotEmpty()) { c.fetchN(need.map { it.second to 1 }); return }
            if (!c.goto(Location(3049, 9840, 0), 1, "the magic door in the Dwarven Mine")) return
            if (c.s.tickCount - c.s.lastIssued < 3 || isBusy(p)) return
            c.s.lastIssued = c.s.tickCount; c.s.activity = "Putting the items into the magic door"
            for ((name, id) in missing) {
                if (p.inventory.remove(Item(id, 1))) qd.dragonSlayerItems[DOOR_ITEMS.indexOfFirst { it.first == name }] = true
            }
            content.region.misthalin.varrock.quest.dragonslayer.DragonSlayer.handleMagicDoor(p, false)
            return
        }
        if (p.location.x < 3051) {
            if (p.location.x < 3050 && !c.goto(Location(3049, 9840, 0), 1, "the magic door")) return
            val door = RegionManager.getObject(Location(3050, 9839, 0))
            if (door != null && c.s.tickCount - c.s.lastIssued >= 6 && !isBusy(p)) { c.s.lastIssued = c.s.tickCount; c.s.activity = "Opening the magic door"; interact(c.s, door, "open") }
            return
        }
        if (!c.goto(Location(3056, 9841, 0), 1, "the chest in the Dwarven Mine")) return
        val chest = RegionManager.getObject(Location(3057, 9841, 0))
        if (chest != null && c.s.tickCount - c.s.lastIssued >= 3 && !isBusy(p)) { c.s.lastIssued = c.s.tickCount; c.s.activity = "Opening the secret chest"; interact(c.s, chest, "open") }
    }

    /** Nails three planks over the hole in the Lady Lumbridge (the same steps the ship's "repair" option takes). */
    fun repairShip(c: QuestCtx) {
        val p = c.p
        val dock = Location(3047, 3202, 0)       // the hole is in the ship itself: the planks are nailed on from the dock
        if (!c.goto(dock, 3, "the Lady Lumbridge at Port Sarim")) return
        if (c.s.tickCount - c.s.lastIssued < 4 || isBusy(p)) return
        c.s.lastIssued = c.s.tickCount; c.s.activity = "Nailing planks over the hole in the ship"
        val qd = p.savedData.questData
        if (p.inventory.contains(960, 1) && p.inventory.contains(1539, 30) && p.inventory.contains(2347, 1)) {
            if (p.inventory.remove(Item(1539, 30)) && p.inventory.remove(Item(960, 1))) {
                qd.dragonSlayerPlanks = qd.dragonSlayerPlanks + 1
                if (qd.dragonSlayerPlanks >= 3) { qd.setDragonSlayerAttribute("repaired", true); core.api.setVarp(p, 177, 1967876) }
            }
        }
    }

    fun mapAndShip(c: QuestCtx) {
        val p = c.p
        if (owns(c, 1535)) leaveMaze(c)
        if (!owns(c, 1538)) {
            when {
                !owns(c, 1535) -> { mazePiece(c); return }
                !owns(c, 1537) -> { magicPiece(c); return }
            }
            if (!hold(c, 1535) || !hold(c, 1536) || !hold(c, 1537)) return
            if (p.inventory.remove(Item(1535)) && p.inventory.remove(Item(1536)) && p.inventory.remove(Item(1537))) p.inventory.add(Item(1538))
            return
        }
        if (!hold(c, 1538)) return
        c.talk("Ned", NED_DRAYNOR)       // asks him to sail, then shows him the map: stage 30
    }

    fun boardShip(c: QuestCtx) {
        val p = c.p
        c.s.activity = "Dragon Slayer: boarding the Lady Lumbridge"
        if (p.location.z == 1 && p.location.getDistance(SHIP_DECK) < 12.0) { c.talk("Ned", Location(3048, 3209, 1)); return }
        if (!c.goto(Location(3047, 3203, 0), 1, "the gangplank of the Lady Lumbridge")) return
        val plank = RegionManager.getObject(Location(3047, 3205, 0))
        if (plank != null && c.s.tickCount - c.s.lastIssued >= 3 && !isBusy(p)) { c.s.lastIssued = c.s.tickCount; interact(c.s, plank, "cross") }
    }

    /** On Crandor: down the hole, over the wall, Elvarg with the anti-dragon shield on, then back to Oziach. */
    fun crandor(c: QuestCtx) {
        val p = c.p
        val here = p.location
        val onCrandor = here.x in 2780..2900 && (here.y in 3200..3300 || here.y in 9500..9700)
        if (!owns(c, 11279) && !c.has(11279) && c.bankHas(1540) && !p.equipment.containsAtLeastOneItem(1540) && !c.has(1540)) { c.fetchN(listOf(1540 to 1)); return }
        if (owns(c, 11279)) {
            if (!hold(c, 11279)) return
            if (onCrandor) { c.s.activity = "Sailing home from Crandor"; p.properties.teleportLocation = Location(3029, 3217, 0); return }
            c.talk("Oziach", OZIACH); return
        }
        if (here.y < 5000) {
            if (!onCrandor) { c.s.activity = "Dragon Slayer: not on Crandor"; return }
            if (!c.goto(Location(2832, 3255, 0), 1, "the hole on Crandor")) return
            val hole = RegionManager.getObject(Location(2832, 3254, 0))
            if (hole != null && c.s.tickCount - c.s.lastIssued >= 3 && !isBusy(p)) { c.s.lastIssued = c.s.tickCount; c.s.activity = "Climbing down the hole on Crandor"; interact(c.s, hole, "enter") }
            return
        }
        if (!p.equipment.containsAtLeastOneItem(1540)) {
            if (!c.has(1540) && c.bankHas(1540)) { c.fetchN(listOf(1540 to 1)); return }
            val sh = p.inventory.getItem(Item(1540))
            if (sh != null && c.s.tickCount - c.s.lastIssued >= 3 && !isBusy(p)) { c.s.lastIssued = c.s.tickCount; InteractionListeners.run(1540, IntType.ITEM, "wield", p, sh) }
            else if (sh == null) c.s.activity = "Dragon Slayer: the anti-dragon shield is missing"
            return
        }
        if (here.x < 2846) {
            if (!c.goto(WALL, 2, "the wall before Elvarg's lair")) return
            val wall = RegionManager.getObject(Location(2846, 9635, 0)) ?: RegionManager.getObject(Location(2846, 9636, 0))
            if (wall != null && c.s.tickCount - c.s.lastIssued >= 4 && !isBusy(p)) { c.s.lastIssued = c.s.tickCount; c.s.activity = "Climbing over the wall to Elvarg"; interact(c.s, wall, "climb-over") }
            return
        }
        val elvarg = nearestNpc(c.s, 25) { it.id == 742 && it.isActive }
        if (elvarg != null) {
            c.s.activity = "Fighting Elvarg"
            if (!p.inCombat() && c.s.tickCount - c.s.lastIssued >= 3) { c.s.lastIssued = c.s.tickCount; p.attack(elvarg) }
        } else c.goto(Location(2852, 9636, 0), 3, "Elvarg's lair")
    }
}
