package com.francisgray;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.*;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Score;
import org.bukkit.scoreboard.Scoreboard;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.IOException;
import java.text.DecimalFormat;
import java.util.*;

public class EconomySystem extends JavaPlugin implements Listener, CommandExecutor {

    private final String SCORE_NAME = "points";

    // --- 配置文件 ---
    private File itemsFile, loanFile, mobsFile, landsFile;
    private FileConfiguration itemsConfig, loanConfig, mobsConfig, landsConfig;

    // --- 经济变量 ---
    private double marketIndex = 1.0;
    private double dailyChange = 0.0;
    private String dailyNewsTitle = "市场平稳运行中";
    private String dailyNewsDesc = "专家表示今日无重大事件发生。";

    private final DecimalFormat df = new DecimalFormat("#0.0");
    private final DecimalFormat moneyDf = new DecimalFormat("#0.00");

    // --- 标题定义 ---
    private final Component TITLE_SHOP = Component.text("实时行情商店 (CPI指数版)").color(NamedTextColor.DARK_PURPLE);
    private final Component TITLE_ADMIN = Component.text("管理员面板").color(NamedTextColor.RED);
    private final Component TITLE_HISTORY = Component.text("市场指数走势图").color(NamedTextColor.BLUE);
    private final Component TITLE_BANK = Component.text("招商银行 - 个人信贷中心").color(NamedTextColor.GOLD);

    private long lastTimeCheck = 0;

    // --- 游戏参数 ---
    private final double DAILY_INTEREST_RATE = 0.0005;
    private final int FREE_INTEREST_DAYS = 3;
    private final int OVERDUE_DAYS = 7;
    private final int BASE_CREDIT_SCORE = 500;

    // --- AI 新闻语料库 ---
    private final List<String> INFLATION_CAUSES = Arrays.asList(
            "边境战争爆发", "皇家铸币厂印钞过度", "特大旱灾导致粮食减产", "神秘商人囤积居奇",
            "地下城探险热潮", "主要贸易路线被截断", "邻国实施经济制裁", "炼金术士协会发生爆炸"
    );
    private final List<String> INFLATION_RESULTS = Arrays.asList(
            "导致物资极度短缺", "引发市场恐慌性抢购", "推高了原材料价格", "使得货币大幅贬值",
            "造成运输成本激增", "迫使商家上调售价"
    );
    private final List<String> DEFLATION_CAUSES = Arrays.asList(
            "远古科技被重新发现", "新的大型矿脉被发现", "全境迎来史诗级丰收", "哥布林工匠改良了生产线",
            "王国通过了减税法案", "神秘富豪抛售大量库存", "新航路开辟", "传送门技术取得突破"
    );
    private final List<String> DEFLATION_RESULTS = Arrays.asList(
            "导致商品供应过剩", "大幅降低了生产成本", "引发了全城降价狂潮", "使得货币购买力提升",
            "刺激了出口贸易增长", "让物价回落到历史低点"
    );

    @Override
    public void onEnable() {
        initConfigs();

        this.marketIndex = itemsConfig.getDouble("market_data.market_index", 1.0);
        this.dailyChange = itemsConfig.getDouble("market_data.daily_change", 0.0);
        this.dailyNewsTitle = itemsConfig.getString("market_data.news_title", "市场平稳");
        this.dailyNewsDesc = itemsConfig.getString("market_data.news_desc", "今日无大事。");

        if (getCommand("shop") != null) getCommand("shop").setExecutor(this);
        if (getCommand("land") != null) getCommand("land").setExecutor(this);

        getServer().getPluginManager().registerEvents(this, this);

        startDayWatcher();
        startTaxTimer();

        getLogger().info("EconomySystem (v6.1 完整修复版) 已启动！");
    }

    private void startDayWatcher() {
        new BukkitRunnable() {
            @Override
            public void run() {
                World world = Bukkit.getWorlds().get(0);
                if (world == null) return;
                long currentTime = world.getTime();
                if (currentTime < lastTimeCheck && (lastTimeCheck - currentTime) > 1000) {
                    updateMarket();
                }
                lastTimeCheck = currentTime;
            }
        }.runTaskTimer(this, 0L, 100L);
    }

    private void startTaxTimer() {
        new BukkitRunnable() {
            @Override
            public void run() { collectLandTax(); }
        }.runTaskTimer(this, 20 * 60 * 60, 20 * 60 * 60);
    }

    // --- 核心算法 ---
    private void updateMarket() {
        saveHistory(this.marketIndex);
        Random random = new Random();

        // 均值回归算法
        double baseFluctuation = (random.nextDouble() * 0.12) - 0.06;
        double gap = 1.0 - this.marketIndex;
        double correction = gap * 0.15;
        double totalChange = baseFluctuation + correction;

        double newIndex = this.marketIndex * (1.0 + totalChange);
        if (newIndex < 0.3) { newIndex = 0.3; totalChange = 0.0; }
        else if (newIndex > 3.0) { newIndex = 3.0; totalChange = 0.0; }

        this.marketIndex = newIndex;
        this.dailyChange = totalChange;

        generateDailyNews(totalChange);
        saveItemsConfig();
        broadcastUpdate();
    }

    private void generateDailyNews(double change) {
        Random rnd = new Random();
        double percent = change * 100;
        if (percent > 1.5) {
            String cause = INFLATION_CAUSES.get(rnd.nextInt(INFLATION_CAUSES.size()));
            String result = INFLATION_RESULTS.get(rnd.nextInt(INFLATION_RESULTS.size()));
            this.dailyNewsTitle = "🔴 突发：严重通货膨胀预警";
            this.dailyNewsDesc = "据前线报道，" + cause + "，" + result + "。市场CPI指数应声上涨。";
        } else if (percent < -1.5) {
            String cause = DEFLATION_CAUSES.get(rnd.nextInt(DEFLATION_CAUSES.size()));
            String result = DEFLATION_RESULTS.get(rnd.nextInt(DEFLATION_RESULTS.size()));
            this.dailyNewsTitle = "🟢 重磅：物价迎来大幅回落";
            this.dailyNewsDesc = "最新消息显示，" + cause + "，" + result + "。分析师建议此时购入物资。";
        } else {
            this.dailyNewsTitle = "⚪ 今日财经：市场情绪平稳";
            List<String> neutral = Arrays.asList("市场供需保持平衡。", "多空双方博弈激烈。", "经济平稳运行。", "适合持币观望。");
            this.dailyNewsDesc = neutral.get(rnd.nextInt(neutral.size()));
        }
    }

    private void broadcastUpdate() {
        double dailyPercent = dailyChange * 100;
        double totalPercent = marketIndex * 100;
        String sign = dailyPercent > 0 ? "+" : "";
        NamedTextColor color = dailyPercent >= 0 ? NamedTextColor.RED : NamedTextColor.GREEN;

        Bukkit.broadcast(Component.text("┏━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━┓").color(NamedTextColor.GOLD).decoration(TextDecoration.BOLD, true));
        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("  " + dailyNewsTitle).color(NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, true));
        Bukkit.broadcast(Component.text("  📰 ").color(NamedTextColor.GRAY).append(Component.text(dailyNewsDesc).color(NamedTextColor.WHITE)));
        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("  📊 今日波动: ").color(NamedTextColor.GRAY).append(Component.text(sign + df.format(dailyPercent) + "%").color(color).decoration(TextDecoration.BOLD, true)));
        Bukkit.broadcast(Component.text("  📈 CPI指数: ").color(NamedTextColor.GRAY).append(Component.text(df.format(totalPercent) + "%").color(NamedTextColor.AQUA)));
        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("┗━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━┛").color(NamedTextColor.GOLD).decoration(TextDecoration.BOLD, true));
    }

    // --- 初始化配置 ---
    private void initConfigs() {
        try {
            itemsFile = new File(getDataFolder(), "items.yml");
            if (!itemsFile.exists()) { itemsFile.getParentFile().mkdirs(); itemsFile.createNewFile(); }
            itemsConfig = YamlConfiguration.loadConfiguration(itemsFile);

            loanFile = new File(getDataFolder(), "loans.yml");
            if (!loanFile.exists()) loanFile.createNewFile();
            loanConfig = YamlConfiguration.loadConfiguration(loanFile);

            mobsFile = new File(getDataFolder(), "mobs.yml");
            if (!mobsFile.exists()) {
                mobsFile.createNewFile();
                mobsConfig = YamlConfiguration.loadConfiguration(mobsFile);
                mobsConfig.set("mobs.ZOMBIE", 5);
                mobsConfig.set("mobs.CREEPER", 10);
                mobsConfig.save(mobsFile);
            }
            mobsConfig = YamlConfiguration.loadConfiguration(mobsFile);

            landsFile = new File(getDataFolder(), "lands.yml");
            if (!landsFile.exists()) landsFile.createNewFile();
            landsConfig = YamlConfiguration.loadConfiguration(landsFile);

        } catch (IOException e) { e.printStackTrace(); }
    }

    private void saveItemsConfig() {
        try {
            itemsConfig.set("market_data.market_index", marketIndex);
            itemsConfig.set("market_data.daily_change", dailyChange);
            itemsConfig.set("market_data.news_title", dailyNewsTitle);
            itemsConfig.set("market_data.news_desc", dailyNewsDesc);
            itemsConfig.save(itemsFile);
        } catch (IOException e) {}
    }
    private void saveLoanConfig() { try { loanConfig.save(loanFile); } catch (IOException e) {} }
    private void saveLandsConfig() { try { landsConfig.save(landsFile); } catch (IOException e) {} }

    // --- 领地系统 ---
    private String getChunkKey(Chunk chunk) { return chunk.getWorld().getName() + "_" + chunk.getX() + "_" + chunk.getZ(); }
    private boolean isLandClaimed(Chunk chunk) { return landsConfig.contains("lands." + getChunkKey(chunk)); }
    private UUID getLandOwner(Chunk chunk) {
        String uuidStr = landsConfig.getString("lands." + getChunkKey(chunk) + ".owner");
        return uuidStr == null ? null : UUID.fromString(uuidStr);
    }
    private boolean canInteract(Player player, Location loc) {
        Chunk chunk = loc.getChunk();
        if (!isLandClaimed(chunk)) return true;
        UUID ownerId = getLandOwner(chunk);
        if (ownerId.equals(player.getUniqueId()) || player.hasPermission("economy.admin")) return true;
        return false;
    }
    private void collectLandTax() {
        if (!landsConfig.contains("lands")) return;
        int taxRate = 1;
        ConfigurationSection lands = landsConfig.getConfigurationSection("lands");
        for (String key : lands.getKeys(false)) {
            String uuidStr = lands.getString(key + ".owner");
            if (uuidStr == null) continue;
            OfflinePlayer owner = Bukkit.getOfflinePlayer(UUID.fromString(uuidStr));
            if (!takePointsOffline(owner, taxRate)) {
                landsConfig.set("lands." + key, null);
                if (owner.isOnline()) ((Player)owner).sendMessage(Component.text("❌ 因欠税，您的领地已被收回！").color(NamedTextColor.RED));
            }
        }
        saveLandsConfig();
    }

    // --- 监听器 ---
    @EventHandler
    public void onBlockBreak(BlockBreakEvent event) {
        if (!canInteract(event.getPlayer(), event.getBlock().getLocation())) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(Component.text("🚫 私人领地，禁止破坏！").color(NamedTextColor.RED));
        }
    }
    @EventHandler
    public void onBlockPlace(BlockPlaceEvent event) {
        if (!canInteract(event.getPlayer(), event.getBlock().getLocation())) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(Component.text("🚫 私人领地，禁止放置！").color(NamedTextColor.RED));
        }
    }
    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        if (event.getClickedBlock() == null) return;
        if (event.getAction().isRightClick()) {
            if (!canInteract(event.getPlayer(), event.getClickedBlock().getLocation())) {
                Material type = event.getClickedBlock().getType();
                if (type.toString().contains("CHEST") || type.toString().contains("DOOR") || type.toString().contains("SHULKER")) {
                    event.setCancelled(true);
                    event.getPlayer().sendMessage(Component.text("🚫 私人领地，禁止交互！").color(NamedTextColor.RED));
                }
            }
        }
    }
    @EventHandler
    public void onMobKill(EntityDeathEvent event) {
        if (event.getEntity().getKiller() == null) return;
        Player killer = event.getEntity().getKiller();
        EntityType type = event.getEntity().getType();
        if (mobsConfig.contains("mobs." + type.name())) {
            int reward = mobsConfig.getInt("mobs." + type.name());
            if (reward > 0) {
                addPoints(killer, reward);
                killer.sendActionBar(Component.text("⚔ 击杀 " + type.name() + " 获得 " + reward + " 积分").color(NamedTextColor.GOLD));
            }
        }
    }

    // --- 指令 ---
    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (!(sender instanceof Player player)) return true;

        if (label.equalsIgnoreCase("land")) {
            if (args.length == 0) { player.sendMessage(Component.text("用法: /land [claim|info|unclaim]").color(NamedTextColor.YELLOW)); return true; }
            Chunk chunk = player.getLocation().getChunk();
            String key = getChunkKey(chunk);
            if (args[0].equalsIgnoreCase("claim")) {
                if (isLandClaimed(chunk)) { player.sendMessage(Component.text("❌ 此地已有主！").color(NamedTextColor.RED)); return true; }
                if (takePoints(player, 500)) {
                    landsConfig.set("lands." + key + ".owner", player.getUniqueId().toString());
                    saveLandsConfig();
                    player.sendMessage(Component.text("✅ 圈地成功！(-500积分)").color(NamedTextColor.GREEN));
                } else player.sendMessage(Component.text("❌ 积分不足！需要 500").color(NamedTextColor.RED));
                return true;
            }
            if (args[0].equalsIgnoreCase("info")) {
                if (!isLandClaimed(chunk)) player.sendMessage(Component.text("🏞️ 荒地").color(NamedTextColor.GREEN));
                else {
                    String name = Bukkit.getOfflinePlayer(getLandOwner(chunk)).getName();
                    player.sendMessage(Component.text("🏰 领主: " + name).color(NamedTextColor.GOLD));
                }
                return true;
            }
            if (args[0].equalsIgnoreCase("unclaim")) {
                if (!isLandClaimed(chunk)) return true;
                if (getLandOwner(chunk).equals(player.getUniqueId()) || player.hasPermission("economy.admin")) {
                    landsConfig.set("lands." + key, null);
                    saveLandsConfig();
                    player.sendMessage(Component.text("✅ 已放弃领地").color(NamedTextColor.GREEN));
                } else player.sendMessage(Component.text("❌ 这不是你的地").color(NamedTextColor.RED));
                return true;
            }
        }

        if (label.equalsIgnoreCase("shop")) {
            if (args.length == 0) {
                if (isFrozen(player)) { player.sendMessage(Component.text("🚫 账户冻结").color(NamedTextColor.RED)); return true; }
                openShopGUI(player, false);
                return true;
            }
            if (args[0].equalsIgnoreCase("history")) { openHistoryGUI(player); return true; }
            if (args[0].equalsIgnoreCase("bank")) { checkOverdueStatus(player); openBankGUI(player); return true; }
            if (player.hasPermission("economy.admin")) {
                if (args[0].equalsIgnoreCase("add")) { try { addItemToShop(player, Integer.parseInt(args[1])); } catch(Exception e){} return true; }
                if (args[0].equalsIgnoreCase("manager")) { openShopGUI(player, true); return true; }
                if (args[0].equalsIgnoreCase("nextday")) { updateMarket(); return true; }
                if (args[0].equalsIgnoreCase("reset")) {
                    this.marketIndex = 1.0;
                    this.dailyChange = 0.0;
                    saveItemsConfig();
                    updateMarket();
                    player.sendMessage(Component.text("经济指数已重置").color(NamedTextColor.GREEN));
                    return true;
                }
                if (args[0].equalsIgnoreCase("reload")) {
                    mobsConfig = YamlConfiguration.loadConfiguration(mobsFile);
                    player.sendMessage(Component.text("配置重载完毕").color(NamedTextColor.GREEN));
                    return true;
                }
            }
        }
        return false;
    }

    // --- GUI 逻辑 (已完全恢复) ---
    private void openShopGUI(Player player, boolean isAdminMode) {
        itemsConfig = YamlConfiguration.loadConfiguration(itemsFile);
        Inventory gui = Bukkit.createInventory(null, 54, isAdminMode ? TITLE_ADMIN : TITLE_SHOP);
        if (itemsConfig.contains("shop_items")) {
            ConfigurationSection section = itemsConfig.getConfigurationSection("shop_items");
            for (String key : section.getKeys(false)) {
                try {
                    int slot = Integer.parseInt(key);
                    if (slot >= 54) continue;
                    ItemStack original = section.getItemStack(key + ".item");
                    int base = section.getInt(key + ".price");
                    int real = getRealPrice(base);
                    if (original != null) {
                        ItemStack show = original.clone();
                        ItemMeta meta = show.getItemMeta();
                        List<Component> lore = meta.hasLore() ? meta.lore() : new ArrayList<>();
                        lore.add(Component.empty());
                        if (isAdminMode) {
                            lore.add(Component.text("原价: " + base).color(NamedTextColor.GRAY));
                            lore.add(Component.text(">> 右键下架 <<").color(NamedTextColor.RED));
                        } else {
                            // 恢复详细显示
                            lore.add(Component.text("今日价格: ").color(NamedTextColor.GOLD).append(Component.text(real).color(NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, true)));
                            double dayPercent = dailyChange * 100;
                            String dayArrow = dayPercent >= 0 ? "▲" : "▼";
                            NamedTextColor dayColor = dayPercent >= 0 ? NamedTextColor.RED : NamedTextColor.GREEN;
                            lore.add(Component.text("较昨日: ").color(NamedTextColor.GRAY).append(Component.text(dayArrow + df.format(Math.abs(dayPercent)) + "%").color(dayColor)).decoration(TextDecoration.ITALIC, false));

                            double totalPercent = (marketIndex - 1.0) * 100;
                            String totalSign = totalPercent >= 0 ? "+" : "";
                            NamedTextColor totalColor = totalPercent >= 0 ? NamedTextColor.RED : NamedTextColor.GREEN;
                            lore.add(Component.text("较原价: ").color(NamedTextColor.GRAY).append(Component.text(totalSign + df.format(totalPercent) + "%").color(totalColor)).decoration(TextDecoration.ITALIC, false));

                            lore.add(Component.empty());
                            lore.add(Component.text("◀ 左键购买 | ▶ 右键出售").color(NamedTextColor.GREEN));
                        }
                        meta.lore(lore);
                        show.setItemMeta(meta);
                        gui.setItem(slot, show);
                    }
                } catch (Exception e) {}
            }
        }
        if (!isAdminMode) {
            ItemStack book = new ItemStack(Material.BOOK);
            ItemMeta m = book.getItemMeta();
            m.displayName(Component.text("查看CPI历史走势").color(NamedTextColor.AQUA));
            book.setItemMeta(m);
            gui.setItem(53, book);
        }
        player.openInventory(gui);
    }

    private void openHistoryGUI(Player player) {
        itemsConfig = YamlConfiguration.loadConfiguration(itemsFile);
        List<Double> history = itemsConfig.getDoubleList("market_data.history");
        Inventory gui = Bukkit.createInventory(null, 54, TITLE_HISTORY);
        if (history.isEmpty()) {
            ItemStack barrier = new ItemStack(Material.BARRIER);
            ItemMeta meta = barrier.getItemMeta();
            meta.displayName(Component.text("暂无历史数据").color(NamedTextColor.RED));
            barrier.setItemMeta(meta);
            gui.setItem(22, barrier);
        } else {
            gui.setItem(0, createHistoryItem(0, marketIndex, true));
            for (int i = 0; i < history.size(); i++) {
                if (i + 1 >= 54) break;
                gui.setItem(i + 1, createHistoryItem(i + 1, history.get(i), false));
            }
        }
        player.openInventory(gui);
    }

    private ItemStack createHistoryItem(int daysAgo, double indexVal, boolean isToday) {
        double percent = indexVal * 100;
        Material mat;
        NamedTextColor color;
        if (percent >= 150) { mat = Material.RED_STAINED_GLASS_PANE; color = NamedTextColor.DARK_RED; }
        else if (percent >= 105) { mat = Material.ORANGE_STAINED_GLASS_PANE; color = NamedTextColor.RED; }
        else if (percent <= 50) { mat = Material.LIME_STAINED_GLASS_PANE; color = NamedTextColor.DARK_GREEN; }
        else if (percent <= 95) { mat = Material.GREEN_STAINED_GLASS_PANE; color = NamedTextColor.GREEN; }
        else { mat = Material.WHITE_STAINED_GLASS_PANE; color = NamedTextColor.GRAY; }
        if (isToday) mat = Material.NETHER_STAR;
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        String dayName = isToday ? "★ 今天" : (daysAgo + " 天前");
        meta.displayName(Component.text(dayName).color(NamedTextColor.GOLD));
        List<Component> lore = new ArrayList<>();
        lore.add(Component.empty());
        lore.add(Component.text("CPI指数: " + df.format(percent) + "%").color(color));
        meta.lore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private void openBankGUI(Player player) {
        Inventory gui = Bukkit.createInventory(null, 27, TITLE_BANK);
        int score = getCreditScore(player);
        double principal = getPrincipal(player);
        double total = calculateTotalDebt(player);
        int limit = score * 20;
        ItemStack card = new ItemStack(Material.NAME_TAG);
        ItemMeta cm = card.getItemMeta();
        cm.displayName(Component.text("信用账户").color(NamedTextColor.GOLD));
        List<Component> cl = new ArrayList<>();
        cl.add(Component.text("信用分: " + score).color(score > 400 ? NamedTextColor.GREEN : NamedTextColor.RED));
        cl.add(Component.text("可用额度: " + (int)(limit - principal)).color(NamedTextColor.YELLOW));
        cm.lore(cl);
        card.setItemMeta(cm);
        gui.setItem(11, card);
        ItemStack borrow = new ItemStack(Material.EMERALD);
        ItemMeta bm = borrow.getItemMeta();
        bm.displayName(Component.text("借入 1000 积分").color(NamedTextColor.GREEN));
        bm.lore(Collections.singletonList(Component.text("日息 0.05%").color(NamedTextColor.GRAY)));
        borrow.setItemMeta(bm);
        gui.setItem(13, borrow);
        ItemStack repay = new ItemStack(Material.REDSTONE_BLOCK);
        ItemMeta rm = repay.getItemMeta();
        rm.displayName(Component.text("全额还款").color(NamedTextColor.RED));
        List<Component> rl = new ArrayList<>();
        rl.add(Component.text("应还: " + moneyDf.format(total)).color(NamedTextColor.RED));
        rl.add(Component.text("(本金: " + (int)principal + ")").color(NamedTextColor.GRAY));
        rm.lore(rl);
        repay.setItemMeta(rm);
        gui.setItem(15, repay);
        player.openInventory(gui);
    }

    private int getRealPrice(int basePrice) { return Math.max(1, (int)(basePrice * marketIndex)); }
    private void saveHistory(double indexVal) {
        List<Double> history = itemsConfig.getDoubleList("market_data.history");
        history.add(0, indexVal);
        if (history.size() > 45) history.remove(history.size() - 1);
        itemsConfig.set("market_data.history", history);
    }

    // 借贷辅助
    private int getCreditScore(Player player) { return loanConfig.getInt(player.getUniqueId() + ".credit_score", BASE_CREDIT_SCORE); }
    private void setCreditScore(Player player, int score) { loanConfig.set(player.getUniqueId() + ".credit_score", score); saveLoanConfig(); }
    private double getPrincipal(Player player) { return loanConfig.getDouble(player.getUniqueId() + ".principal", 0.0); }
    private long getLoanDate(Player player) { return loanConfig.getLong(player.getUniqueId() + ".date", 0); }
    private boolean isFrozen(Player player) { return loanConfig.getBoolean(player.getUniqueId() + ".frozen", false); }
    private double calculateTotalDebt(Player player) {
        double principal = getPrincipal(player);
        if (principal <= 0) return 0;
        long days = (System.currentTimeMillis() - getLoanDate(player)) / (1000 * 60 * 60 * 24);
        if (days <= FREE_INTEREST_DAYS) return principal;
        return principal * Math.pow(1.0 + DAILY_INTEREST_RATE, days - FREE_INTEREST_DAYS);
    }
    private void checkOverdueStatus(Player player) {
        if (getPrincipal(player) <= 0) return;
        long days = (System.currentTimeMillis() - getLoanDate(player)) / (1000 * 60 * 60 * 24);
        if (days > OVERDUE_DAYS && !isFrozen(player)) {
            setCreditScore(player, Math.max(0, getCreditScore(player) - 100));
            loanConfig.set(player.getUniqueId() + ".frozen", true);
            saveLoanConfig();
            player.sendMessage(Component.text("❌ 严重警告：贷款逾期！账户已冻结！").color(NamedTextColor.DARK_RED));
        }
    }

    // 积分操作
    private boolean takePointsOffline(OfflinePlayer player, int amount) {
        Scoreboard board = Bukkit.getScoreboardManager().getMainScoreboard();
        Objective obj = board.getObjective(SCORE_NAME);
        if (obj == null) return false;
        Score s = obj.getScore(player.getName());
        if (s.getScore() >= amount) { s.setScore(s.getScore() - amount); return true; }
        return false;
    }
    private boolean takePoints(Player player, int amount) { return takePointsOffline(player, amount); }
    private void addPoints(Player player, int amount) {
        Scoreboard board = Bukkit.getScoreboardManager().getMainScoreboard();
        Objective obj = board.getObjective(SCORE_NAME);
        if (obj != null) { Score s = obj.getScore(player.getName()); s.setScore(s.getScore() + amount); }
    }
    private void addItemToShop(Player player, int price) {
        ItemStack itemInHand = player.getInventory().getItemInMainHand();
        int freeSlot = -1;
        for (int i = 0; i < 54; i++) { if (!itemsConfig.contains("shop_items." + i)) { freeSlot = i; break; } }
        if (freeSlot != -1) {
            itemsConfig.set("shop_items." + freeSlot + ".item", itemInHand);
            itemsConfig.set("shop_items." + freeSlot + ".price", price);
            saveItemsConfig();
            player.sendMessage(Component.text("上架成功").color(NamedTextColor.GREEN));
        }
    }

    // --- 核心点击事件 (完全恢复) ---
    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        Component title = event.getView().title();
        boolean isShop = title.equals(TITLE_SHOP);
        boolean isAdmin = title.equals(TITLE_ADMIN);
        boolean isBank = title.equals(TITLE_BANK);
        boolean isHistory = title.equals(TITLE_HISTORY);

        if (!isShop && !isAdmin && !isBank && !isHistory) return;

        if (event.getClickedInventory() == null || event.getCurrentItem() == null) return;
        Player player = (Player) event.getWhoClicked();
        Inventory clickedInv = event.getClickedInventory();
        Inventory topInv = event.getView().getTopInventory();

        // 允许操作背包 (防Shift)
        if (!clickedInv.equals(topInv)) {
            if (event.isShiftClick()) event.setCancelled(true);
            else event.setCancelled(false);
            return;
        }
        event.setCancelled(true);

        // 银行逻辑
        if (isBank) {
            if (event.getSlot() == 13 && event.getCurrentItem().getType() == Material.EMERALD) {
                if (isFrozen(player)) { player.sendMessage(Component.text("账户冻结！").color(NamedTextColor.RED)); return; }
                int limit = getCreditScore(player) * 20;
                if (getPrincipal(player) + 1000 > limit) { player.sendMessage(Component.text("额度不足").color(NamedTextColor.RED)); return; }
                double oldP = getPrincipal(player);
                loanConfig.set(player.getUniqueId() + ".principal", oldP + 1000);
                if (oldP == 0) loanConfig.set(player.getUniqueId() + ".date", System.currentTimeMillis());
                saveLoanConfig();
                addPoints(player, 1000);
                openBankGUI(player);
            }
            if (event.getSlot() == 15 && event.getCurrentItem().getType() == Material.REDSTONE_BLOCK) {
                double debt = calculateTotalDebt(player);
                if (debt <= 0) return;
                if (takePoints(player, (int)Math.ceil(debt))) {
                    loanConfig.set(player.getUniqueId() + ".principal", 0.0);
                    loanConfig.set(player.getUniqueId() + ".date", 0);
                    if (isFrozen(player)) {
                        loanConfig.set(player.getUniqueId() + ".frozen", false);
                        setCreditScore(player, Math.min(BASE_CREDIT_SCORE, getCreditScore(player) + 20));
                    } else {
                        setCreditScore(player, Math.min(900, getCreditScore(player) + 5));
                    }
                    saveLoanConfig();
                    player.sendMessage(Component.text("还款成功！").color(NamedTextColor.GREEN));
                    openBankGUI(player);
                } else {
                    player.sendMessage(Component.text("积分不足").color(NamedTextColor.RED));
                }
            }
            return;
        }

        // 商店逻辑
        if (isShop) {
            if (event.getSlot() == 53 && event.getCurrentItem().getType() == Material.BOOK) { openHistoryGUI(player); return; }
            String key = String.valueOf(event.getSlot());
            if (!itemsConfig.contains("shop_items." + key)) return;
            int base = itemsConfig.getInt("shop_items." + key + ".price");
            int real = getRealPrice(base);
            ItemStack item = itemsConfig.getItemStack("shop_items." + key + ".item");
            if (item == null) return;

            ItemStack tradeItem;
            ItemMeta meta = item.getItemMeta();
            boolean isSpecial = (meta instanceof FireworkMeta) || (meta instanceof PotionMeta);
            boolean isPlain = !meta.hasDisplayName() && !meta.hasLore() && !meta.hasEnchants() && !isSpecial;
            if (isPlain) tradeItem = new ItemStack(item.getType(), item.getAmount());
            else tradeItem = item.clone();

            if (event.getClick().isLeftClick()) {
                if (takePoints(player, real)) {
                    if (player.getInventory().firstEmpty() == -1) {
                        var leftover = player.getInventory().addItem(tradeItem);
                        if (!leftover.isEmpty()) {
                            player.sendMessage(Component.text("背包已满，积分退回").color(NamedTextColor.RED));
                            addPoints(player, real);
                        } else player.sendMessage(Component.text("购买成功").color(NamedTextColor.GREEN));
                    } else {
                        player.getInventory().addItem(tradeItem);
                        player.sendMessage(Component.text("购买成功").color(NamedTextColor.GREEN));
                    }
                } else player.sendMessage(Component.text("积分不足").color(NamedTextColor.RED));
            } else if (event.getClick().isRightClick()) {
                if (player.getInventory().containsAtLeast(tradeItem, tradeItem.getAmount())) {
                    player.getInventory().removeItem(tradeItem);
                    addPoints(player, real);
                    player.sendMessage(Component.text("出售成功").color(NamedTextColor.GREEN));
                }
            }
        }

        // 管理员下架
        if (isAdmin && event.getClick().isRightClick()) {
            String key = String.valueOf(event.getSlot());
            if (itemsConfig.contains("shop_items." + key)) {
                itemsConfig.set("shop_items." + key, null);
                saveItemsConfig();
                player.sendMessage(Component.text("已下架").color(NamedTextColor.YELLOW));
                player.closeInventory();
            }
        }
    }
}