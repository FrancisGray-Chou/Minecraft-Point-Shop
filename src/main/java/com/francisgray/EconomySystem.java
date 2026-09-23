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
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Score;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.ScoreboardManager;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.IOException;
import java.text.DecimalFormat;
import java.util.*;

public class EconomySystem extends JavaPlugin implements Listener, CommandExecutor {

    private static final String SCORE_NAME = "points";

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

    private enum MenuType {
        SHOP, ADMIN, HISTORY, BANK
    }

    private static final class EconomyMenuHolder implements InventoryHolder {
        private final MenuType type;
        private Inventory inventory;

        private EconomyMenuHolder(MenuType type) {
            this.type = type;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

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
        loadMarketState();

        if (getCommand("shop") != null) getCommand("shop").setExecutor(this);
        if (getCommand("land") != null) getCommand("land").setExecutor(this);

        ensureScoreboardObjective();

        getServer().getPluginManager().registerEvents(this, this);

        startDayWatcher();
        startTaxTimer();

        getLogger().info("EconomySystem (v6.1 完整修复版) 已启动！");
    }

    private void startDayWatcher() {
        new BukkitRunnable() {
            @Override
            public void run() {
                if (Bukkit.getWorlds().isEmpty()) return;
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
            public void run() {
                collectLandTax();
            }
        }.runTaskTimer(this, 20L * 60 * 60 * 24, 20L * 60 * 60 * 24);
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
        if (newIndex < 0.3) {
            newIndex = 0.3;
            totalChange = 0.0;
        } else if (newIndex > 3.0) {
            newIndex = 3.0;
            totalChange = 0.0;
        }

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
            if (!getDataFolder().exists() && !getDataFolder().mkdirs()) {
                throw new IOException("无法创建插件数据目录");
            }

            itemsFile = new File(getDataFolder(), "items.yml");
            createConfigFile(itemsFile);
            itemsConfig = YamlConfiguration.loadConfiguration(itemsFile);

            loanFile = new File(getDataFolder(), "loans.yml");
            createConfigFile(loanFile);
            loanConfig = YamlConfiguration.loadConfiguration(loanFile);

            mobsFile = new File(getDataFolder(), "mobs.yml");
            if (!mobsFile.exists()) {
                createConfigFile(mobsFile);
                mobsConfig = YamlConfiguration.loadConfiguration(mobsFile);
                mobsConfig.set("mobs.ZOMBIE", 5);
                mobsConfig.set("mobs.CREEPER", 10);
                mobsConfig.save(mobsFile);
            }
            mobsConfig = YamlConfiguration.loadConfiguration(mobsFile);

            landsFile = new File(getDataFolder(), "lands.yml");
            createConfigFile(landsFile);
            landsConfig = YamlConfiguration.loadConfiguration(landsFile);

        } catch (IOException e) {
            throw new IllegalStateException("无法初始化经济系统配置文件", e);
        }
    }

    private void createConfigFile(File file) throws IOException {
        if (!file.exists() && !file.createNewFile()) {
            throw new IOException("无法创建配置文件: " + file.getName());
        }
    }

    private void reloadConfigs() {
        itemsConfig = YamlConfiguration.loadConfiguration(itemsFile);
        loanConfig = YamlConfiguration.loadConfiguration(loanFile);
        mobsConfig = YamlConfiguration.loadConfiguration(mobsFile);
        landsConfig = YamlConfiguration.loadConfiguration(landsFile);

        loadMarketState();
    }

    private void loadMarketState() {
        marketIndex = itemsConfig.getDouble("market_data.market_index", 1.0);
        if (!Double.isFinite(marketIndex)) marketIndex = 1.0;
        marketIndex = Math.max(0.3, Math.min(3.0, marketIndex));

        dailyChange = itemsConfig.getDouble("market_data.daily_change", 0.0);
        if (!Double.isFinite(dailyChange)) dailyChange = 0.0;
        dailyChange = Math.max(-1.0, Math.min(1.0, dailyChange));

        dailyNewsTitle = Objects.requireNonNullElse(
                itemsConfig.getString("market_data.news_title"), "市场平稳运行中");
        dailyNewsDesc = Objects.requireNonNullElse(
                itemsConfig.getString("market_data.news_desc"), "专家表示今日无重大事件发生。");
    }

    private void saveItemsConfig() {
        try {
            itemsConfig.set("market_data.market_index", marketIndex);
            itemsConfig.set("market_data.daily_change", dailyChange);
            itemsConfig.set("market_data.news_title", dailyNewsTitle);
            itemsConfig.set("market_data.news_desc", dailyNewsDesc);
            itemsConfig.save(itemsFile);
        } catch (IOException e) {
            getLogger().severe("无法保存 items.yml: " + e.getMessage());
        }
    }

    private void saveLoanConfig() {
        try {
            loanConfig.save(loanFile);
        } catch (IOException e) {
            getLogger().severe("无法保存 loans.yml: " + e.getMessage());
        }
    }

    private void saveLandsConfig() {
        try {
            landsConfig.save(landsFile);
        } catch (IOException e) {
            getLogger().severe("无法保存 lands.yml: " + e.getMessage());
        }
    }

    private void ensureScoreboardObjective() {
        ScoreboardManager manager = Bukkit.getScoreboardManager();
        if (manager == null) {
            getLogger().severe("无法访问计分板，积分功能将不可用。");
            return;
        }
        Scoreboard board = manager.getMainScoreboard();
        if (board.getObjective(SCORE_NAME) == null) {
            board.registerNewObjective(SCORE_NAME, "dummy", Component.text("积分"));
            getLogger().info("已创建 points 计分目标。");
        }
    }

    private boolean hasScoreboardObjective() {
        ScoreboardManager manager = Bukkit.getScoreboardManager();
        return manager != null && manager.getMainScoreboard().getObjective(SCORE_NAME) != null;
    }

    // --- 领地系统 ---
    private String getChunkKey(Chunk chunk) {
        return chunk.getWorld().getName() + "_" + chunk.getX() + "_" + chunk.getZ();
    }

    private boolean isLandClaimed(Chunk chunk) {
        return landsConfig.contains("lands." + getChunkKey(chunk));
    }

    private UUID getLandOwner(Chunk chunk) {
        String path = "lands." + getChunkKey(chunk) + ".owner";
        String uuidStr = landsConfig.getString(path);
        if (uuidStr == null) return null;
        try {
            return UUID.fromString(uuidStr);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private boolean canInteract(Player player, Location loc) {
        Chunk chunk = loc.getChunk();
        if (!isLandClaimed(chunk)) return true;
        UUID ownerId = getLandOwner(chunk);
        return player.hasPermission("economy.admin") || (ownerId != null && ownerId.equals(player.getUniqueId()));
    }

    private void collectLandTax() {
        if (!landsConfig.contains("lands")) return;
        ScoreboardManager manager = Bukkit.getScoreboardManager();
        if (manager == null) return;
        Scoreboard board = manager.getMainScoreboard();
        if (board.getObjective(SCORE_NAME) == null) {
            getLogger().warning("找不到 points 计分目标，跳过本次领地税收，避免错误收回领地。");
            return;
        }
        int taxRate = 1;
        ConfigurationSection lands = landsConfig.getConfigurationSection("lands");
        if (lands == null) return;
        for (String key : lands.getKeys(false)) {
            String uuidStr = lands.getString(key + ".owner");
            if (uuidStr == null) continue;
            UUID ownerId;
            try {
                ownerId = UUID.fromString(uuidStr);
            } catch (IllegalArgumentException e) {
                getLogger().warning("领地配置 lands." + key + " 的 owner UUID 无效，已跳过税收。");
                continue;
            }
            OfflinePlayer owner = Bukkit.getOfflinePlayer(ownerId);
            if (owner.getName() == null) {
                getLogger().warning("无法解析领地 " + key + " 的玩家名称，已跳过税收。");
                continue;
            }
            if (!takePointsOffline(owner, taxRate)) {
                landsConfig.set("lands." + key, null);
                if (owner.isOnline())
                    ((Player) owner).sendMessage(Component.text("❌ 因欠税，您的领地已被收回！").color(NamedTextColor.RED));
            }
        }
        saveLandsConfig();
    }

    // --- 监听器 ---
    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        if (!canInteract(event.getPlayer(), event.getBlock().getLocation())) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(Component.text("🚫 私人领地，禁止破坏！").color(NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        if (!canInteract(event.getPlayer(), event.getBlock().getLocation())) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(Component.text("🚫 私人领地，禁止放置！").color(NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        if (!canInteract(event.getPlayer(), event.getBlock().getLocation())) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(Component.text("🚫 私人领地，禁止倾倒液体！").color(NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent event) {
        if (!canInteract(event.getPlayer(), event.getBlock().getLocation())) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(Component.text("🚫 私人领地，禁止取用液体！").color(NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onFluidFlow(BlockFromToEvent event) {
        Chunk source = event.getBlock().getChunk();
        Chunk destination = event.getToBlock().getChunk();
        if (!isLandClaimed(destination)) return;

        UUID destinationOwner = getLandOwner(destination);
        UUID sourceOwner = isLandClaimed(source) ? getLandOwner(source) : null;
        if (destinationOwner == null || !destinationOwner.equals(sourceOwner)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getClickedBlock() == null) return;
        if (event.getAction().isRightClick()) {
            if (!canInteract(event.getPlayer(), event.getClickedBlock().getLocation())) {
                Material type = event.getClickedBlock().getType();
                String materialName = type.name();
                boolean protectedBlock = event.getClickedBlock().getState() instanceof InventoryHolder
                        || materialName.endsWith("_DOOR")
                        || materialName.endsWith("_TRAPDOOR")
                        || materialName.endsWith("_FENCE_GATE")
                        || materialName.endsWith("_BUTTON")
                        || materialName.endsWith("_PRESSURE_PLATE")
                        || type == Material.LEVER
                        || type == Material.NOTE_BLOCK
                        || type == Material.JUKEBOX;
                if (protectedBlock) {
                    event.setCancelled(true);
                    event.getPlayer().sendMessage(Component.text("🚫 私人领地，禁止交互！").color(NamedTextColor.RED));
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        event.blockList().removeIf(block -> isLandClaimed(block.getChunk()));
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        event.blockList().removeIf(block -> isLandClaimed(block.getChunk()));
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
        if (!(sender instanceof Player player)) {
            sender.sendMessage("此命令仅供玩家使用。");
            return true;
        }

        if (command.getName().equalsIgnoreCase("land")) {
            if (args.length == 0) {
                player.sendMessage(Component.text("用法: /land [claim|info|unclaim]").color(NamedTextColor.YELLOW));
                return true;
            }
            Chunk chunk = player.getLocation().getChunk();
            String key = getChunkKey(chunk);
            if (args[0].equalsIgnoreCase("claim")) {
                if (isLandClaimed(chunk)) {
                    player.sendMessage(Component.text("❌ 此地已有主！").color(NamedTextColor.RED));
                    return true;
                }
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
                    UUID ownerId = getLandOwner(chunk);
                    if (ownerId == null) {
                        player.sendMessage(Component.text("❌ 领地数据无效，请联系管理员。").color(NamedTextColor.RED));
                    } else {
                        String name = Bukkit.getOfflinePlayer(ownerId).getName();
                        player.sendMessage(Component.text("🏰 领主: " + (name == null ? ownerId.toString() : name)).color(NamedTextColor.GOLD));
                    }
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

        if (command.getName().equalsIgnoreCase("shop")) {
            if (args.length == 0) {
                if (isFrozen(player)) {
                    player.sendMessage(Component.text("🚫 账户冻结").color(NamedTextColor.RED));
                    return true;
                }
                openShopGUI(player, false);
                return true;
            }
            if (args[0].equalsIgnoreCase("history")) {
                openHistoryGUI(player);
                return true;
            }
            if (args[0].equalsIgnoreCase("bank")) {
                checkOverdueStatus(player);
                openBankGUI(player);
                return true;
            }
            if (player.hasPermission("economy.admin")) {
                if (args[0].equalsIgnoreCase("add")) {
                    if (args.length < 2) {
                        player.sendMessage(Component.text("用法: /shop add <价格>").color(NamedTextColor.YELLOW));
                        return true;
                    }
                    try {
                        addItemToShop(player, Integer.parseInt(args[1]));
                    } catch (NumberFormatException e) {
                        player.sendMessage(Component.text("价格必须是有效整数。").color(NamedTextColor.RED));
                    }
                    return true;
                }
                if (args[0].equalsIgnoreCase("manager")) {
                    openShopGUI(player, true);
                    return true;
                }
                if (args[0].equalsIgnoreCase("nextday")) {
                    updateMarket();
                    return true;
                }
                if (args[0].equalsIgnoreCase("reset")) {
                    this.marketIndex = 1.0;
                    this.dailyChange = 0.0;
                    this.dailyNewsTitle = "市场指数已重置";
                    this.dailyNewsDesc = "经济指数已恢复至基准水平。";
                    saveItemsConfig();
                    player.sendMessage(Component.text("经济指数已重置").color(NamedTextColor.GREEN));
                    return true;
                }
                if (args[0].equalsIgnoreCase("reload")) {
                    reloadConfigs();
                    player.sendMessage(Component.text("所有配置已重载。").color(NamedTextColor.GREEN));
                    return true;
                }
            }
        }
        return false;
    }

    // --- GUI 逻辑 ---
    private Inventory createMenu(MenuType type, int size, Component title) {
        EconomyMenuHolder holder = new EconomyMenuHolder(type);
        Inventory inventory = Bukkit.createInventory(holder, size, title);
        holder.inventory = inventory;
        return inventory;
    }

    private void openShopGUI(Player player, boolean isAdminMode) {
        Inventory gui = createMenu(isAdminMode ? MenuType.ADMIN : MenuType.SHOP, 54,
                isAdminMode ? TITLE_ADMIN : TITLE_SHOP);
        if (itemsConfig.contains("shop_items")) {
            ConfigurationSection section = itemsConfig.getConfigurationSection("shop_items");
            if (section != null) for (String key : section.getKeys(false)) {
                try {
                    int slot = Integer.parseInt(key);
                    if (slot < 0 || slot >= 54) continue;
                    ItemStack original = section.getItemStack(key + ".item");
                    int base = section.getInt(key + ".price");
                    int real = getRealPrice(base);
                    if (original != null) {
                        ItemStack show = original.clone();
                        ItemMeta meta = show.getItemMeta();
                        List<Component> lore = meta.hasLore() ? new ArrayList<>(meta.lore()) : new ArrayList<>();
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
                } catch (RuntimeException e) {
                    getLogger().warning("无法加载商店槽位 " + key + ": " + e.getMessage());
                }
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
        List<Double> history = itemsConfig.getDoubleList("market_data.history");
        Inventory gui = createMenu(MenuType.HISTORY, 54, TITLE_HISTORY);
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
        if (percent >= 150) {
            mat = Material.RED_STAINED_GLASS_PANE;
            color = NamedTextColor.DARK_RED;
        } else if (percent >= 105) {
            mat = Material.ORANGE_STAINED_GLASS_PANE;
            color = NamedTextColor.RED;
        } else if (percent <= 50) {
            mat = Material.LIME_STAINED_GLASS_PANE;
            color = NamedTextColor.DARK_GREEN;
        } else if (percent <= 95) {
            mat = Material.GREEN_STAINED_GLASS_PANE;
            color = NamedTextColor.GREEN;
        } else {
            mat = Material.WHITE_STAINED_GLASS_PANE;
            color = NamedTextColor.GRAY;
        }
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
        Inventory gui = createMenu(MenuType.BANK, 27, TITLE_BANK);
        int score = getCreditScore(player);
        double principal = getPrincipal(player);
        double total = calculateTotalDebt(player);
        int limit = score * 20;
        ItemStack card = new ItemStack(Material.NAME_TAG);
        ItemMeta cm = card.getItemMeta();
        cm.displayName(Component.text("信用账户").color(NamedTextColor.GOLD));
        List<Component> cl = new ArrayList<>();
        cl.add(Component.text("信用分: " + score).color(score > 400 ? NamedTextColor.GREEN : NamedTextColor.RED));
        cl.add(Component.text("可用额度: " + (int) Math.max(0, limit - total)).color(NamedTextColor.YELLOW));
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
        rl.add(Component.text("(本金: " + (int) principal + ")").color(NamedTextColor.GRAY));
        rm.lore(rl);
        repay.setItemMeta(rm);
        gui.setItem(15, repay);
        player.openInventory(gui);
    }

    private int getRealPrice(int basePrice) {
        return Math.max(1, (int) (basePrice * marketIndex));
    }

    private void saveHistory(double indexVal) {
        List<Double> history = itemsConfig.getDoubleList("market_data.history");
        history.add(0, indexVal);
        if (history.size() > 45) history.remove(history.size() - 1);
        itemsConfig.set("market_data.history", history);
    }

    // 借贷辅助
    private int getCreditScore(Player player) {
        return Math.max(0, Math.min(900,
                loanConfig.getInt(player.getUniqueId() + ".credit_score", BASE_CREDIT_SCORE)));
    }

    private void setCreditScore(Player player, int score) {
        loanConfig.set(player.getUniqueId() + ".credit_score", score);
        saveLoanConfig();
    }

    private double getPrincipal(Player player) {
        double principal = loanConfig.getDouble(player.getUniqueId() + ".principal", 0.0);
        return Double.isFinite(principal) ? Math.max(0.0, principal) : 0.0;
    }

    private long getLoanDate(Player player) {
        return loanConfig.getLong(player.getUniqueId() + ".date", 0);
    }

    private boolean isFrozen(Player player) {
        return loanConfig.getBoolean(player.getUniqueId() + ".frozen", false);
    }

    private double calculateTotalDebt(Player player) {
        double principal = getPrincipal(player);
        if (principal <= 0) return 0;
        long now = System.currentTimeMillis();
        long loanDate = getLoanDate(player);
        if (loanDate <= 0 || loanDate > now) return principal;
        long days = (now - loanDate) / (1000 * 60 * 60 * 24);
        if (days <= FREE_INTEREST_DAYS) return principal;
        double total = principal * Math.pow(1.0 + DAILY_INTEREST_RATE, days - FREE_INTEREST_DAYS);
        return Double.isFinite(total) ? total : Double.MAX_VALUE;
    }

    private void checkOverdueStatus(Player player) {
        if (getPrincipal(player) <= 0) return;
        long loanDate = getLoanDate(player);
        if (loanDate <= 0 || loanDate > System.currentTimeMillis()) return;
        long days = (System.currentTimeMillis() - loanDate) / (1000 * 60 * 60 * 24);
        if (days >= OVERDUE_DAYS && !isFrozen(player)) {
            setCreditScore(player, Math.max(0, getCreditScore(player) - 100));
            loanConfig.set(player.getUniqueId() + ".frozen", true);
            saveLoanConfig();
            player.sendMessage(Component.text("❌ 严重警告：贷款逾期！账户已冻结！").color(NamedTextColor.DARK_RED));
        }
    }

    // 积分操作
    private boolean takePointsOffline(OfflinePlayer player, int amount) {
        ScoreboardManager manager = Bukkit.getScoreboardManager();
        if (manager == null || amount <= 0 || player.getName() == null) return false;
        Scoreboard board = manager.getMainScoreboard();
        Objective obj = board.getObjective(SCORE_NAME);
        if (obj == null) return false;
        Score s = obj.getScore(player.getName());
        if (s.getScore() >= amount) {
            s.setScore(s.getScore() - amount);
            return true;
        }
        return false;
    }

    private boolean takePoints(Player player, int amount) {
        return takePointsOffline(player, amount);
    }

    private boolean canReceivePoints(Player player, int amount) {
        if (amount <= 0 || !hasScoreboardObjective()) return false;
        Objective objective = Bukkit.getScoreboardManager().getMainScoreboard().getObjective(SCORE_NAME);
        int current = objective.getScore(player.getName()).getScore();
        return (long) current + amount <= Integer.MAX_VALUE;
    }

    private void addPoints(Player player, int amount) {
        ScoreboardManager manager = Bukkit.getScoreboardManager();
        if (manager == null || amount <= 0) return;
        Objective obj = manager.getMainScoreboard().getObjective(SCORE_NAME);
        if (obj == null) {
            getLogger().warning("找不到 points 计分目标，无法发放积分。");
            return;
        }
        Score score = obj.getScore(player.getName());
        long updated = Math.max(0L, (long) score.getScore()) + amount;
        score.setScore((int) Math.min(Integer.MAX_VALUE, updated));
    }

    private void addItemToShop(Player player, int price) {
        if (price <= 0) {
            player.sendMessage(Component.text("价格必须大于 0。").color(NamedTextColor.RED));
            return;
        }
        ItemStack itemInHand = player.getInventory().getItemInMainHand();
        if (itemInHand.getType().isAir()) {
            player.sendMessage(Component.text("请先将要上架的物品拿在主手中。").color(NamedTextColor.RED));
            return;
        }
        int freeSlot = -1;
        for (int i = 0; i < 53; i++) {
            if (!itemsConfig.contains("shop_items." + i)) {
                freeSlot = i;
                break;
            }
        }
        if (freeSlot != -1) {
            itemsConfig.set("shop_items." + freeSlot + ".item", itemInHand);
            itemsConfig.set("shop_items." + freeSlot + ".price", price);
            saveItemsConfig();
            player.sendMessage(Component.text("上架成功").color(NamedTextColor.GREEN));
        } else {
            player.sendMessage(Component.text("商店已满，无法继续上架。").color(NamedTextColor.RED));
        }
    }

    private boolean canFitInStorage(PlayerInventory inventory, ItemStack item) {
        int remaining = item.getAmount();
        int stackLimit = Math.min(inventory.getMaxStackSize(), item.getMaxStackSize());
        for (ItemStack slot : inventory.getStorageContents()) {
            if (slot == null || slot.getType().isAir()) {
                remaining -= stackLimit;
            } else if (slot.isSimilar(item)) {
                remaining -= Math.max(0, stackLimit - slot.getAmount());
            }
            if (remaining <= 0) return true;
        }
        return false;
    }

    private ItemStack[] copyStorageContents(PlayerInventory inventory) {
        ItemStack[] contents = inventory.getStorageContents();
        for (int i = 0; i < contents.length; i++) {
            if (contents[i] != null) contents[i] = contents[i].clone();
        }
        return contents;
    }

    // --- 菜单事件 ---
    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        Inventory topInv = event.getView().getTopInventory();
        if (!(topInv.getHolder() instanceof EconomyMenuHolder menuHolder)) return;
        event.setCancelled(true);
        if (event.getClickedInventory() == null || !event.getClickedInventory().equals(topInv)) return;
        if (event.getCurrentItem() == null || event.getCurrentItem().getType().isAir()) return;

        Player player = (Player) event.getWhoClicked();

        // 银行逻辑
        if (menuHolder.type == MenuType.BANK) {
            checkOverdueStatus(player);
            if (event.getSlot() == 13 && event.getCurrentItem().getType() == Material.EMERALD) {
                if (isFrozen(player)) {
                    player.sendMessage(Component.text("账户冻结！").color(NamedTextColor.RED));
                    return;
                }
                int limit = getCreditScore(player) * 20;
                if (calculateTotalDebt(player) + 1000 > limit) {
                    player.sendMessage(Component.text("额度不足").color(NamedTextColor.RED));
                    return;
                }
                if (!canReceivePoints(player, 1000)) {
                    player.sendMessage(Component.text("积分账户不可用或已达到上限。").color(NamedTextColor.RED));
                    return;
                }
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
                if (debt > Integer.MAX_VALUE) {
                    player.sendMessage(Component.text("贷款金额超过积分计分板上限，请联系管理员处理。").color(NamedTextColor.RED));
                    return;
                }
                if (takePoints(player, (int) Math.ceil(debt))) {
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
        if (menuHolder.type == MenuType.SHOP) {
            if (event.getSlot() == 53 && event.getCurrentItem().getType() == Material.BOOK) {
                openHistoryGUI(player);
                return;
            }
            checkOverdueStatus(player);
            if (isFrozen(player)) {
                player.sendMessage(Component.text("账户冻结，暂时无法交易。").color(NamedTextColor.RED));
                return;
            }
            String key = String.valueOf(event.getSlot());
            if (!itemsConfig.contains("shop_items." + key)) return;
            int base = itemsConfig.getInt("shop_items." + key + ".price");
            int real = getRealPrice(base);
            ItemStack item = itemsConfig.getItemStack("shop_items." + key + ".item");
            if (item == null) return;

            ItemStack tradeItem = item.clone();

            if (event.getClick().isLeftClick()) {
                PlayerInventory inventory = player.getInventory();
                if (!canFitInStorage(inventory, tradeItem)) {
                    player.sendMessage(Component.text("背包空间不足。").color(NamedTextColor.RED));
                    return;
                }
                if (!takePoints(player, real)) {
                    player.sendMessage(Component.text("积分不足").color(NamedTextColor.RED));
                    return;
                }
                ItemStack[] before = copyStorageContents(inventory);
                if (!inventory.addItem(tradeItem.clone()).isEmpty()) {
                    inventory.setStorageContents(before);
                    addPoints(player, real);
                    player.sendMessage(Component.text("购买失败，积分已退回。").color(NamedTextColor.RED));
                    return;
                }
                player.sendMessage(Component.text("购买成功").color(NamedTextColor.GREEN));
            } else if (event.getClick().isRightClick()) {
                if (player.getInventory().containsAtLeast(tradeItem, tradeItem.getAmount())) {
                    if (!canReceivePoints(player, real)) {
                        player.sendMessage(Component.text("积分账户不可用或已达到上限。").color(NamedTextColor.RED));
                        return;
                    }
                    ItemStack[] before = copyStorageContents(player.getInventory());
                    if (!player.getInventory().removeItem(tradeItem.clone()).isEmpty()) {
                        player.getInventory().setStorageContents(before);
                        return;
                    }
                    addPoints(player, real);
                    player.sendMessage(Component.text("出售成功").color(NamedTextColor.GREEN));
                }
            }
        }

        // 管理员下架
        if (menuHolder.type == MenuType.ADMIN && event.getClick().isRightClick()) {
            String key = String.valueOf(event.getSlot());
            if (itemsConfig.contains("shop_items." + key)) {
                itemsConfig.set("shop_items." + key, null);
                saveItemsConfig();
                player.sendMessage(Component.text("已下架").color(NamedTextColor.YELLOW));
                player.closeInventory();
            }
        }
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof EconomyMenuHolder) {
            event.setCancelled(true);
        }
    }
}
