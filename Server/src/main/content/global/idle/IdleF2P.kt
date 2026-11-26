package content.global.idle

import content.data.Quests
import core.api.LoginListener
import core.api.getItemName
import core.cache.def.impl.ItemDefinition
import core.cache.def.impl.NPCDefinition
import core.game.container.impl.EquipmentContainer
import core.api.Event
import core.game.event.EventHook
import core.game.event.NPCKillEvent
import core.game.node.entity.Entity
import core.game.node.entity.player.Player
import core.game.node.entity.skill.Skills
import core.game.node.item.Item
import core.game.world.map.Location

/**
 * Best gear for the job. Whatever the character is about to do, the best equipment it has the levels for is worn
 * (axes for woodcutting, pickaxes for mining, the best melee armour and weapon for combat). Hired bots borrow a copy of
 * the owner's gear, like they do with tools. Toggle: ::idlegear (on by default).
 */
object IdleGear {
    /** [id, levelNeeded] tiers, weakest first: bronze, iron, steel, black, mithril, adamant, rune. */
    private fun tiers(vararg ids: Int): List<Pair<Int, Int>> = ids.zip(intArrayOf(1, 1, 5, 10, 20, 30, 40)).map { it.first to it.second }

    internal val SCIMITARS = tiers(1321, 1323, 1325, 1327, 1329, 1331, 1333)
    internal val HELMS = tiers(1155, 1153, 1157, 1165, 1159, 1161, 1163)
    internal val BODIES = tiers(1117, 1115, 1119, 1125, 1121, 1123, 1127)
    internal val LEGS = tiers(1075, 1067, 1069, 1077, 1071, 1073, 1079)
    internal val SHIELDS = tiers(1189, 1191, 1193, 1195, 1197, 1199, 1201)
    // axes and pickaxes: [id, skill level to use it]; wielding them also needs the matching Attack level
    internal val AXES = listOf(1351 to 1, 1349 to 1, 1353 to 6, 1361 to 11, 1355 to 21, 1357 to 31, 1359 to 41)
    internal val PICKS = listOf(1265 to 1, 1267 to 1, 1269 to 6, 1273 to 21, 1271 to 31, 1275 to 41)

    fun enabled(owner: Player) = owner.getAttribute("idle:gear", true)

    private fun owns(s: IdleSession, id: Int): Boolean {
        val p = s.player; val boss = s.tools
        return p.equipment.containsAtLeastOneItem(id) || p.inventory.contains(id, 1) || s.bank.contains(id, 1) ||
            (boss !== p && (boss.inventory.contains(id, 1) || boss.equipment.containsAtLeastOneItem(id)))
    }

    /** Make sure [id] is in the character's inventory (taken from the bank; bots take a copy). */
    private fun getIt(s: IdleSession, id: Int): Boolean {
        val p = s.player
        if (p.inventory.contains(id, 1)) return true
        if (p.inventory.freeSlots() < 1) return false
        // gear is taken out of the bank for real (the owner decides what the bots wear by what is in the bank);
        // a worn or carried item of the owner is only copied when the bank has none
        if (s.bank.remove(Item(id, 1))) { p.inventory.add(Item(id, 1)); return true }
        if (s.tools !== p && (s.tools.inventory.contains(id, 1) || s.tools.equipment.containsAtLeastOneItem(id))) { p.inventory.add(Item(id, 1)); return true }
        return false
    }

    private fun wear(p: Player, id: Int) {
        val item = p.inventory.getItem(Item(id)) ?: return
        if (core.game.interaction.InteractionListeners.run(id, core.game.interaction.IntType.ITEM, "wield", p, item)) return
        if (core.game.interaction.InteractionListeners.run(id, core.game.interaction.IntType.ITEM, "wear", p, item)) return
        if (p.inventory.remove(item)) p.equipment.add(item, true, false)
    }

    /** Wear the best owned item of [list] (levels checked against [skill]) in [slot]. */
    private fun best(s: IdleSession, list: List<Pair<Int, Int>>, skill: Int, slot: Int) {
        val p = s.player
        val lvl = p.skills.getStaticLevel(skill)
        val pick = list.filter { it.second <= lvl && owns(s, it.first) }.maxByOrNull { it.second } ?: return
        if (p.equipment.get(slot)?.id == pick.first) return
        // never replace something of the same or a higher tier
        val cur = p.equipment.get(slot)?.id
        if (cur != null && list.any { it.first == cur && it.second >= pick.second }) return
        if (getIt(s, pick.first)) wear(p, pick.first)
    }

    /** The best owned tool of a group (axes / pickaxes) for the skill: used when taking tools out of the bank. */
    fun bestTool(group: IntArray, level: Int, has: (Int) -> Boolean): Int? {
        val table = when {
            group.contains(1351) -> AXES
            group.contains(1265) -> PICKS
            else -> return group.firstOrNull { has(it) }
        }
        return table.filter { it.second <= level && has(it.first) }.maxByOrNull { it.second }?.first
            ?: group.firstOrNull { has(it) }
    }

    /** Called at the bank (and on arrival): put on the best gear for the task. */
    fun equipBest(s: IdleSession) {
        val p = s.player
        if (!enabled(s.tools)) return
        try {
            when (s.task.skill) {
                Skills.WOODCUTTING -> if (p.skills.getStaticLevel(Skills.ATTACK) >= 1) best(s, AXES, Skills.WOODCUTTING, EquipmentContainer.SLOT_WEAPON)
                Skills.MINING -> best(s, PICKS, Skills.MINING, EquipmentContainer.SLOT_WEAPON)
            }
            if (s.task.category == IdleCategory.COMBAT && s.task.behaviour !is RangedCombat) {
                best(s, SCIMITARS, Skills.ATTACK, EquipmentContainer.SLOT_WEAPON)
                best(s, HELMS, Skills.DEFENCE, EquipmentContainer.SLOT_HAT)
                best(s, BODIES, Skills.DEFENCE, EquipmentContainer.SLOT_CHEST)
                best(s, LEGS, Skills.DEFENCE, EquipmentContainer.SLOT_LEGS)
                best(s, SHIELDS, Skills.DEFENCE, EquipmentContainer.SLOT_SHIELD)
            }
            p.inventory.refresh(); p.equipment.refresh()
        } catch (e: Exception) { e.printStackTrace() }
    }
}

/** Monsters the account has killed (unlocks their catalog page) and which drops to pick up. Saved on the owner. */
object IdleCatalogData {
    private const val KILLS = "/save:idle:kills"
    private const val SKIP = "/save:idle:skip"

    private fun owner(p: Player) = IdleBots.ownerOf(p) ?: p
    private fun key(name: String) = name.lowercase().replace(',', ' ').replace('|', ' ')

    fun kills(p: Player): Set<String> = owner(p).getAttribute(KILLS, "").split(',').filter { it.isNotEmpty() }.toSet()
    fun recordKill(p: Player, name: String) {
        val o = owner(p); val k = key(name)
        val cur = kills(o)
        if (k !in cur) o.setAttribute(KILLS, (cur + k).joinToString(","))
    }
    fun unlocked(p: Player, name: String) = key(name) in kills(p)

    private fun skips(p: Player): Set<String> = owner(p).getAttribute(SKIP, "").split(',').filter { it.isNotEmpty() }.toSet()
    fun avoid(p: Player, monster: String, item: Int) = "${key(monster)}:$item" in skips(p)
    fun toggle(p: Player, monster: String, item: Int) {
        val o = owner(p); val k = "${key(monster)}:$item"
        val cur = skips(o)
        o.setAttribute(SKIP, (if (k in cur) cur - k else cur + k).joinToString(","))
    }

    /** Every item id the monster can drop (main table plus guaranteed drops). */
    fun dropsOf(name: String): List<Int> {
        val out = LinkedHashSet<Int>()
        try {
            for (id in 0..9000) {
                val d = NPCDefinition.forId(id) ?: continue
                if (!d.name.equals(name, true)) continue
                val t = d.dropTables?.table ?: continue
                t.guaranteedItems.forEach { out.add(it.id) }
                t.forEach { out.add(it.id) }
            }
        } catch (e: Throwable) { }
        return out.filter { it > 0 && getItemName(it) != "null" }
    }
}

class IdleKillHook : LoginListener, EventHook<NPCKillEvent> {
    override fun login(player: Player) { player.hook(Event.NPCKilled, this) }
    override fun process(entity: Entity, event: NPCKillEvent) {
        val p = entity as? Player ?: return
        IdleCatalogData.recordKill(p, event.npc.name)
    }
}

/** Teleport home: a 30 minute cooldown, spawn defaults to Draynor Village. */
object IdleHome {
    const val COOLDOWN_MS = 30L * 60 * 1000
    val LUMBRIDGE = Location(3092, 3243, 0)      // (the default home is Draynor Village, next to its bank)
    fun spawn(owner: Player): Location {
        val s = owner.getAttribute("idle:home", "")
        val t = s.split(',').mapNotNull { it.toIntOrNull() }
        return if (t.size == 3) Location(t[0], t[1], t[2]) else LUMBRIDGE
    }
    fun setSpawn(owner: Player, loc: Location) = owner.setAttribute("/save:idle:home", "${loc.x},${loc.y},${loc.z}")
    fun remainingMs(owner: Player): Long {
        val last = owner.getAttribute("idle:home-at", 0L)
        return maxOf(0L, last + COOLDOWN_MS - System.currentTimeMillis())
    }
    /** @return an error message or null when the teleport went off. */
    fun go(owner: Player, who: Player): String? {
        val left = remainingMs(owner)
        if (left > 0) return "Home teleport is cooling down: ${left / 60000}m ${(left / 1000) % 60}s left."
        owner.setAttribute("/save:idle:home-at", System.currentTimeMillis())
        IdleEngine.stop(who, null)
        who.pulseManager.clear(); who.walkingQueue.reset()
        who.properties.teleportLocation = spawn(owner)
        return null
    }
}

/** The Grand Exchange: buy anything for 10% over its value, sell anything for 5% under. */
object IdleGE {
    val LOCATION = Location(3165, 3487, 0)
    fun value(id: Int) = maxOf(1, ItemDefinition.forId(id).value)
    fun buyPrice(id: Int) = Math.ceil(value(id) * 1.10).toInt()
    fun sellPrice(id: Int) = maxOf(1, Math.floor(value(id) * 0.95).toInt())

    /** Every item that can be bought: has a value, can be traded, is not a banknote. Built once. */
    private val names: List<Pair<Int, String>> by lazy {
        val out = ArrayList<Pair<Int, String>>()
        for (id in 1..14000) {
            try {
                val d = ItemDefinition.forId(id) ?: continue
                val n = d.name ?: continue
                if (n.isEmpty() || n == "null" || !d.isUnnoted || !d.isTradeable || d.value <= 0 || d.isMembersOnly) continue
                out.add(id to n)
            } catch (e: Throwable) { }
        }
        out
    }

    /** Free-to-play items whose name contains [q] (best matches first). */
    fun search(q: String, limit: Int = 60): List<Int> {
        val k = q.trim().lowercase()
        if (k.length < 2) return emptyList()
        return names.filter { it.second.lowercase().contains(k) }
            .sortedWith(compareBy({ !it.second.lowercase().startsWith(k) }, { it.second.length }, { it.first }))
            .take(limit).map { it.first }
    }

    fun allIds(): List<Int> = names.map { it.first }

    fun coinsOf(o: Player) = coins(o)

    private fun coins(o: Player) = o.inventory.getAmount(995) + o.bank.getAmount(995)

    private fun pay(o: Player, amount: Int) {
        var left = amount
        val inv = minOf(left, o.inventory.getAmount(995))
        if (inv > 0) { o.inventory.remove(Item(995, inv)); left -= inv }
        if (left > 0) o.bank.remove(Item(995, left))
    }

    fun canAfford(o: Player, id: Int, qty: Int) = coins(o).toLong() >= buyPrice(id).toLong() * qty

    /** Buy [qty] of [id] into the bank. */
    fun buy(o: Player, id: Int, qty: Int): String? {
        if (qty <= 0) return "Nothing to buy."
        if (!canAfford(o, id, qty)) return "You need ${buyPrice(id).toLong() * qty} gp for $qty x ${getItemName(id)} (you have ${coins(o)})."
        pay(o, buyPrice(id) * qty)
        if (!o.bank.add(Item(id, qty))) { o.inventory.add(Item(id, qty)) }
        o.inventory.refresh(); o.bank.refresh()
        return null
    }

    /** Sell [qty] of [id] from the bank (then the inventory). */
    fun sell(o: Player, id: Int, qty: Int): String? {
        val have = o.bank.getAmount(id) + o.inventory.getAmount(id)
        if (id == 995) return "Coins can't be sold."
        if (have < qty || qty <= 0) return "You only have $have x ${getItemName(id)}."
        var left = qty
        val fromBank = minOf(left, o.bank.getAmount(id))
        if (fromBank > 0) { o.bank.remove(Item(id, fromBank)); left -= fromBank }
        if (left > 0) o.inventory.remove(Item(id, left))
        o.bank.add(Item(995, sellPrice(id) * qty))
        o.inventory.refresh(); o.bank.refresh()
        return null
    }
}

/** What a quest needs from the bank, for the Quests tab detail page. */
object IdleQuestInfo {
    class Info(val requires: String, val items: List<Pair<Int, Int>>, val note: String = "")

    val info: Map<Quests, Info> = mapOf(
        Quests.COOKS_ASSISTANT to Info("Combat/skill level: none", listOf(1925 to 1, 1931 to 1), "Egg, milk and flour are collected on the way."),
        Quests.THE_KNIGHTS_SWORD to Info("Mining 10 & Smithing 29 help; none required", listOf(2325 to 1, 666 to 1, 668 to 1, 2351 to 2)),
        Quests.THE_RESTLESS_GHOST to Info("Level: none", listOf(552 to 1, 964 to 1), "Skull is found underground."),
        Quests.ERNEST_THE_CHICKEN to Info("Level: none", listOf(277 to 1, 271 to 1, 276 to 1)),
        Quests.SHEEP_SHEARER to Info("Level: none", listOf(1759 to 20)),
        Quests.DORICS_QUEST to Info("Mining 15 recommended", listOf(434 to 6, 436 to 4, 440 to 2)),
        Quests.WITCHS_POTION to Info("Level: none", listOf(1957 to 1, 300 to 1, 2146 to 1, 221 to 1)),
        Quests.IMP_CATCHER to Info("Level: none", listOf(1474 to 1, 1470 to 1, 1476 to 1, 1472 to 1)),
        Quests.RUNE_MYSTERIES to Info("Level: none", emptyList()),
        Quests.DRUIDIC_RITUAL to Info("Level: none", listOf(2132 to 1, 2134 to 1, 2136 to 1, 2138 to 1), "Raw beef, rat meat, bear meat and chicken, dipped in the Cauldron of Thunder. 4 quest points; unlocks Herblore."),
        Quests.DRAGON_SLAYER to Info("32 quest points", listOf(995 to 12000, 960 to 3, 1539 to 90, 2347 to 1), "Map pieces from Melzar's Maze, the Oracle and Wormbrain, the Duke's shield, a ship and Captain Ned. The reward is the right to buy a rune platebody. 2 quest points."),
        Quests.DEMON_SLAYER to Info("Level: none (a fight)", listOf(526 to 25, 1929 to 1), "25 bones for Traiborn, a bucket of water for the palace drain. The three Silverlight keys are earned: Captain Rovin, Traiborn and the sewers. 3 quest points."),
        Quests.PIRATES_TREASURE to Info("Level: none", listOf(431 to 1, 952 to 1), "Rum for Redbeard Frank (he gives you the chest key); a spade to dig in the Falador park. 2 quest points."),
        Quests.VAMPIRE_SLAYER to Info("Level: none (a fight)", listOf(1917 to 1, 1549 to 1, 2347 to 1, 1550 to 1), "Beer for Dr Harlow, who gives the stake; garlic and hammer; the vampire is in the manor basement. 3 quest points."),
        Quests.ROMEO_JULIET to Info("Level: none", listOf(753 to 1), "Berries are for the Apothecary. 5 quest points."),
        Quests.GOBLIN_DIPLOMACY to Info("Level: none", listOf(286 to 1, 287 to 1, 288 to 1), "Orange, blue and plain goblin armour. 5 quest points.")
    )
}

/**
 * The developer/test account "test123": on its first login it is maxed out (99 everywhere), gets rune gear, tools,
 * food and coins in the bank, and hires the maximum number of bots (also maxed) so every F2P task can be tried at once.
 */
class IdleTestAccount : LoginListener {
    companion object { fun maxOutPlayer(p: Player) = IdleTestAccount().maxOut(p) }
    override fun login(player: Player) {
        if (player.isArtificial || !player.username.equals("test123", true)) return
        if (player.getAttribute("idle:seeded", false)) return
        player.setAttribute("/save:idle:seeded", true)
        try {
            maxOut(player)
            IdleTestKit.fillBank(player)
            val pt = IdleBots.party(player)
            while (pt.recs.size < 20) {   // 20 maxed bots for the test account (the tour uses all 100)
                val err = IdleBots.hire(player, "Bot${pt.recs.size + 1}")
                if (err != null) { println("[IdleTest] hire failed: $err"); break }
            }
            for (b in pt.live.values) maxOut(b)
            idleNotice(player, "Test account ready: 99 in every skill, rune gear and tools in the bank, ${pt.recs.size} maxed bots.")
        } catch (e: Exception) { e.printStackTrace() }
    }

    fun maxOut(p: Player) {
        val f = Skills::class.java.getDeclaredField("experience"); f.isAccessible = true
        val xp = f.get(p.skills) as DoubleArray
        for (i in 0 until 24) {
            xp[i] = 13_034_431.0
            p.skills.setStaticLevel(i, 99); p.skills.setLevel(i, 99)
        }
        p.skills.updateCombatLevel()
        p.skills.updateCombatLevel()
    }
}



/** Fills a bank with everything the idle tasks, quests and gear need (then every other F2P item), each at the maximum stack. */
object IdleTestKit {
    private val GEAR = listOf(
        1321, 1323, 1325, 1327, 1329, 1331, 1333, 1155, 1153, 1157, 1165, 1159, 1161, 1163, 1117, 1115, 1119, 1125, 1121, 1123, 1127,
        1075, 1067, 1069, 1077, 1071, 1073, 1079, 1189, 1191, 1193, 1195, 1197, 1199, 1201, 1061,
        1351, 1349, 1353, 1361, 1355, 1357, 1359, 1265, 1267, 1269, 1273, 1271, 1275
    )
    private val QUEST_EXTRA = listOf(2132, 2134, 2136, 2138, 960, 1539, 1917, 1549, 1550, 431, 952, 1929, 526, 1139, 1101, 1965, 1767, 1769, 286, 287, 288, 1925, 1931, 1927, 1933, 1944, 1947, 552, 964, 2325, 666, 668, 2351, 1759, 434, 436, 440, 1957, 300, 2146, 221,
        1474, 1470, 1476, 1472, 277, 271, 276, 667, 590, 946, 1755, 2347, 1733, 1734, 1735, 1741, 1739)

    fun priority(): LinkedHashSet<Int> {
        val out = LinkedHashSet<Int>()
        out.add(995)
        for (t in IdleCatalog.tasks) {
            t.tools.forEach { g -> g.forEach { out.add(it) } }
            t.inputs.forEach { i -> i.ids.forEach { out.add(it) } }
        }
        IDLE_FOODS.forEach { out.add(it) }
        IdleEngine.TELE_RUNES.forEach { out.add(it.first) }
        IdleCatalog.BOWS.forEach { out.add(it) }; IdleCatalog.ARROWS.forEach { out.add(it) }
        GEAR.forEach { out.add(it) }; QUEST_EXTRA.forEach { out.add(it) }
        IdleQuestInfo.info.values.forEach { i -> i.items.forEach { out.add(it.first) } }
        return out
    }

    fun fillBank(p: Player) {
        val ids = ArrayList<Int>(priority())
        ids.addAll(IdleGE.allIds())
        for (id in ids) {
            if (id <= 0) continue
            val have = p.bank.getAmount(id)
            if (have >= Int.MAX_VALUE - 1) continue
            if (have == 0 && p.bank.freeSlots() < 12) { if (id in priority()) continue else break }
            p.bank.add(Item(id, Int.MAX_VALUE - have))
        }
        p.bank.refresh()
    }
}


/**
 * The "Pick your character" classes. Choosing one gives a starter kit (into the bank). The menu opens when an account is created
 * and every time a bot is hired (each hire gives another starter set of the class picked).
 */
object IdleClasses {
    /** A class: its starter kit, and the skills it starts at level 5 in (everyone else starts at 1). */
    class Cls(val name: String, val kit: List<Pair<Int, Int>>, val skills: List<Int> = emptyList())
    private val FOOD = listOf(2309 to 20, 995 to 5000)
    val all = listOf(
        Cls("Summoner", listOf(12155 to 20, 12183 to 500, 12158 to 50, 12159 to 50, 12160 to 50, 12163 to 50, 2309 to 20, 995 to 5000), listOf(core.game.node.entity.skill.Skills.SUMMONING)),
        Cls("Miner", listOf(1265 to 1, 1267 to 1, 1269 to 1, 2347 to 1, 2309 to 30, 995 to 5000), listOf(core.game.node.entity.skill.Skills.MINING)),
        Cls("Runecrafter", listOf(1438 to 1, 1448 to 1, 1444 to 1, 1440 to 1, 1442 to 1, 1446 to 1, 1436 to 200, 7936 to 100, 1381 to 1, 995 to 5000), listOf(core.game.node.entity.skill.Skills.RUNECRAFTING)),
        Cls("Fisher", listOf(303 to 1, 307 to 1, 311 to 1, 301 to 1, 309 to 1, 313 to 300, 314 to 300) + FOOD, listOf(core.game.node.entity.skill.Skills.FISHING)),
        Cls("Woodcutter", listOf(1351 to 1, 1349 to 1, 1353 to 1, 590 to 1) + FOOD, listOf(core.game.node.entity.skill.Skills.WOODCUTTING)),
        Cls("Cook", listOf(317 to 100, 335 to 60, 2132 to 60, 2138 to 60, 1511 to 60, 590 to 1, 1931 to 3) + FOOD, listOf(core.game.node.entity.skill.Skills.COOKING)),
        Cls("Smith", listOf(2347 to 1, 2349 to 60, 2351 to 40, 453 to 120, 440 to 80, 438 to 40, 436 to 40) + FOOD, listOf(core.game.node.entity.skill.Skills.SMITHING)),
        Cls("Fletcher", listOf(946 to 1, 1511 to 120, 1521 to 60, 1777 to 80, 314 to 300, 39 to 300, 53 to 300) + FOOD, listOf(core.game.node.entity.skill.Skills.FLETCHING)),
        Cls("Crafter", listOf(1733 to 1, 1734 to 150, 1741 to 60, 1755 to 1, 2347 to 1, 2357 to 12, 1592 to 1, 1597 to 1) + FOOD, listOf(core.game.node.entity.skill.Skills.CRAFTING)),
        Cls("Firemaker", listOf(590 to 1, 1511 to 300, 1521 to 120, 1519 to 120) + FOOD, listOf(core.game.node.entity.skill.Skills.FIREMAKING)),
        Cls("Thief", listOf(2309 to 40, 379 to 10, 995 to 8000), listOf(core.game.node.entity.skill.Skills.THIEVING)),
        Cls("Ranger", listOf(841 to 1, 843 to 1, 882 to 600, 884 to 300, 1129 to 1, 1169 to 1, 1095 to 1) + FOOD, listOf(core.game.node.entity.skill.Skills.RANGE)),
        Cls("Mage", listOf(1381 to 1, 579 to 1, 577 to 1, 1011 to 1, 556 to 600, 558 to 400, 554 to 250, 555 to 250, 557 to 250, 562 to 60, 563 to 40) + FOOD, listOf(core.game.node.entity.skill.Skills.MAGIC)),
        Cls("Tank", listOf(1115 to 1, 1067 to 1, 1153 to 1, 1191 to 1, 1323 to 1, 379 to 25) + FOOD, listOf(core.game.node.entity.skill.Skills.DEFENCE)),
        Cls("Warrior", listOf(1325 to 1, 1119 to 1, 1069 to 1, 1157 to 1, 1193 to 1, 379 to 25) + FOOD, listOf(core.game.node.entity.skill.Skills.ATTACK, core.game.node.entity.skill.Skills.STRENGTH)),
        Cls("Priest", listOf(526 to 150, 532 to 40, 1381 to 1, 579 to 1, 577 to 1) + FOOD, listOf(core.game.node.entity.skill.Skills.PRAYER)),
        Cls("Herbalist", listOf(227 to 60, 199 to 30, 201 to 30, 203 to 30, 221 to 30, 235 to 30) + FOOD, listOf(core.game.node.entity.skill.Skills.HERBLORE)),
        Cls("Runner", listOf(2309 to 40, 379 to 20, 995 to 8000), listOf(core.game.node.entity.skill.Skills.AGILITY)),
        Cls("Farmer", listOf(5341 to 1, 952 to 1, 5343 to 1, 5331 to 1, 5329 to 1, 6032 to 100, 5318 to 60, 5319 to 60, 5324 to 60, 5096 to 40, 5291 to 40, 5292 to 40) + FOOD, listOf(core.game.node.entity.skill.Skills.FARMING)),
        Cls("Hunter", listOf(10006 to 10, 10008 to 10, 10150 to 1, 10010 to 1, 946 to 1, 1511 to 60, 590 to 1) + FOOD, listOf(core.game.node.entity.skill.Skills.HUNTER)),
        Cls("Slayer", listOf(4155 to 1, 1323 to 1, 1115 to 1, 1067 to 1, 1153 to 1, 379 to 25) + FOOD, listOf(core.game.node.entity.skill.Skills.SLAYER)),
        Cls("Builder", listOf(2347 to 1, 8794 to 1, 960 to 80, 4820 to 300, 1511 to 120) + FOOD, listOf(core.game.node.entity.skill.Skills.CONSTRUCTION)),
        Cls("Fighter", listOf(1323 to 1, 1139 to 1, 1103 to 1, 1175 to 1, 379 to 25) + FOOD, listOf(core.game.node.entity.skill.Skills.ATTACK)),
        Cls("Brute", listOf(1363 to 1, 1139 to 1, 1103 to 1, 1175 to 1, 379 to 25) + FOOD, listOf(core.game.node.entity.skill.Skills.STRENGTH))
    )

    /** Level 5 in the class's skills (only when they are lower). */
    private fun raise(p: Player, skills: List<Int>) {
        try {
            val f = core.game.node.entity.skill.Skills::class.java.getDeclaredField("experience"); f.isAccessible = true
            val arr = f.get(p.skills) as DoubleArray
            for (s in skills) if (arr[s] < 388.0) {
                arr[s] = 388.0
                p.skills.setStaticLevel(s, 5); p.skills.setLevel(s, 5)
            }
            p.skills.updateCombatLevel()
        } catch (e: Exception) { e.printStackTrace() }
    }

    /** Puts the class's starter kit in the bank (and the class's skills at level 5 on [target]); returns the class name (null for an unknown class). */
    fun give(owner: Player, idx: Int, target: Player = owner): String? {
        val c = all.getOrNull(idx) ?: return null
        for ((id, n) in c.kit) owner.bank.add(Item(id, n))
        owner.bank.refresh()
        raise(target, c.skills)
        return c.name
    }
}


/** The teleport menu: every free-to-play teleport spell, what it needs, and casting it from the menu (runes come out of the bank). */
object IdleTeleports {
    /** What is missing to cast [t] for [who] (runes counted in the inventory and in the owner's bank), as text; empty = ready. */
    fun missing(owner: Player, who: Player, t: IdleEngine.Tele): String {
        val lack = ArrayList<String>()
        if (who.skills.getStaticLevel(core.game.node.entity.skill.Skills.MAGIC) < t.level) lack.add("Magic ${t.level}")
        for ((id, n) in t.runes) {
            val have = who.inventory.getAmount(id).toLong() + owner.bank.getAmount(id)
            if (have < n) lack.add("${n - have} ${getItemName(id).lowercase()}")
        }
        return lack.joinToString(", ")
    }

    fun runesText(t: IdleEngine.Tele) = t.runes.joinToString(", ") { "${it.second} ${getItemName(it.first).lowercase().replace(" rune", "")}" }

    /** Takes the runes from the bank into the inventory and casts. @return an error text or null when the spell went off. */
    fun cast(owner: Player, who: Player, idx: Int): String? {
        val t = IdleEngine.TELES.getOrNull(idx) ?: return "Unknown teleport."
        val lack = missing(owner, who, t)
        if (lack.isNotEmpty()) return "${t.name} needs: $lack"
        val bank = IdleBots.bankFor(who)
        for ((id, n) in t.runes) {
            val take = maxOf(0, n - who.inventory.getAmount(id))
            if (take > 0) { if (!bank.remove(Item(id, take))) return "Could not take the runes out of the bank."; who.inventory.add(Item(id, take)) }
        }
        who.inventory.refresh(); bank.refresh()
        IdleEngine.stop(who, null)
        who.pulseManager.clear(); who.walkingQueue.reset()
        content.global.skill.magic.SpellListeners.run(t.spell, content.global.skill.magic.SpellListener.NONE, "modern", who)
        return null
    }
}
