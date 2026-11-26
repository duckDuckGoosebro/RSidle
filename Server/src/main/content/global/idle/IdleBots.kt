package content.global.idle

import core.api.LoginListener
import core.api.LogoutListener
import core.api.TickListener
import core.game.bots.AIPlayer
import core.game.container.Container
import core.game.node.entity.player.Player
import core.game.node.entity.skill.Skills
import core.game.node.item.Item
import core.game.world.map.Location
import org.json.simple.JSONArray
import org.json.simple.JSONObject
import org.json.simple.parser.JSONParser
import java.io.File
import java.io.FileReader
import java.io.FileWriter
import java.util.concurrent.ConcurrentHashMap

/**
 * Hired bots: real, visible players that go on idle adventures for you.
 *  - Up to [MAX_BOTS]; the first costs 10,000 gp and every extra one costs 60% more.
 *  - You name each one when you hire it (and can rename it).
 *  - They share YOUR bank (all banks are linked) and your tools; they gain their own levels.
 *  - The Bots tab shows what each is doing and how far away it is; selecting one makes the Skilling /
 *    Combat / Money / Shops / Travel tabs control that bot instead of you.
 */
object IdleBots {
    const val MAX_BOTS = 800
    private const val BASE_COST = 10_000
    val SPAWN = Location(3092, 3243, 0)

    class Rec(var name: String, var taskKey: String = "", var hub: Int = 0, val xp: DoubleArray = DoubleArray(24) { if (it == Skills.HITPOINTS) 1154.0 else 0.0 }) {
        /** Quest progress (quest enum name -> stage), what is carried and what is worn: bots keep these between sessions. */
        val quests = HashMap<String, Int>()
        val inv = ArrayList<IntArray>()
        val worn = ArrayList<IntArray>()
        /** Dragon Slayer's own flags (ship bought, repaired, Ned hired, secret door known, planks, magic door items). */
        val ds = HashMap<String, Int>()
    }

    class Party(val owner: Player) {
        val recs = ArrayList<Rec>()
        val live = HashMap<Rec, AIPlayer>()
        /** -1 = you, otherwise index into [recs]. */
        var selected = -1
        /** While a bot is selected the screen follows it; your own character waits, hidden, and resumes afterwards. */
        var spectating = false
        var home: Location? = null
        var pausedTask: IdleTask? = null
        var pausedHub = 0
        /** Bank contents to hand to the owner at the first login (for parties built by a test run with a stand-in owner). */
        var bankSeed: List<IntArray>? = null
    }

    private val parties = ConcurrentHashMap<String, Party>()
    private val botOwner = ConcurrentHashMap<String, Player>()

    /** 10,000 gp for the first bot, +60% for each further one, never more than 2,000,000 gp (and no number overflow). */
    fun cost(owned: Int): Int = minOf(2_000_000.0, Math.round(BASE_COST * Math.pow(1.6, minOf(owned, 30).toDouble()) / 100.0) * 100.0).toInt()

    fun party(owner: Player): Party = parties.getOrPut(owner.name) { Party(owner).also { load(it) } }
    fun partyOrNull(owner: Player): Party? = parties[owner.name]

    fun isBot(p: Player) = botOwner.containsKey(p.name)
    fun ownerOf(p: Player): Player? = botOwner[p.name]
    fun bankFor(p: Player): Container = ownerOf(p)?.bank ?: p.bank

    /** The character the idle tabs currently control. */
    fun target(owner: Player): Player {
        val pt = partyOrNull(owner) ?: return owner
        if (pt.selected < 0 || pt.selected >= pt.recs.size) return owner
        return pt.live[pt.recs[pt.selected]] ?: owner
    }

    /** Who should be shown live status for this character? Its owner, when it is the selected one. */
    fun viewerFor(p: Player): Player? {
        val owner = ownerOf(p) ?: return p
        return if (target(owner) === p) owner else null
    }

    // ---- persistence ----
    fun partyFile(owner: Player) = file(owner)

    private fun file(owner: Player) = File("data/idlebots/${owner.name.lowercase().replace(Regex("[^a-z0-9_]"), "_")}.json")

    private fun load(pt: Party) {
        try {
            val f = file(pt.owner)
            if (!f.exists()) return
            val root = JSONParser().parse(FileReader(f)) as JSONObject
            for (o in root["bots"] as JSONArray) {
                val j = o as JSONObject
                val r = Rec(j["name"].toString(), j["task"]?.toString() ?: "", (j["hub"] as? Long)?.toInt() ?: 0)
                val xp = j["xp"] as? JSONArray
                if (xp != null) for (i in 0 until minOf(24, xp.size)) r.xp[i] = xp[i].toString().toDouble()
                (j["quests"] as? JSONObject)?.forEach { (k, v) -> r.quests[k.toString()] = v.toString().toInt() }
                fun pairs(key: String, into: ArrayList<IntArray>) { (j[key] as? JSONArray)?.forEach { e -> val a = e as JSONArray; into.add(intArrayOf(a[0].toString().toInt(), a[1].toString().toInt())) } }
                pairs("inv", r.inv); pairs("worn", r.worn)
                (j["ds"] as? JSONObject)?.forEach { (k, v) -> r.ds[k.toString()] = v.toString().toInt() }
                pt.recs.add(r)
            }
            (root["bank"] as? JSONArray)?.let { b -> pt.bankSeed = b.map { e -> val a = e as JSONArray; intArrayOf(a[0].toString().toInt(), a[1].toString().toInt()) } }
        } catch (e: Exception) { e.printStackTrace() }
    }

    private fun pairsOf(c: core.game.container.Container): List<IntArray> =
        c.toArray().filterNotNull().map { intArrayOf(it.id, it.amount) }

    private fun capture(r: Rec, b: Player) {
        for (i in 0 until 24) r.xp[i] = b.skills.getExperience(i)
        r.quests.clear()
        for (q in content.data.Quests.values()) { val st = try { b.questRepository.getStage(q) } catch (e: Exception) { 0 }; if (st > 0) r.quests[q.name] = st }
        r.inv.clear(); r.inv.addAll(pairsOf(b.inventory))
        r.worn.clear(); r.worn.addAll(pairsOf(b.equipment))
        try {
            val qd = b.savedData.questData
            r.ds.clear()
            for (k in listOf("ship", "repaired", "ned", "memorized")) if (qd.getDragonSlayerAttribute(k)) r.ds[k] = 1
            r.ds["planks"] = qd.dragonSlayerPlanks
            for (k in listOf("lobster", "bowl", "silk", "wizard")) if (qd.getDragonSlayerItem(k)) r.ds["item:$k"] = 1
        } catch (e: Exception) { }
    }

    /** [asName]: save under another owner name (a test run with a stand-in owner hands its party to the real account). */
    fun save(pt: Party, asName: String? = null) {
        try {
            pt.live.forEach { (r, b) -> capture(r, b) }
            val root = JSONObject()
            root["bots"] = JSONArray().also { arr ->
                for (r in pt.recs) arr.add(JSONObject().also { j ->
                    j["name"] = r.name; j["task"] = r.taskKey; j["hub"] = r.hub
                    j["xp"] = JSONArray().also { a -> r.xp.forEach { a.add(it) } }
                    j["quests"] = JSONObject().also { q -> r.quests.forEach { (k, v) -> q[k] = v } }
                    j["inv"] = JSONArray().also { a -> r.inv.forEach { p -> a.add(JSONArray().also { it.add(p[0]); it.add(p[1]) }) } }
                    j["worn"] = JSONArray().also { a -> r.worn.forEach { p -> a.add(JSONArray().also { it.add(p[0]); it.add(p[1]) }) } }
                    j["ds"] = JSONObject().also { d -> r.ds.forEach { (k, v) -> d[k] = v } }
                })
            }
            if (asName != null || pt.bankSeed != null) {
                val bank = if (asName != null) pairsOf(pt.owner.bank) else pt.bankSeed!!
                root["bank"] = JSONArray().also { a -> bank.forEach { p -> a.add(JSONArray().also { it.add(p[0]); it.add(p[1]) }) } }
            }
            val f = if (asName != null) File("data/idlebots/${asName.lowercase().replace(Regex("[^a-z0-9_]"), "_")}.json") else file(pt.owner)
            f.parentFile.mkdirs()
            FileWriter(f).use { it.write(root.toJSONString()) }
        } catch (e: Exception) { e.printStackTrace() }
    }

    // ---- spawning ----
    private fun applyXp(b: AIPlayer, r: Rec) {
        try {
            val f = Skills::class.java.getDeclaredField("experience"); f.isAccessible = true
            val arr = f.get(b.skills) as DoubleArray
            for (i in 0 until 24) {
                arr[i] = r.xp[i]
                val lv = b.skills.getStaticLevelByExperience(i)
                b.skills.setStaticLevel(i, lv)
                b.skills.setLevel(i, lv)
            }
            b.skills.updateCombatLevel()
        } catch (e: Exception) { e.printStackTrace() }
    }

    /** Quest progress, carried items and worn gear are put back when a bot is spawned. */
    private fun restoreState(b: AIPlayer, r: Rec) {
        try {
            for ((k, v) in r.quests) {
                val q = try { content.data.Quests.valueOf(k) } catch (e: Exception) { continue }
                try { b.questRepository.getQuest(q).setStage(b, v) } catch (e: Exception) { e.printStackTrace() }
            }
            try { b.questRepository.syncPoints() } catch (e: Exception) { e.printStackTrace() }
            try {
                val qd = b.savedData.questData
                for (k in listOf("ship", "repaired", "ned", "memorized")) if (r.ds[k] == 1) qd.setDragonSlayerAttribute(k, true)
                qd.dragonSlayerPlanks = r.ds["planks"] ?: 0
                for ((i, k) in listOf("lobster", "bowl", "silk", "wizard").withIndex()) if (r.ds["item:$k"] == 1) qd.dragonSlayerItems[i] = true
            } catch (e: Exception) { e.printStackTrace() }       // the quest points follow the completed quests
            for (p in r.worn) b.equipment.add(core.game.node.item.Item(p[0], p[1]), true, false)
            for (p in r.inv) b.inventory.add(core.game.node.item.Item(p[0], p[1]))
            b.inventory.refresh(); b.equipment.refresh()
        } catch (e: Exception) { e.printStackTrace() }
    }

    private fun spawn(pt: Party, r: Rec): AIPlayer {
        val b = AIPlayer.createNamed(r.name, core.game.world.map.RegionManager.getTeleportLocation(SPAWN, 1))
        b.setAttribute("tutorial:complete", true)   // without this the game caps every skill at 175 xp
        try { val sm = content.global.skill.slayer.SlayerManager(b); b.hook(core.api.Event.NPCKilled, sm); b.setAttribute("slayer-manager", sm) } catch (e: Exception) { e.printStackTrace() }
        applyXp(b, r)
        restoreState(b, r)
        botOwner[b.name] = pt.owner
        pt.live[r] = b
        b.appearance.sync()
        val task = IdleCatalog.byKey(r.taskKey)
        if (task != null) IdleEngine.start(b, task, r.hub, quiet = true)
        return b
    }

    private fun despawn(pt: Party, r: Rec, returnItems: Boolean = true) {
        val b = pt.live.remove(r) ?: return
        IdleEngine.stop(b, null)
        capture(r, b)
        if (returnItems) {
            val keep = IdleCatalog.tasks.flatMap { it.keepIds() }.toSet()
            for (item in b.inventory.toArray()) {
                item ?: continue
                if (item.id in keep) continue
                val n = b.inventory.getAmount(item.id)
                if (b.inventory.remove(Item(item.id, n))) pt.owner.bank.add(Item(item.id, n))
            }
        }
        botOwner.remove(b.name)
        AIPlayer.deregister(b.uid)
    }

    fun onLogin(owner: Player) {
        val pt = party(owner)
        pt.bankSeed?.let { seed ->
            if (!owner.getAttribute("idle:bankseeded", false)) {
                for (p in seed) owner.bank.add(core.game.node.item.Item(p[0], p[1]))
                owner.bank.refresh()
                owner.setAttribute("/save:idle:bankseeded", true)
            }
            pt.bankSeed = null
        }
        for (r in pt.recs) if (!pt.live.containsKey(r)) spawn(pt, r)
    }

    fun onLogout(owner: Player) {
        val pt = partyOrNull(owner) ?: return
        stopSpectating(pt, true)
        for (r in pt.recs.toList()) despawn(pt, r)
        save(pt)
        parties.remove(owner.name)
    }

    fun autosave() { for (pt in parties.values) save(pt) }

    fun followAll() { for (pt in parties.values) follow(pt) }

    // ---- actions (each returns an error message, or null on success) ----
    fun cleanName(raw: String): String? {
        val n = raw.trim().replace(Regex("\\s+"), " ")
        if (n.length !in 1..12) return "Names must be 1 to 12 characters."
        if (!n.matches(Regex("[A-Za-z0-9 ]+"))) return "Names can only use letters, numbers and spaces."
        return null
    }

    fun formatName(raw: String) = raw.trim().replace(Regex("\\s+"), " ").split(' ').joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }

    private fun nameTaken(pt: Party, name: String) = pt.recs.any { it.name.equals(name, true) } || pt.owner.username.equals(name, true)

    private fun pay(p: Player, amount: Int): Boolean {
        val have = p.inventory.getAmount(995) + p.bank.getAmount(995)
        if (have < amount) return false
        var left = amount
        val fromInv = minOf(left, p.inventory.getAmount(995))
        if (fromInv > 0) { p.inventory.remove(Item(995, fromInv)); left -= fromInv }
        if (left > 0) p.bank.remove(Item(995, left))
        p.inventory.refresh(); p.bank.refresh()
        return true
    }

    fun hire(owner: Player, rawName: String): String? {
        val pt = party(owner)
        if (pt.recs.size >= MAX_BOTS) return "You already have $MAX_BOTS bots."
        cleanName(rawName)?.let { return it }
        val name = formatName(rawName)
        if (nameTaken(pt, name)) return "You already have someone called $name."
        val price = cost(pt.recs.size)
        if (!pay(owner, price)) return "You need $price gp (inventory + bank) to hire a bot."
        val r = Rec(name)
        pt.recs.add(r)
        spawn(pt, r)
        save(pt)
        return null
    }

    fun rename(owner: Player, index: Int, rawName: String): String? {
        val pt = party(owner)
        val r = pt.recs.getOrNull(index) ?: return "No such bot."
        cleanName(rawName)?.let { return it }
        val name = formatName(rawName)
        if (nameTaken(pt, name) && !r.name.equals(name, true)) return "You already have someone called $name."
        r.name = name
        pt.live[r]?.setCustomName(name)
        save(pt)
        return null
    }

    fun dismiss(owner: Player, index: Int): String? {
        val pt = party(owner)
        val r = pt.recs.getOrNull(index) ?: return "No such bot."
        if (pt.selected == index) { pt.selected = -1; stopSpectating(pt, false) } else if (pt.selected > index) pt.selected--
        despawn(pt, r)
        pt.recs.removeAt(index)
        save(pt)
        return null
    }

    fun select(owner: Player, index: Int) {
        val pt = party(owner)
        val want = if (index in 0 until pt.recs.size && pt.live.containsKey(pt.recs[index])) index else -1
        if (want == pt.selected) return
        pt.selected = want
        if (want >= 0) {
            if (!pt.spectating) startSpectating(pt)
            idleNotice(owner, "Now viewing and controlling ${pt.recs[want].name}. Your own character waits until you click \"You\".")
        } else stopSpectating(pt, false)
    }

    private fun startSpectating(pt: Party) {
        val owner = pt.owner
        pt.home = owner.location
        val s = IdleEngine.active(owner)
        pt.pausedTask = s?.task
        pt.pausedHub = s?.hubIndex ?: 0
        if (s != null) IdleEngine.stop(owner, null)
        owner.pulseManager.clear()
        owner.walkingQueue.reset()
        owner.isInvisible = true
        owner.appearance.transformNPC(3813)   // a model-less NPC: your camera body is not drawn, only the bot is seen
        owner.appearance.sync()
        pt.spectating = true
        follow(pt)
    }

    /** Put the screen back on your own character (where you left it) and resume what you were doing. */
    fun stopSpectating(pt: Party, forLogout: Boolean) {
        if (!pt.spectating) return
        val owner = pt.owner
        pt.spectating = false
        owner.isInvisible = false
        owner.appearance.transformNPC(-1)
        owner.appearance.sync()
        pt.home?.let { if (forLogout) owner.location = it else owner.properties.teleportLocation = it }
        val task = pt.pausedTask
        if (task != null && !forLogout) IdleEngine.start(owner, task, pt.pausedHub, quiet = true)
        pt.pausedTask = null
    }

    /** Keep the camera (your hidden character) on the selected bot. */
    fun follow(pt: Party) {
        if (!pt.spectating) return
        val bot = target(pt.owner)
        if (bot === pt.owner) return
        if (pt.owner.location.z != bot.location.z || pt.owner.location.getDistance(bot.location) > 2.0) pt.owner.properties.teleportLocation = bot.location
    }

    /** Remember what a bot is doing so it resumes after you log back in. */
    fun remember(owner: Player, bot: Player, task: IdleTask?, hub: Int) {
        val pt = partyOrNull(owner) ?: return
        val r = pt.live.entries.firstOrNull { it.value === bot }?.key ?: return
        r.taskKey = if (task == null) "" else IdleCatalog.keyOf(task)
        r.hub = hub
    }
}

/** Loads/saves the player's bots on login/logout and autosaves every ~5 minutes. */
class IdleBotsHooks : LoginListener, LogoutListener, TickListener {
    private var counter = 0
    override fun login(player: Player) { if (!player.isArtificial) { IdleBots.onLogin(player); IdlePets.onLogin(player) } }
    override fun logout(player: Player) { if (!player.isArtificial) IdleBots.onLogout(player) }
    override fun tick() {
        IdleBots.followAll()
        if (++counter % 500 == 0) IdleBots.autosave()
    }
}

