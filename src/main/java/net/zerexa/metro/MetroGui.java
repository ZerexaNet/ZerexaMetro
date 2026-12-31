package net.zerexa.metro;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 图形化界面: 箱子菜单。/metro 无参数 (玩家) 或 /metro gui 打开。
 * 线路/车站/到站预告/购票, 站名与线名用 MetroFont 渲染。
 */
public final class MetroGui implements Listener {
    private final ZerexaMetro plugin;

    public MetroGui(ZerexaMetro plugin) { this.plugin = plugin; }
    private MetroStore store() { return plugin.store; }

    static final class Menu implements InventoryHolder {
        final Inventory inv;
        final Map<Integer, Consumer<Player>> actions = new HashMap<>();
        Menu(int size, Component title) {
            inv = Bukkit.createInventory(this, size, title);
        }
        @Override public @NotNull Inventory getInventory() { return inv; }
        Menu set(int slot, ItemStack item, Consumer<Player> action) {
            inv.setItem(slot, item);
            if (action != null) actions.put(slot, action);
            return this;
        }
        void open(Player p) { p.openInventory(inv); }
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Menu menu)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (e.getClickedInventory() != e.getInventory()) return;
        Consumer<Player> action = menu.actions.get(e.getSlot());
        if (action != null) {
            p.playSound(p.getLocation(), org.bukkit.Sound.UI_BUTTON_CLICK, 0.5f, 1.2f);
            action.accept(p);
        }
    }

    private Component title(String text) {
        return Component.text(text, NamedTextColor.DARK_AQUA)
                .decoration(TextDecoration.ITALIC, false);
    }

    static ItemStack item(Material mat, Component name, String... lore) {
        ItemStack it = new ItemStack(mat);
        var meta = it.getItemMeta();
        meta.displayName(name.decoration(TextDecoration.ITALIC, false));
        if (lore.length > 0) {
            List<Component> lines = new ArrayList<>();
            for (String l : lore)
                lines.add(Component.text(l, NamedTextColor.GRAY)
                        .decoration(TextDecoration.ITALIC, false));
            meta.lore(lines);
        }
        it.setItemMeta(meta);
        return it;
    }

    private ItemStack item(Material mat, String name, NamedTextColor color, String... lore) {
        return item(mat, Component.text(name, color), lore);
    }

    private void run(Player p, String command) {
        p.closeInventory();
        p.performCommand(command);
    }

    private Menu back(Menu m, int slot, Consumer<Player> back) {
        return m.set(slot, item(Material.ARROW, "返回", NamedTextColor.YELLOW), back);
    }

    private static Material woolFor(String color) {
        return switch (color == null ? "" : color.toLowerCase()) {
            case "red" -> Material.RED_WOOL;
            case "blue" -> Material.BLUE_WOOL;
            case "green", "dark_green" -> Material.GREEN_WOOL;
            case "yellow", "gold" -> Material.YELLOW_WOOL;
            case "purple", "dark_purple", "light_purple" -> Material.PURPLE_WOOL;
            case "orange" -> Material.ORANGE_WOOL;
            case "aqua", "cyan", "dark_aqua" -> Material.CYAN_WOOL;
            case "pink" -> Material.PINK_WOOL;
            case "lime" -> Material.LIME_WOOL;
            case "white" -> Material.WHITE_WOOL;
            case "gray", "dark_gray" -> Material.GRAY_WOOL;
            case "black" -> Material.BLACK_WOOL;
            default -> Material.LIGHT_BLUE_WOOL;
        };
    }

    private String nextTrainText(String stationId) {
        int best = -1;
        String lineName = "";
        for (Train t : plugin.trains) {
            int eta = t.etaSeconds(stationId);
            if (eta >= 0 && (best < 0 || eta < best)) { best = eta; lineName = t.line.name; }
        }
        if (best < 0) return "暂无列车";
        if (best <= 15) return lineName + " 列车进站中";
        return lineName + " 约 " + best + " 秒后到达";
    }

    // ---------- 主菜单 ----------
    public void openMain(Player p) {
        Menu m = new Menu(54, title("地铁系统"));
        m.set(11, item(Material.RAIL, "线路", NamedTextColor.AQUA,
                        "共 " + store().lines.size() + " 条线路", "点击查看站点/列车"),
                this::openLines);
        m.set(13, item(Material.OAK_SIGN, "车站", NamedTextColor.GREEN,
                        "共 " + store().stations.size() + " 座车站", "点击查看到站预告"),
                this::openStations);
        m.set(15, item(Material.PAPER, "购买车票", NamedTextColor.YELLOW,
                        "上车/过闸自动扣票或余额"),
                q -> run(q, "metro ticket buy"));
        long running = plugin.trains.size();
        m.set(29, item(Material.MINECART, "运行列车", NamedTextColor.WHITE,
                        running + " 列运行中"),
                this::openTrains);
        m.set(31, item(Material.MAP, "线路图", NamedTextColor.LIGHT_PURPLE,
                        "选择线路查看全图"),
                q -> openLines(q));
        m.set(49, item(Material.BARRIER, "关闭", NamedTextColor.RED), Player::closeInventory);
        m.open(p);
    }

    public void openLines(Player p) {
        List<MetroModel.Line> lines = new ArrayList<>(store().lines.values());
        lines.sort((a, b) -> a.id.compareTo(b.id));
        Menu m = new Menu(54, title("线路 (" + lines.size() + ")"));
        for (int i = 0; i < lines.size() && i < 45; i++) {
            MetroModel.Line line = lines.get(i);
            long trains = plugin.trains.stream().filter(t -> t.line == line).count();
            m.set(i, item(woolFor(line.color), plugin.lineComponent(line),
                            line.stations(store()).size() + " 站 · " + trains + " 列车",
                            (line.loop ? "环线" : "往返") + " · 最高 "
                                    + (int) (line.speed * 3.6) + " km/h",
                            "车型 " + line.effectiveTrainType(
                                    plugin.getConfig().getString("default-train-type", "sp1900")),
                            "点击查看详情"),
                    q -> openLine(q, line.id));
        }
        if (lines.isEmpty())
            m.set(13, item(Material.GRAY_DYE, "暂无线路", NamedTextColor.GRAY,
                    "管理员建站建线后显示"), null);
        back(m, 49, this::openMain);
        m.open(p);
    }

    public void openLine(Player p, String lineId) {
        MetroModel.Line line = store().lines.get(lineId);
        if (line == null) { openLines(p); return; }
        List<MetroModel.Station> stations = line.stations(store());
        Menu m = new Menu(54, plugin.lineComponent(line));
        double fare = line.fare >= 0 ? line.fare
                : plugin.getConfig().getDouble("default-fare", 2.0);
        m.set(4, item(woolFor(line.color), plugin.lineComponent(line),
                stations.size() + " 站 · 票价 " + fare,
                (line.loop ? "环线" : "往返") + " · 每列 " + line.cars + " 节",
                line.stoppingStations.isEmpty() ? "站站停" : "快车 (只停指定站)"), null);
        for (int i = 0; i < stations.size() && i < 27; i++) {
            MetroModel.Station st = stations.get(i);
            boolean stops = line.stopsAt(st);
            m.set(9 + i, item(stops ? Material.OAK_SIGN : Material.GRAY_DYE,
                            plugin.stationComponent(st, (i + 1) + ". "),
                            stops ? nextTrainText(st.id) : "快车不停靠",
                            st.nation == null || st.nation.isBlank() ? "" : "所属国家 " + st.nation),
                    q -> openStation(q, st.id));
        }
        m.set(47, item(Material.MAP, "线路图", NamedTextColor.LIGHT_PURPLE),
                q -> run(q, "metro map " + line.id));
        m.set(51, item(Material.PAPER, "购买车票", NamedTextColor.YELLOW),
                q -> run(q, "metro ticket buy"));
        back(m, 49, this::openLines);
        m.open(p);
    }

    public void openStations(Player p) {
        List<MetroModel.Station> stations = new ArrayList<>(store().stations.values());
        stations.sort((a, b) -> a.id.compareTo(b.id));
        Menu m = new Menu(54, title("车站 (" + stations.size() + ")"));
        for (int i = 0; i < stations.size() && i < 45; i++) {
            MetroModel.Station st = stations.get(i);
            m.set(i, item(Material.OAK_SIGN, plugin.stationComponent(st, ""),
                            nextTrainText(st.id),
                            st.nation == null || st.nation.isBlank() ? "" : "所属国家 " + st.nation,
                            "点击查看详情"),
                    q -> openStation(q, st.id));
        }
        if (stations.isEmpty())
            m.set(13, item(Material.GRAY_DYE, "暂无车站", NamedTextColor.GRAY), null);
        back(m, 49, this::openMain);
        m.open(p);
    }

    public void openStation(Player p, String stationId) {
        MetroModel.Station st = store().stations.get(stationId);
        if (st == null) { openStations(p); return; }
        Menu m = new Menu(54, plugin.stationComponent(st, ""));
        m.set(4, item(Material.OAK_SIGN, plugin.stationComponent(st, ""),
                nextTrainText(st.id),
                st.world + " " + (int) st.x + ", " + (int) st.y + ", " + (int) st.z,
                st.nation == null || st.nation.isBlank() ? "" : "所属国家 " + st.nation), null);
        int slot = 18;
        for (MetroModel.Line line : store().lines.values()) {
            boolean serves = line.stations(store()).stream()
                    .anyMatch(s -> s.id.equals(st.id));
            if (!serves || slot >= 36) continue;
            int best = -1;
            for (Train t : plugin.trains)
                if (t.line == line) {
                    int eta = t.etaSeconds(st.id);
                    if (eta >= 0 && (best < 0 || eta < best)) best = eta;
                }
            String etaText = !line.stopsAt(st) ? "快车不停靠"
                    : best < 0 ? "暂无列车"
                    : best <= 15 ? "列车进站中" : "约 " + best + " 秒后到达";
            m.set(slot++, item(woolFor(line.color), plugin.lineComponent(line), etaText),
                    q -> openLine(q, line.id));
        }
        m.set(47, item(Material.CLOCK, "刷新到站预告", NamedTextColor.YELLOW),
                q -> openStation(q, stationId));
        m.set(51, item(Material.PAPER, "购买车票", NamedTextColor.YELLOW),
                q -> run(q, "metro ticket buy"));
        back(m, 49, this::openStations);
        m.open(p);
    }

    public void openTrains(Player p) {
        Menu m = new Menu(54, title("运行列车 (" + plugin.trains.size() + ")"));
        int i = 0;
        for (Train t : plugin.trains) {
            if (i >= 45) break;
            m.set(i++, item(Material.MINECART, plugin.lineComponent(t.line),
                    t.status()), q -> openLine(q, t.line.id));
        }
        if (plugin.trains.isEmpty())
            m.set(13, item(Material.GRAY_DYE, "暂无运行列车", NamedTextColor.GRAY), null);
        back(m, 49, this::openMain);
        m.open(p);
    }
}
