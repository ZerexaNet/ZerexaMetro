package net.zerexa.metro;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import net.milkbowl.vault.economy.Economy;
import net.zerexa.nations.NationsAPI;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

public final class ZerexaMetro extends JavaPlugin {
    public static NamespacedKey TRAIN_KEY;
    public static NamespacedKey TICKET_KEY;
    public MetroStore store;
    public MetroGui gui;
    public final List<Train> trains = new CopyOnWriteArrayList<>();
    private Economy economy;

    @Override
    public void onEnable() {
        TRAIN_KEY = new NamespacedKey(this, "metro_train");
        TICKET_KEY = new NamespacedKey(this, "metro_ticket");
        saveDefaultConfig();
        store = new MetroStore(this);
        store.load();
        if (getServer().getPluginManager().getPlugin("Vault") != null) {
            RegisteredServiceProvider<Economy> rsp =
                    getServer().getServicesManager().getRegistration(Economy.class);
            if (rsp != null) economy = rsp.getProvider();
        }
        MetroCommand cmd = new MetroCommand(this);
        getCommand("metro").setExecutor(cmd);
        getCommand("metro").setTabCompleter(cmd);
        getServer().getPluginManager().registerEvents(new MetroListener(this), this);
        gui = new MetroGui(this);
        getServer().getPluginManager().registerEvents(gui, this);

        // 列车 tick (全局调度器分发到各列车所在区域)
        getServer().getGlobalRegionScheduler().runAtFixedRate(this, task -> {
            trains.removeIf(Train::isRemoved);
            for (Train t : trains) t.tick();
        }, 1L, 1L);

        // 维持列车数 + 发车牌刷新
        getServer().getGlobalRegionScheduler().runAtFixedRate(this, task -> {
            if (getConfig().getBoolean("maintain-trains", true)) {
                for (MetroModel.Line line : store.lines.values()) {
                    long running = trains.stream()
                            .filter(tr -> tr.line.id.equals(line.id) && !tr.isRemoved()).count();
                    for (long i = running; i < line.autoTrains; i++)
                        spawnTrain(line, (int) i % Math.max(1, line.stations(store).size()));
                }
            }
            updateBoards();
        }, 600L, 600L);

        // 自动发车 (延迟等世界加载)
        getServer().getGlobalRegionScheduler().runDelayed(this, task -> {
            for (MetroModel.Line line : store.lines.values()) {
                for (int i = 0; i < line.autoTrains; i++) spawnTrain(line, i);
            }
        }, 100L);

        getLogger().info("ZerexaMetro 已启用: " + store.lines.size() + " 条线路, "
                + store.stations.size() + " 座车站, 国家联动: "
                + (NationsAPI.instance() != null ? "已连接 ZerexaNations" : "未安装 ZerexaNations"));
    }

    @Override
    public void onDisable() {
        for (Train t : trains) t.remove();
        trains.clear();
        if (store != null) store.saveSync();
    }

    /** 刷新所有发车牌 (告示牌显示下一班车)。 */
    public void updateBoards() {
        for (MetroModel.Board board : store.boards) {
            org.bukkit.World world = getServer().getWorld(board.world);
            if (world == null) continue;
            Location loc = new Location(world, board.x, board.y, board.z);
            getServer().getRegionScheduler().run(this, loc, task -> {
                var block = loc.getBlock();
                if (!(block.getState() instanceof org.bukkit.block.Sign sign)) return;
                MetroModel.Station station = store.stations.get(board.stationId.toLowerCase());
                MetroModel.Line line = store.lines.get(board.lineId.toLowerCase());
                if (station == null || line == null) return;
                int bestEta = -1;
                for (Train train : trains) {
                    if (!train.line.id.equals(line.id)) continue;
                    int eta = train.etaSeconds(station.id);
                    if (eta >= 0 && (bestEta < 0 || eta < bestEta)) bestEta = eta;
                }
                var side = sign.getSide(org.bukkit.block.sign.Side.FRONT);
                side.line(0, lineComponent(line));
                side.line(1, stationComponent(station, ""));
                side.line(2, Component.text(bestEta < 0 ? "暂无列车"
                        : bestEta <= 15 ? "列车进站" : "下一班 " + (bestEta / 60) + "分"
                                + String.format("%02d", bestEta % 60) + "秒",
                        NamedTextColor.GREEN));
                side.line(3, Component.text("ZerexaMetro", NamedTextColor.DARK_GRAY));
                sign.update();
            });
        }
    }

    public Economy economy() {
        if (economy == null && getServer().getPluginManager().getPlugin("Vault") != null) {
            RegisteredServiceProvider<Economy> rsp =
                    getServer().getServicesManager().getRegistration(Economy.class);
            if (rsp != null) economy = rsp.getProvider();
        }
        return economy;
    }

    public Train spawnTrain(MetroModel.Line line, int startStationIndex) {
        Train train = new Train(this, line, startStationIndex);
        if (!train.spawn()) {
            getLogger().warning("线路 " + line.id + " 无法发车: 至少需要 2 座车站且世界已加载");
            return null;
        }
        trains.add(train);
        return train;
    }

    public void removeTrains(String lineId) {
        for (Train t : trains) {
            if (lineId == null || t.line.id.equalsIgnoreCase(lineId)) t.remove();
        }
        trains.removeIf(Train::isRemoved);
    }

    /** 票价: 线路价或默认价, 本国公民折扣。 */
    public double fareFor(Player player, MetroModel.Line line, MetroModel.Station station) {
        double fare = (line != null && line.fare >= 0) ? line.fare
                : getConfig().getDouble("default-fare", 2.0);
        String nation = station != null && station.nation != null && !station.nation.isBlank()
                ? station.nation : (line != null ? line.nation : "");
        NationsAPI api = NationsAPI.instance();
        if (api != null && nation != null && !nation.isBlank()) {
            if (api.isCitizen(player.getUniqueId(), nation))
                fare *= getConfig().getDouble("citizen-discount", 0.5);
            fare *= api.fareModifier(player.getUniqueId(), nation); // 制裁加倍/贸易协定八折
        }
        return Math.round(fare * 100.0) / 100.0;
    }

    /** 收票价: 优先车票物品, 其次 Vault 余额。 */
    /** 距离计价乘车记录: uuid -> [lineId, entryStationId] */
    public final java.util.Map<java.util.UUID, String[]> rideRecords =
            new java.util.concurrent.ConcurrentHashMap<>();

    public boolean collectFare(Player player, double fare, String what) {
        return collectFare(player, fare, what, "");
    }

    public boolean collectFare(Player player, double fare, String what, String nationCode) {
        if (fare <= 0) return true;
        // 车票
        for (int i = 0; i < player.getInventory().getSize(); i++) {
            var item = player.getInventory().getItem(i);
            if (item != null && item.hasItemMeta()
                    && item.getItemMeta().getPersistentDataContainer()
                            .has(TICKET_KEY, org.bukkit.persistence.PersistentDataType.STRING)) {
                item.setAmount(item.getAmount() - 1);
                msg(player, "已使用车票 (" + what + ")");
                return true;
            }
        }
        if (economy() == null) return true;
        if (!economy.has(player, fare)) {
            err(player, "余额不足: " + what + " 需 " + fare + ", 当前 " + economy.getBalance(player)
                    + " (可 /metro ticket buy 购票)");
            return false;
        }
        economy.withdrawPlayer(player, fare);
        // 票价税收入所属国家国库
        NationsAPI api = NationsAPI.instance();
        if (api != null && nationCode != null && !nationCode.isBlank()) {
            double tax = Math.round(fare * api.taxRate(nationCode) * 100.0) / 100.0;
            if (tax > 0) api.depositTreasury(nationCode, tax);
        }
        msg(player, what + " 已扣费 " + fare + ", 余额 " + String.format("%.2f", economy.getBalance(player)));
        return true;
    }

    public TextColor lineColor(MetroModel.Line line) {
        if (line.color != null && line.color.startsWith("#")) {
            TextColor c = TextColor.fromHexString(line.color);
            if (c != null) return c;
        }
        NamedTextColor c = NamedTextColor.NAMES.value(
                line.color == null ? "red" : line.color.toLowerCase());
        return c != null ? c : NamedTextColor.RED;
    }

    private Style metroStyle(TextColor color) {
        Style.Builder b = Style.style().color(color);
        if (getConfig().getBoolean("use-metro-font", true))
            b.font(Key.key("zerexa", "metro"));
        return b.build();
    }

    /** 站名组件 (MetroFont, 中英双语)。 */
    public Component stationComponent(MetroModel.Station station, String prefix) {
        Component c = Component.text(prefix, NamedTextColor.WHITE)
                .append(Component.text(station.name, metroStyle(NamedTextColor.WHITE)));
        if (station.nameEn != null && !station.nameEn.isBlank())
            c = c.append(Component.text(" " + station.nameEn, metroStyle(NamedTextColor.GRAY)));
        return c;
    }

    public Component lineComponent(MetroModel.Line line) {
        Component c = Component.text("■ " + line.name, metroStyle(lineColor(line)));
        if (line.nameEn != null && !line.nameEn.isBlank())
            c = c.append(Component.text(" " + line.nameEn, metroStyle(NamedTextColor.GRAY)));
        return c;
    }

    public static void msg(CommandSender to, String text) {
        to.sendMessage(Component.text("[地铁] ", NamedTextColor.AQUA)
                .append(Component.text(text, NamedTextColor.WHITE)));
    }

    public static void err(CommandSender to, String text) {
        to.sendMessage(Component.text("[地铁] ", NamedTextColor.AQUA)
                .append(Component.text(text, NamedTextColor.RED)));
    }
}
