package content.global.idle

import core.cache.def.impl.NPCDefinition
import core.game.node.entity.npc.NPC
import core.game.node.entity.player.Player
import core.game.node.item.Item
import core.game.world.map.Location
import core.game.world.repository.Repository

/**
 * A teleporter in the bank of every city (each looks different). Click him from anywhere (also in Idle mode) and pick a city:
 * the first city costs 100,000 gp, every further one four times the one before. A city that has been paid for stays unlocked.
 */
object IdleTeleporters {
    class City(val name: String, val bank: Location, val arrive: Location)
    val CITIES = listOf(
        City("Lumbridge", Location(3208, 3220, 2), Location(3222, 3218, 0)),
        City("Draynor Village", Location(3092, 3243, 0), Location(3092, 3243, 0)),
        City("Varrock", Location(3185, 3436, 0), Location(3185, 3436, 0)),
        City("Grand Exchange", Location(3165, 3487, 0), Location(3165, 3487, 0)),
        City("Edgeville", Location(3094, 3491, 0), Location(3094, 3491, 0)),
        City("Falador", Location(2946, 3368, 0), Location(2946, 3368, 0)),
        City("Al Kharid", Location(3269, 3167, 0), Location(3269, 3167, 0)),
        City("Catherby", Location(2810, 3442, 0), Location(2810, 3442, 0)),
        City("Seers' Village", Location(2726, 3492, 0), Location(2726, 3492, 0)),
        City("Ardougne", Location(2655, 3283, 0), Location(2655, 3283, 0)),
        City("Yanille", Location(2614, 3092, 0), Location(2614, 3092, 0))
    )
    // different looks: the first of these that can be talked to are used, one per city
    private val LOOKS = intArrayOf(706, 707, 608, 2290, 883, 1182, 240, 4249, 2257, 1183, 19, 20, 912, 1264, 1007, 1643, 6363, 13, 178)
    private val spawned = HashMap<Int, City>()      // npc index -> city
    private var done = false

    private val gnomes = HashSet<Int>()
    private val COURSE = Location(2474, 3436, 0)       // the start of the Gnome Stronghold agility course
    const val FREE_PER_WEEK = 3
    const val GNOME_FEE = 10_000

    fun isOne(npc: NPC) = spawned.containsKey(npc.index) || gnomes.contains(npc.index)

    fun spawnAll() {
        if (done) return
        done = true
        val looks = LOOKS.filter { id -> try { NPCDefinition.forId(id).hasAction("talk-to") } catch (e: Exception) { false } }.toMutableList()
        for (id in LOOKS) if (looks.size < CITIES.size && id !in looks) looks.add(id)
        for ((i, c) in CITIES.withIndex()) {
            try {
                val n = NPC.create(looks[i % looks.size], Location(c.bank.x + 1, c.bank.y - 1, c.bank.z))
                n.isWalks = false
                n.init()
                spawned[n.index] = c
            } catch (e: Exception) { e.printStackTrace() }
        }
        try {
            val g = NPC.create(162, Location(3099, 3249, 0))      // the gnome trainer next to the Draynor bank
            g.isWalks = false
            g.init()
            gnomes.add(g.index)
        } catch (e: Exception) { e.printStackTrace() }
        try {
            // Eric: the Summoning shop in the Lumbridge general store; he wears the Summoning cape
            val e = IdleWorld.createExtra("Eric", Location(3214, 3247, 0), "eric")
            e.equipment.add(Item(12169), true, false)
            e.equipment.refresh(); e.appearance.sync()
        } catch (ex: Exception) { ex.printStackTrace() }
        IdleSlayer.spawnMasters()
        println("[Teleporters] ${spawned.size} teleporters in the banks, ${gnomes.size} gnome at Draynor, Eric in Lumbridge")
    }

    private fun unlocked(p: Player): MutableSet<Int> = (p.getAttribute("idle:telecities", "") as String).split(",").mapNotNull { it.toIntOrNull() }.toMutableSet()

    fun unlockedCount(p: Player): Int = unlocked(p).size

    fun fee(p: Player): Long = 100_000L * Math.pow(4.0, unlocked(p).size.toDouble()).toLong()

    private fun coins(p: Player): Long = p.inventory.getAmount(995).toLong() + p.bank.getAmount(995)

    private fun pay(p: Player, amount: Long) {
        var left = amount
        val inv = minOf(left, p.inventory.getAmount(995).toLong())
        if (inv > 0) { p.inventory.remove(Item(995, inv.toInt())); left -= inv }
        if (left > 0) p.bank.remove(Item(995, left.toInt()))
        p.inventory.refresh(); p.bank.refresh()
    }

    /**
     * The fastest way for [who] to get towards [dest]: a bank teleporter (a city the owner has paid for; with [allowUnlock] also
     * the nearest one that still has to be paid for). True when the character was sent. Worth it only when it saves a real walk.
     */
    fun fastTo(owner: Player, who: Player, dest: Location, allowUnlock: Boolean): Boolean {
        val here = who.location
        if (here.z != 0 || dest.z != 0) return false
        val have = unlocked(owner)
        // the home teleport (free, one every 30 minutes): used when it is the fastest way
        val home = IdleHome.spawn(owner)
        if (IdleHome.remainingMs(owner) == 0L && home.z == 0) {
            val homeSave = here.getDistance(dest) - home.getDistance(dest)
            val ownedSave = CITIES.withIndex().filter { it.index in have && it.value.arrive.z == 0 }.maxOfOrNull { here.getDistance(dest) - it.value.arrive.getDistance(dest) } ?: 0.0
            if (homeSave >= 50.0 && homeSave + 10.0 >= ownedSave) {
                owner.setAttribute("/save:idle:home-at", System.currentTimeMillis())
                who.pulseManager.clear(); who.walkingQueue.reset()
                who.properties.teleportLocation = home
                who.graphics(core.game.world.update.flag.context.Graphics(800))
                idleNotice(owner, "${who.username} used the home teleport: it is the fastest way.")
                return true
            }
        }
        val cand = CITIES.withIndex().filter { allowUnlock || it.index in have }.filter { it.value.arrive.z == 0 }
        val best = cand.minByOrNull { it.value.arrive.getDistance(dest) } ?: return false
        if (here.getDistance(dest) - best.value.arrive.getDistance(dest) < 50.0) return false
        if (best.index !in have) {
            val cost = fee(owner)
            if (coins(owner) < cost) return false
            pay(owner, cost)
            have.add(best.index)
            owner.setAttribute("/save:idle:telecities", have.joinToString(","))
        }
        who.pulseManager.clear(); who.walkingQueue.reset()
        who.properties.teleportLocation = best.value.arrive
        who.graphics(core.game.world.update.flag.context.Graphics(110))
        return true
    }

    // ---- the gnome at the Draynor bank: to the Gnome agility course, 3 free a week, then 10,000 gp ----
    private fun weekId(): String { val d = java.time.LocalDate.now(); return "${d.get(java.time.temporal.IsoFields.WEEK_BASED_YEAR)}-${d.get(java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR)}" }

    /** Free teleports left this week. */
    fun freeLeft(p: Player): Int {
        val s = (p.getAttribute("idle:gnome", "") as String).split(":")
        val used = if (s.size == 2 && s[0] == weekId()) s[1].toIntOrNull() ?: 0 else 0
        return maxOf(0, FREE_PER_WEEK - used)
    }

    /** Takes the fare (a free teleport, or 10,000 gp) and moves [who]. Returns an error text or null when it went off. */
    fun gnomeGo(owner: Player, who: Player, stopTask: Boolean = true): String? {
        val free = freeLeft(owner)
        if (free > 0) owner.setAttribute("/save:idle:gnome", "${weekId()}:${FREE_PER_WEEK - free + 1}")
        else {
            if (coins(owner) < GNOME_FEE) return "The gnome wants $GNOME_FEE gp (you have ${"%,d".format(coins(owner))} gp in your inventory and bank)."
            pay(owner, GNOME_FEE.toLong())
        }
        if (stopTask) IdleEngine.stop(who, null)
        who.pulseManager.clear(); who.walkingQueue.reset()
        who.properties.teleportLocation = COURSE
        who.graphics(core.game.world.update.flag.context.Graphics(110))
        return null
    }

    private fun gnomeTalk(player: Player, npc: NPC) {
        player.faceLocation(npc.location)
        npc.sendChat("Hee hee! Want to see the gnome course, ${player.username}?")
        val free = freeLeft(player)
        core.api.sendDialogueOptions(player, "Gnome trainer: to the Gnome Stronghold agility course", if (free > 0) "Teleport me ($free free left this week)" else "Teleport me (10,000 gp)", "Never mind")
        core.api.addDialogueAction(player) { pl, button ->
            if (button - 2 != 0) return@addDialogueAction
            pl.interfaceManager.closeChatbox()
            val who = IdleBots.target(pl)
            val err = gnomeGo(pl, who)
            if (err != null) core.api.sendMessage(pl, err)
            else core.api.sendMessage(pl, "Whoosh! You arrive at the Gnome Stronghold. Free teleports left this week: ${freeLeft(pl)}.")
        }
    }

    /** The click, from anywhere. */
    fun talk(player: Player, npc: NPC) {
        if (gnomes.contains(npc.index)) { gnomeTalk(player, npc); return }
        val here = spawned[npc.index]
        player.faceLocation(npc.location)
        npc.sendChat("Magic is faster than walking, ${player.username}. Where to?")
        page(player, 0, here)
    }

    private fun page(player: Player, page: Int, here: City?) {
        val ul = unlocked(player)
        val list = CITIES.withIndex().filter { here == null || it.value !== here }.toList()
        val slice = list.drop(page * 4).take(4)
        val opts = slice.map { (i, c) -> if (i in ul) "${c.name} (yours)" else "${c.name} - ${"%,d".format(fee(player))} gp" }.toMutableList()
        val more = list.size > (page + 1) * 4
        opts.add(if (more) "More cities..." else "Never mind")
        core.api.sendDialogueOptions(player, "Teleporter: pay once, use for ever", *opts.toTypedArray())
        core.api.addDialogueAction(player) { pl, button ->
            val k = button - 2
            if (k !in 0..4) return@addDialogueAction
            if (k == slice.size) { if (more) page(pl, page + 1, here); return@addDialogueAction }
            val (idx, city) = slice[k]
            val have = unlocked(pl)
            if (idx !in have) {
                val cost = fee(pl)
                if (coins(pl) < cost) { core.api.sendMessage(pl, "The teleporter wants ${"%,d".format(cost)} gp for ${city.name}: you have ${"%,d".format(coins(pl))} gp (inventory and bank)."); return@addDialogueAction }
                pay(pl, cost)
                have.add(idx)
                pl.setAttribute("/save:idle:telecities", have.joinToString(","))
                core.api.sendMessage(pl, "You pay ${"%,d".format(cost)} gp: ${city.name} is yours for ever.")
            }
            pl.interfaceManager.closeChatbox()
            IdleEngine.stop(IdleBots.target(pl), null)
            val who = IdleBots.target(pl)
            who.pulseManager.clear(); who.walkingQueue.reset()
            who.properties.teleportLocation = city.arrive
            who.graphics(core.game.world.update.flag.context.Graphics(110))
        }
    }
}
