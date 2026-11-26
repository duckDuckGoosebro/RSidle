package content.global.idle

import core.game.node.scenery.Layer
import core.game.node.scenery.Scenery
import core.game.world.map.Location
import core.game.world.map.Region
import core.game.world.map.RegionManager
import java.util.PriorityQueue
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Long-distance walking. Characters never teleport: a route is planned over the real map collision data
 * (A*, in a background thread, across floors), doors and gates on the way are opened, stairs and ladders are used
 * to change floor, and the underground is reached through a few known dungeon entrances.
 */
object IdlePathing {
    /**
     * A waypoint of a route.
     *  - [door]: open this door/gate when you get here, then carry on.
     *  - [use] + [option]: walk here, then use this staircase/ladder with that option (changes floor).
     */
    class Step(val loc: Location, val door: Scenery? = null, val use: Scenery? = null, val option: String? = null, val arrival: Location? = null)

    class Route(val steps: List<Step>)

    /** A way down into an area below the surface. */
    class Entrance(val name: String, val surface: Location, val object_: String, val arrival: Location)

    val ENTRANCES = listOf(
        Entrance("Edgeville Dungeon", Location(3097, 3468, 0), "trapdoor", Location(3097, 9867, 0)),
        Entrance("Falador mine / Mining Guild", Location(3019, 3338, 0), "ladder", Location(3019, 9738, 0)),
        Entrance("Dwarven Mine (Ice Mountain)", Location(3019, 3450, 0), "ladder", Location(3019, 9850, 0)),
        Entrance("Wizards' Tower basement", Location(3104, 3162, 0), "ladder", Location(3104, 9576, 0)),
                Entrance("Varrock sewers", Location(3237, 3458, 0), "manhole", Location(3237, 9858, 0)),
        Entrance("HAM hideout", Location(3166, 3251, 0), "trapdoor", Location(3166, 9623, 0)),
        Entrance("Taverley dungeon", Location(2884, 3397, 0), "ladder", Location(2884, 9798, 0))
    )

    fun isUnderground(l: Location) = l.y >= 6400

    /** Is there a known way to walk to [dest] from the surface (or is it on the surface)? */
    fun entranceFor(dest: Location): Entrance? =
        if (!isUnderground(dest)) null else ENTRANCES.minByOrNull { it.arrival.getDistance(dest) }?.takeIf { it.arrival.getDistance(dest) < 160 }

    // several planner threads: with many bots a single one becomes a queue and everybody stands still "planning a route"
    private val pool = Executors.newFixedThreadPool(6) { r -> Thread(r, "idle-pathing").also { it.isDaemon = true } }

    fun poolInfo(): String = (pool as java.util.concurrent.ThreadPoolExecutor).let { "active ${it.activeCount} queued ${it.queue.size} done ${it.completedTaskCount}" }

    fun planAsync(start: Location, dest: Location): Future<Route?> =
        pool.submit(Callable { try { plan(start, dest) } catch (e: Throwable) { e.printStackTrace(); null } })

    // ---- collision helpers ----
    private const val UNKNOWN = Int.MIN_VALUE
    private const val N = 0x12c0120; private const val E = 0x12c0180; private const val S = 0x12c0102; private const val W = 0x12c0108
    private const val NE = 0x12c01e0; private const val SE = 0x12c0183; private const val SW = 0x12c010e; private const val NW = 0x12c0138
    private const val SOLID = 0x220100

    /** Gates that need a payment or a quest to pass: never part of a route. */
    private val TOLL_GATES = listOf(Location(3268, 3227, 0), Location(3304, 3123, 0))

    /** Toll gates (Al Kharid, Shantay pass) are passed by paying: the bot pays the fare when it meets one. */
    fun isToll(o: Scenery): Boolean = try { o.definition.options?.any { it != null && it.lowercase().startsWith("pay-toll") } == true } catch (e: Exception) { false }

    /** A toll gate object next to [l] (the gate has two halves; only one carries the "pay-toll" option). */
    fun tollNear(l: Location): Scenery? {
        for (dx in -2..2) for (dy in -2..2) for (layer in Layer.values()) {
            val o = RegionManager.getObject(l.x + dx, l.y + dy, l.z, -1, layer) ?: continue
            if (isToll(o)) return o
        }
        return null
    }

    private fun isDoorLike(o: Scenery): Boolean {
        val n = try { o.name.lowercase() } catch (e: Exception) { return false }
        // the Wilderness ditch is crossed like a door ("Cross"); doors and gates are opened
        if (n.contains("ditch")) return try { o.definition.hasAction("cross") } catch (e: Exception) { false }
        if (!(n.contains("door") || n.contains("gate"))) return false
        if (isToll(o)) return true
        return try { o.definition.hasAction("open") } catch (e: Exception) { false }
    }

    fun doorAt(x: Int, y: Int, z: Int): Scenery? {
        for (layer in Layer.values()) {
            val o = RegionManager.getObject(x, y, z, -1, layer) ?: continue
            if (isDoorLike(o)) return o
        }
        return null
    }

    private class Link(val obj: Scenery, val option: String)

    private val lastExpanded = ThreadLocal.withInitial { Int.MAX_VALUE }

    private fun plan(start: Location, dest: Location): Route? {
        // a first try close to the straight line, then a wide search for long detours (rivers, walls, closed gates)
        // a start boxed in on a few tiles gains nothing from a wider window: give up at once
        fun enclosed() = lastExpanded.get() < 3000
        return plan(start, dest, if (start.z != dest.z) 60 else 80)
            ?: (if (enclosed()) null else plan(start, dest, if (start.z != dest.z) 110 else 220))
            ?: (if (start.z == dest.z && !enclosed()) plan(start, dest, 450) else null)
    }

    private fun plan(start: Location, dest: Location, margin: Int): Route? {
        lastExpanded.set(Int.MAX_VALUE)
        val floors = start.z != dest.z
        val minX = min(start.x, dest.x) - margin; val maxX = max(start.x, dest.x) + margin
        val minY = min(start.y, dest.y) - margin; val maxY = max(start.y, dest.y) + margin
        val w = maxX - minX + 1; val h = maxY - minY + 1
        val area = w * h
        val planes = if (floors) 4 else 1
        if (area.toLong() * planes > 5_000_000L) return null
        val flags = Array(4) { if (it == start.z || floors) IntArray(area) { UNKNOWN } else IntArray(0) }
        fun idx2(x: Int, y: Int) = (x - minX) + (y - minY) * w
        fun flag(x: Int, y: Int, z: Int): Int {
            if (x < minX || x > maxX || y < minY || y > maxY) return -1
            val arr = flags[z]
            val i = idx2(x, y)
            if (arr[i] == UNKNOWN) arr[i] = RegionManager.getClippingFlag(Location(x, y, z))
            return arr[i]
        }
        fun open(x: Int, y: Int, z: Int, mask: Int): Boolean { val f = flag(x, y, z); return f != -1 && (f and mask) == 0 }
        fun standable(x: Int, y: Int, z: Int): Boolean { val f = flag(x, y, z); return f != -1 && (f and SOLID) == 0 }
        fun node(x: Int, y: Int, z: Int) = (if (floors) z else 0) * area + idx2(x, y)

        // ---- stairs and ladders become links between floors ----
        val links = HashMap<Int, MutableList<Pair<Int, Link>>>()
        // Upper floors have no collision data outside buildings, so they would look walkable in mid-air.
        // Only allow walking upstairs close to a staircase or ladder (that is where a building is).
        val air = if (floors) BooleanArray(area * 4) else BooleanArray(0)
        fun markAir(sx: Int, sy: Int, pl: Int) {
            for (xx in max(minX, sx - 9)..min(maxX, sx + 9)) for (yy in max(minY, sy - 9)..min(maxY, sy + 9)) air[pl * area + idx2(xx, yy)] = true
        }
        if (floors) {
            for (rx in (minX shr 6)..(maxX shr 6)) for (ry in (minY shr 6)..(maxY shr 6)) {
                val r = RegionManager.forId((rx shl 8) or ry)
                try { Region.load(r) } catch (e: Throwable) { continue }
                for (z in 0..3) for (o in r.assembleObjectList(z)) {
                    val sx = o.location.x; val sy = o.location.y
                    if (sx < minX || sx > maxX || sy < minY || sy > maxY) continue
                    val n = try { o.name.lowercase() } catch (e: Exception) { continue }
                    if (!(n.contains("stair") || n.contains("ladder"))) continue
                    if (o.id == 1752) continue      // the broken ladders of Melzar's Maze
                    // stairs are only used where the floor change is needed: close to the destination when going up,
                    // close to where we stand when going down (never to wander across the upper floors of other buildings)
                    val anchor = if (dest.z > start.z) dest else start
                    if (o.location.getDistance(Location(anchor.x, anchor.y, o.location.z)) > 14) continue
                    for ((opt, dz) in listOf("climb-up" to 1, "climb-down" to -1)) {
                        if (!(try { o.definition.hasAction(opt) } catch (e: Exception) { false })) continue
                        val tz = z + dz
                        if (tz !in 0..3) continue
                        // never detour through floors outside the range we need (no roof-top shortcuts)
                        if (tz !in min(start.z, dest.z)..max(start.z, dest.z) || z !in min(start.z, dest.z)..max(start.z, dest.z)) continue
                        // where we may arrive: any standable tile right next to the same spot on the other floor
                        // (the real arrival tile is replanned from when we get there)
                        val arrivals = ArrayList<Int>()
                        for (ddx in -3..3) for (ddy in -3..3) if (standable(sx + ddx, sy + ddy, tz)) arrivals.add(node(sx + ddx, sy + ddy, tz))
                        if (arrivals.isEmpty()) continue
                        markAir(sx, sy, z); markAir(sx, sy, tz)
                        val link = Link(o, opt)
                        // usable from any reachable tile within 3 steps (a staircase can be used from just outside a wall)
                        for (tx in -3..3) for (ty in -3..3) {
                            val fx = sx + tx; val fy = sy + ty
                            if (!standable(fx, fy, z)) continue
                            val list = links.getOrPut(node(fx, fy, z)) { ArrayList() }
                            for (a in arrivals) list.add(a to link)
                        }
                    }
                }
            }
        }

        // ---- monkey bars: a jump over a gap, from the tiles by one end of the bars to the tiles by the other end ----
        run {
            val jumpLink = HashMap<Int, Location>()
            val bars = ArrayList<Scenery>()
            for (rx in (minX shr 6)..(maxX shr 6)) for (ry in (minY shr 6)..(maxY shr 6)) {
                val r = RegionManager.forId((rx shl 8) or ry)
                try { Region.load(r) } catch (e: Throwable) { continue }
                for (o in r.assembleObjectList(start.z)) {
                    if (o.location.x < minX || o.location.x > maxX || o.location.y < minY || o.location.y > maxY) continue
                    val n = try { o.name.lowercase() } catch (e: Exception) { continue }
                    if (n == "monkey bars" && (try { o.definition.hasAction("swing across") } catch (e: Exception) { false })) bars.add(o)
                }
            }
            for (a in bars) for (b in bars) {
                val dy = b.location.y - a.location.y
                if (Math.abs(b.location.x - a.location.x) > 2 || Math.abs(dy) < 3 || Math.abs(dy) > 8) continue
                val sgn = if (dy > 0) 1 else -1
                val link = Link(a, "swing across")
                // from the tile just before bar [a] (away from [b]) to the tile just past bar [b]
                for (ddx in -1..1) {
                    val fx = a.location.x + ddx; val fy = a.location.y - sgn
                    val tx = b.location.x + ddx; val ty = b.location.y + sgn
                    if (!standable(fx, fy, start.z) || !standable(tx, ty, start.z)) continue
                    links.getOrPut(node(fx, fy, start.z)) { ArrayList() }.add(node(tx, ty, start.z) to link)
                }
            }
        }

        val total = area * planes
        val g = IntArray(total) { Int.MAX_VALUE }
        val parent = IntArray(total) { -1 }
        val viaDoor = BooleanArray(total)
        val viaLink = HashMap<Int, Link>()
        val pq = PriorityQueue<Long>()
        fun heur(x: Int, y: Int): Int { val dx = abs(x - dest.x); val dy = abs(y - dest.y); return 10 * (dx + dy) - 6 * min(dx, dy) }
        val si = node(start.x, start.y, start.z)
        g[si] = 0
        pq.add((heur(start.x, start.y).toLong() shl 32) or si.toLong())
        var goal = -1
        var expanded = 0
        val dx8 = intArrayOf(0, 1, 0, -1, 1, 1, -1, -1)
        val dy8 = intArrayOf(1, 0, -1, 0, 1, -1, -1, 1)
        val mask = intArrayOf(N, E, S, W, NE, SE, SW, NW)
        while (pq.isNotEmpty()) {
            val top = pq.poll()
            val ci = (top and 0xffffffffL).toInt()
            val cz = if (floors) ci / area else start.z
            val c2 = ci % area
            val cx = c2 % w + minX; val cy = c2 / w + minY
            val f = (top shr 32).toInt()
            if (f > g[ci] + heur(cx, cy)) continue
            if (cz == dest.z && abs(cx - dest.x) <= 2 && abs(cy - dest.y) <= 2) { goal = ci; break }
            if (++expanded > 2_500_000) return null
            for (d in 0 until 8) {
                val nx = cx + dx8[d]; val ny = cy + dy8[d]
                if (nx < minX || nx > maxX || ny < minY || ny > maxY) continue
                var cost = if (d < 4) 10 else 14
                var door = false
                var ok = open(nx, ny, cz, mask[d])
                if (ok && d >= 4) ok = open(cx + dx8[d], cy, cz, if (dx8[d] > 0) E else W) && open(cx, cy + dy8[d], cz, if (dy8[d] > 0) N else S)
                if (!ok && d < 4 && flag(nx, ny, cz) != -1 && (doorAt(cx, cy, cz) != null || doorAt(nx, ny, cz) != null)) { ok = true; door = true; cost += 40 }
                if (!ok) continue
                val ni = node(nx, ny, cz)
                if (floors && cz > 0 && !air[ni]) continue
                val ng = g[ci] + cost
                if (ng < g[ni]) {
                    g[ni] = ng; parent[ni] = ci; viaDoor[ni] = door
                    pq.add(((ng + heur(nx, ny)).toLong() shl 32) or ni.toLong())
                }
            }
            links[ci]?.let { list ->
                for ((target, link) in list) {
                    val ng = g[ci] + 40
                    if (ng < g[target]) {
                        g[target] = ng; parent[target] = ci; viaDoor[target] = false; viaLink[target] = link
                        val t2 = target % area
                        pq.add(((ng + heur(t2 % w + minX, t2 / w + minY)).toLong() shl 32) or target.toLong())
                    }
                }
            }
        }
        if (goal < 0) {
            lastExpanded.set(expanded)
            if (System.getProperty("idlescape.autotest") != null || System.getProperty("idlescape.dev") != null)
                println("[Path] no route $start -> $dest margin=$margin floors=$floors links=${links.size} expanded=$expanded destFlag=${if (floors) flag(dest.x, dest.y, dest.z) else -9} destAir=${if (floors) air[node(dest.x, dest.y, dest.z)] else false}")
            return null
        }
        // ---- reconstruct ----
        val tiles = ArrayList<Int>()
        var c = goal
        while (c != -1) { tiles.add(c); c = parent[c] }
        tiles.reverse()
        fun locOf(n: Int): Location { val z = if (floors) n / area else start.z; val i = n % area; return Location(i % w + minX, i / w + minY, z) }
        val steps = ArrayList<Step>()
        for (k in 1 until tiles.size) {
            val ti = tiles[k]
            val here = locOf(ti)
            val prev = locOf(tiles[k - 1])
            val link = viaLink[ti]
            if (link != null && parent[ti] == tiles[k - 1]) {
                steps.add(Step(prev, use = link.obj, option = link.option, arrival = if (link.option == "swing across") here else null))
            } else if (viaDoor[ti]) {
                val door = doorAt(prev.x, prev.y, prev.z) ?: doorAt(here.x, here.y, here.z)
                steps.add(Step(prev, door))
            } else if (k % 10 == 0 || k == tiles.size - 1) {
                steps.add(Step(here))
            }
        }
        if (steps.isEmpty()) steps.add(Step(Location(dest.x, dest.y, dest.z)))
        return Route(steps)
    }
}
