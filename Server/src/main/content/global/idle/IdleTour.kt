package content.global.idle

import core.game.bots.AIPlayer
import core.game.node.entity.player.Player
import core.game.system.task.Pulse
import core.game.world.GameWorld
import core.game.world.map.Location
import java.io.File

/**
 * Developer-only (-Didlescape.autotest=tour): twenty maxed bots with a bank full of everything test the whole game.
 *   - location bots (most of them): each walks to a different work site (trees, rocks, fishing spots, thieving targets, monsters)
 *     and checks that it arrives and finds something to click;
 *   - crafting bots (5): run every production task (cooking, firemaking, fletching, crafting, prayer) until XP is gained;
 *   - the quest bot: runs every F2P quest until it is complete.
 * Results go to logs/tour.txt as OK / FAIL lines. Sites that cannot be walked to from Lumbridge are written to
 * data/configs/idle_blocked_hubs.json and are no longer offered in the menu.
 */
object IdleTour {
    private enum class Kind { SITE, CRAFT, QUEST }
    private class Job(val kind: Kind, val task: IdleTask, val hub: Int)
    private class Slot(val bot: Player, val kind: Kind) {
        var job: Job? = null; var since = 0; var workSince = -1; var xp0 = 0.0
    }

    private val out by lazy { File("logs/tour.txt").also { it.parentFile.mkdirs(); it.writeText("") } }
    private fun log(s: String) { println("[Tour] $s"); out.appendText(s + "\n") }
    private val ACTIVE = listOf("Chopping", "Mining", "Fishing", "Pickpocketing", "Stealing", "Attacking", "Fighting", "Walking to the", "Moving to", "Looting")
    private val CRAFT_GROUPS = setOf("Crafting", "Cooking", "Firemaking", "Fletching", "Prayer", "Smithing")

    private fun writeBlocked(blocked: List<Location>) {
        try {
            val arr = org.json.simple.JSONArray()
            for (b in (blocked + IdleHubs.blocked).distinct()) arr.add(org.json.simple.JSONArray().also { it.add(b.x); it.add(b.y); it.add(b.z) })
            File(core.ServerConstants.CONFIG_PATH + "idle_blocked_hubs.json").writeText(arr.toJSONString())
        } catch (e: Exception) { e.printStackTrace() }
    }

    fun start() {
        GameWorld.Pulser.submit(object : Pulse(25) { override fun pulse(): Boolean { setup(); return true } })
    }

    private fun setup() {
        val owner = AIPlayer.createNamed("Boss", Location(3222, 3218, 0))
        IdleTestAccount.maxOutPlayer(owner)
        IdleTestKit.fillBank(owner)
        log("bank filled: ${owner.bank.itemCount()} different items at the maximum stack")
        val pt = IdleBots.party(owner)
        while (pt.recs.isNotEmpty()) IdleBots.dismiss(owner, 0)       // a clean party every run
        for (i in 1..IdleBots.MAX_BOTS) IdleBots.hire(owner, "Tour$i")?.let { log("hire failed: $it") }
        val bots = pt.recs.mapNotNull { pt.live[it] }.onEach { IdleTestAccount.maxOutPlayer(it) }
        val n = bots.size
        val craftTasks = IdleCatalog.tasks.count { it.category == IdleCategory.SKILLING && it.group in CRAFT_GROUPS && it.autoGroup == null }
        val questTasks = IdleCatalog.tasks.count { it.category == IdleCategory.QUESTS }
        val questBots = minOf(questTasks, n / 10)
        val craftBots = minOf(craftTasks, n * 4 / 10)
        // every bot gets its own first job: quest bots take different quests, crafting bots different recipes, the rest different sites
        val slots = bots.mapIndexed { i, b ->
            Slot(b, when { i >= n - questBots -> Kind.QUEST; i >= n - questBots - craftBots -> Kind.CRAFT; else -> Kind.SITE })
        }

        // different sites at the same time: shuffled, so no two bots are sent to the same area together
        val sites = ArrayList<Job>()
        val groups = setOf("Woodcutting", "Mining", "Fishing", "Thieving", "Melee - Attack")
        for (t in IdleCatalog.tasks) {
            if (t.autoGroup != null || t.group !in groups) continue
            t.hubs.indices.take(8).forEach { sites.add(Job(Kind.SITE, t, it)) }
        }
        val queues = HashMap<Kind, ArrayDeque<Job>>()
        queues[Kind.SITE] = ArrayDeque(sites.shuffled(java.util.Random(7)))
        queues[Kind.CRAFT] = ArrayDeque(IdleCatalog.tasks.filter { it.category == IdleCategory.SKILLING && it.group in CRAFT_GROUPS && it.autoGroup == null }.map { Job(Kind.CRAFT, it, 0) })
        queues[Kind.QUEST] = ArrayDeque(IdleCatalog.tasks.filter { it.category == IdleCategory.QUESTS }.map { Job(Kind.QUEST, it, 0) })
        log("tour: ${queues[Kind.SITE]!!.size} work sites, ${queues[Kind.CRAFT]!!.size} production tasks, ${queues[Kind.QUEST]!!.size} quests for $n bots " +
            "(${slots.count { it.kind == Kind.SITE }} site, ${slots.count { it.kind == Kind.CRAFT }} crafting, ${slots.count { it.kind == Kind.QUEST }} quest)")

        val bankUse = sites.groupingBy { placeName(IdleEngine.nearestBank(it.task.hubs[it.hub])) }.eachCount().entries.sortedByDescending { it.value }
        log("banks serving the work sites: " + bankUse.joinToString { "${it.key} ${it.value}" })
        var tick = 0; var ok = 0; var fail = 0
        val blocked = ArrayList<Location>()
        GameWorld.Pulser.submit(object : Pulse(5) {
            override fun pulse(): Boolean {
                tick += 5
                for (sl in slots) {
                    val job = sl.job
                    if (job == null) {
                        val next = queues[sl.kind]!!.removeFirstOrNull() ?: continue
                        sl.job = next; sl.since = tick; sl.workSince = -1
                        sl.xp0 = if (next.task.skill >= 0) sl.bot.skills.getExperience(next.task.skill) else 0.0
                        IdleEngine.start(sl.bot, next.task, next.hub, quiet = true)
                        if (IdleEngine.active(sl.bot) == null) {
                            fail++; log("FAIL ${next.task.group}: ${next.task.name} - could not start: ${next.task.blockedReason(sl.bot, owner)}"); sl.job = null
                        }
                        continue
                    }
                    val s = IdleEngine.active(sl.bot)
                    val task = job.task
                    val where = task.hubs.getOrElse(job.hub) { task.hubs.firstOrNull() ?: Location(3222, 3218, 0) }
                    val label = when (job.kind) {
                        Kind.SITE -> "${task.group}: ${task.name} @$where (${placeDesc(where)}, bank ${placeName(IdleEngine.nearestBank(where))})"
                        else -> "${task.group}: ${task.name}"
                    }
                    fun done(good: Boolean, why: String) {
                        if (good) ok++ else fail++
                        log("${if (good) "OK  " else "FAIL"} [${sl.bot.username}] $label - $why")
                        IdleEngine.stop(sl.bot, null); sl.job = null
                    }
                    when (job.kind) {
                        Kind.SITE -> {
                            if (s == null) { done(false, "stopped by the engine (no route or nothing to do)"); continue }
                            if (s.noRoute) {
                                val fromHome = if (IdlePathing.isUnderground(where)) true else IdlePathing.planAsync(Location(3222, 3222, 0), where).get() != null
                                if (!fromHome) { blocked.add(where); writeBlocked(blocked); done(false, "BLOCKED: enclosed on the map, no walking route even from Lumbridge") }
                                else done(false, "no walking route from here (but there is one from Lumbridge: engine issue)")
                                continue
                            }
                            if (s.state == IdleState.WORK) {
                                if (sl.workSince < 0) sl.workSince = tick
                                if (ACTIVE.any { s.activity.startsWith(it) }) { done(true, "working: ${s.activity}"); continue }
                                if (tick - sl.workSince > 400) { done(false, "arrived but found nothing to click (${s.activity})"); continue }
                            }
                            if (tick - sl.since > 1000) done(false, "timed out in state ${s.state} (${s.activity})")
                        }
                        Kind.CRAFT -> {
                            val gained = sl.bot.skills.getExperience(task.skill) - sl.xp0
                            if (gained > 0) { done(true, "gained ${gained.toInt()} ${core.game.node.entity.skill.Skills.SKILL_NAME[task.skill]} xp (${s?.activity ?: ""})"); continue }
                            if (s == null) { done(false, "stopped before any xp (supplies or route?)"); continue }
                            if (tick - sl.since > 1000) done(false, "no xp after ${(tick - sl.since) * 6 / 10}s in state ${s.state} (${s.activity})")
                        }
                        Kind.QUEST -> {
                            val q = task.quest
                            val stage = if (q != null) sl.bot.questRepository.getStage(q) else 0
                            if (stage >= 100) { done(true, "quest complete"); continue }
                            if (s == null) { done(false, "stopped at stage $stage"); continue }
                            if (tick - sl.since > 2400) done(false, "not finished after ${(tick - sl.since) * 6 / 600} min: stage $stage, ${s.activity}")
                        }
                    }
                }
                if (queues.values.all { it.isEmpty() } && slots.all { it.job == null }) {
                    try {
                        val arr = org.json.simple.JSONArray()
                        for (b in (blocked + IdleHubs.blocked).distinct()) arr.add(org.json.simple.JSONArray().also { it.add(b.x); it.add(b.y); it.add(b.z) })
                        File(core.ServerConstants.CONFIG_PATH + "idle_blocked_hubs.json").writeText(arr.toJSONString())
                        log("wrote ${arr.size} blocked sites to idle_blocked_hubs.json")
                    } catch (e: Exception) { e.printStackTrace() }
                    log("TOUR DONE: $ok ok, $fail failed")
                    Thread { Thread.sleep(2000); System.exit(0) }.start()
                    return true
                }
                if (tick % 600 == 0) log("progress: sites ${queues[Kind.SITE]!!.size} left, craft ${queues[Kind.CRAFT]!!.size} left, quests ${queues[Kind.QUEST]!!.size} left; $ok ok, $fail failed")
                return false
            }
        })
    }
}
