package content.global.idle

import core.game.bots.AIPlayer
import core.game.node.entity.player.Player
import core.game.system.task.Pulse
import core.game.world.GameWorld
import core.game.world.map.Location
import org.json.simple.JSONArray
import org.json.simple.JSONObject
import java.io.File

/**
 * Developer-only (-Didlescape.autotest=banks): bots start from Lumbridge and walk to EVERY bank booth cluster of the whole world.
 * Result: logs/banks.txt and data/configs/idle_bank_map.json (every bank: where, nearest place, reachable on foot from Lumbridge or not).
 * Unreachable banks are then never chosen as "the nearest bank" by the idle engine.
 */
object IdleBankTour {
    private class Slot(val bot: Player) { var target: Location? = null; var since = 0 }
    private val out by lazy { File("logs/banks.txt").also { it.parentFile.mkdirs(); it.writeText("") } }
    private fun log(s: String) { println("[Banks] $s"); out.appendText(s + "\n") }
    private const val BOTS = 60

    fun start() { GameWorld.Pulser.submit(object : Pulse(25) { override fun pulse(): Boolean { setup(); return true } }) }

    private fun setup() {
        val owner = AIPlayer.createNamed("BankBoss", Location(3222, 3218, 0))
        IdleTestKit.fillBank(owner)
        val pt = IdleBots.party(owner)
        while (pt.recs.isNotEmpty()) IdleBots.dismiss(owner, 0)
        for (i in 1..BOTS) IdleBots.hire(owner, "Bk$i")?.let { log("hire failed: $it") }
        val slots = pt.recs.mapNotNull { pt.live[it] }.map { Slot(it) }
        val banks = ArrayDeque((IdleHubs.banks + IDLE_BANKS).distinct().filter { !IdlePathing.isUnderground(it) }.sortedBy { it.getDistance(IdleHubs.LUMBRIDGE) }.filter { b -> System.getProperty("idlescape.banksonly")?.let { f -> f.split(";").any { it == "${b.x},${b.y}" } } ?: true })
        val total = banks.size
        log("bank tour: $total banks, ${slots.size} bots, starting from Lumbridge")
        val results = ArrayList<Triple<Location, Boolean, String>>()
        var tick = 0
        GameWorld.Pulser.submit(object : Pulse(5) {
            override fun pulse(): Boolean {
                tick += 5
                for (sl in slots) {
                    val t = sl.target
                    if (t == null) {
                        val next = banks.removeFirstOrNull() ?: continue
                        sl.target = next; sl.since = tick
                        sl.bot.properties.teleportLocation = Location(3222, 3218, 0)
                        sl.bot.pulseManager.clear(); sl.bot.walkingQueue.reset()
                        continue
                    }
                    if (tick - sl.since == 10 || (tick - sl.since in 11..14 && IdleEngine.active(sl.bot) == null)) { IdleTravel.go(sl.bot, "bank", t); continue }
                    if (tick - sl.since < 15) continue
                    val s = IdleEngine.active(sl.bot)
                    val d = Location(sl.bot.location.x, sl.bot.location.y, t.z).getDistance(t)
                    val here = sl.bot.location.z == t.z && d <= 7.0
                    fun done(ok: Boolean, why: String) {
                        results.add(Triple(t, ok, why))
                        log("${if (ok) "OK  " else "FAIL"} bank $t (${placeDesc(t)}) - $why")
                        IdleEngine.stop(sl.bot, null); sl.target = null
                    }
                    if (here) { done(true, "reached in ${(tick - sl.since) * 6 / 10}s"); continue }
                    if (s == null) { done(false, "the walk ended ${Math.round(d)} tiles short at ${sl.bot.location}"); continue }
                    if (tick - sl.since > 1800) done(false, "not there after ${(tick - sl.since) * 6 / 600} min (${Math.round(d)} tiles away: ${s.activity})")
                }
                if (banks.isEmpty() && slots.all { it.target == null }) {
                    val arr = JSONArray()
                    for ((l, ok, why) in results) arr.add(JSONObject().also { j -> j["x"] = l.x; j["y"] = l.y; j["z"] = l.z; j["place"] = placeDesc(l); j["reachable"] = ok; j["note"] = why })
                    File(core.ServerConstants.CONFIG_PATH + "idle_bank_map.json").writeText(arr.toJSONString())
                    log("BANK TOUR DONE: ${results.count { it.second }} reachable, ${results.count { !it.second }} not reachable on foot (of $total); map written to idle_bank_map.json")
                    Thread { Thread.sleep(2000); System.exit(0) }.start()
                    return true
                }
                if (tick % 600 == 0) log("progress: ${banks.size} banks left; ${results.count { it.second }} reachable, ${results.count { !it.second }} not")
                return false
            }
        })
    }
}
