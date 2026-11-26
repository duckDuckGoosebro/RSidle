package content.global.idle

import core.game.bots.AIPlayer
import core.game.node.entity.player.Player
import core.game.node.item.Item
import core.game.world.map.Location
import org.json.simple.JSONArray
import org.json.simple.JSONObject
import org.json.simple.parser.JSONParser
import java.io.File
import java.io.FileReader
import java.io.FileWriter
import java.util.Random

/** The diary: what each of your characters did, for how long, and what it brought home. */
object IdleDiary {
    class Entry(val who: String, val what: String, val startMs: Long, val durMs: Long, val xp: Long, val loot: Map<Int, Int>)

    private val hist = HashMap<String, ArrayList<Entry>>()
    private const val KEEP = 60

    private fun file(owner: Player) = File("data/idlebots/diary_${owner.name.lowercase().replace(Regex("[^a-z0-9_]"), "_")}.json")

    fun entries(owner: Player): ArrayList<Entry> = hist.getOrPut(owner.name) {
        val out = ArrayList<Entry>()
        try {
            val f = file(owner)
            if (f.exists()) {
                val arr = JSONParser().parse(FileReader(f)) as JSONArray
                for (o in arr) {
                    val j = o as JSONObject
                    val loot = HashMap<Int, Int>()
                    (j["loot"] as? JSONArray)?.forEach { p -> val a = p as JSONArray; loot[(a[0] as Long).toInt()] = (a[1] as Long).toInt() }
                    out.add(Entry(j["who"] as String, j["what"] as String, j["start"] as Long, j["dur"] as Long, j["xp"] as Long, loot))
                }
            }
        } catch (e: Exception) { e.printStackTrace() }
        out
    }

    /** Everything the character owns (carried, worn, banked), by item id. */
    fun snapshot(p: Player): HashMap<Int, Int> {
        val m = HashMap<Int, Int>()
        fun add(arr: Array<Item?>) { for (i in arr) if (i != null) m[i.id] = minOf(Int.MAX_VALUE.toLong(), (m[i.id] ?: 0).toLong() + i.amount).toInt() }
        add(p.inventory.toArray()); add(p.equipment.toArray()); add(IdleBots.bankFor(p).toArray())
        return m
    }

    fun record(s: IdleSession) {
        val before = s.diaryItems ?: return
        val p = s.player
        val owner = IdleBots.ownerOf(p) ?: p
        val dur = System.currentTimeMillis() - s.diaryStartMs
        if (dur < 15_000) return
        val now = snapshot(p)
        val loot = HashMap<Int, Int>()
        for ((id, n) in now) { val d = n - (before[id] ?: 0); if (d > 0 && id != 995) loot[id] = d }
        val coins = (now[995] ?: 0) - (before[995] ?: 0)
        if (coins > 0) loot[995] = coins
        val xp = IdleEngine.totalXpOf(p) - s.diaryXp0
        val name = s.auto?.let { "${it.group}: ${s.task.name}" } ?: "${s.task.group}: ${s.task.name}"
        val list = entries(owner)
        list.add(0, Entry(p.username, name, s.diaryStartMs, dur, xp, loot))
        while (list.size > KEEP) list.removeAt(list.size - 1)
        save(owner)
    }

    private fun save(owner: Player) {
        try {
            val arr = JSONArray()
            for (e in entries(owner)) arr.add(JSONObject().also { j ->
                j["who"] = e.who; j["what"] = e.what; j["start"] = e.startMs; j["dur"] = e.durMs; j["xp"] = e.xp
                j["loot"] = JSONArray().also { a -> e.loot.forEach { (k, v) -> a.add(JSONArray().also { it.add(k.toLong()); it.add(v.toLong()) }) } }
            })
            val f = file(owner); f.parentFile.mkdirs()
            FileWriter(f).use { it.write(arr.toJSONString()) }
        } catch (e: Exception) { e.printStackTrace() }
    }

    fun duration(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "${s / 3600}h ${(s % 3600) / 60}m" else if (s >= 60) "${s / 60}m ${s % 60}s" else "${s}s"
    }
}

/**
 * The living world: other characters that run on their own. They are "hired" bots of a hidden owner, so they train skills,
 * do quests and keep their levels whether the toggle is on or off. They also talk (a big sheet of conversations),
 * a few stand about at the banks, and a few shout dice offers at the Grand Exchange.
 */
object IdleWorld {
    private val rnd = Random()
    private val trace = System.getProperty("idlescape.worldtest") != null
    private fun say(p: Player, text: String) { if (trace) println("[Chat] ${p.username}: $text"); p.sendChat(text) }
    private val settingsFile = File("data/idlebots/world_npcs.json")
    var count = 0; var enabled = false; var chat = true; var standers = false; var gamblers = false
    var events = true; var cult = false; var massacre = true          // events: dice bots, the market, the Order of the Cabbage
    private var owner: AIPlayer? = null
    private var started = false
    private var teleportersDone = false
    private var tickNo = 0
    private val nextChange = HashMap<String, Int>()
    private val extra = ArrayList<AIPlayer>()            // bank standers and gamblers
    private val extraKind = HashMap<String, String>()
    private val nextShout = HashMap<String, Int>()

    private class Conv(val a: Player, val b: Player, val lines: List<String>) { var idx = 0; var next = 0 }
    private val convs = ArrayList<Conv>()
    private val busy = HashSet<String>()

    private class Sheet(val pair: List<List<String>>, val solo: List<List<String>>, val shout: List<List<String>>, val gamble: List<List<String>>, val first: List<String>, val last: List<String>)
    private val sheet: Sheet? by lazy {
        try {
            val root = JSONParser().parse(FileReader(core.ServerConstants.CONFIG_PATH + "idle_chat.json")) as JSONObject
            val all = (root["conversations"] as JSONArray).map { c -> c as JSONObject; (c["k"] as String) to (c["l"] as JSONArray).map { it as String } }
            fun of(k: String) = all.filter { it.first == k }.map { it.second }
            Sheet(of("pair"), of("solo"), of("shout"), of("gamble"),
                (root["names_first"] as JSONArray).map { it as String }, (root["names_last"] as JSONArray).map { it as String })
        } catch (e: Exception) { println("[World] no chat sheet: $e"); null }
    }

    private fun load() {
        try {
            if (!settingsFile.exists()) return
            val j = JSONParser().parse(FileReader(settingsFile)) as JSONObject
            count = (j["count"] as? Long)?.toInt() ?: 0; enabled = j["enabled"] as? Boolean ?: false
            chat = j["chat"] as? Boolean ?: true; standers = j["standers"] as? Boolean ?: false; gamblers = j["gamblers"] as? Boolean ?: false
            events = j["events"] as? Boolean ?: true; cult = j["cult"] as? Boolean ?: false; massacre = j["massacre"] as? Boolean ?: true
        } catch (e: Exception) { e.printStackTrace() }
    }

    private fun saveSettings() {
        try {
            val j = JSONObject(); j["count"] = count.toLong(); j["enabled"] = enabled; j["chat"] = chat; j["standers"] = standers; j["gamblers"] = gamblers; j["events"] = events; j["cult"] = cult; j["massacre"] = massacre
            settingsFile.parentFile.mkdirs(); FileWriter(settingsFile).use { it.write(j.toJSONString()) }
        } catch (e: Exception) { e.printStackTrace() }
    }

    private fun ensureOwner(): AIPlayer {
        owner?.let { return it }
        val o = AIPlayer.createNamed("World Folk", IdleBots.SPAWN)
        IdleTestKit.fillBank(o)       // the folk have plenty of supplies: they are the background of the world
        owner = o
        return o
    }

    // ---- control ----
    fun apply() {
        saveSettings()
        val o = ensureOwner()
        val live = IdleBots.partyOrNull(o)
        if (enabled && count > 0) {
            if (live == null) IdleBots.onLogin(o)
            val pt = IdleBots.party(o)
            fill(o, pt, 12)          // the first batch appears at once; the tick keeps adding more until the number is reached
            while (pt.recs.size > count) IdleBots.dismiss(o, pt.recs.size - 1)
        } else if (live != null) IdleBots.onLogout(o)       // turned off: they keep their skills, quests and gear in the save
        if (!enabled || !standers) removeExtras("stander")
        if (!enabled || !gamblers || !events) removeExtras("gambler")
        IdleCult.set(events && cult)
        if (enabled && standers && extra.none { extraKind[it.name] == "stander" }) spawnStanders()
        if (enabled && gamblers && events && extra.none { extraKind[it.name] == "gambler" }) spawnGamblers()
    }

    private fun fill(o: AIPlayer, pt: IdleBots.Party, max: Int) {
        var n = 0
        while (pt.recs.size < count && n++ < max) {
            if (IdleBots.hire(o, newName(pt)) != null) break
            pt.recs.lastOrNull()?.let { r -> pt.live[r]?.let { spread(it) } }
        }
    }

    /** Folk are not born in one place: each starts at a random spot where something is going on (a bank, a tree, a mine, a monster...). */
    private val spots: List<Location> by lazy {
        IdleCatalog.tasks.filter { (it.category == IdleCategory.SKILLING || it.category == IdleCategory.COMBAT) && it.autoGroup == null }
            .flatMap { it.hubs }.filter { it.z == 0 && it.y < 4000 && it !in IdleHubs.blocked }.distinct() + IdleHubs.banks.filter { it.z == 0 }
    }

    private fun spread(b: Player) {
        val l = spots.randomOrNull() ?: return
        b.properties.teleportLocation = Location(l.x + rnd.nextInt(7) - 3, l.y + rnd.nextInt(7) - 3, 0)
    }

    private val EMOTES = intArrayOf(855, 856, 857, 858, 859, 860, 861, 862, 863, 864, 865, 866)
    private val lastGreet = HashMap<String, Int>()

    /** Folk that are not busy with a task are alive anyway: they stroll, wave, walk over to somebody, or go and say hello to a player. */
    private fun potter(b: Player) {
        val r = rnd.nextInt(100)
        try {
            when {
                r < 15 -> { if (rnd.nextInt(100) < 40) say(b, STAND[rnd.nextInt(STAND.size)]) }      // just standing around
                r < 40 -> { val l = Location(b.location.x + rnd.nextInt(17) - 8, b.location.y + rnd.nextInt(17) - 8, b.location.z); core.game.world.map.path.Pathfinder.find(b, l).walk(b) }
                r < 60 -> b.animate(core.game.world.update.flag.context.Animation.create(EMOTES[rnd.nextInt(EMOTES.size)]))
                r < 80 -> {      // go and talk to another one
                    val mates = friends[b.name]
                    val other = (if (mates != null && rnd.nextInt(100) < 60) pool().filter { it.name in mates && it.isActive && it.location.z == b.location.z && it.location.getDistance(b.location) in 3.0..80.0 }.randomOrNull() else null)
                        ?: pool().filter { it !== b && it.isActive && it.location.z == b.location.z && it.location.getDistance(b.location) in 3.0..40.0 }.randomOrNull()
                    if (other != null) core.game.world.map.path.Pathfinder.find(b, other.location).walk(b)
                }
                else -> {        // go and say hello to a real player
                    val pl = core.game.world.repository.Repository.players.filter { it.isActive && !it.isArtificial && it.location.z == b.location.z && it.location.getDistance(b.location) < 60.0 }.randomOrNull()
                    if (pl != null) core.game.world.map.path.Pathfinder.find(b, pl.location).walk(b)
                }
            }
        } catch (e: Exception) { }
    }

    private val HELLOS = listOf("Hello {p}!", "Hi {p}, nice day for {task}.", "Hey {p}! Been out here long?", "Oh, hello {p}. I'm just doing some {skill}.", "{p}! Haven't seen you around.",
        "Good to see you, {p}. Do you need anything?", "Hello there {p}, are you training {skill} too?", "Well met, {p}!", "{p}, have you tried {item}? I can't get enough of them.", "Hi {p}! Fancy a chat?")

    /** Folk near a real player talk to them. */
    private fun greetPlayers() {
        val real = core.game.world.repository.Repository.players.filter { it.isActive && !it.isArtificial }
        if (real.isEmpty()) return
        for (b in pool()) {
            if (!b.isActive || b.name in busy) continue
            val pl = real.firstOrNull { it.location.z == b.location.z && it.location.getDistance(b.location) < 8.0 } ?: continue
            val key = b.name + "|" + pl.name
            if (tickNo - (lastGreet[key] ?: -10000) < 600 || rnd.nextInt(100) >= 30) continue
            lastGreet[key] = tickNo
            b.faceLocation(pl.location)
            say(b, fmt(HELLOS[rnd.nextInt(HELLOS.size)], b, b).replace("{p}", pl.username))
        }
    }

    private fun newName(pt: IdleBots.Party): String {
        val sh = sheet
        repeat(40) {
            val n = if (sh != null) sh.first[rnd.nextInt(sh.first.size)] + " " + sh.last[rnd.nextInt(sh.last.size)] else "Folk" + rnd.nextInt(9999)
            val name = if (n.length <= 12) n else n.replace(" ", "").take(12)
            if (pt.recs.none { it.name.equals(name, true) } && extra.none { it.username.equals(name, true) }) return name
        }
        return "Folk" + rnd.nextInt(99999)
    }

    fun createExtra(name: String, loc: Location, kind: String): AIPlayer {
        val b = AIPlayer.createNamed(name, loc)
        b.setAttribute("tutorial:complete", true)
        b.appearance.sync()
        extra.add(b); extraKind[b.name] = kind; nextShout[b.name] = tickNo + 20 + rnd.nextInt(80)
        return b
    }

    fun kindOf(p: Player) = extraKind[p.name]
    fun markSeller(p: Player, on: Boolean) { if (on) { extraKind[p.name] = "seller"; nextShout[p.name] = tickNo + 10 } else { extraKind.remove(p.name); nextChange.remove(p.name) } }
    fun extrasOf(kind: String) = extra.filter { extraKind[it.name] == kind }
    fun removeExtra(b: AIPlayer) { convs.removeAll { it.a === b || it.b === b }; busy.remove(b.name); extraKind.remove(b.name); AIPlayer.deregister(b.uid); extra.remove(b) }
    fun tickNumber() = tickNo

    private fun spawnStanders() {
        val banks = IdleHubs.banks.filter { it.z == 0 }.distinct().take(14)
        var k = 0
        for (b in banks) repeat(2) {
            val sh = sheet
            val name = if (sh != null) sh.first[rnd.nextInt(sh.first.size)] + " " + sh.last[rnd.nextInt(sh.last.size)] else "Stander${k}"
            createExtra(if (name.length <= 12) name else name.replace(" ", "").take(12), Location(b.x + 1 + rnd.nextInt(2), b.y + rnd.nextInt(3) - 1, 0), "stander")
            k++
        }
    }

    private val honest = setOf("Dice Lord", "Flower Fred", "Hot Roller", "Bet Boss")
    private fun spawnGamblers() {
        val names = listOf("Dice Lord", "Double Dan", "Flower Fred", "Hot Roller", "Trusty Tim", "Bet Boss")
        for ((i, n) in names.withIndex()) createExtra(n, Location(IdleGE.LOCATION.x - 3 + i * 2, IdleGE.LOCATION.y + 2 + (i % 2), 0), "gambler")
    }

    /** "Trade with" a gambling bot (idle mode off, so you can walk up to one): place a bet. */
    fun onTrade(player: Player, node: Player): Boolean {
        if (extraKind[node.name] == "eric") { node.sendChat("Welcome! Pouches, charms and shards, all for the summoner."); core.game.shops.Shops.openId(player, 9100); return true }
        if (extraKind[node.name] == "seller") { IdleMarket.trade(player, node); return true }
        if (extraKind[node.name] == "doubler") { IdleMarket.doubler(player, node); return true }
        if (extraKind[node.name] != "gambler") return false
        val scam = node.username !in honest
        core.api.sendDialogueOptions(player, "${node.username}: dice 55x2 - roll over 55 and you double your bet", "Bet 1,000 gp", "Bet 10,000 gp", "Bet 100,000 gp", "Bet 1,000,000 gp", "Never mind")
        core.api.addDialogueAction(player) { pl, button ->
            val bet = when (button - 2) { 0 -> 1_000; 1 -> 10_000; 2 -> 100_000; 3 -> 1_000_000; else -> 0 }
            if (bet == 0) return@addDialogueAction
            pl.interfaceManager.closeChatbox()
            if (pl.inventory.getAmount(995) < bet) { core.api.sendMessage(pl, "You don't have ${bet} gp on you for that bet."); return@addDialogueAction }
            pl.inventory.remove(Item(995, bet))
            val roll = 1 + rnd.nextInt(100)
            // an honest host pays 55x2 fairly; a "doubler" takes the bet and the roll never goes your way
            val win = !scam && roll > 55
            if (win) { pl.inventory.add(Item(995, bet * 2)); node.sendChat("Rolled $roll! ${pl.username} wins ${bet * 2} gp!") }
            else node.sendChat(if (scam) "Thanks for the gp ${pl.username}, trade again to double up!" else "Rolled $roll. House wins, ${pl.username}!")
            pl.inventory.refresh()
            core.api.sendMessage(pl, if (win) "You rolled $roll and won ${bet} gp!" else "You rolled $roll and lost $bet gp.")
        }
        return true
    }

    private fun removeExtras(kind: String) {
        for (b in extra.filter { extraKind[it.name] == kind }) { convs.removeAll { it.a === b || it.b === b }; busy.remove(b.name); extraKind.remove(b.name); AIPlayer.deregister(b.uid); extra.remove(b) }
    }

    // ---- the menu ----
    fun live(): List<Player> {
        val o = owner ?: return emptyList()
        val pt = IdleBots.partyOrNull(o) ?: return emptyList()
        return pt.recs.mapNotNull { pt.live[it] }
    }

    fun menuAction(id: Int) {
        when (id) {
            1 -> { enabled = !enabled; if (enabled && count == 0) count = 25 }
            3 -> chat = !chat
            4 -> standers = !standers
            5 -> gamblers = !gamblers
            20 -> events = !events
            21 -> cult = !cult
            22 -> massacre = !massacre
            6 -> count = minOf(800, count + 1); 7 -> count = maxOf(0, count - 1)
            8 -> count = minOf(800, count + 10); 9 -> count = maxOf(0, count - 10)
            in 10..18 -> count = intArrayOf(0, 10, 25, 50, 100, 200, 300, 500, 800)[id - 10]
        }
        if (id in 6..18 && count > 0) enabled = true
        if (id == 21 && cult) events = true
        if (count == 0) enabled = false
        apply()
    }

    // ---- every game tick ----
    fun tick() {
        tickNo++
        IdlePets.tick(tickNo)
        if (!teleportersDone && tickNo > 120 && System.getProperty("idlescape.autotest") == null && System.getProperty("idlescape.pathtest") == null) { teleportersDone = true; IdleTeleporters.spawnAll() }
        if (!started) {
            if (tickNo < 100 || (System.getProperty("idlescape.autotest") != null && System.getProperty("idlescape.worldtest") == null && System.getProperty("idlescape.lagtest") == null) || System.getProperty("idlescape.pathtest") != null) return
            started = true; load()
            if (trace) { count = 12; enabled = true; chat = true; standers = true; gamblers = true }
            if (enabled) apply() else IdleCult.set(events && cult)
            return
        }
        if (events) IdleCult.tick(tickNo)
        IdleProgress.tick(tickNo)
        if (enabled && count > 0) { val o = owner; val pt = o?.let { IdleBots.partyOrNull(it) }; if (o != null && pt != null && pt.recs.size < count) fill(o, pt, 6) }
        if (!enabled) return
        if (trace && tickNo % 400 == 0) for (b in live().take(4)) IdleEngine.stop(b, null)     // test: so the diary has entries
        if (tickNo % 50 == 0) schedule()
        if (events) IdleMarket.tick(tickNo)
        if (events && massacre) IdleMassacre.tick(tickNo)
        if (chat && sheet != null) {
            if (tickNo % 8 == 0) advanceChats()
            if (tickNo % 40 == 0) startChats()
            if (tickNo % 10 == 0) shouts()
            if (tickNo % 15 == 0) greetPlayers()
            if (tickNo % 20 == 0) memeShouts()
        }
    }

    private fun schedule() {
        val skilling = IdleCatalog.tasks.filter { it.autoGroup != null && it.category == IdleCategory.SKILLING }
        val combat = IdleCatalog.tasks.filter { it.autoGroup != null && it.category == IdleCategory.COMBAT }
        val quests = IdleQuests.entries().map { it.first }
        for (b in live()) {
            if (extraKind[b.name] == "seller") continue
            val due = nextChange[b.name] ?: 0
            val act = IdleEngine.active(b)
            if (act == null && tickNo < due) { if (rnd.nextInt(100) < 45) potter(b); continue }       // resting: strolling about
            if (act != null && tickNo < due) continue
            val r = rnd.nextInt(100)
            val t: IdleTask? = when {
                r < 10 -> IdleCatalog.tasks.firstOrNull { it.autoGroup == "Firemaking" }       // a fire somewhere: from the Varrock bank, away, and lit
                r < 45 -> skilling.randomOrNull()
                r < 75 -> combat.randomOrNull()
                r < 90 -> {
                    val q = quests.firstOrNull { b.questRepository.getStage(it) < 100 && (it != content.data.Quests.DRAGON_SLAYER || b.questRepository.points >= 32) }
                    q?.let { qq -> IdleCatalog.tasks.firstOrNull { it.quest == qq } }
                }
                else -> null
            }
            if (t == null) { IdleEngine.stop(b, null); nextChange[b.name] = tickNo + 300 + rnd.nextInt(600); potter(b); continue }
            IdleEngine.start(b, t, if (t.quest != null) 0 else -1, quiet = true)
            nextChange[b.name] = tickNo + (if (t.quest != null) 6000 else 1000 + rnd.nextInt(1500))
            if (IdleEngine.active(b) == null) nextChange[b.name] = tickNo + 100
        }
    }


    // ---- early RuneScape humour: spam, scams, noobs, party hats and "buying gf" ----
    private val BUY_GF = listOf("buying gf", "BUYING GF 10K", "buying gf pls trade", "buying gf!!!", "wtb gf pm me", "Buying gf 5k each", "buying gf lol", "anyone selling gf?", "BUYING GF 2k EACH", "buying gf and rune scim",
        "who has gf for sale", "GF GF GF buying", "buying gf will pay in cabbages", "buying gf trade me", "buying gf, selling my sanity", "BUYING GF!!! 15k", "buying gf lvl 3 skiller here", "buying gf, no scammers pls")
    private val HUMOR_SOLO = listOf(
        "selling rune scimitar 15k", "wts d scim, pm me", "anyone want to trade", "noob", "lol", "u r a noob lol", "wheres the wilderness", "is this the wilderness?", "dont go in the wilderness lol",
        "free party hat if you click my link (not a scam)", "trade me and I double your money", "plz can i have free stuff", "can i have 10k plz, im poor", "d scimitar pl0x", "rwt is bad dont do it",
        "mod mark is watching you", "mod ash banned me for nothing", "who wants a lvl 3 skiller", "i just got 99 fishing! (it was 9)", "i lost my party hat in the wilderness", "my mum made me log off",
        "the cow killed me", "tin and copper, tin and copper", "this oak tree is rigged", "dont click that link", "what is the highest level cape", "is the chicken coop f2p?", "i found a bug! (it was a spider)",
        "wizard tower runes please", "hey can u tell me where lumbridge is", "plz lend me ur rune pick", "im a mage (lvl 3)", "do u know jagex's phone number", "free runes at varrock (not a trap)",
        "lol the lumbridge guide knows nothing", "anyone want to duel? i have 10 gp", "i used to be a noob, now im a bigger noob", "drop party! (i have 1 bronze dagger)", "which one is the cabbage god",
        "should i train range or magic? (i have 0 gp)", "can i borrow an axe", "i just walked from lumbridge to varrock, it took 4 hours", "hello i am a real player", "somebody tell the hill giants im sorry",
        "wait is combat level 126 possible?", "who has a pet rock", "ive been standing here for 20 minutes lol", "ctrl+alt+delete cures lag", "my wizard hat itches", "why is everybody chopping trees",
        "why is that guy doing the dance", "this is the best game ever (lvl 3)", "got a cabbage from the wizard's tower, no idea why", "falador is the best city", "ive seen a goblin with a cold",
        "drop trade is a thing, learn it", "hey r u the guy who killed my bot", "banking at the right time cures all problems", "ur mom", "kek", "xD", "rofl", "omg", "pwned", "o7")
    private val HUMOR_PAIR = listOf(
        listOf("hey {a}, u got a party hat?", "no lol i have 3 gp", "same lol"),
        listOf("{a}, buying gf?", "buying gf yes 10k", "thx, ill be right back (i wont)"),
        listOf("did u see that guy in the wilderness?", "the one that killed me?", "yeah him"),
        listOf("{a}, wanna trade?", "sure whats ur offer", "1 bronze dagger for ur account", "no"),
        listOf("is that a mod?", "no its just a guy in a crown", "mod crown, mod crown!"),
        listOf("u r a noob {a}", "no u", "no u 2", "ok we are both noobs"),
        listOf("i just got 99 {skill}", "thats a lie u are lvl {level}", "lol maybe"),
        listOf("{a}, have u tried the wishing well?", "i threw my pickaxe in", "why", "i wanted to see what would happen"),
        listOf("trade me {a}, i double ur money", "i know this one", "ok lol"),
        listOf("{a} how do i get to varrock", "walk east", "i did, i ended up in a cow field", "that is east"),
        listOf("wait {a}, what does this button do", "dont press it", "oh no", "o7"),
        listOf("my mum says i have to log off", "again?", "she says dinner is ready", "tell her dinner can wait, i have {item}"),
        listOf("do u know the cabbage cult?", "the order of the cabbage? yes", "kah bah gee!", "kah bah gee!"),
        listOf("{a}, how much is a rune scimitar?", "15k", "i have 2k", "work harder"),
        listOf("lol i just got scammed", "how", "trade me and i double ur money", "{a} that is what a scam is"))
    private val FRIEND_PAIR = listOf(
        listOf("hey {a}! best mate!", "{a}! long time no see!", "wanna go train {skill} together?", "always, lets go"),
        listOf("{a}, ive got something for u", "oh? what is it", "a bronze dagger", "u shouldnt have lol"),
        listOf("remember when we got lost in the wilderness?", "dont remind me", "we were lvl 3", "and we died to a rat"),
        listOf("{a}, put me on ur friends list!", "i already did", "ur on mine too", "were officially best friends"))
    private val STAND = listOf("just standing here lol", "afk", "brb", "im waiting for someone", "standing around is a skill too", "anyone want to chat?", "this is a good spot to stand", "waiting for my friend", "nothing to do lol")

    private val friends = HashMap<String, MutableSet<String>>()
    private val buyers = HashSet<String>()
    private val nextMeme = HashMap<String, Int>()

/** The living NPCs earn extra experience (see world.idle_folk_xp); everybody else earns the normal amount. */
    @JvmStatic fun folkXp(e: core.game.node.entity.Entity): Double {
        val p = e as? Player ?: return 1.0
        if (!p.isArtificial) return 1.0
        val o = owner ?: return 1.0
        return if (IdleBots.ownerOf(p) === o) core.ServerConstants.IDLE_FOLK_XP else 1.0
    }

    fun ownerPlayer(): Player? = owner

    fun friendsOf(p: Player): List<String> = friends[p.name]?.toList() ?: emptyList()

    private fun befriend(a: Player, b: Player) {
        friends.getOrPut(a.name) { HashSet() }.add(b.name); friends.getOrPut(b.name) { HashSet() }.add(a.name)
    }

    /** About one in eight of the folk spends the day trying to buy "gf". */
    private fun memeShouts() {
        for (b in live()) {
            if (!b.isActive) continue
            if (b.name !in buyers) { if (nextMeme[b.name] == null && rnd.nextInt(100) < 12) buyers.add(b.name); nextMeme[b.name] = 0 }
            if (b.name !in buyers || tickNo < (nextMeme[b.name] ?: 0)) continue
            say(b, BUY_GF[rnd.nextInt(BUY_GF.size)])
            nextMeme[b.name] = tickNo + 40 + rnd.nextInt(120)
        }
    }
    // ---- talk ----
    private val items = listOf("logs", "oak logs", "lobsters", "coal", "iron ore", "bronze bars", "arrows", "raw trout", "cowhides", "bones", "shrimps", "pies", "air runes", "feathers", "willow logs")

    private fun pool(): List<Player> = live() + extra.filter { extraKind[it.name] != "gambler" }

    private fun fmt(line: String, speaker: Player, other: Player): String {
        val s = IdleEngine.active(speaker)
        val task = (s?.task?.name ?: "waiting around").lowercase()
        val skill = (s?.auto?.group ?: s?.task?.group ?: "my skills").removePrefix("Melee - ").lowercase()
        val lv = s?.task?.skill?.takeIf { it >= 0 }?.let { speaker.skills.getStaticLevel(it) } ?: speaker.properties.currentCombatLevel
        val place = placeDesc(speaker.location).replace(Regex("^(near|in|out in the wilds around|around) "), "")
        return line.replace("{a}", other.username).replace("{b}", other.username).replace("{task}", task).replace("{skill}", skill)
            .replace("{place}", place).replace("{level}", lv.toString()).replace("{item}", items[rnd.nextInt(items.size)])
    }

    private fun startChats() {
        val sh = sheet ?: return
        val all = pool().filter { it.isActive && it.name !in busy }.shuffled(rnd)
        var started = 0
        for (a in all) {
            if (started >= 1 + all.size / 12) break
            if (a.name in busy) continue
            val near = all.filter { it !== a && it.name !in busy && it.location.z == a.location.z && it.location.getDistance(a.location) <= 7.0 }
            val b = near.firstOrNull { friends[a.name]?.contains(it.name) == true } ?: near.firstOrNull()
            if (b != null && sh.pair.isNotEmpty() && rnd.nextInt(100) < 70) {
                val isFriends = friends[a.name]?.contains(b.name) == true
                val lines = when { isFriends && rnd.nextInt(100) < 60 -> FRIEND_PAIR[rnd.nextInt(FRIEND_PAIR.size)]; rnd.nextInt(100) < 40 -> HUMOR_PAIR[rnd.nextInt(HUMOR_PAIR.size)]; else -> sh.pair[rnd.nextInt(sh.pair.size)] }
                if (!isFriends && rnd.nextInt(100) < 30) befriend(a, b)          // they hit it off
                val c = Conv(a, b, lines); c.next = tickNo
                convs.add(c); busy.add(a.name); busy.add(b.name); started++
            } else if (rnd.nextInt(100) < 14 && sh.solo.isNotEmpty()) {
                val line = when { rnd.nextInt(100) < 45 -> HUMOR_SOLO[rnd.nextInt(HUMOR_SOLO.size)]; rnd.nextInt(100) < 15 -> STAND[rnd.nextInt(STAND.size)]; else -> sh.solo[rnd.nextInt(sh.solo.size)][0] }
                say(a, fmt(line, a, a)); started++
            }
        }
    }

    private fun advanceChats() {
        val it = convs.iterator()
        while (it.hasNext()) {
            val c = it.next()
            if (!c.a.isActive || !c.b.isActive || c.a.location.getDistance(c.b.location) > 12.0) { busy.remove(c.a.name); busy.remove(c.b.name); it.remove(); continue }
            if (tickNo < c.next) continue
            val speaker = if (c.idx % 2 == 0) c.a else c.b
            val other = if (speaker === c.a) c.b else c.a
            say(speaker, fmt(c.lines[c.idx], speaker, other))
            c.idx++
            c.next = tickNo + 7 + rnd.nextInt(8)
            if (c.idx >= c.lines.size) { busy.remove(c.a.name); busy.remove(c.b.name); it.remove() }
        }
    }

    private fun shouts() {
        val sh = sheet ?: return
        for (b in extra + live().filter { extraKind[it.name] == "seller" }) {
            if (tickNo < (nextShout[b.name] ?: 0)) continue
            val kind = extraKind[b.name] ?: continue
            if (kind == "seller") IdleMarket.shout(b)?.let { say(b, it) }
            else if (kind == "gambler" && sh.gamble.isNotEmpty()) say(b, fmt(sh.gamble[rnd.nextInt(sh.gamble.size)][0], b, b))
            else if (kind == "stander" && b.name !in busy && sh.shout.isNotEmpty() && rnd.nextInt(100) < 40) say(b, fmt(sh.shout[rnd.nextInt(sh.shout.size)][0], b, b))
            nextShout[b.name] = tickNo + (if (kind == "gambler" || kind == "seller") 25 + rnd.nextInt(60) else 60 + rnd.nextInt(200))
        }
    }
}
