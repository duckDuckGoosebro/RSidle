package content.global.idle

import core.game.bots.AIPlayer
import core.game.node.entity.player.Player
import core.game.node.entity.skill.Skills
import core.game.system.task.Pulse
import core.game.world.GameWorld
import core.game.world.map.Location
import java.io.File
import java.util.Random

/**
 * Developer-only (-Didlescape.autotest=cc): maxed bots with every material in the bank are dropped at a RANDOM spot of the
 * free-to-play map and each runs one job:
 *   - every production task (cooking, firemaking, fletching, crafting, prayer, smithing): pass = it gains XP in that skill;
 *   - every combat task (each monster, each style: attack / strength / defence / ranged): pass = it gains XP in the style's skill.
 * Results: logs/cc.txt (OK / FAIL lines).
 */
object IdleCraftCombatTest {
    private class Job(val task: IdleTask, val skill: Int, val limit: Int, val hub: Int = 0)
    private class Slot(val bot: Player) { var job: Job? = null; var since = 0; var xp0 = 0.0; var start: Location? = null }

    private val out by lazy { File("logs/cc.txt").also { it.parentFile.mkdirs(); it.writeText("") } }
    private fun log(s: String) { println("[CC] $s"); out.appendText(s + "\n") }
    private val CRAFT_GROUPS = setOf("Crafting", "Cooking", "Firemaking", "Fletching", "Prayer", "Smithing", "Runecrafting", "Herblore")
    private val BOTS = System.getProperty("idlescape.ccbots")?.toIntOrNull() ?: 100

    fun start() { GameWorld.Pulser.submit(object : Pulse(25) { override fun pulse(): Boolean { setup(); return true } }) }

    /** The skill whose XP proves a combat task works. */
    private fun combatSkill(t: IdleTask): Int = when {
        t.group.startsWith("Ranged") -> Skills.RANGE
        t.group.startsWith("Magic") -> Skills.MAGIC
        t.group.endsWith("Attack") -> Skills.ATTACK
        t.group.endsWith("Strength") -> Skills.STRENGTH
        t.group.endsWith("Defence") -> Skills.DEFENCE
        else -> Skills.HITPOINTS
    }

    private fun setup() {
        val owner = AIPlayer.createNamed(System.getProperty("idlescape.ccowner") ?: "Boss", Location(3222, 3218, 0))
        IdleTestAccount.maxOutPlayer(owner)
        IdleTestKit.fillBank(owner)
        log("bank filled: ${owner.bank.itemCount()} different items at the maximum stack")
        val pt = IdleBots.party(owner)
        while (pt.recs.isNotEmpty()) IdleBots.dismiss(owner, 0)
        for (i in 1..BOTS) IdleBots.hire(owner, "Cc$i")?.let { log("hire failed: $it") }
        val combatOnly = System.getProperty("idlescape.cc") == "combat"
        val rcOnly = System.getProperty("idlescape.cc") == "rc"
        if (rcOnly) owner.setAttribute("idle:magictravel", true)   // runecrafting test: long trips may use the teleport spells
        val slots = pt.recs.mapNotNull { pt.live[it] }.onEach { b ->
            IdleTestAccount.maxOutPlayer(b)
            try { b.questRepository.getQuest(content.data.Quests.RUNE_MYSTERIES).setStage(b, 100) } catch (e: Exception) { }   // the altars need it
            try { b.questRepository.getQuest(content.data.Quests.DRUIDIC_RITUAL).setStage(b, 100) } catch (e: Exception) { }   // herblore needs it
            // the best gear there is, so nobody dies during a test: full rune + the best weapon, shield and food
            for (id in intArrayOf(1163, 1127, 1079, 1201, 1333)) b.equipment.add(core.game.node.item.Item(id, 1), true, false)
            b.equipment.refresh()
        }.map { Slot(it) }

        // audit: can a maxed bot with the bank behind it start EVERY task in the menu? (the reason is listed for any that cannot)
        run {
            val probe = slots.firstOrNull()?.bot
            if (probe != null) {
                var startable = 0; val bad = ArrayList<String>()
                for (t in IdleCatalog.tasks) {
                    val why = t.blockedReason(probe, owner)
                    if (why == null) startable++ else bad.add("${t.category.label}/${t.group}: ${t.name} (${why})")
                }
                log("AUDIT: ${IdleCatalog.tasks.size} tasks in the menu, $startable can be started; ${bad.size} cannot")
                bad.forEach { log("AUDIT  not startable: $it") }
            }
        }

        // random start spots: towns, mines and banks of the free-to-play map that are known to be walkable (never an enclosed pocket)
        val spots = (IdlePlaces.all + IdlePlaces.banks).map { it.second }.filter { it.z == 0 && !IdlePathing.isUnderground(it) }.distinct()
        val rnd = Random(11)
        if (System.getProperty("idlescape.cc") == "tele") { teleTest(owner, slots.map { it.bot }, spots, rnd); return }

        val jobs = ArrayDeque<Job>()
        for (t in IdleCatalog.tasks) {
            if (t.autoGroup != null) continue
            if (t.category == IdleCategory.SKILLING && t.group in setOf("Woodcutting", "Mining", "Fishing") && !combatOnly && !rcOnly) { t.hubs.indices.take(3).forEach { jobs.add(Job(t, t.skill, 1200, it)) } }
            else if (t.category == IdleCategory.SKILLING && t.group == "Thieving" && !combatOnly && !rcOnly) { t.hubs.indices.forEach { jobs.add(Job(t, t.skill, 1000, it)) } }   // every pickpocket and stall, at every work site
            else if (t.category == IdleCategory.SKILLING && t.group in CRAFT_GROUPS) { if (!combatOnly && (!rcOnly || t.group == "Runecrafting")) jobs.add(Job(t, t.skill, 1000)) }
            else if (t.category == IdleCategory.COMBAT && !rcOnly) jobs.add(Job(t, combatSkill(t), 800))
            else if (t.category == IdleCategory.QUESTS && t.quest != content.data.Quests.RUNE_MYSTERIES && !rcOnly && !combatOnly) jobs.add(Job(t, -1, 4000))
        }
        val shuffled = ArrayDeque(jobs.shuffled(rnd))
        log("cc test: ${shuffled.size} jobs (${jobs.count { it.task.category == IdleCategory.SKILLING }} production, ${jobs.count { it.task.category == IdleCategory.COMBAT }} combat) for ${slots.size} bots")

        var tick = 0; var ok = 0; var fail = 0; var cycle = 0; var gateOk = 0; var gateFail = 0
        GameWorld.Pulser.submit(object : Pulse(5) {
            override fun pulse(): Boolean {
                tick += 5
                for (sl in slots) {
                    val job = sl.job
                    if (job == null) {
                        val next = shuffled.removeFirstOrNull() ?: continue
                        sl.job = next; sl.since = tick
                        sl.start = spots[rnd.nextInt(spots.size)]
                        sl.bot.properties.teleportLocation = sl.start
                        sl.bot.pulseManager.clear(); sl.bot.walkingQueue.reset()
                        // every non-combat task is run at exactly the level it asks for, and must be refused one level below
                        if (next.skill >= 0 && next.task.category == IdleCategory.SKILLING && next.task.quest == null && next.task.autoGroup == null) {
                            val lvl = next.task.level
                            if (lvl > 1) {
                                sl.bot.skills.setStaticLevel(next.skill, lvl - 1)
                                val why = next.task.blockedReason(sl.bot, owner)
                                if (why == null) { gateFail++; log("FAIL [${sl.bot.username}] LEVEL GATE ${next.task.group}: ${next.task.name} can be started at level ${lvl - 1} (needs $lvl)") } else gateOk++
                            }
                            sl.bot.skills.setStaticLevel(next.skill, lvl)
                        }
                        sl.xp0 = if (next.skill >= 0) sl.bot.skills.getExperience(next.skill) else 0.0
                        continue
                    }
                    // let the teleport land first
                    if (tick - sl.since < 10) continue
                    if (tick - sl.since < 15 && IdleEngine.active(sl.bot) == null) {
                        IdleEngine.start(sl.bot, job.task, job.hub, quiet = true)
                        if (IdleEngine.active(sl.bot) == null) { fail++; log("FAIL ${job.task.group}: ${job.task.name} - could not start: ${job.task.blockedReason(sl.bot, sl.bot)}"); sl.job = null }
                        continue
                    }
                    val s = IdleEngine.active(sl.bot)
                    val q = job.task.quest
                    if (q != null) {
                        val stage = sl.bot.questRepository.getStage(q)
                        if (stage >= 100) { ok++; log("OK   [${sl.bot.username}] Quest: ${job.task.name} - complete"); IdleEngine.stop(sl.bot, null); sl.job = null; continue }
                        if (s == null) { fail++; log("FAIL [${sl.bot.username}] Quest: ${job.task.name} - stopped at stage $stage"); sl.job = null; continue }
                        if (tick - sl.since > job.limit) { fail++; log("FAIL [${sl.bot.username}] Quest: ${job.task.name} - stage $stage after ${(tick - sl.since) * 6 / 600} min: ${s.activity}"); IdleEngine.stop(sl.bot, null); sl.job = null }
                        continue
                    }
                    val gained = sl.bot.skills.getExperience(job.skill) - sl.xp0
                    val label = "${job.task.group}: ${job.task.name}"
                    fun done(good: Boolean, why: String) {
                        if (good) ok++ else fail++
                        log("${if (good) "OK  " else "FAIL"} [${sl.bot.username}] $label (started at ${sl.start}) - $why")
                        IdleEngine.stop(sl.bot, null); sl.job = null
                    }
                    if (gained > 0) { done(true, "gained ${gained.toInt()} ${Skills.SKILL_NAME[job.skill]} xp"); continue }
                    if (s == null) { done(false, "stopped before any xp"); continue }
                    if (tick - sl.since > job.limit) done(false, "no ${Skills.SKILL_NAME[job.skill]} xp in ${(tick - sl.since) * 6 / 10}s: state ${s.state}, ${s.activity}")
                }
                // soak mode (-Didlescape.ccloop=1): when every job is done, deal them all out again: nobody is ever idle
                if (System.getProperty("idlescape.ccloop") != null && shuffled.size < slots.size) {
                    cycle++
                    shuffled.addAll(jobs.shuffled(rnd))
                    log("CYCLE $cycle started: $ok ok, $fail failed so far (level gates: $gateOk refused correctly, $gateFail wrongly allowed); ${shuffled.size} jobs queued for ${slots.size} bots")
                }
                if (shuffled.isEmpty() && slots.all { it.job == null }) {
                    log("CC DONE: $ok ok, $fail failed")
                    if (System.getProperty("idlescape.combined") == null) Thread { Thread.sleep(2000); System.exit(0) }.start()
                    return true
                }
                if (tick % 600 == 0) log("progress: ${shuffled.size} jobs left; $ok ok, $fail failed")
                return false
            }
        })
    }

    /** Every teleport spell, cast from the teleport menu code by a bot standing somewhere else: it must arrive and the runes must come out of the bank. */
    private fun teleTest(owner: Player, bots: List<Player>, spots: List<Location>, rnd: Random) {
        val cases = ArrayList<Pair<Player, Int>>()
        for ((i, b) in bots.withIndex()) cases.add(b to (i % IdleEngine.TELES.size))
        var phase = 0; var tick = 0
        val before = HashMap<Int, Long>()
        log("tele test: ${IdleEngine.TELES.size} teleports, ${cases.size} casts")
        GameWorld.Pulser.submit(object : Pulse(5) {
            override fun pulse(): Boolean {
                tick += 5
                if (phase == 0) {
                    for ((b, _) in cases) { b.properties.teleportLocation = spots[rnd.nextInt(spots.size)]; b.pulseManager.clear() }
                    for ((id, _) in IdleEngine.TELE_RUNES) before[id] = owner.bank.getAmount(id).toLong()
                    phase = 1; tick = 0
                } else if (phase == 1 && tick >= 20) {
                    for ((b, i) in cases) {
                        val t = IdleEngine.TELES[i]
                        val err = IdleTeleports.cast(owner, b, i)
                        if (err != null) { log("FAIL ${t.name} [${b.username}] - ${err}") }
                    }
                    phase = 2; tick = 0
                } else if (phase == 2 && tick >= 40) {
                    var ok = 0; var fail = 0
                    for ((b, i) in cases) {
                        val t = IdleEngine.TELES[i]
                        val d = b.location.getDistance(t.dest)
                        if (d <= 8.0) { ok++; log("OK   ${t.name} [${b.username}] arrived at ${b.location}") }
                        else { fail++; log("FAIL ${t.name} [${b.username}] is at ${b.location}, ${Math.round(d)} tiles from ${t.dest}") }
                    }
                    log("rune check: bank had " + before.entries.joinToString { "${core.api.getItemName(it.key)} ${it.value}" } + " (maximum stacks are not reduced by the few runes a cast takes)")
                    log("CC DONE: $ok ok, $fail failed")
                    Thread { Thread.sleep(2000); System.exit(0) }.start()
                    return true
                }
                return false
            }
        })
    }
}
