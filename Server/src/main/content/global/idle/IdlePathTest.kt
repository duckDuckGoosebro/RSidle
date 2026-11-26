package content.global.idle

import core.game.world.map.Location
import core.game.world.map.Region
import core.game.world.map.RegionManager
import kotlin.math.abs

/** Developer-only (-Didlescape.pathtest=1): plans routes from Lumbridge to test destinations and explains the failures. */
object IdlePathTest {
    private const val N = 0x12c0120; private const val E = 0x12c0180; private const val S = 0x12c0102; private const val W = 0x12c0108
    private const val SOLID = 0x220100

    fun start() {
        Thread {
            try {
                Thread.sleep(9000)
                val start = Location(3222, 3222, 0)
                val dests = listOf(
                    Location(3160, 3113, 0), Location(3128, 3128, 0), Location(3142, 3110, 0), Location(3124, 3089, 0),
                    Location(3098, 3102, 0), Location(3126, 3256, 0), Location(3230, 3148, 0), Location(3092, 3243, 0), Location(3185, 3436, 0)
                )
                // load every region around
                for (rx in 47..52) for (ry in 46..52) try { Region.load(RegionManager.forId((rx shl 8) or ry)) } catch (e: Throwable) { }
                val L = { x: Int, y: Int -> Location(x, y, 0) }
                val want = setOf(2595,2596,2597,2598,2599,2600,2601,2602,32968,2603,2604,2605,1746,1747,25038,25045,1752,1755,25115,2587,2593,25154,2606,25213,25161,25214,25036,2589,2147,2148)
                for ((rx, ry) in listOf(47 to 153, 47 to 152, 46 to 153, 47 to 154, 44 to 150, 44 to 149, 46 to 50, 46 to 51, 45 to 50, 45 to 51, 47 to 50, 47 to 51, 46 to 37, 45 to 37, 47 to 37, 46 to 38, 45 to 38, 47 to 38, 46 to 150, 46 to 149, 47 to 150, 47 to 149, 45 to 150, 45 to 149, 45 to 149, 46 to 148, 47 to 148, 45 to 148, 44 to 50, 44 to 51, 44 to 49, 46 to 49, 45 to 49, 47 to 49)) {
                    val r = RegionManager.forId((rx shl 8) or ry); try { Region.load(r) } catch (e: Throwable) { continue }
                    if (false) for (z in 0..2) for (o in r.assembleObjectList(z)) if (o.id in want) println("[Seg] obj ${o.id} ${try { o.name } catch (e: Exception) { "?" }} at ${o.location} rot=${o.rotation}")
                }
                for (xx in 3216..3232) for (yy in 3488..3504) for (ly in core.game.node.scenery.Layer.values()) { val ob = RegionManager.getObject(xx, yy, 0, -1, ly) ?: continue; println("[Seg] obj ${ob.id} ${try { ob.name } catch (e: Exception) { "?" }} at ${ob.location} opts=${try { ob.definition.options?.filterNotNull() } catch (e: Exception) { null }}") }
                for (zz in 0..2) for (xx in 2468..2490) for (yy in 3414..3432 + 24) for (ly in core.game.node.scenery.Layer.values()) { val ob = RegionManager.getObject(xx, yy, zz, -1, ly) ?: continue; val opts = try { ob.definition.options?.filterNotNull() } catch (e: Exception) { null }; if (opts != null && opts.isNotEmpty() && opts.none { it == "Open" || it == "Close" }) println("[Seg] obj ${ob.id} ${try { ob.name } catch (e: Exception) { "?" }} at ${ob.location} opts=$opts") }
                for (xx in 3230..3244) for (yy in 9852..9866) for (ly in core.game.node.scenery.Layer.values()) { val ob = RegionManager.getObject(xx, yy, 0, -1, ly) ?: continue; println("[Seg] obj ${ob.id} ${try { ob.name } catch (e: Exception) { "?" }} at ${ob.location} opts=${try { ob.definition.options?.filterNotNull() } catch (e: Exception) { null }}") }
                val pairs = listOf<Pair<String, Pair<Location, Location>>>("hole->prysin" to (L(3231, 3504) to L(3204, 3470)), "hole2->prysin" to (L(3230, 3505) to L(3204, 3470)), "hole->ge" to (L(3231, 3504) to L(3165, 3487)))
                for ((n, pr) in pairs) { val r = IdlePathing.planAsync(pr.first, pr.second).get(); println("[Seg] $n: ${if (r == null) "NO ROUTE" else "${r.steps.size} steps: " + r.steps.take(40).joinToString(" ") { s -> (if (s.door != null) "DOOR@" else "") + "${s.loc.x},${s.loc.y}" }}") }
                System.exit(0)
                for (d in dests) {
                    val r = IdlePathing.planAsync(start, d).get()
                    println("[PathTest] $start -> $d : ${if (r == null) "NO ROUTE" else "${r.steps.size} steps, ${r.steps.count { it.door != null }} doors"}")
                    if (r == null) flood(start, d)
                }
            } catch (e: Throwable) { e.printStackTrace() }
            System.exit(0)
        }.start()
    }


    private const val NE = 0x12c01e0; private const val SE = 0x12c0183; private const val SW = 0x12c010e; private const val NW = 0x12c0138

    /** The planner's own move rules (destination flag against a direction mask, diagonals need both sides open). */
    private fun plannerFlood(start: Location): HashSet<Long> {
        val seen = HashSet<Long>(); val q = ArrayDeque<IntArray>()
        fun key(x: Int, y: Int) = x.toLong() * 100000 + y
        q.add(intArrayOf(start.x, start.y)); seen.add(key(start.x, start.y))
        val dx8 = intArrayOf(0, 1, 0, -1, 1, 1, -1, -1); val dy8 = intArrayOf(1, 0, -1, 0, 1, -1, -1, 1)
        val mask = intArrayOf(N, E, S, W, NE, SE, SW, NW)
        fun open(x: Int, y: Int, m: Int): Boolean { val f = flag(x, y); return f != -1 && (f and m) == 0 }
        while (q.isNotEmpty()) {
            val (x, y) = q.removeFirst()
            for (d in 0 until 8) {
                val nx = x + dx8[d]; val ny = y + dy8[d]
                if (abs(nx - start.x) > 220 || abs(ny - start.y) > 220) continue
                var ok = open(nx, ny, mask[d])
                if (ok && d >= 4) ok = open(x + dx8[d], y, if (dx8[d] > 0) E else W) && open(x, y + dy8[d], if (dy8[d] > 0) N else S)
                if (ok && seen.add(key(nx, ny))) q.add(intArrayOf(nx, ny))
            }
        }
        return seen
    }

    fun compare(start: Location) {
        val pl = plannerFlood(start)
        println("[PathTest] planner-rule flood reaches ${pl.size} tiles")
        var shown = 0
        val dirs = listOf(Triple(0, 1, N), Triple(1, 0, E), Triple(0, -1, S), Triple(-1, 0, W))
        for (k in pl) {
            val x = (k / 100000).toInt(); val y = (k % 100000).toInt()
            for ((dx, dy, m) in dirs) {
                val nx = x + dx; val ny = y + dy
                if (pl.contains(nx.toLong() * 100000 + ny)) continue
                val f = flag(x, y); val g = flag(nx, ny)
                if (f == -1 || g == -1 || (f and m) != 0 || (g and SOLID) != 0) continue
                if (nx in 3100..3170 && ny in 3250..3262 || nx in 3120..3170 && ny in 3105..3150) {
                    if (shown++ < 14) println("[PathTest]   refused ($x,$y)->($nx,$ny) dir=$m  srcFlag=0x${f.toString(16)} dstFlag=0x${g.toString(16)} dstAnd=0x${(g and m).toString(16)}")
                }
            }
        }
    }


    private fun objectsAround(cx: Int, cy: Int, r: Int = 1) {
        for (x in cx - r..cx + r) for (y in cy - r..cy + r) {
            for (layer in core.game.node.scenery.Layer.values()) {
                val o = RegionManager.getObject(x, y, 0, -1, layer) ?: continue
                val opts = try { o.definition.options?.filterNotNull() } catch (e: Exception) { null }
                println("[PathTest]   obj ($x,$y) ${layer.name} id=${o.id} '${try { o.name } catch (e: Exception) { "?" }}' type=${o.type} rot=${o.rotation} opts=$opts door=${IdlePathing.doorAt(x, y, 0) != null}")
            }
        }
    }

    fun inspect() {
        println("[PathTest] --- fence south of Draynor farm (3125,3259/3260)"); objectsAround(3125, 3259, 1)
        println("[PathTest] --- fence (3121,3259/3260)"); objectsAround(3121, 3259, 0); objectsAround(3121, 3260, 0)
        println("[PathTest] --- swamp edge (3144,3141)"); objectsAround(3144, 3141, 1)
        println("[PathTest] --- flag column at x=3140, y 3150 down to 3100:")
        val sb = StringBuilder(); for (y in 3150 downTo 3100 step 2) sb.append("y=$y:0x${flag(3140, y).toString(16)} "); println("[PathTest]   $sb")
    }


    private fun showRoute(a: Location, b: Location) {
        val r = IdlePathing.planAsync(a, b).get()
        if (r == null) { println("[PathTest] ROUTE $a -> $b : NONE"); return }
        println("[PathTest] ROUTE $a -> $b : ${r.steps.size} steps")
        for ((i, st) in r.steps.withIndex()) {
            val extra = if (st.use != null) "  USE ${st.use.name}@${st.use.location} '${st.option}'" else if (st.door != null) "  DOOR ${st.door.name}@${st.door.location}" else ""
            if (extra.isNotEmpty() || i < 3 || i == r.steps.size - 1) println("[PathTest]    #$i ${st.loc}$extra")
        }
    }

    fun routes() {
        showRoute(Location(3208, 3221, 2), Location(3206, 3226, 1))   // top floor -> first floor only
        showRoute(Location(3208, 3221, 2), Location(3206, 3226, 0))
        showRoute(Location(3207, 3226, 2), Location(3248, 3234, 0))   // top floor, next to the stairs
        showRoute(Location(3208, 3223, 2), Location(3248, 3234, 0))
        println("[PathTest] flags z2 bank (3208,3221)=0x${RegionManager.getClippingFlag(Location(3208, 3221, 2)).toString(16)}  (3207,3226)=0x${RegionManager.getClippingFlag(Location(3207, 3226, 2)).toString(16)} (3206,3228)=0x${RegionManager.getClippingFlag(Location(3206, 3228, 2)).toString(16)}")
        showRoute(Location(3208, 3221, 2), Location(3248, 3234, 0))   // castle bank (top floor) -> Lumbridge work site
        showRoute(Location(3206, 3220, 1), Location(3248, 3234, 0))   // from the first floor, where the bots stall
        showRoute(Location(3275, 3311, 0), Location(3269, 3167, 0))   // Al Kharid mine area -> Al Kharid bank
        showRoute(Location(3222, 3218, 0), Location(3208, 3221, 2))   // up to the castle bank
    }


    fun stairsAt(z: Int) {
        val reg = RegionManager.forId(Location(3205, 3225, z).regionId)
        Region.load(reg)
        for (o in reg.assembleObjectList(z)) {
            val n = try { o.name.lowercase() } catch (e: Exception) { continue }
            if (!(n.contains("stair") || n.contains("ladder"))) continue
            if (o.location.getDistance(Location(3207, 3225, z)) > 16) continue
            println("[PathTest] z=$z ${o.name} id=${o.id} at ${o.location} options=${try { o.definition.options?.toList() } catch (e: Exception) { null }}")
        }
    }


    private fun showRoute2(a: Location, b: Location) {
        val r = IdlePathing.planAsync(a, b).get()
        if (r == null) { println("[PathTest] ROUTE $a -> $b : NONE"); return }
        println("[PathTest] ROUTE $a -> $b : ${r.steps.size} steps")
        for ((i, st) in r.steps.withIndex()) {
            val extra = if (st.use != null) "  USE ${st.use.name}@${st.use.location} '${st.option}'" else if (st.door != null) "  DOOR ${st.door.name} id=${st.door.id}@${st.door.location}" else ""
            if (extra.isNotEmpty()) println("[PathTest]    #$i ${st.loc}$extra")
        }
    }

    /** Flood from [start] with doors/gates passable; report the reached tile nearest [target] and every object near it. */
    private fun frontier(start: Location, target: Location) {
        for (reg in listOf(RegionManager.forId(start.regionId), RegionManager.forId(target.regionId))) Region.load(reg)
        for (rx in (minOf(start.x, target.x) shr 6)..(maxOf(start.x, target.x) shr 6)) for (ry in (minOf(start.y, target.y) shr 6)..(maxOf(start.y, target.y) shr 6)) try { Region.load(RegionManager.forId((rx shl 8) or ry)) } catch (e: Throwable) { }
        val seen = HashSet<Long>(); val q = ArrayDeque<IntArray>()
        fun key(x: Int, y: Int) = x.toLong() * 100000 + y
        q.add(intArrayOf(start.x, start.y)); seen.add(key(start.x, start.y))
        var best = intArrayOf(start.x, start.y); var bd = Int.MAX_VALUE
        val dx = intArrayOf(0, 1, 0, -1); val dy = intArrayOf(1, 0, -1, 0); val mk = intArrayOf(N, E, S, W)
        while (q.isNotEmpty()) {
            val (x, y) = q.removeFirst()
            val d = abs(x - target.x) + abs(y - target.y)
            if (d < bd) { bd = d; best = intArrayOf(x, y) }
            for (i in 0 until 4) {
                val nx = x + dx[i]; val ny = y + dy[i]
                if (abs(nx - start.x) > 120 || abs(ny - start.y) > 160) continue
                val f = RegionManager.getClippingFlag(Location(nx, ny, 0))
                if (f == -1 || (f and SOLID) != 0) continue
                val blocked = (f and mk[i]) != 0
                if (blocked && IdlePathing.doorAt(x, y, 0) == null && IdlePathing.doorAt(nx, ny, 0) == null) continue
                if (seen.add(key(nx, ny))) q.add(intArrayOf(nx, ny))
            }
        }
        println("[PathTest] FRONTIER $start -> $target: reached ${seen.size} tiles, closest (${best[0]},${best[1]}) is $bd tiles away")
        val reg = RegionManager.forId(Location(best[0], best[1], 0).regionId)
        for (o in reg.assembleObjectList(0)) {
            if (abs(o.location.x - best[0]) > 7 || abs(o.location.y - best[1]) > 7) continue
            val opts = try { o.definition.options?.filterNotNull() } catch (e: Exception) { null }
            if (opts.isNullOrEmpty()) continue
            println("[PathTest]    near: id=${o.id} '${try { o.name } catch (e: Exception) { "?" }}' at ${o.location} opts=$opts")
        }
    }

    fun keys() {
        for (rx in 49..51) for (ry in 154..155) try { Region.load(RegionManager.forId((rx shl 8) or ry)) } catch (e: Throwable) { }
        for (rx in 49..51) for (ry in 49..54) try { Region.load(RegionManager.forId((rx shl 8) or ry)) } catch (e: Throwable) { }
        for ((rx, ry) in listOf(50 to 154, 51 to 154, 50 to 155, 51 to 155, 49 to 154)) {
            val reg = RegionManager.forId((rx shl 8) or ry)
            for (o in reg.assembleObjectList(0)) if (o.id == 17429 || o.id == 17424) println("[PathTest] OBJ id=${o.id} '${try { o.name } catch (e: Exception) { "?" }}' at ${o.location} opts=${try { o.definition.options?.filterNotNull() } catch (e: Exception) { null }}")
        }
        for (rx in 48..52) for (ry in 49..54) {
            val reg = RegionManager.forId((rx shl 8) or ry)
            for (o in reg.assembleObjectList(0)) if (o.id == 17424) println("[PathTest] DRAIN id=${o.id} at ${o.location} opts=${try { o.definition.options?.filterNotNull() } catch (e: Exception) { null }}")
        }
    }

    fun juliet() {
        val a = Location(3165, 3433, 0)
        for (rx in 48..50) for (ry in 52..54) try { Region.load(RegionManager.forId((rx shl 8) or ry)) } catch (e: Throwable) { }
        showRoute2(a, Location(3158, 3427, 1))
        showRoute2(a, Location(3158, 3427, 0))
        showRoute2(a, Location(3156, 3428, 1))
        val reg = RegionManager.forId(Location(3158, 3427, 0).regionId)
        for (z in 0..1) for (o in reg.assembleObjectList(z)) {
            if (o.location.getDistance(Location(3158, 3427, z)) > 9) continue
            val n = try { o.name } catch (e: Exception) { "?" }
            if (n.contains("stair", true) || n.contains("door", true) || n.contains("ladder", true) || n.contains("gate", true))
                println("[PathTest]    z=$z ${n} id=${o.id} at ${o.location} opts=${try { o.definition.options?.filterNotNull() } catch (e: Exception) { null }}")
        }
        println("[PathTest] Juliet spawns: " + IdleHubs.forNpcNames(listOf("Juliet")))
    }

    fun dungeon() {
        val ent = Location(3097, 9867, 0)
        for (r in listOf(Location(3118, 9975, 0), Location(3100, 9908, 0), Location(3106, 9836, 0))) { for (reg in listOf(RegionManager.forId(ent.regionId), RegionManager.forId(r.regionId))) Region.load(reg); showRoute2(ent, r) }
        val sew = Location(3237, 9858, 0)
        Region.load(RegionManager.forId(sew.regionId)); Region.load(RegionManager.forId(Location(3160, 9898, 0).regionId))
        showRoute2(sew, Location(3160, 9898, 0))
    }

    fun altars() {
        for (r in content.global.skill.runecrafting.MysteriousRuins.values().filter { it.name in setOf("AIR", "MIND", "WATER", "EARTH", "FIRE", "BODY") }) {
            val e = r.end
            val reg = RegionManager.forId(e.regionId); Region.load(reg)
            val al = content.global.skill.runecrafting.Altar.valueOf(r.name)
            println("[PathTest] ALTAR ${r.name} end=$e altarId=${al.objectId} portalId=${al.portal}")
            for (o in reg.assembleObjectList(e.z)) {
                if (o.location.getDistance(e) > 30) continue
                val n = try { o.name } catch (ex: Exception) { "?" }
                if (o.id == al.objectId || o.id == al.portal || n.contains("altar", true) || n.contains("portal", true))
                    println("[PathTest]    obj id=${o.id} '$n' at ${o.location} opts=${try { o.definition.options?.filterNotNull() } catch (ex: Exception) { null }}")
            }
        }
    }

    fun ruins() {
        run {   // everything within 7 tiles of the air ruins, whatever it is called
            val b = content.global.skill.runecrafting.MysteriousRuins.AIR.base
            val reg = RegionManager.forId(b.regionId); Region.load(reg)
            for (o in reg.assembleObjectList(0)) {
                if (o.location.getDistance(b) > 7) continue
                println("[PathTest]    AIR-AREA id=${o.id} name='${try { o.name } catch (e: Exception) { "?" }}' type=${o.type} at ${o.location} opts=${try { o.definition.options?.filterNotNull() } catch (e: Exception) { null }} child=${try { o.definition.childrenIds?.take(4) } catch (e: Exception) { "?" }}")
            }
        }
        for (r in content.global.skill.runecrafting.MysteriousRuins.values().filter { it.name in setOf("AIR", "MIND", "WATER", "EARTH", "FIRE", "BODY") }) {
            val b = r.base
            println("[PathTest] RUIN ${r.name} base=$b ids=${r.objectIds.toList()}")
            val reg = RegionManager.forId(b.regionId); Region.load(reg)
            for (o in reg.assembleObjectList(0)) {
                if (o.location.getDistance(b) > 9) continue
                val n = try { o.name } catch (e: Exception) { "?" }
                if (n.contains("ruin", true) || n.contains("altar", true) || n.contains("portal", true) || n.contains("rift", true) || o.id in r.objectIds)
                    println("[PathTest]    obj id=${o.id} '$n' at ${o.location} opts=${try { o.definition.options?.filterNotNull() } catch (e: Exception) { null }}")
            }
        }
    }

    private fun flag(x: Int, y: Int) = RegionManager.getClippingFlag(Location(x, y, 0))

    private fun flood(start: Location, dest: Location) {
        val seen = HashSet<Long>()
        val q = ArrayDeque<IntArray>()
        fun key(x: Int, y: Int) = x.toLong() * 100000 + y
        q.add(intArrayOf(start.x, start.y)); seen.add(key(start.x, start.y))
        var best = intArrayOf(start.x, start.y); var bestD = Int.MAX_VALUE
        while (q.isNotEmpty()) {
            val (x, y) = q.removeFirst()
            val d = abs(x - dest.x) + abs(y - dest.y)
            if (d < bestD) { bestD = d; best = intArrayOf(x, y) }
            for ((dx, dy, m) in listOf(Triple(0, 1, N), Triple(1, 0, E), Triple(0, -1, S), Triple(-1, 0, W))) {
                val nx = x + dx; val ny = y + dy
                if (abs(nx - start.x) > 220 || abs(ny - start.y) > 220) continue
                val f = flag(x, y); val g = flag(nx, ny)
                if (f == -1 || g == -1 || (f and m) != 0 || (g and SOLID) != 0) continue
                if (seen.add(key(nx, ny))) q.add(intArrayOf(nx, ny))
            }
        }
        println("[PathTest]   flood (no doors): ${seen.size} tiles reachable; closest to dest = (${best[0]},${best[1]}) ${bestD} tiles away; dest flag=${flag(dest.x, dest.y)}")
        val cx = best[0]; val cy = best[1]
        val sb = StringBuilder()
        for (yy in cy + 3 downTo cy - 3) { for (xx in cx - 6..cx + 6) { val f = flag(xx, yy); sb.append(if (f == -1) '?' else if ((f and SOLID) != 0) '#' else if (seen.contains(xx.toLong() * 100000 + yy)) '.' else ' ') }; sb.append('\n') }
        println("[PathTest]   map around the closest reached tile (# solid, . reached, ? unloaded):\n$sb")
    }
}
