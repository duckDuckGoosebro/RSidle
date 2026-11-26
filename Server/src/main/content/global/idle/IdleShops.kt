package content.global.idle

import core.ServerConstants
import core.api.getItemName
import core.cache.def.impl.ItemDefinition
import core.game.node.entity.player.Player
import core.game.node.item.Item
import core.game.shops.Shops
import core.game.world.map.Location
import core.game.system.config.ItemConfigParser
import org.json.simple.JSONArray
import org.json.simple.JSONObject
import org.json.simple.parser.JSONParser
import java.io.FileReader

/** Index of every shop: what it sells, for how much, and where its shopkeeper stands. */
object IdleShops {
    class ShopInfo(val id: Int, val title: String, val currency: Int, val stock: List<Int>, val locs: List<Location>)

    class Hit(val shop: ShopInfo, val itemId: Int, val loc: Location, val dist: Int, val price: Int)

    val shops: List<ShopInfo> by lazy { load() }

    private fun parseSpawns(): Map<Int, List<Location>> {
        val out = HashMap<Int, MutableList<Location>>()
        try {
            val arr = JSONParser().parse(FileReader(ServerConstants.CONFIG_PATH + "npc_spawns.json")) as JSONArray
            for (o in arr) {
                val j = o as JSONObject
                val id = j["npc_id"].toString().toInt()
                val list = out.getOrPut(id) { ArrayList() }
                for (tok in j["loc_data"].toString().split('-')) {
                    val t = tok.replace("{", "").replace("}", "").split(',')
                    if (t.size >= 3) list.add(Location(t[0].trim().toInt(), t[1].trim().toInt(), t[2].trim().toInt()))
                }
            }
        } catch (e: Exception) { e.printStackTrace() }
        return out
    }

    private fun load(): List<ShopInfo> {
        val spawns = parseSpawns()
        val result = ArrayList<ShopInfo>()
        try {
            val arr = JSONParser().parse(FileReader(ServerConstants.CONFIG_PATH + "shops.json")) as JSONArray
            for (o in arr) {
                val j = o as JSONObject
                val id = j["id"].toString().toInt()
                val npcs = j["npcs"].toString().split(',').mapNotNull { it.trim().toIntOrNull() }
                val locs = if (id == 9100) listOf(Location(3214, 3247, 0)) else npcs.flatMap { spawns[it] ?: emptyList() }.distinct()      // 9100: Eric, who stands in the Lumbridge general store
                val stock = j["stock"].toString().split('-').mapNotNull {
                    it.replace("{", "").replace("}", "").split(',').firstOrNull()?.trim()?.toIntOrNull()
                }.distinct()
                result.add(ShopInfo(id, j["title"].toString(), j["currency"].toString().toInt(), stock, locs))
            }
        } catch (e: Exception) { e.printStackTrace() }
        return result
    }

    /** The shops that can be walked to: they have a shopkeeper on the ground, on the free-to-play map (everywhere in members mode). */
    fun reachable(from: Player? = null): List<ShopInfo> {
        val karamja = from == null || from.questRepository.isComplete(content.data.Quests.PIRATES_TREASURE)       // the ship needs Pirate's Treasure
        val ok = shops.filter { s -> s.title != "Ava's Odds and Ends" && s.stock.isNotEmpty() && (karamja || s.locs.none { it.x in 2740..2960 && it.y in 2870..3200 }) && s.locs.any { it.z == 0 && !IdlePathing.isUnderground(it) && it !in IdleHubs.blocked && (IdleCatalog.members || IdleHubs.inF2pArea(it)) } }
        return ok.sortedBy { it.title.lowercase() }
    }

    fun nearestLoc(p: Player, s: ShopInfo): Location? =
        s.locs.filter { it.z == 0 && !IdlePathing.isUnderground(it) && it !in IdleHubs.blocked }.minByOrNull { it.getDistance(p.location) }

    fun whereText(p: Player, s: ShopInfo): String {
        val l = nearestLoc(p, s) ?: return "somewhere"
        return "${placeDesc(l)}, ${Math.round(l.getDistance(p.location))} tiles"
    }

    fun currencyName(currency: Int) = if (currency == 995) "gp" else getItemName(currency).lowercase()

    fun priceOf(currency: Int, itemId: Int): Int {
        val def = ItemDefinition.forId(itemId)
        return when (currency) {
            6529 -> def.getConfiguration(ItemConfigParser.TOKKUL_PRICE, 1)
            1464 -> def.getConfiguration(ItemConfigParser.ARCHERY_TICKET_PRICE, 1)
            4067 -> def.getConfiguration(ItemConfigParser.CASTLE_WARS_TICKET_PRICE, 1)
            else -> maxOf(def.value, 1)
        }
    }

    fun coinsOwned(p: Player, currency: Int) = p.inventory.getAmount(currency) + p.bank.getAmount(currency)

    private fun nearest(p: Player, locs: List<Location>): Pair<Location, Int>? {
        val best = locs.minByOrNull { it.getDistance(p.location) + if (it.z != p.location.z) 5 else 0 } ?: return null
        return best to Math.round(best.getDistance(p.location)).toInt()
    }

    /** Items matching [query] (or the nearest shops when empty), nearest first. */
    fun search(p: Player, query: String): Pair<String, List<Hit>> {
        val q = query.trim().lowercase()
        val hits = ArrayList<Hit>()
        if (q.isEmpty()) {
            for (s in shops) {
                val (loc, d) = nearest(p, s.locs) ?: continue
                hits.add(Hit(s, 0, loc, d, 0))
            }
            return "Nearest shops (type to search for an item)" to hits.sortedBy { it.dist }.take(40)
        }
        for (s in shops) {
            val (loc, d) = nearest(p, s.locs) ?: continue
            if (s.title.lowercase().contains(q)) hits.add(Hit(s, 0, loc, d, 0))
            for (id in s.stock) {
                if (id <= 0) continue
                val name = getItemName(id)
                if (name.lowercase().contains(q)) hits.add(Hit(s, id, loc, d, priceOf(s.currency, id)))
            }
        }
        return "Results for \"$q\"" to hits.sortedWith(compareBy({ it.dist }, { it.itemId })).take(60)
    }

    fun encode(shopId: Int, itemId: Int) = shopId * 1_000_000 + itemId

    /** Start a trip: take coins out of the bank, run to the shopkeeper, open the shop. */
    fun startTrip(p: Player, shopId: Int, itemId: Int) {
        val shop = shops.firstOrNull { it.id == shopId } ?: run { idleNotice(p, "Unknown shop."); return }
        val (loc, _) = nearest(p, shop.locs) ?: run { idleNotice(p, "${shop.title} has no known location."); return }
        val label = if (itemId > 0) "${getItemName(itemId)} at ${shop.title}" else shop.title
        val task = IdleTask(
            id = 0, category = IdleCategory.TRAVEL, group = "Shop", name = "Go to $label",
            skill = -1, level = 0, hubs = listOf(loc), behaviour = ShopTrip(shop.id, label),
            currency = shop.currency, deposit = false
        )
        IdleEngine.start(p, task)
    }
}

/** Arrives at the shopkeeper, then opens the shop and ends the idle. */
class ShopTrip(private val shopId: Int, private val label: String) : IdleBehaviour {
    override fun work(s: IdleSession): WorkResult {
        val p = s.player
        IdleEngine.stop(p, null)
        idleNotice(p, "You arrive: $label. The shop is open.")
        Shops.openId(p, shopId)
        return WorkResult.FINISHED
    }
}
