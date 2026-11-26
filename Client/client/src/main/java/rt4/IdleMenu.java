package rt4;

import plugin.api.API;
import plugin.api.WindowMode;

import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.event.MouseWheelListener;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * The Idle Menu: replaces the chatbox, plus an always-visible live status overlay.
 * The server pushes everything as special game messages (prefix {@link #PREFIX}); they never reach the chat log.
 *
 *  - Skilling / Combat: first pick a skill (or combat style), then a task; blue rows can be started, black rows can't
 *    (hover for why). Clicking a blue task opens the location chooser (the first place is the default, closest to Lumbridge).
 *  - Quests: the F2P quests; click one to see its level and items needed (blue = you have it), then start it.
 *  - Banks: walk to any bank.   Travel: go anywhere (nearest first).
 *  - Catalog: every F2P monster; kill one to unlock its page and switch its drops on or off.
 *  - Bots: hire bots (type a name, Enter), see what they are doing and how far away, select one to control it,
 *    rename or dismiss it. The other tabs then act on the selected character.
 *  - Status overlay (top of the game view, always on): what the selected character is doing, where it is going
 *    (with distance), and live stats.
 */
public final class IdleMenu {
    public static final String PREFIX = "@@IDLE@@";

    private static final String[] TABS = {"Skill", "Fight", "Quest", "Bank", "Trip", "Bots", "Mobs", "Diary", "NPC", "Shop", "Farm", "Custom", "Chat"};
    private static final int QUEST_TAB = 2, BANK_TAB = 3, TRAVEL_TAB = 4, BOTS_TAB = 5, CATALOG_TAB = 6, CHAT_TAB = 8, GE_TAB = 7, WHERE = 9, DIARY_TAB = 10, NPC_TAB = 11, SHOP_TAB = 12, FARM_TAB = 13, CUSTOM_TAB = 14, HISCORE = 15, NLISTS = 16;   // GE_TAB has no tab: it opens when you arrive at the Varrock Grand Exchange
    // "Pick your character" menu: opens for a new account (mode "new") and when a bot is hired (mode "hire")
    private static final String[] CLASSES = {"Summoner", "Miner", "Runecrafter", "Fisher", "Woodcutter", "Cook", "Smith", "Fletcher", "Crafter", "Firemaker", "Thief", "Ranger", "Mage", "Tank", "Warrior", "Priest", "Herbalist", "Runner", "Farmer", "Hunter", "Slayer", "Builder", "Fighter", "Brute"};
    private static final String[] CLASS_INFO = {"Summoning 5", "Mining 5", "Runecrafting 5", "Fishing 5", "Woodcutting 5", "Cooking 5", "Smithing 5", "Fletching 5", "Crafting 5", "Firemaking 5", "Thieving 5", "Ranged 5", "Magic 5", "Defence 5", "Attack, Strength 5", "Prayer 5", "Herblore 5", "Agility 5", "Farming 5", "Hunter 5", "Slayer 5", "Construction 5", "Attack 5", "Strength 5"};
    private static final int CLS_W = 156, CLS_H = 26, CLS_ROWS = 8;
    private static int clsX(int i) { return CM_X + 8 + (i / CLS_ROWS) * (CLS_W + 4); }
    private static int clsY(int i) { return CM_Y + 40 + (i % CLS_ROWS) * 30; }
    private static boolean classOpen = false;
    private static boolean hiscoreOpen = false; private static long hiscoreAt = 0; private static int hiscoreScroll = 0;
    private static boolean hereOpen = false;      // arrival prompt: what to do at the place the character just walked to
    private static String hereLabel = "";
    private static final java.util.List<String[]> hereOpts = new ArrayList<>();   // {taskId, hub, text}
    private static String classMode = "new";
    private static String classBot = "";
    private static boolean geSell = false;      // Grand Exchange mode
    private static String geQty = "1";          // 1, 10, 100, 1000, all
    private static String geSearch = "";        // item search / bank filter text
    private static long geDirtyAt = 0;

    private static final int BG = 0xD8CDAA, BORDER = 0x5A4A32, HEADER_BG = 0xC4B68C, TAB_ON = 0xEFE6C8, TAB_OFF = 0xB0A173;
    private static final int BLUE = 0x0000FF, BLACK = 0x000000, GREY = 0x6B6B6B, GOLD = 0x7A4A00, ACTIVE_BG = 0xA9D9A0, HOVER_BG = 0xE8DFC0;
    private static final int ROW_H = 13;

    private static final class Row {
        int id; boolean ok; int level; String group = "", name = "", reason = ""; boolean header;
    }

    private static final List<List<Row>> data = new ArrayList<>();
    private static List<Row> whereRows = new ArrayList<>();
    private static boolean whereActive = false;
    private static int whereTask = 0;
    private static List<Row> building = null;
    private static int buildingCat = 0;
    private static int category = 0;
    private static int activeId = 0;
    private static String controlling = "you";
    private static boolean buryOn = true;       // combat option: bury the bones picked up (all characters)
    private static boolean teleOn = false;      // use teleport spells for long trips (needs the Magic level and the runes)
    private static boolean customNaming = false; private static String customName = "";
    private static int lastShopRow = -1, shopSel = 0; private static long lastShopClick = 0;
    private static boolean progOn = false;      // auto progression: buy better gear at the Grand Exchange
    private static boolean slayGearOn = true;   // Bots tab: buy and use the Slayer equipment a task needs
    private static boolean restockOn = true;   // a new task first runs to the bank and restocks
    private static boolean idleOff = false;     // idle mode off: the menu folds away and the character is fully yours
    private static boolean gearOn = true;       // wear the best gear for each job
    private static long homeReadyAt = 0;        // when the home teleport is available again (client clock)
    private static String notice = "";
    private static long noticeUntil = 0;
    private static final int[] scroll = new int[16];
    private static boolean listenersAdded = false;
    private static long lastRefresh = 0;
    private static String hoverReason = "";
    private static int mouseX = -1, mouseY = -1;
    private static String botInput = "";        // Bots: name for hire / rename
    private static int renameIndex = 0;         // 0 = hiring, >0 = renaming that bot (1-based)
    private static int confirmDismiss = 0;
    private static final ConcurrentLinkedQueue<String> outbox = new ConcurrentLinkedQueue<>();
    private static final ConcurrentLinkedQueue<int[]> clicks = new ConcurrentLinkedQueue<>();

    // live status overlay
    private static String hudHeadline = "", hudDoing = "", hudGoing = "", hudStats = "";
    private static long hudAt = 0;

    static { for (int i = 0; i < NLISTS; i++) data.add(new ArrayList<>()); }

    private IdleMenu() {}

    // ---------- message intake (called from Chat.add) ----------

    /** @return true if the message was an idle-menu message and must not reach the chat log. */
    public static boolean onMessage(String text) {
        if (text == null) return false;
        int at = text.indexOf(PREFIX);
        if (at < 0) return false;
        String body = text.substring(at + PREFIX.length());
        try {
            String[] p = body.split("\\|", -1);
            switch (p[0]) {
                case "T": // live status: headline|doing|going|stats   (empty = no task running)
                    hudHeadline = p.length > 1 ? p[1] : "";
                    hudDoing = p.length > 2 ? p[2] : "";
                    hudGoing = p.length > 3 ? p[3] : "";
                    hudStats = p.length > 4 ? p[4] : "";
                    hudAt = System.currentTimeMillis();
                    break;
                case "O": // option: O|bury|0/1, O|gear|0/1, O|home|secondsLeft
                    if (p.length > 2 && "bury".equals(p[1])) buryOn = "1".equals(p[2]);
                    else if (p.length > 2 && "gear".equals(p[1])) gearOn = "1".equals(p[2]);
                    else if (p.length > 2 && "tele".equals(p[1])) teleOn = "1".equals(p[2]);
                    else if (p.length > 2 && "mode".equals(p[1])) idleOff = !"1".equals(p[2]);
                    else if (p.length > 2 && "restock".equals(p[1])) restockOn = "1".equals(p[2]);
                    else if (p.length > 2 && "slaygear".equals(p[1])) slayGearOn = "1".equals(p[2]);
                    else if (p.length > 2 && "prog".equals(p[1])) progOn = "1".equals(p[2]);
                    else if (p.length > 4 && "ge".equals(p[1])) { geSell = "1".equals(p[2]); geQty = p[3]; if (geDirtyAt == 0) geSearch = p[4]; }
                    else if (p.length > 2 && "home".equals(p[1])) homeReadyAt = System.currentTimeMillis() + Long.parseLong(p[2]) * 1000L;
                    break;
                case "K": // K|open : a new account picks its character
                    classOpen = true; classMode = "new"; classBot = "";
                    break;
                case "H": // H|place : a new arrival prompt (the options follow as h|id|hub|text)
                    hereOpts.clear(); hereLabel = p.length > 1 ? p[1] : ""; hereOpen = false;
                    break;
                case "h":
                    if (p.length > 3) { hereOpts.add(new String[]{p[1], p[2], p[3]}); hereOpen = true; }
                    break;
                case "G": // G|open : the character reached the Grand Exchange
                    category = GE_TAB; lastRefresh = 0; whereActive = false; geDirtyAt = 0;
                    break;
                case "C":
                    controlling = p.length > 1 ? p[1] : "you";
                    break;
                case "B":
                    buildingCat = Integer.parseInt(p[1]);
                    building = new ArrayList<>();
                    break;
                case "L":
                    if (building == null) break;
                    Row r = new Row();
                    r.id = Integer.parseInt(p[1]);
                    r.ok = "1".equals(p[2]);
                    r.level = Integer.parseInt(p[3]);
                    r.group = p[4];
                    r.name = p[5];
                    r.reason = p.length > 6 ? p[6] : "";
                    building.add(r);
                    break;
                case "M":
                    notice = body.substring(2);
                    noticeUntil = System.currentTimeMillis() + 9000;
                    break;
                case "E":
                    if (building != null) {
                        List<Row> withHeaders = new ArrayList<>();
                        String lastGroup = null;
                        for (Row row : building) {
                            if (!row.group.equals(lastGroup)) {
                                Row h = new Row();
                                h.header = true; h.name = row.group;
                                withHeaders.add(h);
                                lastGroup = row.group;
                            }
                            withHeaders.add(row);
                        }
                        if (buildingCat == WHERE) {
                            Row back = new Row();
                            back.id = -1; back.ok = true; back.name = "<< Back to the list"; back.level = -1;
                            withHeaders.add(0, back);
                            whereRows = withHeaders;
                            whereTask = Integer.parseInt(p[2]);
                            whereActive = true;
                            scroll[WHERE] = 0;
                        } else if (buildingCat >= 0 && buildingCat < NLISTS) {
                            data.set(buildingCat, withHeaders);
                            activeId = Integer.parseInt(p[2]);
                        }
                        building = null;
                    }
                    break;
            }
        } catch (Exception ignored) { }
        return true;
    }

    // ---------- keyboard (Shops search box / Bots name box) ----------

    public static boolean capturesKeys() {
        return client.gameState == 30 && (classOpen || category == BOTS_TAB || category == GE_TAB || (category == CUSTOM_TAB && customNaming));
    }

    public static void onKeyTyped(char c) {
        if (classOpen) return;
        if (c < 32 || c >= 127) return;
        if (category == GE_TAB && geSearch.length() < 24) { geSearch += c; geDirtyAt = System.currentTimeMillis(); }
        else if (category == CUSTOM_TAB && customNaming && customName.length() < 24 && (Character.isLetterOrDigit(c) || c == ' ')) { customName += c; }
        else if (category == BOTS_TAB && botInput.length() < 12 && (Character.isLetterOrDigit(c) || c == ' ')) { botInput += c; }
    }

    public static void onKeyPressed(int code) {
        if (classOpen) { if (code == KeyEvent.VK_ESCAPE && "hire".equals(classMode)) classOpen = false; return; }
        if (category == GE_TAB) {
            if (code == KeyEvent.VK_BACK_SPACE && geSearch.length() > 0) { geSearch = geSearch.substring(0, geSearch.length() - 1); geDirtyAt = System.currentTimeMillis(); }
            else if (code == KeyEvent.VK_ESCAPE && geSearch.length() > 0) { geSearch = ""; geDirtyAt = System.currentTimeMillis(); }
        } else if (category == CUSTOM_TAB && customNaming) {
            if (code == KeyEvent.VK_BACK_SPACE && customName.length() > 0) customName = customName.substring(0, customName.length() - 1);
            else if (code == KeyEvent.VK_ESCAPE) { customNaming = false; customName = ""; }
            else if (code == KeyEvent.VK_ENTER && customName.trim().length() > 0) { send("::idlerec save " + customName.trim()); customNaming = false; customName = ""; lastRefresh = 0; }
        } else if (category == BOTS_TAB) {
            if (code == KeyEvent.VK_BACK_SPACE && botInput.length() > 0) botInput = botInput.substring(0, botInput.length() - 1);
            else if (code == KeyEvent.VK_ESCAPE) { botInput = ""; renameIndex = 0; }
            else if (code == KeyEvent.VK_ENTER && botInput.trim().length() > 0) {
                if (renameIndex > 0) send("::idlebot rename " + renameIndex + " " + botInput.trim());
                else { classOpen = true; classMode = "hire"; classBot = botInput.trim(); }
                botInput = ""; renameIndex = 0; lastRefresh = 0;
            }
        }
    }

    // ---------- geometry ----------

    private static int px() { return 7; }
    private static int py() { return API.GetWindowMode() == WindowMode.FIXED ? 345 : GameShell.canvasHeight - 158; }
    private static int pw() { return 496; }
    private static int ph() { return 118; }

    private static void ensureListeners() {
        if (listenersAdded || GameShell.canvas == null) return;
        listenersAdded = true;
        API.AddMouseListener(new MouseAdapter() {
            @Override public void mouseMoved(MouseEvent e) { mouseX = GameShell.stretchX(e.getX()); mouseY = GameShell.stretchY(e.getY()); }
            @Override public void mouseDragged(MouseEvent e) { mouseX = GameShell.stretchX(e.getX()); mouseY = GameShell.stretchY(e.getY()); }
            @Override public void mouseExited(MouseEvent e) { mouseX = -1; mouseY = -1; }
            @Override public void mousePressed(MouseEvent e) {
                if (e.getButton() == MouseEvent.BUTTON1) clicks.add(new int[]{GameShell.stretchX(e.getX()), GameShell.stretchY(e.getY())});
            }
        });
        API.AddMouseWheelListener(new MouseWheelListener() {
            @Override public void mouseWheelMoved(MouseWheelEvent e) {
                if (hiscoreOpen) { hiscoreScroll += e.getWheelRotation() * 2; return; }
                if (client.gameState != 30 || category == CHAT_TAB) return;
                int x = GameShell.stretchX(e.getX()), y = GameShell.stretchY(e.getY());
                if (x >= px() && x < px() + pw() && y >= py() && y < py() + ph()) {
                    scroll[whereActive ? WHERE : category] += e.getWheelRotation() * 3;
                }
            }
        });
    }

    private static int listIndex() { return whereActive ? WHERE : category; }

    private static List<Row> currentRows() { return whereActive ? whereRows : data.get(category); }

    private static int tabCat(int i) { return i == TABS.length - 1 ? CHAT_TAB : (i == 7 ? DIARY_TAB : (i == 8 ? NPC_TAB : (i == 9 ? SHOP_TAB : (i == 10 ? FARM_TAB : (i == 11 ? CUSTOM_TAB : i))))); }

    private static int tabWidth(int i) { return Fonts.p11Full.getStringWidth(JagString.of(TABS[i])) + 4; }

    // ---------- per-frame ----------

    /** Called every frame after the interfaces were rendered. */
    // ---- the welcome banner: big block letters, shown for about three seconds after logging in ----
    private static long welcomeStart = 0;
    private static final String[][] GLYPH = {
        {"A", "01110", "10001", "10001", "11111", "10001", "10001", "10001"},
        {"C", "01111", "10000", "10000", "10000", "10000", "10000", "01111"},
        {"D", "11110", "10001", "10001", "10001", "10001", "10001", "11110"},
        {"E", "11111", "10000", "10000", "11110", "10000", "10000", "11111"},
        {"I", "11111", "00100", "00100", "00100", "00100", "00100", "11111"},
        {"L", "10000", "10000", "10000", "10000", "10000", "10000", "11111"},
        {"M", "10001", "11011", "10101", "10101", "10001", "10001", "10001"},
        {"O", "01110", "10001", "10001", "10001", "10001", "10001", "01110"},
        {"P", "11110", "10001", "10001", "11110", "10000", "10000", "10000"},
        {"S", "01111", "10000", "10000", "01110", "00001", "00001", "11110"},
        {"T", "11111", "00100", "00100", "00100", "00100", "00100", "00100"},
        {"W", "10001", "10001", "10001", "10101", "10101", "11011", "10001"},
    };

    private static String[] glyph(char c) {
        for (String[] g : GLYPH) if (g[0].charAt(0) == c) return g;
        return null;
    }

    private static int bigWidth(String s, int px) { return s.length() * 6 * px - px; }

    private static void drawBigText(String s, int cx, int top, int px, int color) {
        int x0 = cx - bigWidth(s, px) / 2;
        for (int i = 0; i < s.length(); i++) {
            String[] g = glyph(s.charAt(i));
            if (g == null) continue;
            for (int row = 0; row < 7; row++) for (int col = 0; col < 5; col++) {
                if (g[row + 1].charAt(col) != '1') continue;
                int x = x0 + i * 6 * px + col * px, y = top + row * px;
                API.FillRect(x + 2, y + 2, px, px, 0x201000, 0);     // shadow
                API.FillRect(x, y, px, px, color, 0);
            }
        }
    }

    private static void drawWelcome() {
        if (welcomeStart == 0) welcomeStart = System.currentTimeMillis();
        long age = System.currentTimeMillis() - welcomeStart;
        if (age > 3500) return;
        int cx = GameShell.canvasWidth / 2;
        drawBigText("WELCOME TO", cx, 40, 3, 0xFFD030);
        drawBigText("IDLESCAPE", cx, 40 + 28, 4, 0xFF8000);
    }

    public static void draw() {
        if (client.gameState != 30) { welcomeStart = 0; return; }
        drawWelcome();
        drawInner();
        if (classOpen) drawClassMenu();
        if (hereOpen && !idleOff) drawHereMenu();
        if (hiscoreOpen) drawHiscores();
    }

    private static final int HM_X = 126, HM_W = 260;
    private static int hereH() { return 44 + hereOpts.size() * 20; }
    private static final int HS_X = 20, HS_Y = 8, HS_W = 600, HS_H = 330;
    private static final String[] HS_TABS = {"All", "Attack", "Defence", "Strength", "Hitpoints", "Ranged", "Prayer", "Magic", "Cooking", "Woodcut", "Fletch", "Fishing", "Firemake", "Crafting", "Smithing", "Mining", "Herblore", "Agility", "Thieving", "Slayer", "Farming", "Runecraft", "Hunter", "Construct", "Summon"};
    private static int hiscoreSkill = -1;
    private static boolean hiscoreWho = false;
    private static int hsTabX(int i) { return HS_X + 8 + (i % 9) * 65; }
    private static int hsTabY(int i) { return HS_Y + 26 + (i / 9) * 17; }

    private static void drawHiscores() {
        long now = System.currentTimeMillis();
        if (now - hiscoreAt > 3000) { hiscoreAt = now; send("::idlehiscore"); }
        API.FillRect(HS_X, HS_Y, HS_W, HS_H, BG, 0);
        API.DrawRect(HS_X, HS_Y, HS_W, HS_H, BORDER);
        API.FillRect(HS_X + 1, HS_Y + 1, HS_W - 2, 20, HEADER_BG, 0);
        Fonts.p12Full.renderCenter(JagString.of("HI-SCORES"), HS_X + HS_W / 2, HS_Y + 15, GOLD, -1);
        Fonts.p11Full.renderLeft(JagString.of("[X]"), HS_X + HS_W - 28, HS_Y + 15, 0xB00000, -1);
        for (int i = 0; i < HS_TABS.length; i++) {
            int tx = hsTabX(i), ty = hsTabY(i);
            boolean on = i - 1 == hiscoreSkill;
            API.FillRect(tx, ty, 62, 15, on ? ACTIVE_BG : TAB_OFF, 0);
            API.DrawRect(tx, ty, 62, 15, BORDER);
            Fonts.p11Full.renderCenter(JagString.of(HS_TABS[i]), tx + 31, ty + 12, on ? BLUE : BLACK, -1);
        }
        int[] cx = {HS_X + 10, HS_X + 46, HS_X + 190, HS_X + 262, HS_X + 392, HS_X + 450, HS_X + 524};
        List<Row> rows = data.get(HISCORE);
        int top = HS_Y + 92;
        if (!rows.isEmpty() && rows.get(0).id == -1) {
            String[] h = rows.get(0).name.split("\\|", -1);
            for (int k = 0; k < h.length && k < cx.length; k++) Fonts.p11Full.renderLeft(JagString.of(h[k]), cx[k], top - 6, BLUE, -1);
        }
        int per = 11;
        int first = (!rows.isEmpty() && rows.get(0).id == -1) ? 1 : 0;
        int n = rows.size() - first;
        int max = Math.max(0, n - per);
        if (hiscoreScroll > max) hiscoreScroll = max;
        if (hiscoreScroll < 0) hiscoreScroll = 0;
        for (int i = 0; i < per && i + hiscoreScroll < n; i++) {
            Row r = rows.get(first + i + hiscoreScroll);
            String[] f = r.name.split("\\|", -1);
            int y = top + 12 + i * 17;
            boolean you = f.length > 6 && "you".equals(f[6]);
            boolean hover = mouseX >= HS_X + 4 && mouseX < HS_X + HS_W - 4 && mouseY >= y - 12 && mouseY < y + 4 && r.id != 0;
            if (you || hover) API.FillRect(HS_X + 4, y - 12, HS_W - 8, 16, HOVER_BG, 0);
            for (int k = 0; k < f.length && k < cx.length; k++) Fonts.p11Full.renderLeft(JagString.of(f[k]), cx[k], y, you ? GOLD : BLACK, -1);
        }
        Fonts.p11Full.renderCenter(JagString.of("Pick a skill above  -  click a name to see all their levels  -  wheel scrolls  -  click outside to close  -  " + n + " rows"), HS_X + HS_W / 2, HS_Y + HS_H - 6, GREY, -1);
    }

    private static void drawHereMenu() {
        int hy = 40, hh = hereH();
        API.FillRect(HM_X, hy, HM_W, hh, BG, 0);
        API.DrawRect(HM_X, hy, HM_W, hh, BORDER);
        API.FillRect(HM_X + 1, hy + 1, HM_W - 2, 18, HEADER_BG, 0);
        Fonts.p12Full.renderCenter(JagString.of("You arrived: " + hereLabel), HM_X + HM_W / 2, hy + 14, GOLD, -1);
        Fonts.p11Full.renderCenter(JagString.of("Pick something to do here (no bank trip):"), HM_X + HM_W / 2, hy + 32, BLACK, -1);
        for (int i = 0; i < hereOpts.size(); i++) {
            int by = hy + 38 + i * 20;
            boolean hover = mouseX >= HM_X + 8 && mouseX < HM_X + HM_W - 8 && mouseY >= by && mouseY < by + 18;
            API.FillRect(HM_X + 8, by, HM_W - 16, 18, hover ? HOVER_BG : TAB_ON, 0);
            API.DrawRect(HM_X + 8, by, HM_W - 16, 18, BORDER);
            Fonts.p11Full.renderLeft(JagString.of(hereOpts.get(i)[2]), HM_X + 14, by + 13, BLUE, -1);
        }
        Fonts.p11Full.renderCenter(JagString.of("Click outside to close"), HM_X + HM_W / 2, hy + hh - 4, GREY, -1);
    }

    private static final int CM_X = 76, CM_W = 508, CM_Y = 40, CM_H = 290;

    private static void drawClassMenu() {
        API.FillRect(CM_X, CM_Y, CM_W, CM_H, BG, 0);
        API.DrawRect(CM_X, CM_Y, CM_W, CM_H, BORDER);
        API.FillRect(CM_X + 1, CM_Y + 1, CM_W - 2, 18, HEADER_BG, 0);
        Fonts.p12Full.renderCenter(JagString.of("Pick your character"), CM_X + CM_W / 2, CM_Y + 14, GOLD, -1);
        String sub = "hire".equals(classMode) ? "Hiring " + classBot + ": you get another starter set" : "Choose a class: you get its starter kit";
        Fonts.p11Full.renderCenter(JagString.of(sub), CM_X + CM_W / 2, CM_Y + 32, BLACK, -1);
        for (int i = 0; i < CLASSES.length; i++) {
            int bx = clsX(i), by = clsY(i);
            boolean hover = mouseX >= bx && mouseX < bx + CLS_W && mouseY >= by && mouseY < by + CLS_H;
            API.FillRect(bx, by, CLS_W, CLS_H, hover ? HOVER_BG : TAB_ON, 0);
            API.DrawRect(bx, by, CLS_W, CLS_H, BORDER);
            Fonts.p12Full.renderLeft(JagString.of(CLASSES[i]), bx + 8, by + 12, BLUE, -1);
            Fonts.p11Full.renderLeft(JagString.of(CLASS_INFO[i]), bx + 8, by + 23, GREY, -1);
        }
        if ("hire".equals(classMode)) Fonts.p11Full.renderCenter(JagString.of("Esc: cancel the hire"), CM_X + CM_W / 2, CM_Y + CM_H - 5, GREY, -1);
    }

    private static void drawInner() {
        ensureListeners();
        flushOutbox();

        final int x = px(), y = py(), w = pw(), h = ph();
        if (idleOff) {
            // idle mode off: only a small switch is left, the rest of the screen is the normal game
            int bx = x + w - 84, by = y - 13;
            int[] c;
            while ((c = clicks.poll()) != null) if (c[0] >= bx && c[0] < bx + 84 && c[1] >= by && c[1] < by + 13) { idleOff = false; send("::idlemode on"); }
            API.FillRect(bx, by, 84, 13, 0xE0B0B0, 0);
            API.DrawRect(bx, by, 84, 13, BORDER);
            Fonts.p11Full.renderCenter(JagString.of("Idle mode: OFF"), bx + 42, by + 10, BLACK, -1);
            return;
        }
        processClicks(x, y, w, h);

        drawStatusOverlay();   // always visible, on every tab

        if (category == CHAT_TAB) {
            API.FillRect(x + w - 70, y - 13, 70, 13, HEADER_BG, 0);
            API.DrawRect(x + w - 70, y - 13, 70, 13, BORDER);
            Fonts.p11Full.renderCenter(JagString.of("Idle Menu"), x + w - 35, y - 3, BLUE, -1);
            return;
        }

        long now = System.currentTimeMillis();
        if (geDirtyAt != 0 && now - geDirtyAt > 350) { geDirtyAt = 0; lastRefresh = 0; scroll[GE_TAB] = 0; send("::idlegeq " + geSearch); }
        if (!whereActive && now - lastRefresh > 4000) {
            lastRefresh = now;
            send("::idlelist " + category);
        }

        API.FillRect(x, y, w, h, BG, 0);
        API.DrawRect(x, y, w, h, BORDER);

        // tab bar
        int tx = x + 3;
        for (int i = 0; i < TABS.length; i++) {
            int tw = tabWidth(i);
            boolean on = tabCat(i) == category;
            API.FillRect(tx, y + 2, tw, 14, on ? TAB_ON : TAB_OFF, 0);
            API.DrawRect(tx, y + 2, tw, 14, BORDER);
            Fonts.p11Full.renderCenter(JagString.of(TABS[i]), tx + tw / 2, y + 13, on ? BLUE : BLACK, -1);
            tx += tw + 2;
        }
        int rightLimit = layoutButtons(x, y, w);
        for (int i = 0; i < nBtn; i++) {
            API.FillRect(btnX[i], y + 2, btnW[i], 14, btnColor(i), 0);
            API.DrawRect(btnX[i], y + 2, btnW[i], 14, BORDER);
            Fonts.p11Full.renderCenter(JagString.of(btnText(i)), btnX[i] + btnW[i] / 2, y + 13, BLACK, -1);
        }
        if (category == BOTS_TAB && rightLimit - tx > 40) {
            API.FillRect(tx + 3, y + 2, rightLimit - tx - 3, 14, 0xFFFFFF, 0);
            API.DrawRect(tx + 3, y + 2, rightLimit - tx - 3, 14, BORDER);
            String label = (renameIndex > 0 ? "New name: " : "Name: ") + botInput;
            String shown = label + ((now / 500) % 2 == 0 ? "_" : "");
            API.ClipRect(tx + 4, y + 2, rightLimit - 1, y + 16);
            Fonts.p11Full.renderLeft(JagString.of(shown), tx + 6, y + 13, BLACK, -1);
            API.ClipRect(0, 0, GameShell.canvasWidth, GameShell.canvasHeight);
        }

        // list
        List<Row> rows = currentRows();
        int li = listIndex();
        int listTop = y + 19, listBottom = y + h - 15;
        if (category == GE_TAB && !whereActive) {
            API.FillRect(x + 4, listTop, w - 16, 13, 0xFFFFFF, 0);
            API.DrawRect(x + 4, listTop, w - 16, 13, BORDER);
            Fonts.p11Full.renderLeft(JagString.of((geSell ? "Filter your bank: " : "Search items: ") + geSearch + ((now / 500) % 2 == 0 ? "_" : "")), x + 8, listTop + 10, BLACK, -1);
            listTop += 14;
        }
        int visible = (listBottom - listTop) / ROW_H;
        int maxScroll = Math.max(0, rows.size() - visible);
        if (scroll[li] < 0) scroll[li] = 0;
        if (scroll[li] > maxScroll) scroll[li] = maxScroll;

        API.ClipRect(x + 1, listTop, x + w - 1, listBottom);
        hoverReason = "";
        for (int i = 0; i < visible; i++) {
            int idx = i + scroll[li];
            if (idx >= rows.size()) break;
            Row r = rows.get(idx);
            int ry = listTop + i * ROW_H;
            if (r.header) {
                Fonts.p12Full.renderLeft(JagString.of(r.name), x + 8, ry + 11, GOLD, -1);
                continue;
            }
            boolean hover = mouseX >= x && mouseX < x + w - 8 && mouseY >= ry && mouseY < ry + ROW_H;
            boolean running = !whereActive && (category <= 2) && r.id > 0 && r.id == activeId;
            boolean selected = !whereActive && category == BOTS_TAB && r.ok;
            if (running || selected) API.FillRect(x + 2, ry, w - 10, ROW_H, ACTIVE_BG, 0);
            else if (hover) API.FillRect(x + 2, ry, w - 10, ROW_H, HOVER_BG, 0);
            if (hover && !r.ok && !whereActive) hoverReason = r.reason;

            if (whereActive) {
                String dist = r.level >= 0 ? r.level + " tiles" : "";
                int dw = Fonts.p11Full.getStringWidth(JagString.of(dist));
                API.ClipRect(x + 1, listTop, x + w - dw - 18, listBottom);
                Fonts.p11Full.renderLeft(JagString.of(r.name), x + 14, ry + 11, BLUE, -1);
                API.ClipRect(x + 1, listTop, x + w - 1, listBottom);
                Fonts.p11Full.renderRight(JagString.of(dist), x + w - 14, ry + 11, BLUE, -1);
            } else if (category == BANK_TAB || category == TRAVEL_TAB) {
                String dist = r.level + " tiles";
                int dw = Fonts.p11Full.getStringWidth(JagString.of(dist));
                API.ClipRect(x + 1, listTop, x + w - dw - 18, listBottom);
                Fonts.p11Full.renderLeft(JagString.of(r.name), x + 14, ry + 11, r.ok ? BLUE : BLACK, -1);
                API.ClipRect(x + 1, listTop, x + w - 1, listBottom);
                Fonts.p11Full.renderRight(JagString.of(dist), x + w - 14, ry + 11, r.ok ? BLUE : GREY, -1);
            } else if (category == BOTS_TAB) {
                boolean bot = r.id > 0;
                int btnW = (bot && r.ok) ? 92 : 0;
                String dist = r.level + " tiles";
                int dw = Fonts.p11Full.getStringWidth(JagString.of(dist));
                API.ClipRect(x + 1, listTop, x + w - dw - btnW - 20, listBottom);
                Fonts.p11Full.renderLeft(JagString.of(r.name), x + 14, ry + 11, BLUE, -1);
                API.ClipRect(x + 1, listTop, x + w - 1, listBottom);
                Fonts.p11Full.renderRight(JagString.of(dist), x + w - 14 - btnW, ry + 11, GREY, -1);
                if (btnW > 0) {
                    int bx = x + w - 12 - btnW;
                    API.FillRect(bx, ry + 1, 44, ROW_H - 2, HEADER_BG, 0);
                    API.DrawRect(bx, ry + 1, 44, ROW_H - 2, BORDER);
                    Fonts.p11Full.renderCenter(JagString.of("Rename"), bx + 22, ry + 11, BLACK, -1);
                    int dx = bx + 48;
                    boolean sure = confirmDismiss == r.id;
                    API.FillRect(dx, ry + 1, 40, ROW_H - 2, sure ? 0xE08080 : HEADER_BG, 0);
                    API.DrawRect(dx, ry + 1, 40, ROW_H - 2, BORDER);
                    Fonts.p11Full.renderCenter(JagString.of(sure ? "Sure?" : "Dismiss"), dx + 20, ry + 11, BLACK, -1);
                }
            } else {
                String label = (r.level > 1 ? "[" + r.level + "] " : "") + r.name;
                Fonts.p11Full.renderLeft(JagString.of(label), x + 14, ry + 11, r.ok ? BLUE : BLACK, -1);
                if (!r.ok && r.reason != null && !r.reason.isEmpty()) {
                    Fonts.p11Full.renderRight(JagString.of(r.reason), x + w - 14, ry + 11, GREY, -1);
                }
            }
        }
        API.ClipRect(0, 0, GameShell.canvasWidth, GameShell.canvasHeight);

        // scrollbar
        if (maxScroll > 0) {
            int trackH = listBottom - listTop;
            int barH = Math.max(12, trackH * visible / rows.size());
            int barY = listTop + (trackH - barH) * scroll[li] / maxScroll;
            API.FillRect(x + w - 7, listTop, 5, trackH, HEADER_BG, 0);
            API.FillRect(x + w - 7, barY, 5, barH, BORDER, 0);
        }

        // footer
        API.FillRect(x + 1, y + h - 14, w - 2, 13, HEADER_BG, 0);
        String hint;
        if (whereActive) hint = "Pick where to do it. The first place is closest to Lumbridge (best for low levels).";
        else if (category == BANK_TAB) hint = "Click a bank to walk there (the character you control).";
        else if (category == TRAVEL_TAB) hint = "Click a place to run there (the character you control).";
        else if (category == BOTS_TAB) hint = "Type a name + Enter to hire. Click a bot to control it; the other tabs then command that bot.";
        else if (category == GE_TAB) hint = "Grand Exchange, Varrock. Type to search. Click an item to buy (bank gets it, +10%) or sell (-5%). Buy/Sell and quantity are the buttons above.";
        else if (category == QUEST_TAB) hint = "Click a quest to see its level and the items it needs, then start it.";
        else if (category == CUSTOM_TAB) hint = customNaming ? "Name your new task, then press Enter (Esc to cancel):  " + customName + "_" : "Record your own tasks: press RECORD, do it by hand, press STOP, name it. Click a task to run it.";
        else if (category == FARM_TAB) hint = "Your patches and when each is ready. Plants never die. Double-click a patch to walk there.";
        else if (category == SHOP_TAB) hint = "Click a shop to see what it sells. Double-click to walk there: the shop opens when you arrive.";
        else if (category == DIARY_TAB) hint = "Your last idles: what, how long, and the xp. Click one to see everything it brought home.";
        else if (category == NPC_TAB) hint = "Living NPCs: other characters that train and quest on their own. Turn them on or off here; they keep their levels.";
        else if (category == CATALOG_TAB) hint = "Kill a monster to unlock its page, then click its drops to pick them up or avoid them.";
        else if (category == 3 || category == 4) hint = "Click a place to walk there. Tele: ON uses Varrock / Lumbridge / Falador Teleport for long trips (level 25 / 31 / 37, runes in the bank).";
        else hint = "Click a skill, then a task: blue = you can do it, black = missing level or items. Changing task walks to the nearest bank first.";
        String foot = System.currentTimeMillis() < noticeUntil ? notice
            : !hoverReason.isEmpty() ? "Can't start: " + hoverReason
            : hint;
        API.ClipRect(x + 2, y + h - 14, x + w - 2, y + h - 1);
        Fonts.p11Full.renderLeft(JagString.of(foot), x + 6, y + h - 4, BLACK, -1);
        API.ClipRect(0, 0, GameShell.canvasWidth, GameShell.canvasHeight);
    }

    /** Always-on status: headline, what it is doing now, where it is going (+distance), and live stats. */
    private static void drawStatusOverlay() {
        final int x = 8, y = 24, w = 500, h = 62;
        long now = System.currentTimeMillis();
        boolean running = !hudHeadline.isEmpty();
        boolean stale = running && now - hudAt > 6000;
        API.FillRect(x, y, w, h, 0x000000, 160);
        API.DrawRect(x, y, w, h, running ? (stale ? 0xB04040 : 0x4C9A4C) : 0x666666);
        API.ClipRect(x + 1, y + 1, x + w - 1, y + h - 1);
        Fonts.p11Full.renderRight(JagString.of("Controlling: " + controlling), x + w - 6, y + 13, 0x9FE39F, 0);
        if (running) {
            Fonts.p12Full.renderLeft(JagString.of(hudHeadline), x + 6, y + 14, 0xFFD24A, 0);
            Fonts.p11Full.renderLeft(JagString.of("Doing: " + hudDoing), x + 6, y + 27, 0xFFFFFF, 0);
            Fonts.p11Full.renderLeft(JagString.of("Going: " + hudGoing), x + 6, y + 40, 0x7FD7FF, 0);
            Fonts.p11Full.renderLeft(JagString.of(hudStats + (stale ? "   (no update from server)" : "")), x + 6, y + 53, stale ? 0xFF8080 : 0xC8C8C8, 0);
        } else {
            Fonts.p12Full.renderLeft(JagString.of("No task running"), x + 6, y + 14, 0xFFD24A, 0);
            Fonts.p11Full.renderLeft(JagString.of("Doing: waiting for orders"), x + 6, y + 27, 0xFFFFFF, 0);
            Fonts.p11Full.renderLeft(JagString.of("Open the menu below: pick a skill, a quest, a bank, travel, or hire bots."), x + 6, y + 40, 0x7FD7FF, 0);
        }
        API.ClipRect(0, 0, GameShell.canvasWidth, GameShell.canvasHeight);
    }

    // ---------- header buttons (right to left): Stop idle, Home, Best gear, Bury bones ----------
    private static final int B_STOP = 0, B_HOME = 1, B_GEAR = 2, B_BURY = 3, B_MODE = 4, B_QTY = 5, B_CLOSE = 6, B_TELE = 7, B_IDLE = 8, B_RESTOCK = 9, B_SLAY = 10, B_PROG = 11;
    private static final int[] btnId = new int[12], btnX = new int[12], btnW = new int[12];
    private static int nBtn = 0;

    /** Lays the buttons out from the right edge; returns the x where the free space (for text boxes) ends. */
    private static int layoutButtons(int x, int y, int w) {
        nBtn = 0;
        int right = x + w - 4;
        int[] want = {B_CLOSE, B_IDLE, B_RESTOCK, B_SLAY, B_PROG, B_STOP, B_MODE, B_QTY, B_HOME, B_TELE, B_GEAR, B_BURY};
        for (int id : want) {
            if ((id == B_MODE || id == B_QTY || id == B_CLOSE) && category != GE_TAB) continue;
            if (id == B_IDLE && category == GE_TAB) continue;
            if (id == B_SLAY && category != BOTS_TAB && category != 0) continue;
            if (id == B_PROG && category != BOTS_TAB && category != 0 && category != 1) continue;
            if (id == B_RESTOCK && (category == GE_TAB || category > 6)) continue;
            if (category == GE_TAB && (id == B_STOP || id == B_HOME || id == B_GEAR || id == B_BURY)) continue;
            if (id == B_STOP && (activeId == 0 || category == BOTS_TAB)) continue;
            if (id == B_GEAR && category != 0 && category != 1) continue;
            if (id == B_TELE && category != BANK_TAB && category != TRAVEL_TAB) continue;
            if (id == B_BURY && category != 1) continue;
            if (id == B_HOME && category != BANK_TAB && category != TRAVEL_TAB) continue;
            btnId[nBtn] = id;
            btnW[nBtn] = id == B_STOP ? 28 : id == B_HOME ? 32 : id == B_MODE ? 36 : id == B_QTY ? 38 : id == B_CLOSE ? 40 : id == B_IDLE ? 26 : id == B_RESTOCK ? 28 : id == B_SLAY ? 30 : id == B_PROG ? 30 : 26;
            btnX[nBtn] = right - btnW[nBtn];
            right = btnX[nBtn] - 2;
            nBtn++;
        }
        return right;
    }

    private static String btnText(int i) {
        switch (btnId[i]) {
            case B_STOP: return "Stop";
            case B_CLOSE: return "Close";
            case B_MODE: return geSell ? "Sell" : "Buy";
            case B_QTY: return "x" + geQty;
            case B_HOME: {
                long left = (homeReadyAt - System.currentTimeMillis()) / 1000;
                return left <= 0 ? "Home" : "" + (left / 60) + ":" + (left % 60 < 10 ? "0" : "") + (left % 60);
            }
            case B_GEAR: return "Gear";
            case B_TELE: return "Tele";
            case B_IDLE: return "Idle";
            case B_RESTOCK: return "Rest";
            case B_SLAY: return "Slay";
            case B_PROG: return "Prog";
            default: return "Bury";
        }
    }

    private static int btnColor(int i) {
        switch (btnId[i]) {
            case B_STOP: return 0xE0A0A0;
            case B_CLOSE: return 0xE0A0A0;
            case B_MODE: return geSell ? 0xE0B0B0 : ACTIVE_BG;
            case B_QTY: return 0xD8D0A0;
            case B_HOME: return homeReadyAt > System.currentTimeMillis() ? 0xC8C0A0 : 0xA0C8E8;
            case B_GEAR: return gearOn ? ACTIVE_BG : 0xE0B0B0;
            case B_TELE: return teleOn ? ACTIVE_BG : 0xE0B0B0;
            case B_IDLE: return idleOff ? 0xE0B0B0 : ACTIVE_BG;
            case B_RESTOCK: return restockOn ? ACTIVE_BG : 0xE0B0B0;
            case B_SLAY: return slayGearOn ? ACTIVE_BG : 0xE0B0B0;
            case B_PROG: return progOn ? ACTIVE_BG : 0xE0B0B0;
            default: return buryOn ? ACTIVE_BG : 0xE0B0B0;
        }
    }

    private static void processClicks(int x, int y, int w, int h) {
        int[] c;
        while ((c = clicks.poll()) != null) {
            int cx = c[0], cy = c[1];
            if (hiscoreOpen) {
                int hx = cx, hy = cy;
                if (hx < HS_X || hx >= HS_X + HS_W || hy < HS_Y || hy >= HS_Y + HS_H || (hx >= HS_X + HS_W - 34 && hy < HS_Y + 22)) { hiscoreOpen = false; continue; }
                for (int i = 0; i < HS_TABS.length; i++) {
                    if (hx >= hsTabX(i) && hx < hsTabX(i) + 62 && hy >= hsTabY(i) && hy < hsTabY(i) + 15) { hiscoreSkill = i - 1; hiscoreScroll = 0; send("::idlehiscore skill " + hiscoreSkill); hiscoreAt = System.currentTimeMillis(); }
                }
                // a row: a name opens that character's levels, "back" returns
                List<Row> hr = data.get(HISCORE);
                int hfirst = (!hr.isEmpty() && hr.get(0).id == -1) ? 1 : 0;
                int hrow = (hy - (HS_Y + 92 + 12 - 12)) / 17;
                if (hy >= HS_Y + 92 && hrow >= 0 && hrow < 11 && hrow + hiscoreScroll + hfirst < hr.size()) {
                    Row sel = hr.get(hfirst + hrow + hiscoreScroll);
                    if (sel.id == -2) { send("::idlehiscore back"); hiscoreScroll = 0; hiscoreAt = System.currentTimeMillis(); }
                    else if (sel.id > 0) { send("::idlehiscore who " + sel.id); hiscoreScroll = 0; hiscoreAt = System.currentTimeMillis(); }
                }
                continue;
            }
            if (hereOpen) {
                boolean inside = cx >= HM_X && cx < HM_X + HM_W && cy >= 40 && cy < 40 + hereH();
                if (inside) {
                    for (int i = 0; i < hereOpts.size(); i++) {
                        int by = 40 + 38 + i * 20;
                        if (cx >= HM_X + 8 && cx < HM_X + HM_W - 8 && cy >= by && cy < by + 18) { send("::idlehere " + hereOpts.get(i)[0] + " " + hereOpts.get(i)[1]); hereOpen = false; break; }
                    }
                    continue;
                }
                hereOpen = false;
            }
            if (classOpen) {
                for (int i = 0; i < CLASSES.length; i++) {
                    int bx = clsX(i), by = clsY(i);
                    if (cx >= bx && cx < bx + CLS_W && cy >= by && cy < by + CLS_H) {
                        if ("hire".equals(classMode)) send("::idlebot hire c" + i + " " + classBot); else send("::idleclass " + i);
                        classOpen = false; lastRefresh = 0;
                        break;
                    }
                }
                if ("hire".equals(classMode) && (cx < CM_X || cx >= CM_X + CM_W || cy < CM_Y || cy >= CM_Y + CM_H)) classOpen = false;   // click outside = cancel the hire
                continue;
            }
            if (category == CHAT_TAB) {
                if (cx >= x + w - 70 && cx < x + w && cy >= y - 13 && cy < y) { category = 0; lastRefresh = 0; }
                continue;
            }
            if (cx < x || cx >= x + w || cy < y || cy >= y + h) continue;
            if (cy >= y + 2 && cy < y + 16) {
                int tx = x + 3;
                boolean hit = false;
                for (int i = 0; i < TABS.length; i++) {
                    int tw = tabWidth(i);
                    if (cx >= tx && cx < tx + tw) {
                        category = tabCat(i); if (category == SHOP_TAB) { shopSel = 0; send("::idleshops 0"); } else if (category == FARM_TAB) { send("::idlefarm"); } else if (category == CUSTOM_TAB) { customNaming = false; send("::idlerec"); } lastRefresh = 0; hit = true; whereActive = false; confirmDismiss = 0; break;
                    }
                    tx += tw + 2;
                }
                if (!hit) {
                    layoutButtons(x, y, w);
                    for (int i = 0; i < nBtn; i++) {
                        if (cx < btnX[i] || cx >= btnX[i] + btnW[i]) continue;
                        switch (btnId[i]) {
                            case B_STOP: send("::idle stop"); break;
                            case B_CLOSE: category = BANK_TAB; lastRefresh = 0; break;
                            case B_MODE: send("::idlegeset mode " + (geSell ? "buy" : "sell")); lastRefresh = 0; break;
                            case B_QTY: {
                                String[] q = {"1", "10", "100", "1000", "all"};
                                int k = 0; for (int j = 0; j < q.length; j++) if (q[j].equals(geQty)) k = j;
                                send("::idlegeset qty " + q[(k + 1) % q.length]); lastRefresh = 0; break;
                            }
                            case B_HOME: send("::idlehome"); lastRefresh = 0; break;
                            case B_TELE: teleOn = !teleOn; send("::idletele " + (teleOn ? "on" : "off")); break;
                            case B_IDLE: idleOff = true; send("::idlemode off"); break;
                            case B_PROG: progOn = !progOn; send("::idleprog " + (progOn ? "on" : "off")); break;
                            case B_SLAY: slayGearOn = !slayGearOn; send("::idleslaygear " + (slayGearOn ? "on" : "off")); break;
                            case B_RESTOCK: restockOn = !restockOn; send("::idlerestock " + (restockOn ? "on" : "off")); break;
                            case B_GEAR: gearOn = !gearOn; send("::idlegear " + (gearOn ? "on" : "off")); break;
                            default: buryOn = !buryOn; send("::idlebury " + (buryOn ? "on" : "off")); break;
                        }
                    }
                }
                continue;
            }
            int listTop = y + 19 + (category == GE_TAB && !whereActive ? 14 : 0);
            int idx = (cy - listTop) / ROW_H + scroll[listIndex()];
            List<Row> rows = currentRows();
            if (cy < listTop || idx < 0 || idx >= rows.size() || cx >= x + w - 8) continue;
            Row r = rows.get(idx);
            if (r.header) continue;
            if (whereActive) {
                if (r.id < 0) { whereActive = false; lastRefresh = 0; }
                else { send("::idle " + whereTask + " " + r.id); whereActive = false; lastRefresh = 0; }
            } else if (category == BANK_TAB) {
                send("::idlebank " + r.id);
            } else if (category == TRAVEL_TAB) {
                send("::idletravel " + r.id);
            } else if (category == BOTS_TAB) {
                boolean bot = r.id > 0;
                int btnW2 = (bot && r.ok) ? 92 : 0;
                int bx = x + w - 12 - btnW2;
                if (btnW2 > 0 && cx >= bx && cx < bx + 44) { renameIndex = r.id; botInput = ""; }
                else if (btnW2 > 0 && cx >= bx + 48 && cx < bx + 88) {
                    if (confirmDismiss == r.id) { send("::idlebot dismiss " + r.id); confirmDismiss = 0; }
                    else confirmDismiss = r.id;
                } else { send("::idlebot select " + r.id); confirmDismiss = 0; }
                lastRefresh = 0;
            } else if (category == SHOP_TAB) {
                long now = System.currentTimeMillis();
                boolean dbl = idx == lastShopRow && now - lastShopClick < 500;
                lastShopRow = idx; lastShopClick = now;
                if (r.id == -1) { shopSel = 0; send("::idleshops 0"); }
                else if (r.id > 0 && shopSel == 0) { if (dbl) send("::idleshops go " + r.id); else { shopSel = r.id; send("::idleshops " + r.id); } }
                else if (r.id > 0 && dbl) send("::idleshops go " + r.id);
                lastRefresh = 0;
            } else if (category == CUSTOM_TAB) {
                if (r.id == 2) { customNaming = true; customName = ""; }
                else if (r.id == 1) send("::idlerec start");
                else if (r.id == 3) send("::idlerec cancel");
                else if (r.id > 200) send("::idlerec del " + (r.id - 200));
                else if (r.id > 100) send("::idlerec run " + (r.id - 100));
                lastRefresh = 0;
            } else if (category == FARM_TAB) {
                long nowF = System.currentTimeMillis();
                boolean dblF = idx == lastShopRow && nowF - lastShopClick < 500;
                lastShopRow = idx; lastShopClick = nowF;
                if (r.id > 0 && dblF) { send("::idlefarm go " + r.id); lastRefresh = 0; }
            } else if (category == DIARY_TAB) {
                if (r.id != 0) { send("::idlediary " + r.id); lastRefresh = 0; }
            } else if (category == NPC_TAB) {
                long nowN = System.currentTimeMillis();
                boolean dblN = idx == lastShopRow && nowN - lastShopClick < 500;
                lastShopRow = idx; lastShopClick = nowN;
                if (r.id == 30) { hiscoreOpen = true; hiscoreAt = 0; hiscoreScroll = 0; send("::idlehiscore"); lastRefresh = 0; }
                else if (r.id >= 100) { send(dblN ? "::idlenpc go " + r.id : "::idlenpc " + r.id); lastRefresh = 0; }
                else if (r.id != 0) { send("::idlenpc " + r.id); lastRefresh = 0; }
            } else if (category == GE_TAB) {
                if (r.id > 0) { send("::idlegedo " + r.id); lastRefresh = 0; }
            } else if (category == QUEST_TAB || category == CATALOG_TAB) {
                if (r.id != 0) { send("::idlenav " + category + " " + r.id); lastRefresh = 0; }
            } else if (r.id <= 0) {
                send("::idlenav " + category + " " + r.id); lastRefresh = 0;      // a skill / style row, or "Back"
            } else if (r.ok) {
                send("::idlewhere " + r.id);
            }
        }
    }

    private static void send(String command) { outbox.add(command); }

    /** Commands are sent from the game thread (here) so the outbound packet buffer is never touched concurrently. */
    private static void flushOutbox() {
        String cmd;
        while ((cmd = outbox.poll()) != null) {
            if (Protocol.outboundBuffer != null) Cheat.sendCheatPacket(JagString.of(cmd));
        }
    }
}
