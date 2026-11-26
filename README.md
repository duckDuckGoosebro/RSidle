# Idle Scape

An offline idle adventure. Everything you do goes through the **Idle Menu** that replaces the chatbox: pick a
task, pick where to do it, and your character **walks** there, works, banks, eats when hurt and repeats until you
stop it. Hire bots (up to 10) that go on their own idle adventures. There is no teleporting: everyone walks,
opens doors and gates, and climbs stairs and ladders.

Clicking the world to walk or interact is disabled on purpose. The menu is the only way to act.

## Play

**Friends (no installs, no downloads):** extract the zip, double-click **`Launch Idle Scape.bat`**. A small
"Starting Idle Scape" box appears while the hidden game server boots, then the game opens. Nothing else opens.
Close the game window to quit (it saves). See `PLAYER-README.txt`.

**From source:** install a JDK 17+, put the game files in `Server/data/cache/`, double-click
`Launch Idle Scape.bat` (the first start builds the game with `Build.ps1`).

At the login screen type any name and any password: a new name creates a new character (that is where you
choose your name). New characters start in Lumbridge with 10,000 gp and starter tools in their bank.

## Making a zip to share

```powershell
.\Make-Shareable-Zip.ps1            # builds, bundles its own Java, writes dist\IdleScape.zip
.\Make-Shareable-Zip.ps1 -NoCache   # same, without the game files
```

The zip contains its own trimmed Java runtime, so friends install nothing. The server listens only on the
player's own PC (127.0.0.1), so there is no firewall prompt and nobody else can connect.

## The Idle Menu

| Tab | What it does |
|-----|--------------|
| Skilling / Combat / Money | Every tree, rock, fish, log, food, bone, herb, gem, fletching product, thieving target, stall, agility course, melee/ranged monster and profit task. **Blue** = you can do it now, **black** = missing level or items (hover for why). Click a blue task, then pick **where** to do it: the first place listed is the closest to Lumbridge (best for low levels); every other place in the world is listed with its distance and nearest bank |
| Shops | Type an item or shop name: where it is sold, the price and how many tiles away. Click it and the character fetches coins from the bank, walks there and opens the shop |
| Travel | Walk anywhere (about 45 towns, guilds, mines and dungeons), nearest first |
| Bots | Hire bots by typing a name + Enter (10,000 gp for the first, each extra costs 60% more, max 10). Each shows what it is doing, where, and how far from you. Click one: the screen switches to that bot and the other tabs command it. Rename or dismiss from its row. Click **You** to switch back |
| Chat | Normal chat (click "Idle Menu" to return) |

A status panel at the top of the screen is always on: what the character you are watching is doing, where it is
heading and how many tiles away, what comes next, run energy, HP, inventory, bank trips, XP and time.

All banks are linked: you and every bot use one shared bank, and bots borrow your tools.
Run energy drains 40% slower than normal. If there is no walking route to a place (for example an island) the
task skips to the next place or stops with a message; it never teleports.

## Layout

| Path | Contents |
|------|----------|
| `Server/` | Game server (Kotlin/Java, Maven). Idle system: `Server/src/main/content/global/idle/` |
| `Client/` | Game client (Java). Idle Menu: `Client/client/src/main/java/rt4/IdleMenu.java`, launcher: `Client/client/src/main/java/idlescape/Launcher.java` |
| `Launch Idle Scape.bat` | The one launcher |
| `Build.ps1`, `Make-Shareable-Zip.ps1` | Build / package |
| `Server/data/configs/idle_hubs.json` | Work-site map data (trees, rocks, banks, ranges...). Regenerate: `java -Didlescape.scan=1 -jar Server/server.jar` |
| `Server/worldprops/default.conf` | Server settings (`idle_menu_only = true` locks click-to-walk) |
| `rename-project.ps1` | `-Name "Your Name"` renames the game everywhere |

Developer testing: start the server with `-Didlescape.dev=1` for helper commands, or
`-Didlescape.autotest=wood|fish|both` to run bots headlessly and log their progress.

## License

AGPL-3.0, see `LICENSE` and `NOTICE.md`.
