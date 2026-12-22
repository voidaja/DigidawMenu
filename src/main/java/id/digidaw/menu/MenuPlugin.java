package id.digidaw.menu;

import io.papermc.paper.datacomponent.item.ResolvableProfile;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.Statistic;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class MenuPlugin extends JavaPlugin implements Listener {

    // ---- konstanta yang harus cocok dengan resource pack (assets/digidaw/font/menu.json)
    private static final String GLYPH_SUB = "\uE001";   // latar menu chest (halaman isi)
    private static final int GLYPH_ADV = 177;           // lebar gambar chest 176 + 1
    private static final int[] ART_ADV  = {281,449,561};
    private static final int[] PANEL_X0 = {110,176,220};
    private static final int[] NAME_X   = {144,230,288};
    private static final int[] NAME_ADV = {7,13,13};
    private static final int[] LV_ADV   = {7,7,13};
    private static final int[] RUN_PAD  = {112,208,208};
    private static final String CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789._-[]";
    private static final int BUTTONS = 6;               // profile, daily, pass, milestone, mahkota, surat
    private static final UUID PACK_ID = UUID.nameUUIDFromBytes("digidaw-menu-pack".getBytes());
    private static final String PROFILE_STATS_CHANNEL = "digidawmenu:profile_stats";

    private final MiniMessage mm = MiniMessage.miniMessage();
    private NamespacedKey buttonKey;
    private YamlConfiguration data;
    private File dataFile;
    private final Map<UUID, Mannequin> characters = new HashMap<>();
    private final Set<UUID> packOk = new HashSet<>();
    private boolean charWarned = false;

    static class Holder implements InventoryHolder {
        final String type;
        Inventory inv;
        Holder(String type) { this.type = type; }
        @Override public Inventory getInventory() { return inv; }
    }

    static class Hud {
        int sel = 0;
        BossBar bar;
        BukkitTask task;
        long lastAct = 0;
        int frame = 0;            // hitungan tick animasi
        boolean closing = false;  // sedang animasi keluar
        int extra = 0;            // geser ke kanan (piksel) selama animasi
        double extraAngle = 0;    // geser karakter ke kiri (derajat) selama animasi
    }
    private final Map<UUID, Hud> huds = new HashMap<>();

    // ------------------------------------------------------------ lifecycle
    @Override
    public void onEnable() {
        saveDefaultConfig();
        buttonKey = new NamespacedKey(this, "menu_button");
        dataFile = new File(getDataFolder(), "data.yml");
        data = YamlConfiguration.loadConfiguration(dataFile);
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getMessenger().registerOutgoingPluginChannel(this, PROFILE_STATS_CHANNEL);
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            for (Player player : Bukkit.getOnlinePlayers()) sendProfileStats(player);
        }, 40L, 100L);
        getCommand("menu").setExecutor((sender, cmd, label, args) -> {
            if (!(sender instanceof Player p)) return true;
            if (args.length >= 1 && args[0].equalsIgnoreCase("size")) handleSize(p, args);
            else openMain(p);
            return true;
        });
        Bukkit.getScheduler().runTaskTimer(this, this::save, 6000L, 6000L);
        for (Player p : Bukkit.getOnlinePlayers()) {
            updateSeriesIdentity(p);
            giveButton(p);
        }
    }

    @Override
    public void onDisable() {
        Bukkit.getMessenger().unregisterOutgoingPluginChannel(this, PROFILE_STATS_CHANNEL);
        for (Player p : Bukkit.getOnlinePlayers()) stopHud(p);
        for (Mannequin m : characters.values()) if (m.isValid()) m.remove();
        characters.clear();
        save();
    }

    private void save() {
        try { data.save(dataFile); }
        catch (IOException ex) { getLogger().warning("Gagal simpan data: " + ex.getMessage()); }
    }

    // ------------------------------------------------------------ resource pack
    private boolean hasPack(Player p) {
        return getConfig().getBoolean("resourcepack.enabled", true) && packOk.contains(p.getUniqueId());
    }

    private byte[] hex(String s) {
        try {
            s = s.trim();
            if (s.length() != 40) return null;
            byte[] b = new byte[20];
            for (int i = 0; i < 20; i++) b[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
            return b;
        } catch (NumberFormatException e) { return null; }
    }

    private void sendPack(Player p) {
        if (!getConfig().getBoolean("resourcepack.enabled", true)) return;
        String url = getConfig().getString("resourcepack.url", "");
        if (url == null || url.isBlank()) return;
        p.setResourcePack(PACK_ID, url, hex(getConfig().getString("resourcepack.sha1", "")),
                mm.deserialize("<aqua>Tampilan menu Digidaw Series"),
                getConfig().getBoolean("resourcepack.required", false));
    }

    @EventHandler public void onPack(PlayerResourcePackStatusEvent e) {
        Player p = e.getPlayer();
        PlayerResourcePackStatusEvent.Status st = e.getStatus();
        if (st == PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED) {
            packOk.add(p.getUniqueId());
            giveButton(p);
        } else if (st == PlayerResourcePackStatusEvent.Status.DECLINED
                || st == PlayerResourcePackStatusEvent.Status.FAILED_DOWNLOAD
                || st == PlayerResourcePackStatusEvent.Status.FAILED_RELOAD
                || st == PlayerResourcePackStatusEvent.Status.INVALID_URL) {
            packOk.remove(p.getUniqueId());
            stopHud(p);
            giveButton(p);
        }
    }

    /** Geser horizontal n piksel pada teks (font ruang di resource pack). */
    private String shift(int n) {
        StringBuilder sb = new StringBuilder();
        int base = n < 0 ? 0xE100 : 0xE110;
        int v = Math.abs(n);
        for (int b = 0; b < 11; b++) if ((v & (1 << b)) != 0) sb.append((char) (base + b));
        return sb.toString();
    }

    /** Judul chest: gambar latar halaman isi + teks di posisi textX. */
    private String glyphTitle(int textX, String text) {
        return "<white><font:digidaw:menu>" + shift(-8) + GLYPH_SUB + shift(textX - GLYPH_ADV) + "</font>" + text;
    }

    private String subTitle(Player p, String text) {
        return hasPack(p) ? glyphTitle(8, "<white>" + text) : "<dark_aqua><bold>" + text;
    }

    // ------------------------------------------------------------ HUD kanan (bossbar + font gambar)
    private String glyphRun(String s, int base) {
        StringBuilder sb = new StringBuilder();
        for (char ch : s.toCharArray()) {
            int i = CHARS.indexOf(ch);
            if (i >= 0) sb.append((char) (base + i));
        }
        return sb.toString();
    }

    private static final String[] SIZE_NAMES = {"kecil", "sedang", "besar"};

    private int hudSize(Player p) {
        String def = getConfig().getString("hud.default-size", "sedang");
        int d = 1;
        for (int i = 0; i < SIZE_NAMES.length; i++) if (SIZE_NAMES[i].equalsIgnoreCase(def)) d = i;
        int z = data.getInt(k(p, "hud-size"), d);
        return Math.max(0, Math.min(2, z));
    }

    private String hudTitle(Player p, int sel, int extra) {
        int z = hudSize(p);
        String name = p.getName().toUpperCase();
        if (name.length() > 16) name = name.substring(0, 16);
        String nameG = glyphRun(name, 0xE300 + z * 0x100);
        String lvG = glyphRun("LV." + level(p), 0xE340 + z * 0x100);
        String tagG = glyphRun("[" + rank(level(p)) + "]", 0xE340 + z * 0x100);
        int n1 = nameG.length() * NAME_ADV[z];
        int n2 = (lvG.length() + tagG.length() + 1) * LV_ADV[z];
        int offset = getConfig().getInt("hud.offset-x." + SIZE_NAMES[z], new int[]{60, 40, 115}[z]);
        int artLeft = offset - PANEL_X0[z] + extra;                               // tepi kiri gambar dari tengah layar
        int s = 2 * artLeft + NAME_X[z] + RUN_PAD[z];                     // total lebar teks dijaga tetap
        StringBuilder sb = new StringBuilder("<font:digidaw:menu><white>");
        sb.append(shift(s)).append((char) (0xE200 + z * 8 + sel)).append(shift(NAME_X[z] - ART_ADV[z]));
        sb.append(nameG).append(shift(-n1));
        sb.append("<#7a9bff>").append(lvG).append(shift(LV_ADV[z])).append("<red>").append(tagG);
        sb.append(shift(RUN_PAD[z] - n2));
        sb.append("</font>");
        return sb.toString();
    }

    private void handleSize(Player p, String[] args) {
        if (args.length < 2) {
            p.sendMessage(mm.deserialize("<yellow>Pakai: /menu size <kecil|sedang|besar>"));
            return;
        }
        int z = -1;
        for (int i = 0; i < SIZE_NAMES.length; i++) if (SIZE_NAMES[i].equalsIgnoreCase(args[1])) z = i;
        if (z < 0) {
            p.sendMessage(mm.deserialize("<red>Pilihan ukuran: kecil, sedang, besar"));
            return;
        }
        data.set(k(p, "hud-size"), z);
        p.sendMessage(mm.deserialize("<green>Ukuran menu: <white>" + SIZE_NAMES[z]));
        Hud h = huds.get(p.getUniqueId());
        if (h != null) refreshHud(p, h);
    }

    private boolean animOn() { return getConfig().getBoolean("hud.animation", true); }
    private int inTicks() { return Math.max(4, getConfig().getInt("hud.animation-ticks", 12)); }
    private int outTicks() { return Math.max(4, inTicks() * 2 / 3); }
    private double hudDist(Player p) { int z = hudSize(p); return (ART_ADV[z] - PANEL_X0[z]) + 60; }

    public void openMain(Player p) {
        if (huds.containsKey(p.getUniqueId())) { closeHud(p); return; }   // /menu lagi = tutup
        if (!hasPack(p)) { openFallback(p); return; }
        checkReset(p);
        Hud h = new Hud();
        boolean anim = animOn();
        h.extra = anim ? (int) Math.round(hudDist(p)) : 0;
        h.extraAngle = anim ? 45 : 0;
        h.bar = BossBar.bossBar(mm.deserialize(hudTitle(p, 0, h.extra)), 0f, BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS);
        huds.put(p.getUniqueId(), h);
        p.showBossBar(h.bar);
        showCharacter(p, h.extraAngle);
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.5f, 1.4f);
        h.task = Bukkit.getScheduler().runTaskTimer(this, () -> tickHud(p, h), 1L, 1L);
    }

    /** Tutup dengan animasi geser keluar. */
    private void closeHud(Player p) {
        Hud h = huds.get(p.getUniqueId());
        if (h == null || h.closing) return;
        if (!animOn()) { stopHud(p); return; }
        h.closing = true;
        h.frame = 0;
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.4f, 0.9f);
    }

    private void tickHud(Player p, Hud h) {
        if (!p.isOnline()) { stopHud(p); return; }
        double prog;                                   // 0 = tampil penuh, 1 = tersembunyi
        if (!animOn()) prog = h.closing ? 1 : 0;
        else if (h.closing) { double t = Math.min(1.0, h.frame / (double) outTicks()); prog = t * t * t; }   // masuk lambat, keluar cepat
        else { double t = Math.min(1.0, h.frame / (double) inTicks()); prog = Math.pow(1 - t, 3); }       // melambat di akhir
        int newExtra = (int) Math.round(prog * hudDist(p));
        h.extraAngle = prog * 45;
        if (newExtra != h.extra) { h.extra = newExtra; refreshHud(p, h); }
        Mannequin m = characters.get(p.getUniqueId());
        if (m != null && m.isValid()) m.teleport(characterSpot(p, h.extraAngle));
        h.frame++;
        if (h.closing && h.frame > outTicks()) stopHud(p);
    }

    private void stopHud(Player p) {
        Hud h = huds.remove(p.getUniqueId());
        if (h == null) return;
        if (h.task != null) h.task.cancel();
        p.hideBossBar(h.bar);
        removeCharacter(p);
    }

    private void refreshHud(Player p, Hud h) {
        h.bar.name(mm.deserialize(hudTitle(p, h.sel, h.extra)));
    }

    private void activate(Player p, Hud h) {
        p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, 1f);
        switch (h.sel) {
            case 0 -> openProfile(p);
            case 1 -> openDaily(p);
            case 2 -> openPass(p);
            case 3 -> openMilestone(p);
            case 4 -> showTop(p);
            default -> p.sendMessage(mm.deserialize("<gray>Belum ada surat."));
        }
    }

    @EventHandler public void onHeld(PlayerItemHeldEvent e) {
        Player p = e.getPlayer();
        Hud h = huds.get(p.getUniqueId());
        if (h == null) return;
        e.setCancelled(true);
        if (h.closing) return;
        int d = ((e.getNewSlot() - e.getPreviousSlot() + 13) % 9) - 4;   // arah scroll
        if (d == 0) return;
        h.sel = (h.sel + (d > 0 ? 1 : -1) + BUTTONS) % BUTTONS;
        p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.3f, 1.6f);
        refreshHud(p, h);
    }

    @EventHandler public void onSneak(PlayerToggleSneakEvent e) {
        if (e.isSneaking() && huds.containsKey(e.getPlayer().getUniqueId())) closeHud(e.getPlayer());
    }

    @EventHandler public void onMove(PlayerMoveEvent e) {
        if (!huds.containsKey(e.getPlayer().getUniqueId())) return;
        Location f = e.getFrom(), t = e.getTo();
        if (t == null) return;
        if (f.getX() != t.getX() || f.getZ() != t.getZ()) {
            Location n = t.clone();
            n.setX(f.getX());
            n.setZ(f.getZ());
            e.setTo(n);
        }
    }

    // ------------------------------------------------------------ fallback tanpa resource pack
    private void openFallback(Player p) {
        Inventory inv = make("fallback", "<dark_aqua><bold>MENU");
        fillIfNoPack(p, inv);
        inv.setItem(10, item(Material.DIAMOND_CHESTPLATE, "<aqua><bold>PROFILE", "<gray>Lihat statistik kamu"));
        inv.setItem(11, item(Material.WRITABLE_BOOK, "<green><bold>DAILY QUEST", "<gray>Misi harian"));
        inv.setItem(12, item(Material.EXPERIENCE_BOTTLE, "<yellow><bold>LEVEL PASS", "<gray>Hadiah tiap level"));
        inv.setItem(13, item(Material.WHITE_BANNER, "<white><bold>MILESTONE", "<gray>Pencapaian jangka panjang"));
        inv.setItem(14, item(Material.GOLDEN_HELMET, "<gold><bold>PERINGKAT", "<gray>Top 5 level tertinggi"));
        inv.setItem(15, item(Material.PAPER, "<white><bold>SURAT", "<gray>Belum ada surat"));
        p.openInventory(inv);
    }

    // ------------------------------------------------------------ helpers
    private Component name(String s) { return mm.deserialize("<!italic>" + s); }

    private ItemStack item(Material m, String name, String... lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(name(name));
        if (lore.length > 0) {
            List<Component> l = new ArrayList<>();
            for (String s : lore) l.add(name(s));
            meta.lore(l);
        }
        meta.addItemFlags(ItemFlag.values());
        it.setItemMeta(meta);
        return it;
    }

    private Inventory make(String type, String title) {
        Holder h = new Holder(type);
        Inventory inv = Bukkit.createInventory(h, 54, mm.deserialize(title));
        h.inv = inv;
        return inv;
    }

    private void fillIfNoPack(Player p, Inventory inv) {
        if (hasPack(p)) return;
        ItemStack f = item(Material.CYAN_STAINED_GLASS_PANE, " ");
        for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, f);
    }

    private void back(Inventory inv) {
        inv.setItem(49, item(Material.ARROW, "<red>« Kembali"));
    }

    private String bar(int a, int b) {
        int n = 10, f = Math.min(n, a * n / Math.max(1, b));
        return "<green>" + "|".repeat(f) + "<dark_gray>" + "|".repeat(n - f);
    }

    private String rank(int lvl) {
        if (lvl < 5) return "PEMULA";
        if (lvl < 15) return "PETUALANG";
        if (lvl < 30) return "VETERAN";
        return "LEGENDA";
    }

    // ------------------------------------------------------------ data
    private String k(Player p, String path) { return p.getUniqueId() + "." + path; }
    private int get(Player p, String path) { return data.getInt(k(p, path)); }
    private void add(Player p, String path, int n) { data.set(k(p, path), get(p, path) + n); }
    private int level(Player p) { return get(p, "xp") / 100 + 1; }

    /** Publikasikan level buatan Digidaw Series lewat nama di player list.
     * Client Fabric membaca komponen vanilla ini; tidak perlu protokol/mod tambahan di server.
     */
    /**
     * Send the current player's own profile statistics to the Fabric client.
     * Wire format: 12 signed 32-bit integers, in the same order as the client UI.
     */
    private void sendProfileStats(Player p) {
        if (!p.isOnline()) return;
        int deaths = p.getStatistic(Statistic.DEATHS);
        int playTicks = p.getStatistic(Statistic.PLAY_ONE_MINUTE);
        int blocksBroken = get(p, "stat.blocks");
        int blocksPlaced = 0;
        int crafted = 0;
        for (Material material : Material.values()) {
            if (!material.isItem()) continue;
            try {
                if (material.isBlock()) blocksPlaced += p.getStatistic(Statistic.USE_ITEM, material);
                crafted += p.getStatistic(Statistic.CRAFT_ITEM, material);
            } catch (IllegalArgumentException ignored) {
                // Some materials do not have a statistic entry on every server version.
            }
        }
        int mobKills = get(p, "stat.kills");
        int playerKills = p.getStatistic(Statistic.PLAYER_KILLS);
        int distanceWalked = p.getStatistic(Statistic.WALK_ONE_CM);
        int jumps = p.getStatistic(Statistic.JUMP);
        int fishCaught = p.getStatistic(Statistic.FISH_CAUGHT);
        int animalsBred = p.getStatistic(Statistic.ANIMALS_BRED);
        int trades = p.getStatistic(Statistic.TRADED_WITH_VILLAGER);
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(48);
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeInt(deaths);
            out.writeInt(playTicks);
            out.writeInt(blocksBroken);
            out.writeInt(blocksPlaced);
            out.writeInt(mobKills);
            out.writeInt(playerKills);
            out.writeInt(distanceWalked);
            out.writeInt(jumps);
            out.writeInt(fishCaught);
            out.writeInt(animalsBred);
            out.writeInt(trades);
            out.writeInt(crafted);
            p.sendPluginMessage(this, PROFILE_STATS_CHANNEL, bytes.toByteArray());
        } catch (IOException impossible) {
            getLogger().warning("Gagal mengirim statistik profil: " + impossible.getMessage());
        }
    }

    private void updateSeriesIdentity(Player p) {
        int lvl = level(p);
        p.setPlayerListName("§bLv." + lvl + " §7[" + rank(lvl) + "] §f" + p.getName());
    }

    private void addXp(Player p, int n) {
        int before = level(p);
        add(p, "xp", n);
        int after = level(p);
        updateSeriesIdentity(p);
        if (after > before) {
            p.sendMessage(mm.deserialize("<aqua>Naik level! Sekarang <white>Lv." + after));
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1f);
            Hud h = huds.get(p.getUniqueId());
            if (h != null) refreshHud(p, h);
        }
    }

    private void checkReset(Player p) {
        String today = LocalDate.now().toString();
        if (!today.equals(data.getString(k(p, "daily.date")))) {
            data.set(k(p, "daily"), null);
            data.set(k(p, "daily.date"), today);
        }
    }

    // ------------------------------------------------------------ tombol hotbar (opsional)
    private ItemStack buttonItem(Player p) {
        ItemStack it = item(Material.NETHER_STAR,
                getConfig().getString("button.name", "<aqua><bold>MENU"),
                "<gray>Klik untuk membuka menu");
        ItemMeta m = it.getItemMeta();
        m.getPersistentDataContainer().set(buttonKey, PersistentDataType.BYTE, (byte) 1);
        String model = getConfig().getString("button.item-model", "");
        if (model != null && !model.isBlank() && hasPack(p)) {
            NamespacedKey nk = NamespacedKey.fromString(model);
            if (nk != null) m.setItemModel(nk);
        }
        it.setItemMeta(m);
        return it;
    }

    private boolean isButton(ItemStack it) {
        return it != null && it.hasItemMeta()
                && it.getItemMeta().getPersistentDataContainer().has(buttonKey, PersistentDataType.BYTE);
    }

    private void giveButton(Player p) {
        int slot = getConfig().getInt("button.slot", 8);
        for (int i = 0; i < p.getInventory().getSize(); i++) {
            if (isButton(p.getInventory().getItem(i))) p.getInventory().setItem(i, null);
        }
        if (!getConfig().getBoolean("button.enabled", false)) return;
        ItemStack old = p.getInventory().getItem(slot);
        p.getInventory().setItem(slot, buttonItem(p));
        if (old != null) {
            p.getInventory().addItem(old).values()
                    .forEach(r -> p.getWorld().dropItemNaturally(p.getLocation(), r));
        }
    }

    @EventHandler public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        updateSeriesIdentity(p);
        giveButton(p);
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (p.isOnline()) { sendPack(p); sendProfileStats(p); }
        }, 20L);
    }

    @EventHandler public void onRespawn(PlayerRespawnEvent e) {
        Bukkit.getScheduler().runTask(this, () -> giveButton(e.getPlayer()));
    }

    @EventHandler public void onDeath(PlayerDeathEvent e) {
        e.getDrops().removeIf(this::isButton);
        stopHud(e.getEntity());
    }

    @EventHandler public void onDrop(PlayerDropItemEvent e) {
        if (isButton(e.getItemDrop().getItemStack()) || huds.containsKey(e.getPlayer().getUniqueId())) e.setCancelled(true);
    }

    @EventHandler public void onSwap(PlayerSwapHandItemsEvent e) {
        if (isButton(e.getMainHandItem()) || isButton(e.getOffHandItem())
                || huds.containsKey(e.getPlayer().getUniqueId())) e.setCancelled(true);
    }

    @EventHandler public void onInteract(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        Hud h = huds.get(p.getUniqueId());
        if (h != null) {                                  // mode HUD: klik = buka tombol terpilih
            e.setCancelled(true);
            if (e.getHand() != EquipmentSlot.HAND || h.closing) return;
            long now = System.currentTimeMillis();
            if (now - h.lastAct < 250) return;
            h.lastAct = now;
            activate(p, h);
            return;
        }
        if (e.getHand() != EquipmentSlot.HAND) return;
        Action a = e.getAction();
        if (a != Action.RIGHT_CLICK_AIR && a != Action.RIGHT_CLICK_BLOCK) return;
        if (isButton(e.getItem())) {
            e.setCancelled(true);
            openMain(p);
        }
    }

    @EventHandler public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Holder || isButton(e.getOldCursor())) e.setCancelled(true);
    }

    @EventHandler public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        Inventory top = e.getView().getTopInventory();

        if (top.getHolder() instanceof Holder h) {
            e.setCancelled(true);
            if (e.getClickedInventory() == top) handle(p, h, e.getSlot());
            return;
        }

        boolean onButton = isButton(e.getCurrentItem());
        boolean btn = onButton || isButton(e.getCursor());
        if (!btn && e.getClick() == ClickType.NUMBER_KEY && e.getHotbarButton() >= 0) {
            btn = isButton(p.getInventory().getItem(e.getHotbarButton()));
        }
        if (btn) {
            e.setCancelled(true);
            if (onButton && e.getClickedInventory() == p.getInventory()) {
                Bukkit.getScheduler().runTask(this, () -> openMain(p));
            }
        }
    }

    // ------------------------------------------------------------ karakter di kiri
    private Location characterSpot(Player p, double extraAngle) {
        Location feet = p.getLocation();
        double dist = getConfig().getDouble("character.distance", 1.9);
        double ang = getConfig().getDouble("character.angle", 32) + extraAngle;
        double yaw = Math.toRadians(p.getEyeLocation().getYaw() - ang);
        Location spot = feet.clone();
        for (double d = dist; d >= 1.2; d -= 0.4) {
            spot = new Location(p.getWorld(), feet.getX() - Math.sin(yaw) * d, feet.getY(), feet.getZ() + Math.cos(yaw) * d);
            if (spot.getBlock().isPassable() && spot.clone().add(0, 1, 0).getBlock().isPassable()) break;
        }
        double dx = feet.getX() - spot.getX(), dz = feet.getZ() - spot.getZ();
        spot.setYaw((float) Math.toDegrees(Math.atan2(-dx, dz)));
        spot.setPitch(0f);
        return spot;
    }

    private void showCharacter(Player p, double extraAngle) {
        if (!getConfig().getBoolean("character.enabled", true)) return;
        try {
            Mannequin m = characters.get(p.getUniqueId());
            if (m == null || !m.isValid()) {
                m = p.getWorld().spawn(characterSpot(p, extraAngle), Mannequin.class, mq -> {
                    mq.setVisibleByDefault(false);
                    mq.setProfile(ResolvableProfile.resolvableProfile(p.getPlayerProfile()));
                    mq.setDescription(null);
                    mq.setCustomNameVisible(false);
                    mq.setImmovable(true);
                    mq.setGravity(false);
                    mq.setInvulnerable(true);
                    mq.setSilent(true);
                    mq.setPersistent(false);
                });
                p.showEntity(this, m);
                characters.put(p.getUniqueId(), m);
            }
            EntityEquipment eq = m.getEquipment();
            eq.setArmorContents(p.getInventory().getArmorContents());
            ItemStack hand = p.getInventory().getItemInMainHand();
            eq.setItemInMainHand(isButton(hand) ? new ItemStack(Material.AIR) : hand.clone());
        } catch (Throwable t) {
            if (!charWarned) {
                charWarned = true;
                getLogger().warning("Karakter di kiri tidak aktif (butuh Paper 1.21.9+): " + t);
            }
        }
    }

    private void removeCharacter(Player p) {
        Mannequin m = characters.remove(p.getUniqueId());
        if (m != null && m.isValid()) m.remove();
    }

    @EventHandler public void onQuit(PlayerQuitEvent e) {
        stopHud(e.getPlayer());
        packOk.remove(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------ halaman isi (menu chest)
    private void handle(Player p, Holder h, int slot) {
        p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, 1f);
        if (h.type.equals("fallback")) {
            switch (slot) {
                case 10 -> openProfile(p);
                case 11 -> openDaily(p);
                case 12 -> openPass(p);
                case 13 -> openMilestone(p);
                case 14 -> { showTop(p); p.closeInventory(); }
                case 15 -> p.sendMessage(mm.deserialize("<gray>Belum ada surat."));
                default -> { }
            }
            return;
        }
        if (slot == 49) {                                   // tombol kembali
            if (huds.containsKey(p.getUniqueId())) p.closeInventory();
            else openFallback(p);
            return;
        }
        switch (h.type) {
            case "daily" -> {
                if (slot == 20) claimQuest(p, "kill");
                else if (slot == 24) claimQuest(p, "break");
            }
            case "pass" -> { if (slot < 45) claimLevel(p, slot + 1); }
            case "milestone" -> {
                if (slot >= 19 && slot <= 21) claimMilestone(p, "kills", slot - 19);
                else if (slot >= 23 && slot <= 25) claimMilestone(p, "blocks", slot - 23);
            }
            default -> { }
        }
    }

    private void openProfile(Player p) {
        Inventory inv = make("profile", subTitle(p, "PROFILE"));
        fillIfNoPack(p, inv);
        int xp = get(p, "xp");
        long jam = p.getStatistic(Statistic.PLAY_ONE_MINUTE) / 20L / 3600L;
        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta sm = (SkullMeta) head.getItemMeta();
        sm.setOwningPlayer(p);
        sm.displayName(name("<white><bold>" + p.getName()));
        sm.lore(List.of(
                name("<gray>Level: <aqua>" + level(p) + " <red>[" + rank(level(p)) + "]"),
                name("<gray>XP: <aqua>" + (xp % 100) + "/100"),
                name(bar(xp % 100, 100)),
                name("<gray>Monster dibunuh: <white>" + get(p, "stat.kills")),
                name("<gray>Blok dihancurkan: <white>" + get(p, "stat.blocks")),
                name("<gray>Waktu bermain: <white>" + jam + " jam")));
        head.setItemMeta(sm);
        inv.setItem(22, head);
        back(inv);
        p.openInventory(inv);
    }

    private void openDaily(Player p) {
        checkReset(p);
        Inventory inv = make("daily", subTitle(p, "DAILY QUEST"));
        fillIfNoPack(p, inv);
        inv.setItem(20, questItem(p, "kill", "Bunuh Monster", Material.IRON_SWORD));
        inv.setItem(24, questItem(p, "break", "Hancurkan Blok", Material.IRON_PICKAXE));
        back(inv);
        p.openInventory(inv);
    }

    private ItemStack questItem(Player p, String id, String title, Material m) {
        int target = getConfig().getInt("daily." + id + ".target", 10);
        int reward = getConfig().getInt("daily." + id + ".xp", 50);
        int prog = Math.min(get(p, "daily." + id), target);
        boolean claimed = data.getBoolean(k(p, "daily.claimed_" + id));
        String status = claimed ? "<green>Sudah diambil"
                : prog >= target ? "<yellow>Klik untuk ambil hadiah" : "<red>Belum selesai";
        return item(claimed ? Material.LIME_DYE : m, "<white><bold>" + title,
                "<gray>Progres: <aqua>" + prog + "/" + target, bar(prog, target),
                "<gray>Hadiah: <gold>" + reward + " XP", status);
    }

    private void claimQuest(Player p, String id) {
        checkReset(p);
        int target = getConfig().getInt("daily." + id + ".target", 10);
        int reward = getConfig().getInt("daily." + id + ".xp", 50);
        String claimedPath = k(p, "daily.claimed_" + id);
        if (data.getBoolean(claimedPath)) return;
        if (get(p, "daily." + id) < target) {
            p.sendMessage(mm.deserialize("<red>Misi belum selesai."));
            return;
        }
        data.set(claimedPath, true);
        addXp(p, reward);
        p.sendMessage(mm.deserialize("<green>Hadiah misi diambil: <gold>+" + reward + " XP"));
        openDaily(p);
    }

    private void openPass(Player p) {
        Inventory inv = make("pass", subTitle(p, "LEVEL PASS"));
        fillIfNoPack(p, inv);
        int lvl = level(p);
        for (int n = 1; n <= 45; n++) {
            String base = "levelpass.rewards." + n;
            ItemStack it;
            if (!getConfig().isConfigurationSection(base)) {
                it = item(Material.GRAY_STAINED_GLASS_PANE, "<gray>Level " + n, "<dark_gray>Tidak ada hadiah");
            } else {
                String rn = getConfig().getString(base + ".name", "Hadiah");
                boolean claimed = data.getBoolean(k(p, "pass." + n));
                if (claimed) it = item(Material.LIME_STAINED_GLASS_PANE, "<green>Level " + n, "<gray>" + rn, "<green>Sudah diambil");
                else if (lvl >= n) it = item(Material.CHEST, "<yellow>Level " + n, "<gray>" + rn, "<yellow>Klik untuk ambil");
                else it = item(Material.RED_STAINED_GLASS_PANE, "<red>Level " + n, "<gray>" + rn, "<red>Terkunci");
            }
            inv.setItem(n - 1, it);
        }
        back(inv);
        p.openInventory(inv);
    }

    private void claimLevel(Player p, int n) {
        String base = "levelpass.rewards." + n;
        if (!getConfig().isConfigurationSection(base)) return;
        if (data.getBoolean(k(p, "pass." + n))) return;
        if (level(p) < n) { p.sendMessage(mm.deserialize("<red>Level kamu belum cukup.")); return; }
        data.set(k(p, "pass." + n), true);
        for (String c : getConfig().getStringList(base + ".commands")) {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), c.replace("%player%", p.getName()));
        }
        p.sendMessage(mm.deserialize("<green>Hadiah Level " + n + " diambil!"));
        openPass(p);
    }

    private void openMilestone(Player p) {
        Inventory inv = make("milestone", subTitle(p, "MILESTONE"));
        fillIfNoPack(p, inv);
        List<Integer> ks = getConfig().getIntegerList("milestone.kills");
        List<Integer> bs = getConfig().getIntegerList("milestone.blocks");
        for (int i = 0; i < Math.min(3, ks.size()); i++)
            inv.setItem(19 + i, msItem(p, "kills", "Bunuh Monster", Material.DIAMOND_SWORD, ks.get(i)));
        for (int i = 0; i < Math.min(3, bs.size()); i++)
            inv.setItem(23 + i, msItem(p, "blocks", "Hancurkan Blok", Material.DIAMOND_PICKAXE, bs.get(i)));
        back(inv);
        p.openInventory(inv);
    }

    private ItemStack msItem(Player p, String type, String title, Material m, int target) {
        int cur = Math.min(get(p, "stat." + type), target);
        boolean claimed = data.getBoolean(k(p, "milestone." + type + "." + target));
        int reward = getConfig().getInt("milestone.xp", 200);
        String status = claimed ? "<green>Sudah diambil"
                : cur >= target ? "<yellow>Klik untuk ambil hadiah" : "<red>Belum tercapai";
        return item(claimed ? Material.LIME_DYE : m, "<white><bold>" + title + " " + target,
                "<gray>Progres: <aqua>" + cur + "/" + target, bar(cur, target),
                "<gray>Hadiah: <gold>" + reward + " XP", status);
    }

    private void claimMilestone(Player p, String type, int index) {
        List<Integer> list = getConfig().getIntegerList("milestone." + type);
        if (index < 0 || index >= list.size()) return;
        int target = list.get(index);
        String path = k(p, "milestone." + type + "." + target);
        if (data.getBoolean(path)) return;
        if (get(p, "stat." + type) < target) {
            p.sendMessage(mm.deserialize("<red>Milestone belum tercapai."));
            return;
        }
        data.set(path, true);
        int reward = getConfig().getInt("milestone.xp", 200);
        addXp(p, reward);
        p.sendMessage(mm.deserialize("<green>Milestone diambil: <gold>+" + reward + " XP"));
        openMilestone(p);
    }

    private void showTop(Player p) {
        List<String> keys = new ArrayList<>();
        for (String key : data.getKeys(false)) {
            try { UUID.fromString(key); keys.add(key); } catch (IllegalArgumentException ignored) { }
        }
        keys.sort((a, b) -> Integer.compare(data.getInt(b + ".xp"), data.getInt(a + ".xp")));
        p.sendMessage(mm.deserialize("<gold><bold>Top 5 Level"));
        for (int i = 0; i < Math.min(5, keys.size()); i++) {
            String n = Bukkit.getOfflinePlayer(UUID.fromString(keys.get(i))).getName();
            int lv = data.getInt(keys.get(i) + ".xp") / 100 + 1;
            p.sendMessage(mm.deserialize("<yellow>" + (i + 1) + ". <white>" + (n == null ? "?" : n) + " <gray>- Lv." + lv));
        }
    }

    // ------------------------------------------------------------ pelacakan misi
    @EventHandler public void onKill(EntityDeathEvent e) {
        Player p = e.getEntity().getKiller();
        if (p == null || !(e.getEntity() instanceof Monster)) return;
        checkReset(p);
        add(p, "stat.kills", 1);
        add(p, "daily.kill", 1);
        addXp(p, getConfig().getInt("xp.per-kill", 5));
    }

    @EventHandler(ignoreCancelled = true) public void onBreak(BlockBreakEvent e) {
        Player p = e.getPlayer();
        checkReset(p);
        add(p, "stat.blocks", 1);
        add(p, "daily.break", 1);
        addXp(p, getConfig().getInt("xp.per-block", 1));
    }
}
