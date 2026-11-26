package content.global.idle

import core.api.getItemName
import core.game.bots.AIPlayer
import core.game.node.entity.player.Player
import core.game.node.entity.skill.Skills
import core.game.node.item.Item
import core.game.system.task.Pulse
import core.game.world.GameWorld
import core.game.world.map.Location

/**
 * Developer-only (start the server with -Didlescape.autotest=wood|fish|both|cows|four): hires bots through the real
 * hiring code and runs them for real until their goals are reached, logging progress as [AutoTest] lines.
 *   Woody : Woodcutting 15 on normal trees, then oaks next to the Draynor bank.
 *   Fisher: Fishing 20 (shrimp, then sardine, then herring).
 *   Moo / Hide: kill Lumbridge cows, collect hides + bones, tan the hides, craft leather until Crafting 20.
 */
object IdleAutoTest {
    private val DRAYNOR_BANK = Location(3092, 3243, 0)
    private var cycles = 0
    private lateinit var owner: AIPlayer
    private lateinit var woody: Player
    private lateinit var fisher: Player
    private val cows = ArrayList<Player>()
    private val role = System.getProperty("idlescape.autotest").let { if (it == "combo") "quests5" else if (it == "wood" || it == "fish" || it == "cows" || it == "four" || it == "six" || it == "mine" || it == "quest" || it == "quests5") it else "both" }
    private val useWood = role == "wood" || role == "both" || role == "four" || role == "six"
    private val useFish = role == "fish" || role == "both" || role == "four" || role == "six"
    private val useCows = role == "cows" || role == "four" || role == "six"
    private val useMine = role == "mine" || role == "six"
    private val useQuest = role == "quest"
    private val useQuests5 = role == "quests5"
    private val questBots = ArrayList<Pair<Player, content.data.Quests>>()
    private val fiveQuests = (System.getProperty("idlescape.quests") ?: "SHEEP_SHEARER,DORICS_QUEST,WITCHS_POTION,IMP_CATCHER,RUNE_MYSTERIES").split(",").map { content.data.Quests.valueOf(it.trim()) }
    private lateinit var quester: Player
    private val miners = ArrayList<Player>()
    // where each miner works (they alternate tin and copper): Lumbridge Swamp mine, and the Varrock south-east mine
    private val mineSites = listOf(Location(3230, 3148, 0), Location(3285, 3366, 0), Location(3285, 3366, 0))
    private var woodyDone = !useWood
    private var fisherDone = !useFish
    private var cowsDone = !useCows
    private var started = System.currentTimeMillis()

    private fun task(prefix: String) = IdleCatalog.tasks.firstOrNull { it.name.startsWith(prefix) }

    fun start() {
        GameWorld.Pulser.submit(object : Pulse(25) {
            override fun pulse(): Boolean { setup(); return true }
        })
    }

    private fun setup() {
        owner = AIPlayer.createNamed("Boss", Location(3222, 3218, 0))
        listOf(1351 to 1, 1265 to 1, 590 to 1, 946 to 1, 1755 to 1, 2347 to 1, 303 to 1, 307 to 1, 313 to 3000, 309 to 1, 314 to 3000, 301 to 1, 311 to 1,
            995 to 1_000_000, 1733 to 1, 1734 to 500, 2309 to 400, 1925 to 5, 1931 to 5, 1759 to 20, 434 to 6, 436 to 4, 440 to 2, 1957 to 1, 300 to 1, 2146 to 1, 221 to 1, 1474 to 1, 1470 to 1, 1476 to 1, 1472 to 1, 2325 to 2, 2351 to 4, 668 to 2, 666 to 2, 552 to 2, 964 to 2, 277 to 2, 271 to 2, 276 to 2)
            .forEach { owner.bank.add(Item(it.first, it.second)) }
        if (useQuests5) IdleTestKit.fillBank(owner)   // everything a quest could ask for, at the maximum stack
        System.getProperty("idlescape.seedhides")?.toIntOrNull()?.let { owner.bank.add(Item(1739, it)); println("[AutoTest] seeded $it cowhides, bank coins ${owner.bank.getAmount(995)}") }
        if (useWood) println("[AutoTest] hire Woody -> ${IdleBots.hire(owner, "Woody") ?: "ok"}")
        if (useFish) println("[AutoTest] hire Fisher -> ${IdleBots.hire(owner, "Fisher") ?: "ok"}")
        if (useCows) {
            println("[AutoTest] hire Moo -> ${IdleBots.hire(owner, "Moo") ?: "ok"}")
            println("[AutoTest] hire Hide -> ${IdleBots.hire(owner, "Hide") ?: "ok"}")
        }
        if (useQuests5) for (q in fiveQuests) println("[AutoTest] hire ${q.questName.take(8)} -> ${IdleBots.hire(owner, q.questName.replace(Regex("[^A-Za-z]"), "").take(10)) ?: "ok"}")
        if (useQuest) println("[AutoTest] hire Quester -> ${IdleBots.hire(owner, "Quester") ?: "ok"}")
        if (useMine) {
            println("[AutoTest] hire Tinny -> ${IdleBots.hire(owner, "Tinny") ?: "ok"}")
            println("[AutoTest] hire Cuppy -> ${IdleBots.hire(owner, "Cuppy") ?: "ok"}")
            println("[AutoTest] hire Rocky -> ${IdleBots.hire(owner, "Rocky") ?: "ok"}")
        }
        val pt = IdleBots.party(owner)
        var i = 0
        if (useWood) woody = pt.live[pt.recs[i++]]!!
        if (useFish) fisher = pt.live[pt.recs[i++]]!!
        if (useCows) { cows.add(pt.live[pt.recs[i++]]!!); cows.add(pt.live[pt.recs[i++]]!!) }
        if (useQuests5) for (q in fiveQuests) questBots.add(pt.live[pt.recs[i++]]!! to q)
        if (System.getProperty("idlescape.dsqp") != null) for ((b, _) in questBots) b.questRepository.incrementPoints(32)   // DEVELOPMENT ONLY: test Dragon Slayer's own steps without the other quests
        if (useQuest) quester = pt.live[pt.recs[i++]]!!
        if (useMine) { miners.add(pt.live[pt.recs[i++]]!!); miners.add(pt.live[pt.recs[i++]]!!); miners.add(pt.live[pt.recs[i++]]!!) }
        task("Chop Oak logs")?.let { oak ->
            println("[AutoTest] oak task hubs: ${oak.hubs.mapIndexed { n, h -> "#$n ${placeDesc(h)} $h (${Math.round(h.getDistance(DRAYNOR_BANK))} tiles from Draynor bank)" }}")
        }
        if (useCows) {
            println("[AutoTest] cow hubs: ${cowTask()?.hubs}")
            println("[AutoTest] crafting tasks: ${IdleCatalog.tasks.filter { it.group == "Crafting" && (it.name.startsWith("Tan") || it.name.startsWith("Make")) }.map { it.name }}")
        }
        started = System.currentTimeMillis()
        GameWorld.Pulser.submit(object : Pulse(25) {
            override fun pulse(): Boolean { manage(); return woodyDone && fisherDone && cowsDone && !useQuest && !useMine && !useQuests5 }
        })
    }

    private fun lvl(p: Player, s: Int) = p.skills.getStaticLevel(s)

    private fun cowTask() = IdleCatalog.tasks.firstOrNull { it.category == IdleCategory.COMBAT && it.group == "Melee - Attack" && it.name == "Cow" }

    /** The best soft-leather product (most XP per hide) the bot can craft right now. */
    private fun bestCraft(b: Player): IdleTask? {
        val sl = content.global.skill.crafting.armour.LeatherCrafting.SoftLeather.values()
            .filter { it.level <= lvl(b, Skills.CRAFTING) }.maxByOrNull { it.experience } ?: return null
        val n = "Make ${getItemName(sl.product.id)}"
        return IdleCatalog.tasks.firstOrNull { it.group == "Crafting" && it.name == n }
    }

    private fun mode(act: IdleSession?) = when {
        act == null -> ""
        act.task.name.startsWith("Tan") -> "tan"
        act.task.name.startsWith("Make") -> "craft"
        else -> "cow"
    }

    private fun manageCow(b: Player): Boolean {
        if (lvl(b, Skills.CRAFTING) >= 20) { if (IdleEngine.active(b) != null) IdleEngine.stop(b, null); return true }
        val act = IdleEngine.active(b)
        val hides = owner.bank.getAmount(1739)
        val leather = owner.bank.getAmount(1741)
        val cur = mode(act)
        val want = when {
            leather >= 10 || (leather > 0 && hides < 10) -> "craft"
            hides >= 24 -> "tan"
            else -> "cow"
        }
        // never interrupt a bot that is partway through a trip: only switch when it has nothing running, or the
        // wanted job changed and it is not carrying hides it would lose track of (the next trip banks them anyway)
        if (cur == want && act != null) return false
        if (cur == "craft" && act != null) return false                        // let a crafting run finish
        if (cur == "tan" && act != null && leather < 60) return false          // tan a good pile, then go and craft it
        if (cur == "cow" && want != "cow" && b.inventory.getAmount(1739) >= 8) return false   // let it fill up and bank first
        val t = when (want) { "craft" -> bestCraft(b); "tan" -> task("Tan Cowhide"); else -> cowTask() } ?: return false
        if (act != null && act.task === t) return false
        IdleEngine.start(b, t, 0, quiet = true)
        return false
    }

    private fun manage() {
        cycles++
        val mins = (System.currentTimeMillis() - started) / 60000
        // ---- Woody ----
        if (!woodyDone) {
            val wc = lvl(woody, Skills.WOODCUTTING)
            val act = IdleEngine.active(woody)
            if (wc < 15) {
                if (act == null || !act.task.name.startsWith("Chop Logs")) task("Chop Logs")?.let { IdleEngine.start(woody, it, 0, quiet = true) }
            } else {
                val oak = task("Chop Oak logs")
                val hub = oak?.hubs?.indexOfFirst { it.getDistance(DRAYNOR_BANK) < 50 } ?: -1
                if (oak != null && hub >= 0) {
                    if (act == null || act.task !== oak || act.hubIndex != hub) {
                        println("[AutoTest] Woody reached Woodcutting $wc -> chopping oaks near the Draynor bank (hub #$hub ${oak.hubs[hub]})")
                        IdleEngine.start(woody, oak, hub, quiet = true)
                    } else if (act.activity.startsWith("Chopping") && woody.location.getDistance(DRAYNOR_BANK) < 60) {
                        println("[AutoTest] SUCCESS: Woody is chopping ${act.targetName} at ${woody.location}, ${Math.round(woody.location.getDistance(DRAYNOR_BANK))} tiles from the Draynor bank (level $wc)")
                        woodyDone = true
                    }
                } else if (oak != null) {
                    println("[AutoTest] no oak hub near Draynor bank; hubs=${oak.hubs}")
                    woodyDone = true
                }
            }
        }
        // ---- Fisher ----
        if (!fisherDone) {
            val f = lvl(fisher, Skills.FISHING)
            val want = when { f < 5 -> "Fish Raw shrimps (net)"; f < 10 -> "Fish Raw sardine (bait)"; f < 20 -> "Fish Raw herring (bait)"; else -> null }
            val act = IdleEngine.active(fisher)
            if (want == null) { println("[AutoTest] SUCCESS: Fisher reached Fishing $f"); IdleEngine.stop(fisher, null); fisherDone = true }
            else if (act == null || !act.task.name.startsWith(want)) task(want)?.let { IdleEngine.start(fisher, it, 0, quiet = true) } ?: println("[AutoTest] missing task $want")
        }
        // ---- miners: alternate tin and copper every ~2 minutes at their own site ----
        if (useMine) for ((n, m) in miners.withIndex()) {
            val ore = if (((System.currentTimeMillis() - started) / 120000 + n) % 2 == 0L) "Mine Tin ore" else "Mine Copper ore"
            val t = task(ore) ?: continue
            val hub = t.hubs.indexOfFirst { it.getDistance(mineSites[n]) < 45 }
            val act = IdleEngine.active(m)
            if (hub < 0) { if (cycles % 40 == 1) println("[AutoTest] no $ore site near ${mineSites[n]}; hubs=${t.hubs}"); continue }
            if (act == null || act.task !== t || act.hubIndex != hub) IdleEngine.start(m, t, hub, quiet = true)
        }
        // ---- five quest bots ----
        if (useQuests5) {
            var done = 0
            for ((b, q) in questBots) {
                val st = b.questRepository.getStage(q)
                if (st >= 100) { done++; continue }
                val qt = IdleCatalog.tasks.firstOrNull { it.quest == q }
                if (IdleEngine.active(b) == null && qt != null && cycles > 2) {
                    println("[AutoTest] starting ${q.questName} for ${b.username} (stage $st)")
                    IdleEngine.start(b, qt, 0, quiet = true)
                }
            }
            if (cycles % 4 == 1) println("[AutoTest] ${(System.currentTimeMillis() - started) / 1000}s | quests done $done/${fiveQuests.size} | " + questBots.joinToString { (b, q) ->
                "${b.username}:${b.questRepository.getStage(q)}@${b.location.x},${b.location.y},${b.location.z} ${IdleEngine.active(b)?.activity?.take(40)} [lock=${b.locks.isMovementLocked}/${b.locks.isInteractionLocked} dlg=${b.dialogueInterpreter.dialogue?.javaClass?.simpleName} box=${b.interfaceManager.chatbox?.id} state=${IdleEngine.active(b)?.state} inv=${b.inventory.itemCount()}]" })
            if (done == fiveQuests.size) { println("[AutoTest] SUCCESS: all quests completed"); System.exit(0) }
        }
        // ---- quester ----
        if (useQuest) {
            val qt = IdleCatalog.tasks.firstOrNull { it.quest == content.data.Quests.COOKS_ASSISTANT }
            val act = IdleEngine.active(quester)
            val st = quester.questRepository.getStage(content.data.Quests.COOKS_ASSISTANT)
            if (st >= 100) { println("[AutoTest] SUCCESS: Quester completed Cook's Assistant"); System.exit(0) }
            if (act == null && qt != null) { println("[AutoTest] starting quest task, stage $st"); IdleEngine.start(quester, qt, 0, quiet = true) }
            if (cycles % 4 == 1) println("[AutoTest] ${(System.currentTimeMillis() - started) / 1000}s | Quester stage $st ${act?.let { "${it.state} ${it.activity}" }} @${quester.location} inv=${quester.inventory.toArray().filterNotNull().joinToString { it.name }}")
        }
        // ---- cow bots ----
        if (!cowsDone) {
            var all = true
            for (c in cows) if (!manageCow(c)) all = false
            if (all) { println("[AutoTest] SUCCESS: both cow bots reached Crafting 20 (bank: ${owner.bank.getAmount(1739)} hides, ${owner.bank.getAmount(1741)} leather)"); cowsDone = true }
        }
        if (cycles % 8 == 1) {
            val parts = ArrayList<String>()
            if (useWood) parts.add("Woody WC ${lvl(woody, Skills.WOODCUTTING)} (${woody.skills.getExperience(Skills.WOODCUTTING).toInt()}xp) ${IdleEngine.active(woody)?.let { "${it.task.name} ${it.state} ${it.activity}" }} @${woody.location}")
            if (useFish) parts.add("Fisher FISH ${lvl(fisher, Skills.FISHING)} (${fisher.skills.getExperience(Skills.FISHING).toInt()}xp) ${IdleEngine.active(fisher)?.let { "${it.task.name} ${it.state} ${it.activity}" }} @${fisher.location}")
            for (m in miners) parts.add("${m.username} MINING ${lvl(m, Skills.MINING)} (${m.skills.getExperience(Skills.MINING).toInt()}xp) ${IdleEngine.active(m)?.let { "${it.task.name} ${it.state} ${it.activity}" }} @${m.location}")
            for (c in cows) parts.add("${c.username} ATT ${lvl(c, Skills.ATTACK)} STR ${lvl(c, Skills.STRENGTH)} PRAY ${lvl(c, Skills.PRAYER)} CRAFT ${lvl(c, Skills.CRAFTING)} (${c.skills.getExperience(Skills.CRAFTING).toInt()}xp) ${IdleEngine.active(c)?.let { "${it.task.name} ${it.state} ${it.activity}" }} @${c.location}")
            if (useCows) parts.add("bank hides ${owner.bank.getAmount(1739)} leather ${owner.bank.getAmount(1741)} bones ${owner.bank.getAmount(526)}")
            println("[AutoTest] ${mins}m | ${parts.joinToString(" | ")}")
        }
        if (useMine && mins >= 30) { println("[AutoTest] miners ran 30 minutes: " + miners.joinToString { "${it.username} MINING ${lvl(it, Skills.MINING)}" }); woodyDone = true; fisherDone = true; cowsDone = true; System.exit(0) }
        if (mins >= 120) { println("[AutoTest] TIMEOUT after 120 minutes"); woodyDone = true; fisherDone = true; cowsDone = true }
        if (woodyDone && fisherDone && cowsDone && !useMine && !useQuest && !useQuests5) { println("[AutoTest] DONE"); Thread { Thread.sleep(2000); System.exit(0) }.start() }
    }
}
