package content.global.idle

import core.game.bots.AIPlayer
import core.game.node.entity.npc.NPC
import core.game.node.entity.player.Player
import core.game.node.entity.skill.Skills
import core.game.node.item.Item
import core.game.world.map.Location
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.util.Random

/**
 * The market calendar. On market days (real clock) some of the living NPCs stand outside the Grand Exchange and sell what
 * they have trained for (a fisher sells fish, a woodcutter logs, a miner ore ...) for less than the exchange. You need
 * Idle mode off to walk up and trade with one. Also a rare "doubling cash" stranger who may double your coins or scam you.
 */
object IdleMarket {
    private val rnd = Random()
    class Stock(val item: Int, var qty: Int, val price: Int)
    private val stock = HashMap<String, Stock>()

    /** Market days: (day, from hour, to hour). */
    val CALENDAR = listOf(
        Triple(DayOfWeek.WEDNESDAY, 18, 20), Triple(DayOfWeek.FRIDAY, 19, 22),
        Triple(DayOfWeek.SATURDAY, 12, 22), Triple(DayOfWeek.SUNDAY, 12, 20)
    )

    fun isOpen(now: LocalDateTime = LocalDateTime.now()): Boolean =
        System.getProperty("idlescape.market") != null || CALENDAR.any { it.first == now.dayOfWeek && now.hour >= it.second && now.hour < it.third }

    /** Text for the menu: the calendar and the countdown. */
    fun calendarText(): List<String> {
        val now = LocalDateTime.now()
        val lines = ArrayList<String>()
        lines.add("Market days at the Grand Exchange: " + CALENDAR.joinToString(", ") { "${it.first.name.lowercase().replaceFirstChar { c -> c.uppercase() }.take(3)} ${it.second}:00-${it.third}:00" })
        if (isOpen(now)) {
            val end = CALENDAR.firstOrNull { it.first == now.dayOfWeek && now.hour >= it.second && now.hour < it.third }
            lines.add("The market is OPEN" + (end?.let { ": closes in ${(it.third - now.hour - 1)}h ${60 - now.minute}m" } ?: ""))
        } else {
            var best: Long = Long.MAX_VALUE
            for (d in 0..7) for (c in CALENDAR) {
                val start = now.toLocalDate().plusDays(d.toLong()).atTime(c.second, 0)
                if (start.isAfter(now)) best = minOf(best, java.time.Duration.between(now, start).toMinutes())
            }
            lines.add("The market is closed: opens in ${best / 60}h ${best % 60}m")
        }
        return lines
    }

    // what a character that trained a skill has to sell
    private val GOODS: Map<Int, List<Int>> = mapOf(
        Skills.FISHING to listOf(317, 321, 335, 331, 377, 371), Skills.WOODCUTTING to listOf(1511, 1521, 1519, 1517, 1515),
        Skills.MINING to listOf(436, 438, 440, 453, 444, 447), Skills.COOKING to listOf(315, 333, 329, 361, 379, 373),
        Skills.SMITHING to listOf(2349, 2351, 2353, 2359), Skills.FLETCHING to listOf(841, 843, 882, 884), Skills.CRAFTING to listOf(1741, 1129, 1059),
        Skills.ATTACK to listOf(526, 1739, 532), Skills.STRENGTH to listOf(526, 1739), Skills.DEFENCE to listOf(526, 1739), Skills.RUNECRAFTING to listOf(556, 554, 555, 557, 558)
    )

    private var open = false
    private var checked = -1000

    fun tick(tickNo: Int) {
        if (tickNo - checked >= 100) { checked = tickNo; update() }
        if (tickNo % 3000 == 0) maybeDoubler()
        doublers(tickNo)
    }

    private fun update() {
        val should = IdleWorld.enabled && IdleWorld.count > 0 && isOpen()
        if (should && !open) { open = true; openMarket() }
        else if (!should && open) { open = false; closeMarket() }
    }

    private fun openMarket() {
        val folk = IdleWorld.live().shuffled(rnd).take(6)
        for ((i, f) in folk.withIndex()) {
            val top = GOODS.keys.maxByOrNull { f.skills.getStaticLevel(it) } ?: continue
            val item = GOODS[top]!![rnd.nextInt(GOODS[top]!!.size)]
            val qty = 20 + f.skills.getStaticLevel(top) * 3 + rnd.nextInt(60)
            val price = maxOf(1, Math.floor(IdleGE.buyPrice(item) * (0.70 + rnd.nextDouble() * 0.2)).toInt())      // below the exchange price
            // the real character walks over from its work and stands outside the exchange
            IdleEngine.stop(f, null)
            f.properties.teleportLocation = Location(IdleGE.LOCATION.x - 4 + i * 2, IdleGE.LOCATION.y - 4, 0)
            IdleWorld.markSeller(f, true)
            stock[f.name] = Stock(item, qty, price)
        }
    }

    private fun closeMarket() {
        for (b in IdleWorld.live().filter { IdleWorld.kindOf(it) == "seller" }) { stock.remove(b.name); IdleWorld.markSeller(b, false) }
    }

    /** What a seller shouts. */
    fun shout(b: Player): String? {
        val s = stock[b.name] ?: return null
        val name = core.api.getItemName(s.item).lowercase()
        val ge = IdleGE.buyPrice(s.item)
        return listOf("Selling ${s.qty} $name, ${s.price} gp each, cheaper than the exchange!", "Fresh $name from my own work, ${s.price} each (exchange $ge)", "$name for ${s.price} gp, trade me!", "Gathered it myself: ${s.qty} $name at ${s.price}")[rnd.nextInt(4)]
    }

    fun trade(player: Player, seller: Player) {
        val s = stock[seller.name] ?: return
        val name = core.api.getItemName(s.item)
        if (s.qty <= 0) { core.api.sendMessage(player, "${seller.username} has sold out."); return }
        core.api.sendDialogueOptions(player, "${seller.username.trim()}: ${s.qty} x $name at ${s.price} gp (exchange ${IdleGE.buyPrice(s.item)})", "Buy 1", "Buy 10", "Buy 50", "Buy all", "Never mind")
        core.api.addDialogueAction(player) { pl, button ->
            val want = when (button - 2) { 0 -> 1; 1 -> 10; 2 -> 50; 3 -> s.qty; else -> 0 }
            if (want == 0) return@addDialogueAction
            pl.interfaceManager.closeChatbox()
            val n = minOf(want, s.qty, pl.inventory.getAmount(995) / s.price)
            if (n <= 0) { core.api.sendMessage(pl, "You cannot afford that (${s.price} gp each)."); return@addDialogueAction }
            if (pl.inventory.remove(Item(995, n * s.price))) {
                val got = Item(s.item, n)
                if (!pl.inventory.add(got)) { pl.bank.add(got); core.api.sendMessage(pl, "Your inventory is full: the items went to your bank.") }
                s.qty -= n
                seller.sendChat("Thanks ${pl.username}! ${if (s.qty > 0) "${s.qty} left." else "Sold out!"}")
                core.api.sendMessage(pl, "You buy $n x $name for ${n * s.price} gp.")
                pl.inventory.refresh()
            }
        }
    }

    // ---- the doubling-cash stranger (rare) ----
    private class Dbl(val bot: AIPlayer, var victim: String = "", var pay: Long = 0, var phase: Int = 0, var at: Int = 0)
    private val dbls = ArrayList<Dbl>()

    private fun maybeDoubler() {
        if (!IdleWorld.enabled || rnd.nextInt(100) >= 25) return          // about once in four hours
        val humans = core.game.world.repository.Repository.players.filter { !it.isArtificial && it.isActive }
        val target = humans.randomOrNull() ?: return
        spawnDoubler(target)
    }

    fun spawnDoubler(near: Player) {
        val b = IdleWorld.createExtra("Dbl Cash ${rnd.nextInt(90) + 10}", Location(near.location.x + 2, near.location.y, near.location.z), "doubler")
        dbls.add(Dbl(b, at = IdleWorld.tickNumber() + 3000))
        b.sendChat("DOUBLING CASH! Trade me and I trade you back double!!")
        core.api.sendMessage(near, "A stranger nearby is shouting about doubling cash...")
    }

    fun doubler(player: Player, bot: Player) {
        val d = dbls.firstOrNull { it.bot === bot } ?: return
        if (d.phase != 0) { core.api.sendMessage(player, "He is busy with someone else."); return }
        core.api.sendDialogueOptions(player, "Doubling cash: how much do you trade him?", "1,000 gp", "10,000 gp", "100,000 gp", "All my coins", "Never mind")
        core.api.addDialogueAction(player) { pl, button ->
            val coins = pl.inventory.getAmount(995)
            val amount = when (button - 2) { 0 -> 1_000; 1 -> 10_000; 2 -> 100_000; 3 -> coins; else -> 0 }
            if (amount <= 0 || coins < amount) return@addDialogueAction
            pl.interfaceManager.closeChatbox()
            pl.inventory.remove(Item(995, amount)); pl.inventory.refresh()
            d.victim = pl.name; d.pay = amount.toLong(); d.phase = 1; d.at = IdleWorld.tickNumber() + 8
            d.bot.sendChat("Got it! Wait for my trade, ${pl.username}...")
            core.api.sendMessage(pl, "You trade $amount gp to ${d.bot.username}.")
        }
    }

    private fun doublers(tickNo: Int) {
        val it = dbls.iterator()
        while (it.hasNext()) {
            val d = it.next()
            if (tickNo < d.at) continue
            if (d.phase == 0) { IdleWorld.removeExtra(d.bot); it.remove(); continue }      // nobody came: he logs off
            val v = core.game.world.repository.Repository.players.firstOrNull { p -> p.name == d.victim }
            if (d.phase == 1) {
                if (v != null && rnd.nextInt(100) < 45) {
                    core.api.sendMessage(v, "${d.bot.username} wishes to trade with you.")
                    v.inventory.add(Item(995, (d.pay * 2).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())); v.inventory.refresh()
                    core.api.sendMessage(v, "${d.bot.username} trades you ${d.pay * 2} gp. It worked!")
                    d.bot.sendChat("Told you! Thanks ${v.username}, off to find more people!")
                    d.phase = 2; d.at = tickNo + 20
                } else {
                    d.bot.sendChat("lol thanks for the gp!")
                    d.phase = 2; d.at = tickNo + 1          // the scam: he logs off at once
                }
                continue
            }
            if (d.phase == 2) { IdleWorld.removeExtra(d.bot); it.remove() }
        }
    }
}

/** Skilling pets: a rare find while you train a skill; the pet then follows its owner around. */
object IdlePets {
    private val rnd = Random()
    class Pet(val skill: List<Int>, val npc: Int, val name: String)
    /**
     * Every skilling pet of the game, each found at its own odds while training its skill: Beaver (Woodcutting), Rock golem (Mining),
     * Heron (Fishing), Rift guardian (Runecrafting), Giant squirrel (Agility), Tangleroot (Farming), Rocky (Thieving), Baby chinchompa (Hunter),
     * Herbi (Herblore) and the Phoenix (Firemaking). (This map has no models for some of them: a look-alike creature stands in.)
     * The other skills keep a pet of their own too, so that every skill in the menu has one.
     */
    val ALL = listOf(
        Pet(listOf(Skills.WOODCUTTING), 6808, "Beaver"), Pet(listOf(Skills.MINING), 413, "Rock golem"), Pet(listOf(Skills.FISHING), 147, "Heron"),
        Pet(listOf(Skills.RUNECRAFTING), 6793, "Rift guardian"), Pet(listOf(Skills.AGILITY), 3283, "Giant squirrel"), Pet(listOf(Skills.FARMING), 438, "Tangleroot"),
        Pet(listOf(Skills.THIEVING), 6914, "Rocky"), Pet(listOf(Skills.HUNTER), 5077, "Baby chinchompa"), Pet(listOf(Skills.HERBLORE), 6825, "Herbi"),
        Pet(listOf(Skills.FIREMAKING), 8548, "Phoenix"),
        Pet(listOf(Skills.COOKING), 761, "Kitten"), Pet(listOf(Skills.SMITHING), 6994, "Spirit kalphite"), Pet(listOf(Skills.CRAFTING), 6912, "Raven"),
        Pet(listOf(Skills.FLETCHING), 6919, "Squirrel"), Pet(listOf(Skills.PRAYER), 1475, "Bird"), Pet(listOf(Skills.MAGIC), 1620, "Cockatrice"),
        Pet(listOf(Skills.RANGE), 774, "Overgrown cat"), Pet(listOf(Skills.ATTACK, Skills.STRENGTH, Skills.DEFENCE), 6751, "Bulldog"),
        Pet(listOf(Skills.SUMMONING), 7015, "Platypus"), Pet(listOf(Skills.SLAYER), 3808, "Tortoise"), Pet(listOf(Skills.CONSTRUCTION), 6904, "Baby penguin")
    )
    private val following = HashMap<String, NPC>()
    private const val ODDS = 700            // one find per this many half-minute rolls: about every seven hours of one skill

    private fun owned(p: Player): MutableSet<Int> = (p.getAttribute("idle:pets", "") as String).split(",").mapNotNull { it.toIntOrNull() }.toMutableSet()

    fun names(p: Player): List<String> = owned(p).mapNotNull { id -> ALL.firstOrNull { it.npc == id }?.name }

    fun roll(s: IdleSession) {
        val who = s.player
        val owner = IdleBots.ownerOf(who) ?: who
        if (owner.isArtificial && System.getProperty("idlescape.petodds") == null) return
        val skill = s.task.skill.takeIf { it >= 0 } ?: return
        val pet = ALL.firstOrNull { skill in it.skill } ?: return
        val odds = if (System.getProperty("idlescape.petodds") != null) 3 else ODDS
        if (rnd.nextInt(odds) != 0) return
        val have = owned(owner)
        if (pet.npc in have) return
        have.add(pet.npc)
        if (System.getProperty("idlescape.worldtest") != null) println("[Pet] ${who.username} found a ${pet.name}")
        owner.setAttribute("/save:idle:pets", have.joinToString(","))
        core.api.sendMessage(owner, "You have a funny feeling like you are being followed.")
        idleNotice(owner, "A ${pet.name} has joined you: ${who.username} found it while training ${Skills.SKILL_NAME[skill]}!")
        call(owner, pet)
    }

    /** The newest pet follows the owner. */
    fun call(owner: Player, pet: Pet) {
        following.remove(owner.name)?.clear()
        val n = NPC.create(pet.npc, owner.location)
        n.isWalks = false
        n.init()
        following[owner.name] = n
    }

    fun tick(tickNo: Int) {
        if (tickNo % 3 != 0) return
        val it = following.iterator()
        while (it.hasNext()) {
            val (name, npc) = it.next()
            val owner = core.game.world.repository.Repository.players.firstOrNull { p -> p.name == name }
            if (owner == null || !owner.isActive) { npc.clear(); it.remove(); continue }
            val d = npc.location.getDistance(owner.location)
            if (npc.location.z != owner.location.z || d > 12) npc.properties.teleportLocation = owner.location
            else if (d > 2.5 && !npc.walkingQueue.isMoving) core.game.world.map.path.Pathfinder.find(npc, owner.location).walk(npc)
        }
    }

    /** Back with their owner after a login: the newest pet comes along. */
    fun onLogin(owner: Player) {
        val last = owned(owner).lastOrNull() ?: return
        ALL.firstOrNull { it.npc == last }?.let { call(owner, it) }
    }
}
