# Generates Server/data/configs/idle_chat.json: a large sheet of conversations for the living NPCs.
# Every conversation is a different combination of lines, so no two chats read the same.
import json, random, itertools, sys
random.seed(2009)
deco_pre = ["", "", "", "lol ", "haha ", "tbh ", "ngl ", "ok so ", "hey ", "yo ", "oi ", "hmm ", "btw ", "honestly ", "erm ", "ah "]
deco_suf = ["", "", "", " lol", " :)", " haha", " mate", " xd", " tho", " fr", " ...", " imo", " eh?", " anyway", " :P", "!!"]

T = {}
T["greeting"] = dict(
 open=["hey {b}, how's your day going?","yo {b}! long time no see","{b}! good to see you around {place}","oh hey {b}, didn't see you there","morning {b}, what are you up to?","evening {b}, still grinding?","hi {b}, you look busy","{b} my friend! how's the grind?","well if it isn't {b}","heya {b}, been waiting for you","{b}, you're back! thought you'd quit","sup {b}, anything new?","oi {b}, you got a sec?","hello {b}, nice weather today","{b}! you wouldn't believe my day"],
 reply=["pretty good thanks, just doing some {task}","can't complain, been busy with {skill}","same old same old, you know how it is","not bad, a bit tired of {place} though","doing great, level {level} {skill} now","hey {a}! yeah i'm just {task}","long day, but the xp is flowing","busy busy, so much {skill} to do","ha, you know me, always working","good, good, how about yourself?","been better, my {skill} is crawling","fine fine, the usual {task}","oh you know, living the dream","hey, yes! let me finish this {task} first","quiet day, which is nice"],
 follow=["glad to hear it","that's the spirit","nice, keep it up","ha, same here honestly","fair enough","sounds like a plan","you deserve a break soon","don't work too hard","good on you","that's how it goes"],
 close=["anyway, see you around {a}","right, back to it then","catch you later {a}","good luck out there","take care {a}","laters","i'll leave you to it","safe travels"])
T["skilling"] = dict(
 open=["how's the {skill} going {b}?","what level are you in {skill} now?","{b}, any tips for {skill}?","i'm trying to get {skill} up, any advice?","is {task} worth it for xp?","been doing {task} all morning","{b} do you also train {skill}?","my {skill} is only level {level}, so slow","is {place} any good for {skill}?","i heard {skill} is faster near {place}","{b}, how long have you been {task}?","tell me honestly, is {skill} boring for you?","how many levels to go in {skill}?","did you see the xp from {task}?"],
 reply=["level {level} now, slowly getting there","honestly {task} is decent for the xp","i just keep clicking and hoping","depends, {place} gets crowded","it is slow but steady, don't rush","i stuck with {task} the whole way","you need patience more than anything","i'm at {level} and it took forever","try a different spot, {place} works for me","bring plenty of supplies and you'll be fine","the first levels fly by, later it drags","i find it relaxing actually","it pays off, trust me","my tip: never stop for long"],
 follow=["good to know","i'll try that","makes sense","wow, that's quicker than i thought","hm, i might switch then","thanks, that's helpful","ok that's encouraging","yeah that matches what i read"],
 close=["thanks {a}, back to {task}","well, back to the grind","see you at the next level","time to get clicking","wish me luck","ok ok, off i go"])
T["combat"] = dict(
 open=["watch out, there's something nasty near {place}","{b}, have you fought around {place}?","i nearly died fighting at {place}","what do you eat when you fight?","{b}, how much hp do you have?","is my gear good enough for {place}?","i keep missing, so frustrating","you ever solo those big monsters?","did you see what dropped from that last kill?","i'm training {skill} by fighting, you?","first aid tip: bring food","how do you handle the big hitters?","{b}, do you fight with a shield?"],
 reply=["always carry food, i learned the hard way","level {level} {skill} helps a ton","gear matters more than you think","i fled twice yesterday, no shame","the drops are rubbish but the xp is fine","just keep your health up and be patient","the trick is to not fight tired","{place} is easy once you know the pattern","yeah i wear a full set, it helps","i'd avoid it until you hit level {level}","bones are good for prayer at least","you get used to the hits","careful, they hit harder than they look"],
 follow=["noted","good advice","i'll stock up on food","right, no more heroics","ha, fair point","thanks for the warning","that sounds sensible"],
 close=["stay safe {a}","good luck in there","don't die!","see you on the other side","off to fight then","i'll be careful"])
T["quest"] = dict(
 open=["did you finish the quest yet {b}?","i'm stuck on a quest, any hints?","which quest are you doing now?","{b}, quest points are worth it, right?","i can't find the right person for my quest","what did you get for finishing it?","the quest dialogue is so long","do you know where to find the quest items?","how many quest points do you have?","i still need dragon slayer eventually","quests are the real reward honestly","anyone know a quick quest?"],
 reply=["yeah, it took a while but worth it","talk to everyone twice, it helps","i did the easy ones first","the reward was decent for the time","you need items from {place} i think","i'm at {level} total quest points maybe","dialogue options matter, read them","just keep talking to the npc","it was fun actually","i skipped the long ones for now","bank your items first, trust me","the dragon one is a big step"],
 follow=["ah that's it, thanks","i'll go look at {place}","makes sense now","i keep forgetting that","ok, i'll try again","you're a lifesaver"],
 close=["good luck with the quest","see you at the end","off to find the npc","back to it","thanks {a}!"])
T["trade"] = dict(
 open=["how much are logs going for?","{b}, selling anything?","anyone buying ore?","what's the price of a pickaxe now?","i need coins, what sells fast?","do you flip items at the exchange?","i got a rare drop! what's it worth?","{b}, can you spare some coins?","buying food, any sellers?","grand exchange is crazy today","prices keep changing, hard to tell","should i sell or keep my loot?"],
 reply=["check the exchange, it fluctuates","i sold mine for a small profit","never sell your supplies too cheap","coins are tight for everyone","bank it and wait for a better price","ores always sell eventually","i don't flip, too risky for me","keep it, you'll need it later","food is always in demand","buy low sell high, easier said than done","ask at the exchange in varrock","i can lend a few coins, just a few"],
 follow=["good call","hm, i'll wait then","that's fair","i'll check the exchange","thanks for the tip","ok i'll keep it"],
 close=["happy trading {a}","see you at the exchange","gotta go sell","catch you later","good luck out there"])
T["banter"] = dict(
 open=["my feet hurt from all this walking","why do i always run out of inventory space?","i swear the bank is further every day","this place smells like fish","did you hear that noise?","i lost my favourite hat","sometimes i just stand and watch the clouds","what's the best food in the game?","i dreamed i was level 99 last night","the cows look suspicious today","do you ever wonder who's building all this?","i'm so bored of {task}","what's your favourite place in the world?","why is it always raining somewhere?","my back hurts, can npcs even get tired?"],
 reply=["same, my boots are worn out","that's inventory life","the bank is exactly where it was yesterday","it's the sea air, you get used to it","probably just the wind","you'll find it, it'll turn up","clouds are underrated","anything cooked beats raw, trust me","level 99 would be nice","those cows know something","i try not to think about it","at least it pays in xp","i like {place}, it's peaceful","let's go somewhere sunny then","we are the hardest working folk around"],
 follow=["ha, true","you said it","deep thoughts today","i needed that laugh","fair, fair","can't argue with that"],
 close=["see you around {a}","right, work calls","laters mate","stay cheerful","bye for now"])
T["lfg"] = dict(
 open=["anyone want to team up near {place}?","looking for a partner to train {skill}","{b}, want to fight together?","need a hand with {task}, anyone?","who's up for a quest run?","can someone show me the way to {place}?","heading to {place}, anyone coming?","i'm looking for a clan, any ideas?"],
 reply=["sure, i'll join you","i'm busy with {task} but later maybe","count me in for {place}","i can show you the way","let me bank first, then yes","not today, sorry {a}","always up for company","yeah why not, it's lonely out here"],
 follow=["great, let's go then","thanks, i appreciate it","meet you there","i'll wait here"],
 close=["see you at {place}","let's do it","lead the way","ok go go go"])
T["gossip"] = dict(
 open=["did you hear about the dragon on the island?","people say there's treasure buried near the park","apparently a wizard lost his key again","they say the inn has a secret room","i heard {b} reached a new level","somebody lost a whole stack of coins","rumour says the exchange will get busy","there was a dark wizard near the road","i saw a strange glow in the tower","someone said the cooks are short on eggs","a farmer needs help with his sheep","do you know the story of the old pirate?"],
 reply=["don't believe everything you hear","sounds like a rumour to me","well, i did see something odd","ha, that happens every week","that wizard is always losing things","interesting, tell me more","i'd go look but i'm busy","the pirate story is real, apparently","lots of coins, lots of thieves","people love to talk","i'll keep my eyes open","wouldn't surprise me at all"],
 follow=["we'll see","keep it quiet then","ha, that's a good one","who knows","ok, i'm intrigued"],
 close=["keep me posted","you didn't hear it from me","see you around","interesting times","bye {a}"])

convs = []
seen = set()
def add(kind, topic, lines):
    key = json.dumps(lines)
    if key in seen:
        return
    seen.add(key)
    convs.append({"t": topic, "k": kind, "l": lines})

for topic, d in T.items():
    combos = list(itertools.product(range(len(d["open"])), range(len(d["reply"])), range(len(d["follow"])), range(len(d["close"]))))
    random.shuffle(combos)
    for (o, r, f, c) in combos[:700]:
        pre = random.choice(deco_pre); suf = random.choice(deco_suf); suf2 = random.choice(deco_suf); pre2 = random.choice(deco_pre)
        l = [pre + d["open"][o] + suf, pre2 + d["reply"][r] + suf2, d["follow"][f] + random.choice(deco_suf)]
        if random.random() < 0.25:
            l.insert(2, random.choice(d["reply"]) + random.choice(deco_suf))
        if random.random() < 0.6:
            l.append(d["close"][c] + random.choice(deco_suf))
        add("pair", topic, l)

solo = ["i should bank soon, my inventory is almost full","one more {task} and i'm done... who am i kidding","level {level} {skill}, still a long way to go","this {task} is oddly relaxing","where did i leave my spare food?","if i get a rare drop today i'll celebrate","{place} again, never gets old","come on, give me a good drop","i wonder what's for dinner... ah right, it's {task}","note to self: buy more supplies","my {skill} is coming along nicely","time to move on to something new","nobody's around, just me and {task}","i could do this all day, and i do","stretch break... done, back to {task}","hm, was that a level up?","i hope the exchange has what i need","dear diary: {task} again today","if only the road to {place} were shorter","level {level}, not bad for a beginner","i bet the others are doing {skill} too","why do i keep forgetting my pickaxe?","humming a little tune while i work","this spot is so peaceful","another day, another {task}"]
for s in solo:
    for p in deco_pre[:10]:
        for q in deco_suf[:10]:
            add("solo", "solo", [p + s + q])
shout = ["Selling {item} cheap, check the exchange!","Buying {item}, good price!","LF partner for {skill} training near {place}","WTB food, paying well","Selling noted logs 100 each","Anyone selling ore? paying fair","Need coins for my next upgrade, trade me","Free hugs at {place}!","Looking for a quest buddy","Trading lobsters, bulk discount","Bank is busy today, patience please","Who wants to fight at {place}?"]
for s in shout:
    for p in deco_pre[:10]:
        for q in deco_suf[:10]:
            add("shout", "shout", [p + s + q])
gamble = ["Dicing! 55x2, hosting here, trusted host!","DOUBLING your money! trade me for 2x back, legit!!","Hot rolling 60+ wins x2, min bet 100k","Free gp giveaway, trade me first to join","Hosting flower poker, safe and fair","Flipping 50/50, all bets welcome","Dice bag in hand, bets open!","Double or nothing, 100% real, ask anyone!","Trust me, i give back double, no scam","Hosting dice 55x2, 20m stakes, vouched","Gambling here! Fair game, winners paid instantly","Send 1 get 2 back, trusted member","Come try your luck at the dice!","Bets open: odds 55, payout x2","Win big today! gamble here!"]
for s in gamble:
    for p in deco_pre:
        for q in deco_suf:
            add("gamble", "gamble", [p + s + q])
print(len(convs), "conversations", file=sys.stderr)
out = {"version": 1, "conversations": convs,
       "names_first": ["Iron","Rune","Mith","Addy","Bronze","Steel","Gold","Silver","Oak","Willow","Maple","Yew","Magic","Ash","Salty","Sunny","Misty","Dusty","Rusty","Mighty","Tiny","Big","Old","Wild","Lazy","Happy","Sleepy","Grumpy","Quick","Brave","Clever","Shady","Lucky","Gentle","Fierce","Quiet","Noble","Cheery","Smoky","Frosty"],
       "names_last": ["Wolf","Fox","Bear","Hawk","Crow","Fish","Miner","Smith","Cook","Chop","Axe","Pick","Knight","Mage","Archer","Thief","Monk","Druid","Pirate","Sailor","Farmer","Baker","Hunter","Ranger","Boar","Goat","Frog","Newt","Owl","Pike","Shrimp","Lobster","Dragon","Giant","Imp","Ghost","Cow","Sheep","Chick","Rat"]}
json.dump(out, open(sys.argv[1], "w"), separators=(",", ":"))
