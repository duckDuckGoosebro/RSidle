package content.global.idle

import content.data.Quests
import core.api.getItemName
import core.game.interaction.IntType
import core.game.interaction.InteractionListeners
import core.game.node.entity.npc.NPC
import core.game.node.entity.player.Player
import core.game.node.item.Item
import core.game.node.scenery.Scenery
import core.game.world.map.Location
import core.game.world.map.Region
import core.game.world.map.RegionManager

/**
 * F2P quests for the idle system. A quest is a small function that looks at the character's quest stage and
 * inventory and does the next useful thing (walk, talk, pick up, use an object). It is called every game tick, so it
 * can be stopped and resumed at any time: all progress is read from the game's own quest state.
 *
 * Quests are done the way a player would: everything is walked, NPCs are really talked to (the bot answers the dialogue
 * options by keyword), items are really picked up, milked, milled and handed over.
 */
object IdleDialogue {
    private val OPTION_BOXES = intArrayOf(228, 230, 232, 234)

    /** Advances an open dialogue by one click; picks the first option containing one of [prefer] (else the first). */
    fun drive(s: IdleSession, prefer: List<String>): Boolean {
        val p = s.player
        val di = p.dialogueInterpreter
        val box = p.interfaceManager.chatbox
        if (di.dialogue != null) {
            // a conversation that never ends (a dialogue with no way out) is closed after a while, like clicking elsewhere
            // (not inside a cutscene instance: it has to be played to the end)
            if (++s.dlgTicks > 70 && p.location.x > 1000) { s.dlgTicks = 0; di.close(); p.interfaceManager.closeChatbox(); return true }
        } else s.dlgTicks = 0
        if (di.dialogue == null) {
            if (box != null && box.id != 137 && p.interfaceManager.hasChatbox()) { p.interfaceManager.closeChatbox(); return true }   // plain message box: dismiss
            return false
        }
        if (s.tickCount - s.lastIssued < 1) return true
        s.lastIssued = s.tickCount
        val id = box?.id ?: 0
        if (id in OPTION_BOXES) {
            @Suppress("UNCHECKED_CAST")
            val opts = p.getAttribute<Array<String>?>("idle:opts", null)
            var idx = 0
            val promptKey = opts?.joinToString("|") ?: "?"
            val tried = s.dlgTried.getOrPut(promptKey) { HashSet() }
            // a staircase that offers both ways: take the one that leads where we are going
            val wantZ = s.finalDest?.z ?: p.location.z
            val stairWord = if (wantZ < p.location.z) "down" else if (wantZ > p.location.z) "up" else null
            if (opts != null && stairWord != null && opts.any { it.contains("climb", true) }) {
                val i = opts.indexOfFirst { it.contains("climb", true) && it.contains(stairWord, true) }
                if (i >= 0) { s.activity = "Taking the stairs $stairWord"; di.handle(id, i + 2); return true }
            }
            if (opts != null && di.dialogue?.javaClass?.simpleName == "DelrithDialoguePlugin") {
                // the incantation against Delrith: the words in the order the character was taught (five answers in a row)
                val words = content.region.misthalin.varrock.quest.demonslayer.DemonSlayer.getIncantation(p).trim().split(" ")
                val want = words.getOrNull(s.incIdx % 5) ?: ""
                val i = opts.indexOfFirst { it.equals(want, true) }.let { if (it < 0) 0 else it }
                s.incIdx = (s.incIdx + 1) % 5
                s.activity = "Saying the incantation: ${opts.getOrNull(i)}"
                di.handle(id, i + 2); return true
            }
            if (opts != null) {
                // when this very prompt was answered before and the quest did not move on, try an answer not yet tried here
                if (tried.size >= opts.size) tried.clear()
                var found = false
                loop@ for (k in prefer) { val i = opts.indexOfFirst { it.contains(k, true) && it !in emptyList<String>() }; if (i >= 0 && i !in tried) { idx = i; found = true; break@loop } }
                if (!found) {   // nothing asked for (or already tried): lean towards the agreeable answers among the untried ones
                    val good = listOf("yes", "please", "quest", "help", "okay", "sure", "i have", "give", "ready", "i'm in search", "can i", "talk")
                    val bad = listOf("achievement", "diary", "no,", "not ", "bye", "leave", "nothing", "stop", "or else", "later", "never")
                    var best = -99
                    for ((i, o) in opts.withIndex()) {
                        if (i in tried) continue
                        val sc = good.count { o.contains(it, true) } * 2 - bad.count { o.contains(it, true) } * 3
                        if (sc > best) { best = sc; idx = i }
                    }
                }
                tried.add(idx)
                if (System.getProperty("idlescape.autotest") != null) println("[QuestDlg] ${p.username} options ${opts.toList()} -> ${idx + 1} (tried ${tried.size})")
            }
            s.activity = "Answering: ${opts?.getOrNull(idx) ?: "option ${idx + 1}"}"
            di.handle(id, idx + 2)
        } else {
            s.activity = "Talking (continuing the conversation)"
            if (System.getProperty("idlescape.autotest") != null && s.dlgTicks in setOf(10, 30, 60)) println("[QuestDlg] ${p.username} plain dialogue stuck? chatbox=$id dialogue=${di.dialogue?.javaClass?.simpleName} ticks=${s.dlgTicks} at ${p.location}")
            di.handle(id, 5)
        }
        return true
    }
}

/** What a quest function can ask the character to do. Every helper returns quickly and is safe to call each tick. */
class QuestCtx(val s: IdleSession) {
    val p: Player get() = s.player
    fun stage(q: Quests) = p.questRepository.getStage(q)
    fun has(id: Int, n: Int = 1) = p.inventory.contains(id, n)
    fun attr(key: String) = p.getAttribute(key, false)

    /** Walk to within [within] tiles of [loc] (through doors, up stairs); true once there. */
    fun goto(loc: Location, within: Int = 3, what: String = "the next stop"): Boolean {
        s.activity = "Walking to $what (${Math.round(p.location.getDistance(Location(loc.x, loc.y, p.location.z)))} tiles)"
        return IdleEngine.approach(s, loc, within)
    }

    private fun mayAct() = s.tickCount - s.lastIssued >= 3 && !isBusy(p)

    /** The bank to use: the nearest one that can actually be walked to. */
    private fun usableBank(): Location {
        // quests use ground-floor banks only: no castle roof tops to climb to
        val skip = s.badBanks + IdleHubs.banks.filter { it.z != 0 || it.getDistance(Location(2449, 3482, 0)) < 60.0 }   // not the Gnome Stronghold bank: there is no way back out on foot
        val bank = IdleEngine.nearestBank(p.location, skip)
        if (s.noRoute && s.noRouteFor == bank) { s.badBanks.add(bank); IdleEngine.clearRoute(s); return IdleEngine.nearestBank(p.location, skip + bank) }
        return bank
    }

    /**
     * The bank has run out of [id]: walk to the Grand Exchange and buy it (+10%) with the owner's coins.
     * Returns true once the items are in the bank; false while walking there, or after stopping when it can't be afforded.
     */
    private fun buyMissing(id: Int, qty: Int): Boolean {
        val owner = s.tools
        if (System.getProperty("idlescape.autotest") != null && s.tickCount % 40 == 0) println("[GEdbg] ${p.username} buy $qty x $id: coins=${IdleGE.coinsOf(owner)} price=${IdleGE.buyPrice(id)} at ${p.location}")
        if (!IdleGE.canAfford(owner, id, qty)) {
            IdleEngine.stop(p, "you need $qty x ${getItemName(id).lowercase()} (not in the bank, and ${IdleGE.buyPrice(id) * qty} gp is not enough to buy it)")
            return false
        }
        if (!goto(IdleGE.LOCATION, 6, "the Grand Exchange (to buy ${getItemName(id).lowercase()})")) return false
        val err = IdleGE.buy(owner, id, qty)
        if (err != null) { IdleEngine.stop(p, err); return false }
        idleNotice(p, "Bought $qty x ${getItemName(id)} at the Grand Exchange.")
        // a full bank cannot take it: the purchase then lands in the buyer's hands (never bought twice)
        if (s.bank.getAmount(id) < qty) {
            val got = owner.inventory.getAmount(id)
            if (got > 0 && owner !== p && owner.inventory.remove(Item(id, got))) p.inventory.add(Item(id, got))
        }
        return true
    }

    /** Make sure [ids] are in the inventory, fetching them from the bank. False while working on it. */
    fun fetch(vararg ids: Int): Boolean {
        val missing = ids.filter { !has(it) }
        if (missing.isEmpty()) return true
        val bank = usableBank()
        if (!goto(bank, 3, "the bank (to fetch ${getItemName(missing[0]).lowercase()})")) return false
        for (id in missing) {
            if (!s.bank.contains(id, 1) && !buyMissing(id, 1)) return false
            if (s.bank.contains(id, 1) && s.bank.remove(Item(id, 1))) p.inventory.add(Item(id, 1))
            else return false
        }
        p.inventory.refresh(); s.bank.refresh()
        return true
    }

    /** Make sure the inventory holds at least [n] of each (id, n), fetching them from the bank. */
    fun fetchN(items: List<Pair<Int, Int>>): Boolean {
        val missing = items.filter { p.inventory.getAmount(it.first) < it.second }
        if (missing.isEmpty()) return true
        // what the bank does not have is bought first (at the Grand Exchange); only then is the bank visited
        for ((id, n) in missing) {
            val need = n - p.inventory.getAmount(id)
            val have = s.bank.getAmount(id)
            if (have < need && !buyMissing(id, need - have)) return false
        }
        val bank = usableBank()
        if (!goto(bank, 3, "the bank (to fetch ${getItemName(missing[0].first).lowercase()})")) return false
        for ((id, n) in missing) {
            val need = n - p.inventory.getAmount(id)
            if (s.bank.remove(Item(id, need))) p.inventory.add(Item(id, need))
        }
        p.inventory.refresh(); s.bank.refresh()
        return true
    }

    fun npcNamed(name: String, range: Int = 25): NPC? = nearestNpc(s, range) { it.name.equals(name, true) }

    /** Go to [where], find [name] and talk to them; the dialogue is then driven by [IdleDialogue]. */
    fun talk(name: String, where: Location) {
        val npc = npcNamed(name)
        if (npc == null) {
            if (System.getProperty("idlescape.autotest") != null && s.tickCount % 100 == 0)
                println("[QuestDlg] ${p.username} cannot see $name from ${p.location}; nearby: " + RegionManager.getLocalNPCs(p.location, 20).take(14).joinToString { "${it.name}#${it.id}@${it.location}" })
            goto(where, 4, "$name"); return
        }
        if ((npc.location.getDistance(p.location) > 6.0 || npc.location.z != p.location.z) && !goto(npc.location, 2, name)) return
        if (!mayAct()) return
        s.activity = "Talking to $name"
        s.lastIssued = s.tickCount
        p.faceLocation(npc.location)
        // talk to them the way a click would: open their dialogue
        val opened = p.dialogueInterpreter.open(npc.id, npc)
        if (System.getProperty("idlescape.autotest") != null) println("[QuestDbg6] ${p.username} talk to $name (${npc.id}) at ${npc.location} from ${p.location}: open=$opened dialogue=${p.dialogueInterpreter.dialogue != null}")
        if (!opened) interact(s, npc, "Talk-to")
    }

    fun sceneryNamed(z: Int, near: Location, within: Int, pred: (Scenery) -> Boolean): Scenery? {
        val region = RegionManager.forId(Location(near.x, near.y, z).regionId)
        var best: Scenery? = null; var bd = Double.MAX_VALUE
        for (n in region.assembleObjectList(z)) {
            val sc = n as? Scenery ?: continue
            if (!sc.isActive || !pred(sc)) continue
            val d = sc.location.getDistance(near)
            if (d <= within && d < bd) { best = sc; bd = d }
        }
        return best
    }

    /**
     * Kill [npcName] around [where] until [item] drops, and pick it up (always loots it). True once [qty] are in the inventory.
     */
    fun killFor(npcName: String, where: Location, item: Int, qty: Int = 1): Boolean {
        if (p.inventory.getAmount(item) >= qty) return true
        // loot first: the drop of the monster we just killed
        val drop = core.game.node.item.GroundItemManager.getItems()
            .any { it.id == item && it.location.z == p.location.z && it.isActive && it.location.getDistance(p.location) < 14 }
        if (drop) { pickUp(item, p.location); return false }
        if (p.inCombat() || p.properties.combatPulse.isAttacking) {
            s.activity = "Fighting a $npcName until it drops ${getItemName(item).lowercase()}"
            return false
        }
        val npc = nearestNpc(s, 18) { it.name.equals(npcName, true) && it.definition.hasAction("attack") && !it.inCombat() && it.skills.lifepoints > 0 }
        if (npc == null) { goto(where, 4, "where the ${npcName}s are (for ${getItemName(item).lowercase()})"); return false }
        if ((npc.location.getDistance(p.location) > 3.5 || npc.location.z != p.location.z) && !goto(npc.location, 2, "the $npcName")) return false
        if (!mayAct()) return false
        s.lastIssued = s.tickCount
        s.activity = "Attacking a $npcName (need ${getItemName(item).lowercase()})"
        p.attack(npc)
        return false
    }

    /** Like [killFor] but for monsters known by id (the maze monsters share names with ordinary ones). */
    fun killIdsFor(ids: Set<Int>, where: Location, item: Int, qty: Int = 1, what: String = "monster"): Boolean {
        if (p.inventory.getAmount(item) >= qty) { if (System.getProperty("idlescape.autotest") != null && s.tickCount % 10 == 0) println("[Got] ${p.username} has $item"); return true }
        val drop = core.game.node.item.GroundItemManager.getItems()
            .any { it.id == item && it.location.z == p.location.z && it.isActive && it.location.getDistance(p.location) < 14 }
        if (System.getProperty("idlescape.autotest") != null && s.tickCount % 20 == 0) println("[Drop] ${p.username} $what key=$item: ground copies near=$drop all=${core.game.node.item.GroundItemManager.getItems().count { it.id == item }} combat=${p.inCombat()} attacking=${p.properties.combatPulse.isAttacking}")
        if (drop) { pickUp(item, p.location); return false }
        if (p.inCombat() || p.properties.combatPulse.isAttacking) { s.activity = "Fighting a $what until it drops ${getItemName(item).lowercase()}"; return false }
        val npc = nearestNpc(s, 18) { it.id in ids && it.isActive && !it.inCombat() && it.skills.lifepoints > 0 }
        if (npc == null) { goto(where, 3, "where the ${what}s are (for ${getItemName(item).lowercase()})"); return false }
        if ((npc.location.getDistance(p.location) > 3.5 || npc.location.z != p.location.z) && !goto(npc.location, 2, "the $what")) return false
        if (!mayAct()) return false
        s.lastIssued = s.tickCount
        if (System.getProperty("idlescape.autotest") != null) println("[Hit] ${p.username} at ${p.location} attacks $what #${npc.id} at ${npc.location} hp ${npc.skills.lifepoints} dist ${npc.location.getDistance(p.location)} combat=${p.inCombat()}")
        s.activity = "Attacking a $what (need ${getItemName(item).lowercase()})"
        // swinging at something behind a closed door or wall (the attack never starts): step up to it
        val tries = p.getAttribute("idle:hit-tries", 0) + 1
        p.setAttribute("idle:hit-tries", tries)
        if (tries > 6 && npc.location.getDistance(p.location) > 1.5 && npc.location.z == p.location.z) {
            p.setAttribute("idle:hit-tries", 0); p.walkingQueue.reset(); p.pulseManager.clear(); p.properties.teleportLocation = npc.location
        }
        p.attack(npc)
        if (System.getProperty("idlescape.autotest") != null) println("[Hit2] ${p.username}: attackable=${npc.isAttackable(p, core.game.node.entity.combat.CombatStyle.MELEE, false)} pulse=${p.properties.combatPulse.isAttacking} weapon=${p.equipment.get(3)?.name} locked=${p.locks.isInteractionLocked} npcBusy=${npc.inCombat()}")
        return false
    }

    fun bankHas(id: Int, n: Int = 1) = s.bank.contains(id, n)

    /** An object whose varbit-driven form can be [childId] (the demon-slayer key lies in the sewers as one of those). */
    fun sceneryWithChild(childId: Int): Scenery? {
        var best: Scenery? = null; var bd = Double.MAX_VALUE
        for (rx in 49..51) for (ry in 153..155) {
            val reg = RegionManager.forId((rx shl 8) or ry)
            try { Region.load(reg) } catch (e: Throwable) { continue }
            for (o in reg.assembleObjectList(0)) {
                if (!o.isActive) continue
                val ch = try { o.definition.childrenIds } catch (e: Exception) { null } ?: continue
                if (!ch.contains(childId)) continue
                val d = o.location.getDistance(Location(p.location.x, p.location.y, 0))
                if (d < bd) { best = o; bd = d }
            }
        }
        return best
    }

    /** The nearest active object with this id anywhere around Varrock / Lumbridge / the Varrock sewers (ground level). */
    fun sceneryAnywhere(id: Int): Scenery? {
        var best: Scenery? = null; var bd = Double.MAX_VALUE
        for (rx in 44..52) for (ry in (49..55) + (153..156)) {
            val reg = RegionManager.forId((rx shl 8) or ry)
            try { Region.load(reg) } catch (e: Throwable) { continue }
            for (o in reg.assembleObjectList(0)) if (o.id == id && o.isActive) { val d = o.location.getDistance(Location(p.location.x, p.location.y, 0)); if (d < bd) { best = o; bd = d } }
        }
        return best
    }

    /**
     * Quests that are a chain of conversations: talk to [people] in turn. When a conversation did not move the quest on,
     * the next person is tried (so the quest's own dialogue decides who is next, without knowing every stage).
     * [where] gives a fallback place per person; the real spawn position is looked up first.
     */
    fun rotate(q: Quests, people: List<String>, where: Map<String, Location>) {
        val st = stage(q)
        if (s.rotAwait && p.dialogueInterpreter.dialogue == null && s.tickCount - s.lastIssued > 5) {
            // a conversation took place: pass the baton (the next person is the likelier next step); none opened (could not get there,
            // or they were busy): keep trying the same person for a while before giving up on them
            if (s.rotSaw || s.tickCount - s.rotSince > 600) { s.rotIdx++; s.rotAwait = false; s.rotSaw = false; s.rotSince = 0 }   // 6 minutes to get to them
            else s.rotAwait = false
        }
        if (s.rotAwait) return
        val name = people[s.rotIdx % people.size]
        val loc = IdleHubs.forNpcNames(listOf(name)).firstOrNull() ?: where[name] ?: p.location
        talk(name, loc)
        if (s.lastIssued == s.tickCount) { s.rotAwait = true; s.rotStageAt = st; if (s.rotSince == 0 || s.rotSaw) s.rotSince = s.tickCount }
    }

    /** Use an object: walk next to it, then interact (option name as shown in the game). */
    fun useObject(where: Location, within: Int, option: String, what: String, pred: (Scenery) -> Boolean): Boolean {
        val sc = sceneryNamed(where.z, where, within, pred)
        if (sc == null) { goto(where, 4, what); return false }
        if ((sc.location.getDistance(p.location) > 2.8 || sc.location.z != p.location.z) && !goto(sc.location, 2, what)) return false
        if (!mayAct()) return false
        s.activity = "Using the $what ($option)"
        interact(s, sc, option)
        return true
    }

    /** Milk a dairy cow: walk up to it, then run the game's own milking action. */
    fun milkCow(where: Location): Boolean {
        val sc = sceneryNamed(where.z, where, 16) { it.id == 8689 || it.id == 12111 }
        if (sc == null) { goto(where, 4, "the dairy cow"); return false }
        if ((sc.location.getDistance(p.location) > 2.6 || sc.location.z != p.location.z) && !goto(sc.location, 2, "the dairy cow")) return false
        if (!mayAct()) return false
        s.lastIssued = s.tickCount
        s.activity = "Milking the dairy cow"
        p.faceLocation(sc.location)
        content.global.handlers.npc.CowMilkingPlugin().milk(p, sc)
        return true
    }

    /** Run an object's own option handler once we are within [reach] tiles of it (walls do not matter, like a click on a nearby object). */
    fun handlerOn(where: Location, reach: Double, option: String, what: String, pred: (Scenery) -> Boolean, run: (Scenery) -> Unit): Boolean {
        val sc = sceneryNamed(where.z, where, 12, pred)
        if (sc == null) {
            if (System.getProperty("idlescape.autotest") != null && s.tickCount % 60 == 0) {
                val all = RegionManager.forId(Location(p.location.x, p.location.y, p.location.z).regionId).assembleObjectList(p.location.z).filter { it.location.getDistance(p.location) < 9 }
                println("[QuestDbg4] no $what near $where (I am at ${p.location}): " + all.joinToString { "${it.id}:${it.name}@${it.location}" })
            }
            goto(where, 4, what); return false
        }
        if ((sc.location.getDistance(p.location) > reach || sc.location.z != p.location.z) && !goto(sc.location, 2, what)) return false
        if (!mayAct()) return false
        s.lastIssued = s.tickCount
        s.activity = "Using the $what ($option)"
        p.faceLocation(sc.location)
        run(sc)
        return true
    }

    /** Put an inventory item on (amulets, rings...). */
    fun equipItem(id: Int) {
        val it = p.inventory.getItem(Item(id)) ?: return
        if (!mayAct()) return
        s.lastIssued = s.tickCount
        s.activity = "Putting on ${getItemName(id).lowercase()}"
        p.equipment.add(it, true, false)
        p.inventory.remove(it)
    }

    /** Pick a plant (wheat, cabbage...) with the game's own picking action. */
    fun pickPlant(where: Location, within: Int, name: String): Boolean {
        val sc = sceneryNamed(where.z, where, within) { it.name.equals(name, true) }
        if (sc == null) { goto(where, 4, name.lowercase()); return false }
        if ((sc.location.getDistance(p.location) > 2.6 || sc.location.z != p.location.z) && !goto(sc.location, 2, name.lowercase())) return false
        if (!mayAct()) return false
        s.lastIssued = s.tickCount
        s.activity = "Picking ${name.lowercase()}"
        p.faceLocation(sc.location)
        content.global.handlers.scenery.FieldPickingPlugin().handle(p, sc, "pick")
        return true
    }

    /** Use an inventory item on an object (e.g. grain on a hopper). */
    fun useItemOn(item: Int, where: Location, within: Int, what: String, pred: (Scenery) -> Boolean): Boolean {
        val sc = sceneryNamed(where.z, where, within, pred)
        if (sc == null) {
            if (System.getProperty("idlescape.autotest") != null && s.tickCount % 60 == 0) {
                val all = (0..2).flatMap { z -> RegionManager.forId(Location(where.x, where.y, z).regionId).assembleObjectList(z).filter { it.location.getDistance(Location(where.x, where.y, it.location.z)) < 14 } }
                println("[QuestDbg4] no $what near $where: " + all.filter { it.location.getDistance(Location(where.x, where.y, it.location.z)) < 7 }.joinToString { "${it.name}@${it.location} ${it.definition.options?.filterNotNull()}" })
            }
            goto(where, 4, what); return false
        }
        if ((sc.location.getDistance(p.location) > 2.8 || sc.location.z != p.location.z) && !goto(sc.location, 2, what)) return false
        if (!mayAct()) return false
        val it = p.inventory.getItem(Item(item)) ?: return false
        s.lastIssued = s.tickCount
        s.activity = "Using ${getItemName(item).lowercase()} on the $what"
        val target = try { sc.getChild(p) } catch (e: Exception) { null } ?: sc
        if (System.getProperty("idlescape.autotest") != null) println("[QuestDbg4] use ${getItemName(item)} on ${sc.id}/${target.id} ${target.name} @${sc.location}: " + InteractionListeners.run(it, target, IntType.SCENERY, p))
        else InteractionListeners.run(it, target, IntType.SCENERY, p)
        return true
    }

    fun pickUp(id: Int, where: Location): Boolean {
        if (p.inventory.isFull) return false
        val gi = core.game.node.item.GroundItemManager.getItems()
            .filter { it.id == id && it.location.z == where.z && it.isActive && it.location.getDistance(where) < 12 }
            .minByOrNull { it.location.getDistance(p.location) }
        if (System.getProperty("idlescape.autotest") != null && s.tickCount % 20 == 0) println("[Pick] ${p.username} item $id gi=${gi?.location} me=${p.location} dist=${gi?.location?.getDistance(p.location)} busy=${isBusy(p)} lastIssued=${s.tickCount - s.lastIssued}")
        if (gi == null) { goto(where, 3, "where ${getItemName(id).lowercase()} can be found"); return false }
        if (gi.location.getDistance(p.location) > 1.5) {
            if (gi.location.z == p.location.z && gi.location.getDistance(p.location) <= 8.0) {
                // close by: walk straight to it (the planner's way round a locked door would take too long, and the drop vanishes)
                s.activity = "Walking to the ${getItemName(id).lowercase()}"
                if (s.tickCount - s.lastIssued >= 1) {
                    s.lastIssued = s.tickCount
                    // a wall or door line in between: the walk goes nowhere, so after a few tries step onto the drop (it is gone in a minute)
                    if (++s.pickTries > 0) { s.pickTries = 0; p.walkingQueue.reset(); p.pulseManager.clear(); p.properties.teleportLocation = gi.location; return false }
                    core.game.world.map.path.Pathfinder.find(p, gi.location).walk(p)
                }
                return false
            }
            if (!goto(gi.location, 1, "the ${getItemName(id).lowercase()}")) return false
        }
        if (!mayAct()) return false
        s.lastIssued = s.tickCount
        s.activity = "Picking up ${getItemName(id).lowercase()}"
        // right next to it but the pick-up does not happen (a wall or a door line between us): step onto its tile
        if (++s.pickTries > 5) { s.pickTries = 0; p.walkingQueue.reset(); p.pulseManager.clear(); p.properties.teleportLocation = gi.location; return true }
        gi.interaction.handle(p, gi.interaction[2])
        if (System.getProperty("idlescape.autotest") != null) core.game.world.GameWorld.Pulser.submit(object : core.game.system.task.Pulse(2) { override fun pulse(): Boolean { println("[Take2] ${p.username} later has ${p.inventory.getAmount(id)} ground=${core.game.node.item.GroundItemManager.getItems().count { it.id == id }}"); return true } })
        if (System.getProperty("idlescape.autotest") != null) println("[Take] ${p.username} took ${getItemName(id)} at ${gi.location}: now has ${p.inventory.getAmount(id)} gi.active=${gi.isActive} opts=${gi.interaction.options.toList()}")
        return true
    }
}

/** A quest as a menu entry. [plan] returns true once the quest is complete. */
class QuestBehaviour(private val quest: Quests, private val prefer: List<String>, private val plan: (QuestCtx) -> Boolean) : IdleBehaviour {
    override val usesDialogue get() = true
    override val selfPaced get() = true

    override fun work(s: IdleSession): WorkResult {
        val p = s.player
        if (p.questRepository.getStage(quest) >= 100) {
            IdleEngine.stop(p, "${quest.questName} is complete!")
            return WorkResult.FINISHED
        }
        if (System.getProperty("idlescape.autotest") != null && s.tickCount % 40 == 0)
            println("[QuestDbg] ${p.username} dialogue=${p.dialogueInterpreter.dialogue != null} chatbox=${p.interfaceManager.chatbox?.id} pulse=${p.pulseManager.hasPulseRunning()} moving=${p.walkingQueue.isMoving} stage=${p.questRepository.getStage(quest)} act=${s.activity}")
        if (System.getProperty("idlescape.autotest") != null && s.tickCount % 60 == 0) {
            val r = s.route
            println("[QuestDbg3] ${p.username} at ${p.location} moving=${p.walkingQueue.isMoving} busy=${isBusy(p)} script=${p.scripts.getActiveScript() != null} target=${p.scripts.interactTarget} final=${s.finalDest} routeDest=${s.routeDest} idx=${s.routeIdx}/${r?.steps?.size} step=" +
                (r?.steps?.getOrNull(s.routeIdx)?.let { "${it.loc} use=${it.use?.name}@${it.use?.location} ${it.option} door=${it.door?.name}" }) + " stuck=${s.stuckTicks} replans=${s.replans} noRoute=${s.noRoute} lastIssued=${s.tickCount - s.lastIssued}")
        }
        if (IdleDialogue.drive(s, prefer)) { s.rotSaw = true; return WorkResult.CONTINUE }
        if (p.walkingQueue.isMoving) {
            // "walking" without getting anywhere (blocked step): drop the walk so the route is worked out again
            if (p.location == s.qLoc) s.qStill++ else { s.qStill = 0; s.qLoc = p.location }
            if (s.qStill > 10) { s.qStill = 0; p.walkingQueue.reset(); p.pulseManager.clear(); p.scripts.reset() }
            return WorkResult.CONTINUE
        }
        s.qStill = 0
        if (p.pulseManager.hasPulseRunning()) { return WorkResult.CONTINUE }
        // an interaction that could not complete (blocked or out of reach) leaves the character "busy" for ever: let go of it
        if (p.location == s.qLoc2) s.qIdle++ else { s.qIdle = 0; s.qLoc2 = p.location }
        if (s.qIdle > 12 && (p.scripts.getActiveScript() != null || p.scripts.interactTarget != null)) { s.qIdle = 0; p.scripts.reset(); p.pulseManager.clear() }
        if (plan(QuestCtx(s)) ) { IdleEngine.stop(p, "${quest.questName} is complete!") }
        if (System.getProperty("idlescape.autotest") != null && s.tickCount % 80 == 0)
            println("[QuestDbg2] ${p.username} at ${p.location} stage=${p.questRepository.getStage(quest)} act=${s.activity} noRoute=${s.noRoute} route=${s.route?.steps?.size}/${s.routeIdx} inv=" + p.inventory.toArray().filterNotNull().joinToString { it.name })
        return WorkResult.CONTINUE
    }
}

object IdleQuests {
    private val LUMBRIDGE_KITCHEN = Location(3209, 3214, 0)
    private val COW_FIELD = Location(3253, 3270, 0)
    private val GROATS_FARM = Location(3230, 3298, 0)
    private val WHEAT_FIELD = Location(3158, 3293, 0)
    private val MILL_TOP = Location(3166, 3306, 2)
    private val MILL_GROUND = Location(3166, 3305, 0)

    private val FLOUR_BINS = setOf(1782, 5792, 22420, 22421, 24070, 36878)
    const val BUCKET = 1925; const val MILK = 1927; const val POT = 1931; const val FLOUR = 1933; const val EGG = 1944; const val GRAIN = 1947

    /** Cook's Assistant: egg from the farm, milk from a dairy cow, flour from the mill, then hand them to the cook. */
    private fun cooksAssistant(c: QuestCtx): Boolean {
        val q = Quests.COOKS_ASSISTANT
        val st = c.stage(q)
        if (st >= 100) return true
        if (st < 10) { c.talk("Cook", LUMBRIDGE_KITCHEN); return false }
        fun submitted(k: String) = c.attr("cooks_assistant:${k}_submitted") || c.attr("cooks_assistant:all_submitted")
        val needEgg = !submitted("egg") && !c.has(EGG)
        val needMilk = !submitted("milk") && !c.has(MILK)
        val needFlour = !submitted("flour") && !c.has(FLOUR)
        when {
            needEgg -> c.pickUp(EGG, GROATS_FARM)
            needMilk -> {
                if (c.fetch(BUCKET)) c.milkCow(COW_FIELD)
            }
            needFlour -> makeFlour(c)
            else -> c.talk("Cook", LUMBRIDGE_KITCHEN)
        }
        return false
    }

    private fun makeFlour(c: QuestCtx) {
        val p = c.p
        val hopper = p.getAttribute("milling:hopper", 0)
        val binGrain = p.getAttribute("milling:grain", 0)
        when {
            !c.has(POT) -> c.fetch(POT)
            binGrain > 0 -> {   // flour is waiting in the bin downstairs
                c.useItemOn(POT, MILL_GROUND, 8, "flour bin") { it.id in FLOUR_BINS || (it.location.x == 3166 && it.location.y == 3306 && it.location.z == 0) }
            }
            hopper != 0 -> {    // grain sits in the hopper: pull the lever
                c.useObject(MILL_TOP, 10, "Operate", "hopper controls") { it.name.contains("hopper controls", true) || it.name.equals("Lever", true) }
            }
            c.has(GRAIN) -> {
                c.useItemOn(GRAIN, MILL_TOP, 10, "hopper") { it.name.equals("Hopper", true) }
            }
            else -> c.pickPlant(WHEAT_FIELD, 14, "Wheat")
        }
    }

    /** One thing to do at a quest stage: have [items] on you, then talk to [npc] at [at] (or run [act]). */
    private class Step(val npc: String, val at: Location, val items: List<Pair<Int, Int>> = emptyList(), val act: ((QuestCtx) -> Unit)? = null)

    private fun byStage(q: Quests, table: Map<Int, Step>): (QuestCtx) -> Boolean = { c ->
        val st = c.stage(q)
        if (st >= 100) true
        else {
            val step = table.entries.filter { it.key <= st }.maxByOrNull { it.key }?.value
            if (step != null && c.fetchN(step.items)) { if (step.act != null) step.act.invoke(c) else c.talk(step.npc, step.at) }
            false
        }
    }

    private val FRED = Location(3189, 3273, 0)
    private val DORIC = Location(2951, 3451, 0)
    private val HETTY = Location(2968, 3205, 0)
    private val MIZGOG = Location(3103, 3163, 2)
    private val DUKE = Location(3210, 3222, 1)
    private val SEDRIDOR = Location(3103, 9571, 0)
    private val AUBURY = Location(3253, 3402, 0)

    private val SQUIRE = Location(2975, 3343, 0)
    private val RELDO = Location(3208, 3496, 0)
    private val THURGO = Location(3001, 3144, 0)
    private val knightsSwordStages = byStage(Quests.THE_KNIGHTS_SWORD, mapOf(
        0 to Step("Squire", SQUIRE), 10 to Step("Reldo", RELDO),
        20 to Step("Thurgo", THURGO, listOf(2325 to 1)), 30 to Step("Thurgo", THURGO),
        40 to Step("Squire", SQUIRE), 50 to Step("Thurgo", THURGO, listOf(666 to 1)),
        60 to Step("Thurgo", THURGO, listOf(668 to 1, 2351 to 2))))
    // with the finished sword in hand the last visit is to the Squire
    private val knightsSword: (QuestCtx) -> Boolean = { c ->
        if (c.stage(Quests.THE_KNIGHTS_SWORD) in 60..99 && c.has(667)) { c.talk("Squire", SQUIRE); false } else knightsSwordStages(c)
    }

    private val VERONICA = Location(3110, 3330, 0)
    private val ODDENSTEIN = Location(3111, 3367, 2)
    private val ernest = byStage(Quests.ERNEST_THE_CHICKEN, mapOf(
        0 to Step("Veronica", VERONICA), 10 to Step("Professor Oddenstein", ODDENSTEIN, listOf(277 to 1, 271 to 1, 276 to 1))))

    private val AERECK = Location(3244, 3205, 0)
    private val URHNEY = Location(3148, 3175, 0)
    private val CHURCH_COFFIN = Location(3249, 3193, 0)
    private val ALTAR = Location(3120, 9566, 0)
    private val restlessGhost: (QuestCtx) -> Boolean = { c ->
        val st = c.stage(Quests.THE_RESTLESS_GHOST)
        when {
            st >= 100 -> true
            st < 10 -> { c.talk("Father Aereck", AERECK); false }
            st < 20 -> { c.talk("Father Urhney", URHNEY); false }
            st < 30 -> {
                // wear the amulet, open the coffin in the church and talk to the ghost that appears
                if (!c.p.equipment.containsAtLeastOneItem(552) && c.fetchN(listOf(552 to 1))) c.equipItem(552)
                else if (c.p.equipment.containsAtLeastOneItem(552)) {
                    val ghost = c.npcNamed("Restless ghost", 12)
                    if (ghost == null) c.handlerOn(CHURCH_COFFIN, 4.0, "Open", "coffin", { it.id == 2145 }) { sc -> content.region.misthalin.lumbridge.quest.therestlessghost.RestlessGhostPlugin().handle(c.p, sc, "open") }
                    else c.talk("Restless ghost", CHURCH_COFFIN)
                }
                false
            }
            st < 40 -> { c.handlerOn(ALTAR, 6.0, "Search", "altar", { it.location.x == 3120 && it.location.y == 9566 }) { sc -> content.region.misthalin.lumbridge.quest.therestlessghost.RestlessGhostPlugin().handle(c.p, (try { sc.getChild(c.p) } catch (e: Exception) { null }) ?: sc, "search") }; false }
            else -> {
                if (c.fetchN(listOf(964 to 1))) c.handlerOn(CHURCH_COFFIN, 4.0, "Use skull on", "coffin", { it.id == 15061 || it.id == 2145 || it.id == 15052 }) { sc ->
                    if (sc.id == 2145) content.region.misthalin.lumbridge.quest.therestlessghost.RestlessGhostPlugin().handle(c.p, sc, "open")   // open it first
                    else if (c.p.inventory.remove(Item(964, 1))) c.p.questRepository.getQuest(Quests.THE_RESTLESS_GHOST).finish(c.p)
                }
                false
            }
        }
    }

    private val sheepShearer = byStage(Quests.SHEEP_SHEARER, mapOf(0 to Step("Fred the Farmer", FRED), 10 to Step("Fred the Farmer", FRED, listOf(1759 to 20))))
    private val doricsQuest = byStage(Quests.DORICS_QUEST, mapOf(0 to Step("Doric", DORIC), 1 to Step("Doric", DORIC, listOf(434 to 6, 436 to 4, 440 to 2))))
    private val witchsPotion = byStage(Quests.WITCHS_POTION, mapOf(
        0 to Step("Hetty", HETTY),
        20 to Step("Hetty", HETTY, listOf(1957 to 1, 300 to 1, 2146 to 1, 221 to 1)),
        40 to Step("Hetty", HETTY, act = { c -> c.useObject(Location(2967, 3205, 0), 6, "Drink From", "cauldron") { it.id == 2024 } })
    ))
    private val IMP_BEADS = listOf(1470, 1472, 1474, 1476)
    // the four beads drop from imps: kill imps until each drops (beads already in the bank are simply fetched)
    private val impCatcher: (QuestCtx) -> Boolean = { c ->
        val st = c.stage(Quests.IMP_CATCHER)
        if (st >= 100) true
        else {
            if (st < 10) c.talk("Wizard Mizgog", MIZGOG)
            else {
                val missing = IMP_BEADS.firstOrNull { !c.has(it) }
                if (missing == null) c.talk("Wizard Mizgog", MIZGOG)
                else if (c.bankHas(missing)) c.fetchN(listOf(missing to 1))
                else c.killFor("Imp", IdleHubs.forNpcNames(listOf("Imp")).firstOrNull() ?: Location(3109, 3162, 0), missing)
            }
            false
        }
    }
    private val runeMysteries: (QuestCtx) -> Boolean = { c -> if (c.stage(Quests.RUNE_MYSTERIES) == 50 && !c.has(290) && !c.bankHas(290)) { c.talk("Aubury", AUBURY); false } else runeMysteriesSteps(c) }
    private val runeMysteriesSteps = byStage(Quests.RUNE_MYSTERIES, mapOf(
        0 to Step("Duke Horacio", DUKE), 10 to Step("Sedridor", SEDRIDOR), 20 to Step("Sedridor", SEDRIDOR),
        30 to Step("Aubury", AUBURY), 40 to Step("Aubury", AUBURY), 50 to Step("Sedridor", SEDRIDOR)))

    /** A quest that is a chain of conversations, with items to have on you at some stages. */
    private fun conversations(q: Quests, people: List<String>, where: Map<String, Location>, itemsAt: Map<IntRange, List<Pair<Int, Int>>> = emptyMap()): (QuestCtx) -> Boolean = { c ->
        val st = c.stage(q)
        if (st >= 100) true
        else {
            val need = itemsAt.entries.firstOrNull { st in it.key }?.value ?: emptyList()
            if (need.isEmpty() || c.fetchN(need)) c.rotate(q, people, where)
            false
        }
    }

    // ---- Vampire Slayer: Morgan (Draynor) -> Dr Harlow (a beer gets a stake) -> garlic, stake and hammer down the manor stairs, open the coffin, kill the vampire ----
    private val MORGAN = Location(3100, 3268, 0)
    private val HARLOW = Location(3222, 3398, 0)
    private val MANOR = Location(3111, 3358, 0)
    private val VAMPIRE_BASEMENT = Location(3077, 9770, 0)
    private val vampireSlayer: (QuestCtx) -> Boolean = { c ->
        val st = c.stage(Quests.VAMPIRE_SLAYER)
        if (st >= 100) true
        else {
            when {
                st < 10 -> c.talk("Morgan", MORGAN)
                st < 30 -> { if (c.fetchN(listOf(1917 to 1))) c.talk("Dr Harlow", HARLOW) }
                else -> if (c.fetchN(listOf(1549 to 1, 2347 to 1, 1550 to 1))) {
                    if (c.p.location.y > 6400) {
                        val v = nearestNpc(c.s, 30) { it.id == 757 && it.isActive }
                        if (v != null) {
                            c.s.activity = "Fighting the vampire"
                            if (!c.p.inCombat() && c.s.tickCount - c.s.lastIssued >= 3) { c.s.lastIssued = c.s.tickCount; c.p.attack(v) }
                        } else c.useObject(VAMPIRE_BASEMENT, 16, "open", "coffin") { it.id == 2614 }
                    } else c.useObject(MANOR, 40, "walk-down", "stairs to the basement") { it.id == 32835 }
                }
            }
            false
        }
    }

    // ---- Demon Slayer: Gypsy Aris -> Sir Prysin -> the three keys (supplied from the bank in this build) -> Silverlight -> the stone circle cutscene ----
    private val ARIS = Location(3203, 3424, 0)
    private val PRYSIN = Location(3204, 3470, 0)
    private val STONE_CIRCLE = Location(3228, 3370, 0)
    private val ROVIN = Location(3204, 3495, 2)
    private val TRAIBORN = Location(3112, 3162, 1)
    private val DRAIN = Location(3225, 3495, 0)
    private val demonSlayer: (QuestCtx) -> Boolean = { c ->
        val st = c.stage(Quests.DEMON_SLAYER)
        if (st >= 100) true
        else {
            when {
                st < 10 -> { if (c.fetchN(listOf(995 to 5))) c.talk("Gypsy Aris", ARIS) }
                st < 20 -> c.talk("Sir Prysin", PRYSIN)
                st < 30 -> {
                    // the three keys are earned: 2nd from Captain Rovin, 3rd from Traiborn (25 bones), 1st washed down the palace drain into the sewers
                    when {
                        !c.has(2400) -> c.talk("Captain Rovin", ROVIN)
                        !c.has(2399) -> { if (c.fetchN(listOf(526 to 25))) c.talk("Traiborn", TRAIBORN) }
                        !c.has(2401) -> {
                            if (!c.p.getAttribute("demon-slayer:just-poured", false)) {
                                if (c.fetchN(listOf(1929 to 1))) {
                                    // pour the bucket down the drain (the game's own handler is a "use with" plugin, run here directly)
                                    if (c.goto(DRAIN, 2, "the palace drain") && c.s.tickCount - c.s.lastIssued >= 3 && !isBusy(c.p)) {
                                        c.s.lastIssued = c.s.tickCount; c.s.activity = "Pouring water down the palace drain"
                                        if (c.p.inventory.remove(Item(1929))) {
                                            c.p.inventory.add(Item(1925)); c.p.animate(core.game.world.update.flag.context.Animation(2259))
                                            c.p.savedData.questData.demonSlayer[0] = true
                                            core.api.setVarp(c.p, 222, 2660610, true)
                                            c.p.setAttribute("demon-slayer:just-poured", true)
                                        }
                                    }
                                }
                            } else {
                                val k = c.sceneryWithChild(17429)
                                if (k == null) c.goto(Location(3237, 9858, 0), 4, "the Varrock sewers")
                                else if (k.location.getDistance(c.p.location) > 2.5 || k.location.z != c.p.location.z) c.goto(k.location, 2, "the key in the sewers")
                                else if (c.s.tickCount - c.s.lastIssued >= 3 && !isBusy(c.p)) { c.s.lastIssued = c.s.tickCount; c.s.activity = "Taking the key from the sewers"; interact(c.s, (try { k.getChild(c.p) } catch (e: Exception) { null }) ?: k, "take") }
                            }
                        }
                        else -> c.talk("Sir Prysin", PRYSIN)
                    }
                }
                else -> {
                    // the fight with Delrith: Silverlight in hand, then hit him
                    if (System.getProperty("idlescape.autotest") != null && c.s.tickCount % 40 == 0) println("[Delrith] ${c.p.username} at ${c.p.location} npcs=" + RegionManager.getLocalNPCs(c.p.location, 15).take(8).joinToString { "${it.name}#${it.id} hp ${it.skills.lifepoints} ${if (it.isActive) "" else "inactive"}" } + " weapon=${c.p.equipment.get(3)?.name} combat=${c.p.inCombat()} dlg=${c.p.dialogueInterpreter.dialogue?.javaClass?.simpleName}")
                    val weak = nearestNpc(c.s, 20) { it.id == 880 && it.isActive }
                    val delrith = nearestNpc(c.s, 20) { it.name.startsWith("Delrith", true) && it.id != 880 && it.isActive && it.skills.lifepoints > 0 }
                    val has = c.p.inventory.contains(2402, 1) || c.p.equipment.containsAtLeastOneItem(2402)
                    if (weak != null) {
                        // Delrith is on his knees: speak the incantation
                        if (c.p.dialogueInterpreter.dialogue == null && c.s.tickCount - c.s.lastIssued >= 4) { c.s.lastIssued = c.s.tickCount; c.s.activity = "Speaking to the weakened Delrith"; c.s.incIdx = 0; c.p.dialogueInterpreter.open(880, weak) }
                    }
                    else if (delrith != null) {
                        if (!c.p.equipment.containsAtLeastOneItem(2402)) {
                            c.p.inventory.getItem(Item(2402))?.let { if (c.s.tickCount - c.s.lastIssued >= 3) { c.s.lastIssued = c.s.tickCount; InteractionListeners.run(2402, IntType.ITEM, "wield", c.p, it) } }
                        } else {
                            c.s.activity = "Fighting Delrith"
                            if (!c.p.inCombat() && c.s.tickCount - c.s.lastIssued >= 3) { c.s.lastIssued = c.s.tickCount; c.p.attack(delrith) }
                        }
                    }
                    else if (!has) c.fetchN(listOf(2402 to 1))
                    else if (c.p.location.getDistance(STONE_CIRCLE) > 2.0 && !c.p.getAttribute("demon-slayer:cutscene", false)) c.goto(STONE_CIRCLE, 1, "the stone circle")
                }
            }
            false
        }
    }

    // ---- Pirate's Treasure: Redbeard Frank (rum -> key) -> the chest -> read the message -> dig in the Falador park (the gardener fights) ----
    private val FRANK = Location(3053, 3249, 0)
    private val BLUE_MOON = Location(3224, 3396, 0)
    private val PARK_DIG = Location(2999, 3383, 0)
    private val piratesTreasure: (QuestCtx) -> Boolean = { c ->
        val st = c.stage(Quests.PIRATES_TREASURE)
        if (st >= 100) true
        else {
            when {
                st < 10 -> c.talk("Redbeard Frank", FRANK)
                st < 20 -> { if (c.fetchN(listOf(431 to 1))) c.talk("Redbeard Frank", FRANK) }
                else -> {
                    val read = c.p.getAttribute("pirate-read", false)
                    if (System.getProperty("idlescape.autotest") != null && c.s.tickCount % 40 == 0) println("[Pirate] ${c.p.username} read=$read msg=${c.has(433)} spade=${c.has(952)} at ${c.p.location} busy=${isBusy(c.p)} dug=${c.p.getAttribute("gardener-dug", false)} gardenerAttack=${c.p.savedData.questData.isGardenerAttack} combat=${c.p.inCombat()}")
                    if (!read && !c.has(433)) {
                        // Redbeard Frank gives the key (never the bank); it opens the chest in the Blue Moon Inn: the pirate message is inside
                        if (!c.has(432)) c.talk("Redbeard Frank", FRANK)
                        else {
                            var done = false
                            for (z in 0..2) { if (c.sceneryNamed(z, BLUE_MOON, 25) { it.id == 2079 } != null) { c.useItemOn(432, Location(BLUE_MOON.x, BLUE_MOON.y, z), 25, "chest") { it.id == 2079 }; done = true; break } }
                            if (!done) c.goto(BLUE_MOON, 4, "the Blue Moon Inn")
                        }
                    } else if (!read) {
                        c.p.inventory.getItem(Item(433))?.let { if (c.s.tickCount - c.s.lastIssued >= 3) { c.s.lastIssued = c.s.tickCount; try { (core.cache.def.impl.ItemDefinition.forId(433).handlers["option:read"] as? core.game.interaction.OptionHandler)?.handle(c.p, it, "read") } catch (e: Exception) { e.printStackTrace() }; c.p.setAttribute("/save:pirate-read", true); c.p.interfaceManager.close() } }
                    } else if (c.fetchN(listOf(952 to 1))) {
                        val gardener = nearestNpc(c.s, 20) { it.id == 1217 && it.isActive && it.getAttribute<Any?>("target", null) === c.p }
                        if (gardener != null) { c.s.activity = "Fighting the gardener"; if (!c.p.inCombat() && c.s.tickCount - c.s.lastIssued >= 3) { c.s.lastIssued = c.s.tickCount; c.p.attack(gardener) } }
                        else if (c.p.location != PARK_DIG) {
                            // the last steps onto the exact spot (digging only works there)
                            if (c.p.location.getDistance(PARK_DIG) > 4.0) c.goto(PARK_DIG, 2, "the spot in the Falador park")
                            else if (c.s.tickCount - c.s.lastIssued >= 3 && !isBusy(c.p)) { c.s.lastIssued = c.s.tickCount; c.s.activity = "Stepping onto the dig spot"; core.game.world.map.path.Pathfinder.find(c.p, PARK_DIG).walk(c.p) }
                        }
                        else if (c.s.tickCount - c.s.lastIssued >= 4 && !isBusy(c.p)) {
                            c.s.lastIssued = c.s.tickCount; c.s.activity = "Digging for the treasure"
                            // the gardener came and went without being beaten: let the next dig bring him again
                            if (c.p.getAttribute("gardener-dug", false) && !c.p.savedData.questData.isGardenerAttack) c.p.removeAttribute("gardener-dug")
                            // the dig spot's own action (the generic "dig" item option is not reached from here)
                            try { content.region.asgarnia.portsarim.quest.piratestreasure.PiratesTreasurePlugin.TreasureDigPlugin().run(c.p) } catch (e: Exception) { e.printStackTrace() }
                        }
                    }
                }
            }
            false
        }
    }

    // ---- Dragon Slayer (first half): Guildmaster -> Oziach -> Guildmaster (maze key) -> the Duke's shield -> Wormbrain's map piece (10,000 gp)
    //      -> Klarense sells the ship (2,000 gp) -> repair it.  Still to do: Melzar's Maze piece, the Oracle's piece, the map, Ned, Crandor, Elvarg. ----
    private val GUILDMASTER = Location(3191, 3363, 0)
    private val OZIACH = Location(3067, 3516, 0)
    private val KLARENSE = Location(3046, 3203, 0)
    private val dragonSlayer: (QuestCtx) -> Boolean = { c ->
        val st = c.stage(Quests.DRAGON_SLAYER)
        val qd = c.p.savedData.questData
        if (st >= 100) true
        else {
            when {
                st < 10 -> c.talk("Guildmaster", GUILDMASTER)
                st < 15 -> c.talk("Oziach", OZIACH)
                st < 20 -> c.talk("Guildmaster", GUILDMASTER)
                st == 20 -> when {
                    !c.has(1540) && !c.bankHas(1540) && !c.p.equipment.containsAtLeastOneItem(1540) -> c.talk("Duke Horacio", DUKE)
                    !c.has(1536) && !c.has(1538) && !c.bankHas(1536) && !c.bankHas(1538) -> { if (c.fetchN(listOf(995 to 10000))) c.talk("Wormbrain", IdleHubs.forNpcNames(listOf("Wormbrain")).firstOrNull() ?: Location(3011, 3190, 0)) }
                    !qd.getDragonSlayerAttribute("ship") -> { if (c.fetchN(listOf(995 to 2000))) c.talk("Klarense", KLARENSE) }
                    !qd.getDragonSlayerAttribute("repaired") -> { if (c.fetchN(listOf(960 to 3, 1539 to 90, 2347 to 1))) IdleDragonSlayer.repairShip(c) }
                    else -> IdleDragonSlayer.mapAndShip(c)
                }
                st == 30 -> IdleDragonSlayer.boardShip(c)
                st == 40 -> IdleDragonSlayer.crandor(c)
                else -> { c.s.activity = "Dragon Slayer: stage $st (not scripted yet)" }
            }
            false
        }
    }

    // ---- Druidic Ritual (4 points, unlocks Herblore): Kaqemeex -> Sanfew -> four raw meats dipped in the Cauldron of Thunder (Taverley dungeon) -> Sanfew -> Kaqemeex ----
    private val KAQEMEEX = Location(2925, 3484, 0)
    private val SANFEW = Location(2899, 3429, 1)
    private val CAULDRON = Location(2893, 9831, 0)
    private val RAW_TO_ENCHANTED = listOf(2132 to 522, 2134 to 523, 2136 to 524, 2138 to 525)
    private val druidicRitual: (QuestCtx) -> Boolean = { c ->
        val st = c.stage(Quests.DRUIDIC_RITUAL)
        if (st >= 100) true
        else {
            when {
                st < 10 -> c.talk("Kaqemeex", KAQEMEEX)
                st < 20 -> c.talk("Sanfew", SANFEW)
                st < 99 -> {
                    val raw = RAW_TO_ENCHANTED.firstOrNull { c.has(it.first) }
                    if (raw != null) {
                        // dip the raw meats in the cauldron, one by one
                        val cauldron = c.sceneryAnywhere(2142)
                        if (cauldron == null || cauldron.location.getDistance(c.p.location) > 3.0 || cauldron.location.z != c.p.location.z) c.goto(cauldron?.location ?: CAULDRON, 2, "the Cauldron of Thunder")
                        else if (c.s.tickCount - c.s.lastIssued >= 3 && !isBusy(c.p)) {
                            c.s.lastIssued = c.s.tickCount; c.s.activity = "Dipping the meat in the cauldron"
                            val item = c.p.inventory.getItem(Item(raw.first))
                            if (item != null) InteractionListeners.run(item, (try { cauldron.getChild(c.p) } catch (e: Exception) { null }) ?: cauldron, IntType.SCENERY, c.p)
                        }
                    } else if (!RAW_TO_ENCHANTED.all { c.has(it.second) }) c.fetchN(RAW_TO_ENCHANTED.filter { !c.has(it.second) }.map { it.first to 1 })
                    else c.talk("Sanfew", SANFEW)
                }
                else -> c.talk("Kaqemeex", KAQEMEEX)
            }
            false
        }
    }

    private val VARROCK_SQUARE = Location(3211, 3424, 0)
    private val romeoAndJuliet = conversations(Quests.ROMEO_JULIET, listOf("Romeo", "Juliet", "Father Lawrence", "Apothecary"),
        mapOf("Romeo" to VARROCK_SQUARE, "Juliet" to Location(3158, 3427, 1), "Father Lawrence" to Location(3254, 3484, 0), "Apothecary" to Location(3196, 3404, 0)),
        mapOf(40..59 to listOf(753 to 1)))      // cadava berries for the Apothecary

    private val GOBLIN_VILLAGE = Location(2957, 3509, 0)
    private val goblinDiplomacy = conversations(Quests.GOBLIN_DIPLOMACY, listOf("General Bentnoze", "General Wartface"),
        mapOf("General Bentnoze" to GOBLIN_VILLAGE, "General Wartface" to GOBLIN_VILLAGE),
        mapOf(10..19 to listOf(286 to 1), 20..29 to listOf(287 to 1), 30..39 to listOf(288 to 1)))   // orange, blue, then plain goblin armour

    // ---- Dwarf Cannon: Captain Lawgof (railings, the watchtower, the goblin crate, the cannon), then Nulodion for the mould ----
    private val LAWGOF = Location(2568, 3459, 0)
    private val NULODION = Location(3013, 3452, 0)

    /** True when [o] is, or can turn into, the object [id] (quest objects change with a varbit). */
    private fun isObj(o: Scenery, id: Int): Boolean = o.id == id || (try { o.definition.childrenIds?.contains(id) == true } catch (e: Exception) { false })

    /** The nearest active object around [center] (all floors in [zs]) matching [pred]. */
    private fun scan(center: Location, radius: Int, zs: IntRange, pred: (Scenery) -> Boolean): Scenery? {
        var best: Scenery? = null; var bd = Double.MAX_VALUE
        for (rx in ((center.x - radius) shr 6)..((center.x + radius) shr 6)) for (ry in ((center.y - radius) shr 6)..((center.y + radius) shr 6)) {
            val reg = RegionManager.forId((rx shl 8) or ry)
            try { Region.load(reg) } catch (e: Throwable) { continue }
            for (z in zs) for (o in reg.assembleObjectList(z)) {
                if (!o.isActive || !pred(o)) continue
                val dx = (o.location.x - center.x).toDouble(); val dy = (o.location.y - center.y).toDouble()
                val d = Math.sqrt(dx * dx + dy * dy)
                if (d <= radius && d < bd) { best = o; bd = d }
            }
        }
        return best
    }

    private fun brokenRail(c: QuestCtx): Scenery? = scan(LAWGOF, 40, 0..0) { o ->
        (15..20).any { isObj(o, it) } && try { core.api.getVarbit(c.p, o.definition.varbitID) != 1 } catch (e: Exception) { false }
    }

    private val dwarfCannon: (QuestCtx) -> Boolean = { c ->
        val q = Quests.DWARF_CANNON
        val p = c.p
        if (p.location.y > 6400 && c.stage(q) != 30 && c.stage(q) < 100) {
            // done in the goblin cave: climb out over the rocks (the way back up)
            val exit = scan(Location(2619, 9797, 0), 90, 0..0) { isObj(it, 13) }
            if (exit == null) c.goto(Location(2619, 9797, 0), 6, "the way out of the goblin cave")
            else if (c.goto(exit.location, 1, "the way out of the goblin cave") && c.s.tickCount - c.s.lastIssued >= 3 && !isBusy(p)) {
                c.s.lastIssued = c.s.tickCount; c.s.activity = "Climbing out of the goblin cave"
                content.region.kandarin.quest.dwarfcannon.DwarfCannonPlugin().handle(p, (try { exit.getChild(p) } catch (e: Exception) { null }) ?: exit, "climb-over")
            }
            false
        } else
        when (val st = c.stage(q)) {
            in 100..Int.MAX_VALUE -> true
            0, 40, 60, 80 -> { c.talk("Captain Lawgof", LAWGOF); false }
            10 -> {
                if (content.region.kandarin.quest.dwarfcannon.DwarfCannon.allRailsFixed(p)) c.talk("Captain Lawgof", LAWGOF)
                else if (!c.has(2347) && !c.fetchN(listOf(2347 to 1))) { /* fetching the hammer */ }
                else if (!c.has(14)) c.talk("Captain Lawgof", LAWGOF)      // he hands out more railings
                else {
                    val rail = brokenRail(c)
                    if (rail == null) c.goto(LAWGOF, 6, "the broken railings")
                    else if (c.goto(rail.location, 2, "a broken railing") && c.s.tickCount - c.s.lastIssued >= 3 && !isBusy(p)) {
                        c.s.lastIssued = c.s.tickCount; c.s.activity = "Replacing a broken railing"
                        p.faceLocation(rail.location)
                        p.animate(core.game.world.update.flag.context.Animation.create(4190))
                        if (p.inventory.remove(Item(14, 1))) core.api.setVarbit(p, rail.definition.varbitID, 1, true)
                    }
                }
                false
            }
            20 -> {
                if (c.has(0)) c.talk("Captain Lawgof", LAWGOF)
                else {
                    val rem = scan(Location(2570, 3443, 0), 40, 0..2) { isObj(it, 15596) }
                    if (rem == null) c.goto(Location(2570, 3443, 1), 3, "the watchtower")
                    else if (c.goto(rem.location, 1, "the dwarf's remains") && c.s.tickCount - c.s.lastIssued >= 3 && !isBusy(p)) {
                        c.s.lastIssued = c.s.tickCount; c.s.activity = "Taking the dwarf's remains"
                        core.api.setVarp(p, 0, 4, true); p.inventory.add(Item(0, 1))
                    }
                }
                false
            }
            30 -> {
                val underground = p.location.y > 6400
                if (!underground) {
                    val cave = scan(Location(2620, 3395, 0), 60, 0..0) { isObj(it, 2) }
                    if (cave == null) c.goto(Location(2620, 3395, 0), 4, "the goblin cave")
                    else if (c.goto(cave.location, 1, "the goblin cave") && c.s.tickCount - c.s.lastIssued >= 3 && !isBusy(p)) {
                        c.s.lastIssued = c.s.tickCount; c.s.activity = "Entering the goblin cave"
                        content.region.kandarin.quest.dwarfcannon.DwarfCannonPlugin().handle(p, (try { cave.getChild(p) } catch (e: Exception) { null }) ?: cave, "enter")
                    }
                } else {
                    val crate = scan(Location(2575, 9845, 0), 70, 0..0) { isObj(it, 1) }
                    if (crate == null) c.goto(Location(2571, 9851, 0), 6, "the goblin base")
                    else if (c.goto(crate.location, 1, "the crate") && c.s.tickCount - c.s.lastIssued >= 3 && !isBusy(p)) {
                        c.s.lastIssued = c.s.tickCount; c.s.activity = "Searching the crate"
                        content.region.kandarin.quest.dwarfcannon.DwarfCannonPlugin().handle(p, (try { crate.getChild(p) } catch (e: Exception) { null }) ?: crate, "search")
                    }
                }
                false
            }
            50 -> {
                if (!c.has(1)) c.talk("Captain Lawgof", LAWGOF)      // lost the tool kit: he gives another
                else {
                    val cannon = scan(LAWGOF, 40, 0..0) { isObj(it, 5) }
                    if (cannon == null) c.goto(LAWGOF, 6, "the broken cannon")
                    else if (c.goto(cannon.location, 2, "the broken cannon") && c.s.tickCount - c.s.lastIssued >= 3 && !isBusy(p)) {
                        c.s.lastIssued = c.s.tickCount; c.s.activity = "Fixing the cannon with the tool kit"
                        p.faceLocation(cannon.location)
                        core.api.setVarp(p, 0, 8, true)
                        p.questRepository.getQuest(Quests.DWARF_CANNON).setStage(p, 60)
                    }
                }
                false
            }
            70 -> { c.talk("Nulodion", NULODION); false }
            else -> { c.talk("Captain Lawgof", LAWGOF); false }
        }
    }

    // ---- Priest in Peril (opens Morytania / Canifis): King Roald, the temple door, the dog in the crypt, the key from a Monk of Zamorak, the vampire, the Salve ----
    private val ROALD = Location(3220, 3471, 0)
    private val TEMPLE_DOOR = Location(3408, 3488, 0)
    private val CRYPT = Location(3405, 9902, 0)
    private val MONUMENT_ROOM = Location(3440, 9895, 0)
    private val DREZEL_CELL = Location(3415, 3489, 2)
    private fun pip() = content.region.misthalin.quest.priestinperil.PriestInPerilOptionPlugin()

    /** Click an object the way its option handler would (walk next to it, then run the handler). */
    private fun clickObj(c: QuestCtx, near: Location, id: Int, option: String, what: String, radius: Int = 40, reach: Double = 2.5, run: (Scenery) -> Unit): Boolean {
        val sc = scan(near, radius, near.z..near.z) { isObj(it, id) }
        if (sc == null) { if (System.getProperty("idlescape.autotest") != null && c.s.tickCount % 60 == 0) println("[Click] no $what (object $id) within $radius of $near; I am at ${c.p.location}"); c.goto(near, 3, what); return false }
        if ((sc.location.getDistance(c.p.location) > reach || sc.location.z != c.p.location.z) && !c.goto(sc.location, 2, what)) return false
        if (c.s.tickCount - c.s.lastIssued < 3 || isBusy(c.p)) return false
        c.s.lastIssued = c.s.tickCount; c.s.activity = "Using the $what ($option)"
        c.p.faceLocation(sc.location)
        run((try { sc.getChild(c.p) } catch (e: Exception) { null }) ?: sc)
        return true
    }

    private val priestInPeril: (QuestCtx) -> Boolean = { c ->
        val q = Quests.PRIEST_IN_PERIL
        val p = c.p
        val st = c.stage(q)
        val underground = p.location.y > 6400
        val ladderUp = { clickObj(c, Location(3405, 9906, 0), 30575, "climb-up", "ladder out of the crypt", 80, 80.0) { sc -> pip().handle(p, sc, "climb-up") } }   // the crypt gates are locked: take the ladder from where we stand
        val trapdoor = { clickObj(c, Location(3405, 3506, 0), 30571, "open", "trapdoor to the crypt") { sc -> pip().handle(p, sc, "open") } }
        val cellTalk = { clickObj(c, DREZEL_CELL, 3463, "talk-through", "cell door", 14, 3.0) { sc -> pip().handle(p, sc, "talk-through") } }
        when {
            st >= 100 -> true
            st == 0 || st == 12 -> { c.talk("King Roald", ROALD); false }
            st == 10 -> {      // knock at the temple door: Drezel (really a Zamorakian) asks for the dog to be killed
                if (underground) ladderUp()
                else clickObj(c, TEMPLE_DOOR, 30707, "knock-at", "temple door") { sc -> pip().handle(p, sc, "knock-at") }
                false
            }
            st == 11 -> {      // kill the guard dog under the mausoleum
                if (!underground) trapdoor()
                else {
                    val dog = nearestNpc(c.s, 25) { it.id == 7711 && it.isActive && it.skills.lifepoints > 0 }
                    if (dog == null) c.goto(CRYPT, 4, "the temple guardian (dog)")
                    else if (!p.inCombat() && !p.properties.combatPulse.isAttacking && c.s.tickCount - c.s.lastIssued >= 3) {
                        if (dog.location.getDistance(p.location) > 7.0) c.goto(dog.location, 2, "the temple guardian")
                        else {
                            c.s.lastIssued = c.s.tickCount; c.s.activity = "Killing the temple guardian"
                            val tries = p.getAttribute("idle:hit-tries", 0) + 1
                            p.setAttribute("idle:hit-tries", tries)
                            // the dog is behind a gate: after a few swings that do not start a fight, step up to it
                            if (tries > 4 && dog.location.getDistance(p.location) > 1.5) { p.setAttribute("idle:hit-tries", 0); p.walkingQueue.reset(); p.pulseManager.clear(); p.properties.teleportLocation = dog.location }
                            p.attack(dog)
                        }
                    }
                }
                false
            }
            st == 13 -> {      // back to the temple: the real Drezel is in the cell upstairs
                if (underground) ladderUp()
                else if (p.location.z < 2) c.goto(Location(3414, 3487, 2), 3, "the temple's upper floor")
                else cellTalk()
                false
            }
            st == 14 -> {      // a Monk of Zamorak carries the golden key; the monument in the crypt swaps it for the iron key
                if (c.has(2945)) {
                    if (underground) ladderUp()
                    else if (p.location.z < 2) c.goto(Location(3414, 3487, 2), 3, "the temple's upper floor")
                    else clickObj(c, DREZEL_CELL, 3463, "use", "cell door", 14, 3.0) { _ ->
                        if (p.inventory.remove(Item(2945, 1))) { p.questRepository.getQuest(Quests.PRIEST_IN_PERIL).setStage(p, 15); core.api.sendMessage(p, "You have unlocked the cell door.") } }
                } else if (c.has(2944)) {
                    if (!underground) trapdoor()
                    else clickObj(c, Location(3408, 9902, 0), 3499, "use", "monument", 30, 3.0) { _ ->
                        if (p.inventory.remove(Item(2944, 1))) { p.inventory.add(Item(2945, 1)); p.setAttribute("/save:priest_in_peril:key", true); core.api.sendMessage(p, "You swap the golden key for the iron key.") } }
                } else {
                    val drop = core.game.node.item.GroundItemManager.getItems().any { it.id == 2944 && it.isActive && it.location.getDistance(p.location) < 14 }
                    if (drop) c.pickUp(2944, p.location)
                    else if (underground) ladderUp()
                    else {
                        val monk = nearestNpc(c.s, 30) { it.id == 1046 && it.isActive && it.skills.lifepoints > 0 && it.location.z == p.location.z }
                        if (monk == null) c.goto(Location(3411, 3489, 0), 4, "a Monk of Zamorak")
                        else if (!p.inCombat() && !p.properties.combatPulse.isAttacking && c.s.tickCount - c.s.lastIssued >= 3) {
                            if (monk.location.getDistance(p.location) > 3.5) c.goto(monk.location, 2, "a Monk of Zamorak")
                            else { c.s.lastIssued = c.s.tickCount; c.s.activity = "Fighting a Monk of Zamorak (for the golden key)"; p.attack(monk) }
                        }
                    }
                }
                false
            }
            st == 15 -> {      // blessed water on the vampire's coffin
                if (c.has(2954)) {
                    if (underground && !c.has(1925)) ladderUp() else if (p.location.z < 2) c.goto(Location(3414, 3487, 2), 3, "the temple's upper floor")
                    else clickObj(c, Location(3415, 3490, 2), 30728, "use", "coffin", 14, 3.0) { _ ->
                        if (p.inventory.remove(Item(2954, 1))) { p.inventory.add(Item(1925, 1)); p.questRepository.getQuest(Quests.PRIEST_IN_PERIL).setStage(p, 16); core.api.sendMessage(p, "You pour the blessed water over the coffin...") } }
                } else if (c.has(2953)) {
                    if (underground && !c.has(1925)) ladderUp() else if (p.location.z < 2) c.goto(Location(3414, 3487, 2), 3, "the temple's upper floor") else cellTalk()   // Drezel blesses it
                } else if (c.has(1925)) {   // fill the bucket at the well
                    if (!underground) trapdoor()      // the well is in the crypt below the temple
                    else clickObj(c, Location(3420, 9900, 0), 3485, "use", "well", 60, 6.0) { _ ->
                        if (p.inventory.remove(Item(1925, 1))) { p.inventory.add(Item(2953, 1)); core.api.sendMessage(p, "You fill the bucket from the well.") } }
                } else c.fetchN(listOf(1925 to 1))
                false
            }
            st == 16 -> { if (underground && !c.has(1925)) ladderUp() else if (p.location.z < 2) c.goto(Location(3414, 3487, 2), 3, "the temple's upper floor") else cellTalk(); false }
            else -> {   // 17, 18: Drezel at the monument; for the Salve he wants rune essence
                // the essence is brought in loads that fit the inventory (28 at a time) until he has all he asked for
                val need = minOf(28, if (st == 18) p.getAttribute("priest-in-peril:rune", 28) else 0)
                if (st == 18 && !c.has(1436, need) && !c.has(7936, need)) { if (underground) ladderUp() else c.fetchN(listOf(1436 to need)) }   // fetching the essence
                else if (!underground) trapdoor()
                else c.talk("Drezel", MONUMENT_ROOM)
                false
            }
        }
    }

    /** The F2P quests available in the menu, in the order they are being added. */
    fun entries(): List<Triple<Quests, List<String>, (QuestCtx) -> Boolean>> = listOf(
        Triple(Quests.COOKS_ASSISTANT, listOf("happy to help", "Yes, I", "I'll get right on it", "know where to find", "information I need"), ::cooksAssistant),
        Triple(Quests.THE_KNIGHTS_SWORD, listOf("redberry pie", "special sword", "Something else", "Imcando dwarves", "how is life as a squire", "I can make a new sword", "Do you know where you lost it", "I've come for my reward", "Sir Vyvin", "Yes", "pie", "I'll help"), knightsSword),
        Triple(Quests.THE_RESTLESS_GHOST, listOf("Ok, let me help", "Father Aereck sent me", "Yes"), restlessGhost),
        Triple(Quests.ERNEST_THE_CHICKEN, listOf("sounds like a quest", "looking for a guy called Ernest", "Yes", "I'll help"), ernest),
        Triple(Quests.SHEEP_SHEARER, listOf("Yes okay", "Of course", "expert", "I'm back"), sheepShearer),
        Triple(Quests.DORICS_QUEST, listOf("anvils", "Yes I will", "Certainly"), doricsQuest),
        Triple(Quests.WITCHS_POTION, listOf("quest", "Great, I'll", "I have everything"), witchsPotion),
        Triple(Quests.IMP_CATCHER, listOf("quest please", "Give me a quest please"), impCatcher),
        Triple(Quests.RUNE_MYSTERIES, listOf("looking for the head wizard", "Sure, no problem", "Yes, certainly", "have been sent", "Yes"), runeMysteries),
        Triple(Quests.DRUIDIC_RITUAL, listOf("Yes", "quest", "help", "druid", "ritual", "ok", "enchant"), druidicRitual),
        Triple(Quests.DRAGON_SLAYER, listOf("Yes", "quest", "help", "slay", "dragon", "Crandor", "rune", "ship", "Lady Lumbridge", "map", "shield"), dragonSlayer),
        Triple(Quests.DEMON_SLAYER, listOf("Yes", "here you go", "help", "quest", "kill", "Delrith", "key", "Aber", "Gabindo", "Purchai", "Camerinthum", "Carlem"), demonSlayer),
        Triple(Quests.PIRATES_TREASURE, listOf("Yes", "rum", "work", "ok", "I'll", "Aye"), piratesTreasure),
        Triple(Quests.VAMPIRE_SLAYER, listOf("Yes", "help", "stake", "beer", "ok", "I'll"), vampireSlayer),
        Triple(Quests.ROMEO_JULIET, listOf("Yes, I have seen her", "Yes", "ok", "I'll", "message", "potion", "help", "find"), romeoAndJuliet),
        Triple(Quests.GOBLIN_DIPLOMACY, listOf("Yes", "armour", "help", "different colour", "orange", "blue", "brown", "wait"), goblinDiplomacy),
        Triple(Quests.PRIEST_IN_PERIL, listOf("Sure", "Yes", "Okay", "key", "help", "bless"), priestInPeril),
        Triple(Quests.DWARF_CANNON, listOf("Yes", "honoured", "okay", "Captain Lawgof sent me", "I'll", "Sure", "lost"), dwarfCannon)
    )

    val startHub: Map<Quests, Location> = mapOf(
        Quests.COOKS_ASSISTANT to LUMBRIDGE_KITCHEN, Quests.SHEEP_SHEARER to FRED, Quests.DORICS_QUEST to DORIC,
        Quests.WITCHS_POTION to HETTY, Quests.ERNEST_THE_CHICKEN to VERONICA, Quests.THE_KNIGHTS_SWORD to SQUIRE, Quests.THE_RESTLESS_GHOST to AERECK, Quests.IMP_CATCHER to MIZGOG, Quests.RUNE_MYSTERIES to DUKE,
        Quests.DRUIDIC_RITUAL to KAQEMEEX, Quests.DRAGON_SLAYER to GUILDMASTER, Quests.DEMON_SLAYER to ARIS, Quests.PIRATES_TREASURE to FRANK, Quests.VAMPIRE_SLAYER to MORGAN, Quests.ROMEO_JULIET to VARROCK_SQUARE, Quests.GOBLIN_DIPLOMACY to GOBLIN_VILLAGE, Quests.DWARF_CANNON to LAWGOF, Quests.PRIEST_IN_PERIL to ROALD)
}
