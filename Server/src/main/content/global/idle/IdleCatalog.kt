package content.global.idle

import content.global.skill.cooking.CookableItems
import content.global.skill.crafting.TanningProduct
import content.global.skill.crafting.armour.LeatherCrafting
import content.global.skill.crafting.armour.SoftCraftPulse
import content.global.skill.crafting.gem.GemCutPulse
import content.global.skill.crafting.gem.Gems
import content.global.skill.cooking.StandardCookingPulse
import content.global.skill.firemaking.FireMakingPulse
import content.global.skill.firemaking.Log
import content.global.skill.fishing.FishingOption
import content.global.skill.fletching.log.CraftItemWithLogScript
import content.global.skill.fletching.log.LogCraftInfo
import content.global.skill.gather.mining.MiningNode
import content.global.skill.gather.woodcutting.WoodcuttingNode
import content.global.skill.herblore.Herbs
import content.global.skill.smithing.BarType
import content.global.skill.smithing.Bars
import content.global.skill.smithing.SmithingPulse
import content.global.skill.smithing.SmithingType
import content.global.skill.smithing.smelting.Bar
import content.global.skill.smithing.smelting.SmeltingPulse
import content.global.skill.prayer.Bones
import content.global.skill.thieving.Pickpockets
import content.global.skill.thieving.Stall
import core.api.getItemName
import core.game.interaction.IntType
import core.game.interaction.InteractionListeners
import core.game.node.entity.combat.equipment.WeaponInterface
import core.game.node.entity.skill.Skills
import core.game.node.item.Item
import core.game.world.map.Location
import org.rs09.consts.Items

private fun L(x: Int, y: Int, z: Int = 0) = Location(x, y, z)

/**
 * The full idle menu. Gathering, cooking, firemaking, prayer, herblore, crafting, fletching and thieving
 * entries are generated from the game's own skill tables, so every resource/product the skill supports is listed.
 */
object IdleCatalog {
    val tasks = ArrayList<IdleTask>()
    private var nextId = 1
    private val byId = HashMap<Int, IdleTask>()

    private val byKeyMap = HashMap<String, IdleTask>()
    fun get(id: Int): IdleTask? = byId[id]
    fun keyOf(t: IdleTask) = "${t.group}|${t.name}"
    fun byKey(k: String): IdleTask? = byKeyMap[k]

    private fun add(
        cat: IdleCategory, group: String, name: String, skill: Int, level: Int, hubs: List<Location>,
        behaviour: IdleBehaviour, tools: List<IntArray> = emptyList(), inputs: List<IdleInput> = emptyList(),
        food: Boolean = false, extra: List<Pair<Int, Int>> = emptyList()
    ): IdleTask {
        val t = IdleTask(nextId++, cat, group, name, skill, level, IdleHubs.usable(hubs), behaviour, tools, inputs, food, extra)
        tasks.add(t); byId[t.id] = t; byKeyMap.putIfAbsent("${group}|${name}", t)
        return t
    }

    // ---- F2P only: everything below is limited to what a free player can do ----
    /** Members mode (a members test server): every tree, ore, fish, bone, gem, pickpocket and stall is in the menu. */
    val members: Boolean = core.ServerConstants.IDLE_MEMBERS || System.getProperty("idlescape.members") != null
    val F2P_LOGS = setOf(1511, 1521, 1519, 1515)                      // normal, oak, willow, yew
    val F2P_ORES = setOf(434, 436, 438, 440, 453, 442, 444, 447, 449, 451) // clay..runite
    val F2P_FISH = setOf(317, 321, 327, 345, 349, 335, 331, 359, 377, 371) // shrimp..swordfish
    val F2P_RAW = F2P_FISH + setOf(2132, 2134, 2138)                  // + beef, rat meat, chicken
    val F2P_GEMS = setOf(1623, 1621, 1619, 1617)                      // sapphire, emerald, ruby, diamond
    val F2P_BONES = setOf(526, 532)
    private val F2P_PICKPOCKETS = setOf("MAN", "FARMER", "FEMALE_HAM_MEMBER", "MALE_HAM_MEMBER", "WARRIOR", "ROGUE", "GUARD")

    private val AXES = intArrayOf(1351, 1349, 1353, 1361, 1355, 1357, 1359, 6739)
    private val PICKAXES = intArrayOf(1265, 1267, 1269, 1273, 1271, 1275)

    // ---- hubs ----
    private val TREE_HUBS: Map<Int, List<Location>> = mapOf(
        1511 to listOf(L(3203, 3245), L(3004, 3372), L(3282, 3425)),
        2862 to listOf(L(2476, 3044)),
        1521 to listOf(L(3167, 3413), L(3205, 3240), L(2933, 3410), L(2724, 3500)),
        1519 to listOf(L(3087, 3232), L(2788, 3432), L(3023, 3270)),
        6333 to listOf(L(2822, 3081), L(2335, 3036)),
        1517 to listOf(L(2730, 3500), L(2672, 3306), L(2459, 3426)),
        6332 to listOf(L(2829, 3081), L(2820, 3079)),
        1515 to listOf(L(2714, 3463), L(3087, 3470), L(3205, 3500), L(2993, 3313)),
        1513 to listOf(L(2702, 3397), L(1580, 3480))
    )
    private val ALL_TREE_HUBS = TREE_HUBS.values.flatten().distinct()

    private val ROCK_HUBS: Map<Int, List<Location>> = mapOf(
        434 to listOf(L(2986, 3239), L(3290, 3363)),                                 // clay
        436 to listOf(L(3230, 3148), L(3285, 3366), L(2976, 3239)),                  // copper
        438 to listOf(L(3230, 3148), L(3285, 3366), L(2976, 3239)),                  // tin
        440 to listOf(L(3285, 3366), L(2976, 3239), L(3299, 3300), L(3040, 9772)),   // iron
        453 to listOf(L(3081, 3420), L(3040, 9738), L(2589, 3485)),                  // coal
        442 to listOf(L(3295, 3301), L(2589, 3485)),                                 // silver
        444 to listOf(L(2977, 3234), L(3296, 3281)),                                 // gold
        447 to listOf(L(3046, 9757), L(3281, 3366)),                                 // mithril
        449 to listOf(L(3041, 9765), L(3041, 9783)),                                 // adamant
        451 to listOf(L(3059, 9785)),                                                // runite
        1436 to listOf(L(2928, 4819)),                                               // rune essence
        668 to listOf(L(3050, 9690))                                                 // blurite
    )
    private val ALL_ROCK_HUBS = ROCK_HUBS.values.flatten().distinct()

    private val FISH_HUBS: Map<String, List<Location>> = mapOf(
        "net" to listOf(L(3087, 3228), L(3240, 3150), L(2845, 3429), L(3012, 3223)),
        "bait" to listOf(L(3087, 3228), L(3240, 3150), L(3105, 3433), L(2845, 3429)),
        "lure" to listOf(L(3105, 3433), L(2845, 3429), L(3240, 3150)),
        "cage" to listOf(L(2845, 3429), L(2924, 3178), L(3012, 3223)),
        "harpoon" to listOf(L(2845, 3429), L(2599, 3420), L(2924, 3178)),
        "fish" to listOf(L(2899, 3119))
    )

    private val RANGES = listOf(L(3273, 3180), L(2817, 3443), L(3211, 3215), L(3079, 3495))

    /** Banks to stand at for bank-side tasks (nearest to Lumbridge first). */
    fun bankSites(): List<Location> = IdleHubs.banks.let { b ->
        val out = ArrayList<Location>()
        for (l in b) { if (out.size >= 10) break; if (out.none { it.getDistance(l) < 45 }) out.add(l) }
        out
    }
    private fun rangeSites(): List<Location> = IdleHubs.ranges.ifEmpty { RANGES }.let { r ->
        val out = ArrayList<Location>()
        for (l in r) { if (out.size >= 8) break; if (out.none { it.getDistance(l) < 35 }) out.add(l) }
        out
    }
    /** The hand-picked place for the monster first (known to work), then the places from the world spawn table. */
    private fun monsterHubs(m: Monster): List<Location> = (listOf(m.hub) + IdleHubs.forNpcNames(listOf(m.name))).distinct()

    /** Every map object id the idle system cares about (used by the one-off map scan, ::idlescan). */
    fun interestingObjectIds(): Set<Int> {
        val ids = HashSet<Int>()
        WoodcuttingNode.values().forEach { ids.add(it.id) }
        MiningNode.values().forEach { ids.add(it.id) }
        Stall.values().forEach { ids.addAll(it.fullIDs) }
        return ids
    }

    // ---------------- Woodcutting ----------------
    private fun buildWoodcutting() {
        val byReward = WoodcuttingNode.values().filter { !it.isFarming && (members || it.reward in F2P_LOGS) }.groupBy { it.reward }
        for ((reward, nodes) in byReward.entries.sortedBy { e -> e.value.minOf { it.level } }) {
            val lvl = nodes.minOf { it.level }
            val name = getItemName(reward).replace(" logs", "").replace("Logs", "Normal").trim()
            add(IdleCategory.SKILLING, "Woodcutting", "Chop ${getItemName(reward)}", Skills.WOODCUTTING, lvl,
                IdleHubs.forObjects(nodes.map { it.id }, TREE_HUBS[reward] ?: ALL_TREE_HUBS), GatherObject(nodes.map { it.id }.toSet(), "Chop down"), tools = listOf(AXES))
        }
    }

    // ---------------- Mining ----------------
    private fun buildMining() {
        val byReward = MiningNode.values().filter { (members || it.reward in F2P_ORES) }.groupBy { it.reward }
        for ((reward, nodes) in byReward.entries.sortedBy { e -> e.value.minOf { it.level } }) {
            val lvl = nodes.minOf { it.level }
            val ids = nodes.map { it.id }.toSet()
            val hubs = IdleHubs.forObjects(nodes.map { it.id }, ROCK_HUBS[reward] ?: ALL_ROCK_HUBS)
            add(IdleCategory.SKILLING, "Mining", "Mine ${getItemName(reward)}", Skills.MINING, lvl, hubs,
                GatherObject(ids, "Mine"), tools = listOf(PICKAXES))
        }
    }

    // ---------------- Fishing ----------------
    private fun buildFishing() {
        for (opt in FishingOption.values()) {
            for (fish in opt.fish) {
                if (!members && fish.id !in F2P_FISH) continue
                val tools = mutableListOf(intArrayOf(opt.tool))
                val inputs = ArrayList<IdleInput>()
                if (opt.bait != null) inputs.add(IdleInput(opt.bait, 1, 500))
                val lvl = maxOf(opt.level, fish.level)
                val optionName = opt.option
                add(IdleCategory.SKILLING, "Fishing", "Fish ${getItemName(fish.id)} (${optionName})", Skills.FISHING, lvl,
                    IdleHubs.forFishing(optionName).ifEmpty { FISH_HUBS[optionName] ?: FISH_HUBS["net"]!! },
                    InteractNpc({ n -> n.name.equals("Fishing spot", true) && n.definition.hasAction(optionName) }, optionName),
                    tools = tools, inputs = inputs)
            }
        }
    }

    // ---------------- Firemaking ----------------
    private fun buildFiremaking() {
        for (log in Log.values()) {
            val id = log.logId
            if (!members && id !in F2P_LOGS) continue
            add(IdleCategory.SKILLING, "Firemaking", "Burn ${getItemName(id)}", Skills.FIREMAKING, log.level,
                listOf(L(3185, 3436)), FireRunBehaviour(id), tools = listOf(intArrayOf(Items.TINDERBOX_590)), inputs = listOf(IdleInput(intArrayOf(id), 1, 27)))
        }
    }

    // ---------------- Cooking ----------------
    private fun buildCooking() {
        for (c in CookableItems.values()) {
            if (!members && c.raw !in F2P_RAW) continue
            add(IdleCategory.SKILLING, "Cooking", "Cook ${getItemName(c.raw)}", Skills.COOKING, c.level, rangeSites(),
                BatchBehaviour(intArrayOf(c.raw), { sc -> sc.name.contains("range", true) || sc.name.equals("Fire", true) || sc.name.contains("stove", true) }) { s, n, sc ->
                    core.api.submitIndividualPulse(s.player, StandardCookingPulse(s.player, sc, c.raw, c.cooked, n))
                }, inputs = listOf(IdleInput(intArrayOf(c.raw), 1, 28)))
        }
    }

    // ---------------- Prayer ----------------
    private fun buildPrayer() {
        for (b in Bones.values()) {
            val id = b.itemId
            if (!members && id !in F2P_BONES) continue
            add(IdleCategory.SKILLING, "Prayer", "Bury ${getItemName(id)}", Skills.PRAYER, 1, bankSites(),
                BatchBehaviour(intArrayOf(id)) { s, _, _ ->
                    val item = s.player.inventory.getItem(Item(id)) ?: return@BatchBehaviour
                    InteractionListeners.run(id, IntType.ITEM, "bury", s.player, item)
                }, inputs = listOf(IdleInput(intArrayOf(id), 1, 28)))
        }
    }

    // ---------------- Fletching ----------------
    private fun buildFletching() {
        for (info in LogCraftInfo.values()) {
            val log = info.logItemId
            if ((!members && log !in F2P_LOGS) || info.name.endsWith("STOCK")) continue
            add(IdleCategory.SKILLING, "Fletching", "Make ${getItemName(info.finishedItemId)}", Skills.FLETCHING, info.level, bankSites(),
                BatchBehaviour(intArrayOf(log)) { s, n, _ -> CraftItemWithLogScript(s.player, info, n).invoke() },
                tools = listOf(intArrayOf(Items.KNIFE_946)), inputs = listOf(IdleInput(intArrayOf(log), 1, 27)))
        }
    }

    // ---------------- Fletching: stringing bows, headless arrows, tipped arrows ----------------
    private fun buildFletchingExtras() {
        val f2pBows = setOf("SHORT_BOW", "LONG_BOW", "OAK_SHORTBOW", "OAK_LONGBOW", "WILLOW_SHORTBOW", "WILLOW_LONGBOW", "YEW_SHORTBOW", "YEW_LONGBOW")
        for (info in content.global.skill.fletching.stringing.StringableCraftInfo.values()) {
            if (info.name !in f2pBows) continue
            val unstrung = info.unstrungItemId
            add(IdleCategory.SKILLING, "Fletching", "String ${getItemName(info.strungItemId)}", Skills.FLETCHING, info.level, bankSites(),
                BatchBehaviour(intArrayOf(unstrung), alsoNeed = intArrayOf(1777)) { s, n, _ ->
                    content.global.skill.fletching.stringing.StringItemScript(s.player, info, n).invoke()
                }, inputs = listOf(IdleInput(intArrayOf(unstrung), 1, 14), IdleInput(intArrayOf(1777), 1, 14)))
        }
        add(IdleCategory.SKILLING, "Fletching", "Make headless arrows", Skills.FLETCHING, 1, bankSites(),
            BatchBehaviour(intArrayOf(52), alsoNeed = intArrayOf(314)) { s, n, _ ->
                content.global.skill.fletching.arrow.HeadlessArrowCraftScript(s.player, 314, maxOf(1, (n + 14) / 15)).invoke()
            }, inputs = listOf(IdleInput(intArrayOf(52), 1, 300), IdleInput(intArrayOf(314), 1, 300)))
        for (info in content.global.skill.fletching.arrow.ArrowCraftInfo.values()) {
            if (info.name !in setOf("BRONZE_ARROW", "IRON_ARROW", "STEEL_ARROW", "MITHRIL_ARROW", "ADAMANT_ARROW", "RUNE_ARROW")) continue
            add(IdleCategory.SKILLING, "Fletching", "Make ${getItemName(info.arrowItemId)}", Skills.FLETCHING, info.level, bankSites(),
                BatchBehaviour(intArrayOf(53), alsoNeed = intArrayOf(info.tipItemId)) { s, n, _ ->
                    content.global.skill.fletching.arrow.TippedArrowCraftScript(s.player, info, maxOf(1, (n + 14) / 15)).invoke()
                }, inputs = listOf(IdleInput(intArrayOf(53), 1, 300), IdleInput(intArrayOf(info.tipItemId), 1, 300)))
        }
    }

    // ---------------- Herblore: cleaning herbs (needs the Druidic Ritual quest) ----------------
    private fun buildHerblore() {
        for (h in Herbs.values()) {
            val grimy = h.herb.id
            val t = add(IdleCategory.SKILLING, "Herblore", "Clean ${getItemName(grimy)}", Skills.HERBLORE, h.level, bankSites(),
                BatchBehaviour(intArrayOf(grimy)) { s, _, _ ->
                    val item = s.player.inventory.getItem(Item(grimy)) ?: return@BatchBehaviour
                    InteractionListeners.run(grimy, IntType.ITEM, "clean", s.player, item)
                }, inputs = listOf(IdleInput(intArrayOf(grimy), 1, 28)))
            tasks.remove(t)
            val g = IdleTask(t.id, t.category, t.group, t.name, t.skill, t.level, t.hubs, t.behaviour, t.tools, t.inputs, needsQuest = content.data.Quests.DRUIDIC_RITUAL)
            tasks.add(g); byId[g.id] = g; byKeyMap["${g.group}|${g.name}"] = g
        }
    }

    // ---------------- Crafting (gem cutting) ----------------
    private fun buildCrafting() {
        for (g in Gems.values()) {
            val uncut = g.uncut.id
            if (!members && uncut !in F2P_GEMS) continue
            add(IdleCategory.SKILLING, "Crafting", "Cut ${getItemName(uncut)}", Skills.CRAFTING, g.level, bankSites(),
                BatchBehaviour(intArrayOf(uncut)) { s, n, _ ->
                    s.player.pulseManager.run(GemCutPulse(s.player, g.uncut, n, g))
                }, tools = listOf(intArrayOf(Items.CHISEL_1755)), inputs = listOf(IdleInput(intArrayOf(uncut), 1, 28)))
        }
    }

    // ---------------- Crafting (tanning + soft leather) ----------------
    private fun buildLeather() {
        // the tanner Ellis in Al Kharid: hides in, leather out, coins per hide
        val tanner = listOf(L(3274, 3191))
        for (tp in TanningProduct.values()) {
            if (tp != TanningProduct.SOFT_LEATHER && tp != TanningProduct.HARD_LEATHER) continue
            val cost = when (tp) { TanningProduct.SOFT_LEATHER -> 1; TanningProduct.HARD_LEATHER -> 3; else -> 20 }
            add(IdleCategory.SKILLING, "Crafting", "Tan ${getItemName(tp.item)} into ${getItemName(tp.product)}", Skills.CRAFTING, 1, tanner,
                BatchBehaviour(intArrayOf(tp.item), alsoNeed = intArrayOf(995)) { s, n, _ ->
                    TanningProduct.tan(s.player, minOf(n, s.player.inventory.getAmount(995) / cost), tp)
                }, inputs = listOf(IdleInput(intArrayOf(tp.item), 1, 26), IdleInput(intArrayOf(995), cost, cost * 26)))
        }
        for (sl in LeatherCrafting.SoftLeather.values()) {
            add(IdleCategory.SKILLING, "Crafting", "Make ${getItemName(sl.product.id)}", Skills.CRAFTING, sl.level, bankSites(),
                BatchBehaviour(intArrayOf(LeatherCrafting.LEATHER), alsoNeed = intArrayOf(LeatherCrafting.THREAD.id)) { s, n, _ ->
                    s.player.pulseManager.run(SoftCraftPulse(s.player, Item(LeatherCrafting.LEATHER), sl, n))
                }, tools = listOf(intArrayOf(LeatherCrafting.NEEDLE)),
                inputs = listOf(IdleInput(intArrayOf(LeatherCrafting.LEATHER), 1, 22), IdleInput(intArrayOf(LeatherCrafting.THREAD.id), 1, 4)))
        }
    }


    // ---------------- Smithing: smelt bars at a furnace, hammer them into gear at an anvil ----------------
    private fun spreadSites(l: List<Location>): List<Location> {
        val out = ArrayList<Location>()
        for (x in l) { if (out.size >= 8) break; if (out.none { it.getDistance(x) < 30 }) out.add(x) }
        return out
    }

    private fun buildSmithing() {
        val furnaces = spreadSites(IdleHubs.furnaces.filter { it.z == 0 }).ifEmpty { listOf(L(3226, 3254), L(3109, 3499)) }
        val anvils = spreadSites(IdleHubs.anvils.filter { it.z == 0 }).ifEmpty { listOf(L(3188, 3426), L(3082, 3496)) }
        val f2pBars = listOf(Bar.BRONZE, Bar.IRON, Bar.SILVER, Bar.STEEL, Bar.GOLD, Bar.MITHRIL, Bar.ADAMANT, Bar.RUNITE)
        for (bar in f2pBars) {
            val ores = bar.ores
            val per = ores.sumOf { it.amount }
            val batches = maxOf(1, 28 / per)
            val first = ores[0].id
            val others = ores.drop(1).map { it.id }.toIntArray()
            add(IdleCategory.SKILLING, "Smithing", "Smelt ${getItemName(bar.product.id)}", Skills.SMITHING, bar.level, furnaces,
                BatchBehaviour(intArrayOf(first), { sc -> sc.name.equals("Furnace", true) }, alsoNeed = others) { s, n, _ ->
                    core.api.submitIndividualPulse(s.player, SmeltingPulse(s.player, null, bar, n))
                }, inputs = ores.map { IdleInput(intArrayOf(it.id), it.amount, it.amount * batches) })
        }
        val allowed = setOf(SmithingType.TYPE_DAGGER, SmithingType.TYPE_AXE, SmithingType.TYPE_MACE, SmithingType.TYPE_MEDIUM_HELM, SmithingType.TYPE_SWORD,
            SmithingType.TYPE_SCIMITAR, SmithingType.TYPE_LONGSWORD, SmithingType.TYPE_FULL_HELM, SmithingType.TYPE_SQUARE_SHIELD, SmithingType.TYPE_WARHAMMER,
            SmithingType.TYPE_BATTLE_AXE, SmithingType.TYPE_CHAINBODY, SmithingType.TYPE_KITE_SHIELD, SmithingType.TYPE_TWO_HAND_SWORD,
            SmithingType.TYPE_PLATE_SKIRT, SmithingType.TYPE_PLATELEG, SmithingType.TYPE_PLATEBODY)
        val metals = setOf("BRONZE", "IRON", "STEEL", "MITHRIL", "ADAMANT", "RUNE", "RUNITE")
        for (b in Bars.values()) {
            if (b.barType.name !in metals || b.smithingType !in allowed) continue
            val need = b.smithingType.required
            val barId = b.barType.barType
            add(IdleCategory.SKILLING, "Smithing", "Smith ${getItemName(b.product)}", Skills.SMITHING, b.level, anvils,
                BatchBehaviour(intArrayOf(barId), { sc -> sc.name.equals("Anvil", true) }) { s, n, _ ->
                    val times = n / need
                    if (times > 0) s.player.pulseManager.run(SmithingPulse(s.player, Item(b.product, times), b, times))
                }, tools = listOf(intArrayOf(Items.HAMMER_2347)), inputs = listOf(IdleInput(intArrayOf(barId), need, need * maxOf(1, 28 / need))))
        }
        buildCannonballs(furnaces)
    }

    /** Cannonballs: a steel bar and the ammo mould at a furnace (members: needs the Dwarf Cannon quest). */
    private fun buildCannonballs(furnaces: List<Location>) {
        if (!members) return
        val t = IdleTask(nextId++, IdleCategory.SKILLING, "Smithing", "Smelt cannonballs", Skills.SMITHING, 35, IdleHubs.usable(furnaces),
            BatchBehaviour(intArrayOf(IdleCannon.STEEL_BAR), { sc -> sc.name.equals("Furnace", true) }) { s, n, _ ->
                core.api.submitIndividualPulse(s.player, CannonballPulse(s.player, n))
            }, listOf(intArrayOf(IdleCannon.MOULD)), listOf(IdleInput(intArrayOf(IdleCannon.STEEL_BAR), 1, 27)),
            needsQuest = content.data.Quests.DWARF_CANNON)
        tasks.add(t); byId[t.id] = t; byKeyMap.putIfAbsent("${t.group}|${t.name}", t)
    }

    // ---------------- Runecrafting: the free-to-play altars ----------------
    private fun buildRunecrafting() {
        val altars = listOf(
            Triple(content.global.skill.runecrafting.Altar.AIR, 1, 1438), Triple(content.global.skill.runecrafting.Altar.MIND, 2, 1448),
            Triple(content.global.skill.runecrafting.Altar.WATER, 5, 1444), Triple(content.global.skill.runecrafting.Altar.EARTH, 9, 1440),
            Triple(content.global.skill.runecrafting.Altar.FIRE, 14, 1442), Triple(content.global.skill.runecrafting.Altar.BODY, 20, 1446))
        for ((altar, level, talisman) in altars) {
            val ruin = altar.ruin ?: continue
            val t = add(IdleCategory.SKILLING, "Runecrafting", "Craft ${altar.name.lowercase().replaceFirstChar { it.uppercase() }} runes", Skills.RUNECRAFTING, level, listOf(ruin.base),
                RuneCraftBehaviour(altar), tools = listOf(intArrayOf(talisman)), inputs = listOf(IdleInput(intArrayOf(7936, 1436), 1, 28)))
            tasks.remove(t); tasks.add(IdleTask(t.id, t.category, t.group, t.name, t.skill, t.level, t.hubs, t.behaviour, t.tools, t.inputs,
                needsQuest = content.data.Quests.RUNE_MYSTERIES)).also { byId[t.id] = tasks.last(); byKeyMap["${t.group}|${t.name}"] = tasks.last() }
        }
    }

    // ---------------- Agility (members): the obstacle courses, run lap after lap ----------------
    private fun buildAgility() {
        if (!members) return
        add(IdleCategory.SKILLING, "Agility", "Gnome Stronghold course", Skills.AGILITY, 1, listOf(L(2474, 3436)),
            AgilityCourse(listOf(2295 to "Walk-across", 2285 to "Climb-over", 35970 to "Climb", 2312 to "Walk-on", 2314 to "Climb-down", 2286 to "Climb-over", 4058 to "Squeeze-through")))
        add(IdleCategory.SKILLING, "Agility", "Barbarian Outpost course", Skills.AGILITY, 35, listOf(L(2552, 3561)),
            AgilityCourse(listOf(20210 to "Squeeze-through", 43526 to "Swing-on", 43595 to "Walk-across", 43533 to "Walk-across", 43597 to "Climb-over", 1948 to "Climb-over")))
        add(IdleCategory.SKILLING, "Agility", "Wilderness course", Skills.AGILITY, 52, listOf(L(2998, 3921)),
            AgilityCourse(listOf(2288 to "Squeeze-through", 2283 to "Swing-on", 37704 to "Cross", 2297 to "Walk-across", 2328 to "Climb")), food = true)
    }

    // ---------------- Slayer ----------------
    private fun buildSlayer() {
        add(IdleCategory.SKILLING, "Slayer", "Slayer task (from the masters in Varrock)", Skills.SLAYER, 1, listOf(IdleSlayer.INN), SlayerTaskBehaviour(), food = true)
    }

    // ---------------- Thieving ----------------
    private fun buildThieving() {
        val spots = mapOf(
            "Man" to listOf(L(3222, 3218), L(3093, 3248)),
            "Farmer" to listOf(L(3080, 3250)), "Female H.A.M. member" to listOf(L(3165, 9625)), "Male H.A.M. member" to listOf(L(3165, 9625)),
            "Warrior" to listOf(L(3293, 3174)), "Rogue" to listOf(L(3295, 3930)), "Cave goblin" to listOf(L(2570, 9850)),
            "Master Farmer" to listOf(L(3080, 3250)), "Guard" to listOf(L(2965, 3380), L(2660, 3307)),
            "Fremennik citizen" to listOf(L(2665, 3680)), "Bearded Pollnivnian bandit" to listOf(L(3340, 2990)),
            "Desert bandit" to listOf(L(3174, 2985)), "Knight of Ardougne" to listOf(L(2656, 3303)),
            "Yanille watchman" to listOf(L(2570, 3090)), "Menaphite thug" to listOf(L(3345, 2796)),
            "Paladin" to listOf(L(2656, 3303)), "Gnome" to listOf(L(2470, 3430)), "Hero" to listOf(L(2656, 3303))
        )
        for (p in Pickpockets.values()) {
            if (!members && p.name !in F2P_PICKPOCKETS) continue
            val label = p.name.lowercase().split('_').joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }
            val ids = p.ids.toSet()
            val hubs = IdleHubs.forNpcIds(ids).ifEmpty { spots.entries.firstOrNull { it.key.replace(" ", "").equals(label.replace(" ", ""), true) }?.value
                ?: spots.values.flatten().distinct() }
            add(IdleCategory.SKILLING, "Thieving", "Pickpocket $label", Skills.THIEVING, p.requiredLevel, hubs,
                InteractNpc({ n -> n.id in ids }, "Pickpocket", bankWhenFull = false), food = true)
        }
        val stallHubs = listOf(L(3079, 3250), L(2661, 3310), L(2668, 3312), L(3079, 3248))
        for (st in Stall.values()) {
            if (!members && st != Stall.TEA_STALL) continue
            add(IdleCategory.SKILLING, "Thieving", "Steal from ${st.name.lowercase().replace('_', ' ')}", Skills.THIEVING, st.level,
                IdleHubs.forObjects(st.fullIDs, stallHubs), GatherObject(st.fullIDs.toSet(), "Steal-from"), food = false)
        }
    }

    // ---------------- Combat ----------------
    private class Monster(val name: String, val hub: Location, val minHp: Int, val loot: IntArray = intArrayOf(), val bury: Boolean = true)

    /** Every F2P monster worth fighting. The work sites come from the NPC spawn table (the hub here is only a fallback). */
    // Left out on purpose: Moss giant. Its spawn area (Varrock sewers west) has no walking route in this map data (checked with the
    // route planner), so a character could never get there. (Earth warriors are behind the Edgeville Dungeon monkey bars: Agility 15.)
    private val MONSTERS = listOf(
        Monster("Chicken", L(3233, 3295), 1, intArrayOf(Items.FEATHER_314)),
        Monster("Cow", L(3258, 3270), 1, intArrayOf(Items.COWHIDE_1739)),
        Monster("Goblin", L(3250, 3240), 3),
        Monster("Rat", L(3234, 9867), 1),
        Monster("Giant rat", L(3234, 9867), 5),
        Monster("Imp", L(3109, 3162), 5),
        Monster("Man", L(3222, 3218), 5),
        Monster("Mugger", L(3095, 3246), 5),
        Monster("Scorpion", L(3298, 3290), 10),
        Monster("Giant spider", L(3171, 9890), 12),
        Monster("Al-Kharid warrior", L(3293, 3174), 12),
        Monster("Barbarian", L(3081, 3419), 15),
        Monster("Skeleton", L(3100, 9908), 25),
        Monster("Hobgoblin", L(3084, 3495), 20),
        Monster("Guard", L(2965, 3380), 20),
        Monster("Dark wizard", L(3226, 3368), 20),
        Monster("Zombie", L(3149, 9900), 22),
        Monster("Highwayman", L(3277, 3395), 20),
        Monster("Earth warrior", L(3118, 9975), 30),
        Monster("Hill Giant", L(3106, 9836), 30, intArrayOf(Items.BIG_BONES_532)),
        Monster("Black knight", L(3016, 3513), 30),
        Monster("Ice warrior", L(3053, 9582), 45),
        Monster("Lesser demon", L(3000, 3840), 50)
    )

    /** Names of all F2P monsters (the catalog lists exactly these). */
    val monsterNames: List<String> get() = MONSTERS.map { it.name }

    /** The giants live behind a locked door (the Edgeville Dungeon's brass-key door): the character carries the brass key. */
    /** Earth warriors are behind the Edgeville Dungeon monkey bars: Agility 15 (like in the game). */
    private fun monsterLevels(m: Monster): List<Pair<Int, Int>> = if (m.name == "Earth warrior") listOf(Skills.AGILITY to 15) else emptyList()

    private fun giantKeys(m: Monster): List<IntArray> =
        if (m.name.contains("giant", true)) listOf(intArrayOf(Items.BRASS_KEY_983)) else emptyList()

    private fun buildCombat() {
        val styles = listOf(
            Triple("Attack", Skills.ATTACK, WeaponInterface.STYLE_ACCURATE),
            Triple("Strength", Skills.STRENGTH, WeaponInterface.STYLE_AGGRESSIVE),
            Triple("Defence", Skills.DEFENCE, WeaponInterface.STYLE_DEFENSIVE)
        )
        for (m in MONSTERS) {
            for ((label, skill, style) in styles) {
                add(IdleCategory.COMBAT, "Melee - $label", "${m.name}", Skills.HITPOINTS, m.minHp, monsterHubs(m),
                    CombatBehaviour(listOf(m.name), style, m.loot, m.bury), tools = giantKeys(m), food = true, extra = monsterLevels(m))
            }
            // magic: a staff, the runes, and the best strike / bolt / blast spell for the magic level (autocast)
            add(IdleCategory.COMBAT, "Magic", m.name, Skills.MAGIC, 1, monsterHubs(m),
                MagicCombat(listOf(m.name), m.loot), tools = listOf(STAVES) + giantKeys(m), inputs = RUNES.map { IdleInput(intArrayOf(it), 1, 2000) }, food = true)
            // ranged needs a bow in the bank/inventory and arrows
            add(IdleCategory.COMBAT, "Ranged", m.name, Skills.RANGE, maxOf(1, m.minHp / 2), monsterHubs(m),
                RangedCombat(listOf(m.name), m.loot), tools = listOf(BOWS), inputs = listOf(IdleInput(ARROWS, 1, 500)), food = true)
        }
        if (members) { buildCannon(); buildFarming() }
    }

    /** Farming runs (members): one task per kind of patch, with the seeds it takes. */
    private fun buildFarming() {
        for (type in listOf(content.global.skill.farming.PatchType.ALLOTMENT, content.global.skill.farming.PatchType.HERB_PATCH, content.global.skill.farming.PatchType.FLOWER_PATCH,
            content.global.skill.farming.PatchType.HOPS_PATCH, content.global.skill.farming.PatchType.BUSH_PATCH, content.global.skill.farming.PatchType.TREE_PATCH, content.global.skill.farming.PatchType.FRUIT_TREE_PATCH)) {
            val seeds = content.global.skill.farming.Plantable.values().filter { it.applicablePatch == type }
            val minLevel = seeds.minOfOrNull { it.requiredLevel } ?: 1
            val hubs = IdleFarm.SPOTS.filter { it.patch.type == type }.map { it.loc }
            add(IdleCategory.SKILLING, "Farming", "Run: ${type.name.lowercase().replace('_', ' ').replace(" patch", "")}s", Skills.FARMING, minLevel, hubs, FarmRunBehaviour(type),
                tools = listOf(intArrayOf(5341), intArrayOf(5343), intArrayOf(952)), inputs = listOf(IdleInput(seeds.map { it.itemID }.toIntArray(), 1, 40)))
        }
    }

    /** Cannoning (members): the Dwarf multicannon at monsters picked for Ranged levels or for money, needs the Dwarf Cannon quest. */
    private fun buildCannon() {
        val need = content.data.Quests.DWARF_CANNON
        fun addQ(cat: IdleCategory, group: String, name: String, skill: Int, level: Int, hubs: List<Location>, b: IdleBehaviour,
                 tools: List<IntArray>, inputs: List<IdleInput>, food: Boolean = false, currency: Int = 0, deposit: Boolean = true) {
            val t = IdleTask(nextId++, cat, group, name, skill, level, IdleHubs.usable(hubs), b, tools, inputs, food, emptyList(), currency, deposit, needsQuest = need)
            tasks.add(t); byId[t.id] = t; byKeyMap.putIfAbsent("${t.group}|${t.name}", t)
        }
        val parts = IdleCannon.PARTS.map { intArrayOf(it) }
        addQ(IdleCategory.COMBAT, "Ranged - Cannon", "Buy a Dwarf cannon (Nulodion, 750,000 gp)", Skills.RANGE, 1, listOf(IdleCannon.NULODION),
            BuyCannonBehaviour(), emptyList(), emptyList(), currency = 995, deposit = false)
        addQ(IdleCategory.COMBAT, "Ranged - Cannonball runner", "Run cannonballs to my cannoning bot", Skills.RANGE, 1, listOf(L(3222, 3218)),
            CannonRunnerBehaviour(), emptyList(), listOf(IdleInput(intArrayOf(IdleCannon.BALL), 1, Int.MAX_VALUE)))
        for ((name, kind) in IdleCannon.SPOTS) {
            val m = MONSTERS.firstOrNull { it.name == name } ?: continue
            val note = if (kind == "money") "money" else "Ranged levels"
            addQ(IdleCategory.COMBAT, "Ranged - Cannon", "$name ($note)", Skills.RANGE, 1, monsterHubs(m),
                CannonCombat(listOf(m.name), m.loot), parts + giantKeys(m), listOf(IdleInput(intArrayOf(IdleCannon.BALL), 1, 150)), food = true)
        }
    }

    val STAVES = intArrayOf(1389, 1381, 1383, 1385, 1387)                    // magic staff, staves of air / water / earth / fire
    /** air, water, earth, fire, mind, chaos, death: everything the free-to-play strike, bolt and blast spells use */
    val RUNES = intArrayOf(556, 555, 557, 554, 558, 562, 560)
    /** Modern-spellbook autocast ids with the Magic level each needs (free-to-play: Wind Strike ... Fire Blast). */
    val MAGIC_SPELLS = listOf(1 to 1, 4 to 5, 6 to 9, 8 to 13, 10 to 17, 14 to 23, 17 to 29, 20 to 35, 24 to 41, 27 to 47, 33 to 53, 38 to 59)
    val BOWS = intArrayOf(841, 839, 843, 845, 849, 847, 853, 851, 857, 855, 861, 859)
    val ARROWS = intArrayOf(882, 884, 886, 888, 890, 892)

    init {
        buildWoodcutting(); buildMining(); buildFishing(); buildFiremaking(); buildCooking(); buildPrayer()
        buildFletching(); buildFletchingExtras(); buildHerblore(); buildCrafting(); buildLeather(); buildSmithing(); buildRunecrafting(); buildAgility(); buildSlayer(); buildThieving()
        buildCombat(); buildQuests(); buildAuto()
    }

    // ---------------- F2P quests ----------------
    private fun buildQuests() {
        for ((q, prefer, plan) in IdleQuests.entries()) {
            val hub = IdleQuests.startHub[q] ?: continue
            if ((q == content.data.Quests.DWARF_CANNON || q == content.data.Quests.PRIEST_IN_PERIL) && !members) continue
            val t = IdleTask(nextId++, IdleCategory.QUESTS, "Quests (F2P)", q.questName, -1, 1, listOf(hub), QuestBehaviour(q, prefer, plan), quest = q)
            tasks.add(t); byId[t.id] = t; byKeyMap.putIfAbsent("${t.group}|${t.name}", t)
        }
    }

    // ---------------- Auto: the best task for the level, from the items owned ----------------
    private object AutoBehaviour : IdleBehaviour { override fun work(s: IdleSession) = WorkResult.DONE }

    private fun buildAuto() {
        val groups = tasks.filter { (it.category == IdleCategory.SKILLING || it.category == IdleCategory.COMBAT) && !it.group.startsWith("Quests") && !it.group.contains("runner") }
            .map { it.category to it.group }.distinct()
        for ((cat, g) in groups) {
            val t = IdleTask(nextId++, cat, g, "AUTO - best for my level", -1, 1, emptyList(), AutoBehaviour, autoGroup = g)
            tasks.add(t); byId[t.id] = t; byKeyMap.putIfAbsent("${t.group}|${t.name}", t)
        }
    }
}

/** Ranged combat: equips a bow and arrows before fighting, then behaves like melee combat. */
class RangedCombat(private val names: List<String>, private val loot: IntArray) : IdleBehaviour {
    private val inner = CombatBehaviour(names, WeaponInterface.STYLE_RAPID, loot, true)

    private fun equip(s: IdleSession) {
        val p = s.player
        for (id in IdleCatalog.BOWS) {
            if (p.equipment.containsAtLeastOneItem(id)) break
            if (p.inventory.contains(id, 1) && p.inventory.remove(Item(id, 1))) { p.equipment.add(Item(id, 1), true, false); break }
        }
        // the best arrows the Ranged level allows (the game's own rule: bronze/iron 1, steel 5, mithril 20, adamant 30, rune 40)
        val lvl = p.skills.getStaticLevel(core.game.node.entity.skill.Skills.RANGE)
        val need = mapOf(882 to 1, 884 to 1, 886 to 5, 888 to 20, 890 to 30, 892 to 40)
        val best = IdleCatalog.ARROWS.filter { (need[it] ?: 1) <= lvl && (p.inventory.contains(it, 1) || p.equipment.containsAtLeastOneItem(it)) }.lastOrNull() ?: return
        val n = p.inventory.getAmount(best)
        if (n > 0 && p.inventory.remove(Item(best, n))) p.equipment.add(Item(best, n), true, false)
    }

    override fun onArrive(s: IdleSession) { equip(s); inner.onArrive(s) }
    override fun onBanked(s: IdleSession) { equip(s); inner.onBanked(s) }
    override fun work(s: IdleSession): WorkResult {
        val p = s.player
        if (IdleCatalog.ARROWS.none { p.equipment.containsAtLeastOneItem(it) || p.inventory.contains(it, 1) }) return WorkResult.NEED_BANK
        equip(s)
        return inner.work(s)
    }
}


/** Magic combat: wields a staff and autocasts the best free-to-play attack spell for the Magic level, then fights like melee. */
class MagicCombat(names: List<String>, loot: IntArray) : IdleBehaviour {
    private val inner = CombatBehaviour(names, WeaponInterface.STYLE_ACCURATE, loot, true)

    private fun equipStaff(s: IdleSession) {
        val p = s.player
        if (IdleCatalog.STAVES.any { p.equipment.containsAtLeastOneItem(it) }) return
        for (id in IdleCatalog.STAVES) {
            if (p.inventory.contains(id, 1) && p.inventory.remove(Item(id, 1))) { p.equipment.add(Item(id, 1), true, false); break }
        }
    }

    private fun chooseSpell(s: IdleSession) {
        val p = s.player
        val lvl = p.skills.getStaticLevel(core.game.node.entity.skill.Skills.MAGIC)
        val id = IdleCatalog.MAGIC_SPELLS.lastOrNull { it.second <= lvl }?.first ?: return
        val cur = p.properties.autocastSpell
        if (cur == null || cur.spellId != id) {
            val spell = core.game.node.entity.player.link.SpellBookManager.SpellBook.MODERN.getSpell(id) as? core.game.node.entity.combat.spell.CombatSpell ?: return
            p.properties.autocastSpell = spell
        }
    }

    override fun onArrive(s: IdleSession) { equipStaff(s); inner.onArrive(s); chooseSpell(s) }
    override fun onBanked(s: IdleSession) { equipStaff(s); inner.onBanked(s); chooseSpell(s) }
    override fun work(s: IdleSession): WorkResult {
        val p = s.player
        if (IdleCatalog.RUNES.any { p.inventory.getAmount(it) <= 0 }) { s.activity = "Out of runes, going to the bank"; return WorkResult.NEED_BANK }
        equipStaff(s)
        if (s.tickCount % 20 == 0) chooseSpell(s)
        return inner.work(s)
    }
}


/**
 * One free-to-play runecrafting altar: take essence and the talisman from the bank, walk to the mysterious ruins, use the
 * talisman on them (this takes you inside), craft the runes at the altar, leave by the portal, repeat.
 */
class RuneCraftBehaviour(private val altar: content.global.skill.runecrafting.Altar) : IdleBehaviour {
    /** Walk up to an object (an altar or a portal stands on a blocked tile: the movement stops next to it). */
    private fun walkUp(s: IdleSession, node: core.game.node.scenery.Scenery) {
        s.lastIssued = s.tickCount
        s.player.pulseManager.run(object : core.game.interaction.MovementPulse(s.player, node, core.game.interaction.DestinationFlag.OBJECT) { override fun pulse(): Boolean = true })
    }

    private val essence = intArrayOf(7936, 1436)
    private fun essenceCount(p: core.game.node.entity.player.Player) = essence.sumOf { p.inventory.getAmount(it) }
    private fun inside(p: core.game.node.entity.player.Player): Boolean {
        val end = altar.ruin?.end ?: return false
        return p.location.z == end.z && p.location.getDistance(end) < 40.0
    }

    override fun work(s: IdleSession): WorkResult {
        val p = s.player
        val ruin = altar.ruin ?: return WorkResult.DONE
        // the "use talisman on the ruins" action can leave a finished script behind that would make us look busy for ever
        if (!p.walkingQueue.isMoving && !p.pulseManager.hasPulseRunning() && p.scripts.getActiveScript() != null && s.tickCount - s.lastIssued > 6) { p.scripts.reset(); p.pulseManager.clear() }
        if (p.scripts.interactTarget != null && !p.walkingQueue.isMoving && s.tickCount - s.lastIssued > 8) { p.scripts.reset() }
        if (isBusy(p) || p.locks.isInteractionLocked) { if (inside(p)) s.activity = "Busy at the ${altar.name.lowercase()} altar"; return WorkResult.CONTINUE }
        if (s.tickCount - s.lastIssued < 3) return WorkResult.CONTINUE
        if (inside(p)) {
            if (essenceCount(p) <= 0) {
                val portal = nearestScenery(s, 40) { it.id == altar.portal }
                if (portal == null) { s.activity = "Looking for the way out of the ${altar.name.lowercase()} altar"; return WorkResult.NO_TARGET }
                if (portal.location.getDistance(p.location) > 3.0) { s.activity = "Walking to the portal"; walkUp(s, portal); return WorkResult.CONTINUE }
                s.activity = "Leaving the ${altar.name.lowercase()} altar"
                useScenery(s, portal, "use")
                return WorkResult.CONTINUE
            }
            val obj = nearestScenery(s, 40) { it.id == altar.objectId }
            if (obj == null) { s.activity = "Looking for the ${altar.name.lowercase()} altar"; return WorkResult.NO_TARGET }
            if (obj.location.getDistance(p.location) > 3.0) { s.activity = "Walking to the ${altar.name.lowercase()} altar"; walkUp(s, obj); return WorkResult.CONTINUE }
            s.activity = "Crafting ${altar.name.lowercase()} runes (${essenceCount(p)} essence)"
            interact(s, obj, "Craft-rune")
            return WorkResult.CONTINUE
        }
        // outside: need essence, then use the talisman on the ruins
        if (essenceCount(p) <= 0) { s.activity = "Out of essence, going to the bank"; return WorkResult.NEED_BANK }
        // the ruins are a multi-state object: the map holds the parent, the game table lists its children
        val ruins = nearestScenery(s, 30) { o -> o.id in ruin.objectIds || (try { o.definition.childrenIds?.any { c -> c in ruin.objectIds } } catch (e: Exception) { false }) == true }
        if (ruins == null) { s.activity = "Looking for the mysterious ruins"; return WorkResult.NO_TARGET }
        if (ruins.location.getDistance(p.location) > 3.5) { s.activity = "Walking to the mysterious ruins"; s.api.walkTo(ruins.location); s.lastIssued = s.tickCount; return WorkResult.CONTINUE }
        val tali = altar.talisman?.item ?: return WorkResult.DONE
        val item = p.inventory.getItem(Item(tali.id)) ?: run { s.activity = "No ${altar.name.lowercase()} talisman, going to the bank"; return WorkResult.NEED_BANK }
        s.activity = "Using the talisman on the ruins"
        s.lastIssued = s.tickCount
        val target = try { ruins.getChild(p) } catch (e: Exception) { null } ?: ruins
        InteractionListeners.run(item, target, IntType.SCENERY, p)
        return WorkResult.CONTINUE
    }
}
