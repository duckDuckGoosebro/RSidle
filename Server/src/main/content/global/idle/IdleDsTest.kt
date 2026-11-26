package content.global.idle

import content.data.Quests
import core.game.bots.AIPlayer
import core.game.node.entity.player.Player
import core.game.node.item.Item
import core.game.system.task.Pulse
import core.game.world.GameWorld
import core.game.world.map.Location
import java.io.File

/** Developer-only (-Didlescape.autotest=ds): bots start Dragon Slayer at different points and log their progress to logs/ds.txt. */
object IdleDsTest {
    private val out by lazy { File("logs/ds.txt").also { it.parentFile.mkdirs(); it.writeText("") } }
    private fun log(s: String) { println("[DS] $s"); out.appendText(s + "\n") }

    fun start() { GameWorld.Pulser.submit(object : Pulse(25) { override fun pulse(): Boolean { setup(); return true } }) }

    private fun setupQuests(list: String) {
        val owner = AIPlayer.createNamed("QBoss", Location(3222, 3218, 0))
        IdleTestKit.fillBank(owner)
        val pt = IdleBots.party(owner)
        while (pt.recs.isNotEmpty()) IdleBots.dismiss(owner, 0)
        val qs = list.split(",").map { Quests.valueOf(it.trim()) }
        for ((i, _) in qs.withIndex()) IdleBots.hire(owner, "Qt$i")?.let { log("hire failed: $it") }
        val bots = pt.recs.mapNotNull { pt.live[it] }.onEach { IdleTestAccount.maxOutPlayer(it) }
        System.getProperty("idlescape.stage")?.toIntOrNull()?.let { st -> for ((i, b) in bots.withIndex()) b.questRepository.setStageNonmonotonic(b.questRepository.getQuest(qs[i]), st) }
        for ((i, b) in bots.withIndex()) IdleCatalog.tasks.firstOrNull { it.quest == qs[i] }?.let { IdleEngine.start(b, it, 0, quiet = true) }
        var tick = 0
        GameWorld.Pulser.submit(object : Pulse(5) {
            override fun pulse(): Boolean {
                tick += 5
                if (tick % 100 == 0) {
                    for ((i, b) in bots.withIndex()) log("${qs[i]}: stage ${b.questRepository.getStage(qs[i])} at ${b.location} | ${IdleEngine.active(b)?.activity ?: "STOPPED"}")
                    log("---")
                }
                if (bots.indices.all { bots[it].questRepository.getStage(qs[it]) >= 100 } || tick > 12000) {
                    log("Q DONE: " + bots.indices.joinToString { "${qs[it]}=${bots[it].questRepository.getStage(qs[it])}" })
                    Thread { Thread.sleep(2000); System.exit(0) }.start(); return true
                }
                return false
            }
        })
    }

    /** Arrival prompt: what each spot offers to a character carrying the usual tools. */
    private fun setupHere() {
        val owner = AIPlayer.createNamed("HBoss", Location(3222, 3218, 0)); IdleTestKit.fillBank(owner)
        IdleBots.hire(owner, "Hh")
        val bot = IdleBots.party(owner).let { pt -> pt.live[pt.recs[0]]!! }
        IdleTestAccount.maxOutPlayer(bot)
        for (id in listOf(303, 305, 311, 301, 1265, 1351, 590, 946, 2347, 1755, 313, 314, 995)) bot.inventory.add(Item(id, if (id == 313 || id == 314) 100 else 1))
        for ((name, loc) in listOf("Lumbridge" to Location(3222, 3218, 0), "Draynor fishing" to Location(3087, 3230, 0), "Barbarian Village" to Location(3082, 3420, 0),
            "Varrock east mine" to Location(3285, 3366, 0), "Al Kharid mine" to Location(3299, 3300, 0), "Lumbridge cows" to Location(3253, 3270, 0), "Draynor trees" to Location(3085, 3235, 0))) {
            bot.properties.teleportLocation = loc
            Thread.sleep(1500)
            bot.location = loc
            val opts = IdleHere.nearby(bot)
            log("HERE $name: " + opts.joinToString(" | ") { "${it.first.group}: ${it.first.name}" }.ifEmpty { "(nothing)" })
        }
        Thread { Thread.sleep(1000); System.exit(0) }.start()
    }

    /** The Al Kharid toll gate: bots walk from Al Kharid to Draynor and back, paying 10 gp each way. */
    private fun setupToll() {
        val owner = AIPlayer.createNamed("TBoss", Location(3222, 3218, 0))
        IdleTestKit.fillBank(owner)
        val pt = IdleBots.party(owner)
        while (pt.recs.isNotEmpty()) IdleBots.dismiss(owner, 0)
        for (i in 1..4) IdleBots.hire(owner, "Tl$i")
        val bots = pt.recs.mapNotNull { pt.live[it] }
        for ((i, b) in bots.withIndex()) {
            b.properties.teleportLocation = if (i < 2) Location(3293, 3174, 0) else Location(3092, 3243, 0)
            Thread.sleep(500)
            IdleTravel.go(b, "dest", if (i < 2) Location(3092, 3243, 0) else Location(3293, 3174, 0))
        }
        var tick = 0
        GameWorld.Pulser.submit(object : Pulse(5) {
            override fun pulse(): Boolean {
                tick += 5
                if (tick % 200 == 0) log("toll: " + bots.joinToString { "${it.username}@${it.location} coins ${it.inventory.getAmount(995)} ${IdleEngine.active(it)?.activity ?: "arrived/stopped"}" })
                if (tick > 3000) { Thread { Thread.sleep(1000); System.exit(0) }.start(); return true }
                return false
            }
        })
    }

    /** Every shop of the shopping menu: a bot walks to each and must get there (the menu opens the shop on arrival). */
    private fun setupShops() {
        val owner = AIPlayer.createNamed("SBoss", Location(3222, 3218, 0))
        IdleTestKit.fillBank(owner)
        val pt = IdleBots.party(owner)
        while (pt.recs.isNotEmpty()) IdleBots.dismiss(owner, 0)
        for (i in 1..60) IdleBots.hire(owner, "Sh$i")
        val bots = pt.recs.mapNotNull { pt.live[it] }
        val shops = ArrayDeque(IdleShops.reachable())
        log("shops to visit: ${shops.size}")
        class Job(var shop: IdleShops.ShopInfo? = null, var since: Int = 0, var loc: Location? = null, var started: Boolean = false)
        val jobs = bots.map { Job() }
        var ok = 0; var fail = 0; var tick = 0
        GameWorld.Pulser.submit(object : Pulse(5) {
            override fun pulse(): Boolean {
                tick += 5
                for ((i, b) in bots.withIndex()) {
                    val j = jobs[i]
                    val sh = j.shop
                    if (sh == null) {
                        val n = shops.removeFirstOrNull() ?: continue
                        val loc = IdleShops.nearestLoc(b, n)
                        if (loc == null) { fail++; log("FAIL ${n.title}: no known shopkeeper place"); continue }
                        j.shop = n; j.since = tick; j.loc = loc
                        b.properties.teleportLocation = Location(3092, 3243, 0); j.started = false
                        continue
                    }
                    if (!j.started) {
                        if (tick - j.since < 15) continue
                        j.started = true; j.since = tick
                        IdleTravel.go(b, sh.title, j.loc!!)
                        continue
                    }
                    val near = b.location.z == j.loc!!.z && b.location.getDistance(j.loc!!) <= 6.0
                    if (near) { ok++; log("OK   ${sh.title} (${placeDesc(j.loc!!)}) in ${(tick - j.since) * 6 / 10}s"); IdleEngine.stop(b, null); j.shop = null }
                    else if (IdleEngine.active(b) == null && tick - j.since > 40) { fail++; log("FAIL ${sh.title} (${placeDesc(j.loc!!)}): the walk ended at ${b.location}"); j.shop = null }
                    else if (tick - j.since > 3000) { fail++; log("FAIL ${sh.title}: not there after 5 min (${b.location})"); IdleEngine.stop(b, null); j.shop = null }
                }
                if (shops.isEmpty() && jobs.all { it.shop == null }) { log("SHOPS DONE: $ok reached, $fail failed"); Thread { Thread.sleep(2000); System.exit(0) }.start(); return true }
                return false
            }
        })
    }

    /** The gnome at the Draynor bank: 3 free teleports a week, 10,000 gp after that. */
    private fun setupGnome() {
        val owner = AIPlayer.createNamed("GBoss", Location(3222, 3218, 0))
        IdleTestKit.fillBank(owner)
        owner.bank.remove(Item(995, owner.bank.getAmount(995)))
        owner.inventory.add(Item(995, 25_000))
        for (k in 1..6) {
            owner.properties.teleportLocation = Location(3092, 3243, 0); Thread.sleep(1200)
            val coinsBefore = owner.inventory.getAmount(995) + owner.bank.getAmount(995)
            val err = IdleTeleporters.gnomeGo(owner, owner)
            Thread.sleep(1500)
            val coinsAfter = owner.inventory.getAmount(995) + owner.bank.getAmount(995)
            log("GNOME try $k: ${err ?: "teleported"} | now at ${owner.location} | paid ${coinsBefore - coinsAfter} gp | free left ${IdleTeleporters.freeLeft(owner)}")
        }
        Thread { Thread.sleep(1000); System.exit(0) }.start()
    }

    /** The Gnome Stronghold agility course, from the mainland: the bot gets sent in by the gnome and must gain Agility xp. */
    private fun setupAgil() {
        val owner = AIPlayer.createNamed("ABoss", Location(3222, 3218, 0))
        IdleTestKit.fillBank(owner)
        val pt = IdleBots.party(owner)
        while (pt.recs.isNotEmpty()) IdleBots.dismiss(owner, 0)
        for (i in 1..3) IdleBots.hire(owner, "Ag$i")
        val bots = pt.recs.mapNotNull { pt.live[it] }
        val task = IdleCatalog.tasks.first { it.group == "Agility" && it.autoGroup == null && it.name.startsWith("Gnome") }
        val xp0 = bots.map { it.skills.getExperience(core.game.node.entity.skill.Skills.AGILITY) }
        for (b in bots) IdleEngine.start(b, task, 0, quiet = true)
        var tick = 0
        GameWorld.Pulser.submit(object : Pulse(5) {
            override fun pulse(): Boolean {
                tick += 5
                if (tick % 100 == 0) log("agility: " + bots.mapIndexed { i, b -> "${b.username}@${b.location} +${(b.skills.getExperience(core.game.node.entity.skill.Skills.AGILITY) - xp0[i]).toInt()}xp ${IdleEngine.active(b)?.activity ?: "stopped"}" }.joinToString(" | "))
                if (tick > 2400) { Thread { Thread.sleep(1000); System.exit(0) }.start(); return true }
                return false
            }
        })
    }

    /** One bot per skill runs that skill's "best for my level" task from scratch: which skills do not get going? */
    private fun setupAutos() {
        val owner = AIPlayer.createNamed("UBoss", Location(3222, 3218, 0))
        IdleTestKit.fillBank(owner)
        val pt = IdleBots.party(owner)
        while (pt.recs.isNotEmpty()) IdleBots.dismiss(owner, 0)
        val skills = listOf(core.game.node.entity.skill.Skills.HERBLORE, core.game.node.entity.skill.Skills.RUNECRAFTING, core.game.node.entity.skill.Skills.MAGIC,
            core.game.node.entity.skill.Skills.RANGE, core.game.node.entity.skill.Skills.PRAYER, core.game.node.entity.skill.Skills.FLETCHING, core.game.node.entity.skill.Skills.MINING, core.game.node.entity.skill.Skills.WOODCUTTING,
            core.game.node.entity.skill.Skills.COOKING, core.game.node.entity.skill.Skills.FISHING, core.game.node.entity.skill.Skills.CRAFTING, core.game.node.entity.skill.Skills.SMITHING, core.game.node.entity.skill.Skills.FIREMAKING,
            core.game.node.entity.skill.Skills.THIEVING, core.game.node.entity.skill.Skills.AGILITY, core.game.node.entity.skill.Skills.ATTACK)
        for ((i, _) in skills.withIndex()) IdleBots.hire(owner, "Au$i")
        val bots = pt.recs.mapNotNull { pt.live[it] }
        for (b in bots) { b.questRepository.getQuest(Quests.RUNE_MYSTERIES).setStage(b, 100); b.questRepository.getQuest(Quests.DRUIDIC_RITUAL).setStage(b, 100) }
        val tasks = skills.map { s -> IdleCatalog.tasks.firstOrNull { it.autoGroup != null && IdleCatalog.tasks.any { x -> x.group == it.autoGroup && x.skill == s && x.autoGroup == null } } }
        val xp0 = skills.mapIndexed { i, s -> bots[i].skills.getExperience(s) }
        for ((i, s) in skills.withIndex()) {
            val low = IdleCatalog.tasks.filter { it.skill == s && it.autoGroup == null }.sortedBy { it.level }.take(3)
            log("${core.game.node.entity.skill.Skills.SKILL_NAME[s]}: lowest tasks " + low.joinToString { "${it.name} (lvl ${it.level}): ${it.blockedReason(bots[i], owner) ?: "ok"}" })
        }
        for ((i, b) in bots.withIndex()) { val t = tasks[i]; if (t != null) IdleEngine.start(b, t, -1, quiet = false) else log("no task for skill ${skills[i]}") }
        var tick = 0
        GameWorld.Pulser.submit(object : Pulse(5) {
            override fun pulse(): Boolean {
                tick += 5
                if (tick % 200 == 0) for ((i, b) in bots.withIndex()) log("${core.game.node.entity.skill.Skills.SKILL_NAME[skills[i]]}: +${(b.skills.getExperience(skills[i]) - xp0[i]).toInt()} xp | ${IdleEngine.active(b)?.let { it.task.name + ": " + it.activity } ?: "stopped"} | ${b.location}")
                if (tick % 200 == 0) log("---")
                if (tick > 6000) { Thread { Thread.sleep(1000); System.exit(0) }.start(); return true }
                return false
            }
        })
    }

    /** Slayer: bots take tasks from the masters in the Blue Moon Inn and kill them. */
    private fun setupSlayer() {
        val owner = AIPlayer.createNamed("SlBoss", Location(3222, 3218, 0))
        IdleTestKit.fillBank(owner)
        val pt = IdleBots.party(owner)
        while (pt.recs.isNotEmpty()) IdleBots.dismiss(owner, 0)
        for (i in 1..8) IdleBots.hire(owner, "Sl$i")
        val bots = pt.recs.mapNotNull { pt.live[it] }.onEach { IdleTestAccount.maxOutPlayer(it) }
        val task = IdleCatalog.tasks.first { it.behaviour is SlayerTaskBehaviour }
        IdleSlayer.precompute()
        while (!IdleSlayer.ready) Thread.sleep(2000)
        for (b in bots) IdleEngine.start(b, task, 0, quiet = true)
        val xp0 = bots.map { it.skills.getExperience(core.game.node.entity.skill.Skills.SLAYER) }
        var tick = 0
        GameWorld.Pulser.submit(object : Pulse(5) {
            override fun pulse(): Boolean {
                tick += 5
                if (tick % 300 == 0) { for ((i, b) in bots.withIndex()) log("${b.username}: ${IdleSlayer.currentText(b)} | ${IdleEngine.active(b)?.activity ?: "stopped"} | +${(b.skills.getExperience(core.game.node.entity.skill.Skills.SLAYER) - xp0[i]).toInt()} slayer xp | ${b.location}"); log("---") }
                if (tick > 6000) { Thread { Thread.sleep(1000); System.exit(0) }.start(); return true }
                return false
            }
        })
    }

    /** Fast travel and "restock off": bots start far away from their work, with no bank trip first, and must reach it quickly. */
    private fun setupFast() {
        val owner = AIPlayer.createNamed("FBoss", Location(3222, 3218, 0))
        IdleTestKit.fillBank(owner)
        owner.setAttribute("idle:restock", false)
        val pt = IdleBots.party(owner)
        while (pt.recs.isNotEmpty()) IdleBots.dismiss(owner, 0)
        for (i in 1..20) IdleBots.hire(owner, "Fs$i")?.let { log("hire failed: $it") }
        val bots = pt.recs.mapNotNull { pt.live[it] }.onEach { IdleTestAccount.maxOutPlayer(it) }
        val starts = listOf(Location(2757, 3477, 0), Location(2655, 3283, 0), Location(2612, 3092, 0), Location(2810, 3442, 0), Location(2726, 3492, 0), Location(2586, 3419, 0))
        val groups = listOf("Mining", "Woodcutting", "Fishing", "Mining", "Woodcutting", "Fishing")
        val jobs = ArrayList<Pair<Player, IdleTask>>()
        for ((i, b) in bots.withIndex()) {
            val g = groups[i % groups.size]
            val cands = IdleCatalog.tasks.filter { it.group == g && it.autoGroup == null && it.hubs.any { h -> h.x in 2900..3300 && h.y in 3150..3450 && h.z == 0 } }
            val task = cands[i % cands.size]
            b.properties.teleportLocation = if (i < 6) starts[i] else Location(3222, 3218, 0)
            jobs.add(b to task)
        }
        Thread.sleep(1500)
        val t0 = System.currentTimeMillis()
        val first = HashMap<String, Long>(); val bankSeen = HashSet<String>()
        for ((b, task) in jobs) IdleEngine.start(b, task, 0, quiet = true)
        var tick = 0
        GameWorld.Pulser.submit(object : Pulse(5) {
            override fun pulse(): Boolean {
                tick += 5
                for ((b, task) in jobs) {
                    val s = IdleEngine.active(b) ?: continue
                    if (s.activity.contains("bank", true)) bankSeen.add(b.username)
                    if (s.state == IdleState.WORK && b.username !in first) first[b.username] = (System.currentTimeMillis() - t0) / 1000
                }
                if (tick % 300 == 0) log("fast: working ${first.size}/${jobs.size} | bank trips seen: ${bankSeen.size} | " + jobs.take(6).joinToString { (b, task) -> "${b.username} ${task.name}: ${first[b.username] ?: "-"}s @${b.location}" } + " | unlocked cities ${IdleTeleporters.unlockedCount(owner)}")
                if (tick > 4200) { Thread { Thread.sleep(1000); System.exit(0) }.start(); return true }
                return false
            }
        })
    }

    /** One bot does Dragon Slayer alone, from scratch; when it is done the quest is reset and it does it again, three times in all. */
    private fun setupDs1() {
        val owner = AIPlayer.createNamed("D1Boss", Location(3222, 3218, 0))
        IdleTestKit.fillBank(owner)
        val pt = IdleBots.party(owner)
        while (pt.recs.isNotEmpty()) IdleBots.dismiss(owner, 0)
        IdleBots.hire(owner, "Dsr")
        val b = pt.recs.mapNotNull { pt.live[it] }.first()
        IdleTestAccount.maxOutPlayer(b)
        b.questRepository.incrementPoints(32)
        val dq = Quests.DRAGON_SLAYER
        val task = IdleCatalog.tasks.first { it.quest == dq }
        val questItems = intArrayOf(1535, 1536, 1537, 1538, 1540, 1542, 1543, 1544, 1545, 1546, 1547, 1548, 11279, 301, 1791, 950, 1907, 2402)
        fun reset() {
            IdleEngine.stop(b, null)
            val qd = b.savedData.questData
            for (k in listOf("ship", "repaired", "ned", "memorized")) qd.setDragonSlayerAttribute(k, false)
            qd.dragonSlayerPlanks = 0
            for (i in 0 until 4) qd.dragonSlayerItems[i] = false
            for (id in questItems) { b.inventory.remove(Item(id, b.inventory.getAmount(id))); b.equipment.remove(Item(id, 1)); owner.bank.remove(Item(id, owner.bank.getAmount(id).coerceAtMost(1000))) }
            b.removeAttribute("ds:ground-done"); b.removeAttribute("ds:orange-used"); b.removeAttribute("ds:blue-used"); b.removeAttribute("demon-slayer:cutscene")
            b.questRepository.setStageNonmonotonic(b.questRepository.getQuest(dq), 0)
            b.questRepository.syncPoints(); b.questRepository.incrementPoints(32)
            b.properties.teleportLocation = Location(3092, 3243, 0)
        }
        reset()
        var runs = 0; var tick = 0; var startTick = 0
        GameWorld.Pulser.submit(object : Pulse(5) {
            var started = false
            override fun pulse(): Boolean {
                tick += 5
                if (!started && tick > 40) { started = true; startTick = tick; IdleEngine.start(b, task, 0, quiet = true) }
                if (started && tick % 300 == 0) log("run ${runs + 1}: stage ${b.questRepository.getStage(dq)} | ${IdleEngine.active(b)?.activity ?: "STOPPED"} | ${b.location} | ${(tick - startTick) * 6 / 600} min")
                if (started && b.questRepository.getStage(dq) >= 100) {
                    runs++
                    log("DRAGON SLAYER COMPLETED #$runs after ${(tick - startTick) * 6 / 600} min")
                    if (runs >= 3) { log("DS1 DONE: 3 completions"); Thread { Thread.sleep(2000); System.exit(0) }.start(); return true }
                    reset(); started = false; tick = 0
                }
                if (tick > 90000) { log("DS1 GAVE UP: run ${runs + 1} did not finish"); Thread { Thread.sleep(2000); System.exit(0) }.start(); return true }
                return false
            }
        })
    }

    /** Farming: one bot per kind of patch runs its patches; each patch's tab line is logged. */
    private fun setupFarm() {
        val owner = AIPlayer.createNamed("FBoss", Location(3222, 3218, 0))
        IdleTestKit.fillBank(owner)
        val pt = IdleBots.party(owner)
        while (pt.recs.isNotEmpty()) IdleBots.dismiss(owner, 0)
        val kinds = listOf(content.global.skill.farming.PatchType.ALLOTMENT, content.global.skill.farming.PatchType.FLOWER_PATCH, content.global.skill.farming.PatchType.HOPS_PATCH,
            content.global.skill.farming.PatchType.BUSH_PATCH, content.global.skill.farming.PatchType.TREE_PATCH, content.global.skill.farming.PatchType.FRUIT_TREE_PATCH)
        for (i in kinds.indices) IdleBots.hire(owner, "Fm$i")
        val bots = pt.recs.mapNotNull { pt.live[it] }.onEach { IdleTestAccount.maxOutPlayer(it) }
        for ((i, b) in bots.withIndex()) {
            for (id in listOf(5341, 5343, 952, 5325, 5329)) IdleBots.bankFor(b).add(Item(id, 1))
            for (pl in content.global.skill.farming.Plantable.values().filter { it.applicablePatch == kinds[i] }) IdleBots.bankFor(b).add(Item(pl.itemID, 20))
            val task = IdleCatalog.tasks.first { it.group == "Farming" && it.name == "Run: " + kinds[i].name.lowercase().replace('_', ' ').replace(" patch", "") + "s" }
            IdleEngine.start(b, task, 0, quiet = true)
        }
        var tick = 0
        GameWorld.Pulser.submit(object : Pulse(5) {
            override fun pulse(): Boolean {
                tick += 5
                if (tick % 200 == 0) for ((i, b) in bots.withIndex()) {
                    log("farm ${kinds[i]}: ${b.location} | ${IdleEngine.active(b)?.activity ?: "stopped"}")
                    for (sp in IdleFarm.SPOTS.filter { it.patch.type == kinds[i] }) log("  ${sp.place}: ${IdleFarm.status(b, sp)}")
                }
                if (tick > 6000) { Thread { Thread.sleep(1000); System.exit(0) }.start(); return true }
                return false
            }
        })
    }

    /** Cannoning and cannonballs: one bot smelts cannonballs, one cannons Barbarians, one buys the cannon, one runs cannonballs to the cannoner. */
    private fun setupCannon() {
        val owner = AIPlayer.createNamed("CBoss", Location(3222, 3218, 0))
        IdleTestKit.fillBank(owner)
        val pt = IdleBots.party(owner)
        while (pt.recs.isNotEmpty()) IdleBots.dismiss(owner, 0)
        for (n in listOf("Cs", "Cc", "Cb", "Cr")) IdleBots.hire(owner, n)
        val bots = pt.recs.mapNotNull { pt.live[it] }.onEach { IdleTestAccount.maxOutPlayer(it) }
        for (b in bots) { b.questRepository.setStageNonmonotonic(b.questRepository.getQuest(Quests.DWARF_CANNON), 100); b.questRepository.syncronizeTab(b) }
        val tasks = listOf(
            IdleCatalog.tasks.first { it.name == "Smelt cannonballs" },
            IdleCatalog.tasks.first { it.group == "Ranged - Cannon" && it.name.startsWith("Barbarian") },
            IdleCatalog.tasks.first { it.group == "Ranged - Cannon" && it.name.startsWith("Buy a Dwarf") })
        IdleBots.bankFor(bots[0]).let { it.add(Item(4, 1)); it.add(Item(2353, 200)) }
        IdleBots.bankFor(bots[1]).let { b -> for (id in IdleCannon.PARTS) b.add(Item(id, 1)); b.add(Item(2, 400)) }
        IdleBots.bankFor(bots[2]).add(Item(995, 2_000_000))
        IdleBots.bankFor(bots[3]).add(Item(2, 500))
        for ((i, b) in bots.take(3).withIndex()) IdleEngine.start(b, tasks[i], 0, quiet = true)
        var tick = 0
        GameWorld.Pulser.submit(object : Pulse(5) {
            override fun pulse(): Boolean {
                tick += 5
                if (tick == 600) IdleEngine.start(bots[3], IdleCatalog.tasks.first { it.name.startsWith("Run cannonballs") }, 0, quiet = true)
                if (tick % 100 == 0) {
                    val h = IdleCannon.handlerOf(bots[1])
                    log("cannoning: ${bots[1].location} ranged xp ${bots[1].skills.getExperience(core.game.node.entity.skill.Skills.RANGE).toInt()}, cannon=${h?.cannonballs ?: "none"} | ${IdleEngine.active(bots[1])?.activity ?: "stopped"}")
                    log("runner: ${bots[3].location} balls=${bots[3].inventory.getAmount(2)} | ${IdleEngine.active(bots[3])?.activity ?: "stopped"}")
                }
                if (tick > 4000) { Thread { Thread.sleep(1000); System.exit(0) }.start(); return true }
                return false
            }
        })
    }

    /** The Order of the Cabbage: followers spawn, wander, pick cabbages. */
    private fun setupCult() {
        IdleCult.set(true)
        var tick = 0
        GameWorld.Pulser.submit(object : Pulse(5) {
            override fun pulse(): Boolean {
                tick += 5
                IdleCult.tick(tick)
                if (tick % 100 == 0) {
                    val m = IdleCult.membersForTest()
                    m.firstOrNull()?.let { f -> log("cult sample ${f.username}: equipment=${f.equipment.toArray().filterNotNull().map { it.id }}") }
                    log("cult: ${m.size} followers, ${m.map { it.location }.distinct().size} distinct spots, holding cabbages: ${m.count { it.inventory.contains(1965, 1) || it.inventory.contains(1967, 1) }}, outfit on: ${m.count { it.equipment.containsAtLeastOneItem(1135) }}")
                }
                if (tick > 1500) { Thread { Thread.sleep(500); System.exit(0) }.start(); return true }
                return false
            }
        })
    }

    /** How many folk before the game lags: the real tick length (600 ms) with 0, 100, 300, 500 and 800 bots out working. */
    private fun setupLag() {
        var last = System.nanoTime(); val gaps = ArrayList<Double>()
        GameWorld.Pulser.submit(object : Pulse(1) {
            override fun pulse(): Boolean { val now = System.nanoTime(); synchronized(gaps) { gaps.add((now - last) / 1e6) }; last = now; return false }
        })
        fun measure(label: String, seconds: Int) {
            synchronized(gaps) { gaps.clear() }
            Thread.sleep(seconds * 1000L)
            val g = synchronized(gaps) { ArrayList(gaps) }
            val late = g.count { it > 700.0 }
            log("LAG $label: ${g.size} ticks, average ${"%.0f".format(g.average())} ms, worst ${"%.0f".format(g.maxOrNull() ?: 0.0)} ms, ${late} ticks over 700 ms")
        }
        Thread {
            Thread.sleep(20000)
            measure("0 folk", 30)
            IdleWorld.enabled = true; IdleWorld.chat = true
            for (n in listOf(100, 300, 500, 800)) {
                IdleWorld.count = n
                GameWorld.Pulser.submit(object : Pulse(1) { override fun pulse(): Boolean { IdleWorld.apply(); return true } })
                Thread.sleep(60000)          // they log in and start their tasks
                measure("$n folk", 45)
            }
            IdleCult.set(true)
            Thread.sleep(15000)
            measure("800 folk + 120 cabbage followers", 45)
            System.exit(0)
        }.start()
    }

    /** The Falador Massacre: a bot in town with items must run to the bank, deposit, die and wake up at its spawn with everything banked. */
    private fun setupMassacre() {
        val owner = AIPlayer.createNamed("MBoss", Location(3222, 3218, 0))
        IdleTestKit.fillBank(owner)
        val pt = IdleBots.party(owner)
        while (pt.recs.isNotEmpty()) IdleBots.dismiss(owner, 0)
        IdleBots.hire(owner, "Mv")
        val b = pt.recs.mapNotNull { pt.live[it] }.first()
        b.inventory.add(Item(995, 12345)); b.inventory.add(Item(1511, 5)); b.inventory.add(Item(1265, 1))
        b.properties.teleportLocation = Location(3000, 3378, 0)
        val bank = IdleBots.bankFor(b)
        val logs0 = bank.getAmount(1511)
        var tick = 0; var started = false
        GameWorld.Pulser.submit(object : Pulse(1) {
            override fun pulse(): Boolean {
                tick++
                if (tick == 30) { started = IdleMassacre.start(tick); log("MASSACRE started=$started") }
                if (tick > 30) IdleMassacre.tick(tick)
                if (tick > 30 && tick % 25 == 0) log("massacre t=${tick - 30}: bot at ${b.location} hp=${b.skills.lifepoints} inv=${b.inventory.itemCount()} banked logs +${bank.getAmount(1511) - logs0} running=${IdleMassacre.running}")
                if (tick > 700) { Thread { Thread.sleep(500); System.exit(0) }.start(); return true }
                return false
            }
        })
    }

    /** The hi-scores: 40 folk work for a while, then the top of the list (with quest points and friends) is logged. */
    private fun setupHs() {
        Thread {
            Thread.sleep(20000)
            IdleWorld.enabled = true; IdleWorld.chat = true; IdleWorld.count = 40
            GameWorld.Pulser.submit(object : Pulse(1) { override fun pulse(): Boolean { IdleWorld.apply(); return true } })
            for (round in 1..3) {
                Thread.sleep(90000)
                val viewer = IdleWorld.ownerPlayer() ?: continue
                val rows = IdleHiscores.rows(viewer)
                log("HISCORES round $round: ${rows.size} characters")
                rows.take(8).forEachIndexed { i, r -> log("  ${i + 1}. ${r.name} total ${r.total}, xp ${r.xp}, cb ${r.combat}, quest points ${r.quests} (${r.who})") }
                log("  spread: ${IdleWorld.live().map { it.location.x / 64 * 100 + it.location.y / 64 }.distinct().size} map regions, friends made: ${IdleWorld.live().count { IdleWorld.friendsOf(it).isNotEmpty() }}")
            }
            System.exit(0)
        }.start()
    }

    /** Firemaking: the bot fetches logs at the Varrock bank, walks away and lights a line of fires. */
    private fun setupFire() {
        val owner = AIPlayer.createNamed("FiBoss", Location(3222, 3218, 0))
        IdleTestKit.fillBank(owner)
        val pt = IdleBots.party(owner)
        while (pt.recs.isNotEmpty()) IdleBots.dismiss(owner, 0)
        IdleBots.hire(owner, "Fi")
        val b = pt.recs.mapNotNull { pt.live[it] }.first()
        IdleTestAccount.maxOutPlayer(b)
        val task = IdleCatalog.tasks.first { it.group == "Firemaking" && it.autoGroup == null && it.name == "Burn Logs" }
        IdleEngine.start(b, task, 0, quiet = true)
        var tick = 0
        GameWorld.Pulser.submit(object : Pulse(5) {
            override fun pulse(): Boolean {
                tick += 5
                if (tick % 100 == 0) {
                    val fires = core.game.world.map.RegionManager.forId(b.location.regionId).assembleObjectList(0).count { it.name.equals("Fire", true) && it.location.getDistance(b.location) < 40 }
                    log("fire: ${b.location} fires near=$fires logs=${b.inventory.getAmount(1511)} +${b.skills.getExperience(core.game.node.entity.skill.Skills.FIREMAKING).toInt()} xp | ${IdleEngine.active(b)?.activity ?: "stopped"}")
                }
                if (tick > 2400) { Thread { Thread.sleep(500); System.exit(0) }.start(); return true }
                return false
            }
        })
    }

    /** The Custom tab: record a tree click for a bot, save it, run it and watch the Woodcutting xp. */
    private fun setupCustom() {
        val owner = AIPlayer.createNamed("KBoss", Location(3222, 3218, 0))
        IdleTestKit.fillBank(owner)
        val pt = IdleBots.party(owner)
        while (pt.recs.isNotEmpty()) IdleBots.dismiss(owner, 0)
        IdleBots.hire(owner, "Kr")
        val b = pt.recs.mapNotNull { pt.live[it] }.first()
        IdleTestAccount.maxOutPlayer(b)
        b.inventory.add(Item(1351, 1))
        b.properties.teleportLocation = Location(3203, 3243, 0)
        Thread.sleep(2500)
        val tree = core.game.world.map.RegionManager.forId(b.location.regionId).assembleObjectList(0).filter { it.isActive && it.name.equals("Tree", true) }.minByOrNull { it.location.getDistance(b.location) }
        if (tree == null) { log("CUSTOM: no tree found"); System.exit(0); return }
        IdleRecorder.start(owner)
        for (oi in 0..4) { IdleRecorder.capture(core.net.packet.`in`.Packet.SceneryAction(owner, oi, tree.id, tree.location.x, tree.location.y)); if (IdleRecorder.stepCount(owner) > 0) break }
        log("CUSTOM: recorded ${IdleRecorder.stepCount(owner)} step(s) on tree ${tree.id} at ${tree.location}; saved: ${IdleRecorder.save(owner, "Chop test") ?: "ok"}")
        val c = IdleRecorder.customs(owner).first()
        log("CUSTOM: task '${c.name}' steps: ${c.steps.joinToString { it.text() }}")
        val xp0 = b.skills.getExperience(core.game.node.entity.skill.Skills.WOODCUTTING)
        IdleEngine.start(b, IdleRecorder.taskFor(c), 0, quiet = true)
        var tick = 0
        GameWorld.Pulser.submit(object : Pulse(5) {
            override fun pulse(): Boolean {
                tick += 5
                if (tick % 100 == 0) log("custom run: ${b.location} +${(b.skills.getExperience(core.game.node.entity.skill.Skills.WOODCUTTING) - xp0).toInt()} woodcutting xp | ${IdleEngine.active(b)?.activity ?: "stopped"}")
                if (tick > 1200) { Thread { Thread.sleep(500); System.exit(0) }.start(); return true }
                return false
            }
        })
    }

    private fun setup() {
        if (System.getProperty("idlescape.massacre") != null) { Thread { Thread.sleep(8000); setupMassacre() }.start(); return }
        if (System.getProperty("idlescape.fire") != null) { Thread { Thread.sleep(8000); setupFire() }.start(); return }
        if (System.getProperty("idlescape.hs") != null) { setupHs(); return }
        if (System.getProperty("idlescape.lag") != null) { setupLag(); return }
        if (System.getProperty("idlescape.custom") != null) { Thread { Thread.sleep(8000); setupCustom() }.start(); return }
        if (System.getProperty("idlescape.cult") != null) { Thread { Thread.sleep(8000); setupCult() }.start(); return }
        if (System.getProperty("idlescape.farm") != null) { Thread { Thread.sleep(8000); setupFarm() }.start(); return }
        if (System.getProperty("idlescape.cannon") != null) { Thread { Thread.sleep(8000); setupCannon() }.start(); return }
        if (System.getProperty("idlescape.ds1") != null) { Thread { Thread.sleep(8000); setupDs1() }.start(); return }
        if (System.getProperty("idlescape.fast") != null) { Thread { Thread.sleep(8000); setupFast() }.start(); return }
        if (System.getProperty("idlescape.slayer") != null) { Thread { Thread.sleep(8000); setupSlayer() }.start(); return }
        if (System.getProperty("idlescape.autos") != null) { Thread { Thread.sleep(8000); setupAutos() }.start(); return }
        if (System.getProperty("idlescape.agil") != null) { Thread { Thread.sleep(8000); setupAgil() }.start(); return }
        if (System.getProperty("idlescape.gnome") != null) { Thread { Thread.sleep(8000); setupGnome() }.start(); return }
        if (System.getProperty("idlescape.shops") != null) { Thread { Thread.sleep(8000); setupShops() }.start(); return }
        if (System.getProperty("idlescape.toll") != null) { Thread { Thread.sleep(8000); setupToll() }.start(); return }
        if (System.getProperty("idlescape.here") != null) { Thread { Thread.sleep(8000); setupHere() }.start(); return }
        System.getProperty("idlescape.dsquests")?.let { setupQuests(it); return }
        val owner = AIPlayer.createNamed("DsBoss", Location(3222, 3218, 0))
        IdleTestKit.fillBank(owner)
        val pt = IdleBots.party(owner)
        while (pt.recs.isNotEmpty()) IdleBots.dismiss(owner, 0)
        val names = listOf("Full", "Maze", "Magic", "Ship", "Elvarg", "Oziach")
        for (n in names) IdleBots.hire(owner, "Ds$n")?.let { log("hire failed: $it") }
        val bots = pt.recs.mapNotNull { pt.live[it] }.onEach { IdleTestAccount.maxOutPlayer(it) }
        val dq = Quests.DRAGON_SLAYER
        fun give(b: Player, vararg ids: Int) { for (i in ids) b.inventory.add(Item(i, 1)) }
        fun stage(b: Player, st: Int) { b.questRepository.getQuest(dq).setStage(b, st) }
        val applied = BooleanArray(bots.size)
        fun apply(i: Int, b: Player) {
            val qd = b.savedData.questData
            when (i) {
                1, 2, 3 -> { stage(b, 20); give(b, 1540, 1542); qd.setDragonSlayerAttribute("ship", true); qd.setDragonSlayerAttribute("repaired", true); qd.setDragonSlayerAttribute("ned", i == 3)
                    if (i != 1) give(b, 1535); if (i == 3) give(b, 1536, 1537) }
                4 -> { stage(b, 40); give(b, 1540); b.properties.teleportLocation = Location(2849, 3238, 0) }
                5 -> { stage(b, 40); give(b, 11279) }
            }
        }
        for ((i, b) in bots.withIndex()) {
            b.questRepository.incrementPoints(32)
            IdleCatalog.tasks.firstOrNull { it.quest == dq }?.let { IdleEngine.start(b, it, 0, quiet = true) }
            if (i == 0) applied[i] = true
        }
        var tick = 0
        GameWorld.Pulser.submit(object : Pulse(5) {
            override fun pulse(): Boolean {
                tick += 5
                for ((i, b) in bots.withIndex()) if (!applied[i] && IdleEngine.active(b)?.state == IdleState.WORK) { applied[i] = true; apply(i, b) }
                if (tick % 100 == 0) {
                    for ((i, b) in bots.withIndex()) {
                        val s = IdleEngine.active(b)
                        log("${names[i]}: stage ${b.questRepository.getStage(dq)} at ${b.location} | ${s?.activity ?: "STOPPED"}")
                    }
                    log("--- pathing: ${IdlePathing.poolInfo()}")
                }
                if (bots.all { it.questRepository.getStage(dq) >= 100 } || tick > 12000) {
                    log("DS DONE: " + bots.joinToString { "${it.username}=${it.questRepository.getStage(dq)}" })
                    Thread { Thread.sleep(2000); System.exit(0) }.start()
                    return true
                }
                return false
            }
        })
    }
}
