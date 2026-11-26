package content.global.idle

import core.api.Commands
import core.api.LogoutListener
import core.api.StartupListener
import core.api.TickListener
import core.api.sendMessage
import core.game.node.entity.player.Player
import core.game.node.item.Item
import core.game.system.command.Privilege
import core.game.world.map.Location

/** Prefix of messages the client intercepts to fill its Idle Menu (never shown in chat). */
const val IDLE_MSG = "@@IDLE@@"

/** Game messages longer than 255 characters are rejected by the server, so every idle message is capped. */
fun cut(s: String, n: Int) = if (s.length <= n) s else s.substring(0, n - 1) + "~"

/** Raw (never line-wrapped) message to the client's idle menu. */
fun idleRaw(p: Player, msg: String) { if (p.isArtificial) return; p.packetDispatch.sendMessage(cut(msg, 250)) }

/** A short notice shown in the idle menu footer (the chat box is replaced by the menu). */
fun idleNotice(p: Player, text: String) {
    val owner = IdleBots.ownerOf(p)
    if (owner != null) { idleRaw(owner, "${IDLE_MSG}M|${cut("[${p.username}] $text", 200)}"); return }
    idleRaw(p, "${IDLE_MSG}M|${cut(text, 200)}")
    sendMessage(p, text)
}

/** Dev only: start the server with -Didlescape.scan=1 to regenerate data/configs/idle_hubs.json, then it exits. */
class IdleStartup : StartupListener {
    override fun startup() {
        if (System.getProperty("idlescape.pathtest") != null) { IdlePathTest.start(); return }
        if (System.getProperty("idlescape.autotest") == "tour") { IdleTour.start(); return }
        if (System.getProperty("idlescape.autotest") == "rune") { IdleRuneRun.start(); return }
        if (System.getProperty("idlescape.autotest") == "ds") { IdleDsTest.start(); return }
        if (System.getProperty("idlescape.autotest") == "banks") { IdleBankTour.start(); return }
        if (System.getProperty("idlescape.autotest") == "cc") { IdleCraftCombatTest.start(); return }
        if (System.getProperty("idlescape.autotest") == "combo") { IdleAutoTest.start(); IdleCraftCombatTest.start(); return }
        if (System.getProperty("idlescape.autotest") != null) { IdleAutoTest.start(); return }
        if (System.getProperty("idlescape.selftest") != null) {
            Thread {
                try {
                    Thread.sleep(8000)
                    val start = Location(3222, 3222, 0)
                    println("[SelfTest] banks known: ${IdleHubs.banks.size}")
                    for (b in IdleHubs.banks.filter { it.z == 0 && it.getDistance(start) < 400 }.sortedBy { it.getDistance(start) }.take(10)) {
                        val t0 = System.currentTimeMillis()
                        val r = IdlePathing.planAsync(start, b).get()
                        println("[SelfTest] Lumbridge -> bank $b : ${if (r == null) "NO ROUTE" else "${r.steps.size} waypoints, ${r.steps.count { it.door != null }} doors"} in ${System.currentTimeMillis() - t0} ms")
                    }
                    val up = Location(3208, 3221, 2)
                    val r3 = IdlePathing.planAsync(start, up).get()
                    println("[SelfTest] courtyard -> castle bank (floor 2): " + (if (r3 == null) "NO ROUTE" else r3.steps.joinToString(" > ") { st -> if (st.use != null) "[${st.option} ${st.use.name} @${st.loc}]" else if (st.door != null) "[door @${st.loc}]" else "${st.loc.x},${st.loc.y},${st.loc.z}" }))
                    val back = IdlePathing.planAsync(up, Location(3248, 3234, 0)).get()
                    println("[SelfTest] castle bank (floor 2) -> east of Lumbridge: " + (if (back == null) "NO ROUTE" else back.steps.joinToString(" > ") { st -> if (st.use != null) "[${st.option} ${st.use.name} @${st.loc}]" else if (st.door != null) "[door @${st.loc}]" else "${st.loc.x},${st.loc.y},${st.loc.z}" }))
                    val reg = core.game.world.map.RegionManager.forId(start.regionId)
                    core.game.world.map.Region.load(reg)
                    for (z in 0..2) for (o in reg.assembleObjectList(z)) {
                        val n = o.name.lowercase()
                        if ((n.contains("stair") || n.contains("ladder")) && o.location.getDistance(start) < 40) {
                            println("[SelfTest] climb object z=$z ${o.name} id=${o.id} at ${o.location} options=${o.definition.options?.toList()} active=${o.isActive}")
                        }
                    }
                    val inv = ArrayList<String>()
                    for (id in 0..9000) {
                        try {
                            val d = core.cache.def.impl.NPCDefinition.forId(id)
                            if (d != null && (d.anIntArray868 == null || d.anIntArray868.isEmpty()) && d.childNPCIds == null) inv.add("$id:${d.name}")
                        } catch (e: Throwable) { }
                    }
                    println("[SelfTest] model-less npcs: ${inv.size}: ${inv.take(60)}")
                    val flagHere = core.game.world.map.RegionManager.getClippingFlag(start)
                    println("[SelfTest] clipping flag at start = $flagHere")
                } catch (e: Throwable) { e.printStackTrace() }
                System.exit(0)
            }.start()
            return
        }
        if (System.getProperty("idlescape.scan") == null) return
        Thread {
            try { IdleHubs.scan(IdleCatalog.interestingObjectIds()) { println("[IdleScan] $it") } } catch (e: Throwable) { e.printStackTrace() }
            System.exit(0)
        }.start()
    }
}

class IdleTicker : TickListener {
    private var counter = 0
    override fun tick() {
        IdleEngine.tick()
        IdleWorld.tick()
        if (core.ServerConstants.IDLE_MENU_ONLY && ++counter % 8 == 0) IdleStarter.processNewPlayers()
    }
}

/**
 * In idle-only mode nobody can click NPCs, so Tutorial Island can't be played. New players skip it automatically
 * (once character design is done) and get a starter tool kit and 10,000 gp in their bank.
 */
object IdleStarter {
    private const val DONE = "/save:idle:starter"
    private val KIT = listOf(
        1351 to 1, 1265 to 1, 590 to 1, 946 to 1, 1755 to 1, 2347 to 1, 1733 to 1, 1734 to 300, 1925 to 1, 1931 to 1,
        303 to 1, 307 to 1, 313 to 200, 309 to 1, 314 to 200, 301 to 1, 311 to 1,
        1277 to 1, 1171 to 1, 841 to 1, 882 to 200, 2142 to 20, 995 to 10_000
    )

    /** Same effect as choosing "Yes, I'm ready" with the Magic Instructor, without any clicking. */
    private fun finishTutorial(p: Player) {
        p.dialogueInterpreter.close()
        p.setAttribute("/save:tutorial:stage", 71)
        p.setAttribute("/save:tutorial:complete", true)
        core.api.setVarbit(p, 3756, 0)
        core.api.setVarp(p, 281, 1000, true)
        core.api.closeOverlay(p)
        p.inventory.clear(); p.bank.clear(); p.equipment.clear()
        p.interfaceManager.restoreTabs()
        p.interfaceManager.setViewedTab(3)
        content.region.misc.tutisland.handlers.TutorialStage.removeHintIcon(p)
        p.unhook(content.region.misc.tutisland.handlers.TutorialKillReceiver)
        p.unhook(content.region.misc.tutisland.handlers.TutorialFireReceiver)
        p.unhook(content.region.misc.tutisland.handlers.TutorialResourceReceiver)
        p.unhook(content.region.misc.tutisland.handlers.TutorialUseWithReceiver)
        p.unhook(content.region.misc.tutisland.handlers.TutorialInteractionReceiver)
        p.unhook(content.region.misc.tutisland.handlers.TutorialButtonReceiver)
        p.unhook(content.region.misc.tutisland.handlers.TutorialDialogPreserver)
        p.properties.teleportLocation = Location.create(3092, 3243, 0) // Draynor Village (next to its bank)
        p.inventory.refresh(); p.bank.refresh(); p.equipment.refresh()
    }

    fun processNewPlayers() {
        for (p in core.game.world.repository.Repository.players.toList()) {
            try {
                if (!p.isActive || p.isArtificial) continue
                if (!p.getAttribute("/save:tutorial:complete", false)) {
                    if (p.interfaceManager.isOpened) continue
                    finishTutorial(p)
                }
                if (!p.getAttribute(DONE, false) && p.getAttribute("/save:tutorial:complete", false)) {
                    p.setAttribute(DONE, true)
                    for ((id, n) in KIT) p.bank.add(Item(id, n))
                    p.bank.refresh()
                    idleNotice(p, "WELCOME TO IDLESCAPE! You start in Draynor Village with 10,000 gp and starter tools in your bank.")
                    idleRaw(p, "${IDLE_MSG}K|open")    // "Pick your character"
                }
            } catch (e: Exception) { e.printStackTrace() }
        }
    }
}

class IdleLogout : LogoutListener {
    override fun logout(player: Player) { IdleEngine.stop(player, null) }
}

/**
 * ::idle <id> [hub]        start a task (at work site number [hub]) for the character you are controlling
 * ::idle stop              stop it
 * ::idlelist <cat>         send a menu: 0 skilling, 1 combat, 2 money makers, 3 shops, 4 travel, 5 bots
 * ::idlewhere <id>         send the list of places a task can be done
 * ::idletravel <n>         go to place n
 * ::idleshop ...           shop finder (for you)
 * ::idlebot ...            hire / select / rename / dismiss bots
 */
class IdleCommands : Commands {
    override fun defineCommands() {
        define("idle", Privilege.STANDARD, "::idle <id [hub]|stop>", "Starts or stops an idle task.") { player, args ->
            val t = IdleBots.target(player)
            if (args.size < 2) { sendList(player, 0); return@define }
            if (args[1].equals("stop", true)) {
                IdleEngine.stop(t, "stopped by you")
                sendList(player, lastCategory(player))
                return@define
            }
            val task = args[1].toIntOrNull()?.let { IdleCatalog.get(it) }
            if (task == null) { idleNotice(player, "Unknown idle."); return@define }
            IdleEngine.start(t, task, args.getOrNull(2)?.toIntOrNull() ?: -1)
            sendList(player, task.category.ordinal)
        }
        define("idlewhere", Privilege.STANDARD, "::idlewhere <id>", "Lists the places a task can be done.") { player, args ->
            val task = args.getOrNull(1)?.toIntOrNull()?.let { IdleCatalog.get(it) } ?: return@define
            if (task.hubs.size <= 1) { IdleEngine.start(IdleBots.target(player), task); sendList(player, task.category.ordinal) }
            else sendWhere(player, task)
        }
        define("idletravel", Privilege.STANDARD, "::idletravel <n>", "Go to a place (n >= 100000: cast teleport n - 100000).") { player, args ->
            val n = args.getOrNull(1)?.toIntOrNull() ?: return@define
            if (n >= 100000) {
                val who = IdleBots.target(player)
                val owner = IdleBots.ownerOf(who) ?: who
                val err = IdleTeleports.cast(owner, who, n - 100000)
                idleNotice(player, err ?: "You cast ${IdleEngine.TELES[n - 100000].name}.")
                sendList(player, 4)
                return@define
            }
            val place = IdlePlaces.all.getOrNull(n) ?: return@define
            val who = IdleBots.target(player)
            val isGe = place.first.startsWith("Grand Exchange")
            if (isGe && who.location.z == 0 && who.location.getDistance(IdleGE.LOCATION) <= 12.0) { content.global.handlers.iface.ge.StockMarket.openFor(player); return@define }
            IdleTravel.go(who, place.first, place.second, openExchange = isGe)
            sendList(player, 4)
        }
        define("idlehere", Privilege.STANDARD, "::idlehere <taskId> <hub>", "Start a task from the spot you travelled to (no bank trip).") { player, args ->
            IdleHere.start(IdleBots.target(player), args.getOrNull(1)?.toIntOrNull() ?: return@define, args.getOrNull(2)?.toIntOrNull() ?: 0)
        }
        define("idleshops", Privilege.STANDARD, "::idleshops <n> | go <n>", "Shopping menu: show what a shop sells, or walk there and open it.") { player, args ->
            val go = args.getOrNull(1) == "go"
            val n = (if (go) args.getOrNull(2) else args.getOrNull(1))?.toIntOrNull() ?: 0
            if (go && n > 0) {
                val sh = IdleShops.reachable().getOrNull(n - 1) ?: return@define
                val who = IdleBots.target(player)
                val loc = IdleShops.nearestLoc(who, sh) ?: run { idleNotice(player, "I do not know where ${sh.title} is."); return@define }
                IdleTravel.go(who, sh.title, loc, openShop = if (who === player) sh.id else 0)
                idleNotice(player, "Walking to ${sh.title}; it opens when you arrive.")
            } else player.setAttribute("idle-shop", n)
            sendShops(player)
        }
        define("idlefarm", Privilege.STANDARD, "::idlefarm [go <n>]", "Farming tab: every patch with its timer; go n walks to a patch.") { player, args ->
            if (args.getOrNull(1) == "go") {
                val sp = IdleFarm.SPOTS.getOrNull((args.getOrNull(2)?.toIntOrNull() ?: 0) - 1) ?: return@define
                val who = IdleBots.target(player)
                IdleTravel.go(who, sp.place, sp.loc, openShop = 0)
                idleNotice(player, "Walking to ${sp.place}.")
            }
            sendFarm(player)
        }
        define("idlerec", Privilege.STANDARD, "::idlerec <start|cancel|save name|run n|del n>", "Custom tab: record your clicks as a new task, run or delete one.") { player, args ->
            when (args.getOrNull(1)) {
                "start" -> { IdleRecorder.start(player); idleNotice(player, "Recording: do the task by hand (idle mode is off while you record). Press STOP in the Custom tab when you are done.") }
                "cancel" -> IdleRecorder.cancel(player)
                "save" -> {
                    val err = IdleRecorder.save(player, args.drop(2).joinToString(" "))
                    idleNotice(player, err ?: "Saved! Your new task is in the Custom tab: click it to run it for ever.")
                }
                "run" -> {
                    val c = IdleRecorder.customs(player).getOrNull((args.getOrNull(2)?.toIntOrNull() ?: 0) - 1)
                    if (c != null) IdleEngine.start(IdleBots.target(player), IdleRecorder.taskFor(c), 0, quiet = true)
                }
                "del" -> IdleRecorder.delete(player, (args.getOrNull(2)?.toIntOrNull() ?: 0) - 1)
            }
            sendCustom(player)
        }
        define("idlemassacre", Privilege.STANDARD, "::idlemassacre", "Starts the Falador Massacre now (only when somebody is in Falador).") { player, _ ->
            val ok = IdleMassacre.start(IdleWorld.tickNumber())
            idleNotice(player, if (ok) "The Falador Massacre begins!" else "Nobody is in Falador (or it is already under way).")
        }
        define("idlehiscore", Privilege.STANDARD, "::idlehiscore [skill n | who n | back]", "The hi-scores: you, your bots and the living NPCs, overall or per skill; who n shows one character's levels.") { player, args ->
            when (args.getOrNull(1)) {
                "skill" -> { player.setAttribute("idle-hs-skill", args.getOrNull(2)?.toIntOrNull() ?: -1); player.removeAttribute("idle-hs-who") }
                "who" -> player.setAttribute("idle-hs-who", args.getOrNull(2)?.toIntOrNull() ?: 0)
                "back" -> player.removeAttribute("idle-hs-who")
            }
            val skill = player.getAttribute("idle-hs-skill", -1)
            val rows = IdleHiscores.rows(player, skill)
            val who = player.getAttribute("idle-hs-who", 0)
            begin(player, 15)
            if (who in 1..rows.size) {
                val r = rows[who - 1]
                row(player, -1, true, 0, "Hi-scores", "#|Skill|Level|Experience|||${r.name}")
                row(player, -2, true, 0, "Hi-scores", "<<|Back to the list|||||")
                for (i in 0 until core.game.node.entity.skill.Skills.NUM_SKILLS) row(player, 0, true, 0, "Hi-scores", "${i + 1}|${core.game.node.entity.skill.Skills.SKILL_NAME[i]}|${r.levels[i]}|${"%,d".format(r.xps[i].toLong())}|||")
                row(player, 0, true, 0, "Hi-scores", "|Total level|${r.total}|${"%,d".format(r.xp)}|cb ${r.combat}|QP ${r.quests}|${r.who}")
            } else {
                row(player, -1, true, 0, "Hi-scores", if (skill < 0) "#|Name|Total|Experience|Combat|Quest pts|Who" else "#|Name|${core.game.node.entity.skill.Skills.SKILL_NAME[skill]}|Experience|Total|Quest pts|Who")
                rows.take(150).forEachIndexed { i, r ->
                    if (skill < 0) row(player, i + 1, true, 0, "Hi-scores", "${i + 1}|${cut(r.name, 14)}|${r.total}|${"%,d".format(r.xp)}|${r.combat}|${r.quests}|${r.who}")
                    else row(player, i + 1, true, 0, "Hi-scores", "${i + 1}|${cut(r.name, 14)}|${r.levels[skill]}|${"%,d".format(r.xps[skill].toLong())}|${r.total}|${r.quests}|${r.who}")
                }
            }
            end(player, 15)
        }
        define("idlediary", Privilege.STANDARD, "::idlediary <n>", "Diary: open an entry (n > 0) or go back (n <= 0).") { player, args ->
            player.setAttribute("idle-diary", args.getOrNull(1)?.toIntOrNull()?.coerceAtLeast(0) ?: 0)
            sendDiary(player)
        }
        define("idlenpc", Privilege.STANDARD, "::idlenpc <id> | go <id>", "The living NPCs: switches, numbers, add one as a friend (click), walk to one (go).") { player, args ->
            val go = args.getOrNull(1) == "go"
            val n = (if (go) args.getOrNull(2) else args.getOrNull(1))?.toIntOrNull() ?: return@define
            if (n >= 100) {
                val b = IdleWorld.live().take(60).getOrNull(n - 100)
                if (b != null) {
                    if (go) {
                        IdleTravel.go(IdleBots.target(player), b.username, b.location, openShop = 0)
                        idleNotice(player, "Walking to ${b.username}: ${placeDesc(b.location)}.")
                    } else {
                        core.game.system.communication.CommunicationInfo.add(player, b.username)
                        idleNotice(player, "${b.username} is on your friends list now: you can see when they are online and where they are in the NPC tab (double-click to go to them).")
                    }
                }
            } else IdleWorld.menuAction(n)
            sendNpcs(player)
        }
        define("idlelist", Privilege.STANDARD, "::idlelist <category>", "Sends the idle menu to the client.") { player, args ->
            sendList(player, args.getOrNull(1)?.toIntOrNull() ?: 0)
        }
        define("idlebot", Privilege.STANDARD, "::idlebot <hire name|select n|rename n name|dismiss n>", "Manage hired bots.") { player, args ->
            val err: String? = when (args.getOrNull(1)) {
                "hire" -> {
                    // "hire c<class> <name>": the class picked in the "Pick your character" menu gives another starter set
                    val rest = args.drop(2)
                    val cls = rest.firstOrNull()?.takeIf { it.length == 2 && it[0] == 'c' && it[1].isDigit() }?.substring(1)?.toInt()
                    val nm = (if (cls != null) rest.drop(1) else rest).joinToString(" ")
                    val e = IdleBots.hire(player, nm)
                    if (e == null && cls != null) IdleClasses.give(player, cls, IdleBots.party(player).let { pt -> pt.recs.lastOrNull()?.let { pt.live[it] } } ?: player)?.let { idleNotice(player, "Hired ${IdleBots.formatName(nm)}. Another $it starter set is in your bank.") }
                    e
                }
                "select" -> { IdleBots.select(player, (args.getOrNull(2)?.toIntOrNull() ?: 0) - 1); null }
                "rename" -> IdleBots.rename(player, (args.getOrNull(2)?.toIntOrNull() ?: 0) - 1, args.drop(3).joinToString(" "))
                "dismiss" -> IdleBots.dismiss(player, (args.getOrNull(2)?.toIntOrNull() ?: 0) - 1)
                else -> null
            }
            if (err != null) idleNotice(player, err)
            else if (args.getOrNull(1) == "hire" && args.getOrNull(2)?.let { it.length == 2 && it[0] == 'c' && it[1].isDigit() } != true) idleNotice(player, "Hired ${IdleBots.formatName(args.drop(2).joinToString(" "))}! Pick a task for them: select them in the Bots tab, then use the other tabs.")
            sendBots(player)
        }
        define("idlebury", Privilege.STANDARD, "::idlebury <on|off|toggle>", "Bury the bones picked up while fighting (all characters).") { player, args ->
            val now = player.getAttribute("idle:bury", true)
            val v = when (args.getOrNull(1)) { "on" -> true; "off" -> false; else -> !now }
            player.setAttribute("/save:idle:bury", v)
            idleNotice(player, if (v) "Bury bones: ON. Bones picked up in combat are buried for Prayer XP." else "Bury bones: OFF. Bones are kept and banked.")
            idleRaw(player, "${IDLE_MSG}O|bury|${if (v) 1 else 0}")
        }
        define("idlenav", Privilege.STANDARD, "::idlenav <cat> <id>", "Menu navigation (skill lists, quest pages, catalog pages).") { player, args ->
            val cat = args.getOrNull(1)?.toIntOrNull() ?: return@define
            val id = args.getOrNull(2)?.toIntOrNull() ?: return@define
            navigate(player, cat, id)
        }
        define("idlebank", Privilege.STANDARD, "::idlebank <n>", "Walk to a bank.") { player, args ->
            val place = IdlePlaces.banks.getOrNull(args.getOrNull(1)?.toIntOrNull() ?: return@define) ?: return@define
            val who = IdleBots.target(player)
            val isGe = place.first.startsWith("Grand Exchange")
            if (isGe && who.location.z == 0 && who.location.getDistance(IdleGE.LOCATION) <= 12.0) { content.global.handlers.iface.ge.StockMarket.openFor(player); return@define }
            IdleTravel.go(who, place.first, place.second, openExchange = isGe)
            sendList(player, IdleCategory.BANKS.ordinal)
        }
        define("idleclass", Privilege.STANDARD, "::idleclass <n>", "Pick your character (once, when the account is created): gives the class starter kit.") { player, args ->
            val i = args.getOrNull(1)?.toIntOrNull() ?: return@define
            if (player.getAttribute("idle:class-done", false)) { idleNotice(player, "You already picked your character."); return@define }
            val name = IdleClasses.give(player, i) ?: return@define
            player.setAttribute("/save:idle:class-done", true)
            idleNotice(player, "You are a $name. Your starter kit is in your bank.")
        }
        define("idlerestock", Privilege.STANDARD, "::idlerestock <on|off|toggle>", "Restock: run to the bank and restock when a task starts (on), or start right where you stand (off).") { player, args ->
            val now = player.getAttribute("idle:restock", true)
            val v = when (args.getOrNull(1)) { "on" -> true; "off" -> false; else -> !now }
            player.setAttribute("/save:idle:restock", v)
            idleNotice(player, if (v) "Restock: ON. A new task first runs to the bank and restocks you." else "Restock: OFF. A new task starts at once with what you carry: no bank trip first.")
            idleRaw(player, "${IDLE_MSG}O|restock|${if (v) 1 else 0}")
        }
        define("idlerunballs", Privilege.STANDARD, "::idlerunballs <amount|all>", "Cannonball runner: how many cannonballs it brings to your cannoning bot (all = the whole stack).") { player, args ->
            val a = args.getOrNull(1)?.replace(",", "")?.replace("k", "000", true)?.replace("m", "000000", true)
            val n = if (a == null || a == "all") 0 else (a.toIntOrNull() ?: 0).coerceIn(0, Int.MAX_VALUE)
            player.setAttribute("/save:idle:runballs", n)
            idleNotice(player, if (n == 0) "Cannonball runner: brings the whole stack from the bank." else "Cannonball runner: brings ${"%,d".format(n)} cannonballs.")
        }
        define("idleprog", Privilege.STANDARD, "::idleprog <on|off|toggle>", "Auto progression: when the levels allow better gear and you can pay, characters buy it at the Grand Exchange.") { player, args ->
            val now = player.getAttribute("idle:autoprog", false)
            val v = when (args.getOrNull(1)) { "on" -> true; "off" -> false; else -> !now }
            player.setAttribute("/save:idle:autoprog", v)
            idleNotice(player, if (v) "Auto progression: ON. Characters with the levels and the coins go to the Grand Exchange for better gear and tools, then go back to work." else "Auto progression: OFF.")
            idleRaw(player, "${IDLE_MSG}O|prog|${if (v) 1 else 0}")
        }
        define("idleslaygear", Privilege.STANDARD, "::idleslaygear <on|off|toggle>", "Slayer: buy and use the equipment a task needs (all characters).") { player, args ->
            val now = player.getAttribute("idle:slayergear", true)
            val v = when (args.getOrNull(1)) { "on" -> true; "off" -> false; else -> !now }
            player.setAttribute("/save:idle:slayergear", v)
            idleNotice(player, if (v) "Slayer gear: ON. Your characters buy and use the equipment their Slayer task needs." else "Slayer gear: OFF. They use only what they already carry.")
            idleRaw(player, "${IDLE_MSG}O|slaygear|${if (v) 1 else 0}")
        }
        define("idlemode", Privilege.STANDARD, "::idlemode <on|off|toggle>", "Idle mode off: the engine stops steering your own character, so you can click anywhere.") { player, args ->
            val off = player.getAttribute("idle:off", false)
            val v = when (args.getOrNull(1)) { "on" -> true; "off" -> false; else -> off }   // v = idle mode on
            player.setAttribute("/save:idle:off", !v)
            if (!v) IdleEngine.stop(player, null)
            idleNotice(player, if (v) "Idle mode: ON." else "Idle mode: OFF. Your character is yours; click anywhere. Your bots keep working.")
            idleRaw(player, "${IDLE_MSG}O|mode|${if (v) 1 else 0}")
        }
        define("idletele", Privilege.STANDARD, "::idletele <on|off|toggle>", "Use teleport spells for long trips when the Magic level and the runes allow it.") { player, args ->
            val now = player.getAttribute("idle:magictravel", false)
            val v = when (args.getOrNull(1)) { "on" -> true; "off" -> false; else -> !now }
            player.setAttribute("/save:idle:magictravel", v)
            idleNotice(player, if (v) "Magic travel: ON. Long trips use Varrock / Lumbridge / Falador Teleport when the level (25 / 31 / 37) and the runes in your bank allow it." else "Magic travel: OFF. Everything is walked.")
            idleRaw(player, "${IDLE_MSG}O|tele|${if (v) 1 else 0}")
        }
        define("idlerunes", Privilege.STANDARD, "::idlerunes", "Puts runes and a magic staff in your bank (for the Magic combat style).") { player, _ ->
            for (id in IdleCatalog.RUNES) player.bank.add(Item(id, 5000))
            player.bank.add(Item(IdleCatalog.STAVES[0], 1))
            player.bank.refresh()
            idleNotice(player, "5,000 of each rune and a Magic staff are in your bank. Combat > Magic trains Magic on any monster.")
        }
        define("idlegear", Privilege.STANDARD, "::idlegear <on|off|toggle>", "Wear the best gear for each job (default on).") { player, args ->
            val now = player.getAttribute("idle:gear", true)
            val v = when (args.getOrNull(1)) { "on" -> true; "off" -> false; else -> !now }
            player.setAttribute("/save:idle:gear", v)
            idleNotice(player, if (v) "Best gear: ON. Each job wears the best equipment you own and have the levels for." else "Best gear: OFF. Your equipment is left alone.")
            idleRaw(player, "${IDLE_MSG}O|gear|${if (v) 1 else 0}")
        }
        define("idlehome", Privilege.STANDARD, "::idlehome [set]", "Teleport home (30 minute timer). 'set' makes your current spot the new home.") { player, args ->
            if (args.getOrNull(1) == "set") {
                IdleHome.setSpawn(player, IdleBots.target(player).location); idleNotice(player, "Home spawn set to where you stand."); return@define
            }
            val err = IdleHome.go(player, IdleBots.target(player))
            idleNotice(player, err ?: "You teleport home.")
            sendList(player, lastCategory(player))
        }
        define("idlegeq", Privilege.STANDARD, "::idlegeq <text>", "Grand Exchange: search text.") { player, args ->
            player.setAttribute("idle-ge-q", args.drop(1).joinToString(" "))
            sendList(player, IdleCategory.EXCHANGE.ordinal)
        }
        define("idlegeset", Privilege.STANDARD, "::idlegeset <mode buy|sell | qty n|all>", "Grand Exchange: mode and quantity.") { player, args ->
            when (args.getOrNull(1)) {
                "mode" -> player.setAttribute("idle-ge-mode", if (args.getOrNull(2) == "sell") "sell" else "buy")
                "qty" -> player.setAttribute("idle-ge-qty", args.getOrNull(2)?.let { if (it == "all") -1 else it.toIntOrNull() } ?: 1)
            }
            sendList(player, IdleCategory.EXCHANGE.ordinal)
        }
        define("idlegedo", Privilege.STANDARD, "::idlegedo <itemId>", "Grand Exchange: buy or sell the item in the current mode.") { player, args ->
            val id = args.getOrNull(1)?.toIntOrNull() ?: return@define
            val at = IdleBots.target(player)
            if (at.location.z != 0 || at.location.getDistance(IdleGE.LOCATION) > 14.0) { idleNotice(player, "You have to be at the Grand Exchange in Varrock to trade."); return@define }
            val sell = player.getAttribute("idle-ge-mode", "buy") == "sell"
            val q = player.getAttribute("idle-ge-qty", 1)
            val o = IdleBots.target(player).let { IdleBots.ownerOf(it) ?: it }
            val qty = if (q < 0) (o.bank.getAmount(id) + o.inventory.getAmount(id)) else q
            val name = core.api.getItemName(id)
            val err = if (sell) IdleGE.sell(o, id, qty) else IdleGE.buy(o, id, qty)
            idleNotice(player, err ?: if (sell) "Sold $qty x $name for ${IdleGE.sellPrice(id).toLong() * qty} gp." else "Bought $qty x $name for ${IdleGE.buyPrice(id).toLong() * qty} gp (in your bank).")
            sendList(player, IdleCategory.EXCHANGE.ordinal)
        }
        define("idlege", Privilege.STANDARD, "::idlege <buy|sell> <itemId> <qty>", "Grand Exchange: buy at +10%, sell at -5%.") { player, args ->
            val id = args.getOrNull(2)?.toIntOrNull() ?: return@define
            val qty = args.getOrNull(3)?.toIntOrNull() ?: 1
            val at0 = IdleBots.target(player)
            if (at0.location.z != 0 || at0.location.getDistance(IdleGE.LOCATION) > 14.0) { idleNotice(player, "You have to be at the Grand Exchange in Varrock to trade."); return@define }
            val err = when (args.getOrNull(1)) { "buy" -> IdleGE.buy(player, id, qty); "sell" -> IdleGE.sell(player, id, qty); else -> "Use ::idlege buy|sell <itemId> <qty>" }
            idleNotice(player, err ?: "Done: ${args[1]} $qty x ${core.api.getItemName(id)}.")
        }
        // ---- developer helpers: only when started with -Didlescape.dev=1 (never in the shared game) ----
        if (System.getProperty("idlescape.dev") != null) {
        define("idletp", Privilege.ADMIN, "::idletp <x> <y>", "Dev: teleport for testing idles.") { player, args ->
            val x = args.getOrNull(1)?.toIntOrNull() ?: return@define
            val y = args.getOrNull(2)?.toIntOrNull() ?: return@define
            player.properties.teleportLocation = Location.create(x, y, 0)
        }
        define("idlegold", Privilege.ADMIN, "::idlegold <amount>", "Dev: add coins to your bank.") { player, args ->
            player.bank.add(Item(995, args.getOrNull(1)?.toIntOrNull() ?: return@define)); player.bank.refresh()
        }
        define("idlescan", Privilege.ADMIN, "::idlescan", "Dev: scan the map for work sites and write data/configs/idle_hubs.json.") { player, _ ->
            idleNotice(player, "Scanning the map for work sites (about a minute)...")
            Thread {
                try { IdleHubs.scan(IdleCatalog.interestingObjectIds()) { println("[IdleScan] $it") }; idleNotice(player, "Scan finished.") }
                catch (e: Throwable) { e.printStackTrace(); idleNotice(player, "Scan failed: ${e.message}") }
            }.start()
        }
        define("idlexp", Privilege.ADMIN, "::idlexp <skill> <level>", "Dev: set a skill level for testing.") { player, args ->
            val sk = core.game.node.entity.skill.Skills.getSkillByName(args.getOrNull(1) ?: return@define)
            val lv = args.getOrNull(2)?.toIntOrNull() ?: return@define
            val t = IdleBots.target(player)
            t.skills.setStaticLevel(sk, lv); t.skills.setLevel(sk, lv)
            t.skills.updateCombatLevel()
        }
        }
    }

    private fun lastCategory(p: Player) = p.getAttribute("idle-cat", 0)

    private fun targetName(p: Player): String { val t = IdleBots.target(p); return if (t === p) "you" else "${t.username} (bot)" }

    private fun statusOf(t: Player): Pair<Int, String> {
        val s = IdleEngine.active(t)
        return (if (s != null) 1 else 0) to (if (s == null) "" else "${s.task.group}: ${s.task.name} [${s.state.name.lowercase()}]")
    }

    private fun begin(p: Player, cat: Int) { p.setAttribute("idle-cat", cat); idleRaw(p, "${IDLE_MSG}B|$cat") }

    private fun end(p: Player, cat: Int) {
        val t = IdleBots.target(p)
        val s = IdleEngine.active(t)
        idleRaw(p, "${IDLE_MSG}C|${targetName(p)}")
        idleRaw(p, "${IDLE_MSG}O|bury|${if (p.getAttribute("idle:bury", true)) 1 else 0}")
        idleRaw(p, "${IDLE_MSG}O|gear|${if (p.getAttribute("idle:gear", true)) 1 else 0}")
        idleRaw(p, "${IDLE_MSG}O|prog|${if (p.getAttribute("idle:autoprog", false)) 1 else 0}")
        idleRaw(p, "${IDLE_MSG}O|tele|${if (p.getAttribute("idle:magictravel", false)) 1 else 0}")
        idleRaw(p, "${IDLE_MSG}O|mode|${if (p.getAttribute("idle:off", false)) 0 else 1}")
        idleRaw(p, "${IDLE_MSG}O|restock|${if (p.getAttribute("idle:restock", true)) 1 else 0}")
        idleRaw(p, "${IDLE_MSG}O|slaygear|${if (p.getAttribute("idle:slayergear", true)) 1 else 0}")
        idleRaw(p, "${IDLE_MSG}O|home|${IdleHome.remainingMs(p) / 1000}")
        idleRaw(p, "${IDLE_MSG}E|$cat|${s?.let { it.auto?.id ?: it.task.id } ?: 0}|${statusOf(t).second}")
    }

    /** One row: id, ok (blue), number shown (level / tiles), group (header), text, reason (grey). */
    private fun row(p: Player, id: Int, ok: Boolean, num: Int, group: String, text: String, reason: String = "") =
        idleRaw(p, "${IDLE_MSG}L|$id|${if (ok) 1 else 0}|$num|${cut(group, 40)}|${cut(text, 80)}|${cut(reason, 60)}")

    private fun groupsOf(cat: IdleCategory): List<String> =
        IdleCatalog.tasks.filter { it.category == cat }.map { it.group }.distinct()

    private fun navGroup(p: Player, cat: Int): String = p.getAttribute("idle-group-$cat", "")

    private fun sendList(p: Player, catIndex: Int) {
        when (catIndex) {
            10 -> { sendDiary(p); return }
            12 -> { sendShops(p); return }
            13 -> { sendFarm(p); return }
            14 -> { sendCustom(p); return }
            11 -> { sendNpcs(p); return }
            IdleCategory.BANKS.ordinal -> { sendBanks(p); return }
            IdleCategory.TRAVEL.ordinal -> { sendTravel(p); return }
            IdleCategory.BOTS.ordinal -> { sendBots(p); return }
            IdleCategory.CATALOG.ordinal -> { sendCatalog(p); return }
            IdleCategory.QUESTS.ordinal -> { sendQuests(p); return }
            IdleCategory.EXCHANGE.ordinal -> { sendExchange(p); return }
        }
        val cat = IdleCategory.values().getOrNull(catIndex) ?: IdleCategory.SKILLING
        val t = IdleBots.target(p)
        begin(p, cat.ordinal)
        val group = navGroup(p, cat.ordinal)
        val all = IdleCatalog.tasks.filter { it.category == cat }
        if (group.isEmpty()) {
            // first the skills; click one to see what can be done
            val title = if (cat == IdleCategory.SKILLING) "Pick a skill" else "Pick a combat style"
            groupsOf(cat).forEachIndexed { i, g ->
                val n = all.count { it.group == g && it.autoGroup == null }
                val can = all.count { it.group == g && it.autoGroup == null && it.blockedReason(t, p) == null }
                row(p, -(i + 2), true, 0, title, "$g  ($can of $n available)")
            }
        } else {
            row(p, -1, true, 0, group, "<< Back to all ${if (cat == IdleCategory.SKILLING) "skills" else "styles"}")
            for (task in all.filter { it.group == group }.sortedWith(compareBy({ it.autoGroup == null }, { it.level }, { it.name }))) {
                val reason = task.blockedReason(t, p)
                val places = if (task.hubs.size > 1) " (${task.hubs.size} places)" else ""
                row(p, task.id, reason == null, task.level, group, task.name + places + (if (task.behaviour is SlayerTaskBehaviour) "  [current: ${IdleSlayer.currentText(t)}]" else ""), reason ?: "")
            }
        }
        end(p, cat.ordinal)
    }

    // ---- quests: a list, then a page per quest with the items it needs ----
    private fun sendQuests(p: Player) {
        val t = IdleBots.target(p)
        begin(p, IdleCategory.QUESTS.ordinal)
        val detail = p.getAttribute("idle-quest", 0)
        val task = if (detail > 0) IdleCatalog.get(detail) else null
        val q = task?.quest
        if (task != null && q != null) {
            val info = IdleQuestInfo.info[q]
            val head = q.questName
            row(p, -1, true, 0, head, "<< Back to all quests")
            val done = t.questRepository.getStage(q) >= 100
            row(p, -2, !done, 0, head, if (done) "Quest complete" else "START / CONTINUE this quest (missing items are fetched or bought)")
            row(p, 0, true, 0, head, "Requirements: ${info?.requires ?: "none"}")
            for ((id, n) in info?.items ?: emptyList()) {
                val have = t.inventory.getAmount(id) + IdleBots.bankFor(t).getAmount(id)
                row(p, 0, have >= n, n, head, "$n x ${core.api.getItemName(id)}", if (have >= n) "have $have" else "missing: bought at the Grand Exchange (+10%)")
            }
            info?.note?.takeIf { it.isNotEmpty() }?.let { row(p, 0, true, 0, head, it) }
        } else {
            for (tk in IdleCatalog.tasks.filter { it.category == IdleCategory.QUESTS }) {
                val done = tk.quest != null && t.questRepository.getStage(tk.quest) >= 100
                row(p, tk.id, !done, 0, "F2P quests (click one for details)", tk.name, if (done) "complete" else "")
            }
        }
        end(p, IdleCategory.QUESTS.ordinal)
    }

    // ---- Grand Exchange: buy anything free-to-play at +10%, sell anything at -5% ----
    private fun sendExchange(p: Player) {
        val o = IdleBots.ownerOf(p) ?: p
        begin(p, IdleCategory.EXCHANGE.ordinal)
        val sell = p.getAttribute("idle-ge-mode", "buy") == "sell"
        val q = p.getAttribute("idle-ge-qty", 1)
        val qtxt = if (q < 0) "all" else q.toString()
        val head = "${if (sell) "SELLING (95% of value)" else "BUYING (110% of value)"}, quantity $qtxt  -  coins: ${IdleGE.coinsOf(o)} gp"
        idleRaw(p, "${IDLE_MSG}O|ge|${if (sell) 1 else 0}|$qtxt|${p.getAttribute("idle-ge-q", "")}")
        if (sell) {
            val have = LinkedHashMap<Int, Int>()
            for (it in o.bank.toArray()) if (it != null) have.merge(it.id, it.amount) { a, b -> a + b }
            for (it in o.inventory.toArray()) if (it != null) have.merge(it.id, it.amount) { a, b -> a + b }
            val filter = p.getAttribute("idle-ge-q", "").lowercase()
            val list = have.entries.filter { it.key != 995 && core.api.getItemName(it.key) != "null" && (filter.isEmpty() || core.api.getItemName(it.key).lowercase().contains(filter)) }
                .sortedBy { core.api.getItemName(it.key) }.take(120)
            if (list.isEmpty()) row(p, 0, true, 0, head, "Nothing to sell here (type to filter your bank).")
            for ((id, n) in list) row(p, id, true, n, head, "${core.api.getItemName(id)} x$n  -  sells for ${IdleGE.sellPrice(id)} gp each")
        } else {
            val res = IdleGE.search(p.getAttribute("idle-ge-q", ""))
            if (res.isEmpty()) row(p, 0, true, 0, head, "Type an item name (2+ letters) to search the free-to-play items.")
            for (id in res) {
                val price = IdleGE.buyPrice(id)
                row(p, id, IdleGE.canAfford(o, id, if (q < 0) 1 else q), 0, head, "${core.api.getItemName(id)}  -  buys for $price gp each", if (IdleGE.canAfford(o, id, if (q < 0) 1 else q)) "" else "not enough coins")
            }
        }
        end(p, IdleCategory.EXCHANGE.ordinal)
    }

    // ---- catalog: every F2P monster; kill one to unlock its page and its drop toggles ----
    private fun sendCatalog(p: Player) {
        begin(p, IdleCategory.CATALOG.ordinal)
        val sel = p.getAttribute("idle-mon", -1)
        val names = IdleCatalog.monsterNames
        if (sel in names.indices && IdleCatalogData.unlocked(p, names[sel])) {
            val m = names[sel]
            row(p, -1, true, 0, m, "<< Back to the catalog")
            val drops = IdleCatalogData.dropsOf(m)
            if (drops.isEmpty()) row(p, 0, true, 0, m, "No known drops.")
            drops.forEachIndexed { i, d ->
                val skip = IdleCatalogData.avoid(p, m, d)
                row(p, -(100 + i), !skip, 0, "$m - click an item to toggle pick-up", "${if (skip) "AVOID" else "PICK UP"}: ${core.api.getItemName(d)}")
            }
        } else {
            names.forEachIndexed { i, n ->
                val ok = IdleCatalogData.unlocked(p, n)
                row(p, i + 1, ok, 0, "F2P monsters (kill one to unlock its page)", if (ok) n else "???", if (ok) "" else "not killed yet")
            }
        }
        end(p, IdleCategory.CATALOG.ordinal)
    }

    private fun navigate(p: Player, cat: Int, id: Int) {
        when (cat) {
            IdleCategory.SKILLING.ordinal, IdleCategory.COMBAT.ordinal -> {
                val c = IdleCategory.values()[cat]
                if (id == -1) p.setAttribute("idle-group-$cat", "")
                else if (id <= -2) groupsOf(c).getOrNull(-id - 2)?.let { p.setAttribute("idle-group-$cat", it) }
            }
            IdleCategory.QUESTS.ordinal -> {
                val detail = p.getAttribute("idle-quest", 0)
                when {
                    id == -1 -> p.setAttribute("idle-quest", 0)
                    id == -2 -> IdleCatalog.get(detail)?.let { IdleEngine.start(IdleBots.target(p), it, 0) }
                    id > 0 -> p.setAttribute("idle-quest", id)
                }
            }
            IdleCategory.CATALOG.ordinal -> {
                val sel = p.getAttribute("idle-mon", -1)
                val names = IdleCatalog.monsterNames
                when {
                    id == -1 -> p.setAttribute("idle-mon", -1)
                    id > 0 -> if (IdleCatalogData.unlocked(p, names.getOrElse(id - 1) { "" })) p.setAttribute("idle-mon", id - 1)
                    id <= -100 && sel in names.indices -> IdleCatalogData.dropsOf(names[sel]).getOrNull(-id - 100)?.let { IdleCatalogData.toggle(p, names[sel], it) }
                }
            }
        }
        sendList(p, cat)
    }

    /** The places a task can be done, nearest to Lumbridge first; the first is the default for low levels. */
    private fun sendWhere(p: Player, task: IdleTask) {
        val t = IdleBots.target(p)
        idleRaw(p, "${IDLE_MSG}B|9")
        val heading = cut("Where? ${task.name}${if (t !== p) " (for ${t.username})" else ""}", 60)
        task.hubs.forEachIndexed { i, hub ->
            val bank = IdleEngine.nearestBank(hub)
            val tiles = Math.round(Location(hub.x, hub.y, t.location.z).getDistance(t.location)).toInt()
            val bankTiles = Math.round(Location(hub.x, hub.y, 0).getDistance(Location(bank.x, bank.y, 0))).toInt()
            val label = "${placeDesc(hub)}${if (i == 0) "  [default: closest to Lumbridge]" else ""}  -  bank: ${placeName(bank)}, $bankTiles tiles"
            idleRaw(p, "${IDLE_MSG}L|$i|1|$tiles|$heading|${cut(label, 90)}|")
        }
        idleRaw(p, "${IDLE_MSG}C|${targetName(p)}")
        idleRaw(p, "${IDLE_MSG}E|9|${task.id}|")
    }

    private fun sendBanks(p: Player) {
        val t = IdleBots.target(p)
        begin(p, IdleCategory.BANKS.ordinal)
        val rows = IdlePlaces.banks.withIndex().sortedBy { Location(it.value.second.x, it.value.second.y, 0).getDistance(Location(t.location.x, t.location.y, 0)) }
        for ((i, pl) in rows.map { it.index to it.value }) {
            val tiles = Math.round(Location(pl.second.x, pl.second.y, 0).getDistance(Location(t.location.x, t.location.y, 0))).toInt()
            row(p, i, true, tiles, "Walk to a bank (nearest first)${if (t !== p) " - for ${t.username}" else ""}", pl.first)
        }
        end(p, IdleCategory.BANKS.ordinal)
    }

    private fun sendTravel(p: Player) {
        val t = IdleBots.target(p)
        begin(p, IdleCategory.TRAVEL.ordinal)
        // the teleport menu: every free-to-play teleport spell, with what it needs
        val owner = IdleBots.ownerOf(t) ?: t
        IdleEngine.TELES.forEachIndexed { i, tele ->
            val lack = IdleTeleports.missing(owner, t, tele)
            val tiles = Math.round(Location(tele.dest.x, tele.dest.y, 0).getDistance(Location(t.location.x, t.location.y, 0))).toInt()
            row(p, 100000 + i, lack.isEmpty(), tiles, "Teleport spells (runes are taken from the bank)", "${tele.name}  -  Magic ${tele.level}: ${IdleTeleports.runesText(tele)}", if (lack.isEmpty()) "" else "needs $lack")
        }
        val rows = IdlePlaces.all.withIndex().sortedBy { Location(it.value.second.x, it.value.second.y, 0).getDistance(Location(t.location.x, t.location.y, 0)) }
        for ((i, pl) in rows.map { it.index to it.value }) {
            val tiles = Math.round(Location(pl.second.x, pl.second.y, 0).getDistance(Location(t.location.x, t.location.y, 0))).toInt()
            row(p, i, true, tiles, "Go anywhere (nearest first)${if (t !== p) " - for ${t.username}" else ""}", pl.first)
        }
        end(p, IdleCategory.TRAVEL.ordinal)
    }

    private fun sendShops(p: Player) {
        begin(p, 12)
        val list = IdleShops.reachable(IdleBots.target(p))
        val sel = p.getAttribute("idle-shop", 0)
        if (sel in 1..list.size) {
            val sh = list[sel - 1]
            row(p, -1, true, 0, sh.title, "<< Back to all shops")
            row(p, 0, true, 0, sh.title, "Double-click to walk there and open it  (${IdleShops.whereText(IdleBots.target(p), sh)})")
            for (id in sh.stock.take(60)) row(p, sel, true, 0, sh.title, "${core.api.getItemName(id)}  -  ${IdleShops.priceOf(sh.currency, id)} ${IdleShops.currencyName(sh.currency)}")
        } else {
            list.forEachIndexed { i, sh -> row(p, i + 1, true, 0, "Shops (click one to see what it sells, double-click to go there)", "${sh.title}  -  ${sh.stock.size} items  -  ${IdleShops.whereText(IdleBots.target(p), sh)}") }
        }
        end(p, 12)
    }

    private fun sendCustom(p: Player) {
        begin(p, 14)
        val who = IdleBots.target(p)
        if (IdleRecorder.recording(p)) {
            row(p, 2, true, 0, "Recording", "STOP recording (${IdleRecorder.stepCount(p)} clicks so far): click, then type a name and press Enter")
            row(p, 3, true, 0, "Recording", "Cancel the recording")
            row(p, 0, true, 0, "Recording", "Do the task by hand now: click trees, rocks, NPCs, banks, walk... every click is kept.")
        } else {
            row(p, 1, true, 0, "Record", "RECORD a new task  -  click, then do it by hand (idle mode switches off while you record)")
        }
        val list = IdleRecorder.customs(p)
        if (list.isEmpty()) row(p, 0, true, 0, "Your tasks", "Nothing recorded yet.")
        list.forEachIndexed { i, c ->
            row(p, 100 + i + 1, true, 0, "Your tasks (click to run on ${who.username})", "${c.name}  -  ${c.steps.size} clicks: ${cut(c.steps.take(3).joinToString(", ") { it.text() }, 60)}")
            row(p, 200 + i + 1, true, 0, "Delete", "Delete: ${c.name}")
        }
        end(p, 14)
    }

    private fun sendFarm(p: Player) {
        begin(p, 13)
        val who = IdleBots.target(p)
        row(p, 0, true, 0, "Farming timers", "Patches of ${who.username}. Plants never get diseased or die. Double-click a patch to walk there.")
        IdleFarm.SPOTS.forEachIndexed { i, sp -> row(p, i + 1, true, 0, "Patches", "${sp.place}  -  ${IdleFarm.status(who, sp)}") }
        end(p, 13)
    }

    private fun sendDiary(p: Player) {
        begin(p, 10)
        val list = IdleDiary.entries(p)
        val sel = p.getAttribute("idle-diary", 0)
        val fmt = java.text.SimpleDateFormat("MMM d HH:mm")
        if (sel in 1..list.size) {
            val e = list[sel - 1]
            row(p, -1, true, 0, "Diary", "<< Back to the diary")
            row(p, 0, true, 0, "Diary", "${e.who}: ${e.what}")
            row(p, 0, true, 0, "Diary", "${fmt.format(java.util.Date(e.startMs))}  -  ${IdleDiary.duration(e.durMs)}  -  +${e.xp} xp")
            if (e.loot.isEmpty()) row(p, 0, true, 0, "Loot", "Nothing was brought home.")
            else for ((id, n) in e.loot.entries.sortedByDescending { it.value }.take(40)) row(p, 0, true, n, "Loot", "$n x ${core.api.getItemName(id)}")
        } else if (list.isEmpty()) {
            row(p, 0, true, 0, "Diary", "Nothing yet. Every task you run is written down here.")
        } else {
            val pets = IdlePets.names(p)
            if (pets.isNotEmpty()) row(p, 0, true, 0, "Pets", "Your skilling pets: " + pets.joinToString())
            list.forEachIndexed { i, e -> row(p, i + 1, true, 0, "Your last idles (click one for its loot)", "${e.who}: ${e.what}  -  ${IdleDiary.duration(e.durMs)}  -  +${e.xp} xp") }
        }
        end(p, 10)
    }

    private fun sendNpcs(p: Player) {
        begin(p, 11)
        val on = IdleWorld.enabled
        row(p, 1, true, 0, "Living NPCs", "NPCs: ${if (on) "ON" else "OFF"}  -  click to turn ${if (on) "off" else "on"} (their levels and quests are kept)")
        row(p, 0, true, 0, "Living NPCs", "Number of NPCs now: ${IdleWorld.count} of 800")
        row(p, 6, true, 0, "Number", "+1 NPC"); row(p, 8, true, 0, "Number", "+10 NPCs"); row(p, 7, true, 0, "Number", "-1 NPC"); row(p, 9, true, 0, "Number", "-10 NPCs")
        intArrayOf(0, 10, 25, 50, 100, 200, 300, 500, 800).forEachIndexed { i, n -> row(p, 10 + i, true, 0, "Number", "Set to $n NPCs") }
        for (l in IdleMarket.calendarText()) row(p, 0, true, 0, "Market calendar", l)
        row(p, 20, true, 0, "Events", "Events: ${if (IdleWorld.events) "ON" else "OFF"}  -  dice bots, the market and the Order of the Cabbage (click to switch them all)")
        row(p, 21, true, 0, "Events", "The Order of the Cabbage: ${if (IdleWorld.cult) "ON" else "OFF"}  -  ${IdleCult.COUNT}+ followers of Brassica Prime pick cabbages by Falador and chat about it")
        row(p, 30, true, 0, "Hi-scores", "HI-SCORES: you, your bots and every living NPC (click to open the list)")
        row(p, 22, true, 0, "Events", "Falador Massacre: ${if (IdleWorld.massacre) "ON" else "OFF"}  -  now and then Durial321 turns up in Falador Park and kills everyone in town: run to the bank first")
        row(p, 3, true, 0, "Options", "Chat between NPCs: ${if (IdleWorld.chat) "ON" else "OFF"}")
        row(p, 4, true, 0, "Options", "Bots standing at the banks: ${if (IdleWorld.standers) "ON" else "OFF"}")
        row(p, 5, true, 0, "Options", "Gambling bots at the Grand Exchange: ${if (IdleWorld.gamblers) "ON" else "OFF"}  (turn Idle mode off to walk up and trade with one)")
        IdleWorld.live().take(60).forEachIndexed { i, b ->
            val s = IdleEngine.active(b)
            row(p, 100 + i, true, 0, "Who is out there (click: add as a friend, double-click: walk to them)", "${b.username} (cb ${b.properties.currentCombatLevel}, total ${b.skills.totalLevel}) - ${cut(s?.activity ?: "just standing around", 30)} - ${placeDesc(b.location)}${IdleWorld.friendsOf(b).take(2).joinToString("") { " - friend of $it" }}")
        }
        end(p, 11)
    }

    private fun sendBots(p: Player) {
        val pt = IdleBots.party(p)
        begin(p, IdleCategory.BOTS.ordinal)
        val next = if (pt.recs.size >= IdleBots.MAX_BOTS) "Party full (${IdleBots.MAX_BOTS}/${IdleBots.MAX_BOTS})"
        else "Hire a bot for ${IdleBots.cost(pt.recs.size)} gp (type a name, press Enter)  -  ${pt.recs.size}/${IdleBots.MAX_BOTS} hired"
        val heading = cut("Your party: $next", 90)
        fun line(who: Player, label: String, id: Int, selected: Boolean) {
            val s = IdleEngine.active(who)
            val doing = if (s == null) "no task" else "${s.activity}"
            val tiles = Math.round(Location(who.location.x, who.location.y, 0).getDistance(Location(p.location.x, p.location.y, 0))).toInt()
            val text = "$label  (cb ${who.properties.currentCombatLevel}, total ${who.skills.totalLevel})  -  ${cut(doing, 34)}  -  ${placeDesc(who.location)}"
            idleRaw(p, "${IDLE_MSG}L|$id|${if (selected) 1 else 0}|$tiles|$heading|${cut(text, 100)}|")
        }
        line(p, "You (${p.username})", 0, pt.selected < 0)
        pt.recs.forEachIndexed { i, r -> pt.live[r]?.let { line(it, r.name, i + 1, pt.selected == i) } }
        end(p, IdleCategory.BOTS.ordinal)
    }
}
