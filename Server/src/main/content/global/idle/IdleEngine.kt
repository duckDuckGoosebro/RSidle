package content.global.idle

import core.api.*
import core.game.bots.AIPlayer
import core.game.container.Container
import core.game.interaction.DestinationFlag
import core.game.interaction.MovementPulse
import core.game.interaction.IntType
import core.game.world.map.RegionManager
import core.game.interaction.InteractionListeners
import core.game.node.scenery.Scenery
import core.game.bots.ScriptAPI
import core.game.node.entity.player.Player
import core.game.node.entity.skill.Skills
import core.game.node.item.Item
import core.game.world.map.Location
import core.game.world.map.path.Pathfinder
import core.tools.RandomFunction
import java.util.concurrent.ConcurrentHashMap

/** Foods the idle engine will withdraw and eat, best first. */
val IDLE_FOODS = intArrayOf(
    7946 /*monkfish*/, 385 /*shark*/, 397 /*sea turtle*/, 373 /*swordfish*/, 379 /*lobster*/, 361 /*tuna*/,
    329 /*salmon*/, 333 /*trout*/, 351 /*pike*/, 2142 /*cooked meat*/, 2140 /*cooked chicken*/, 2309 /*bread*/,
    347 /*herring*/, 325 /*sardine*/, 315 /*shrimps*/, 319 /*anchovies*/
)

/** Banks used by the idle engine. The nearest one to the work site is chosen. */
val IDLE_BANKS = listOf(
    Location(3092, 3243, 0), // Draynor
    Location(3185, 3436, 0), // Varrock west
    Location(3253, 3420, 0), // Varrock east
    Location(3013, 3355, 0), // Falador east
    Location(2946, 3368, 0), // Falador west
    Location(3094, 3491, 0), // Edgeville
    Location(2726, 3492, 0), // Seers' Village
    Location(2808, 3441, 0), // Catherby
    Location(3269, 3167, 0), // Al Kharid
    Location(2655, 3283, 0), // Ardougne south
    Location(2612, 3094, 0), // Yanille
    Location(2586, 3420, 0), // Fishing guild
    Location(3208, 3220, 2), // Lumbridge castle
    Location(2330, 3689, 0)  // far fallback
).filter { it.z == 0 }

/** Named places used to describe where the character is / is going. */
private val TOWNS = listOf(
    "Lumbridge" to Location(3222, 3218, 0), "Draynor Village" to Location(3093, 3244, 0), "Varrock" to Location(3213, 3428, 0),
    "Falador" to Location(2965, 3380, 0), "Edgeville" to Location(3094, 3491, 0), "Barbarian Village" to Location(3082, 3420, 0),
    "Al Kharid" to Location(3293, 3174, 0), "Seers' Village" to Location(2725, 3492, 0), "Catherby" to Location(2808, 3441, 0),
    "Ardougne" to Location(2662, 3305, 0), "Yanille" to Location(2606, 3093, 0), "Port Sarim" to Location(3023, 3208, 0),
    "Rimmington" to Location(2957, 3214, 0), "Taverley" to Location(2933, 3451, 0), "Camelot" to Location(2757, 3477, 0),
    "Karamja" to Location(2845, 3170, 0), "Fishing Guild" to Location(2599, 3420, 0), "Gnome Stronghold" to Location(2474, 3436, 0),
    "Wilderness" to Location(3090, 3650, 0), "Mining Guild" to Location(3045, 9760, 0), "Varrock mine" to Location(3285, 3366, 0),
    "Lumbridge Swamp" to Location(3230, 3148, 0), "Rellekka" to Location(2665, 3680, 0), "Brimhaven" to Location(2800, 3180, 0)
)

/** Nearest named place, e.g. "Varrock". */
fun placeName(loc: Location): String = TOWNS.minByOrNull { it.second.getDistance(loc) }?.first ?: "somewhere"

/** "in Varrock" / "near Varrock" / "in the wilds around Varrock", for sentences. */
fun placeDesc(loc: Location): String {
    val t = TOWNS.minByOrNull { it.second.getDistance(loc) } ?: return "somewhere"
    val d = t.second.getDistance(loc)
    return if (d <= 18) "in ${t.first}" else if (d <= 70) "near ${t.first}" else "out in the wilds around ${t.first}"
}

enum class IdleState { PREPARE, TRAVEL, WORK, BANK }

enum class WorkResult { CONTINUE, NEED_BANK, NO_TARGET, DONE, FINISHED }

/** One active idle for one player. */
class IdleSession(val player: Player, val task: IdleTask) {
    var state = IdleState.PREPARE
    var hubIndex = 0
    var bankLoc: Location = IDLE_BANKS[0]
    var stuckTicks = 0
    var lastLoc: Location = player.location
    var walkTarget: Location? = null
    var bestDist = Double.MAX_VALUE
    var missingTicks = 0
    var lastIssued = 0
    var tickCount = 0
    var lastProgressTick = 0
    var chaseTarget: core.game.node.entity.npc.NPC? = null
    var chaseStart = 0
    var qLoc: Location? = null
    var qStill = 0
    var dlgTicks = 0
    var lastUseLoc: Location? = null
    var useStill = 0
    var useTries = 0
    var rescued = false
    var pickTries = 0
    var fastTries = 0
    var rescueTick = -1000
    var incIdx = 0
    var diaryItems: HashMap<Int, Int>? = null
    var diaryStartMs = 0L
    var diaryXp0 = 0L
    var lastIdxRoute: Any? = null
    var lastIdx = -1
    var lastIdxTick = 0
    var useTriesAt: Location? = null
    var qLoc2: Location? = null
    var qIdle = 0
    val ignored = HashMap<core.game.node.entity.npc.NPC, Int>()   // victims we could not reach -> ignore until this tick
    var lastVictim: core.game.node.entity.npc.NPC? = null
    var lastVictimTick = 0
    var lastProgressKey = -1L
    var started = System.currentTimeMillis()
    var bankTrips = 0
    val api = ScriptAPI(player)
    /** The bank this character uses: its own, or its owner's for hired bots (all banks are linked). */
    val bank: Container get() = IdleBots.bankFor(player)
    val tools: Player get() = IdleBots.ownerOf(player) ?: player
    val hub: Location get() = task.hubs[hubIndex % task.hubs.size]
    /** Free-form state for behaviours (e.g. agility step). */
    var step = 0
    /** Human-readable "what am I doing right now", set by the engine and the behaviours. */
    var activity = "Starting up"
    var targetName = ""
    var startXp = 0L
    var startedTick = 0
    var itemsBanked = 0
    // walking (no teleporting): planned route, door/stairs handling
    var route: IdlePathing.Route? = null
    var routeIdx = 0
    var planFuture: java.util.concurrent.Future<IdlePathing.Route?>? = null
    var routeDest: Location? = null
    var noRoute = false
    var replans = 0
    var lastDoorTick = -99
    var finalDest: Location? = null
    var noRouteFor: Location? = null
    var lastHere: Location = player.location
    val badBanks = HashSet<Location>()
    val badClimb = HashSet<Location>()
    var routeEnded = false
    // quest "talk to the people in turn" driver
    var lastTeleTick = -999
    /** ground items we tried to pick up -> how many times (an item that cannot be picked up is given up after a few tries) */
    val lootTries = HashMap<core.game.node.item.GroundItem, Int>()
    /** option prompt (its texts) -> the choices already tried at it: a conversation that loops is explored branch by branch */
    val dlgTried = HashMap<String, MutableSet<Int>>()
    var rotIdx = 0
    var rotAwait = false
    var rotSaw = false
    var rotSince = 0
    var rotStageAt = -1
    // watchdog: how long we have been in the current non-work state
    var watchState = IdleState.PREPARE
    var watchSince = 0
    var watchBest = Double.MAX_VALUE
    /** The "Auto" menu entry this session was started from (it keeps picking the best task for the level). */
    var auto: IdleTask? = null
}

object IdleEngine {
    val sessions = ConcurrentHashMap<String, IdleSession>()
    private const val STUCK_TELEPORT_TICKS = 40
    private const val NO_PROGRESS_TICKS = 150
    /** 60 seconds (one game tick is 0.6 s) without getting closer to where we are going. */
    private const val WATCHDOG_TICKS = 100

    fun active(player: Player): IdleSession? = sessions[player.name]

    fun start(player: Player, task: IdleTask, hubIndex: Int = -1, quiet: Boolean = false, noBank: Boolean = false) {
        if (player !is core.game.bots.AIPlayer && player.getAttribute("idle:off", false)) { if (!quiet) idleNotice(player, "Idle mode is off: turn it on (the Idle button) to start a task."); return }
        val group = task.autoGroup
        if (group == null) { startTask(player, task, hubIndex, quiet, null, noBank); return }
        val owner = IdleBots.ownerOf(player) ?: player
        val best = IdleAuto.best(player, owner, group)
        if (best == null) { if (System.getProperty("idlescape.autotest") != null) println("[Auto] ${player.username}: nothing in $group can be started (reasons: " + IdleCatalog.tasks.filter { it.group == group && it.autoGroup == null }.sortedBy { it.level }.take(3).joinToString { "${it.name}: ${it.blockedReason(player, owner)}" } + ")"); if (!quiet) idleNotice(player, "Nothing in $group can be done yet: level or items are missing."); return }
        startTask(player, best, -1, quiet, task, noBank)
        if (!quiet) idleNotice(player, "Auto $group: best for your level is ${best.name}.")
    }

    private fun startTask(player: Player, task: IdleTask, hubIndex: Int, quiet: Boolean, auto: IdleTask?, noBank: Boolean = false) {
        val owner = IdleBots.ownerOf(player) ?: player
        val restock = player.getAttribute("idle:restock", true) || IdleBots.ownerOf(player) != null && IdleBots.ownerOf(player)!!.getAttribute("idle:restock", true)
        val reason = if (restock) task.blockedReason(player, owner) else task.blockedReasonNoBank(player)
        if (reason != null) {
            if (!quiet) idleNotice(player, "You can\'t do that yet: $reason")
            return
        }
        stop(player, null)
        val s = IdleSession(player, task)
        s.auto = auto
        // the chosen work site; by default the first (the one closest to Lumbridge, so low levels start there)
        if (task.hubs.isNotEmpty()) s.hubIndex = if (hubIndex in task.hubs.indices) hubIndex else 0
        IdleBots.ownerOf(player)?.let { IdleBots.remember(it, player, auto ?: task, if (auto != null) -1 else s.hubIndex) }
        s.bankLoc = nearestBank(if (task.hubs.isEmpty()) player.location else surfaceOf(s.hub))
        // only visit the bank first when something is missing from the inventory/equipment
        val toolsOk = task.tools.all { g -> g.any { player.equipment.containsAtLeastOneItem(it) || player.inventory.contains(it, 1) } }
        val foodOk = !(task.needsFood && task.category == IdleCategory.COMBAT) || foodInInventory(player) != -1
        val coinsOk = task.currency == 0 || s.bank.getAmount(task.currency) == 0
        // changing task always starts with a walk to the nearest bank: pick up tools, supplies, food and the best gear
        val bankFirst = restock && !noBank && task.hubs.isNotEmpty() && (task.category == IdleCategory.SKILLING || task.category == IdleCategory.COMBAT || task.category == IdleCategory.QUESTS)
        s.state = if (!restock || (!bankFirst && toolsOk && foodOk && coinsOk && task.hasInputsReady(player))) {
            if (task.hubs.isEmpty()) IdleState.WORK else IdleState.TRAVEL
        } else IdleState.PREPARE
        s.startXp = totalXp(player)
        // the diary only follows real players and the characters they hired
        if (!owner.isArtificial || System.getProperty("idlescape.diarytest") != null) { s.diaryItems = IdleDiary.snapshot(player); s.diaryStartMs = System.currentTimeMillis(); s.diaryXp0 = s.startXp }
        sessions[player.name] = s
        player.pulseManager.clear()
        player.interfaceManager.close()
        if (!quiet) idleNotice(player, "Idle started: ${task.group} - ${task.name}")
        pushHud(s)
    }

    fun stop(player: Player, why: String?) {
        val s = sessions.remove(player.name) ?: return
        try { IdleDiary.record(s) } catch (e: Exception) { e.printStackTrace() }
        player.pulseManager.clear()
        player.scripts.reset()
        s.task.behaviour.onStop(s)
        if (why != null) IdleBots.ownerOf(player)?.let { IdleBots.remember(it, player, null, 0) }
        IdleBots.viewerFor(player)?.let { idleRaw(it, "${IDLE_MSG}T|") }
        if (why != null && (System.getProperty("idlescape.autotest") != null || System.getProperty("idlescape.dev") != null)) println("[Idle] stop: ${player.username} (${s.task.name}) at ${player.location}: $why | was: ${s.activity} state=${s.state}")
        if (why != null && (why.contains("no walking route") || why.contains("couldn't find anything") || why.contains("stuck on the way"))) IdleAuto.markBad(s.task.id)
        if (why != null) idleNotice(player, "Idle stopped: $why")
    }

    fun nearestBank(loc: Location, exclude: Set<Location> = emptySet()): Location {
        // Al Kharid's bank is behind a toll gate/river: only use it for work that is already on that side
        // only free-to-play banks (Lumbridge castle, Draynor, Al Kharid, Varrock x2 + GE, Edgeville, Falador x2): each work area uses its own nearest one
        // ground-floor banks only: the Lumbridge castle bank is two staircases up and characters kept getting lost on the way
        // (it is still in the Banks tab for walking there by hand)
        val f2p = IdleHubs.banks.filter { b -> b.z == 0 && IdlePlaces.banks.any { it.second.z == b.z && it.second.getDistance(b) < 16 } }.ifEmpty { IdleHubs.banks.filter { it.z == 0 } }
        val usable = f2p.filter { it !in exclude && (!(it.x in 3262..3275 && it.y in 3160..3175) || loc.x >= 3262) }
        return usable.minByOrNull { Location(it.x, it.y, 0).getDistance(Location(loc.x, loc.y, 0)) + (if (it.z != loc.z) 12 else 0) } ?: IDLE_BANKS[0]
    }

    private var statusCounter = 0

    /** Every ~3 minutes: one line per active character in the server log (helps when diagnosing long idles). */
    private fun logStatus() {
        if (System.getProperty("idlescape.autotest") == null && System.getProperty("idlescape.dev") == null) return
        for (s in sessions.values) {
            val p = s.player
            val sk = if (s.task.skill >= 0) s.task.skill else Skills.HITPOINTS
            println("[IdleStatus] ${p.username} | ${s.task.group}: ${s.task.name} | ${s.state.name.lowercase()} | ${Skills.SKILL_NAME[sk]} lvl ${p.skills.getStaticLevel(sk)} (${p.skills.getExperience(sk).toInt()} xp) | inv ${p.inventory.itemCount()}/28 | trips ${s.bankTrips} | ${s.activity} | at ${p.location}")
        }
    }

    /** Called once per game tick for every active session. */
    fun tick() {
        if (++statusCounter % 300 == 0) logStatus()
        for (s in sessions.values) {
            val p = s.player
            try {
                if (p !is AIPlayer && (!p.isActive || p.session == null || !p.session.isActive)) { sessions.remove(p.name); continue }
                process(s)
            } catch (e: Exception) {
                e.printStackTrace()
                stop(p, "an error occurred (${e.javaClass.simpleName})")
            }
        }
    }

    private fun progressKey(p: Player): Long {
        var k = 0L
        for (i in 0 until 24) k += p.skills.getExperience(i).toLong()
        k = k * 31 + p.inventory.itemCount()
        k = k * 31 + IdleBots.bankFor(p).itemCount()
        return k
    }

    private fun process(s: IdleSession) {
        val p = s.player
        val task = s.task
        s.tickCount++
        if (s.state == IdleState.WORK && s.tickCount % 60 == 0) IdlePets.roll(s)
        if (s.tickCount % 3 == 0) pushHud(s)
        // "Auto" sessions move up to a better task when the level allows it
        val autoTask = s.auto
        if (autoTask != null && s.tickCount % 150 == 0) {
            val better = IdleAuto.best(p, s.tools, autoTask.autoGroup ?: "")
            if (better != null && better !== s.task && better.level > s.task.level) { startTask(p, better, -1, true, autoTask); return }
        }
        // level-up boxes and other dialogs need a click the player can't make: dismiss them
        if (!task.behaviour.usesDialogue && (p.dialogueInterpreter.dialogue != null || p.interfaceManager.hasChatbox())) {
            // a staircase that asks "climb up or climb down?": answer it with the way our route goes, instead of closing it
            val opts = p.getAttribute<Array<String>?>("idle:opts", null)
            if (p.dialogueInterpreter.dialogue != null && opts != null && opts.any { it.contains("climb", true) } && IdleDialogue.drive(s, emptyList())) return
            p.dialogueInterpreter.close()
            p.interfaceManager.closeChatbox()
        }
        // a locked player (a quest finale or cutscene) does nothing, except that a quest keeps clicking through its dialogue,
        // otherwise the cutscene never ends and the lock never lifts
        if ((p.locks.isMovementLocked || p.isTeleporting) && !(task.behaviour.usesDialogue && p.dialogueInterpreter.dialogue != null)) return

        // watchdog (permanent safety net): a character that gets no closer to its bank / work site for 60 seconds is stuck in some
        // way nobody foresaw (a door, a staircase question, a crowd...). Let go of everything and try another bank / site.
        // (Only "no progress" counts, so a long walk that keeps getting closer is never interrupted.)
        if (s.state != s.watchState) { s.watchState = s.state; s.watchSince = s.tickCount; s.watchBest = Double.MAX_VALUE }
        else if (s.state != IdleState.WORK) {
            var goal = if (s.state == IdleState.TRAVEL) s.hub else s.bankLoc
            // on the way to an underground site the real target is the way down (the entrance), not the straight-line distance
            if (IdlePathing.isUnderground(goal) && !IdlePathing.isUnderground(p.location)) goal = IdlePathing.entranceFor(goal)?.surface ?: goal
            val metric = Location(goal.x, goal.y, 0).getDistance(Location(p.location.x, p.location.y, 0)) + 25.0 * Math.abs(goal.z - p.location.z)
            if (metric < s.watchBest - 3.0) { s.watchBest = metric; s.watchSince = s.tickCount }
            else if (s.tickCount - s.watchSince > WATCHDOG_TICKS) {
                s.watchSince = s.tickCount; s.watchBest = Double.MAX_VALUE
                val r = s.route
                val st = r?.steps?.getOrNull(s.routeIdx)
                println("[Idle] watchdog: ${p.username} made no progress for 60s ${s.state.name.lowercase()} at ${p.location} (${s.activity}) for ${task.name}" +
                    " | route ${s.routeIdx}/${r?.steps?.size} step=${st?.loc} use=${st?.use?.name}@${st?.use?.location} door=${st?.door?.name}@${st?.door?.location} final=${s.finalDest} stuck=${s.stuckTicks} replans=${s.replans} noRoute=${s.noRoute} moving=${p.walkingQueue.isMoving} dlg=${p.dialogueInterpreter.dialogue != null}")
                p.pulseManager.clear(); p.scripts.reset(); p.walkingQueue.reset()
                p.dialogueInterpreter.close(); p.interfaceManager.closeChatbox()
                resetRoute(s)
                if (s.state == IdleState.TRAVEL) { relocate(s); return }
                s.badBanks.add(s.bankLoc)
                if (s.badBanks.size >= 4) { stop(p, "stuck on the way to a bank"); return }
            }
        }

        // keep running; the energy drain is reduced by 40% in WalkingQueue
        if (!p.settings.isRunToggled && p.settings.runEnergy > 15.0) p.settings.isRunToggled = true

        // progress tracking
        val key = progressKey(p)
        if (key != s.lastProgressKey) { s.lastProgressKey = key; s.lastProgressTick = s.tickCount }
        if (s.state == IdleState.WORK && !task.behaviour.selfPaced && s.tickCount - s.lastProgressTick > (if (s.task.category == IdleCategory.COMBAT) NO_PROGRESS_TICKS * 4 else NO_PROGRESS_TICKS)) {
            s.lastProgressTick = s.tickCount
            if (!relocate(s)) return
        }

        // keep levels in check: a task can become impossible (e.g. level drain, ran out of items)
        if (s.state == IdleState.WORK) {
            if (eatIfNeeded(s)) return
        }

        when (s.state) {
            IdleState.PREPARE, IdleState.BANK -> doBank(s)
            IdleState.TRAVEL -> doTravel(s)
            IdleState.WORK -> doWork(s)
        }
    }

    // ---- food ----
    fun foodInInventory(p: Player): Int = IDLE_FOODS.firstOrNull { p.inventory.contains(it, 1) } ?: -1

    private fun eatIfNeeded(s: IdleSession): Boolean {
        val p = s.player
        val max = p.skills.getStaticLevel(Skills.HITPOINTS)
        val hp = p.skills.lifepoints
        if (hp > max * 0.55) return false
        val food = foodInInventory(p)
        if (food != -1) {
            s.activity = "Eating ${getItemName(food)} (HP $hp/$max)"
            if (!p.locks.isInteractionLocked) s.api.forceEat(food)
            return true
        }
        // out of food: danger only matters for tasks that hurt you
        if (s.task.needsFood) {
            if (hp <= max * 0.35 || s.task.category == IdleCategory.COMBAT) {
                s.state = IdleState.BANK
                p.pulseManager.clear()
                p.scripts.reset()
                idleNotice(p, "Out of food. Heading to the bank.")
                s.activity = "Out of food, heading to the bank"
                return true
            }
        }
        return false
    }

    // ---- walking: never teleports; routes, doors, stairs, ladders ----
    /** Take a short local step toward [dest] (tries a few nearby targets so small obstacles are routed around). */
    private fun stepToward(p: Player, dest: Location): Boolean {
        val here = p.location
        val dx = (dest.x - here.x).toDouble()
        val dy = (dest.y - here.y).toDouble()
        val dist = Math.sqrt(dx * dx + dy * dy)
        val ux = if (dist == 0.0) 0.0 else dx / dist
        val uy = if (dist == 0.0) 0.0 else dy / dist
        val z = here.z
        val steps = if (dist <= 22) doubleArrayOf(dist) else doubleArrayOf(22.0, 16.0, 10.0, 6.0)
        val sides = intArrayOf(0, 3, -3, 6, -6, 10, -10)
        for (len in steps) {
            for (side in sides) {
                val tx = (here.x + ux * len - uy * side).toInt()
                val ty = (here.y + uy * len + ux * side).toInt()
                val target = Location(tx, ty, z)
                if (target == here) continue
                val path = Pathfinder.find(p, target, true, Pathfinder.SMART)
                if (!path.isSuccessful || path.points.isEmpty()) continue
                val last = path.points.last
                if (last.x == here.x && last.y == here.y) continue
                p.walkingQueue.reset()
                while (path.points.isNotEmpty()) {
                    val pt = path.points.pop()
                    p.walkingQueue.addPath(pt.x, pt.y)
                }
                return true
            }
        }
        return false
    }

    private fun resetRoute(s: IdleSession) {
        s.route = null; s.routeIdx = 0; s.planFuture = null; s.routeDest = null
        s.noRoute = false; s.noRouteFor = null; s.replans = 0; s.stuckTicks = 0; s.routeEnded = false
    }

    /** There is no way to walk to where we are ultimately heading. */
    private fun giveUp(s: IdleSession) {
        s.noRoute = true; s.noRouteFor = s.finalDest
        if (System.getProperty("idlescape.autotest") != null || System.getProperty("idlescape.dev") != null) println("[Idle] give up: ${s.player.name} at ${s.player.location} -> final ${s.finalDest}, sub ${s.routeDest}, replans=${s.replans}, activity=${s.activity}")
    }

    private fun hasOption(o: Scenery, opt: String): Boolean = try { o.definition.hasAction(opt) } catch (e: Exception) { false }

    @Volatile private var lastTollMs = 0L
    @Volatile private var lastTollBy = ""

    private fun openDoor(s: IdleSession, door: Scenery) {
        s.lastDoorTick = s.tickCount
        val crossing = door.name.lowercase().contains("ditch")
        s.activity = if (crossing) "Crossing the ${door.name.lowercase()}" else "Opening the ${door.name.lowercase()}"
        val tollObj = if (IdlePathing.isToll(door)) door else IdlePathing.tollNear(door.location)
        if (tollObj != null) {
            // one at a time: the gate opens for a single walker, a crowd just blocks it
            val nowMs = System.currentTimeMillis()
            if (nowMs - lastTollMs < 4500 && lastTollBy != s.player.name) { s.lastDoorTick = s.tickCount - 5; return }
            lastTollMs = nowMs; lastTollBy = s.player.name
            // pay the toll: 10 coins from the bank if the pockets are empty
            val pl = s.player
            if (pl.inventory.getAmount(995) < 10) { val take = minOf(1000, s.bank.getAmount(995)); if (take > 0 && s.bank.remove(Item(995, take))) pl.inventory.add(Item(995, take)) }
            val opt = tollObj.definition.options?.firstOrNull { it != null && it.lowercase().startsWith("pay-toll") } ?: "open"
            s.activity = "Paying the toll"
            useScenery(s, tollObj, opt)
            return
        }
        useScenery(s, door, if (crossing) "cross" else "open")
    }

    /** Open any closed door/gate right next to the player (used when stuck). */
    private fun openNearbyDoor(s: IdleSession): Boolean {
        val h = s.player.location
        for (r in 1..2) for (dx in -r..r) for (dy in -r..r) {
            val d = IdlePathing.doorAt(h.x + dx, h.y + dy, h.z) ?: continue
            openDoor(s, d)
            return true
        }
        return false
    }

    /** Walk the planned route to [dest] (a sub-goal such as a staircase, or the final goal). */
    private fun followRoute(s: IdleSession, dest: Location) {
        val p = s.player
        val here = p.location
        if (s.routeDest != dest) { val keep = s.finalDest; resetRoute(s); s.finalDest = keep; s.routeDest = dest }
        if (s.noRoute) return
        if (s.route == null) {
            val f = s.planFuture
            if (f == null) { s.planFuture = IdlePathing.planAsync(here, dest); s.activity = "Planning a walking route"; return }
            if (!f.isDone) { s.activity = "Planning a walking route"; return }
            val r = try { f.get() } catch (e: Exception) { null }
            s.planFuture = null
            if (r == null) {
                // upper floors have no collision data to plan on: a short hop on the same floor is made directly
                if (here.z > 0 && dest.z == here.z && here.getDistance(dest) <= 25.0 && ++s.replans >= 1) {
                    resetRoute(s); p.walkingQueue.reset(); p.pulseManager.clear()
                    p.properties.teleportLocation = dest
                    return
                }
                if (++s.replans >= 2) {
                    // boxed in on a spot that is cut off from the rest of the map (an exit ladder that comes up in a walled corner): set down in the nearest town
                    if (s.tickCount - s.rescueTick > 200) {
                        s.rescueTick = s.tickCount; s.replans = 0
                        val below = Location(here.x, here.y, 0)
                        val town = if (here.z > 0 && RegionManager.getClippingFlag(below) and 0x220100 == 0) below else if (IdlePathing.isUnderground(here)) IdleBots.SPAWN else listOf(Location(3213, 3428, 0), Location(3222, 3218, 0), Location(3092, 3243, 0), Location(2965, 3380, 0), Location(3094, 3491, 0), Location(3269, 3167, 0)).minByOrNull { it.getDistance(here) }!!
                        resetRoute(s); p.walkingQueue.reset(); p.pulseManager.clear(); p.properties.teleportLocation = town
                        return
                    }
                    giveUp(s)
                }
                return
            }
            s.route = r; s.routeIdx = 0; s.stuckTicks = 0; s.lastHere = here
        }
        val route = s.route!!
        // skip waypoints already reached on this floor
        while (s.routeIdx < route.steps.size) {
            val st = route.steps[s.routeIdx]
            if (st.door == null && st.use == null) {
                if (here.z != st.loc.z) { s.route = null; return }              // floor changed unexpectedly: replan
                if (here.withinDistance(st.loc, 2)) { s.routeIdx++; continue }
            }
            break
        }
        if (s.routeIdx >= route.steps.size) { s.routeEnded = true; return }
        val step = route.steps[s.routeIdx]
        // a safety net for map quirks: a route that has not advanced for a minute is helped along by a few tiles
        if (s.lastIdxRoute !== route || s.lastIdx != s.routeIdx) { s.lastIdxRoute = route; s.lastIdx = s.routeIdx; s.lastIdxTick = s.tickCount }
        else if (s.tickCount - s.lastIdxTick > 100 && step.use == null && !p.walkingQueue.isMoving) {
            val tgt = (if (step.door != null) route.steps.getOrNull(s.routeIdx + 1)?.loc else null) ?: step.loc
            s.lastIdxTick = s.tickCount
            if (tgt.z == here.z && here.getDistance(tgt) <= 16.0 && RegionManager.getClippingFlag(tgt) and 0x220100 == 0) {
                p.walkingQueue.reset(); p.pulseManager.clear(); p.properties.teleportLocation = tgt; resetRoute(s); return
            }
        }
        // stairs / ladders on the planned route
        val use = step.use
        if (use != null && step.arrival != null && here.z == step.arrival.z && here.getDistance(step.arrival) <= 3.0) { s.routeIdx++; s.stuckTicks = 0; return }   // crossed (monkey bars)
        if (use != null) {
            if (here.z != step.loc.z) { s.routeIdx++; s.stuckTicks = 0; return }   // we are on the other floor now
            if (here.withinDistance(step.loc, 2) || here.getDistance(use.location) <= 5.0) {
                // standing next to the stairs but "walking" nowhere (the waypoint tile is not really reachable): use them from here
                if (here == s.lastUseLoc) s.useStill++ else { s.useStill = 0; s.lastUseLoc = here }
                if (s.useStill > 8) { s.useStill = 0; p.walkingQueue.reset(); p.pulseManager.clear(); p.scripts.reset() }
                if (s.tickCount - s.lastIssued >= 3 && !isBusy(p)) {
                    s.activity = "${if (step.option == "climb-up") "Climbing up" else "Climbing down"} the ${use.name.lowercase()}"
                    if (s.useTriesAt != use.location) { s.useTriesAt = use.location; s.useTries = 0 }
                    if (++s.useTries > 6 && step.option != "swing across") {
                        // the stairs do not respond (a quirk of this one): step to the next floor beside them
                        val tz = here.z + (if (step.option == "climb-up") 1 else -1)
                        var to: Location? = null
                        loop@ for (r in 1..2) for (dx in -r..r) for (dy in -r..r) {
                            val l = Location(use.location.x + dx, use.location.y + dy, tz)
                            if (RegionManager.getClippingFlag(l) and 0x220100 == 0) { to = l; break@loop }
                        }
                        s.useTries = 0
                        if (to != null) { p.walkingQueue.reset(); p.pulseManager.clear(); p.properties.teleportLocation = to; resetRoute(s); return }
                    }
                    useScenery(s, use, step.option ?: "climb-up")
                }
                return
            }
        }
        val door = step.door
        // the Wilderness ditch moves us past it: once we have used it and stand on the far side, the step is done
        if (door != null && door.name.lowercase().contains("ditch") && s.lastDoorTick >= 0 && s.tickCount - s.lastDoorTick in 2..25 &&
            here.z == step.loc.z && here.getDistance(door.location) <= 3.6 && here.getDistance(step.loc) > 2.5) { s.routeIdx++; s.stuckTicks = 0; return }
        if (door != null && here.z == step.loc.z && here.withinDistance(step.loc, 2)) {
            if (s.tickCount - s.lastDoorTick >= 6) openDoor(s, door)
            else if (s.tickCount - s.lastDoorTick >= 3) s.routeIdx++   // opened: carry on through it
            return
        }
        if (here == s.lastHere && !p.walkingQueue.isMoving) s.stuckTicks++ else { s.stuckTicks = 0; s.lastHere = here }
        if (!p.walkingQueue.isMoving) {
            if (!stepToward(p, step.loc) || s.stuckTicks > 6) { if (s.tickCount - s.lastDoorTick >= 4) openNearbyDoor(s) }
        }
        if (s.stuckTicks > 25) { s.route = null; s.stuckTicks = 0; if (++s.replans >= 3) giveUp(s) }
    }

    /** The staircase/ladder that best serves getting from here to [dest]: close to us AND close to where we are going. */
    private fun pickClimb(s: IdleSession, up: Boolean, radius: Int, dest: Location): Scenery? {
        val here = s.player.location
        val key = if (up) "climb-up" else "climb-down"
        var best: Scenery? = null
        var bestScore = Double.MAX_VALUE
        for (o in RegionManager.forId(here.regionId).assembleObjectList(here.z)) {
            if (!o.isActive) continue
            val n = o.name.lowercase()
            if (!(n.contains("stair") || n.contains("ladder") || n.contains("trapdoor") || n.contains("manhole"))) continue
            if (!(hasOption(o, key) || hasOption(o, "climb"))) continue
            if (o.location in s.badClimb) continue
            val d = o.location.getDistance(here)
            if (d > radius) continue
            val toDest = Location(o.location.x, o.location.y, 0).getDistance(Location(dest.x, dest.y, 0))
            val score = 3.0 * d + toDest   // nearby staircases are on the floor we are standing on; far ones may be in another building
            if (score < bestScore) { best = o; bestScore = score }
        }
        return best
    }

    /** Walk up to a staircase/ladder and use it. Never skips the walk. */
    private fun climb(s: IdleSession, up: Boolean, radius: Int, dest: Location): Boolean {
        val p = s.player
        val key = if (up) "climb-up" else "climb-down"
        val node = pickClimb(s, up, radius, dest) ?: return false
        val here = p.location
        val dist = here.getDistance(node.location)
        if (dist > 2.5) {
            s.activity = "Walking to the ${node.name.lowercase()} (${Math.round(dist)} tiles)"
            // close to the ladder but not getting there (a blocked tile on the way): be put next to it
            if (here == s.lastUseLoc) s.useStill++ else { s.useStill = 0; s.lastUseLoc = here }
            if (s.useStill > 40 && dist <= 12.0) {
                s.useStill = 0
                var to: Location? = null
                loop@ for (r in 1..2) for (dx in -r..r) for (dy in -r..r) {
                    val l = Location(node.location.x + dx, node.location.y + dy, node.location.z)
                    if ((dx != 0 || dy != 0) && RegionManager.getClippingFlag(l) and 0x220100 == 0) { to = l; break@loop }
                }
                if (to != null) { p.walkingQueue.reset(); p.pulseManager.clear(); p.properties.teleportLocation = to; resetRoute(s); return true }
            }
            if (dist > 14) {
                followRoute(s, Location(node.location.x, node.location.y, here.z))
                if (s.noRoute && s.noRouteFor == s.finalDest) { s.badClimb.add(node.location); resetRoute(s) }   // not connected: try the next staircase
                return true
            }
            if (!p.walkingQueue.isMoving && !p.pulseManager.hasPulseRunning()) {
                p.pulseManager.run(object : MovementPulse(p, node, DestinationFlag.OBJECT) { override fun pulse(): Boolean = true })
            }
            return true
        }
        if (s.tickCount - s.lastIssued < 3 || isBusy(p)) return true
        s.activity = "${if (up) "Climbing up" else "Climbing down"} the ${node.name.lowercase()}"
        useScenery(s, node, if (hasOption(node, key)) key else "climb")
        return true
    }

    private fun useEntrance(s: IdleSession, e: IdlePathing.Entrance): Boolean {
        val p = s.player
        if (s.tickCount - s.lastIssued < 3 || isBusy(p)) return true
        val node = nearestScenery(s, 8) { o -> o.name.lowercase().contains(e.object_) && (hasOption(o, "climb-down") || hasOption(o, "open")) }
        if (System.getProperty("idlescape.autotest") != null && s.tickCount % 60 == 0) println("[Entrance] ${p.username} at ${p.location}: entrance ${e.name} ladder node=${node?.id}@${node?.location} dist=${node?.location?.getDistance(p.location)}")
        if (node == null) return false
        if (p.location.getDistance(node.location) > 3.5) { followRoute(s, Location(node.location.x, node.location.y, p.location.z)); return true }
        s.activity = "Going down the ${e.object_} to ${e.name}"
        useScenery(s, node, if (hasOption(node, "climb-down")) "climb-down" else "open")
        return true
    }

    /** Underground places use the bank near their entrance. */
    private fun surfaceOf(l: Location): Location = if (IdlePathing.isUnderground(l)) IdlePathing.entranceFor(l)?.surface ?: l else l

    private fun changeLevel(s: IdleSession, dest: Location) {
        val p = s.player
        val here = p.location
        val underHere = IdlePathing.isUnderground(here)
        val underDest = IdlePathing.isUnderground(dest)
        if (!underHere && underDest) {
            val e = IdlePathing.entranceFor(dest)
            if (e == null) { giveUp(s); return }
            if (here.z != 0) { if (!climb(s, false, 40, dest)) giveUp(s); return }
            if (here.getDistance(e.surface) <= 5.0 || s.routeEnded) { if (!useEntrance(s, e)) giveUp(s); return }
            followRoute(s, e.surface)
            return
        }
        if (underHere && !underDest) {
            // far from any ladder: walk (underground) to the arrival point of the nearest known entrance first, then climb out there
            val e = IdlePathing.ENTRANCES.minByOrNull { it.arrival.getDistance(here) }?.takeIf { it.arrival.getDistance(here) < 200 }
            if (e != null && here.getDistance(e.arrival) > 10.0 && pickClimb(s, true, 40, dest) == null) { followRoute(s, e.arrival); return }
            if (!climb(s, true, 60, dest)) giveUp(s); return
        }
        // same layer, different floor: the route planner works out which stairs/ladders to use
        followRoute(s, dest)
    }

    // ---- magic travel: teleport spells instead of a long walk (toggle "Tele", needs the Magic level and the runes) ----
    class Tele(val name: String, val spell: Int, val level: Int, val dest: Location, val runes: List<Pair<Int, Int>>)
    val TELES = listOf(
        Tele("Varrock Teleport", content.global.skill.magic.spellconsts.Modern.VARROCK_TELEPORT, 25, Location(3213, 3424, 0), listOf(554 to 1, 556 to 3, 563 to 1)),
        Tele("Lumbridge Teleport", content.global.skill.magic.spellconsts.Modern.LUMBRIDGE_TELEPORT, 31, Location(3221, 3219, 0), listOf(557 to 1, 556 to 3, 563 to 1)),
        Tele("Falador Teleport", content.global.skill.magic.spellconsts.Modern.FALADOR_TELEPORT, 37, Location(2965, 3378, 0), listOf(555 to 1, 556 to 3, 563 to 1))
    )

    /** The runes the toggle takes along from the bank (for a few casts of each teleport). */
    val TELE_RUNES = listOf(554 to 10, 555 to 10, 556 to 40, 557 to 10, 563 to 30)

    /** Casts the teleport that brings [s]'s character clearly closer to [dest]; true when it did. */
    private fun tryTeleport(s: IdleSession, dest: Location): Boolean {
        val p = s.player
        if (!s.tools.getAttribute("idle:magictravel", false)) return false
        if (p.location.z != 0 || dest.z != 0 || IdlePathing.isUnderground(p.location) || IdlePathing.isUnderground(dest)) return false
        if (s.tickCount - s.lastTeleTick < 30 || p.locks.isMovementLocked || p.isTeleporting) return false
        val now = p.location.getDistance(dest)
        if (now < 90) return false
        val magic = p.skills.getStaticLevel(Skills.MAGIC)
        val best = TELES.filter { t -> magic >= t.level && t.runes.all { (id, n) -> p.inventory.getAmount(id) >= n } }
            .minByOrNull { it.dest.getDistance(dest) } ?: return false
        if (best.dest.getDistance(dest) > now - 60) return false      // only when it saves a real walk
        s.lastTeleTick = s.tickCount
        s.activity = "Casting ${best.name}"
        p.pulseManager.clear(); p.walkingQueue.reset()
        content.global.skill.magic.SpellListeners.run(best.spell, content.global.skill.magic.SpellListener.NONE, "modern", p)
        resetRoute(s)
        return true
    }

    /** Walk (through gates and doors) to within [within] tiles of [dest]; true once there. */
    fun approach(s: IdleSession, dest: Location, within: Int): Boolean = walkNear(s, dest, within)

    fun clearRoute(s: IdleSession) = resetRoute(s)

    private fun walkNear(s: IdleSession, dest: Location, within: Int): Boolean {
        val here = s.player.location
        s.finalDest = dest
        if (here.z == dest.z && here.withinDistance(dest, within)) { resetRoute(s); return true }
        // the planned route has ended close to the target (the last tiles may be blocked): that is near enough
        if (here.z == dest.z && s.routeEnded && s.routeDest == dest && here.getDistance(dest) <= within + 3.5) { resetRoute(s); return true }
        // the fastest way: a bank teleporter when it saves a real walk, or when there is no way on foot at all
        if (here.z == 0 && dest.z == 0 && !IdlePathing.isUnderground(here) && !IdlePathing.isUnderground(dest) && s.fastTries < 3) {
            val d = here.getDistance(dest)
            val cutOff = s.noRoute && s.noRouteFor == dest
            if ((d > 70.0 || cutOff) && IdleTeleporters.fastTo(IdleBots.ownerOf(s.player) ?: s.player, s.player, dest, allowUnlock = cutOff || d > 250.0)) {
                s.fastTries++; resetRoute(s); return false
            }
        }
        if (s.noRoute && s.noRouteFor == dest) return false
        // inside a runecrafting altar: leave through the portal (or, if it does not work, be sent home)
        if (here.z == 0 && here.y in 4600..5200 && (dest.y < 4600 || dest.y > 5200)) { leaveAltar(s); return false }
        // leaving the Gnome Stronghold (from any floor): sent back to Draynor for free
        if (here.x in 2380..2530 && here.y in 3380..3520 && !(dest.x in 2380..2530 && dest.y in 3380..3520) && here.y < 5000) {
            resetRoute(s); s.player.walkingQueue.reset(); s.player.pulseManager.clear(); s.player.properties.teleportLocation = Location(3092, 3243, 0); return false
        }
        // mid-way on the gnome course (up on the trees and ropes) there is no route down: step back to the start
        if (here.z > 0 && dest.z == 0 && here.x in 2380..2530 && here.y in 3380..3520 && dest.x in 2380..2530 && dest.y in 3380..3520) {
            resetRoute(s); s.player.walkingQueue.reset(); s.player.pulseManager.clear(); s.player.properties.teleportLocation = dest; return false
        }
        // the Gnome Stronghold has no walking route from the mainland: the Draynor gnome sends us in, and out again for free
        if (here.z == 0 && dest.z == 0) {
            val inHere = inGnome(here); val inDest = inGnome(dest)
            if (!inHere && inDest) {
                val err = IdleTeleporters.gnomeGo(IdleBots.ownerOf(s.player) ?: s.player, s.player, stopTask = false)
                if (err != null) { idleNotice(s.player, err); giveUp(s) } else resetRoute(s)
                return false
            }
            if (inHere && !inDest) { resetRoute(s); s.player.walkingQueue.reset(); s.player.pulseManager.clear(); s.player.properties.teleportLocation = Location(3092, 3243, 0); return false }
        }
        if (onKaramja(here) != onKaramja(dest) && here.z == 0 && dest.z == 0 && !IdlePathing.isUnderground(here) && !IdlePathing.isUnderground(dest)) { takeFerry(s, onKaramja(dest)); return false }
        if (tryTeleport(s, dest)) return false
        if (IdlePathing.isUnderground(here) != IdlePathing.isUnderground(dest)) { changeLevel(s, dest); return false }
        followRoute(s, dest)
        return false
    }

    private fun leaveAltar(s: IdleSession) {
        val p = s.player
        s.activity = "Leaving the altar"
        if (s.tickCount - s.lastIssued < 4 || isBusy(p)) return
        if (++s.useTries > 6) { s.useTries = 0; resetRoute(s); p.walkingQueue.reset(); p.pulseManager.clear(); p.properties.teleportLocation = IdleBots.SPAWN; return }
        val portal = nearestScenery(s, 30) { it.name.lowercase().contains("portal") }
        if (portal != null) { if (p.location.getDistance(portal.location) > 2.5) followRoute(s, Location(portal.location.x, portal.location.y, 0)) else { s.lastIssued = s.tickCount; useScenery(s, portal, "use") } }
        else { s.lastIssued = s.tickCount }
    }

    private fun inGnome(l: Location) = l.z == 0 && l.x in 2380..2530 && l.y in 3380..3520

    private fun onKaramja(l: Location) = l.x in 2740..2960 && l.y in 2870..3200

    /** Port Sarim <-> Karamja: walk to the seaman (or the customs officer on Musa Point) and pay the 30 coin fare. */
    private fun takeFerry(s: IdleSession, toKaramja: Boolean) {
        val p = s.player
        val pier = if (toKaramja) Location(3029, 3218, 0) else Location(2954, 3147, 0)
        s.activity = if (toKaramja) "Heading to the Port Sarim ship" else "Heading to the Musa Point ship"
        if (p.location.getDistance(pier) > 4.5) { followRoute(s, pier); return }
        if (s.tickCount - s.lastIssued < 4 || isBusy(p)) return
        if (p.inventory.getAmount(995) < 30) { val take = minOf(1000, s.bank.getAmount(995)); if (take > 0 && s.bank.remove(Item(995, take))) p.inventory.add(Item(995, take)) }
        val ids = if (toKaramja) setOf(376, 377, 378) else setOf(380, 381)
        val npc = nearestNpc(s, 10) { it.id in ids }
        if (npc == null) { giveUp(s); return }
        s.activity = "Paying the ship fare to ${if (toKaramja) "Karamja" else "the mainland"}"
        if (!interact(s, npc, "pay-fare")) giveUp(s)
    }

    private fun doTravel(s: IdleSession) {
        val p = s.player
        if (s.task.hubs.isEmpty()) { s.state = IdleState.WORK; return }
        s.activity = "Running to the work site ${placeDesc(s.hub)} (${distTo(p, s.hub)} tiles left)"
        if (s.noRoute && s.noRouteFor == s.hub) { noWayTo(s, placeDesc(s.hub)); return }
        if (walkNear(s, s.hub, 4)) {
            s.state = IdleState.WORK
            s.missingTicks = 0
            s.lastProgressTick = s.tickCount
            s.task.behaviour.onArrive(s)
        }
    }

    /** The chosen place can't be reached on foot: try the next place, or stop. */
    private fun noWayTo(s: IdleSession, what: String) {
        if (s.task.hubs.size <= 1) { stop(s.player, "there is no walking route to $what"); return }
        idleNotice(s.player, "No walking route to $what, trying the next place.")
        relocate(s)
    }

    private fun relocate(s: IdleSession): Boolean {
        s.hubIndex++
        s.missingTicks = 0
        if (s.hubIndex >= s.task.hubs.size * 2) {
            stop(s.player, "couldn't find anything to do for ${s.task.name}")
            return false
        }
        resetRoute(s)
        s.player.pulseManager.clear()
        s.player.scripts.reset()
        s.activity = "Nothing found here, moving to the next work site"
        s.state = IdleState.TRAVEL
        return true
    }

    // ---- work ----
    private fun doWork(s: IdleSession) {
        val p = s.player
        val task = s.task
        val reason = task.blockedReasonNoBank(p)
        if (reason != null) { stop(p, reason); return }
        s.activity = "Working"
        when (task.behaviour.work(s)) {
            WorkResult.CONTINUE -> {}
            WorkResult.NEED_BANK -> { s.state = IdleState.BANK; p.pulseManager.clear(); p.scripts.reset() }
            WorkResult.NO_TARGET -> {
                s.missingTicks++
                if (s.missingTicks > 50) relocate(s)
            }
            WorkResult.FINISHED -> {}
            WorkResult.DONE -> {
                if (task.inputs.isNotEmpty() || task.needsFood) { s.state = IdleState.BANK } else relocate(s)
            }
        }
    }

    // ---- banking ----
    private fun doBank(s: IdleSession) {
        val p = s.player
        val task = s.task
        // the first bank trip goes to the bank that serves the work site; later trips use the bank nearest to where the character is
        s.bankLoc = nearestBank(if (s.state == IdleState.PREPARE && task.hubs.isNotEmpty()) surfaceOf(s.hub) else surfaceOf(p.location), s.badBanks)
        if (s.noRoute && s.noRouteFor == s.bankLoc) {
            s.badBanks.add(s.bankLoc); resetRoute(s)
            if (s.badBanks.size >= 4) { stop(p, "no walking route to any bank"); return }
            idleNotice(p, "No walking route to the ${placeName(s.bankLoc)} bank, trying another.")
            return
        }
        s.activity = "Running to the ${placeName(s.bankLoc)} bank to ${if (s.state == IdleState.PREPARE) "restock" else "deposit and restock"} (${distTo(p, s.bankLoc)} tiles left)"
        if (!walkNear(s, s.bankLoc, 3)) return
        s.activity = "Banking: depositing and restocking"
        p.pulseManager.clear()
        p.scripts.reset()
        s.bankTrips++
        s.itemsBanked += p.inventory.itemCount()

        val keep = task.keepIds()
        // deposit everything that isn't a tool we want to keep
        if (task.deposit) for (item in p.inventory.toArray()) {
            item ?: continue
            if (keep.contains(item.id)) continue
            if (item.id == 995) continue // coins
            val n = p.inventory.getAmount(item.id)
            if (p.inventory.remove(Item(item.id, n))) s.bank.add(Item(item.id, n))
        }
        // currency (shop trips): grab everything from the bank
        if (task.currency > 0) {
            val n = s.bank.getAmount(task.currency)
            if (n > 0 && s.bank.remove(Item(task.currency, n))) p.inventory.add(Item(task.currency, n))
        }
        // tools
        for (group in task.tools) {
            if (group.any { p.equipment.containsAtLeastOneItem(it) || p.inventory.contains(it, 1) }) continue
            val boss = s.tools
            if (boss !== p) {
                // hired bots borrow a copy of the owner's tool (bank, inventory or worn), so tools are never "used up"
                val have = IdleGear.bestTool(group, if (task.skill >= 0) p.skills.getStaticLevel(task.skill) else 1) { s.bank.contains(it, 1) || boss.inventory.contains(it, 1) || boss.equipment.containsAtLeastOneItem(it) } ?: continue
                p.inventory.add(Item(have, 1))
            } else {
                val have = IdleGear.bestTool(group, if (task.skill >= 0) p.skills.getStaticLevel(task.skill) else 1) { s.bank.contains(it, 1) } ?: continue
                if (s.bank.remove(Item(have, 1))) p.inventory.add(Item(have, 1))
            }
        }
        // inputs: fill the inventory with the first input in the bank
        if (task.inputs.isNotEmpty()) {
            for (input in task.inputs) {
                val id = input.ids.firstOrNull { s.bank.contains(it, input.perCycle) } ?: continue
                val room = p.inventory.freeSlots() - (if (task.needsFood) 8 else 0)
                val stack = Item(id).definition.isStackable
                val want = if (stack) minOf(s.bank.getAmount(id), input.perTrip) else minOf(s.bank.getAmount(id), input.perTrip, maxOf(room, 0))
                if (want >= input.perCycle) {
                    if (s.bank.remove(Item(id, want))) p.inventory.add(Item(id, want))
                }
            }
            if (!task.hasInputsReady(p)) {
                val autoTask = s.auto
                val next = if (autoTask != null) IdleAuto.best(p, s.tools, autoTask.autoGroup ?: "") else null
                if (next != null && next !== task) { startTask(p, next, -1, true, autoTask); return }
                stop(p, "you ran out of supplies for ${task.name}")
                return
            }
        }
        // food
        if (task.needsFood) {
            val food = IDLE_FOODS.firstOrNull { s.bank.contains(it, 1) || p.inventory.contains(it, 1) }
            if (food != null) {
                val inInv = p.inventory.getAmount(food)
                val want = minOf(s.bank.getAmount(food), maxOf(0, 12 - inInv), p.inventory.freeSlots())
                if (want > 0 && s.bank.remove(Item(food, want))) p.inventory.add(Item(food, want))
            } else if (task.category == IdleCategory.COMBAT) {
                stop(p, "you have no food left")
                return
            }
        }
        if (s.tools.getAttribute("idle:magictravel", false) && p.skills.getStaticLevel(Skills.MAGIC) >= 25) {
            for ((id, n) in TELE_RUNES) {
                val have = p.inventory.getAmount(id)
                val take = minOf(s.bank.getAmount(id), maxOf(0, n - have))
                if (take > 0 && s.bank.remove(Item(id, take))) p.inventory.add(Item(id, take))
            }
        }
        IdleGear.equipBest(s)
        p.inventory.refresh()
        s.bank.refresh()
        task.behaviour.onBanked(s)
        s.state = if (task.hubs.isEmpty() || p.location.withinDistance(s.hub, 5)) IdleState.WORK else IdleState.TRAVEL
        s.lastProgressTick = s.tickCount
    }

    // ---- live status shown permanently in the client ----
    fun totalXpOf(p: Player): Long = totalXp(p)

    private fun totalXp(p: Player): Long { var k = 0L; for (i in 0 until 24) k += p.skills.getExperience(i).toLong(); return k }

    private fun distTo(p: Player, loc: Location): Int =
        if (loc.z != p.location.z) Math.round(p.location.getDistance(Location(loc.x, loc.y, p.location.z))).toInt()
        else Math.round(p.location.getDistance(loc)).toInt()

    /** Sends "T|headline|doing|going|stats" to the client's always-visible status overlay. */
    fun pushHud(s: IdleSession) {
        val p = s.player
        val viewer = IdleBots.viewerFor(p) ?: return
        val t = s.task
        val bankName = "${placeName(s.bankLoc)} bank"
        val going = when (s.state) {
            IdleState.PREPARE -> "Heading to the $bankName first to pick up supplies: ${distTo(p, s.bankLoc)} tiles away"
            IdleState.BANK -> "Heading to the $bankName to deposit and restock: ${distTo(p, s.bankLoc)} tiles away"
            IdleState.TRAVEL -> "Heading to the work site ${placeDesc(s.hub)}: ${distTo(p, s.hub)} tiles away"
            IdleState.WORK -> {
                val next = if (t.inputs.isNotEmpty()) "bank at the $bankName when supplies run out"
                else if (t.category == IdleCategory.COMBAT || t.needsFood) "bank for food when it runs out"
                else "bank at the $bankName when the inventory is full (${p.inventory.itemCount()}/28)"
                "Now ${placeDesc(p.location)}. Next: $next"
            }
        }
        val secs = (s.tickCount * 6) / 10
        val time = if (secs >= 3600) "${secs / 3600}h ${(secs % 3600) / 60}m" else "${secs / 60}m ${secs % 60}s"
        val hp = "${p.skills.lifepoints}/${p.skills.getStaticLevel(Skills.HITPOINTS)}"
        val stats = "Run ${p.settings.runEnergy.toInt()}%  -  HP $hp  -  Inventory ${p.inventory.itemCount()}/28  -  Bank trips ${s.bankTrips}  -  XP +${totalXp(p) - s.startXp}  -  $time"
        val who = if (viewer === p) "" else "${p.username}: "
        idleRaw(viewer, "${IDLE_MSG}T|${cut("$who${t.group}: ${t.name}", 55)}|${cut(s.activity, 70)}|${cut(going, 75)}|${cut(stats, 70)}")
    }
}
