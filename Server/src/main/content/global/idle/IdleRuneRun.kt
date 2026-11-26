package content.global.idle

import content.data.Quests
import core.game.bots.AIPlayer
import core.game.node.entity.player.Player
import core.game.node.entity.skill.Skills
import core.game.node.item.Item
import core.game.system.task.Pulse
import core.game.world.GameWorld
import core.game.world.map.Location
import java.io.File

/**
 * Test server only (-Didlescape.autotest=rune, with world.idle_xp_multiplier set in worldprops/default.conf):
 * 50 bots work for the account "rune" while nobody is logged in.
 *   1. every skill that has a task is trained to level 40 (the melee skills to 70, so Dragon Slayer is survivable);
 *   2. every scripted quest is completed, Dragon Slayer last;
 *   3. skills that have no task in this build stay as they are (written to the log): nothing is granted outside the idle menu;
 *   4. each bot puts on a full set of rune armour (from the test bank).
 * Finally the party (levels, quests, worn gear) and the bank are saved under the name "rune", so logging in as rune / rune
 * shows the bots in the state they finished in. Progress is written to logs/rune-run.txt.
 */
object IdleRuneRun {
    private val out by lazy { File("logs/rune-run.txt").also { it.parentFile.mkdirs() } }
    private fun log(s: String) { println("[RuneRun] $s"); out.appendText(s + "\n") }

    private const val BOTS = 50
    private val WEAR = listOf(1127, 1079, 1163, 1201, 1333, 4131, 1712, 7462, 6568, 3105)   // rune body/legs/helm/kiteshield/scimitar, boots, glory, gloves, cape, ...
    private val PRE = listOf(Quests.RUNE_MYSTERIES, Quests.DRUIDIC_RITUAL)
    private val COMBAT = setOf(Skills.ATTACK, Skills.STRENGTH, Skills.DEFENCE)

    private enum class Phase { BOOST, SKILLS, QUESTS, EXTRA, WEAR, DONE }
    private class Worker(val bot: Player) {
        var phase = Phase.BOOST; var logged = Phase.BOOST; var pre = false
        var cur = -1; var curSince = 0; var curXp = 0.0; var picks = 0
        var questIdx = 0; var questSince = 0
        val failedQuests = ArrayList<Quests>()
        var retry = false
    }

    fun start() { GameWorld.Pulser.submit(object : Pulse(25) { override fun pulse(): Boolean { setup(); return true } }) }

    private fun target(skill: Int) = if (skill in COMBAT) 70 else 40

    private fun setup() {
        val owner = AIPlayer.createNamed("Rune", Location(3222, 3218, 0))
        IdleTestKit.fillBank(owner)
        // a run that was interrupted continues from its last save (levels, quests, gear)
        val resume = File("data/idlebots/rune.json")
        if (resume.exists()) { IdleBots.partyFile(owner).parentFile.mkdirs(); resume.copyTo(IdleBots.partyFile(owner), overwrite = true) }
        val pt = IdleBots.party(owner)
        if (pt.recs.isEmpty()) { for (i in 1..BOTS) IdleBots.hire(owner, "Rune$i")?.let { log("hire failed: $it") } }
        else { IdleBots.onLogin(owner); log("resumed from the last save: ${pt.recs.size} bots") }
        val bots = pt.recs.mapNotNull { pt.live[it] }
        val workers = bots.map { Worker(it) }
        val mult = core.ServerConstants.IDLE_XP_MULTIPLIER
        log("rune run: ${workers.size} bots, XP multiplier ${mult}x")

        // skills with a task in this build, and the "best for my level" task that trains them
        val autoOf = HashMap<Int, IdleTask>()
        for (s in 0 until 24) {
            val groups = IdleCatalog.tasks.filter { it.skill == s && it.autoGroup == null && (it.category == IdleCategory.SKILLING || it.category == IdleCategory.COMBAT) && !it.group.startsWith("Quests") }.map { it.group }.distinct()
            for (g in groups) IdleCatalog.tasks.firstOrNull { it.autoGroup == g }?.let { autoOf.putIfAbsent(s, it) }
        }
        // the melee skills are trained by their own combat styles (their tasks carry no skill number); Hitpoints follows from them
        for ((s, g) in listOf(Skills.ATTACK to "Melee - Attack", Skills.STRENGTH to "Melee - Strength", Skills.DEFENCE to "Melee - Defence"))
            IdleCatalog.tasks.firstOrNull { it.autoGroup == g }?.let { autoOf[s] = it }
        autoOf.remove(Skills.HITPOINTS)
        val trainable = autoOf.keys.sorted()
        log("trainable skills: " + trainable.joinToString { Skills.SKILL_NAME[it] } + " | without a task: " + (0 until 24).filter { it !in autoOf && it != Skills.HITPOINTS }.joinToString { Skills.SKILL_NAME[it] })
        val quests = IdleQuests.entries().map { it.first }.let { l -> l.filter { it != Quests.DRAGON_SLAYER } + l.filter { it == Quests.DRAGON_SLAYER } }
        log("quests: " + quests.joinToString { it.questName })
        var tick = 0

        fun lvl(b: Player, s: Int) = b.skills.getStaticLevel(s)
        fun questTask(q: Quests) = IdleCatalog.tasks.firstOrNull { it.quest == q }

        GameWorld.Pulser.submit(object : Pulse(5) {
            override fun pulse(): Boolean {
                tick += 5
                for (w in workers) {
                    val b = w.bot
                    val act = IdleEngine.active(b)
                    when (w.phase) {
                        Phase.BOOST -> {
                            // quests first: the fighting skills they need are lifted straight away (test server), everything else follows afterwards
                            IdleEngine.stop(b, null)
                            for (s in listOf(Skills.ATTACK, Skills.STRENGTH, Skills.DEFENCE, Skills.HITPOINTS, Skills.PRAYER, Skills.RANGE, Skills.MAGIC)) {
                                val want = if (s == Skills.PRAYER || s == Skills.RANGE || s == Skills.MAGIC) 43 else 75
                                val need = b.skills.getExperienceByLevel(want) - b.skills.getExperience(s)
                                if (need > 0) b.skills.addExperience(s, need / mult + 1.0, false)
                            }
                            w.questIdx = 0; w.questSince = 0; w.phase = Phase.QUESTS
                        }
                        Phase.SKILLS -> {
                            // every bot works on a different skill at a time (spreads them over the world); a skill that is not
                            // moving for half an hour is put aside for later
                            val remaining = trainable.filter { lvl(b, it) < target(it) }
                            if (remaining.isEmpty()) { w.phase = Phase.EXTRA; IdleEngine.stop(b, null); continue }
                            if (w.cur !in remaining) { w.cur = remaining[(workers.indexOf(w) + w.picks++) % remaining.size]; w.curSince = tick; w.curXp = b.skills.getExperience(w.cur); IdleEngine.stop(b, null) }
                            val xpNow = b.skills.getExperience(w.cur)
                            if (xpNow > w.curXp) { w.curXp = xpNow; w.curSince = tick }
                            else if (tick - w.curSince > 3000) { log("${b.username}: ${Skills.SKILL_NAME[w.cur]} is not moving (level ${lvl(b, w.cur)}), trying another skill first"); w.cur = -1; w.picks++; continue }
                            val t = autoOf[w.cur]!!
                            if (act == null || (act.auto ?: act.task) !== t) IdleEngine.start(b, t, -1, quiet = true)
                        }
                        Phase.QUESTS -> {
                            // first the two quests that unlock Runecrafting and Herblore, then the skills, then every other quest
                            val list = if (w.pre) PRE else if (w.retry) w.failedQuests.toList() else quests
                            while (w.questIdx < list.size && b.questRepository.getStage(list[w.questIdx]) >= 100) { w.questIdx++; w.questSince = tick; IdleEngine.stop(b, null) }
                            if (w.questIdx >= list.size) {
                                if (w.pre) { w.pre = false; w.questIdx = 0; w.phase = Phase.SKILLS; IdleEngine.stop(b, null); continue }
                                if (!w.retry && w.failedQuests.isNotEmpty()) { w.retry = true; w.questIdx = 0; continue }
                                w.phase = Phase.SKILLS; IdleEngine.stop(b, null); continue
                            }
                            val q = list[w.questIdx]
                            if (w.questSince == 0) w.questSince = tick
                            if (tick - w.questSince > (if (q == Quests.DRAGON_SLAYER) 90000 else 6000)) { log("${b.username}: ${q.questName} did not finish (stage ${b.questRepository.getStage(q)})"); if (!w.retry && !w.pre) w.failedQuests.add(q); w.questIdx++; w.questSince = tick; IdleEngine.stop(b, null); continue }
                            if (act == null || act.task.quest != q) questTask(q)?.let { IdleEngine.start(b, it, 0, quiet = true) } ?: run { w.questIdx++ }
                        }
                        Phase.EXTRA -> {
                            // everything is earned through the idle menu: nothing is granted
                            IdleEngine.stop(b, null)
                            val low = (0 until 24).filter { lvl(b, it) < 40 }
                            if (low.isNotEmpty() && w.logged != Phase.WEAR) log("${b.username}: below 40 (no task trains it): " + low.joinToString { Skills.SKILL_NAME[it] })
                            w.phase = Phase.WEAR
                        }
                        Phase.WEAR -> {
                            for (id in WEAR) {
                                if (b.equipment.containsAtLeastOneItem(id)) continue
                                if (owner.bank.remove(Item(id, 1))) { b.equipment.add(Item(id, 1), true, false) }
                            }
                            b.equipment.refresh()
                            w.phase = Phase.DONE
                        }
                        Phase.DONE -> {}
                    }
                    if (w.phase != w.logged) { w.logged = w.phase; log("${b.username} -> ${w.phase} (QP ${b.questRepository.points})") }
                }
                if (tick % 1500 == 0) {
                    log("status @${tick * 6 / 10 / 60} min: " + Phase.values().joinToString { p -> "${p.name.lowercase()} ${workers.count { it.phase == p }}" } +
                        " | quest points min ${workers.minOf { it.bot.questRepository.points }} max ${workers.maxOf { it.bot.questRepository.points }}" +
                        " | lowest trainable level: " + trainable.joinToString { s -> "${Skills.SKILL_NAME[s].take(4)} ${workers.minOf { w -> lvl(w.bot, s) }}" })
                    IdleBots.save(pt, "rune")
                }
                if (workers.all { it.phase == Phase.DONE }) {
                    IdleBots.save(pt, "rune")
                    val lowSkills = workers.sumOf { w -> (0 until 24).count { lvl(w.bot, it) < 40 } }
                    val questsDone = workers.sumOf { w -> quests.count { w.bot.questRepository.getStage(it) >= 100 } }
                    log("RUN DONE: party and bank saved for the account 'rune'. Quests complete: $questsDone of ${workers.size * quests.size}; skills below 40: $lowSkills")
                    for (w in workers) log("  ${w.bot.username}: QP ${w.bot.questRepository.points}, not finished: " + quests.filter { w.bot.questRepository.getStage(it) < 100 }.joinToString { it.questName })
                    Thread { Thread.sleep(2000); System.exit(0) }.start()
                    return true
                }
                return false
            }
        })
    }
}
